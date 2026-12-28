package org.stride.core.shared.race

import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.fuel.FuelHub
import org.stride.core.shared.fuel.RaceWeekModel
import org.stride.core.shared.fuel.RaceWeekScreens
import org.stride.core.shared.fuel.RecoveryModel
import org.stride.core.shared.fuel.asToday
import org.stride.core.shared.fuel.outcomeWith
import org.stride.core.shared.fuel.within
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.DayPicture
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.raceHold

/** Where the runner stands with their goal race. */
sealed interface RaceHub {
    /** No plan, or a plan that builds fitness without a race. */
    data class NoRace(
        val hasPlan: Boolean,
        /** A check-in stops training: only the stop is shown, and no way to make a plan. */
        val halted: Boolean = false
    ) : RaceHub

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
        /** A check-in stops training: no target, split or serving is shown, only the stop. */
        val halted: Boolean,
        /** What the check-ins hold (their own dates), illness and pain. When it covers race day no target is shown, as with [halted]. */
        val hold: RaceHold?
    ) : RaceHub {
        val pacing: RaceDayModel? get() = (outcome as? RaceDayOutcome.Ready)?.model

        /** The cockpit's advisories. Without a rating there is nothing to call the goal too fast by. */
        val advisories: List<CockpitNote> get() = cockpit.advisories.filter { cockpit.goal.rating != null || it.id != GOAL_AHEAD }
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
    ) : RaceHub {
        /** What the page says about the gentle days. */
        val recoveryCard: RecoveryCard get() = when {
            outcome == null || outcome == RaceOutcome.NOT_STARTED -> RecoveryCard.NONE
            halted -> RecoveryCard.PAUSED
            recovery != null -> RecoveryCard.BLOCK
            rests -> RecoveryCard.REST
            !(inputs.recoveryWanted ?: (outcome == RaceOutcome.FINISHED)) -> RecoveryCard.OFFER
            else -> RecoveryCard.TOMORROW
        }

        /** The page may offer to pick the next goal. */
        val nextGoal: Boolean get() = outcome != null && !halted
    }
}

private const val GOAL_AHEAD = "goal_ahead"

/** What the race page says about the gentle days after the race. */
@Serializable
enum class RecoveryCard {
    /** Nothing: how the race went is not known, or it was not started. */
    @SerialName("none")
    NONE,

    /** A check-in stops training: no day is one to run on, so none is drawn, offered or announced. */
    @SerialName("paused")
    PAUSED,

    /** The block. */
    @SerialName("block")
    BLOCK,

    /** A check-in rests today, and may rest tomorrow too: no easy day is offered or promised yet. */
    @SerialName("rest")
    REST,

    /** The runner has none: they may start one. */
    @SerialName("offer")
    OFFER,

    /** It starts tomorrow. */
    @SerialName("tomorrow")
    TOMORROW
}

/**
 * The [plan] as Today showed it on [day], and today's [view], which can be of another day just past midnight. Until it is
 * [settled] the plan is the saved one, without what a break or a deload eased.
 */
data class RaceShown(val view: TodayAdaptation?, val plan: TrainingPlan?, val day: String, val settled: Boolean) {
    /** The view of [today], once the plan is of that day too: a part that is a day behind says nothing of today's session. */
    fun viewOn(today: String): TodayAdaptation? = view?.takeIf { it.date == today && day == today }

    /** The sessions of [date] can show: a day behind us always, today with its own view, a later one unless it may still be eased. */
    fun knows(date: String, today: String): Boolean = when {
        date < today -> true
        date == today -> settled && viewOn(today) != null
        else -> settled
    }

    companion object {
        /** From Today's [picture] and the [view] it was made with. */
        fun of(view: TodayAdaptation?, picture: DayPicture) =
            RaceShown(view, picture.planToRun(), picture.data.today, view == null || picture.settled)
    }
}

/** What the pages before the race are put together from. */
class RaceAheadParts
@Suppress("LongParameterList") // the race's parts, one argument each
constructor(
    /** The saved plan. */
    val plan: TrainingPlan,
    /** YYYY-MM-DD of the race. */
    val raceDate: String,
    val today: String,
    /** The day the pages are of: [today], or still race day while the race goes on past midnight ([RaceHubs.goesOn]). */
    val day: String = today,
    val cockpit: RaceCockpit,
    val inputs: RacePlanInputs,
    /** [RaceBasis.pace]; null without a time to pace for. */
    val paced: PacedRace?,
    val fuel: FuelHub,
    /** The runner's changes to the race-week list. */
    val checklist: List<RaceChecklistEdit>,
    val progress: PlanProgress?,
    val kept: CheckInHoldState,
    val shown: RaceShown,
    val imperial: Boolean,
    /** Training is stopped. */
    val halted: Boolean = kept.stopped
)

