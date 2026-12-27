package org.stride.core.data.race

import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.painStages
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.RecoveryModel
import org.stride.core.shared.today.easyMaxMin

/**
 * This block with the days after [today] as the check-ins kept in [hold] or saved in the [saved] plan leave them. The
 * engine's block only knows the days up to today; the ones ahead would keep their minutes on a day the runner is told to
 * rest. A rested day has none, and an eased one no more than the hold allows. It never adds, and today stays as it is.
 */
internal fun RecoveryModel.within(hold: CheckInHoldState, saved: TrainingPlan, today: String): RecoveryModel {
    val pain = hold.pain?.stages.orEmpty() + saved.painStages()
    val days = block.days.map { day ->
        val left = if (day.date > today) hold.minutesOn(day, pain) else day.maxMinutes
        if (left >= day.maxMinutes) day else day.copy(type = if (left > 0) day.type else WorkoutType.REST, maxMinutes = left)
    }
    val until = (listOfNotNull(hold.hold?.until) + pain.map { it.to }).maxOrNull()
    val hardFrom = if (until != null && until >= nextPlanFrom) DateKeys.addDays(until, 1) else nextPlanFrom
    return copy(block = block.copy(days = days), nextPlanFrom = hardFrom)
}

/** What the holds leave of [day], a day ahead; the strictest of them counts. */
private fun CheckInHoldState.minutesOn(day: RecoveryDay, pain: List<PlanHold>): Int {
    val ill = hold?.takeIf { h -> h.until?.let { day.date <= it } == true }
    val sore = pain.filter { day.date >= it.from && day.date <= it.to }
    val rests = ill?.restUntil?.let { day.date <= it } == true || sore.any { it.kind == PlanHoldKind.REST }
    if (rests) return 0
    val most = minOf(day.maxMinutes, ill?.symptom?.easyMaxMin ?: day.maxMinutes)
    return (most * (sore.minOfOrNull { it.share ?: 1.0 } ?: 1.0)).toInt()
}
