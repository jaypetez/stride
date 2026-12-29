package org.stride.core.shared.plan

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.model.CheckInChange
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CheckpointEvaluation
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.MarathonPlanInfo
import org.stride.core.science.plan.PlanBreak
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.breakSettled
import org.stride.core.science.plan.gapBand
import org.stride.core.science.plan.shownIn
import org.stride.core.science.util.DateKeys

/** What an automatic adaptation was. */
@Serializable
enum class AdaptationKind {
    /** A VDOT checkpoint raised the plan's training VDOT (PLAN-032). */
    @SerialName("checkpoint_raise")
    CHECKPOINT_RAISE,

    /** A break was adapted for (PLAN-033). */
    @SerialName("gap")
    GAP,

    /** A raise had to wait: the plan could only be made easier for now, at its old paces. */
    @SerialName("eased")
    EASED,

    /** The athlete re-planned the rest of the plan by hand (PLAN-064, "Re-plan now"). */
    @SerialName("manual")
    MANUAL
}

/** One automatic change saved into the plan: the reasons are what the banner shows. */
@Serializable
data class AppliedAdaptation(
    /** Identifies the change, so it is applied once and stays undone once undone. */
    val key: String,
    val kind: AdaptationKind,
    /** The day it was applied (YYYY-MM-DD). */
    val date: String,
    /** The plan's revision after it. */
    val revision: Int,
    /** Why, most important first. */
    val reasons: List<String>,
    /** The per-day changes (a gap adaptation; a raise re-paces every session from today and lists none). */
    val changes: List<DisruptionChange> = emptyList()
)

/** The days whose run the athlete moved. A rebuild does not keep them, unlike days off, tune-up races and pain rest. */
@Serializable
data class MovedRuns(
    /** YYYY-MM-DD, oldest first. */
    val days: List<String> = emptyList(),
    /** [days] before the last change, for its undo. */
    val before: List<String> = emptyList()
)

/**
 * What the adaptation loop has done to the saved plan (PLAN-063), stored with it. Every field is optional, so plans
 * stored before PLAN-063 load unchanged.
 */
@Serializable
data class AdaptationLog(
    /** The last day the loop ran (the app-open run skips a day that was already checked). */
    val checkedOn: String? = null,
    /** The last day an automatic re-plan was saved: at most one per day. */
    val lastAppliedOn: String? = null,
    /** Keys of the breaks already settled: adapted, or found to need no change. */
    val applied: List<String> = emptyList(),
    /** Keys of the automatic changes the athlete undid: never applied again. */
    val dismissed: List<String> = emptyList(),
    /** The change that made the current revision; null once undone. */
    val lastChange: AppliedAdaptation? = null,
    /** Changes that wait for a later day (one re-plan per day) or could not be applied, as plain sentences. */
    val pending: List<String> = emptyList(),
    /** Null until the athlete moves a run. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val moved: MovedRuns? = null,
    /**
     * The last day an illness or pain stopped or eased, for the option for longer long runs (#1219): a re-plan gives none too
     * soon after it. Only kept for a plan that asks for them.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val easedUntil: String? = null,
    /** The changes before [lastChange], newest first: the plan's history. Left out while there are none. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val history: List<AppliedAdaptation> = emptyList()
) {
    /** The moved runs that still lie ahead of [today]. */
    fun movedFrom(today: String): List<String> = moved?.days.orEmpty().filter { it >= today }
}

private const val HISTORY_MAX = 20

/** This log saved over [before]: the change it replaces goes into the history. */
fun AdaptationLog.keeping(before: AdaptationLog?): AdaptationLog {
    val old = before?.lastChange?.takeIf { it.key != lastChange?.key } ?: return this
    return copy(history = (listOf(old) + history.filter { it.key != old.key }).take(HISTORY_MAX))
}

/** How many days after it was made a change is still shown first and can be undone. */
const val CHANGE_NEWS_DAYS = 7

/**
 * True while a change is worth showing first: for [CHANGE_NEWS_DAYS] days, and in any plan week with a day it changed.
 * After that it is history, and undoing it is refused: it would bring back days that are over.
 */
fun AppliedAdaptation.isNews(planStart: String, today: String): Boolean {
    val start = DateKeys.toDateKey(planStart)
    fun week(date: String) = DateKeys.daysBetween(start, DateKeys.toDateKey(date)).floorDiv(DAYS_PER_WEEK)
    return DateKeys.daysBetween(date, today) <= CHANGE_NEWS_DAYS || changes.any { week(it.date) == week(today) }
}

