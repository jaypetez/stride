package org.stride.core.data.race

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.fuel.FuelRepository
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
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.fuel.RaceWeekModel
import org.stride.core.shared.fuel.RaceWeekScreens
import org.stride.core.shared.fuel.RecoveryModel
import org.stride.core.shared.fuel.asToday
import org.stride.core.shared.fuel.outcomeWith
import org.stride.core.shared.fuel.wantsBlock
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.race.RaceCockpit
import org.stride.core.shared.race.RaceDayModel
import org.stride.core.shared.race.RaceDayOutcome
import org.stride.core.shared.race.RaceFinish
import org.stride.core.shared.race.RaceHold
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.RaceTarget
import org.stride.core.shared.race.raceDate
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.raceHold

/** Where the runner stands with their goal race. */
sealed interface RaceHub {
    /** No plan, or a plan that builds fitness without a race. */
    data class NoRace(val hasPlan: Boolean) : RaceHub

    /** The race is still ahead, or is today. */
    data class Ahead(
        val cockpit: RaceCockpit,
        val inputs: RacePlanInputs,
        val week: RaceWeekModel,
        val fuel: FuelHub,
        /** The splits as the runner set them up, or why they cannot be made; null when there is no time to pace for. */
        val outcome: RaceDayOutcome?,
        /** The time the splits and the fuel are for, and where it comes from. */
        val target: RaceTarget?,
        /** Race week's sessions by date, in plain words: the plan as Today shows it after every check-in, not as saved. */
        val sessions: Map<String, List<SessionModel>>,
        /** What the saved plan had for today, when Today eased it or ruled it out. */
        val todayWas: String?,
        /** The check-in stops training (`PlanAdaptation.illness`): no target, split or serving is shown, only the stop. */
        val halted: Boolean,
        /** What the check-ins hold (their own dates), illness and pain. When it covers race day no target is shown, as with [halted]. */
        val hold: RaceHold?
    ) : RaceHub {
        val pacing: RaceDayModel? get() = (outcome as? RaceDayOutcome.Ready)?.model
    }

    /** The race is over, or was called off. */
    data class Passed(
        val raceDate: String,
        /** The name the runner gave the race, if any. */
        val raceName: String?,
        val inputs: RacePlanInputs,
        /** The runner's own run of the race; null when none was found. */
        val finish: RaceFinish?,
        /** Null until it is known: ask how it went. */
        val outcome: RaceOutcome?,
        /** The gentle block; null when declined, not started, or on race day itself. */
        val recovery: RecoveryModel?,
        /** A check-in rests today: nothing asks the runner to run, and no easy day is promised or offered. */
        val rests: Boolean,
        /** A check-in stops training: no day of [recovery] is one to run on, nor is the next goal offered. */
        val halted: Boolean
    ) : RaceHub
}

