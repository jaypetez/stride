package org.stride.core.shared.today

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.COMPLETED_MIN_RATIO
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_MAX_MIN
import org.stride.core.science.plan.ILLNESS_SYSTEMIC_EASY_MAX_MIN
import org.stride.core.science.plan.READINESS_EASY_MAX_MIN
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.danielsWeekTotals
import org.stride.core.science.plan.easyInstead
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.sessionKey
import org.stride.core.science.util.DateKeys

private const val SECONDS_PER_MINUTE = 60

/** The longest easy run on a day this illness leaves for easy running, in minutes. */
val IllnessKind.easyMaxMin: Int
    get() = (if (this == IllnessKind.ABOVE_NECK) ILLNESS_ABOVE_NECK_MAX_MIN else ILLNESS_SYSTEMIC_EASY_MAX_MIN).toInt()

/**
 * True when [next], suggested from the training data alone, keeps to the rules `adaptForIllness` gives the plan for
 * this illness: nothing after a cardiac stop, no running below the neck, and only easy running up to
 * [easyMaxMin] min above it. A rest day is fine for any other illness. The one copy both apps use
 * (#1126, #1129).
 *
 * [phase] is where a kept answer's hold stands today (#1134): after a fever's rest days come easy days, as in the plan,
 * with the same kind of limit. [share] is what a pain stage on the same day leaves of it.
 */
fun IllnessKind.allows(next: WorkoutSuggestion, phase: CheckInPhase? = null, share: Double = 1.0): Boolean = when (this) {
    IllnessKind.NONE -> true

    IllnessKind.CARDIAC -> false

    IllnessKind.SYSTEMIC ->
        next.type == WorkoutType.REST ||
            (phase == CheckInPhase.EASY && easyWithin(next, easyMaxMin * share))

    IllnessKind.ABOVE_NECK -> next.type == WorkoutType.REST || easyWithin(next, easyMaxMin * share)
}

private fun easyWithin(next: WorkoutSuggestion, maxMin: Double): Boolean =
    (next.type == WorkoutType.EASY || next.type == WorkoutType.RECOVERY) &&
        next.targetDurationSec?.let { it <= maxMin * SECONDS_PER_MINUTE } == true

/** Why a suggestion was eased. It may reach a home screen, so it names no symptom. Mirrors check-in-hold.ts#EASY_FOR_NOW. */
const val EASY_FOR_NOW = "Easy running only for now."

/**
 * [next] as this illness leaves it in [phase] of its hold: itself where the rule [allows] it, an easy run in its place on
 * a day for easy running, else null (nothing to suggest). Every surface that shows a suggestion uses it, so the card
 * "Easy running only" and the workout beside it agree. [share] is what a pain stage on the same day leaves of each run: the
 * longest run is the illness's minutes times it, and a run already within that is not shortened again. The one place the
 * limit is applied. Mirrors check-in-hold.ts#suggestionInHold.
 */
fun IllnessKind.suggestionInHold(next: WorkoutSuggestion, phase: CheckInPhase? = null, share: Double = 1.0): WorkoutSuggestion? {
    val easyDay = this == IllnessKind.ABOVE_NECK || (this == IllnessKind.SYSTEMIC && phase == CheckInPhase.EASY)
    return when {
        allows(next, phase, share) && !(easyDay && isPlannedQuality(next)) -> next

        !easyDay -> null

        else -> easyInstead(next, EASY_FOR_NOW, easyMaxMin * share)
            .takeIf { it.type == WorkoutType.EASY || it.type == WorkoutType.REST }
    }
}

/** Why a held day has no run. These may reach a home screen too, so they name no symptom. Mirror check-in-hold.ts. */
const val PAUSED_FOR_NOW = "Training is paused."
const val NO_RUNNING_FOR_NOW = "No running for now."

/** Said on a race inside a hold, in place of its targets. Mirror check-in-hold.ts. */
const val NO_RACE_WHILE_PAUSED = "Do not race while training is paused."
const val NO_RACE_FOR_NOW = "Do not race while you are recovering."

/** The same on a day a pain check-in holds. It may outlive the answer and reach a home screen, so it does not name it. */
const val NO_RACE_ASK_FIRST = "Do not race while you are recovering. Ask a professional before you race."

