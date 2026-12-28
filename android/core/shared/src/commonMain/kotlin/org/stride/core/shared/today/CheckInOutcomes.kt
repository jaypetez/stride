package org.stride.core.shared.today

import org.stride.core.model.CheckInChange
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.describeDay
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.plan.toCheckInOutcome

/**
 * What an illness answer leaves of today, with everything kept applied: "no symptoms" does not end what a pain answer rests
 * or stops, so the card under the answer names no run that Today and the plan do not show. [view] is today's adapted view of
 * the [saved] plan; [progress] as in [over].
 */
fun CheckInHoldState.outcome(
    symptom: CheckInSymptom,
    view: TodayAdaptation,
    saved: TrainingPlan,
    progress: PlanProgress?,
    today: String
): CheckInOutcome {
    val ill = view.toCheckInOutcome(symptom)
    if (ill.halted || painPhase == null || pain?.stopped == true) return ill.withPain(this)
    val held = over(saved, progress, today, view.plan)
    val was = saved.byDate()
    val now = held.plan.byDate()
    val rules = ill.changes.associateBy { it.date }
    val byPain = held.days.filter { (date, day) -> date >= today && day.now != day.planned }.map { (date, day) ->
        // A day that is as the illness and readiness rules left it keeps their reason.
        val same = rules[date]?.takeIf { view.plan?.byDate()?.get(date)?.sessions == day.now }
        val why = day.planned.zip(day.now).firstOrNull { (before, after) -> before != after }?.second?.rationale
        CheckInChange(date, describeDay(was[date]), describeDay(now[date]), same?.reason ?: why.orEmpty())
    }
    val left = now[today]?.sessions.orEmpty().filter { it.type != WorkoutType.REST && it.type != WorkoutType.RACE }
    return ill.copy(
        changes = (ill.changes.filter { it.date !in held.days } + byPain).sortedBy { it.date },
        today = left.map { it.title }
    ).withPain(this)
}

/** This with what a kept pain answer of [hold] adds: its stop in place of any run, or its advice. */
fun CheckInOutcome.withPain(hold: CheckInHoldState): CheckInOutcome {
    val advice = hold.pain?.advice
    return when {
        halted -> this
        hold.pain?.stopped == true -> copy(halted = true, reasons = advice?.messages.orEmpty(), changes = emptyList(), today = emptyList())
        advice == null || advice.level == PainLevel.CLEAR -> this
        else -> copy(reasons = (reasons + advice.messages).distinct())
    }
}

private fun TrainingPlan.byDate(): Map<String, PlanDay> =
    weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) to it } }.toMap()
