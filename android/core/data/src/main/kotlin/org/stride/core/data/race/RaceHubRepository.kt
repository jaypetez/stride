package org.stride.core.data.race

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.transformLatest
import kotlinx.datetime.TimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.insights.DATE_POLL_MS
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.today.TodayRepository
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.fuel.wantsBlock
import org.stride.core.shared.race.RaceAheadParts
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceDayOutcome
import org.stride.core.shared.race.RaceFinish
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceHubs
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.RaceShown
import org.stride.core.shared.race.raceDate
import org.stride.core.shared.today.stopsRace

/**
 * The goal race from every side: before it the cockpit, race week, fuel and splits; after it the result and the
 * recovery block. Every number and rule is core:shared's ([RaceHubs]); this only loads rows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
@Suppress("LongParameterList") // the sources of one feature
class RaceHubRepository @Inject constructor(
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val cockpits: RaceCockpitRepository,
    private val racePlans: RacePlanRepository,
    private val fuel: FuelRepository,
    private val fuelHub: FuelHubRepository,
    private val adaptation: PlanAdaptation,
    private val recoveries: RecoveryRepository,
    today: TodayRepository,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** The plan's day, as the check-in and today's rules leave it. [plan] has the pain check-in in it too. */
    private class Now(
        val progress: PlanProgress?,
        val imperial: Boolean,
        val kept: CheckInHoldState,
        val shown: RaceShown
    )

    /**
     * Today's view of the plan, the one Today shows; worked out here when no screen has asked for it yet. Nothing is
     * emitted before it is known, so the saved session never shows first. Null when it cannot be worked out.
     */
    private val adapted: Flow<TodayAdaptation?> = adaptation.state.transform { s ->
        if (s?.today != null || s == null || !readToday()) emit(s?.today)
    }

    @Suppress("TooGenericExceptionCaught") // race week then leaves today's session out; cancellation is rethrown
    private suspend fun readToday(): Boolean = try {
        adaptation.todayView() != null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w("RaceHub", "today's adapted session failed", e)
        false
    }

    /**
     * [adapted] with the plan as Today shows it. Today is a moment behind: until it is there, the saved session would show.
     * Parts of two days are not waited for: the page shows, and [RaceShown.knows] leaves out today's session, and the later ones too
     * while the plan is only the saved one. Without a view at all only today's session is left out.
     */
    private val shownNow: Flow<RaceShown> = combine(adapted, today.observe(), ::Pair)
        .filter { (view, snapshot) -> view == null || snapshot.settled || view.date != snapshot.data.today }
        .map { (view, snapshot) -> RaceShown.of(view, snapshot.day) }
        .distinctUntilChanged()

    /** Today's answer once it is known, for the recovery card: both must say the same about today. */
    private val todayKnown: Flow<TodaySnapshot> = combine(adapted, today.observe(), ::Pair)
        .filter { (view, snapshot) -> view == null || snapshot.settled }
        .map { (_, snapshot) -> snapshot }

    fun observe(): Flow<RaceHub> = combine(plans.plan, clock.dates()) { plan, today -> plan to today.toString() }
        .distinctUntilChanged()
        .flatMapLatest { (plan, today) ->
            val raceDate = plan?.raceDate()
            if (plan == null || raceDate == null) {
                adaptation.hold.map { RaceHub.NoRace(hasPlan = plan != null, halted = it.stopped) }.distinctUntilChanged()
            } else {
                race(plan, raceDate, today)
            }
        }
        .flowOn(dispatcher)

    private fun race(plan: TrainingPlan, raceDate: String, today: String): Flow<RaceHub> {
        if (today < raceDate) return ahead(plan, raceDate, today)
        // On race day the page turns to recovery as soon as the race is known to be over.
        return combine(racePlans.observe(raceDate), recoveries.finish(plan, raceDate), ::Pair).distinctUntilChanged()
            .flatMapLatest { (inputs, finish) ->
                val over = inputs to finish
                when {
                    !RaceHubs.isOver(raceDate, today, inputs, finish) -> flowOf(null)

                    RaceHubs.canGoOn(raceDate, today, inputs, finish) ->
                        goesOn(plan, raceDate, today, inputs).map { on -> over.takeUnless { on } }

                    else -> flowOf(over)
                }
            }.distinctUntilChanged().flatMapLatest { over ->
                if (over == null) ahead(plan, raceDate, today) else passed(plan, raceDate, today, over.first, over.second)
            }
    }

    /** Whether the race that was on at midnight still is ([RaceHubs.goesOn]), again when a check-in or its clock ends it. */
    private fun goesOn(plan: TrainingPlan, raceDate: String, today: String, inputs: RacePlanInputs): Flow<Boolean> {
        val stops = adaptation.hold.map { it.stopsRace(plan, raceDate) }.distinctUntilChanged()
        val pacing = cockpits.observePacing(inputs, day = raceDate).map { (it?.outcome as? RaceDayOutcome.Ready)?.model }
        return combine(pacing, stops, ::Pair).distinctUntilChanged().flatMapLatest { (paced, stopped) ->
            clock.changes.onStart { emit(Unit) }.transformLatest {
                do {
                    val now = clock.now().epochSecond
                    val on = RaceHubs.goesOn(raceDate, today, inputs, finish = null, paced, now, stopped)
                    emit(on)
                    // At the second its clock stops; a wait can be late while the phone sleeps, so it looks now and then too.
                    val left = RaceClocks.startOf(inputs, TimeZone.UTC)?.let { RaceClocks.overAt(it, paced) - now } ?: 0
                    delay(left.seconds.inWholeMilliseconds.coerceIn(1, DATE_POLL_MS))
                } while (on)
            }
        }.distinctUntilChanged()
    }

    private fun ahead(plan: TrainingPlan, raceDate: String, today: String): Flow<RaceHub> {
        // Past midnight everything stays as of race day.
        val day = raceDate.takeIf { today > it }
        val inputs = racePlans.observe(raceDate)
        val cockpit = inputs.map { it.conditions to it.splitsReady }.distinctUntilChanged()
            .flatMapLatest { (conditions, ready) -> cockpits.observe(conditions, hasPacingPlan = ready, day) }
        val pacing = inputs.distinctUntilChanged { a, b -> a.paces == b.paces }
            .flatMapLatest { cockpits.observePacing(it, day) }
        val fuelled = combine(fuelHub.observe(day), fuel.checklist(raceDate)) { hub, edits -> hub to edits }
        val units = prefs.settings.map { it.unitSystem == UnitSystem.IMPERIAL }.distinctUntilChanged()
        val now = combine(progress.progress, units, adaptation.hold, shownNow) { done, imperial, kept, shown ->
            Now(done, imperial, kept, shown)
        }
        return combine(cockpit, inputs, pacing, fuelled, now) { c, entered, paced, (fuelNow, edits), n ->
            // The plan flow moves first when a plan is deleted; keep the last state until the outer flow follows.
            c?.let {
                RaceHubs.ahead(
                    RaceAheadParts(
                        plan = plan,
                        raceDate = raceDate,
                        today = today,
                        day = day ?: today,
                        cockpit = it,
                        inputs = entered,
                        paced = paced,
                        fuel = fuelNow,
                        checklist = edits,
                        progress = n.progress,
                        kept = n.kept,
                        shown = n.shown,
                        imperial = n.imperial
                    )
                )
            }
        }.filterNotNull()
    }

    private fun passed(plan: TrainingPlan, raceDate: String, today: String, inputs: RacePlanInputs, finish: RaceFinish?): Flow<RaceHub> {
        val model = if (inputs.wantsBlock(finish)) {
            combine(recoveries.block(plan, raceDate, today), todayKnown.filter { it.data.today == today }) { block, now ->
                block?.let { RaceHubs.recoveryOn(it, now.day, plan) }
            }.distinctUntilChanged()
        } else {
            flowOf(null)
        }
        return combine(model, adaptation.hold.map { it.rests to it.stopped }.distinctUntilChanged()) { recovery, (rests, halted) ->
            RaceHubs.passed(plan, raceDate, inputs, finish, recovery, rests, halted)
        }
    }
}

/** The entries the splits depend on: ticking "splits ready" or setting a start time never recomputes them. */
private val RacePlanInputs.paces get() = listOf(targetSec, negativeSplit, mileSplits, conditions, course)
