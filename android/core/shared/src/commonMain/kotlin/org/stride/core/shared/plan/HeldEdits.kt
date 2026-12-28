package org.stride.core.shared.plan

import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.util.DateKeys

/** What confirming an edit does. */
enum class EditSave {
    /** Save it as a new revision. */
    SAVE,

    /** The plan or the check-in changed since the preview: show a new one to confirm, never save this one. */
    PLAN_CHANGED,

    /** There is nothing to save, or training is stopped by now. */
    NOTHING_TO_SAVE
}

/** The rules around an edit of the athlete while a check-in may hold days, for both apps. The edit itself is [PlanEditor.edit]. */
object HeldEdits {
    /**
     * Works out [request] on the [stored] plan as of [today]; null while training is stopped. [now] is the plan as the
     * check-ins leave it: a run never goes onto a day they rest or ease, that is refused. [held] as in [PlanEditor.edit].
     */
    @Suppress("LongParameterList") // the edit, and what the check-ins leave of the plan
    fun edit(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        request: PlanEditRequest,
        today: String,
        imperial: Boolean,
        now: HeldPlan,
        held: List<HeldDays>
    ): PreparedEdit? {
        if (now.stopped) return null
        val edit = PlanEditor.edit(stored, inputs, request, today, imperial, held)
        return if (request.targets(stored.plan).any(now::holds)) PreparedEdit(edit.preview.refusedWhileHeld(), next = null) else edit
    }

    /**
     * What confirming the edit of [from] to [next] does, worked out with the days [heldThen]. [saved] is the plan saved by
     * now, [held] what the check-ins hold by now, and [stopped] whether they stop training.
     */
    @Suppress("LongParameterList") // the state at the preview, and the one now
    fun confirm(
        from: AdaptPlan,
        next: AdaptPlan?,
        heldThen: List<HeldDays>,
        saved: AdaptPlan?,
        held: List<HeldDays>,
        stopped: Boolean
    ): EditSave = when {
        next == null || stopped -> EditSave.NOTHING_TO_SAVE
        held != heldThen || saved != from -> EditSave.PLAN_CHANGED
        else -> EditSave.SAVE
    }
}

/** The days of [plan] that [this] puts a run on, or a longer race. */
private fun PlanEditRequest.targets(plan: TrainingPlan): List<String> = when (this) {
    is PlanEditRequest.Move -> listOf(to)
    is PlanEditRequest.Swap -> listOf(first, second)
    is PlanEditRequest.AddTuneUp -> listOf(date)
    is PlanEditRequest.MoveTuneUp -> listOf(to)
    is PlanEditRequest.Goal -> listOfNotNull(raceMovedTo(plan.goal))
    else -> emptyList()
}

/** The race day after this change of [goal], when the race is new there or longer; null else. */
private fun PlanEditRequest.Goal.raceMovedTo(goal: RaceGoal): String? {
    val was = goal.date?.let(DateKeys::toDateKey)
    val day = date?.let(DateKeys::toDateKey) ?: was
    val next = goal.copy(distance = distance ?: goal.distance, customDistanceM = customDistanceM ?: goal.customDistanceM)
    return day?.takeIf { it != was || resolveRaceDistanceM(next) > resolveRaceDistanceM(goal) }
}

private fun PlanEditPreview.refusedWhileHeld() = PlanEditPreview(
    status = PlanEditStatus.REFUSED,
    title = title,
    message = "That day is for getting well again, so no run can go on it. Pick a day after that.",
    limits = emptyList(),
    changes = emptyList(),
    weeks = emptyList(),
    notes = emptyList(),
    alternative = null,
    canApply = false
)