/** The planned minutes a session title ends with, e.g. "Race (22 min)": a target too. */
private val TITLE_MINUTES = Regex(""" \(\d+ min\)$""")

/** [s]'s title on a held day: a race without the minutes to chase. */
internal fun titleInHold(s: WorkoutSuggestion): String =
    if (s.type == WorkoutType.RACE) s.title.replace(TITLE_MINUTES, "") else s.title

/** The race stays in the plan, with its distance (that is the event), but without a pace, a time or steps to chase. */
internal fun raceInHold(race: WorkoutSuggestion, phase: CheckInPhase): WorkoutSuggestion =
    raceWithoutTargets(race, if (phase == CheckInPhase.STOPPED) NO_RACE_WHILE_PAUSED else NO_RACE_FOR_NOW)

/** [raceInHold] on a day of a pain stage. */
internal fun raceInPain(race: WorkoutSuggestion): WorkoutSuggestion = raceWithoutTargets(race, NO_RACE_ASK_FIRST)

private fun raceWithoutTargets(race: WorkoutSuggestion, why: String): WorkoutSuggestion = WorkoutSuggestion(
    type = race.type,
    title = titleInHold(race),
    date = race.date,
    targetDistanceM = race.targetDistanceM,
    description = why,
    rationale = why
)

/** [s] on a day of an illness hold in [phase]; [share] as in [suggestionInHold]. */
internal fun sessionInHold(
    s: WorkoutSuggestion,
    symptom: IllnessKind,
    phase: CheckInPhase,
    share: Double
): WorkoutSuggestion = when (s.type) {
    WorkoutType.REST -> s

    WorkoutType.RACE -> raceInHold(s, phase)

    else -> {
        val why = if (phase == CheckInPhase.STOPPED) PAUSED_FOR_NOW else NO_RUNNING_FOR_NOW
        symptom.suggestionInHold(s, phase, share)?.copy(date = s.date)
            ?: makeSession(WorkoutType.REST, 0.0, thresholdFromSession(s), date = s.date, rationale = why)
    }
}

/** What this hold leaves of [date], a day it covers. */
internal fun CheckInHold.phaseOn(date: String): CheckInPhase = when {
    phase == CheckInPhase.STOPPED -> CheckInPhase.STOPPED
    restUntil == null || date > restUntil -> CheckInPhase.EASY
    else -> CheckInPhase.REST
}

/** What a pain check-in saved in this plan leaves of each run on [date]; 1 without one. */
internal fun TrainingPlan.painShare(date: String): Double = painStage(date)?.share ?: 1.0

/** The pain stage saved in this plan that covers [date], also after its answer was deleted; null without one. */
private fun TrainingPlan.painStage(date: String): PlanHold? = holdOn(holds.orEmpty().filter { it.cause == PlanHoldCause.PAIN }, date)

/**
 * This plan with every race from [today] on that falls on a day of a pain stage in the [saved] one without its targets.
 * Saving the eased plan rests or eases the runs but leaves a race as it was: it stays in the plan, and nobody is sent to
 * it. A day already run ([ran], session keys) stays. For showing only.
 */
fun TrainingPlan.withRacesHeld(saved: TrainingPlan, today: String, ran: Set<String> = emptySet()): TrainingPlan {
    if (saved.holds.orEmpty().none { it.cause == PlanHoldCause.PAIN && it.to >= today }) return this
    return copy(
        weeks = weeks.map { week ->
            val days = week.days.map { day ->
                val date = planDayDate(this, week, day)
                val held = date >= today && saved.painStage(date) != null && day.sessions.indices.none { sessionKey(date, it) in ran }
                if (held) day.copy(sessions = day.sessions.map { if (it.type == WorkoutType.RACE) raceInPain(it) else it }) else day
            }
            if (days == week.days) week else danielsWeekTotals(week.copy(days = days))
        }
    )
}

/**
 * This plan on [today], a day of low readiness that a pain stage covers: no run is longer than the readiness rule's own easy
 * run, and a stage that is already in the [saved] plan takes its share of that. The readiness rule itself only looks at hard
 * sessions, and saving the eased plan makes today's an easy one: without this the run would get longer by saving. A day
 * already run ([ran], session keys) stays.
 */
