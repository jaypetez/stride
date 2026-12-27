package org.stride.core.science.plan

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.PlanCheckpoint
import org.stride.core.science.model.PlanCheckpointSource
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRoundLong
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.vdot.VDOT_MARATHON_GOAL_MIN_M
import org.stride.core.science.vdot.VdotAdjustmentKind
import org.stride.core.science.vdot.VdotCandidate
import org.stride.core.science.vdot.VdotFreshness
import org.stride.core.science.vdot.VdotRejection
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.wellness.restingHrTrend

/*
 * VDOT checkpoints (PLAN-032): when, and by how much, a plan's training VDOT may change while the plan runs. Mirrors
 * packages/core/src/coach/checkpoints.ts (ported in PLAN-061); every reason string is contract text.
 *
 * - Race-proven raise: a race or time trial newer than the plan's last VDOT change whose (heat- and
 *   altitude-normalised) VDOT is more than CHECKPOINT_RAISE_THRESHOLD above the plan's raises it, by at most
 *   CHECKPOINT_MAX_RAISE.
 * - Every third week: no change sooner than CHECKPOINT_MIN_GAP_DAYS after the last one (DRF4 ch. 13); a faster race
 *   inside that gap is deferred, not dropped.
 * - Unproven raise: with no race, +CHECKPOINT_UNPROVEN_STEP after CHECKPOINT_UNPROVEN_MIN_DAYS at the level with
 *   CHECKPOINT_UNPROVEN_MIN_Q quality sessions and CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION of those planned completed, and
 *   no readiness flag (DRF4 ch. 2); once until a race proves more; never in the last CHECKPOINT_UNPROVEN_RACE_DAYS days
 *   before the race, nor on a marathon plan (DRF4 ch. 16).
 * - Never lower for a slower race: ignored, or a deload with a readiness or illness flag around it.
 *
 * Pure and deterministic.
 */

/** Engineering default: a race or time trial must beat the plan's training VDOT by more than 2%. */
const val CHECKPOINT_RAISE_THRESHOLD = 0.02

/** Engineering default: the most one checkpoint raises the training VDOT, as a share of it. */
const val CHECKPOINT_MAX_RAISE = 0.03

/** DRF4 ch. 13: no more often than every third week. */
const val CHECKPOINT_MIN_GAP_DAYS = 21

/** DRF4 ch. 2: days at one level before an unproven raise. */
const val CHECKPOINT_UNPROVEN_MIN_DAYS = 28

/** Engineering default (weak evidence): the unproven raise, in VDOT units. */
const val CHECKPOINT_UNPROVEN_STEP = 1.0

/** Engineering default: the share of quality sessions completed before an unproven raise. */
const val CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION = 0.8

/** Engineering default: the quality sessions completed at the current level before an unproven raise. */
const val CHECKPOINT_UNPROVEN_MIN_Q = 4

/**
 * Engineering default: no unproven raise this many days before the race or fewer. It builds no more fitness by then, and makes
 * the race pace faster without proof.
 */
const val CHECKPOINT_UNPROVEN_RACE_DAYS = 14

/** Engineering default: days around a slower race in which a flag explains it (a deload, not a downgrade). */
const val CHECKPOINT_FLAG_WINDOW_DAYS = 7

private const val CHECKPOINT_REASON_MAX = 500
private const val DAYS_PER_WEEK = 7
private const val PERCENT = 100

/** What a checkpoint decides. Mirrors checkpoints.ts#CheckpointAction. */
@Serializable
enum class CheckpointAction {
    @SerialName("none")
    NONE,

    @SerialName("raise")
    RAISE,

    @SerialName("deload")
    DELOAD
}

/** Mirrors checkpoints.ts#CheckpointFlag `kind`. */
@Serializable
enum class CheckpointFlagKind {
    @SerialName("readiness")
    READINESS,

    @SerialName("illness")
    ILLNESS
}

/** A day readiness was low or the athlete reported illness. Mirrors checkpoints.ts#CheckpointFlag. */
@Serializable
data class CheckpointFlag(val date: String, val kind: CheckpointFlagKind)

