package org.stride.core.data.race

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.raceHold
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.localDate
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.FuelInputs
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.fuel.FuelLogs
import org.stride.core.shared.fuel.FuelPracticeCount
import org.stride.core.shared.fuel.FuelScreenModel
import org.stride.core.shared.fuel.FuelScreens
import org.stride.core.shared.fuel.FuelledRun
import org.stride.core.shared.race.RaceHold

/** The Fuel page with what the runner can log next. */
data class FuelHub(
    val today: String,
    val model: FuelScreenModel,
    /** "4 of 6 runs"; null without practice in the plan. */
    val practice: FuelPracticeCount?,
    /** The long run waiting for a log; null when there is none. */
    val draft: FuelLogDraft?,
    /** A saved plan with a race: without one there are no race amounts. */
    val hasRace: Boolean,
    /** A fever hold: practice waits until it ends; when it covers race day there are no amounts at all. */
    val hold: RaceHold? = null
)

/** Fuel on one run's page: what was logged for it, or the log to fill in. Both null when there is nothing to say. */
data class RunFuel(val logged: FuelLogEntry?, val draft: FuelLogDraft?)

/** Loads what fuelling reads: the plan, the runner's products and log, and their recent runs. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
@Suppress("LongParameterList") // the sources of one screen
class FuelHubRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val fuel: FuelRepository,
    private val racePlans: RacePlanRepository,
    private val cockpits: RaceCockpitRepository,
    private val adaptation: PlanAdaptation,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    fun observe(): Flow<FuelHub> = inputs().map { (inputs, runs) ->
        val model = FuelScreens.build(inputs)
        FuelHub(
            today = inputs.today,
            model = model,
            practice = FuelLogs.practice(inputs, model),
            draft = FuelLogs.draft(inputs, runs),
            hasRace = inputs.plan?.raceDate() != null,
            hold = inputs.hold
        )
    }.flowOn(dispatcher)

    /** The fuel log of the run [activityId], for its own page. */
    fun observeRun(activityId: Long): Flow<RunFuel> = inputs().map { (inputs, runs) ->
        val logged = inputs.logs.firstOrNull { it.activityId == activityId }
        RunFuel(logged, if (logged == null) FuelLogs.draftFor(inputs, runs, activityId) else null)
    }.distinctUntilChanged().flowOn(dispatcher)

    private fun inputs(): Flow<Pair<FuelInputs, List<FuelledRun>>> {
        val entered = combine(fuel.products, fuel.log, fuel.goalGPerHour) { products, log, goal -> Triple(products, log, goal) }
        val target = plans.plan.map { it?.raceDate() }.distinctUntilChanged().flatMapLatest { date ->
            if (date == null) {
                flowOf(null)
            } else {
                // The same time the splits are for, so the last serving never falls after the finish.
                racePlans.observe(date).map { it.targetSec }.distinctUntilChanged().flatMapLatest(cockpits::observeTarget).map { it?.sec }
            }
        }
        val plan = combine(plans.plan, target) { saved, seconds -> saved to seconds }
        val flagged = prefs.settings.map { it.parqFlagged }.distinctUntilChanged()
        val health = combine(flagged, adaptation.hold) { flag, kept -> flag to kept }
        return combine(clock.dates(), entered, plan, health, recentRuns()) { today, typed, (saved, seconds), (flag, kept), runs ->
            val (products, log, goal) = typed
            FuelInputs(
                today = today.toString(),
                plan = saved,
                products = products,
                logs = log,
                hasHealthFlags = flag,
                halted = kept.stopped,
                hold = saved?.raceDate()?.let { kept.raceHold(saved, it, today.toString()) },
                raceDurationMin = seconds?.div(SECONDS_PER_MINUTE),
                chosenGPerHour = goal
            ) to runs
        }
    }

    /** The last days' runs with the planned session each was matched to. */
    private fun recentRuns(): Flow<List<FuelledRun>> {
        // Re-read on every write to the runs and when the day changes; only the last days are loaded.
        val rows = holder.current.flatMapLatest { db ->
            combine(db.activityDao().observeAll(), clock.dates()) { _, today -> today }.map { today ->
                db.activityDao().between(DateKeys.addDays(today.toString(), -FuelLogs.OFFER_DAYS), today.toString())
            }
        }
        return combine(rows, progress.progress) { recent, done ->
            recent.map { it.toModel() }.filter { it.sport.isRun }.map { a ->
                FuelledRun(a.localDate(clock.zone()), (a.movingTimeSec ?: a.durationSec) / SECONDS_PER_MINUTE, a.id, done.keyOf(a.id))
            }
        }.distinctUntilChanged()
    }

    private fun PlanProgress?.keyOf(activityId: Long): String? =
        this?.entries?.firstOrNull { it.activityId == activityId.toString() }?.key

    private companion object {
        const val SECONDS_PER_MINUTE = 60.0
    }
}

/** The day of the plan's goal race (YYYY-MM-DD); null for a fitness build. */
internal fun TrainingPlan.raceDate(): String? =
    goal.date?.takeIf { it.isNotEmpty() && kind != PlanKind.BUILD }?.let(DateKeys::toDateKey)
