package org.stride.core.science.plan

import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotAdjustmentKind
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotResolverAdjustment
import org.stride.core.science.vdot.detrainingFactor

/** True when two breaks share a day. */
fun breaksOverlap(a: TrainingGap, b: TrainingGap): Boolean = a.firstDay != null && b.firstDay != null &&
    a.firstDay <= b.lastDay.orEmpty() && b.firstDay <= a.lastDay.orEmpty()

/** Engineering default: a break whose length or last day moves by this many days after it was saved is not eased again. */
const val GAP_EDGE_DAYS = 2

/**
 * True when [gap] is a break the plan was already adapted for ([settled]), so it is never reduced twice for one break.
 * A break that shares a day with a settled one is the same break: its first or last day moves when a run syncs late or is
 * deleted. One that grew by more than [GAP_EDGE_DAYS] (a ride that was first recorded as a run, or one that ended the break
 * in an older version) is not settled: its return is longer than the one the plan has. Android and iOS only, as
 * [TodayAdaptationInput.settledGaps].
 */
fun breakSettled(settled: List<TrainingGap>, gap: TrainingGap): Boolean = settled.any { breaksOverlap(it, gap) && covers(it, gap) }

private fun covers(saved: TrainingGap, gap: TrainingGap): Boolean = when (gapBand(saved.days)) {
    // It eased nothing, so it covers no break that does.
    GapBand.NONE, GapBand.CARRY_ON -> gap.days <= saved.days || gap.band == GapBand.CARRY_ON

    // Within 3-6 days the return is the same week at a share of the plan: a second one would take the share twice.
    GapBand.RESUME -> gap.band <= GapBand.RESUME || !outgrows(saved, gap)

    else -> !outgrows(saved, gap)
}

private fun outgrows(saved: TrainingGap, gap: TrainingGap): Boolean =
    gap.days - saved.days > GAP_EDGE_DAYS || DateKeys.daysBetween(saved.lastDay!!, gap.lastDay!!) > GAP_EDGE_DAYS

/**
 * The VDOT [adaptForGap] starts from for [gap], with the detraining it already holds. The resolver says so for its own value.
 * The plan's own VDOT also holds what the plan was adapted for when [gap] was shorter ([saved]), so only the rest is applied.
 */
fun gapCurrentVdot(cp: CheckpointEvaluation, resolved: VdotResolution, saved: List<TrainingGap>, gap: TrainingGap): GapCurrentVdot {
    val v = checkpointVdot(cp, resolved)
    val known = resolved.adjustments.firstOrNull { it.kind == VdotAdjustmentKind.DETRAINING && it.applied }
    // Up to 6 days off the plan keeps its VDOT.
    val days = saved.filter { breaksOverlap(it, gap) && it.days > GAP_RESUME_MAX_DAYS }.maxOfOrNull { it.days } ?: 0
    if (cp.action == CheckpointAction.RAISE || v.vdot != cp.from || days <= (known?.gapDays ?: 0)) {
        return GapCurrentVdot(v.vdot, v.source, resolved.adjustments)
    }
    val held = VdotResolverAdjustment(
        kind = VdotAdjustmentKind.DETRAINING,
        applied = true,
        factor = detrainingFactor(days.toDouble()),
        gapDays = days,
        note = "The plan was already adapted for $days days of this break."
    )
    return GapCurrentVdot(v.vdot, v.source, resolved.adjustments.filter { it.kind != VdotAdjustmentKind.DETRAINING } + held)
}

/**
 * [detectGap] for the plan's return rules: rides and other sports in place of runs are a break from running (RVP-051),
 * because legs get used to running by running. [runningLoads] are the days with a run; with null every training day counts.
 *
 * It may only ease the plan. So a break that only shows without the other sports has to be long enough to cut running back
 * (over [GAP_CARRY_ON_MAX_DAYS] days): the shorter "carry on" can move a missed quality session, and the athlete did train.
 *
 * A ride does not end the break: while the athlete has not run since, the break is `ongoing`, so whoever saves the adapted
 * plan waits for the first run and eases one break once. Mirrors disruptions.ts#detectRunningGap.
 */
