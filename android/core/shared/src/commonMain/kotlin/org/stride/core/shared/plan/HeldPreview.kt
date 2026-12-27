package org.stride.core.shared.plan

import org.stride.core.science.plan.editedWeeks
import org.stride.core.science.plan.plainDate

private const val NOTHING = "Nothing"
private const val BY_CHECK_IN = "Changes with the days you rest or run easy for now."
private const val SAME_FOR_NOW = "The days you see stay the same for now."

/**
 * This preview in the words of the screens, which draw the plan [before] and [after] the change with the days a check-in
 * holds rested or eased: no day offers a run the runner is not to do. A day or a week that reads the same on both sides is
 * no change, and when no day is left a note says so. With nothing held it stays as it is.
 */
fun PlanEditPreview.asShown(before: HeldPlan, after: HeldPlan, today: String, imperial: Boolean): PlanEditPreview {
    if (before.days.isEmpty() && after.days.isEmpty()) return this
    val old = PlanEditor.dayWords(before.plan, imperial)
    val new = PlanEditor.dayWords(after.plan, imperial)
    val reasons = changes.associate { it.date to it.reason }
    val dates = (reasons.keys + before.days.keys + after.days.keys).filter { it >= today && it in new }.sorted()
    val days = dates
        .map { PreviewDay(it, plainDate(it), old[it] ?: NOTHING, new[it] ?: NOTHING, reasons[it] ?: BY_CHECK_IN) }
        .filter { it.before != it.after }
    return copy(
        changes = days,
        weeks = PlanEditor.weeks(editedWeeks(before.plan, after.plan, today), imperial).filter { it.beforeText != it.afterText },
        notes = if (changes.isNotEmpty() && days.isEmpty()) listOf(SAME_FOR_NOW) + notes else notes
    )
}