/** Mirrors checkpoints.ts#CheckpointEvaluation. */
@Serializable
data class CheckpointEvaluation(
    val action: CheckpointAction,
    /** The plan's training VDOT before the checkpoint; null when the plan has none. */
    val from: Double?,
    /** The new training VDOT (raise only). */
    val to: Double? = null,
    /** What proved the raise (raise only). */
    val source: PlanCheckpointSource? = null,
    /** The race's activity id or the time trial's id. */
    val sourceRef: String? = null,
    val reason: String,
    /** A deferred raise: the first day it may be applied. */
    val deferredUntil: String? = null
)

/** The VDOT and source a re-plan builds from. Mirrors `Pick<VdotResolution, 'vdot' | 'source'>`. */
@Serializable
data class CheckpointVdot(val vdot: Double?, val source: VdotSource?)

/** Rejections that still leave a race or time trial a valid result (it lost only on strength). */
private val STILL_VALID: Set<VdotRejection?> = setOf(
    null,
    VdotRejection.LOWER_VDOT,
    VdotRejection.TIME_TRIAL_BELOW_RACE,
    VdotRejection.SUPERSEDED
)

private fun round1(x: Double): Double = toFixed(x, 1)

/** The plan's checkpoints on or before [asOf], oldest first. */
private fun checkpointsAsOf(plan: TrainingPlan, asOf: String): List<PlanCheckpoint> =
    (plan.checkpoints ?: emptyList()).filter { DateKeys.toDateKey(it.date) <= asOf }.sortedBy { it.date }

/**
 * The plan's training VDOT as of [asOf]: the highest session `vdot` still ahead, else of the whole plan; null when
 * no session carries one (a legacy plan). Mirrors checkpoints.ts#planTrainingVdot.
 */
fun planTrainingVdot(plan: TrainingPlan, asOf: String): Double? {
    val day = DateKeys.toDateKey(asOf)
    var ahead: Double? = null
    var any: Double? = null
    for (s in planSessions(plan)) {
        val v = s.session.vdot
        if (v == null || !(v > 0)) continue
        any = if (any == null) v else max(any, v)
        if (s.date >= day) ahead = if (ahead == null) v else max(ahead, v)
    }
    return ahead ?: any
}

/** The goal's distance as the prediction model reads it (custom: its own, else 0). Mirrors predictions.ts#goalDistanceM. */
private fun goalDistanceM(goal: RaceGoal): Double = when (goal.distance) {
    RaceDistance.CUSTOM -> goal.customDistanceM ?: 0.0
    RaceDistance.FIVE_K -> 5000.0
    RaceDistance.TEN_K -> 10_000.0
    RaceDistance.HALF -> 21_097.5
    RaceDistance.MARATHON -> 42_195.0
}

private fun isMarathonPlan(plan: TrainingPlan): Boolean =
    plan.kind != PlanKind.BUILD && goalDistanceM(plan.goal) >= VDOT_MARATHON_GOAL_MIN_M

private fun what(c: VdotCandidate) = if (c.source == VdotSource.RACE) "race" else "time trial"

private fun none(from: Double?, reason: String, sourceRef: String? = null, deferredUntil: String? = null) =
    CheckpointEvaluation(CheckpointAction.NONE, from, sourceRef = sourceRef, reason = reason, deferredUntil = deferredUntil)

/**
 * How many of the next quality sessions still have to be completed before an unproven raise; 0 when none.
 * Mirrors checkpoints.ts#missingQuality.
 */
private fun missingQuality(completed: Int, planned: Int): Int {
    val share = CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION
    val forShare = ceil(toFixed((share * planned - completed) / (1 - share), 6)).toInt()
    return maxOf(0, CHECKPOINT_UNPROVEN_MIN_Q - completed, forShare)
}

