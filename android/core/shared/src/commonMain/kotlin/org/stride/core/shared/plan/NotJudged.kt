package org.stride.core.shared.plan

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.localDate

private const val DAYS_PER_WEEK = 7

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

/**
 * The days of the week from [monday] when the log no longer says which of them were eased: it keeps them for [CHECK_IN_DAYS], and a
 * runner who deletes their answers deletes them too ([PlanDayLog.forgetting]). Such a week is not compared with the plan, whether or
 * not a day of it was eased, so this tells nothing about one. None while the days are still known.
 */
fun PlanDayLog.forgottenDays(monday: String, today: String): Set<String> {
    val gone = monday < DateKeys.addDays(today, -CHECK_IN_DAYS) || weeks.any { it.weekStart == monday }
    return if (gone) DateKeys.eachDay(monday, DateKeys.addDays(monday, DAYS_PER_WEEK - 1)).toSet() else emptySet()
}

/** The days of [progress] in weeks the log no longer tells of ([forgottenDays]). */
fun PlanDayLog.forgottenIn(progress: PlanProgress, today: String): NotJudged = NotJudged(
    progress.entries.mapTo(mutableSetOf()) { weekStartOf(DateKeys.toDateKey(it.date)) }
        .flatMapTo(mutableSetOf()) { forgottenDays(it, today) }
)

/**
 * This for showing: nothing that is [NotJudged] counts against the runner. A session run in part reads as done, with what was
 * run, and one not run says nothing. What the runner said themselves stays.
 */
fun PlanProgress.withoutVerdict(not: NotJudged): PlanProgress = copy(
    entries = entries.mapNotNull { e ->
        when {
            e !in not -> e
            e.status == PlanSessionStatus.PARTIAL -> e.copy(status = PlanSessionStatus.COMPLETED)
            else -> e.takeIf { it.status != PlanSessionStatus.MISSED }
        }
    }
)

/**
 * This for showing the weeks of [not], which nothing is known of any more ([forgottenDays]): a run cut short has no mark, neither
 * "Partly done" nor "Done", and a session not run says nothing. What was run still counts.
 */
fun PlanProgress.unmarked(not: NotJudged): PlanProgress = copy(
    entries = entries.mapNotNull { e ->
        when {
            e !in not -> e
            e.status == PlanSessionStatus.PARTIAL -> e.copy(unmarked = true)
            else -> e.takeIf { it.status != PlanSessionStatus.MISSED }
        }
    }
)

/** This for the plan's pages: no verdict on what is [not] judged, nor on the weeks the [log] no longer tells of. */
fun PlanProgress.fair(not: NotJudged, log: PlanDayLog, today: String): PlanProgress =
    withoutVerdict(not).unmarked(log.forgottenIn(this, today))

/** This for the runs list: a run that is [not] judged has no mark, and one of a week long ago none against it. */
fun PlanProgress.forRuns(not: NotJudged, log: PlanDayLog, today: String): PlanProgress =
    without(not).unmarked(log.forgottenIn(this, today))

/** This without what is [not] judged: a run is held against its session only by the rest. */
fun PlanProgress.without(not: NotJudged): PlanProgress = copy(entries = entries.filterNot { it in not })
