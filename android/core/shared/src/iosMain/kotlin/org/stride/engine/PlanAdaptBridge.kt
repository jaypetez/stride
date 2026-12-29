package org.stride.engine

import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AppliedAdaptation
import org.stride.core.shared.plan.ManualReplan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.adaptationLogOrNull
import org.stride.core.shared.plan.checkInNote
import org.stride.core.shared.plan.datedIn
import org.stride.core.shared.plan.sources
import org.stride.core.shared.plan.stateOver
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.IllnessSpell
import org.stride.core.shared.today.KeptCheckIn
import org.stride.core.shared.today.KeptTexts
import org.stride.core.shared.today.adaptedToday
import org.stride.core.shared.today.heldTo
import org.stride.core.shared.today.lastHeldDay
import org.stride.core.shared.today.outcome
import org.stride.core.shared.today.spell

/** One call of the adaptation loop: the stored state of the plan revision, the stored rows and the clock. */
@Serializable
internal data class AdaptRequest(
    /** The [AdaptState] stored with the plan (null for a plan saved before IOS-047). */
    val stateJson: String? = null,
    val rows: AdaptRows = AdaptRows(),
    val today: String,
    /** The current instant in the phone's zone: the engine reads its first ten characters as the day. */
    val now: String,
    val zone: String,
    /** The kept check-in as it is stored ([KeptCheckIn]); null without one. */
    val checkIn: String? = null,
    /** Everything kept of the check-ins ([CheckInAnswers.stored]), pain too; it counts in place of [checkIn]. Null without any. */
    val checkIns: String? = null
) {
    val answers: CheckInAnswers
        get() = checkIns?.let { CheckInAnswers.read(it) } ?: CheckInAnswers.of(KeptTexts(checkIn = checkIn))
}

/** A plan's stored progress rows (`plan_progress` and `plan_progress_override`). */
@Serializable
internal data class ProgressRowsRequest(
    val entries: List<PlanProgressRow> = emptyList(),
    val overrides: List<PlanOverrideRow> = emptyList()
)

/** One day the adaptation changed: the session before and after, and why. */
class EngineDayChange(val date: String, val before: String, val after: String, val reason: String)

/**
 * A change saved into the plan (`AppliedAdaptation`): [kind] is "checkpoint_raise", "gap", "eased" or "manual";
 * [revision] the plan's revision after it.
 */
class EnginePlanChange(
    val key: String,
    val kind: String,
    val date: String,
    val revision: Int,
    val reasons: List<String>,
    val changes: List<EngineDayChange>
)

/** The check-in's view of today (`CheckInOutcome`): halted shows only the safety reasons, with no changes. */
class EngineCheckIn(val halted: Boolean, val reasons: List<String>, val changes: List<EngineDayChange>, val today: List<String>)

/**
 * What one run of the loop decided ([PlanAdaptBridge.decide]). With [plan] set, store it as a new revision with
 * [stateJson] (the saved one becomes the previous revision) and re-match progress; else, when [logChanged], store
 * [stateJson] with the plan unchanged.
 */
class EngineAdaptDecision(
    val plan: TrainingPlan?,
    val stateJson: String,
    val logChanged: Boolean,
    val applied: EnginePlanChange?,
    val pending: List<String>,
    val halted: Boolean
)

/** What "Re-plan now" decided: [outcome] is "replanned" (store [plan] with [stateJson]), "refused" ([code]), "legacy" or "paused" (a check-in stopped training). */
class EngineManualReplan(
    val outcome: String,
    val plan: TrainingPlan?,
    val stateJson: String?,
    val change: EnginePlanChange?,
    val code: String?
)

/**
 * What an undo decided: store [plan] with [stateJson], or keep the saved plan when it is null; [reasons] says why. [daysHeld]:
 * a day a kept check-in holds stays easier than it was in the plan brought back.
 */
class EngineUndo(val plan: TrainingPlan?, val stateJson: String?, val reasons: List<String>, val daysHeld: Boolean)

/**
 * What the plan-changes banner shows: the change behind this revision (if any) and what waits for a later day; and the
 * last day the loop ran ([checkedOn]: the first app open of a new day runs it again).
 */
class EngineAdaptBanner(val lastChange: EnginePlanChange?, val pending: List<String>, val checkedOn: String?)

