package org.stride.core.shared.readiness

import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.TodayInsights

/** The readiness screen for these insights, in plain words; [adapted] is today's view of the plan, null without one. */
fun TodayInsights.readinessScreen(adapted: TodayAdaptation?): ReadinessScreenModel =
    readinessScreen(readinessInput, adapted, suggestedWorkout, nextWorkout)
        .inPlainWords(
            adapted?.let {
                it.planned.orEmpty() + it.today.orEmpty()
            } ?: listOfNotNull(suggestedWorkout, nextWorkout)
        )
        .let { if (recovering) it.whileRecovering() else it }

/** The same on a day with [kept] check-ins, as the readiness page shows it. */
fun TodayInsights.readinessScreen(adapted: TodayAdaptation?, kept: CheckInHoldState): ReadinessScreenModel =
    readinessScreen(adapted).after(kept)

/** This with the kept pain answer, unless an illness already holds the day at least as much. */
private fun ReadinessScreenModel.after(kept: CheckInHoldState): ReadinessScreenModel {
    val phase = kept.painPhase ?: return this
    val ill = if (kept.unreadable) CheckInPhase.STOPPED else kept.hold?.phase
    val inPlan = kept.pain?.takeIf { it.phase != null }?.inPlan ?: true
    // The strictest phase comes first.
    return if (ill != null && ill <= phase) this else whileHeld(phase, kept.pain?.advice?.messages?.firstOrNull(), inPlan)
}
