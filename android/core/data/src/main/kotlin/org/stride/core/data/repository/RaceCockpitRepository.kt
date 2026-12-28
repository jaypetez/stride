package org.stride.core.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.dates
import org.stride.core.data.insights.settledRecompute
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.StoredPlan
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.Activity
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.pacing.PacingStrategy
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.metrics.formOnDay
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.PacedRace
import org.stride.core.shared.race.RaceBasis
import org.stride.core.shared.race.RaceCockpit
import org.stride.core.shared.race.RaceCockpitRequest
import org.stride.core.shared.race.RaceCockpits
import org.stride.core.shared.race.RaceDayOutcome
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.RaceTarget
import org.stride.core.shared.race.RaceTargets

/** Loads what the race cockpit and the race-day splits are built from; every number is core:science's. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RaceCockpitRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val recomputer: ScienceMetricsRecomputer,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /**
     * The saved plan's cockpit, kept up to date; null without a race ahead. [conditions] is the forecast the athlete
     * entered and [hasPacingPlan] whether they have made their splits (the screen keeps both). As of [day], a race day that
     * goes on past midnight; null for today.
     */
    fun observe(conditions: ExpectedConditions? = null, hasPacingPlan: Boolean = false, day: String? = null): Flow<RaceCockpit?> =
        recomputed { cockpit(conditions, hasPacingPlan, day) }

    /** What to pace and fuel for, kept up to date: the runner's [chosenSec], else [RaceTargets.choose]'s default. */
    fun observeTarget(chosenSec: Double?, day: String? = null): Flow<RaceTarget?> = recomputed { basis(day)?.target(chosenSec) }

    /** The splits for what the runner entered, as of [day] or today, kept up to date; null without a race or a time to pace for. */
    fun observePacing(inputs: RacePlanInputs, day: String? = null): Flow<PacedRace?> = recomputed { pace(inputs, day) }

    /** [compute] again whenever the training data, the plan, the settings or the day change. */
    private fun <T> recomputed(compute: suspend () -> T): Flow<T> = holder.current.flatMapLatest { db ->
        val rows = combine(
            db.metricsDao().observeLatestDailyLoad(),
            db.observeRaceEdits(),
            prefs.settings,
            plans.plan,
            progress.progress
        ) { _, _, _, _, _ -> }
        val triggers = combine(rows, clock.dates()) { _, _ -> }
        settledRecompute(triggers, InsightsRepository.SETTLE_MS, compute)
    }.flowOn(dispatcher)

    suspend fun cockpit(
        conditions: ExpectedConditions? = null,
        hasPacingPlan: Boolean = false,
        day: String? = null
    ): RaceCockpit? = withContext(dispatcher) {
        val today = day ?: clock.today().toString()
        val db = holder.db
        val stored = plans.current() ?: return@withContext null
        val activities = activities(db)
        RaceCockpits.build(
            RaceCockpitRequest(
                plan = stored.plan,
                today = today,
                imperial = imperial(),
                predictions = predictions(db, activities, stored, today),
                runs = planHistoryRuns(activities),
                progress = progress.progress.first(),
                marathon = stored.marathon,
                timeTrials = db.vdotUserInputs().timeTrials,
                conditions = conditions,
                hasPacingPlan = hasPacingPlan
            )
        )
    }

    /**
     * Race-day splits for the saved plan's race. [targetSec] null paces for the goal time (the prediction when the goal
     * is too fast for now), else the prediction. Null without a race plan, or when there is no time to pace for.
     * [imperial] null follows the app's units.
     */
    suspend fun raceDay(
        targetSec: Double? = null,
        strategy: PacingStrategy = PacingStrategy.EVEN,
        profile: List<ElevationPoint>? = null,
        conditions: ExpectedConditions? = null,
        imperial: Boolean? = null
    ): RaceDayOutcome? = pace(
        RacePlanInputs(
            raceDate = "",
            targetSec = targetSec,
            negativeSplit = strategy == PacingStrategy.NEGATIVE,
            mileSplits = imperial,
            conditions = conditions,
            course = profile
        )
    )?.outcome

    private suspend fun pace(inputs: RacePlanInputs, day: String? = null): PacedRace? = withContext(dispatcher) {
        val today = day ?: clock.today().toString()
        val basis = basis(today) ?: return@withContext null
        val latest = holder.db.metricsDao().allDailyLoads().lastOrNull { it.date <= today }
        basis.pace(inputs, latest?.let { formOnDay(it.date, it.ctl, it.atl, it.tsb, today) }, imperial())
    }

    private suspend fun basis(day: String?): RaceBasis? = withContext(dispatcher) {
        val db = holder.db
        val stored = plans.current() ?: return@withContext null
        RaceBasis.of(stored.plan, predictions(db, activities(db), stored, day ?: clock.today().toString()))
    }

    private suspend fun imperial(): Boolean = prefs.current().unitSystem == UnitSystem.IMPERIAL

    private suspend fun activities(db: StrideDatabase): List<Activity> =
        db.activityDao().allChronological().map { it.toModel().toScience(null, clock.zone()) }

    private suspend fun predictions(
        db: StrideDatabase,
        activities: List<Activity>,
        stored: StoredPlan,
        today: String
    ): RacePredictions = vdotSources(
        activities = activities,
        profile = recomputer.resolvedProfile(),
        races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides()),
        plan = stored.plan,
        profileGoal = null,
        asOf = today,
        user = db.vdotUserInputs()
    ).predictions
}
