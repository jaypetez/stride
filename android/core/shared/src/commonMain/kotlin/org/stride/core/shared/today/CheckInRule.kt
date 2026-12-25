package org.stride.core.shared.today

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_MAX_MIN
import org.stride.core.science.plan.ILLNESS_SYSTEMIC_EASY_MAX_MIN
import org.stride.core.science.plan.danielsWeekTotals
import org.stride.core.science.plan.easyInstead
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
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
 * with the same kind of limit.
 */
fun IllnessKind.allows(next: WorkoutSuggestion, phase: CheckInPhase? = null): Boolean = when (this) {
    IllnessKind.NONE -> true

    IllnessKind.CARDIAC -> false

    IllnessKind.SYSTEMIC ->
        next.type == WorkoutType.REST ||
            (phase == CheckInPhase.EASY && easyWithin(next, easyMaxMin))

    IllnessKind.ABOVE_NECK -> next.type == WorkoutType.REST || easyWithin(next, easyMaxMin)
}

private fun easyWithin(next: WorkoutSuggestion, maxMin: Int): Boolean =
    (next.type == WorkoutType.EASY || next.type == WorkoutType.RECOVERY) &&
        next.targetDurationSec?.let { it <= maxMin * SECONDS_PER_MINUTE } == true

/** Why a suggestion was eased. It may reach a home screen, so it names no symptom. Mirrors check-in-hold.ts#EASY_FOR_NOW. */
const val EASY_FOR_NOW = "Easy running only for now."

/**
 * [next] as this illness leaves it in [phase] of its hold: itself where the rule [allows] it, an easy run in its place on
 * a day for easy running, else null (nothing to suggest). Every surface that shows a suggestion uses it, so the card
 * "Easy running only" and the workout beside it agree. Mirrors check-in-hold.ts#suggestionInHold.
 */
fun IllnessKind.suggestionInHold(next: WorkoutSuggestion, phase: CheckInPhase? = null): WorkoutSuggestion? {
    val easyDay = this == IllnessKind.ABOVE_NECK || (this == IllnessKind.SYSTEMIC && phase == CheckInPhase.EASY)
    return when {
        allows(next, phase) && !(easyDay && isPlannedQuality(next)) -> next

        !easyDay -> null

        else -> easyInstead(next, EASY_FOR_NOW, easyMaxMin.toDouble())
            .takeIf { it.type == WorkoutType.EASY || it.type == WorkoutType.REST }
    }
}

/** Why a held day has no run. These may reach a home screen too, so they name no symptom. Mirror check-in-hold.ts. */
const val PAUSED_FOR_NOW = "Training is paused."
const val NO_RUNNING_FOR_NOW = "No running for now."

/** Said on a race inside a hold, in place of its targets. Mirror check-in-hold.ts. */
const val NO_RACE_WHILE_PAUSED = "Do not race while training is paused."
const val NO_RACE_FOR_NOW = "Do not race while you are recovering."

/** The planned minutes a session title ends with, e.g. "Race (22 min)": a target too. */
private val TITLE_MINUTES = Regex(""" \(\d+ min\)$""")

/** The race stays in the plan, with its distance (that is the event), but without a pace, a time or steps to chase. */
private fun raceInHold(race: WorkoutSuggestion, phase: CheckInPhase): WorkoutSuggestion {
    val why = if (phase == CheckInPhase.STOPPED) NO_RACE_WHILE_PAUSED else NO_RACE_FOR_NOW
    return WorkoutSuggestion(
        type = race.type,
        title = race.title.replace(TITLE_MINUTES, ""),
        date = race.date,
        targetDistanceM = race.targetDistanceM,
        description = why,
        rationale = why
    )
}

private fun sessionInHold(s: WorkoutSuggestion, symptom: IllnessKind, phase: CheckInPhase): WorkoutSuggestion = when (s.type) {
    WorkoutType.REST -> s

    WorkoutType.RACE -> raceInHold(s, phase)

    else -> {
        val why = if (phase == CheckInPhase.STOPPED) PAUSED_FOR_NOW else NO_RUNNING_FOR_NOW
        symptom.suggestionInHold(s, phase)?.copy(date = s.date)
            ?: makeSession(WorkoutType.REST, 0.0, thresholdFromSession(s), date = s.date, rationale = why)
    }
}

/**
 * [plan] as [hold] leaves it, worked out from the hold alone: every day it still covers from [today] on is rested or
 * eased, and a stop, which no date ends, covers all of them. A surface can always show it, also when the adapted plan of
 * today is missing or failed, and it never undoes what that plan already eased. A day with a session the runner has
 * already run ([ran], session keys) stays. For showing only: the saved plan never changes. Mirrors
 * check-in-hold.ts#planInHold.
 */
fun planInHold(plan: TrainingPlan, hold: CheckInHold?, today: String, ran: Set<String> = emptySet()): TrainingPlan {
    if (hold == null) return plan
    val from = DateKeys.toDateKey(today)
    val until = hold.until
    val restUntil = hold.restUntil
    val weeks = plan.weeks.map { week ->
        val days = week.days.map { day ->
            val date = planDayDate(plan, week, day)
            val held = date >= from && (until == null || date <= until)
            if (!held || day.sessions.indices.any { sessionKey(date, it) in ran }) {
                day
            } else {
                val phase = when {
                    hold.phase == CheckInPhase.STOPPED -> CheckInPhase.STOPPED
                    restUntil == null || date > restUntil -> CheckInPhase.EASY
                    else -> CheckInPhase.REST
                }
                day.copy(sessions = day.sessions.map { sessionInHold(it, hold.symptom, phase) })
            }
        }
        if (days == week.days) week else danielsWeekTotals(week.copy(days = days))
    }
    return plan.copy(weeks = weeks)
}
