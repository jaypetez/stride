package org.stride.core.shared.plan

import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.plainDate
import org.stride.core.science.plan.planDayDate

private const val NOTHING = "Nothing"
private const val BY_CHECK_IN = "Changes with the days you rest or run easy for now."

/**
 * This preview in the words of the screens, which draw the plan [before] and [after] the change with the days a check-in
 * holds rested or eased: no day offers a run the runner is not to do. A day or a week that reads the same on both sides is
 * no change. With nothing held it stays as it is.
 */
fun PlanEditPreview.asShown(before: HeldPlan, after: HeldPlan, today: String, imperial: Boolean): PlanEditPreview {
    if (before.days.isEmpty() && after.days.isEmpty()) return this
    val old = PlanEditor.dayWords(before.plan, imperial)
    val new = PlanEditor.dayWords(after.plan, imperial)
    val reasons = changes.associate { it.date to it.reason }
    val dates = (reasons.keys + before.days.keys + after.days.keys).filter { it >= today && it in new }.sorted()
    return copy(
        changes = dates
            .map { PreviewDay(it, plainDate(it), old[it] ?: NOTHING, new[it] ?: NOTHING, reasons[it] ?: BY_CHECK_IN) }
            .filter { it.before != it.after },
        weeks = shownWeeks(before.plan, after.plan, imperial)
    )
}

/**
 * The weeks whose distance changes. When the race moved to another weekday the weeks begin on another day too: each is then
 * compared with what the plan had on the same days, the race counted on both sides, as the engine does.
 */
private fun shownWeeks(before: TrainingPlan, after: TrainingPlan, imperial: Boolean): List<PreviewWeek> {
    val new = after.weeks.associate { it.weekNumber to it.days }
    val old = if (before.startDate == after.startDate) {
        before.weeks.associate { it.weekNumber to it.days }
    } else {
        val had = before.byDate()
        after.weeks.associate { w ->
            w.weekNumber to w.days.mapNotNull { d ->
                if (d.sessions.any { it.type == WorkoutType.RACE }) d else had[planDayDate(after, w, d)]?.let { d.copy(sessions = it) }
            }
        }.filterValues { it.isNotEmpty() }
    }
    fun text(days: List<PlanDay>?) = days?.let { PlanViews.distanceWithUnit(weekDistanceM(it), imperial, 1) }
    return (old.keys + new.keys).sorted()
        .map { PreviewWeek(it, "Week $it", text(old[it]), text(new[it])) }
        .filter { it.beforeText != it.afterText }
}
