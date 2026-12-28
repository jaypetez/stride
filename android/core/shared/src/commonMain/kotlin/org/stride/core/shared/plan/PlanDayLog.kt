package org.stride.core.shared.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanWeekOutcome
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.WeeksOnPlanInput
import org.stride.core.science.plan.comebackDates
import org.stride.core.science.plan.mergePlanDays
import org.stride.core.science.plan.planDayRecords
import org.stride.core.science.plan.planWeekOutcomes
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.signals

/** How long the days of a check-in are kept, and those it held with them (ADR 0011). */
const val CHECK_IN_DAYS = 56

/**
 * What the weeks on plan need and the saved plan cannot tell (#1114): it changes, and what a day was eased to is never
 * saved. Dates and counts only. Next to the plan, [excused] would still show which days were held for illness or pain,
 * so the log is kept as the check-in is: in its own file on this phone, never exported, and for as long (ADR 0011). After
 * that only how a week went is left ([settling]). The rules for it are here, for both apps; the platform only stores it.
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
    val firstRunDate: String? get() = days.filter { it.open > 0 }.minOfOrNull { it.date }

    /** The engine's input for the [saved] plan on [today]; [runDates] are the days with a run from [firstRunDate] on. */
    fun input(saved: AdaptPlan?, progress: PlanProgress?, today: String, runDates: Set<String>) = WeeksOnPlanInput(
        plan = saved?.plan,
        progress = progress,
        asOf = today,
        syncedOn = syncedOn,
        excusedDates = excused,
        breaks = saved?.log.comebackBreaks(),
        easingKnownFrom = since ?: today,
        runDates = runDates,
        earlier = days,
        settled = weeks
    )

    /** The past days this log and the [saved] plan tell of together, as [lastLongRunBreak] reads them. */
    fun daysWith(saved: AdaptPlan?, progress: PlanProgress?, today: String): List<PlanDayRecord> =
        mergePlanDays(days, planDayRecords(input(saved, progress, today, emptySet())))

    /** This with its first day, for every change to it: a log starts on the day of the first one. */
    fun begunOn(today: String): PlanDayLog = copy(since = since ?: today)

    /** This with how the past days of the [saved] plan went, before another plan takes its place or it is deleted. */
    fun leaving(saved: AdaptPlan, progress: PlanProgress?, today: String, runDates: Set<String>): PlanDayLog =
        copy(days = mergePlanDays(days, planDayRecords(input(saved, progress, today, runDates))))

    /** The days until [today] that [plan], deleted and now brought back, was gone for asked for nothing. */
    fun withoutPlan(plan: TrainingPlan, today: String): PlanDayLog {
        val made = DateKeys.toDateKey(plan.createdAt)
        val from = days.maxOfOrNull { DateKeys.addDays(it.date, 1) }?.let { maxOf(it, made) } ?: made
        return copy(excused = excused + DateKeys.eachDay(from, DateKeys.addDays(today, -1)))
    }

    /** This once the answer given [today] was taken back as a mistake. [noting] adds the day again when something else holds it. */
    fun takenBack(today: String): PlanDayLog = copy(excused = excused - today)

    /**
     * This without the days that are too old to keep ([CHECK_IN_DAYS]), or with [all] without those of every week that is over,
     * for a runner who is deleting the answers that may have eased them: only how those weeks went is left. [saved] is the
     * plan with its [progress].
     */
    fun forgetting(saved: AdaptPlan?, progress: PlanProgress?, today: String, runDates: Set<String>, all: Boolean): PlanDayLog {
        // Before the log's first day the clock is behind: every week would look as if it had been judged too early.
        if (!all && today < (since ?: today)) return this
        val outcomes = planWeekOutcomes(input(saved, progress, today, runDates))
        return settling(outcomes, today, DateKeys.addDays(today, -CHECK_IN_DAYS), all)
    }

    /**
     * This without the days from before [oldest], or with [all] those of every week that is over by [today]: of those weeks,
     * only [outcomes] stay. A week that waits for a sync keeps its days, unless they are from before [oldest] or, with [all],
     * nothing was ever synced. What was noted of days and weeks still to come goes too: the clock was wrong then.
     */
    private fun settling(outcomes: List<PlanWeekOutcome>, today: String, oldest: String, all: Boolean): PlanDayLog {
        val thisWeek = weekStartOf(today)
        val until = if (all) thisWeek else oldest
        val settled = weeks.filter { it.weekStart < thisWeek }
        val known = settled.mapTo(mutableSetOf()) { it.weekStart }
        val over = outcomes.filter { it.weekStart < until }
        // Without any sync so far there is none to wait for: the runs come in as files, or not at all.
        val waits = !all || syncedOn != null
        val waiting = over.filter { waits && it.state == PlanWeekState.WAITING && it.weekStart >= oldest }
            .mapTo(mutableSetOf()) { it.weekStart }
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
     * out the easing for a break ([withoutBreak]), which only excuses the days of a comeback among [held] ([heldDates]).
     */
    fun noting(view: TodayAdaptation, held: Collection<String>): PlanDayLog {
        val planned = view.planned.runs()
        val eased = view.halted || (planned.isNotEmpty() && view.today.runs() != planned)
        return copy(excused = excused + held + listOfNotNull(view.date.takeIf { eased }))
    }
}

private fun List<WorkoutSuggestion>?.runs(): List<WorkoutSuggestion> =
    orEmpty().filter { it.type != WorkoutType.REST && it.type != WorkoutType.CROSS_TRAINING }

/** This plan for a view of today that does not ease for [gap]; null when that eases nothing. Never to be saved. */
fun AdaptPlan.withoutBreak(gap: TrainingGap): AdaptPlan? =
    if (gap.band == GapBand.NONE) null else copy(log = log.withoutBreak(gap))

/**
 * The days up to the one of [view], today's view of the [saved] plan, on which the check-ins asked for less than the plan. A
 * break excuses by its own rule only (docs/science/daniels.md#weeks-on-plan): the easy days once the runner is back, in a
 * week with a session done. Those saved in the plan are read from its log, the others are here.
 */
fun CheckInHoldState.heldDates(saved: AdaptPlan, progress: PlanProgress?, view: TodayAdaptation): List<String> {
    val since = DateKeys.addDays(view.date, -CHECK_IN_DAYS)
    val hurt = pain?.given?.stages.orEmpty().flatMap { DateKeys.eachDay(maxOf(it.from, since), minOf(it.to, view.date)) }
    val unsaved = saved.log.comebackBreaks(view.gap)
    val back = comebackDates(WeeksOnPlanInput(saved.plan, progress, asOf = view.date, breaks = unsaved)).filter { it <= view.date }
    return signals(since, view.date).map { it.date } + hurt + back + listOfNotNull(view.date.takeIf { stopped })
}