fun detectRunningGap(
    progress: PlanProgress?,
    dailyLoads: List<TrainingDay>,
    runningLoads: List<TrainingDay>?,
    asOf: String
): TrainingGap {
    val any = detectGap(progress, dailyLoads, asOf)
    val breaks = relevantGaps(progress, runningLoads ?: return any, asOf)
    val running = breaks.firstOrNull() ?: NO_GAP
    return when {
        running.days > maxOf(any.days, GAP_CARRY_ON_MAX_DAYS) -> running
        breaks.any { it.ongoing && breaksOverlap(it, any) } -> any.copy(ongoing = true)
        else -> any
    }
}

/** The sports that end a break from running. */
private val RUNNING = setOf("run", "trail_run", "treadmill_run")

/**
 * True while the return days of a break from running still cover [asOf], or the break is still going on. A re-plan close to the
 * race asks this itself, so that no caller has to say so. Read as [detectGap] reads a break, from the runs alone, and a planned
 * run that [progress] says nothing about counts as missed. Up to [GAP_CARRY_ON_MAX_DAYS] days off carry on with the plan.
 * Without runs, or without the progress of [plan], nobody knows, and that counts as a break. Mirrors disruptions.ts#onReturnFromBreak.
 */
internal fun onReturnFromBreak(plan: TrainingPlan, progress: PlanProgress?, runs: List<PlanHistoryRun>, asOf: String): Boolean {
    val today = DateKeys.toDateKey(asOf)
    val loads = runs.filter { it.distanceM > 0 && it.sportType in RUNNING && DateKeys.toDateKey(it.date) <= today }
        .map { TrainingDay(it.date, 1.0) }
    if (progress == null || progress.planId != plan.id || loads.isEmpty()) return true
    val told = progress.entries.mapTo(HashSet()) { it.key }
    val untold = planSessions(plan).filter { it.date < today && isAdaptableRun(it.session) && it.key !in told }.map {
        PlanProgressEntry(it.key, it.date, it.index, PlanSessionStatus.MISSED, source = PlanProgressSource.MATCHER)
    }
    // The whole plan: the return from a very long break is longer than the lookback.
    return relevantGaps(progress.copy(entries = progress.entries + untold), loads, today, since = "")
        .any { it.days > GAP_CARRY_ON_MAX_DAYS }
}

/**
 * True while the easy-only days after a break of 3 days or more ([heldAfterGap]) are not over, or the break itself is
 * not. After 3-6 days off those are 2 days, not the whole lighter week: a runner who misses the same days every week
 * would never get a raise, not even from a race. A VDOT raise rebuilds the rest of the plan, so it waits until the
 * easier days are done. Nothing is dropped, a raise is worked out again at the next sync. The whole plan is looked at,
 * not only [GAP_LOOKBACK_DAYS] days: the return from a very long break is longer than that. [runningLoads] are the days
 * with a run, [saved] the breaks the plan was already eased for (a run that synced late may have hidden one since).
 * Mirrors disruptions.ts#raiseWaitsForReturn.
 */
fun raiseWaitsForReturn(
    progress: PlanProgress?,
    runningLoads: List<TrainingDay>,
    asOf: String,
    saved: List<TrainingGap> = emptyList()
): Boolean {
    val today = DateKeys.toDateKey(asOf)
    return (relevantGaps(progress, runningLoads, today, since = "") + saved).mapNotNull(::heldAfterGap).any { it.to >= today }
}

/**
 * A break of 7 days or more in the last [REPLAN_JOIN_LOOKBACK_DAYS] days, for the re-plan of a raise: the rebuilt days then
 * start from what was run lately, never from the floor of a new plan, as the re-plan for the break itself did. The VDOT of
 * the raise is taken as it is, and the runner is no longer returning ([ReplanGap.raise]). Mirrors disruptions.ts#breakBeforeRaise.
 */
fun breakBeforeRaise(progress: PlanProgress?, runningLoads: List<TrainingDay>, asOf: String): ReplanGap? {
    val since = DateKeys.addDays(DateKeys.toDateKey(asOf), -REPLAN_JOIN_LOOKBACK_DAYS)
    return gapsSince(progress, runningLoads, asOf, since).firstOrNull { it.days > GAP_RESUME_MAX_DAYS }
        ?.let { ReplanGap(it.days, 1.0, raise = true) }
}
