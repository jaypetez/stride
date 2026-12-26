package org.stride.core.data.plan

import kotlinx.serialization.Serializable
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanWeekOutcome
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.WeeksOnPlanInput
import org.stride.core.shared.plan.comebackBreaks

/**
 * What the weeks on plan need and the saved plan cannot tell (#1114): it changes, and what a day was eased to is never
 * saved. Dates and counts only. Next to the plan, [excused] would still show which days were held for illness or pain,
 * so the log is kept as the check-in is: in its own file on this phone ([PlanDays]), never exported, and for as long
 * (ADR 0011). After that only how a week went is left ([settling]).
 */
@Serializable
data class PlanDayLog(
    /** The past days of plans that were changed, replaced or deleted since. */
    val days: List<PlanDayRecord> = emptyList(),
    /**
     * Days no session can be left out on: held, stopped, eased, or without a plan because it was deleted for a while. The
     * easy days of a comeback are only here when they are not in the plan, whose own log has the breaks ([comebackBreaks]).
     */
    val excused: Set<String> = emptySet(),
    /** Weeks whose days are gone from here, as they were judged. */
    val weeks: List<PlanWeekOutcome> = emptyList(),
    /** The day of the last sync. */
    val syncedOn: String? = null,
    /** The first day this log was kept: what was eased before it is not known, on a new phone or after an update. */
    val since: String? = null
) {
    /** The first day whose runs [input] needs; null when it needs none. */
    internal val firstRunDate: String? get() = days.filter { it.open > 0 }.minOfOrNull { it.date }

    /** The engine's input for the plan [stored] on [today]. */
    internal fun input(stored: StoredPlan?, progress: PlanProgress?, today: String, runDates: Set<String>) = WeeksOnPlanInput(
        plan = stored?.plan,
        progress = progress,
        asOf = today,
        syncedOn = syncedOn,
        excusedDates = excused,
        breaks = stored?.adaptation.comebackBreaks(),
        easingKnownFrom = since ?: today,
        runDates = runDates,
        earlier = days,
        settled = weeks
    )

    /**
     * This without the days from before [oldest], or with [all] those of every week that is over by [today]: of those weeks,
     * only [outcomes] stay. A week that waits for a sync keeps its days, unless they are from before [oldest]. What was
     * noted of days and weeks still to come goes too: the clock was wrong then.
     */
    internal fun settling(outcomes: List<PlanWeekOutcome>, today: String, oldest: String, all: Boolean): PlanDayLog {
        val thisWeek = weekStartOf(today)
        val until = if (all) thisWeek else oldest
        val settled = weeks.filter { it.weekStart < thisWeek }
        val known = settled.mapTo(mutableSetOf()) { it.weekStart }
        val over = outcomes.filter { it.weekStart < until }
        val waiting = over.filter { it.state == PlanWeekState.WAITING && it.weekStart >= oldest }.mapTo(mutableSetOf()) { it.weekStart }
        val judged = over.filter { it.weekStart !in waiting && it.weekStart !in known }
            .map { if (it.state == PlanWeekState.WAITING) it.copy(state = PlanWeekState.NOT_COUNTED) else it }
        fun stays(date: String) = date in oldest..today && weekStartOf(date).let { it >= until || it in waiting }
        return copy(
            days = days.filter { stays(it.date) },
            excused = excused.filterTo(mutableSetOf(), ::stays),
            weeks = settled + judged
        )
    }

    /**
     * This with the day of [view], when it stops, rests or eases what was planned, and with the [held] days. [view] leaves
     * out the easing for a break, which only excuses the days of a comeback among [held].
     */
    internal fun noting(view: TodayAdaptation, held: Collection<String>): PlanDayLog {
        val planned = view.planned.runs()
        val eased = view.halted || (planned.isNotEmpty() && view.today.runs() != planned)
        return copy(excused = excused + held + listOfNotNull(view.date.takeIf { eased }))
    }
}

private fun List<WorkoutSuggestion>?.runs(): List<WorkoutSuggestion> =
    orEmpty().filter { it.type != WorkoutType.REST && it.type != WorkoutType.CROSS_TRAINING }

/** The days from [from] through [to] with a run; none without a [from]. */
internal suspend fun StrideDatabase.runDates(from: String?, to: String): Set<String> {
    if (from == null) return emptySet()
    return activityDao().between(from, to).filter { it.toModel().sport.isRun }.mapTo(mutableSetOf()) { it.localDate }
}
