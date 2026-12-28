package org.stride.core.science.plan

import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType

/*
 * The easier week after each longer marathon long run (#1219), checked and kept in every plan. Mirrors the same functions of
 * packages/core/src/coach/guardrail-daniels.ts and disruptions.ts.
 */

/** Engineering default: the easy runs of a week after a longer long run keep at least this share of their distance. */
private const val RECOVERY_WEEK_MIN_EASY_SHARE = 0.5

/** Bound the loop that eases such a week: its caps shrink with it. */
private const val RECOVERY_WEEK_ITERS = 12
private const val RECOVERY_WEEK_WHY = "Shortened: an easier week follows a longer long run."

/** Repairs aim this many metres under a limit, as DanielsCaps.kt's long-run repair. */
private const val RECOVERY_MARGIN_M = 5.0

/** Whether a long run is over the normal limits of its week of [weeklyM] metres. */
private fun overNormalLong(s: WorkoutSuggestion, weeklyM: Double): Boolean {
    val normal = longRunLimits(weeklyM)
    return s.type == WorkoutType.LONG &&
        (sessionDistanceM(s) > normal.maxM + CAP_TOLERANCE_M || sessionDurationSec(s) > normal.maxSec)
}

private fun hasOverNormalLong(week: PlanWeek, weeklyM: Double) = week.days.any { d -> d.sessions.any { overNormalLong(it, weeklyM) } }

/**
 * The most the week after [week] may hold, metres, when [week] has a longer long run: 90% of it. Null after any other week.
 * A taper week is a recovery week already; the callers leave it out. Mirrors guardrail-daniels.ts#recoveryWeekMaxM.
 */
fun recoveryWeekMaxM(plan: TrainingPlan, week: PlanWeek): Double? {
    val weeklyM = weekVolumeM(week)
    val longer = isExtraLongRunWeek(plan, week) && hasOverNormalLong(week, weeklyM)
    return if (longer) weeklyM * EXTRA_LONG_RUN_NEXT_WEEK_FRACTION else null
}

/** The limit [recoveryWeekMaxM] of [next] after [week] when [next] is over it by more than rounding, else null. */
internal fun overRecoveryWeek(plan: TrainingPlan, week: PlanWeek, next: PlanWeek): Double? {
    val maxM = recoveryWeekMaxM(plan, week) ?: return null
    val slack = EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE / EXTRA_LONG_RUN_NEXT_WEEK_FRACTION
    return maxM.takeIf { next.phase != PlanPhase.TAPER && weekVolumeM(next) > maxM * (1 + slack) }
}

/**
 * Whether the days of [week] that are over ([done]) hold too much by themselves for the week after a longer long run: no run
 * still ahead can mend that. Only a race on another weekday, which draws the weeks from another day, makes one. Mirrors
 * guardrail-daniels.ts#recoveryWeekOver.
 */
internal fun recoveryWeekOver(plan: TrainingPlan, week: PlanWeek, done: (PlanDay) -> Boolean): Boolean {
    val maxM = plan.weeks.find { it.weekNumber == week.weekNumber - 1 }?.let { recoveryWeekMaxM(plan, it) }
    return maxM != null && weekVolumeM(week.copy(days = week.days.filter(done))) > maxM - RECOVERY_MARGIN_M
}

/**
 * [plan] with the days left in a week that holds too much already ([recoveryWeekOver]) no longer and no harder than in [most]:
 * rest when they were rest there. Easing them more would mend nothing, but no step of a re-plan may put running on them. A race
 * stays. Mirrors disruptions.ts#noMoreInFullWeeks.
 */