/**
 * Decide whether the plan's training VDOT changes as of [asOf]. [resolved] is `resolveCurrentVdot` as of [asOf]; its
 * race and time-trial candidates newer than the plan's last VDOT change (or the plan's creation) are the new evidence.
 * Never lowers the VDOT. Mirrors checkpoints.ts#evaluateCheckpoint.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod", "ReturnCount") // mirrors the TS function branch for branch
fun evaluateCheckpoint(
    plan: TrainingPlan,
    progress: PlanProgress?,
    resolved: VdotResolution,
    asOf: String,
    flags: List<CheckpointFlag> = emptyList()
): CheckpointEvaluation {
    val day = DateKeys.toDateKey(asOf)
    val from = planTrainingVdot(plan, day)
        ?: return none(null, "The plan has no training VDOT (a legacy plan): make a new plan to get checkpoints.")
    val f = jsString(from)
    val cps = checkpointsAsOf(plan, day)
    val last = cps.lastOrNull()
    val evidenceSince = last?.let { DateKeys.toDateKey(it.date) } ?: DateKeys.toDateKey(plan.createdAt)

    val results = resolved.candidates.filter {
        (it.source == VdotSource.RACE || it.source == VdotSource.TIME_TRIAL) &&
            it.date != null &&
            it.date <= day &&
            it.rejection in STILL_VALID
    }
    val fresh = results
        .filter { it.date!! > evidenceSince }
        .sortedWith(compareByDescending<VdotCandidate> { it.normalized }.thenByDescending { it.date })
    val best = fresh.firstOrNull()

    if (best != null) {
        val w = what(best)
        val n = jsString(best.normalized)
        val change = best.normalized / from - 1
        if (change > CHECKPOINT_RAISE_THRESHOLD) {
            if (last != null && DateKeys.daysBetween(DateKeys.toDateKey(last.date), day) < CHECKPOINT_MIN_GAP_DAYS) {
                val until = DateKeys.addDays(DateKeys.toDateKey(last.date), CHECKPOINT_MIN_GAP_DAYS)
                return none(
                    from,
                    "Your $w on ${best.date} (VDOT $n) is faster than the plan's $f, but VDOT last changed on ${last.date}: " +
                        "the raise waits until $until (no more often than every third week, DRF4 ch. 13).",
                    best.sourceRef,
                    until
                )
            }
            val to = round1(min(best.normalized, from * (1 + CHECKPOINT_MAX_RAISE)))
            val capped = to < best.normalized
            val base = "Your $w on ${best.date} proved VDOT $n; the plan steps up from $f to ${jsString(to)}"
            return CheckpointEvaluation(
                action = CheckpointAction.RAISE,
                from = from,
                to = to,
                source = if (best.source == VdotSource.RACE) PlanCheckpointSource.RACE else PlanCheckpointSource.TIME_TRIAL,
                sourceRef = best.sourceRef,
                reason = if (capped) "$base, at most ${jsRoundLong(CHECKPOINT_MAX_RAISE * PERCENT)}% at once." else "$base."
            )
        }
        // Only a result with nothing faster since the last change is "slower".
        if (change < -CHECKPOINT_RAISE_THRESHOLD) {
            val slow = fresh.sortedByDescending { it.date }.first()
            val slowDate = slow.date!!
            val flagged = flags.any { it.date >= DateKeys.addDays(slowDate, -CHECKPOINT_FLAG_WINDOW_DAYS) && it.date <= day }
            if (flagged && DateKeys.daysBetween(slowDate, day) <= CHECKPOINT_FLAG_WINDOW_DAYS) {
                return CheckpointEvaluation(
                    action = CheckpointAction.DELOAD,
                    from = from,
                    sourceRef = slow.sourceRef,
                    reason = "Your ${what(slow)} on $slowDate (VDOT ${jsString(slow.normalized)}) was slower than the plan's $f, " +
                        "with low readiness or illness around it: take a deload week; VDOT stays at $f."
                )
            }
            return none(
                from,
                "Your $w on ${best.date} (VDOT $n) was slower than the plan's $f; one slower result never lowers VDOT.",
                best.sourceRef
            )
        }
        return none(from, "Your $w on ${best.date} (VDOT $n) confirms the plan's $f.", best.sourceRef)
    }

    // No new race or time trial: the unproven step.
    if (isMarathonPlan(plan)) {
        return none(from, "A marathon plan follows its goal-VDOT schedule; only a race can raise it further (DRF4 ch. 16).")
    }
    val raceDay = (plan.goal.date ?: plan.endDate)?.takeIf { it.isNotEmpty() && plan.kind != PlanKind.BUILD }?.let(DateKeys::toDateKey)
    if (raceDay != null && DateKeys.daysBetween(day, raceDay) <= CHECKPOINT_UNPROVEN_RACE_DAYS) {
        return none(
            from,
            "Your race on $raceDay is $CHECKPOINT_UNPROVEN_RACE_DAYS days away or less: VDOT stays at $f unless a race or time " +
                "trial proves more."
        )
    }
    val levelSince = last?.let { DateKeys.toDateKey(it.date) } ?: DateKeys.toDateKey(plan.startDate)
    val atLevel = DateKeys.daysBetween(levelSince, day)
    if (atLevel < CHECKPOINT_UNPROVEN_MIN_DAYS) {
        return none(
            from,
            "VDOT $f since $levelSince: stay at a level at least ${CHECKPOINT_UNPROVEN_MIN_DAYS / DAYS_PER_WEEK} weeks " +
                "before raising it without a race (DRF4 ch. 2)."
        )
    }
    val lastResult = results.mapNotNull { it.date }.maxOrNull() ?: ""
    if (cps.any { it.source == PlanCheckpointSource.UNPROVEN && it.date > lastResult }) {
        return none(from, "VDOT was already raised once without a race: race or run a time trial to prove more.")
    }
    if (flags.any { it.date >= levelSince && it.date <= day }) {
        return none(from, "Readiness was low or you were ill since $levelSince: VDOT stays at $f.")
    }
    val done = if (progress != null && progress.planId == plan.id) {
        progress.entries.filter { it.status == PlanSessionStatus.COMPLETED }.map { it.key }.toSet()
    } else {
        emptySet()
    }
    val quality = planSessions(plan).filter {
        it.date >= levelSince && it.date < day && it.session.type != WorkoutType.RACE && it.session.type in QUALITY_TYPES
    }
    if (quality.isEmpty()) {
        return none(
            from,
            "No quality sessions since $levelSince to judge a raise by: without a race it needs $CHECKPOINT_UNPROVEN_MIN_Q completed."
        )
    }
    val completed = quality.count { it.key in done }
    val missing = missingQuality(completed, quality.size)
    if (missing > 0) {
        return none(
            from,
            "$completed of ${quality.size} quality sessions completed since $levelSince: a raise without a race needs at least " +
                "$CHECKPOINT_UNPROVEN_MIN_Q, and ${jsRoundLong(CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION * PERCENT)}% of them, " +
                "so $missing more to go."
        )
    }
    val to = round1(from + CHECKPOINT_UNPROVEN_STEP)
    return CheckpointEvaluation(
        action = CheckpointAction.RAISE,
        from = from,
        to = to,
        source = PlanCheckpointSource.UNPROVEN,
        reason = "$completed of ${quality.size} quality sessions completed since $levelSince with no warning signs: " +
            "the plan steps up to VDOT ${jsString(to)} (DRF4 ch. 2)."
    )
}

/** The checkpoint a raise records on the plan, dated [asOf]; null for any other action. Mirrors checkpoints.ts#checkpointFor. */
fun checkpointFor(e: CheckpointEvaluation, asOf: String): PlanCheckpoint? {
    val to = e.to
    val from = e.from
    val source = e.source
    if (e.action != CheckpointAction.RAISE || to == null || from == null) return null
    return PlanCheckpoint(
        date = DateKeys.toDateKey(asOf),
        from = from,
        to = to,
        source = source ?: return null,
        sourceRef = e.sourceRef?.takeIf { it.isNotEmpty() },
        reason = e.reason.take(CHECKPOINT_REASON_MAX)
    )
}

