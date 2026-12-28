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
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.shared.fuel.FuelHub
import org.stride.core.shared.fuel.FuelHubs
import org.stride.core.shared.fuel.FuelInputs
import org.stride.core.shared.fuel.FuelledRun
import org.stride.core.shared.fuel.RunFuel
import org.stride.core.shared.race.raceDate
import org.stride.core.shared.today.raceHold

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
    /** Fuelling as of [day], a race day that goes on past midnight; null for today. */
    fun observe(day: String? = null): Flow<FuelHub> = inputs(day).map { (inputs, runs) -> FuelHubs.build(inputs, runs) }.flowOn(dispatcher)

    /** The fuel log of the run [activityId], for its own page. */
    fun observeRun(activityId: Long): Flow<RunFuel> =
        inputs().map { (inputs, runs) -> FuelHubs.run(inputs, runs, activityId) }.distinctUntilChanged().flowOn(dispatcher)

    private fun inputs(day: String? = null): Flow<Pair<FuelInputs, List<FuelledRun>>> {
        val dates = if (day == null) clock.dates().map { it.toString() } else flowOf(day)
        val entered = combine(fuel.products, fuel.log, fuel.goalGPerHour) { products, log, goal -> Triple(products, log, goal) }
        val target = plans.plan.map { it?.raceDate() }.distinctUntilChanged().flatMapLatest { date ->
            if (date == null) {
                flowOf(null)
            } else {
                // The same time the splits are for, so the last serving never falls after the finish.
                racePlans.observe(date).map { it.targetSec }.distinctUntilChanged()
                    .flatMapLatest { cockpits.observeTarget(it, day) }.map { it?.sec }
            }
        }
        val plan = combine(plans.plan, target) { saved, seconds -> saved to seconds }
        val flagged = prefs.settings.map { it.parqFlagged }.distinctUntilChanged()
        val health = combine(flagged, adaptation.hold) { flag, kept -> flag to kept }
        return combine(dates, entered, plan, health, recentRuns(dates)) { today, typed, (saved, seconds), (flag, kept), runs ->
            val (products, log, goal) = typed
            FuelInputs(
                today = today,
                plan = saved,
                products = products,
                logs = log,
                hasHealthFlags = flag,
                halted = kept.stopped,
                hold = saved?.raceDate()?.let { kept.raceHold(saved, it, today) },
                raceDurationMin = seconds?.div(SECONDS_PER_MINUTE),
                chosenGPerHour = goal
            ) to runs
        }
    }

    /** The last days' runs with the planned session each was matched to. */
    private fun recentRuns(dates: Flow<String>): Flow<List<FuelledRun>> {
        // Re-read on every write to the runs and when the day changes; only the last days are loaded.
        val rows = holder.current.flatMapLatest { db ->
            combine(db.activityDao().observeAll(), dates) { _, today -> today }.map { today ->
                today to db.activityDao().between(FuelHubs.firstDay(today), today)
            }
        }
        return combine(rows, progress.progress) { (today, recent), done ->
            FuelHubs.recentRuns(recent.map { it.toModel() }, done, today, clock.zone().toKotlinTimeZone())
        }.distinctUntilChanged()
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60.0
    }
}
