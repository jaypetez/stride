package org.stride.core.shared.today

import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.PainDays

/**
 * The days before [today] that what is kept of the check-ins held, stopped or eased: the days of an illness, those it hurt, and
 * the stages of a pain answer. A review of a past week holds no session of such a day against the runner. A day is only here
 * while its answer, or its dates, are kept: `PlanDayLog.forgottenDays` says which weeks are too old for that.
 */
fun CheckInAnswers.heldBefore(today: String): Set<String> {
    val yesterday = DateKeys.addDays(today, -1)
    // As its days would be kept once another answer replaces it.
    val ill = sickDaysAfter(illness.sick, illness.answer, next = null, today).map { PainDays(it.from, it.to) }
    val given = pain.answer
    val sore = pain.days + given?.hurt.orEmpty() + given?.stages.orEmpty().map { PainDays(it.from, it.to) } +
        // A warning sign stops training until the next answer.
        listOfNotNull(given?.takeIf { it.halted }?.let { PainDays(it.date, null) })
    return (ill + sore).flatMapTo(mutableSetOf()) { span ->
        generateSequence(span.from) { DateKeys.addDays(it, 1) }.takeWhile { it <= minOf(span.to ?: yesterday, yesterday) }
    }
}