/**
 * The VDOT a re-plan should build from: a raise's new value; else the plan's own training VDOT, so re-planning never
 * moves paces between checkpoints. A break (the resolver's Table 9.1 factor) or an expired source lowers it to the
 * resolver's value. Mirrors checkpoints.ts#checkpointVdot.
 */
fun checkpointVdot(e: CheckpointEvaluation, resolved: VdotResolution): CheckpointVdot {
    val fallback = resolved.source ?: VdotSource.PROFILE
    if (e.action == CheckpointAction.RAISE && e.to != null) {
        val source = when (e.source) {
            PlanCheckpointSource.RACE -> VdotSource.RACE
            PlanCheckpointSource.TIME_TRIAL -> VdotSource.TIME_TRIAL
            else -> fallback
        }
        return CheckpointVdot(e.to, source)
    }
    val from = e.from ?: return CheckpointVdot(resolved.vdot, resolved.source)
    val v = resolved.vdot
    val lowers = v != null &&
        v < from &&
        (
            resolved.freshness == VdotFreshness.EXPIRED ||
                resolved.adjustments.any { it.kind == VdotAdjustmentKind.DETRAINING && it.applied }
            )
    return if (lowers) CheckpointVdot(v, resolved.source) else CheckpointVdot(from, fallback)
}

