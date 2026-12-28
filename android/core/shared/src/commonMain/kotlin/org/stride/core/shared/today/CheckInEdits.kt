package org.stride.core.shared.today

import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.EditBasis
import org.stride.core.shared.plan.EditSave
import org.stride.core.shared.plan.HeldEdits
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.plan.asShown
import org.stride.core.shared.plan.heldDates
import org.stride.core.shared.plan.withoutBreak

/*
 * The saved plan and the kept check-ins together, for an app that hands both over at once (iOS, IOS-115). Android reads
 * them one by one from its own store, and puts the same rules together in `PlanEditing` and `PlanAdaptation`.
 */

/** An edit shown to the athlete and not saved: [toSave] says what confirming it does. Never stored: [held] is of a check-in. */
class EditDraft internal constructor(
    val preview: PlanEditPreview,
    internal val from: AdaptPlan,
    /** The plan to save; null when there is none. */
    val next: AdaptPlan?,
    /** What it was worked out with. */
    internal val basis: EditBasis
)

/**
 * Works out [request] on the [stored] plan, whose [inputs] are as of [today] ([nowIso] the instant); nothing is saved. Null
 * while these answers stop training. The preview shows both plans as the screens do.
 */
@Suppress("LongParameterList") // the edit, and the plan with its rows
fun CheckInAnswers.edited(
    request: PlanEditRequest,
    today: String,
    stored: AdaptPlan,
    inputs: AdaptInputs,
    imperial: Boolean,
    nowIso: String
): EditDraft? {
    val now = state(today, stored, inputs, imperial, nowIso)
    val held = heldDays(today, stored.plan)
    val basis = EditBasis.of(today, held, inputs)
    val edit =
        HeldEdits.edit(stored.heldTo(lastHeldDay(today)), inputs, request, today, imperial, now.over(stored.plan, inputs.ran, today), held)
            ?: return null
    val next = edit.next ?: return EditDraft(edit.preview, stored, next = null, basis = basis)
    fun shown(hold: CheckInHoldState, plan: AdaptPlan) = hold.over(plan.plan, inputs.ran, today, hold.viewOf(plan, inputs, today, nowIso))
    val after = state(today, next, inputs, imperial, nowIso)
    return EditDraft(edit.preview.asShown(shown(now, stored), shown(after, next), today, imperial), stored, next, basis)
}

/** What confirming [draft] on [today] does, with [saved] as the plan saved by now and its [inputs] (null: none). */
fun CheckInAnswers.toSave(draft: EditDraft, saved: AdaptPlan?, inputs: AdaptInputs?, today: String): EditSave {
    val hold = if (saved == null) state(today) else on(today, saved)
    val now = inputs?.let { EditBasis.of(today, heldDays(today, saved?.plan), it) }
    return HeldEdits.confirm(draft.from, draft.next, draft.basis, saved, now, hold.stopped)
}

/** [log] with what these answers and today's view of the [stored] plan ask of [today], and the days held before it. */
fun CheckInAnswers.noted(log: PlanDayLog, stored: AdaptPlan, inputs: AdaptInputs, today: String, nowIso: String): PlanDayLog {
    val hold = on(today, stored)
    fun view(plan: AdaptPlan) = adaptedToday(plan, inputs, hold.spell(), inputs.ran, today, nowIso) { hold.painPhase }
    val shown = view(stored)
    val asked = stored.withoutBreak(shown.gap)?.let(::view) ?: shown
    return log.noting(asked, hold.heldDates(stored, inputs.progress, shown))
}