/**
 * The goal race from every side: before it the cockpit, race week, fuel and splits; after it the result and the
 * recovery block. Every number comes from core:science and core:shared; this only loads rows and picks the state.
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
        val shown: Shown
    )

    /**
     * The [plan] as Today showed it on [day], and today's [view], which can be of another day just past midnight. Until it is
     * [settled] the plan is the saved one, without what a break or a deload eased.
     */
    private data class Shown(val view: TodayAdaptation?, val plan: TrainingPlan?, val day: String, val settled: Boolean) {
        /** The view of [today], once the plan is of that day too: a part that is a day behind says nothing of today's session. */
        fun viewOn(today: String): TodayAdaptation? = view?.takeIf { it.date == today && day == today }

        /** The sessions of [date] can show: a day behind us always, today with its own view, a later one unless it may still be eased. */
        fun knows(date: String, today: String): Boolean = when {
            date < today -> true
            date == today -> settled && viewOn(today) != null
            else -> settled
        }
    }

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
     * Parts of two days are not waited for: the page shows, and [Shown.knows] leaves out today's session, and the later ones too
     * while the plan is only the saved one. Without a view at all only today's session is left out.
     */
    private val shownNow: Flow<Shown> = combine(adapted, today.observe(), ::Pair)
        .filter { (view, snapshot) -> view == null || snapshot.settled || view.date != snapshot.data.today }
        .map { (view, snapshot) -> Shown(view, snapshot.planToRun(), snapshot.data.today, view == null || snapshot.settled) }
        .distinctUntilChanged()

    /** Today's answer once it is known, for the recovery card: both must say the same about today. */
    private val todayKnown: Flow<TodaySnapshot> = combine(adapted, today.observe(), ::Pair)
        .filter { (view, snapshot) -> view == null || snapshot.settled }
        .map { (_, snapshot) -> snapshot }

    fun observe(): Flow<RaceHub> = combine(plans.plan, clock.dates()) { plan, today -> plan to today.toString() }
        .distinctUntilChanged()
        .flatMapLatest { (plan, today) ->
            val raceDate = plan?.raceDate()
            if (plan == null || raceDate == null) flowOf(RaceHub.NoRace(hasPlan = plan != null)) else race(plan, raceDate, today)
        }
        .flowOn(dispatcher)

    private fun race(plan: TrainingPlan, raceDate: String, today: String): Flow<RaceHub> {
        if (today < raceDate) return ahead(plan, raceDate, today)
        // On race day the page turns to recovery as soon as the race is known to be over.
        return combine(racePlans.observe(raceDate), recoveries.finish(plan, raceDate)) { inputs, finish ->
            val over = today > raceDate || finish?.fullDistance == true || inputs.outcome != null
            if (over) inputs to finish else null
        }.distinctUntilChanged().flatMapLatest { over ->
            if (over == null) ahead(plan, raceDate, today) else passed(plan, raceDate, today, over.first, over.second)
        }
    }

    private fun ahead(plan: TrainingPlan, raceDate: String, today: String): Flow<RaceHub> {
        val inputs = racePlans.observe(raceDate)
        val cockpit = inputs.map { it.conditions to it.splitsReady }.distinctUntilChanged()
            .flatMapLatest { (conditions, ready) -> cockpits.observe(conditions, hasPacingPlan = ready) }
        val pacing = inputs.distinctUntilChanged { a, b -> a.paces == b.paces }.flatMapLatest(cockpits::observePacing)
        val fuelled = combine(fuelHub.observe(), fuel.checklist(raceDate)) { hub, edits -> hub to edits }
        val units = prefs.settings.map { it.unitSystem == UnitSystem.IMPERIAL }.distinctUntilChanged()
        val now = combine(progress.progress, units, adaptation.hold, shownNow) { done, imperial, kept, shown ->
            Now(done, imperial, kept, shown)
        }
        return combine(cockpit, inputs, pacing, fuelled, now) { c, entered, paced, (fuelNow, edits), n ->
            val shown = n.shown.plan?.takeIf { it.id == plan.id } ?: n.shown.view?.plan ?: plan
            val viewNow = n.shown.viewOn(today)
            val week = RaceWeekScreens.build(today, shown, edits, fuelNow.model)
            val halted = n.kept.stopped
            val hold = n.kept.raceHold(plan, raceDate, today)
            val noTargets = halted || hold?.coversRace == true
            // The plan flow moves first when a plan is deleted; keep the last state until the outer flow follows.
            if (c == null || week == null) {
                null
            } else {
                RaceHub.Ahead(
                    cockpit = c,
                    inputs = entered,
                    week = week,
                    fuel = fuelNow,
                    outcome = paced?.outcome.takeUnless { noTargets },
                    target = paced?.target.takeUnless { noTargets },
                    // The saved session might be one today's rules take out or ease: better none than a wrong one.
                    // When the view failed, the later days stay as saved on purpose, as in TodaySnapshot.weekPlan and the Plan tab.
                    sessions = RaceWeekScreens.sessions(shown, n.progress, week.week, today, n.imperial)
                        .filterKeys { n.shown.knows(it, today) },
                    todayWas = viewNow?.let { view ->
                        val now = view.today?.let { shown.sessionsOn(today) }
                        RaceWeekScreens.changedFrom(view.copy(today = now), n.imperial)
                    },
                    halted = halted,
                    hold = hold
                )
            }
        }.filterNotNull()
    }

    private fun passed(plan: TrainingPlan, raceDate: String, today: String, inputs: RacePlanInputs, finish: RaceFinish?): Flow<RaceHub> {
        val outcome = inputs.outcomeWith(finish)
        val model = if (inputs.wantsBlock(finish)) {
            combine(recoveries.block(plan, raceDate, today), todayKnown.filter { it.data.today == today }) { block, now ->
                block?.asToday(now.answer, held = now.painHold != null)?.within(now.hold, plan, today)
            }.distinctUntilChanged()
        } else {
            flowOf(null)
        }
        return combine(model, adaptation.hold.map { it.rests to it.stopped }.distinctUntilChanged()) { recovery, (rests, halted) ->
            RaceHub.Passed(
                raceDate = raceDate,
                raceName = plan.goal.name,
                inputs = inputs,
                finish = finish.takeIf { outcome == RaceOutcome.FINISHED },
                outcome = outcome,
                recovery = recovery,
                rests = rests,
                halted = halted
            )
        }
    }
}

/** What Today may offer to run, with a rest day where its answer is one: a pain check-in can rest a day it cannot re-plan. */
private fun TodaySnapshot.planToRun(): TrainingPlan? {
    val shown = shownPlan ?: return null
    if (answer.kind != TodayAnswerKind.REST) return shown
    return shown.copy(
        weeks = shown.weeks.map { w ->
            w.copy(
                days = w.days.map { d ->
                    val race = d.sessions.any { it.type == WorkoutType.RACE }
                    if (race || planDayDate(shown, w, d) != data.today) d else d.copy(sessions = d.sessions.rested())
                }
            )
        }
    )
}

/** The day's own line stays: "Rest day", beside what the plan had. */
private fun List<WorkoutSuggestion>.rested(): List<WorkoutSuggestion> = filter { it.type == WorkoutType.REST }.ifEmpty {
    take(1).map { makeSession(WorkoutType.REST, 0.0, thresholdFromSession(it), date = it.date) }
}

private fun TrainingPlan.sessionsOn(date: String): List<WorkoutSuggestion> =
    weeks.flatMap { w -> w.days.filter { planDayDate(this, w, it) == date } }.flatMap { it.sessions }

/** The entries the splits depend on: ticking "splits ready" or setting a start time never recomputes them. */
private val RacePlanInputs.paces get() = listOf(targetSec, negativeSplit, mileSplits, conditions, course)
