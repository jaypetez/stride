package org.stride.core.shared.plan

import org.stride.core.science.plan.EXTRA_LONG_RUN_BREAK_RUNS
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.gapBand
import org.stride.core.science.plan.heldAfterGap
import org.stride.core.science.util.DateKeys

/**
 * The last day of the last break the kept [days] of earlier plans tell of, with the easy days after it, by the rule for
 * longer long runs (#1219): [EXTRA_LONG_RUN_BREAK_RUNS] planned runs in a row that did not happen. One that is not known yet
 * counts too: unknown means wait. A run on one of [runDates] ends it; one that is not over lasts up to yesterday. Null
 * without a break. Days off without a plan show in the runs.
 */
fun lastLongRunBreak(days: List<PlanDayRecord>, runDates: Set<String>, today: String): String? {
    val left = days.filter { it.date < today }.associate { it.date to it.missed + it.open }
    var last: String? = null
    var missed = 0
    var first: String? = null
    fun close(next: String, ongoing: Boolean) {
        val from = first
        if (from != null && missed >= EXTRA_LONG_RUN_BREAK_RUNS) {
            val to = DateKeys.addDays(next, -1)
            val off = DateKeys.daysBetween(from, to) + 1
            last = heldAfterGap(TrainingGap(off, gapBand(off), from, to, ongoing, emptyList()))?.to ?: to
        }
        missed = 0
        first = null
    }
    for (date in (left.keys + runDates.filter { it < today }).sorted()) {
        val gone = left[date] ?: 0
        when {
            date in runDates -> close(date, ongoing = false)

            gone > 0 -> {
                missed += gone
                first = first ?: date
            }
        }
    }
    close(today, ongoing = today !in runDates)
    return last
}
