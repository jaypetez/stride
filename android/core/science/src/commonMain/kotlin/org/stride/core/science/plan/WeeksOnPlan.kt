package org.stride.core.science.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys

/*
 * Weeks on plan (#1114): how many weeks in a row the runner did what the plan asked. Mirrors
 * packages/core/src/coach/weeks-on-plan.ts, pinned by weeks-on-plan.json; the rule in words is there and in
 * docs/science/daniels.md#weeks-on-plan. Only sessions left out are counted, so doing more than the plan never helps.
 */

/** Sessions left out that end a run of weeks: one a week never does. Engineering default. */
const val WEEK_BREAKING_MISSES = 2

/** Days of a week the plan must cover for the week to be judged at all. Engineering default. */
const val WEEK_MIN_PLAN_DAYS = 4

/** One past day of a plan: how many sessions it asked for did not happen, or are not known yet. */
@Serializable
data class PlanDayRecord(
    /** YYYY-MM-DD. */
    val date: String,
    val missed: Int,
    /** Not known yet: no sync since that day. */
    val open: Int
)

/** Mirrors weeks-on-plan.ts#WeeksOnPlanInput; for [planDayRecords] a plan is needed and [earlier] is not read. */
@Serializable
data class WeeksOnPlanInput(
    /** The saved plan; without one there is nothing to say. */
    val plan: TrainingPlan?,
    val progress: PlanProgress? = null,
    /** Today, local. Only the days before it are judged. */
    val asOf: String,
    /** The day of the last sync: a session the matcher calls missed on or after it may still turn up. */
    val syncedOn: String? = null,
    /** Days nothing can be left out on: held for illness or pain, stopped, or eased for any reason. */
    val excusedDates: Set<String> = emptySet(),
    /** The easy days after a break the plan was eased for: excused only in a week with a session of [plan] done. */
    val comebackDates: Set<String> = emptySet(),
    /** Before this day nobody noted which days were eased: a session left out then is unknown, never missed. */
    val easingKnownFrom: String? = null,
    /** Days with a run. Only read for the days of [earlier] that were still open. */
    val runDates: Set<String> = emptySet(),
    /** Kept records of plans that were changed, replaced or deleted. */
    val earlier: List<PlanDayRecord> = emptyList(),
    /**
     * Weeks judged before, whose days are not kept any more: they stay as they were. One that is not over by [asOf] was
     * judged under a wrong clock and is ignored.
     */
    val settled: List<PlanWeekOutcome> = emptyList()
)

@Serializable
enum class PlanWeekState {
    @SerialName("kept")
    KEPT,

    @SerialName("not_kept")
    NOT_KEPT,

    /** It depends on days that have not been synced yet. */
    @SerialName("waiting")
    WAITING,

    /** The plan covered too few of its days, or a plan was replaced before a sync could tell. */
    @SerialName("not_counted")
    NOT_COUNTED
}

/** [weekStart] is a Monday (YYYY-MM-DD). */
@Serializable
data class PlanWeekOutcome(val weekStart: String, val state: PlanWeekState)

@Serializable
data class WeeksOnPlan(
    val asOf: String,
    /** Weeks kept in a row, up to the last week that is over. */
    val current: Int,
    /** Every week kept so far; it never goes down. */
    val total: Int,
    /** The plan covers today: this week is under way and not judged. */
    val inProgress: Boolean,
    /** The last week that is over waits for a sync. */
    val waiting: Boolean,
    /** Weeks that are over with a plan in them, oldest first. */
    val weeks: List<PlanWeekOutcome>
)

private fun TrainingPlan.dates(): List<String> = weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) } }

/** The days of this plan that ask for nothing: its holds, and race week. */
private fun TrainingPlan.asksNothing(date: String): Boolean {
    val race = goal.date?.takeIf { kind != PlanKind.BUILD }?.let(DateKeys::toDateKey)
    return holds.orEmpty().any { date in it.from..it.to } ||
        (race != null && date in DateKeys.addDays(race, -RACE_WEEK_DAYS)..race)
}

