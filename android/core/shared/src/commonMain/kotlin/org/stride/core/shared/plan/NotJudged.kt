package org.stride.core.shared.plan

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.localDate

private const val DAYS_PER_WEEK = 7

/**
 * What nothing may be held against the plan (#1269): the [days] that are over and on which a check-in, or tired readings, asked
 * for less than the plan, and the [runs] (activity ids) that started on them. [open] is the same for today, when its view was
 * eased, rested or stopped: the day is not over and its answer can still change, so only what would judge a run of today
 * reads it.
 */
data class NotJudged(val days: Set<String> = emptySet(), val runs: Set<String> = emptySet(), val open: NotJudged? = null) {
    /** With today, for the page of a run and the runs list. */
    val withOpen: NotJudged get() = open?.let { NotJudged(days + it.days, runs + it.runs) } ?: this

    /** Also a run of such a day that the matcher gave to a session of the day before or after. */
    operator fun contains(entry: PlanProgressEntry): Boolean = entry.date in days || entry.activityId in runs

    /** The days whose sessions a review leaves out: [days], and the day of a session that one of their runs was given to. */
    fun daysIn(progress: PlanProgress?): Set<String> = days + progress?.entries.orEmpty().filter { it in this }.map { it.date }

    companion object {
        /** The days of [held] until [today], with the runs of [activities] that started on them. */
        fun of(held: Set<String>, today: String, activities: List<Activity>, zone: TimeZone): NotJudged =
            of(held, today, activities.associate { it.id.toString() to it.localDate(zone) })

        /** As [of], from the date each run started on, by activity id. */
        fun of(held: Set<String>, today: String, startedOn: Map<String, String>): NotJudged {
            fun on(days: Set<String>) = NotJudged(days, startedOn.filterValues { it in days }.keys.toSet())
            return on(held.filterTo(mutableSetOf()) { it < today }).copy(open = if (today in held) on(setOf(today)) else null)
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
fun PlanProgress.fair(not: NotJudged, log: PlanDayLog, today: String, plan: TrainingPlan?): PlanProgress =
    withoutVerdictOnToday(not.open, plan).withoutVerdict(not).unmarked(log.forgottenIn(this, today))

/**
 * This for showing: a session of [plan] run in part today reads as done when the day was eased ([open], [NotJudged.open]). A race
 * stays as it is: a warm-up must not read as the race being run.
 */
fun PlanProgress.withoutVerdictOnToday(open: NotJudged?, plan: TrainingPlan?): PlanProgress {
    if (open == null) return this
    val races = plan?.let(::planSessions).orEmpty().filter { it.session.type == WorkoutType.RACE }.mapTo(mutableSetOf()) { it.key }
    val now = withoutVerdict(open).entries.associateBy { it.key }
    return copy(entries = entries.mapNotNull { if (it.key in races) it else now[it.key] })
}

/** This for the runs list: a run that is [not] judged has no mark, also one of today, and one of a week long ago none against it. */
fun PlanProgress.forRuns(not: NotJudged, log: PlanDayLog, today: String): PlanProgress =
    without(not.withOpen).unmarked(log.forgottenIn(this, today))

/** This without what is [not] judged: a run is held against its session only by the rest. */
fun PlanProgress.without(not: NotJudged): PlanProgress = copy(entries = entries.filterNot { it in not })
