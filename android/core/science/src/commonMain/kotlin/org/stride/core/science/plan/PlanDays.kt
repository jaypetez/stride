package org.stride.core.science.plan

import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType

internal class DayAt(val week: PlanWeek, val day: PlanDay)

/** The plan's days by date (insertion order: weeks as stored). */
internal fun daysByDate(plan: TrainingPlan): LinkedHashMap<String, DayAt> {
    val out = LinkedHashMap<String, DayAt>()
    for (week in plan.weeks) for (day in week.days) out[planDayDate(plan, week, day)] = DayAt(week, day)
    return out
}

/** True when a day may change: on or after asOf and holding no session the athlete ran. */
internal fun editable(date: String, day: PlanDay, asOf: String, ran: Map<String, PlanProgressEntry>): Boolean =
    date >= asOf && day.sessions.indices.none { sessionKey(date, it) in ran }

/** Per-date session edits, with the reason for each. */
internal class Edit(val sessions: List<WorkoutSuggestion>, val reason: String)

/** Apply [edits] to editable days; recompute the totals of every changed week. */
internal fun applyEdits(
    plan: TrainingPlan,
    edits: Map<String, Edit>,
    asOf: String,
    ran: Map<String, PlanProgressEntry>,
    phaseOverride: Map<Int, PlanPhase>? = null
): TrainingPlan = plan.copy(
    weeks = plan.weeks.map { week ->
        var changed = false
        val days = week.days.map { day ->
            val date = planDayDate(plan, week, day)
            val e = edits[date]
            if (e == null || !editable(date, day, asOf, ran) || e.sessions == day.sessions) {
                day
            } else {
                changed = true
                day.copy(sessions = e.sessions)
            }
        }
        val phase = phaseOverride?.get(week.weekNumber)
        if (!changed && phase == null) {
            week
        } else {
            val next = if (changed) danielsWeekTotals(week.copy(days = days)) else week
            if (phase != null) next.copy(phase = phase) else next
        }
    }
)

/** Whether this is the longer long run (#1219) its week is marked for. */
internal fun DayAt.isMarkedLongRun(): Boolean =
    week.extraLongRun == true && day.sessions.any { it.type == WorkoutType.LONG }