/** The log once a change left the runs of [days] moved. */
internal fun AdaptationLog.withMoved(days: List<String>): AdaptationLog {
    val before = moved?.days.orEmpty()
    return if (moved == null && days.isEmpty()) this else copy(moved = MovedRuns(days.distinct().sorted(), before))
}

/**
 * The saved plan as the adaptation loop reads and writes it (IOS-047): the plan, the guardrail context it passed and
 * the loop's log, and what was changed to keep it [safety]: in a new revision the whole list, or null to keep the saved one.
 * Android keeps the same in `StoredPlan`; iOS stores [AdaptState] next to the plan's JSON.
 */
data class AdaptPlan(
    val plan: TrainingPlan,
    val context: PlanGuardrailContext,
    val log: AdaptationLog? = null,
    val safety: List<SafetyChange>? = null,
    /** What the marathon builder found, for the race page; null for other plans and older stores. */
    val marathon: MarathonPlanInfo? = null
)

/**
 * The safety list of this saved plan once a rebuild [added] to it (#1323); null when there is nothing to add, so the saved
 * one stays. What the plan no longer holds stays in the list: an undo brings it back.
 */
internal fun AdaptPlan.safetyWith(added: List<SafetyChange>): List<SafetyChange>? =
    if (added.isEmpty()) null else (safety.orEmpty() + added).distinct()

/**
 * What the iOS store keeps next to a plan revision's JSON: its guardrail context, the loop's log, and what the guardrails
 * changed as the plan was built or rebuilt: empty when they changed nothing, null for a plan built before that was kept.
 */
@Serializable
data class AdaptState(
    val context: PlanGuardrailContext? = null,
    val adaptation: AdaptationLog? = null,
    val safety: List<SafetyChange>? = null,
    /** What the marathon builder found ([AdaptPlan.marathon]). */
    val marathon: MarathonPlanInfo? = null
)

/**
 * What to store with this revision when it takes the place of [saved]: the change it replaces goes into the history
 * ([keeping], as Android's `PlanRepository` does for every plan it writes), and a revision of the same plan inherits its
 * safety list and what the marathon builder found.
 */
fun AdaptPlan.stateOver(saved: AdaptPlan): AdaptState =
    AdaptState(
        context,
        log?.keeping(saved.log),
        safety ?: saved.safety.takeIf { saved.plan.id == plan.id },
        marathon ?: saved.marathon.takeIf { saved.plan.id == plan.id }
    )

/**
 * The log after an undo (Android `PlanRepository.undo`): it stays with the restored plan, the undone automatic change
 * is marked dismissed (so the next sync does not apply it again) and there is no last change any more.
 */
fun AdaptationLog.afterUndo(): AdaptationLog {
    val back = moved?.let { MovedRuns(it.before, it.before) }
    val undone = lastChange ?: return copy(lastChange = null, moved = back)
    return copy(lastChange = null, moved = back, dismissed = (dismissed + undone.key).distinct())
}

/**
 * The note the check-in passes to the safety layer for [symptom] (PLAN-064): one phrase `classifyIllness` sorts into
 * the same kind (a STOP red flag for [CheckInSymptom.CARDIAC]). Never shown to the athlete.
 */
fun checkInNote(symptom: CheckInSymptom): String? = when (symptom) {
    CheckInSymptom.NONE -> null
    CheckInSymptom.ABOVE_NECK -> "head cold"
    CheckInSymptom.SYSTEMIC -> "fever"
    CheckInSymptom.CARDIAC -> "chest pain"
}

/** Today's sessions by the names the plan's screens show. */
private fun TodayAdaptation.shownToday() = plan?.let { p -> today?.shownIn(p, date, null) } ?: today

/** The check-in's view of today: halted shows only the safety reasons, with no plan and no changes. */
fun TodayAdaptation.toCheckInOutcome(symptom: CheckInSymptom) = CheckInOutcome(
    symptom = symptom,
    halted = halted,
    reasons = reasons,
    changes = if (halted) emptyList() else changes.map { CheckInChange(it.date, it.before, it.after, it.reason) },
    today = if (halted) emptyList() else shownToday().orEmpty().filter { it.type != WorkoutType.REST }.map { it.title }
)

/** The idempotency key of a raise: its source and target VDOT (a raise undone once stays undone). */
fun checkpointKey(cp: CheckpointEvaluation): String =
    "checkpoint:${cp.source?.name?.lowercase() ?: "none"}:${cp.sourceRef ?: "-"}:${cp.from}:${cp.to}"