/** The past days of the input's plan, from the day it was made. Mirrors weeks-on-plan.ts#planDayRecords. */
fun planDayRecords(input: WeeksOnPlanInput): List<PlanDayRecord> {
    val plan = input.plan ?: return emptyList()
    val asOf = DateKeys.toDateKey(input.asOf)
    val made = DateKeys.toDateKey(plan.createdAt)
    val syncedOn = input.syncedOn?.let(DateKeys::toDateKey)
    val knownFrom = input.easingKnownFrom?.let(DateKeys::toDateKey)
    val statuses = input.progress?.takeIf { it.planId == plan.id }?.entries.orEmpty().associate { it.key to it.status }
    val days = plan.dates().filter { it >= made && it < asOf }.associateWithTo(mutableMapOf()) { PlanDayRecord(it, 0, 0) }
    val sessions = planSessions(plan)
    fun isDone(key: String) = statuses[key].let { it == PlanSessionStatus.COMPLETED || it == PlanSessionStatus.PARTIAL }
    val weeksBack = sessions.filter { isDone(it.key) }.mapTo(mutableSetOf()) { weekStartOf(it.date) }
    val excused = input.excusedDates + input.comebackDates.filter { weekStartOf(it) in weeksBack }
    for (s in sessions) {
        val day = days[s.date]
        val status = statuses[s.key]
        // Progress only knows runs, so cross-training cannot be judged.
        val asked = s.session.type != WorkoutType.CROSS_TRAINING && s.date !in excused && !plan.asksNothing(s.date)
        if (day == null || isDone(s.key) || !asked) continue
        val known = knownFrom == null || s.date >= knownFrom
        val synced = syncedOn != null && s.date < syncedOn
        val missed = known && (status == PlanSessionStatus.SKIPPED || (status == PlanSessionStatus.MISSED && synced))
        days[s.date] = if (missed) day.copy(missed = day.missed + 1) else day.copy(open = day.open + 1)
    }
    return days.values.sortedBy { it.date }
}

/**
 * One record per day, oldest first. Two records of one day are two versions of the plan, or a run that arrived late: the
 * one with less left out counts, so changing a plan never turns a kept day into a missed one. Mirrors
 * weeks-on-plan.ts#mergePlanDays.
 */
fun mergePlanDays(a: List<PlanDayRecord>, b: List<PlanDayRecord>): List<PlanDayRecord> = (a + b)
    .groupBy { it.date }
    .map { (_, same) -> same.minWith(compareBy({ it.missed + it.open }, { it.open })) }
    .sortedBy { it.date }

/** [syncable] is the first day the next sync can still say something about; null before the first sync. */
private fun stateOf(days: List<PlanDayRecord>, syncable: String?): PlanWeekState {
    val missed = days.sumOf { it.missed }
    return when {
        days.size < WEEK_MIN_PLAN_DAYS -> PlanWeekState.NOT_COUNTED
        missed >= WEEK_BREAKING_MISSES -> PlanWeekState.NOT_KEPT
        missed + days.sumOf { it.open } < WEEK_BREAKING_MISSES -> PlanWeekState.KEPT
        days.any { it.open > 0 && (syncable == null || it.date >= syncable) } -> PlanWeekState.WAITING
        else -> PlanWeekState.NOT_COUNTED
    }
}

/** The weeks that are over by the input's day with a plan in them, oldest first; also without a plan now. Mirrors weeks-on-plan.ts. */
fun planWeekOutcomes(input: WeeksOnPlanInput): List<PlanWeekOutcome> {
    val thisWeek = weekStartOf(DateKeys.toDateKey(input.asOf))
    val settled = input.settled.filter { it.weekStart < thisWeek }
    val judged = settled.mapTo(mutableSetOf()) { it.weekStart }
    // The matcher will not look at an earlier plan again: a run on a day it left open settles that day.
    val earlier = input.earlier.map { if (it.date in input.runDates) it.copy(open = 0) else it }
    // An open day from before this is not waiting for a sync any more: nothing will tell.
    val syncable = input.syncedOn?.let { DateKeys.addDays(it, -MATCH_WINDOW_DAYS) }
    val weeks = mergePlanDays(earlier, planDayRecords(input))
        .map { if (it.date in input.excusedDates) it.copy(missed = 0, open = 0) else it }
        .groupBy { weekStartOf(it.date) }
        .filterKeys { it < thisWeek }
        .filterKeys { it !in judged }
        .map { (start, days) -> PlanWeekOutcome(start, stateOf(days, syncable)) }
    return (weeks + settled).sortedBy { it.weekStart }
}

/** The weeks on plan as of the input's day; null without a plan, or before there is anything to say. Mirrors weeks-on-plan.ts. */
fun weeksOnPlan(input: WeeksOnPlanInput): WeeksOnPlan? {
    val plan = input.plan ?: return null
    val asOf = DateKeys.toDateKey(input.asOf)
    val weeks = planWeekOutcomes(input)
    val kept = weeks.count { it.state == PlanWeekState.KEPT }
    val inProgress = asOf in plan.dates()
    val waiting = weeks.lastOrNull { it.state != PlanWeekState.NOT_COUNTED }?.state == PlanWeekState.WAITING
    if (!inProgress && !waiting && kept == 0) return null
    val sinceBroken = weeks.takeLastWhile { it.state != PlanWeekState.NOT_KEPT }
    return WeeksOnPlan(asOf, sinceBroken.count { it.state == PlanWeekState.KEPT }, kept, inProgress, waiting, weeks)
}