/** The same with a raise taken out: the plan keeps the VDOT it has for now. */
fun CheckpointEvaluation.withoutRaise(): CheckpointEvaluation =
    if (action == CheckpointAction.RAISE) copy(action = CheckpointAction.NONE, to = null, source = null, sourceRef = null) else this

/** Add a checkpoint to the plan's record (kept oldest first). Mirrors checkpoints.ts#withCheckpoint. */
fun withCheckpoint(plan: TrainingPlan, cp: PlanCheckpoint): TrainingPlan =
    plan.copy(checkpoints = ((plan.checkpoints ?: emptyList()) + cp).sortedBy { it.date })

/** A re-plan with the checkpoint it applied. */
data class AppliedCheckpoint(val result: ReplanResult, val checkpoint: PlanCheckpoint)

/**
 * Apply a raise: [replan] as of `opts.asOf` at the new VDOT (kept days keep their paces), then record the checkpoint.
 * Throws [ReplanException] as [replan] does, and [IllegalArgumentException] when [e] is not a raise. Mirrors
 * checkpoints.ts#applyCheckpoint.
 */
fun applyCheckpoint(plan: TrainingPlan, progress: PlanProgress?, e: CheckpointEvaluation, opts: ReplanOptions): AppliedCheckpoint {
    val cp = requireNotNull(checkpointFor(e, opts.asOf)) { "applyCheckpoint needs a raise, got \"${e.action.name.lowercase()}\"" }
    val source = when (cp.source) {
        PlanCheckpointSource.RACE -> VdotSource.RACE
        PlanCheckpointSource.TIME_TRIAL -> VdotSource.TIME_TRIAL
        PlanCheckpointSource.UNPROVEN -> VdotSource.PROFILE
    }
    val r = replan(plan, progress, opts.copy(reason = opts.reason ?: cp.reason, currentVdot = GivenVdot(cp.to, source)))
    // Its days are only eased, at their old paces: the raise is still to come, and the plan does not name it.
    if (r.savedPlanEased) {
        return AppliedCheckpoint(if (opts.reason == null) r.copy(plan = r.plan.copy(replanReason = null)) else r, cp)
    }
    return AppliedCheckpoint(r.copy(plan = withCheckpoint(r.plan, cp)), cp)
}

/**
 * Readiness flags from resting HR (RACE-023): every day from [from] to [to] with a reading whose 7-day trend is
 * elevated. Mirrors checkpoints.ts#readinessFlags.
 */
fun readinessFlags(wellness: List<WellnessDay>, from: String, to: String): List<CheckpointFlag> {
    val a = DateKeys.toDateKey(from)
    val b = DateKeys.toDateKey(to)
    return wellness.map { it.date }.filter { it >= a && it <= b }.toSet().sorted()
        .filter { restingHrTrend(wellness, it).flag == RhrFlag.ELEVATED }
        .map { CheckpointFlag(it, CheckpointFlagKind.READINESS) }
}