/** The key of the easing saved while the raise [cp] waits. Undoing it leaves the raise itself to come. */
fun easedKey(cp: CheckpointEvaluation): String = "eased:${checkpointKey(cp)}"

/** The idempotency key of a break: its first and last day (a break the athlete is back from never changes). */
fun gapKey(gap: TrainingGap): String = "$GAP_KEY_PREFIX${gap.firstDay}:${gap.lastDay}"

/** The break behind a [gapKey], for `settledGaps`; null for any other key. */
fun gapOfKey(key: String): TrainingGap? {
    if (!key.startsWith(GAP_KEY_PREFIX)) return null
    val parts = key.removePrefix(GAP_KEY_PREFIX).split(":")
    if (parts.size != 2) return null
    val days = DateKeys.daysBetween(parts[0], parts[1]) + 1
    return TrainingGap(days, gapBand(days), parts[0], parts[1], ongoing = false, missedKeys = emptyList())
}

private const val GAP_KEY_PREFIX = "gap:"

/** The breaks behind [keys]; other keys are left out. */
internal fun breaksOf(keys: List<String>): List<TrainingGap> = keys.mapNotNull(::gapOfKey)

/** The breaks never applied again: adapted, found to need no change, or undone (`TodayAdaptationInput.settledGaps`). */
internal fun AdaptationLog?.settledBreaks(): List<TrainingGap> = breaksOf(this?.applied.orEmpty() + this?.dismissed.orEmpty())

/** The breaks saved in the plan: settled, and not undone (`TodayAdaptationInput.savedGaps`). */
internal fun AdaptationLog?.savedBreaks(): List<TrainingGap> =
    breaksOf(this?.applied.orEmpty() - this?.dismissed.orEmpty().toSet())

/** The breaks saved in the plan, for the weeks on plan (`WeeksOnPlanInput.breaks`). */
fun AdaptationLog?.comebackBreaks(): List<PlanBreak> = savedBreaks().mapNotNull { it.toPlanBreak() }

/** [gap] while it is over but not in the plan, so only today's view is eased for it. */
fun AdaptationLog?.comebackBreaks(gap: TrainingGap): List<PlanBreak> =
    if (gap.ongoing || breakSettled(settledBreaks(), gap)) emptyList() else listOfNotNull(gap.toPlanBreak())

private fun TrainingGap.toPlanBreak(): PlanBreak? = firstDay?.let { first -> lastDay?.let { PlanBreak(first, it) } }

/** This log for a view of today that does not ease for [gap]; never to be saved. */
fun AdaptationLog?.withoutBreak(gap: TrainingGap): AdaptationLog =
    (this ?: AdaptationLog()).let { it.copy(dismissed = it.dismissed + gapKey(gap)) }

private val stateJson = Json { ignoreUnknownKeys = true }

/**
 * The log in a stored [AdaptState]'s JSON, for reading only (Today); null without one, and when it cannot be read, for
 * example after a newer build wrote it: Today then only eases further. Never save a log from here, that would lose the
 * stored one: what writes the log decodes the state itself and fails.
 */
internal fun adaptationLogOrNull(state: String?): AdaptationLog? = try {
    state?.takeIf { it.isNotBlank() }?.let { stateJson.decodeFromString(AdaptState.serializer(), it).adaptation }
} catch (_: IllegalArgumentException) { // SerializationException is one
    null
}

/** An edit or a pain check-in of the athlete; with [REBUILT_KEY_SUFFIX] one that rebuilt the plan. */
internal const val EDIT_KEY_PREFIX = "edit:"
internal const val REBUILT_KEY_SUFFIX = ":rebuilt"

/** This change worked the days ahead out again (a re-plan, a raise, a break, new days or a new race), beyond the ones it names. */
val AppliedAdaptation.rebuilt: Boolean get() = !key.startsWith(EDIT_KEY_PREFIX) || key.endsWith(REBUILT_KEY_SUFFIX)

/** True when [asOf] falls in a taper week of [plan]. */
fun inTaper(plan: TrainingPlan, asOf: String): Boolean {
    val idx = DateKeys.daysBetween(DateKeys.toDateKey(plan.startDate), asOf).floorDiv(DAYS_PER_WEEK)
    return plan.weeks.sortedBy { it.weekNumber }.getOrNull(idx)?.phase == PlanPhase.TAPER
}

private const val DAYS_PER_WEEK = 7
