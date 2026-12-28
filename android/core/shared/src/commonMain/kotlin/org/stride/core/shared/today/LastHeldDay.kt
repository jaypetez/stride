package org.stride.core.shared.today

import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptationLog

/**
 * The last day an illness or pain answer held or hurt, as far as what is kept of them knows it on [today]; null without any.
 * No longer long run (#1219) comes too soon after it, also when the hold itself is over. Both apps ask here.
 */
fun lastHeldDay(answer: CheckInAnswer?, sick: List<SickDays>, pain: PainToday?, sore: List<PainDays>, today: String): String? {
    val ill = answer?.let { a -> checkInHold(a, a.answeredOn)?.let { it.until ?: today } }
    val hurt = (pain?.hurt.orEmpty() + sore).map { it.to ?: today }
    val stages = pain?.given?.stages.orEmpty().map { it.to }
    return (listOfNotNull(ill) + sick.map { it.to } + hurt + stages).maxOrNull()
}

/** The same for everything kept. */
fun CheckInAnswers.lastHeldDay(today: String): String? =
    lastHeldDay(illness.answer, illness.sick, pain.on(today, plan = null), pain.days, today)

/** This with [day] as a day the runner was held back, for a plan that asks for longer long runs (#1219); others stay as they are. */
fun AdaptPlan.heldTo(day: String?): AdaptPlan {
    if (day == null || plan.goal.preferences?.extraLongRuns != true) return this
    val known = log ?: AdaptationLog()
    return copy(log = known.copy(easedUntil = listOfNotNull(known.easedUntil, day).max()))
}