/**
 * The adaptive plan for the iOS app (IOS-047), next to [EngineBridge] and under the same rules: it only forwards to
 * core:shared's [PlanAdapt] (the loop Android's `PlanAdaptation` runs) and maps types.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object PlanAdaptBridge {
    /** The stored progress rows of plan [planId] as the engine's [PlanProgress] (the plan view's status marks). */
    @Throws(Throwable::class)
    fun progressFromRows(planId: String, rowsJson: String): PlanProgress {
        val r = wireJson.decodeFromString(ProgressRowsRequest.serializer(), rowsJson)
        return PlanProgress(
            planId = planId,
            updatedAt = "",
            entries = r.entries.filter { it.planId == planId }.map { it.toModel() },
            overrides = r.overrides.filter { it.planId == planId }.map { it.toModel() }
        )
    }

    /** Runs the loop as of the request's day (VDOT checkpoint, breaks; at most one automatic re-plan a day). */
    @Throws(Throwable::class)
    fun decide(plan: TrainingPlan, requestJson: String): EngineAdaptDecision {
        val (r, stored, inputs) = read(plan, requestJson)
        val hold = r.answers.on(r.today, stored)
        val spell = hold.spell()
        val known = stored.heldTo(r.answers.lastHeldDay(r.today))
        val d = PlanAdapt.decide(known, inputs, spell.note, r.today, spell.hold, alsoHeld = hold.pain?.unsavedDays.orEmpty())
        val next = d.next
        return EngineAdaptDecision(
            plan = next?.plan,
            stateJson = encodeState((next ?: stored).copy(log = d.log), stored),
            // A new answer on a day that was already checked: the held day it adds must be saved too.
            logChanged = d.logChanged || d.log.easedUntil != stored.log?.easedUntil,
            applied = d.applied?.let(::change),
            pending = d.pending,
            halted = d.halted
        )
    }

    /** "Re-plan now" ([reason] optional): rebuilds the rest of the plan as of the request's day. */
    @Throws(Throwable::class)
    fun replanNow(plan: TrainingPlan, requestJson: String, reason: String?): EngineManualReplan {
        val (r, stored, inputs) = read(plan, requestJson)
        val answers = r.answers
        if (answers.on(r.today, stored).stopped) return EngineManualReplan("paused", null, null, null, null)
        val known = stored.heldTo(answers.lastHeldDay(r.today))
        return when (val m = PlanAdapt.replanNow(known, inputs, reason, r.today, answers.heldDays(r.today, stored.plan))) {
            ManualReplan.Legacy -> EngineManualReplan("legacy", null, null, null, null)

            is ManualReplan.Refused -> EngineManualReplan("refused", null, null, null, m.code?.let(EngineBridge::wire))

            is ManualReplan.Replanned ->
                EngineManualReplan("replanned", m.next.plan, encodeState(m.next, stored), change(m.change), null)
        }
    }

    /**
     * The illness check-in (PLAN-064): today's adapted session for [symptom] ("NONE", "ABOVE_NECK", "SYSTEMIC" or
     * "CARDIAC"), read-only. A cardiac red flag halts with the safety message and no plan. The app keeps the answer first
     * and passes it in the request: what is kept decides, so a milder answer never shows an end to a stricter hold.
     */
    @Throws(Throwable::class)
    fun checkIn(plan: TrainingPlan, requestJson: String, symptom: String): EngineCheckIn {
        val (r, stored, inputs) = read(plan, requestJson)
        val s = quietly { CheckInSymptom.valueOf(symptom) }
        // With what the pain answer would change, as Today has it. Its words are not used, so the units do not matter.
        val hold = r.answers.state(r.today, stored, inputs, imperial = false, nowIso = r.now)
        val spell = if (r.checkIn == null && r.checkIns == null) IllnessSpell(checkInNote(s)) else hold.spell()
        val view = adaptedToday(stored, inputs, spell, inputs.ran, r.today, r.now) { hold.painPhase }
        val o = hold.outcome(s, view, stored.plan, inputs.ran, r.today)
        val changes = o.changes.map { EngineDayChange(it.date, it.before, it.after, it.reason) }
        return EngineCheckIn(o.halted, o.reasons, changes, o.today)
    }

    /**
     * An undo of the last change of [plan] ([PlanAdapt.undo]): what to store in place of it, from the [previous] revision
     * and its own state. The current log stays, with the undone change dismissed (it is never applied again).
     */
    @Throws(Throwable::class)
    fun undo(plan: TrainingPlan, requestJson: String, previous: TrainingPlan, previousStateJson: String?): EngineUndo {
        val (r, stored, inputs) = read(plan, requestJson)
        val context = decodeState(previousStateJson).context
        val before = AdaptPlan(previous, context ?: PlanGuardrailContext())
        val known = stored.heldTo(r.answers.lastHeldDay(r.today))
        val pain = r.answers.pain.on(r.today, stored.plan)
        val back = PlanAdapt.undo(known, before, inputs, r.today, r.answers.heldDays(r.today, stored.plan), pain)
        // A revision saved without a context gets none, unless the undo had to change it. The safety list is the plan's own.
        val state = back.next?.let { next ->
            val changed = back.reasons.isNotEmpty() || next.context != before.context
            AdaptState(next.context.takeIf { context != null || changed }, next.log, stored.safety, stored.marathon)
        }
        val stateJson = state?.let { wireJson.encodeToString(AdaptState.serializer(), it) }
        return EngineUndo(back.next?.plan, stateJson, back.reasons, back.daysHeld)
    }

    /**
     * False once a run was done on a day the last change of [plan] is about ([PlanAdapt.ranSince]): its undo is then refused,
     * so the app does not offer it. [previous] is the kept revision, [progress] what was run of [plan].
     */
    fun mayUndo(plan: TrainingPlan, stateJson: String?, previous: TrainingPlan, progress: PlanProgress?): Boolean {
        val stored = AdaptPlan(plan, PlanGuardrailContext(), adaptationLogOrNull(stateJson))
        return PlanAdapt.ranSince(stored, previous, progress) == null
    }

    /**
     * The deleted [plan] as it may come back ([PlanAdapt.broughtBack]): what to store in place of it, or no plan when it comes
     * back as it was. The request has the state and the progress kept with it.
     */
    @Throws(Throwable::class)
    fun broughtBack(plan: TrainingPlan, requestJson: String): EngineUndo {
        val (r, stored, inputs) = read(plan, requestJson)
        val known = stored.heldTo(r.answers.lastHeldDay(r.today))
        val back = PlanAdapt.broughtBack(known, inputs, r.today, r.answers.heldDays(r.today, stored.plan))
        if (back.plan == stored.plan) return EngineUndo(null, null, emptyList(), daysHeld = false)
        return EngineUndo(back.plan, encodeState(back.copy(log = stored.log), stored), emptyList(), daysHeld = false)
    }

    /** The banner's facts from a stored state. */
    @Throws(Throwable::class)
    fun banner(stateJson: String?): EngineAdaptBanner {
        val log = decodeState(stateJson).adaptation
        return EngineAdaptBanner(log?.lastChange?.let(::change), log?.pending.orEmpty(), log?.checkedOn)
    }

    private fun change(c: AppliedAdaptation) = EnginePlanChange(
        key = c.key,
        kind = wireJson.encodeToJsonElement(AdaptationKind.serializer(), c.kind).jsonPrimitive.content,
        date = c.date,
        revision = c.revision,
        reasons = c.reasons,
        changes = c.changes.map { EngineDayChange(it.date, it.before, it.after, it.reason) }
    )

    internal fun read(plan: TrainingPlan, requestJson: String): Triple<AdaptRequest, AdaptPlan, AdaptInputs> {
        // It holds the kept check-in, which a decoding error would quote.
        val r = quietly { wireJson.decodeFromString(AdaptRequest.serializer(), requestJson) }
        val stored = stored(plan, r.stateJson, r.zone)
        val zone = zoneOrNull(r.zone) ?: TimeZone.UTC
        val sources = r.rows.sources(plan, r.today, zone)
        return Triple(r, stored, PlanAdapt.inputs(plan, sources, r.today, r.now))
    }

    /** The saved [plan] with its [stateJson], dated in the phone's [zone]. */
    internal fun stored(plan: TrainingPlan, stateJson: String?, zone: String): AdaptPlan {
        val state = decodeState(stateJson)
        return AdaptPlan(
            plan.datedIn(zoneOrNull(zone) ?: TimeZone.UTC),
            state.context ?: PlanGuardrailContext(),
            state.adaptation,
            state.safety,
            state.marathon
        )
    }

    /** Its log can name a pain check-in, which a decoding error would quote. */
    internal fun decodeState(json: String?): AdaptState = json?.takeIf { it.isNotBlank() }
        ?.let { quietly("the plan's state could not be read") { wireJson.decodeFromString(AdaptState.serializer(), it) } }
        ?: AdaptState()

    /** What to store with [next] when it takes the place of [saved]; the history of [saved] stays with it. */
    internal fun encodeState(next: AdaptPlan, saved: AdaptPlan): String =
        wireJson.encodeToString(AdaptState.serializer(), next.stateOver(saved))
}