/**
 * The goal race from every side, the one copy both apps use: which state it is in, and what of each part a check-in leaves.
 * The platform only reads the rows.
 */
object RaceHubs {
    /**
     * Whether the page is about a race that is behind the runner. On race day it turns to recovery as soon as the race is known
     * to be over.
     */
    fun isOver(raceDate: String, today: String, inputs: RacePlanInputs, finish: RaceFinish?): Boolean =
        today > raceDate || (today == raceDate && (finish?.fullDistance == true || inputs.outcome != null))

    /** The race may go on past midnight: the runner tapped the start, and nothing says yet how it went. */
    fun canGoOn(raceDate: String, today: String, inputs: RacePlanInputs, finish: RaceFinish?): Boolean =
        today > raceDate && inputs.startedAt != null && inputs.outcomeWith(finish) == null

    /**
     * A race that was on at midnight is still on at [nowEpochSec] (#1325): the pages about it stay those of race day until its
     * clock stops, by the [pacing] race day shows, or until the runner says how it went or their run of it is found. A planned
     * start is not enough, and nothing goes on when a check-in [stops] it ([stopsRace]).
     */
    @Suppress("LongParameterList") // everything the answer depends on
    fun goesOn(
        raceDate: String,
        today: String,
        inputs: RacePlanInputs,
        finish: RaceFinish?,
        pacing: RaceDayModel?,
        nowEpochSec: Long,
        stops: Boolean
    ): Boolean {
        if (stops || !canGoOn(raceDate, today, inputs, finish)) return false
        // The zone is only for a planned start: a tap is an instant.
        val clock = RaceClocks.at(RaceClocks.startOf(inputs, TimeZone.UTC), nowEpochSec, pacing, fuel = null)
        return clock.phase == RaceClockPhase.RUNNING
    }

    /** Before the race; null when [RaceAheadParts.plan] has none. */
    fun ahead(p: RaceAheadParts): RaceHub.Ahead? {
        val shown = p.shown.plan?.takeIf { it.id == p.plan.id } ?: p.shown.view?.plan ?: p.plan
        val week = RaceWeekScreens.build(p.day, shown, p.checklist, p.fuel.model) ?: return null
        val hold = p.kept.raceHold(p.plan, p.raceDate, p.today)
        val noTargets = p.halted || hold?.coversRace == true
        return RaceHub.Ahead(
            cockpit = p.cockpit,
            inputs = p.inputs,
            week = week,
            fuel = p.fuel,
            outcome = p.paced?.outcome.takeUnless { noTargets },
            target = p.paced?.target.takeUnless { noTargets },
            // The saved session might be one today's rules take out or ease: better none than a wrong one.
            // When the view failed, the later days stay as saved on purpose, as in DayPicture.weekPlan and the Plan tab.
            sessions = RaceWeekScreens.sessions(shown, p.progress, week.week, p.day, p.imperial)
                .filterKeys { p.shown.knows(it, p.today) },
            // Past midnight the view is of a day that is not on the page.
            todayWas = p.shown.viewOn(p.today)?.takeIf { p.day == p.today }?.let { view ->
                val now = view.copy(today = view.today?.let { shown.sessionsOn(p.today) })
                RaceWeekScreens.changedFrom(now, p.plan, shown, p.progress, p.imperial)
            },
            halted = p.halted,
            hold = hold
        )
    }

    /** After the race of [plan]; [recovery] is [recoveryOn], null when the runner has no block. */
    @Suppress("LongParameterList") // everything the page is worked out from
    fun passed(
        plan: TrainingPlan,
        raceDate: String,
        inputs: RacePlanInputs,
        finish: RaceFinish?,
        recovery: RecoveryModel?,
        rests: Boolean,
        halted: Boolean
    ): RaceHub.Passed {
        val outcome = inputs.outcomeWith(finish)
        return RaceHub.Passed(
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

    /** The engine's [block] with today as Today has it and the days ahead as the check-ins leave them. */
    fun recoveryOn(block: RecoveryModel, now: DayPicture, plan: TrainingPlan): RecoveryModel =
        block.asToday(now.answer, held = now.painHold != null).within(now.hold, plan, now.data.today)
}

/** What Today may offer to run, with a rest day where its answer is one: a pain check-in can rest a day it cannot re-plan. */
private fun DayPicture.planToRun(): TrainingPlan? {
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