internal fun noMoreInFullWeeks(
    plan: TrainingPlan,
    most: TrainingPlan,
    asOf: String,
    ran: Map<String, PlanProgressEntry>
): TrainingPlan {
    val old = daysByDate(most)
    val edits = LinkedHashMap<String, Edit>()
    fun race(d: PlanDay?) = d?.sessions.orEmpty().any { it.type == WorkoutType.RACE }
    for (week in plan.weeks) {
        fun kept(d: PlanDay) = !editable(planDayDate(plan, week, d), d, asOf, ran)
        val left = week.days.filterNot(::kept)
        if (left.isEmpty() || !recoveryWeekOver(plan, week, ::kept)) continue
        for (day in left.filterNot(::race)) {
            val date = planDayDate(plan, week, day)
            val planned = old[date]?.day?.takeUnless(::race)?.sessions.orEmpty()
            val sessions = noMoreThanPlanned(day.sessions, planned, keep = planned.isNotEmpty(), whole = false)
            if (sessions !== day.sessions) edits[date] = Edit(sessions, HELD_DAY)
        }
    }
    return if (edits.isEmpty()) plan else applyEdits(plan, edits, asOf, ran)
}

/** Eases one week on its [free] days; with [all], every run gives and not only the easy ones. */
private class WeekEaser(val free: (PlanDay) -> Boolean, val all: Boolean) {
    private fun gives(s: WorkoutSuggestion) =
        s.type == WorkoutType.EASY || s.type == WorkoutType.RECOVERY || (all && isRun(s) && s.type != WorkoutType.RACE)

    private fun edit(w: PlanWeek, f: (WorkoutSuggestion) -> WorkoutSuggestion) =
        w.copy(days = w.days.map { d -> if (free(d)) d.copy(sessions = d.sessions.map(f)) else d })

    private fun givingM(w: PlanWeek) = w.days.filter(free).flatMap { it.sessions }.filter(::gives).sumOf { sessionDistanceM(it) }

    /**
     * [week] shortened to at most [maxM] metres, its quality and long run within the caps of the lighter week. Null when
     * that would take more than half of the easy running, unless [all]: quality then becomes easy running first.
     */
    fun to(week: PlanWeek, maxM: Double): PlanWeek? {
        fun eased(s: WorkoutSuggestion) =
            if (s.type != WorkoutType.RACE && isQuality(s, LOAD_GUARDRAIL_POLICY)) downgradeSessionToEasy(s, RECOVERY_WEEK_WHY) else s
        var out = if (all) edit(week, ::eased) else week
        val least = if (all) 0.0 else givingM(week) * RECOVERY_WEEK_MIN_EASY_SHARE
        var iter = 0
        while (iter++ < RECOVERY_WEEK_ITERS && weekVolumeM(out) - maxM > CAP_TOLERANCE_M) {
            val from = givingM(out)
            val to = from - (weekVolumeM(out) - maxM) - RECOVERY_MARGIN_M
            if (from <= 0 || to < least) return null
            out = withinCaps(edit(out) { if (gives(it) && sessionDistanceM(it) > 0) shorter(it, to, from) else it })
        }
        return out.takeIf { weekVolumeM(it) - maxM <= CAP_TOLERANCE_M }
    }

    private fun shorter(s: WorkoutSuggestion, to: Double, from: Double): WorkoutSuggestion {
        val rationale = if (RECOVERY_WEEK_WHY in s.rationale) s.rationale else "${s.rationale} $RECOVERY_WEEK_WHY"
        return resizeToDistance(s, sessionDistanceM(s) * to / from).copy(rationale = rationale)
    }

    private fun withinCaps(week: PlanWeek): PlanWeek {
        val weeklyM = weekVolumeM(week)
        val limitM = longRunLimits(weeklyM).maxM - RECOVERY_MARGIN_M
        return edit(week) { s ->
            when {
                s.type == WorkoutType.RACE -> s
                s.type != WorkoutType.LONG -> trimSessionToCaps(s, weeklyM).session
                sessionDistanceM(s) > limitM -> capSessionDistance(s, limitM, "to stay within its share of an easier week")
                else -> s
            }
        }
    }
}

