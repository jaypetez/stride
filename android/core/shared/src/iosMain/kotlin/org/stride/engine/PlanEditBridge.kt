package org.stride.engine

import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.plan.weeksOnPlan
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.EditSave
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.EditDraft
import org.stride.core.shared.today.edited
import org.stride.core.shared.today.heldInto
import org.stride.core.shared.today.noted
import org.stride.core.shared.today.toSave

/**
 * An edit shown and not saved, held by the app until the athlete confirms it or closes the preview: [previewJson] is a
 * `PlanEditPreview`. [draft] knows which days a check-in held, so it is never written anywhere.
 */
class EnginePlanEdit(val previewJson: String, val draft: EditDraft)

/** What confirming an edit does: [outcome] is "save" (store [plan] with [stateJson] as a new revision), "plan_changed" or "nothing_to_save". */
class EngineEditSave(val outcome: String, val plan: TrainingPlan?, val stateJson: String?)

/**
 * The athlete's own changes to the plan, and the weeks on plan, for the iOS app (IOS-115), next to [PlanAdaptBridge] and
 * under the same rules: it only forwards to core:shared, whose rules Android uses too. `requestJson` is a [PlanAdaptBridge]
 * request; the check-ins are given apart from it, as for [CheckInAnswersBridge].
 *
 * [PlanDayLog]: the app stores its text next to the check-ins, on the phone alone, and never reads, exports, logs or sends
 * it, as it shows which days were held (ADR 0011). One that cannot be read starts over: past days are then unknown, which
 * breaks no week. No error says what was in anything ([quietly]).
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object PlanEditBridge {
    private val logJson = Json { ignoreUnknownKeys = true }

    /** Works out the [PlanEditRequest] in [editJson] on [plan]; null while a check-in stops training. Nothing is saved. */
    @Throws(Throwable::class)
    fun preview(
        kept: EngineKeptCheckIns,
        plan: TrainingPlan,
        requestJson: String,
        editJson: String,
        imperial: Boolean
    ): EnginePlanEdit? = quietly(NO_EDIT) {
        val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
        val edit = wireJson.decodeFromString(PlanEditRequest.serializer(), editJson)
        answers(kept).edited(edit, r.today, stored, inputs, imperial, r.now)
            ?.let { EnginePlanEdit(wireJson.encodeToString(PlanEditPreview.serializer(), it.preview), it) }
    }

    /** What confirming [edit] does with [plan] saved by now (null: no plan), its request as of now, and [kept] by now. */
    @Throws(Throwable::class)
    fun confirm(
        edit: EnginePlanEdit,
        kept: EngineKeptCheckIns,
        plan: TrainingPlan?,
        requestJson: String
    ): EngineEditSave = quietly(NO_EDIT) {
        val now = plan?.let { PlanAdaptBridge.read(it, requestJson) }
        val saved = now?.second
        val today = wireJson.decodeFromString(AdaptRequest.serializer(), requestJson).today
        val outcome = answers(kept).toSave(edit.draft, saved, now?.third, today)
        val next = edit.draft.next?.takeIf { outcome == EditSave.SAVE && saved != null }
        EngineEditSave(outcome.name.lowercase(), next?.plan, next?.let { PlanAdaptBridge.encodeState(it, checkNotNull(saved)) })
    }

    /** The [WeeksOnPlan] of the saved [plan] (null: none) with the kept [log]; null when there is nothing to say. */
    @Throws(Throwable::class)
    fun weeksOnPlanJson(log: String?, plan: TrainingPlan?, requestJson: String): String? = quietly(NO_WEEKS) {
        val now = Now(plan, requestJson)
        val kept = read(log)
        weeksOnPlan(kept.input(now.saved, now.progress, now.today, now.runDates(kept)))
            ?.let { wireJson.encodeToString(WeeksOnPlan.serializer(), it) }
    }

    /** The log with what today asks of the runner under [kept]: whenever today was worked out, with [plan] saved. */
    @Throws(Throwable::class)
    fun dayNoted(log: String?, kept: EngineKeptCheckIns, plan: TrainingPlan, requestJson: String): String = quietly(NO_WEEKS) {
        val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
        write(answers(kept).noted(read(log).begunOn(r.today), stored, inputs, r.today, r.now))
    }

    /** The log with the days before [today] that [kept] held, before a pain answer given [today] takes its place. */
    @Throws(Throwable::class)
    fun heldKept(log: String?, kept: EngineKeptCheckIns, today: String): String? = quietly(NO_WEEKS) {
        val before = read(log)
        val next = answers(kept).heldInto(before, today)
        if (next == before) log else write(next)
    }

    /** The log after a sync on [today]. */
    fun synced(log: String?, today: String): String = write(read(log).begunOn(today).copy(syncedOn = today))

    /** The log once the illness answer given [today] was taken back. */
    fun takenBack(log: String?, today: String): String = write(read(log).begunOn(today).takenBack(today))

    /** The log with the past days of [plan], before another plan takes its place or it is deleted. */
    @Throws(Throwable::class)
    fun planLeaving(log: String?, plan: TrainingPlan, requestJson: String): String = quietly(NO_WEEKS) {
        val now = Now(plan, requestJson)
        val kept = read(log).begunOn(now.today)
        write(now.saved?.let { kept.leaving(it, now.progress, now.today, now.runDates(kept)) } ?: kept)
    }

    /** The log once [plan], deleted before, is back on [today]. */
    @Throws(Throwable::class)
    fun planRestored(log: String?, plan: TrainingPlan, today: String): String =
        quietly(NO_WEEKS) { write(read(log).begunOn(today).withoutPlan(plan, today)) }

    /** The log without the days too old to keep, or with [all], for a runner who deletes their answers, those of every week that is over. */
    @Throws(Throwable::class)
    fun daysForgotten(log: String?, plan: TrainingPlan?, requestJson: String, all: Boolean): String = quietly(NO_WEEKS) {
        val now = Now(plan, requestJson)
        val kept = read(log).begunOn(now.today)
        write(kept.forgetting(now.saved, now.progress, now.today, now.runDates(kept), all))
    }

    private fun answers(kept: EngineKeptCheckIns): CheckInAnswers = CheckInAnswers.read(kept.stored).copy(given = kept.given)

    internal fun read(log: String?): PlanDayLog =
        log?.let { runCatching { logJson.decodeFromString(PlanDayLog.serializer(), it) }.getOrNull() } ?: PlanDayLog()

    internal fun write(log: PlanDayLog): String = logJson.encodeToString(PlanDayLog.serializer(), log)

    /** The saved plan with its stored progress and runs, as of the request's day. */
    private class Now(plan: TrainingPlan?, requestJson: String) {
        private val request = quietly { wireJson.decodeFromString(AdaptRequest.serializer(), requestJson) }
        private val rows = request.rows
        val today: String = request.today
        val saved: AdaptPlan? = plan?.let { PlanAdaptBridge.stored(it, request.stateJson, request.zone) }
        val progress: PlanProgress? = plan?.let { p ->
            PlanProgress(p.id, "", rows.entries.filter { it.planId == p.id }.map { it.toModel() }, emptyList())
        }

        /** The days with a run that [log] needs. */
        fun runDates(log: PlanDayLog): Set<String> {
            val from = log.firstRunDate ?: return emptySet()
            val zone = zoneOrNull(request.zone) ?: TimeZone.UTC
            return rows.activities.filter { it.sport.isRun }.mapTo(mutableSetOf()) { it.localDate(zone) }
                .filterTo(mutableSetOf()) { it in from..today }
        }
    }

    private const val NO_EDIT = "the change could not be worked out"
    private const val NO_WEEKS = "the weeks on plan could not be worked out"
}
