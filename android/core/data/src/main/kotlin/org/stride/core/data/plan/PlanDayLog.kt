package org.stride.core.data.plan

import kotlinx.serialization.Serializable
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanWeekOutcome
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.WeeksOnPlanInput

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
    /** Days no session can be left out on: held, stopped, eased for any reason, or without a plan because it was deleted for a while. */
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

    /** The engine's input for [plan] on [today]. */
    internal fun input(plan: TrainingPlan?, progress: PlanProgress?, today: String, runDates: Set<String>) = WeeksOnPlanInput(
        plan = plan,
        progress = progress,
        asOf = today,
        syncedOn = syncedOn,
        excusedDates = excused,
        easingKnownFrom = since ?: today,
        runDates = runDates,
        earlier = days,
        settled = weeks
    )

    /**
     * This without the days of the weeks from before [until]: of those, only [outcomes] stay. A week that waits for a sync
     * keeps its days, unless they are from before [oldest].
     */
    internal fun settling(outcomes: List<PlanWeekOutcome>, until: String, oldest: String): PlanDayLog {
        val known = weeks.mapTo(mutableSetOf()) { it.weekStart }
        val over = outcomes.filter { it.weekStart < until }
        val waiting = over.filter { it.state == PlanWeekState.WAITING && it.weekStart >= oldest }.mapTo(mutableSetOf()) { it.weekStart }
        val judged = over.filter { it.weekStart !in waiting && it.weekStart !in known }
            .map { if (it.state == PlanWeekState.WAITING) it.copy(state = PlanWeekState.NOT_COUNTED) else it }
        fun stays(date: String) = date >= oldest && weekStartOf(date).let { it >= until || it in waiting }
        return copy(
            days = days.filter { stays(it.date) },
            excused = excused.filterTo(mutableSetOf(), ::stays),
            weeks = weeks + judged
        )
    }

    /** This with the day of [view], when it stops, rests or eases what was planned, and with the [held] days. */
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
