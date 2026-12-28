package org.stride.engine

import kotlinx.datetime.TimeZone
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.PlanBuildContext
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanForm
import org.stride.core.shared.plan.PlanFormPreview
import org.stride.core.shared.plan.PlanFormRequest
import org.stride.core.shared.plan.formPredictions
import org.stride.core.shared.today.CheckInAnswers

/** A form's plan in whole weeks, and its first day (YYYY-MM-DD). */
class EngineFormLength(val weeks: Int, val startDate: String)

/**
 * What the plan builder shows before a plan is made (IOS-128), next to [PlanBridge.buildFormPlan] and under the same rules:
 * it only forwards to core:shared's [PlanForm], which also makes the plan that is saved.
 */
object PlanFormBridge {
    /** The length and first day of the plan the form asks for; [raceDate] is null for a build of [weeks] weeks. */
    @Throws(Throwable::class)
    fun length(raceDate: String?, weeks: Int, today: String): EngineFormLength {
        val kind = if (raceDate == null) PlanKind.BUILD else PlanKind.RACE
        val length = PlanBuilder.formLength(PlanFormRequest(kind = kind, raceDate = raceDate, weeks = weeks), today)
        return EngineFormLength(length.weeks, length.startDate)
    }

    /**
     * The [PlanFormPreview]; null while a check-in has stopped training. The arguments are those of
     * [PlanBridge.buildFormPlan], and [rowsJson], the stored rows (AdaptRows) a goal time is judged by; null without one.
     */
    @Suppress("LongParameterList") // the form, the history and the plan it replaces, passed explicitly
    @Throws(Throwable::class)
    fun previewJson(
        requestJson: String,
        contextJson: String,
        kept: EngineKeptCheckIns,
        before: TrainingPlan?,
        beforeState: String?,
        progress: PlanProgress?,
        deleted: TrainingPlan?,
        log: String?,
        rowsJson: String?,
        zone: String,
        imperial: Boolean
    ): String? {
        val context = wireJson.decodeFromString(PlanBuildContext.serializer(), contextJson)
        val request = wireJson.decodeFromString(PlanFormRequest.serializer(), requestJson)
        val predictions = rowsJson?.let { wireJson.decodeFromString(AdaptRows.serializer(), it) }
            ?.formPredictions(context.today, zoneOrNull(zone) ?: TimeZone.UTC)
        val days = PlanEditBridge.read(log)
        return PlanForm(request, context, CheckInAnswers.read(kept.stored), before, beforeState, progress, deleted, days)
            .preview(imperial, predictions)
            ?.let { wireJson.encodeToString(PlanFormPreview.serializer(), it) }
    }
}