/** [week] without its mark, its long run back within the normal limits. */
private fun withNormalLong(week: PlanWeek): PlanWeek {
    var out = week.copy(extraLongRun = null)
    var iter = 0
    while (iter++ < RECOVERY_WEEK_ITERS && hasOverNormalLong(out, weekVolumeM(out))) {
        val weeklyM = weekVolumeM(out)
        val normal = longRunLimits(weeklyM)
        fun capped(s: WorkoutSuggestion): WorkoutSuggestion {
            if (!overNormalLong(s, weeklyM)) return s
            val bySec = sessionDistanceM(s) * normal.maxSec / maxOf(1.0, sessionDurationSec(s))
            return capSessionDistance(s, minOf(normal.maxM, bySec) - RECOVERY_MARGIN_M, "so an easier week can follow")
        }
        out = out.copy(days = out.days.map { d -> d.copy(sessions = d.sessions.map(::capped)) })
    }
    return out
}

/**
 * The easier week after each longer long run, kept or put back. A week that is too long gives up easy running first. When
 * half of that is not enough, the long run goes back to the normal limits and loses its mark; when it is already run, every
 * run left in the week gives. [free] says which days may change. Only shortens and eases. Returns [plan] itself when nothing
 * is over; week totals are the caller's. Mirrors guardrail-daniels.ts#easeWeeksAfterLongRuns.
 */
fun easeWeeksAfterLongRuns(plan: TrainingPlan, free: (PlanWeek, PlanDay) -> Boolean = { _, _ -> true }): RepairResult {
    val fixed = mutableListOf<GuardrailViolation>()
    val weeks = sortedWeeks(plan).toMutableList()
    for (i in 0 until weeks.size - 1) {
        val week = weeks[i]
        val next = weeks[i + 1]
        val maxM = overRecoveryWeek(plan, week, next)
        if (maxM != null && easePair(weeks, i, maxM, free)) {
            val message = "Repaired: week ${next.weekNumber} is easier than week ${week.weekNumber} with its longer long run again."
            fixed += GuardrailViolation(CapRules.LONG_RECOVERY, message, "error", next.weekNumber)
        }
    }
    return if (fixed.isEmpty()) RepairResult(plan, fixed) else RepairResult(plan.copy(weeks = weeks), fixed)
}

/** Puts one pair of weeks right, from index [i]; false when nothing in it can still change. */
private fun easePair(weeks: MutableList<PlanWeek>, i: Int, maxM: Double, free: (PlanWeek, PlanDay) -> Boolean): Boolean {
    val week = weeks[i]
    val next = weeks[i + 1]
    val may = { day: PlanDay -> free(next, day) }
    val longFree = week.days.filter { d -> d.sessions.any { it.type == WorkoutType.LONG } }.all { free(week, it) }
    val eased = WeekEaser(may, all = false).to(next, maxM)
    if (eased == null && longFree) {
        weeks[i] = withNormalLong(week)
        return true
    }
    weeks[i + 1] = eased ?: WeekEaser(may, all = true).to(next, maxM) ?: return false
    return true
}

/** [easeWeeksAfterLongRuns] on the days still ahead of a plan under way. Mirrors disruptions.ts#easeAfterLongRuns. */
internal fun easeAfterLongRuns(plan: TrainingPlan, asOf: String, ran: Map<String, PlanProgressEntry>): TrainingPlan {
    val eased = easeWeeksAfterLongRuns(plan) { week, day -> editable(planDayDate(plan, week, day), day, asOf, ran) }
    if (eased.fixed.isEmpty()) return plan
    val edits = eased.plan.weeks
        .flatMap { w -> w.days.map { planDayDate(eased.plan, w, it) to Edit(it.sessions, "recovery week") } }.toMap()
    val marked = eased.plan.weeks.filter { it.extraLongRun == true }.map { it.weekNumber }.toSet()
    val next = applyEdits(plan, edits, asOf, ran)
    return next.copy(weeks = next.weeks.map { if (it.weekNumber in marked) it else it.copy(extraLongRun = null) })
}
