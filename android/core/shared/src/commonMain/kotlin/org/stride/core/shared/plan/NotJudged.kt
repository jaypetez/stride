package org.stride.core.shared.plan

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.shared.metrics.localDate

/**
 * What nothing may be held against the plan (#1269): the [days] that are over and on which a check-in, or tired readings, asked
 * for less than the plan, and the [runs] (activity ids) that started on them.
 */
data class NotJudged(val days: Set<String> = emptySet(), val runs: Set<String> = emptySet()) {
    /** Also a run of such a day that the matcher gave to a session of the day before or after. */
    operator fun contains(entry: PlanProgressEntry): Boolean = entry.date in days || entry.activityId in runs

    /** The days whose sessions a review leaves out: [days], and the day of a session that one of their runs was given to. */
    fun daysIn(progress: PlanProgress?): Set<String> = days + progress?.entries.orEmpty().filter { it in this }.map { it.date }

    companion object {
        /** The days of [held] before [today], with the runs of [activities] that started on them. */
        fun of(held: Set<String>, today: String, activities: List<Activity>, zone: TimeZone): NotJudged {
            val days = held.filterTo(mutableSetOf()) { it < today }
            return NotJudged(days, activities.filter { it.localDate(zone) in days }.mapTo(mutableSetOf()) { it.id.toString() })
        }
    }
}

/** This without what is [not] judged: a run is held against its session only by the rest. */
fun PlanProgress.without(not: NotJudged): PlanProgress = copy(entries = entries.filterNot { it in not })