fun TrainingPlan.easedOnLowReadiness(saved: TrainingPlan, today: String, ran: Set<String> = emptySet()): TrainingPlan {
    val most = READINESS_EASY_MAX_MIN * saved.painShare(today)
    fun ease(s: WorkoutSuggestion): WorkoutSuggestion {
        val stays = s.type == WorkoutType.REST || s.type == WorkoutType.RACE || easyWithin(s, most)
        return if (stays) s else easyInstead(s, EASY_FOR_NOW, most)
    }
    return copy(
        weeks = weeks.map { week ->
            val days = week.days.map { day ->
                val open = planDayDate(this, week, day) == today && day.sessions.indices.none { sessionKey(today, it) in ran }
                if (open) day.copy(sessions = day.sessions.map(::ease)) else day
            }
            if (days == week.days) week else danielsWeekTotals(week.copy(days = days))
        }
    )
}

/**
 * [plan] as [hold] leaves it, worked out from the hold alone: every day it still covers from [today] on is rested or
 * eased, and a stop, which no date ends, covers all of them. A surface can always show it, also when the adapted plan of
 * today is missing or failed, and it never undoes what that plan already eased. A day with a session the runner has
 * already run ([ran], session keys) stays. A pain check-in saved in the plan lowers the longest run by its share on its
 * days. For showing only: the saved plan never changes. Mirrors check-in-hold.ts#planInHold.
 */
fun planInHold(plan: TrainingPlan, hold: CheckInHold?, today: String, ran: Set<String> = emptySet()): TrainingPlan {
    if (hold == null) return plan
    val from = DateKeys.toDateKey(today)
    val until = hold.until
    val weeks = plan.weeks.map { week ->
        val days = week.days.map { day ->
            val date = planDayDate(plan, week, day)
            val held = date >= from && (until == null || date <= until)
            if (!held || day.sessions.indices.any { sessionKey(date, it) in ran }) {
                day
            } else {
                val phase = hold.phaseOn(date)
                val share = plan.painShare(date)
                day.copy(sessions = day.sessions.map { sessionInHold(it, hold.symptom, phase, share) })
            }
        }
        if (days == week.days) week else danielsWeekTotals(week.copy(days = days))
    }
    return plan.copy(weeks = weeks)
}

/** This view with the hold applied to its plan and its sessions: no rule after the illness rule can put a hard day back. */
fun TodayAdaptation.inHold(hold: CheckInHold?, progress: PlanProgress?): TodayAdaptation {
    val plan = plan ?: return this
    if (hold == null) return this
    val held = planInHold(plan, hold, date, ranKeys(plan, progress))
    val day = held.weeks.firstNotNullOfOrNull { w -> w.days.lastOrNull { planDayDate(held, w, it) == date } }
    return copy(plan = held, today = today?.let { day?.sessions ?: it })
}

/**
 * Whether the run matched by this entry was [planned], for the rules of a check-in. [planned] is the saved plan's session: a
 * held race has lost its targets. A run cut short counts. A race matched in part counts only when its distance was covered,
 * or its time when it has no distance: then the effort was low or not measured, and the race is over. Less than that is a
 * warm-up, and the race is still ahead.
 */
internal fun PlanProgressEntry.ran(planned: WorkoutSuggestion?): Boolean = when {
    status == PlanSessionStatus.COMPLETED -> true

    status != PlanSessionStatus.PARTIAL -> false

    planned?.type != WorkoutType.RACE -> true

    else -> {
        val metres = planned.targetDistanceM?.takeIf { it > 0 }
        val target = metres ?: planned.targetDurationSec?.takeIf { it > 0 }
        val actual = if (metres != null) actualDistanceM else actualDurationSec
        target != null && actual != null && actual / target >= COMPLETED_MIN_RATIO
    }
}

/** The sessions of the saved [plan] that were run ([ran]), by key. */
fun ranKeys(plan: TrainingPlan, progress: PlanProgress?): Set<String> {
    val sessions = planSessions(plan).associate { it.key to it.session }
    return progress?.takeIf { it.planId == plan.id }?.entries.orEmpty()
        .filter { it.ran(sessions[it.key]) }
        .mapTo(mutableSetOf()) { it.key }
}
