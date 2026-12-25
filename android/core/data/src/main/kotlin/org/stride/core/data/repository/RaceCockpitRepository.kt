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
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.Activity
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.pacing.PacingStrategy
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.metrics.formOnDay
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceCockpit
import org.stride.core.shared.race.RaceCockpitRequest
import org.stride.core.shared.race.RaceCockpits
import org.stride.core.shared.race.RaceDayOutcome
import org.stride.core.shared.race.RaceDayRequest
import org.stride.core.shared.race.RaceDays
import org.stride.core.shared.race.raceDayGoal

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
     * entered and [hasPacingPlan] whether they have made their splits (the screen keeps both).
     */
    fun observe(conditions: ExpectedConditions? = null, hasPacingPlan: Boolean = false): Flow<RaceCockpit?> =
        holder.current.flatMapLatest { db ->
            val rows = combine(
                db.metricsDao().observeLatestDailyLoad(),
                db.observeRaceEdits(),
                prefs.settings,
                plans.plan,
                progress.progress
            ) { _, _, _, _, _ -> }
            val triggers = combine(rows, clock.dates()) { _, _ -> }
            settledRecompute(triggers, InsightsRepository.SETTLE_MS) { cockpit(conditions, hasPacingPlan) }
        }.flowOn(dispatcher)

    suspend fun cockpit(conditions: ExpectedConditions? = null, hasPacingPlan: Boolean = false): RaceCockpit? = withContext(dispatcher) {
        val db = holder.db
        val stored = plans.current() ?: return@withContext null
        val activities = activities(db)
        RaceCockpits.build(
            RaceCockpitRequest(
                plan = stored.plan,
                today = clock.today().toString(),
                imperial = imperial(),
                predictions = predictions(db, activities, stored),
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
     * Race-day splits for the saved plan's race. [targetSec] null paces for the goal time, else the prediction. Null
     * without a race plan, or when there is no time to pace for. [imperial] null follows the app's units.
     */
    suspend fun raceDay(
        targetSec: Double? = null,
        strategy: PacingStrategy = PacingStrategy.EVEN,
        profile: List<ElevationPoint>? = null,
        conditions: ExpectedConditions? = null,
        imperial: Boolean? = null
    ): RaceDayOutcome? = withContext(dispatcher) {
        val db = holder.db
        val stored = plans.current() ?: return@withContext null
        val goal = raceDayGoal(stored.plan) ?: return@withContext null
        val prediction = predictionRangeAt(predictions(db, activities(db), stored), resolveRaceDistanceM(goal))
        val target = targetSec ?: goal.goalTimeSec ?: prediction?.medianSec ?: return@withContext null
        val today = clock.today().toString()
        val latest = db.metricsDao().allDailyLoads().lastOrNull { it.date <= today }
        val form = latest?.let { formOnDay(it.date, it.ctl, it.atl, it.tsb, today) }
        RaceDays.build(
            RaceDayRequest(
                goal = goal,
                targetSec = target,
                imperial = imperial ?: imperial(),
                strategy = strategy,
                profile = profile,
                conditions = conditions,
                plan = stored.plan,
                form = form,
                prediction = prediction
            )
        )
    }

    private suspend fun imperial(): Boolean = prefs.current().unitSystem == UnitSystem.IMPERIAL

    private suspend fun activities(db: StrideDatabase): List<Activity> =
        db.activityDao().allChronological().map { it.toModel().toScience(null, clock.zone()) }

    private suspend fun predictions(db: StrideDatabase, activities: List<Activity>, stored: StoredPlan): RacePredictions = vdotSources(
        activities = activities,
        profile = recomputer.resolvedProfile(),
        races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides()),
        plan = stored.plan,
        profileGoal = null,
        asOf = clock.today().toString()
    ).predictions
}
