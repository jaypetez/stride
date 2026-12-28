package org.stride.engine

import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.shared.plan.PlanEditAsk
import org.stride.core.shared.plan.PlanEditForm
import org.stride.core.shared.plan.PlanEditForms
import org.stride.core.shared.plan.PlanEditPage
import org.stride.core.shared.plan.PlanEditPart
import org.stride.core.shared.plan.moveRequest

/**
 * The "Change your plan" form for the iOS app (IOS-126): [PlanEditForms] on JSON, which Android's page calls too. It only
 * forwards; a change is previewed and saved through [PlanEditBridge]. No error says what was in anything ([quietly]).
 */
object PlanEditFormBridge {
    fun emptyJson(today: String): String = write(PlanEditForms.empty(today))

    @Throws(Throwable::class)
    fun tidyJson(formJson: String): String = quietly(NO_FORM) { write(PlanEditForms.tidy(read(formJson))) }

    @Throws(Throwable::class)
    fun startingOnJson(formJson: String, date: String): String =
        quietly(NO_FORM) { write(PlanEditForms.startingOn(read(formJson), date)) }

    @Throws(Throwable::class)
    fun pageJson(plan: TrainingPlan, formJson: String, today: String, imperial: Boolean): String = quietly(NO_FORM) {
        wireJson.encodeToString(PlanEditPage.serializer(), PlanEditForms.page(plan, read(formJson), today, imperial))
    }

    /** What [part] (a [PlanEditPart] by its wire name) of the form asks of the saved [plan]. */
    @Throws(Throwable::class)
    fun askJson(part: String, formJson: String, plan: TrainingPlan, imperial: Boolean): String = quietly(NO_FORM) {
        val asked = wireJson.decodeFromString(PlanEditPart.serializer(), "\"$part\"")
        wireJson.encodeToString(PlanEditAsk.serializer(), PlanEditForms.ask(asked, read(formJson), plan, imperial))
    }

    /** The [PlanEditRequest] that puts the run of [from] on [to]. */
    fun moveJson(plan: TrainingPlan, from: String, to: String): String =
        wireJson.encodeToString(PlanEditRequest.serializer(), moveRequest(plan, from, to))

    /** The `MovedNote` by its wire name; null when there is nothing to say. */
    @Throws(Throwable::class)
    fun movedNote(requestJson: String, canApply: Boolean, hasMoved: Boolean): String? = quietly(NO_FORM) {
        val request = wireJson.decodeFromString(PlanEditRequest.serializer(), requestJson)
        PlanEditForms.movedNote(request, canApply, hasMoved)?.name?.lowercase()
    }

    private fun read(formJson: String) = wireJson.decodeFromString(PlanEditForm.serializer(), formJson)

    private fun write(form: PlanEditForm) = wireJson.encodeToString(PlanEditForm.serializer(), form)

    private const val NO_FORM = "the change could not be read"
}
