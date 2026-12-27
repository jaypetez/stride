/**
 * VDOT checkpoints (PLAN-032): when, and by how much, a plan's training VDOT
 * may change while the plan runs. A raise is applied with {@link replan}, so
 * sessions from the checkpoint day on are re-paced and every session already
 * run keeps the paces it was run at.
 *
 * Rules (DRF4 = Daniels' Running Formula, 4th ed.):
 * - **Race-proven raise.** A race or time trial newer than the plan's last
 *   VDOT change (heat and altitude normalised by the resolver, PLAN-003) whose
 *   VDOT is more than {@link CHECKPOINT_RAISE_THRESHOLD} above the plan's
 *   training VDOT raises it, by at most {@link CHECKPOINT_MAX_RAISE}.
 * - **Every third week.** No change sooner than {@link CHECKPOINT_MIN_GAP_DAYS}
 *   after the last one (DRF4 ch. 13); a faster race inside that gap is
 *   deferred, not dropped.
 * - **Unproven raise.** With no race, +{@link CHECKPOINT_UNPROVEN_STEP} after
 *   at least {@link CHECKPOINT_UNPROVEN_MIN_DAYS} at the current level, when
 *   at least {@link CHECKPOINT_UNPROVEN_MIN_Q} quality sessions, and at least
 *   {@link CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION} of those planned in that time,
 *   were completed and readiness was never flagged (DRF4 ch. 2). Never more than one unproven step without a race, never in
 *   the last {@link CHECKPOINT_UNPROVEN_RACE_DAYS} days before the race, and never on a marathon plan, whose goal-VDOT schedule (PLAN-024, DRF4 ch. 16) is
 *   the ceiling unless a race proves more.
 * - **Never lower for a slower race.** A slower race is ignored, or, with a
 *   readiness or illness flag around it, answered with a deload week. VDOT only
 *   goes down through the break factor (DRF4 Table 9.1) or an expired source,
 *   both of which the resolver applies ({@link checkpointVdot}).
 *
 * Pure and deterministic: nothing reads the clock.
 */
import type {
  PlanCheckpoint,
  PlanCheckpointSource,
  PlanProgress,
  TrainingPlan,
  WellnessDay,
} from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { goalDistanceM } from '../science/predictions';
import { restingHrTrend } from '../science/readiness';
import {
  VDOT_MARATHON_GOAL_MIN_M,
  type VdotCandidate,
  type VdotResolution,
} from '../science/vdot-resolver';
import { planSessions } from './matching';
import { QUALITY_TYPES } from './planner';
import { type ReplanOptions, type ReplanResult, replan } from './replan';

/**
 * Engineering default: a race or time trial must beat the plan's training
 * VDOT by more than 2% to trigger a checkpoint (PLAN-032; DRF4 ch. 2 only says
 * a race "better than expected").
 */
export const CHECKPOINT_RAISE_THRESHOLD = 0.02;
/**
 * Engineering default: the most one checkpoint raises the training VDOT, as a
 * share of it (PLAN-032; DRF4 ch. 2 and 13 favour small steps).
 */
export const CHECKPOINT_MAX_RAISE = 0.03;
/**
 * Days between two VDOT changes: DRF4 ch. 13, "don't increase your VDOT any
 * more often than every 3rd week".
 */
export const CHECKPOINT_MIN_GAP_DAYS = 21;
/**
 * Days at one level before an unproven raise: DRF4 ch. 2, stay at a level
 * 4-6 weeks before raising intensity (the short end).
 */
export const CHECKPOINT_UNPROVEN_MIN_DAYS = 28;
/**
 * Engineering default (weak evidence): the unproven raise, in VDOT units. DRF4
 * ch. 2 says intensity "can be increased slightly"; "one unit" comes from a
 * secondary source.
 */
export const CHECKPOINT_UNPROVEN_STEP = 1;
/**
 * Engineering default: the share of quality sessions that must be completed
 * (PLAN-030) in the weeks before an unproven raise.
 */
export const CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION = 0.8;
/**
 * Engineering default: the quality sessions that must be completed at the
 * current level before an unproven raise. A plan has few or none in its first
 * weeks, and one good session proves little.
 */
export const CHECKPOINT_UNPROVEN_MIN_Q = 4;
/**
 * Engineering default: no unproven raise this many days before the race or
 * fewer. It builds no more fitness by then, and makes the race pace faster
 * without proof.
 */
export const CHECKPOINT_UNPROVEN_RACE_DAYS = 14;
/**
 * Engineering default: days before a slower race in which a readiness or
 * illness flag explains it (a deload, not a downgrade), and the days after it
 * in which that deload is still proposed.
 */
export const CHECKPOINT_FLAG_WINDOW_DAYS = 7;

/** What a checkpoint decides. */
export type CheckpointAction = 'none' | 'raise' | 'deload';

/** A day readiness was low or the athlete reported illness. */
export interface CheckpointFlag {
  /** YYYY-MM-DD. */
  date: string;
  kind: 'readiness' | 'illness';
}

/** The result of {@link evaluateCheckpoint}. */
export interface CheckpointEvaluation {
  action: CheckpointAction;
  /** The plan's training VDOT before the checkpoint; null when the plan has none. */
  from: number | null;
  /** The new training VDOT (raise only). */
  to?: number;
  /** What proved the raise (raise only). */
  source?: PlanCheckpointSource;
  /** The race's activity id or the time trial's id (proven raise, or the slower race of a deload). */
  sourceRef?: string;
  /** One plain sentence: why. */
  reason: string;
  /** A deferred raise: the first day it may be applied (YYYY-MM-DD). */
  deferredUntil?: string;
}

export interface EvaluateCheckpointOptions {
  /** Days with low readiness or reported illness (see {@link readinessFlags}). */
  flags?: readonly CheckpointFlag[];
}

/** The resolver fields a checkpoint reads. */
export type CheckpointResolution = Pick<
  VdotResolution,
  'vdot' | 'source' | 'candidates' | 'adjustments' | 'freshness'
>;

/** Rejections that still leave a race or time trial a valid result (it lost only on strength). */
const STILL_VALID: ReadonlySet<VdotCandidate['rejection']> = new Set([
  null,
  'lower_vdot',
  'time_trial_below_race',
  'superseded',
]);

const round1 = (x: number) => Number(x.toFixed(1));

/** The plan's checkpoints on or before `asOf`, oldest first. */
function checkpointsAsOf(plan: TrainingPlan, asOf: string): PlanCheckpoint[] {
  return (plan.checkpoints ?? [])
    .filter((c) => toDateKey(c.date) <= asOf)
    .sort((a, b) => a.date.localeCompare(b.date));
}

/**
 * The plan's training VDOT as of `asOf`: the highest `vdot` of the sessions
 * still ahead (on or after `asOf`), else of the whole plan; null when no
 * session carries one (a legacy plan). On a marathon plan that is the top of
 * its goal-VDOT schedule.
 */
export function planTrainingVdot(plan: TrainingPlan, asOf: string): number | null {
  const day = toDateKey(asOf);
  let ahead: number | null = null;
  let any: number | null = null;
  for (const s of planSessions(plan)) {
    const v = s.session.vdot;
    if (v === undefined || !(v > 0)) continue;
    any = any === null ? v : Math.max(any, v);
    if (s.date >= day) ahead = ahead === null ? v : Math.max(ahead, v);
  }
  return ahead ?? any;
}

/** True for a marathon (or longer) plan: the PLAN-024 schedule caps unproven raises. */
function isMarathonPlan(plan: TrainingPlan): boolean {
  return plan.kind !== 'build' && goalDistanceM(plan.goal) >= VDOT_MARATHON_GOAL_MIN_M;
}

/** How many of the next quality sessions still have to be completed before an unproven raise; 0 when none. */
function missingQuality(completed: number, planned: number): number {
  const share = CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION;
  const forShare = Math.ceil(Number(((share * planned - completed) / (1 - share)).toFixed(6)));
  return Math.max(0, CHECKPOINT_UNPROVEN_MIN_Q - completed, forShare);
}

/**
 * Decide whether the plan's training VDOT changes as of `asOf`.
 *
 * `resolved` is `resolveCurrentVdot` as of `asOf`; its race and time-trial
 * candidates newer than the plan's last VDOT change (or the plan's creation)
 * are the new evidence. `progress` gives quality-session completion for the
 * unproven raise. The result never lowers the VDOT.
 */
export function evaluateCheckpoint(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  resolved: CheckpointResolution,
  asOf: string,
  opts: EvaluateCheckpointOptions = {},
): CheckpointEvaluation {
  const day = toDateKey(asOf);
  const from = planTrainingVdot(plan, day);
  if (from === null) {
    return {
      action: 'none',
      from: null,
      reason: 'The plan has no training VDOT (a legacy plan): make a new plan to get checkpoints.',
    };
  }
  const flags = opts.flags ?? [];
  const cps = checkpointsAsOf(plan, day);
  const last = cps.at(-1);
  const created = toDateKey(plan.createdAt);
  const evidenceSince = last ? toDateKey(last.date) : created;

  const results = resolved.candidates.filter(
    (c): c is VdotCandidate & { date: string; source: 'race' | 'time_trial' } =>
      (c.source === 'race' || c.source === 'time_trial') &&
      c.date !== null &&
      c.date <= day &&
      STILL_VALID.has(c.rejection),
  );
  const fresh = results
    .filter((c) => c.date > evidenceSince)
    .sort((a, b) => b.normalized - a.normalized || b.date.localeCompare(a.date));
  const best = fresh[0];

  if (best) {
    const what = best.source === 'race' ? 'race' : 'time trial';
    const change = best.normalized / from - 1;
    if (change > CHECKPOINT_RAISE_THRESHOLD) {
      if (last && daysBetween(toDateKey(last.date), day) < CHECKPOINT_MIN_GAP_DAYS) {
        const until = addDays(toDateKey(last.date), CHECKPOINT_MIN_GAP_DAYS);
        return {
          action: 'none',
          from,
          sourceRef: best.sourceRef,
          deferredUntil: until,
          reason: `Your ${what} on ${best.date} (VDOT ${best.normalized}) is faster than the plan's ${from}, but VDOT last changed on ${last.date}: the raise waits until ${until} (no more often than every third week, DRF4 ch. 13).`,
        };
      }
      const to = round1(Math.min(best.normalized, from * (1 + CHECKPOINT_MAX_RAISE)));
      const capped = to < best.normalized;
      return {
        action: 'raise',
        from,
        to,
        source: best.source,
        sourceRef: best.sourceRef,
        reason: capped
          ? `Your ${what} on ${best.date} proved VDOT ${best.normalized}; the plan steps up from ${from} to ${to}, at most ${Math.round(CHECKPOINT_MAX_RAISE * 100)}% at once.`
          : `Your ${what} on ${best.date} proved VDOT ${best.normalized}; the plan steps up from ${from} to ${to}.`,
      };
    }
    // Only a result with nothing faster since the last change is "slower".
    if (change < -CHECKPOINT_RAISE_THRESHOLD) {
      const slow = [...fresh].sort((a, b) => b.date.localeCompare(a.date))[0] as typeof best;
      const flagged = flags.some(
        (f) => f.date >= addDays(slow.date, -CHECKPOINT_FLAG_WINDOW_DAYS) && f.date <= day,
      );
      if (flagged && daysBetween(slow.date, day) <= CHECKPOINT_FLAG_WINDOW_DAYS) {
        return {
          action: 'deload',
          from,
          sourceRef: slow.sourceRef,
          reason: `Your ${slow.source === 'race' ? 'race' : 'time trial'} on ${slow.date} (VDOT ${slow.normalized}) was slower than the plan's ${from}, with low readiness or illness around it: take a deload week; VDOT stays at ${from}.`,
        };
      }
      return {
        action: 'none',
        from,
        sourceRef: best.sourceRef,
        reason: `Your ${what} on ${best.date} (VDOT ${best.normalized}) was slower than the plan's ${from}; one slower result never lowers VDOT.`,
      };
    }
    return {
      action: 'none',
      from,
      sourceRef: best.sourceRef,
      reason: `Your ${what} on ${best.date} (VDOT ${best.normalized}) confirms the plan's ${from}.`,
    };
  }

  // No new race or time trial: the unproven step.
  if (isMarathonPlan(plan)) {
    return {
      action: 'none',
      from,
      reason:
        'A marathon plan follows its goal-VDOT schedule; only a race can raise it further (DRF4 ch. 16).',
    };
  }
  const raceDay = plan.kind === 'build' ? undefined : (plan.goal.date ?? plan.endDate);
  if (raceDay && daysBetween(day, toDateKey(raceDay)) <= CHECKPOINT_UNPROVEN_RACE_DAYS) {
    return {
      action: 'none',
      from,
      reason: `Your race on ${toDateKey(raceDay)} is ${CHECKPOINT_UNPROVEN_RACE_DAYS} days away or less: VDOT stays at ${from} unless a race or time trial proves more.`,
    };
  }
  const levelSince = last ? toDateKey(last.date) : toDateKey(plan.startDate);
  const atLevel = daysBetween(levelSince, day);
  if (atLevel < CHECKPOINT_UNPROVEN_MIN_DAYS) {
    return {
      action: 'none',
      from,
      reason: `VDOT ${from} since ${levelSince}: stay at a level at least ${CHECKPOINT_UNPROVEN_MIN_DAYS / 7} weeks before raising it without a race (DRF4 ch. 2).`,
    };
  }
  const lastResult =
    results
      .map((c) => c.date)
      .sort()
      .at(-1) ?? '';
  if (cps.some((c) => c.source === 'unproven' && c.date > lastResult)) {
    return {
      action: 'none',
      from,
      reason:
        'VDOT was already raised once without a race: race or run a time trial to prove more.',
    };
  }
  if (flags.some((f) => f.date >= levelSince && f.date <= day)) {
    return {
      action: 'none',
      from,
      reason: `Readiness was low or you were ill since ${levelSince}: VDOT stays at ${from}.`,
    };
  }
  const done = new Set(
    progress && progress.planId === plan.id
      ? progress.entries.filter((e) => e.status === 'completed').map((e) => e.key)
      : [],
  );
  const quality = planSessions(plan).filter(
    (s) =>
      s.date >= levelSince &&
      s.date < day &&
      s.session.type !== 'race' &&
      QUALITY_TYPES.has(s.session.type),
  );
  if (quality.length === 0) {
    return {
      action: 'none',
      from,
      reason: `No quality sessions since ${levelSince} to judge a raise by: without a race it needs ${CHECKPOINT_UNPROVEN_MIN_Q} completed.`,
    };
  }
  const completed = quality.filter((s) => done.has(s.key)).length;
  const missing = missingQuality(completed, quality.length);
  if (missing > 0) {
    return {
      action: 'none',
      from,
      reason: `${completed} of ${quality.length} quality sessions completed since ${levelSince}: a raise without a race needs at least ${CHECKPOINT_UNPROVEN_MIN_Q}, and ${Math.round(CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION * 100)}% of them, so ${missing} more to go.`,
    };
  }
  const to = round1(from + CHECKPOINT_UNPROVEN_STEP);
  return {
    action: 'raise',
    from,
    to,
    source: 'unproven',
    reason: `${completed} of ${quality.length} quality sessions completed since ${levelSince} with no warning signs: the plan steps up to VDOT ${to} (DRF4 ch. 2).`,
  };
}

/** The checkpoint a raise records on the plan, dated `asOf`; null for any other action. */
export function checkpointFor(e: CheckpointEvaluation, asOf: string): PlanCheckpoint | null {
  if (e.action !== 'raise' || e.to === undefined || e.from === null || !e.source) return null;
  return {
    date: toDateKey(asOf),
    from: e.from,
    to: e.to,
    source: e.source,
    ...(e.sourceRef ? { sourceRef: e.sourceRef } : {}),
    reason: e.reason.slice(0, 500),
  };
}

/**
 * The VDOT a re-plan should build from (PLAN-032): a raise's new value; else
 * the plan's own training VDOT, so that re-planning never moves paces between
 * checkpoints. Two exceptions lower it to the resolver's value, the only ways
 * VDOT goes down: a break (the resolver's Table 9.1 detraining factor) and an
 * expired source. Without a plan VDOT the resolver's value is used as is.
 */
export function checkpointVdot(
  plan: TrainingPlan,
  e: CheckpointEvaluation,
  resolved: CheckpointResolution,
): Pick<VdotResolution, 'vdot' | 'source'> {
  const fallback = resolved.source ?? 'profile';
  if (e.action === 'raise' && e.to !== undefined) {
    return {
      vdot: e.to,
      source: e.source === 'race' || e.source === 'time_trial' ? e.source : fallback,
    };
  }
  if (e.from === null) return { vdot: resolved.vdot, source: resolved.source };
  const lowers =
    resolved.vdot !== null &&
    resolved.vdot < e.from &&
    (resolved.freshness === 'expired' ||
      resolved.adjustments.some((a) => a.kind === 'detraining' && a.applied));
  return lowers
    ? { vdot: resolved.vdot, source: resolved.source }
    : { vdot: e.from, source: fallback };
}

/** Add a checkpoint to the plan's record (kept oldest first). */
export function withCheckpoint(plan: TrainingPlan, cp: PlanCheckpoint): TrainingPlan {
  const checkpoints = [...(plan.checkpoints ?? []), cp].sort((a, b) =>
    a.date.localeCompare(b.date),
  );
  return { ...plan, checkpoints };
}

/** A plan that was only eased, without the raise as its reason: only the athlete's own `reason` stays. */
export function withoutRaise(plan: TrainingPlan, reason: string | undefined): TrainingPlan {
  const { replanReason: _raise, ...rest } = plan;
  return reason ? plan : rest;
}

/**
 * Apply a raise: {@link replan} as of `opts.asOf` at the new VDOT, so the
 * sessions from the checkpoint day on are re-paced (and the season re-checked
 * against the guardrails) while every kept day keeps its paces; then record
 * the checkpoint. When the saved plan could only be eased (`savedPlanEased`) the
 * raise is still to come, and the plan does not name it. Throws a `ReplanError`
 * as {@link replan} does, and a `RangeError` when `e` is not a raise.
 */
export function applyCheckpoint(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  e: CheckpointEvaluation,
  opts: ReplanOptions,
): ReplanResult & { checkpoint: PlanCheckpoint } {
  const cp = checkpointFor(e, opts.asOf);
  if (!cp) throw new RangeError(`applyCheckpoint needs a raise, got "${e.action}"`);
  const r = replan(plan, progress, {
    ...opts,
    reason: opts.reason ?? cp.reason,
    currentVdot: { vdot: cp.to, source: cp.source === 'unproven' ? 'profile' : cp.source },
  });
  if (r.savedPlanEased) return { ...r, plan: withoutRaise(r.plan, opts.reason), checkpoint: cp };
  return { ...r, plan: withCheckpoint(r.plan, cp), checkpoint: cp };
}

/**
 * Readiness flags from resting HR (RACE-023): every day from `from` to `to`
 * with a reading whose 7-day trend is `elevated`. Low readiness from load
 * alone (TSB, ACWR) is not a flag here: it reflects the plan itself.
 */
export function readinessFlags(
  wellness: readonly WellnessDay[],
  from: string,
  to: string,
): CheckpointFlag[] {
  const a = toDateKey(from);
  const b = toDateKey(to);
  const days = [...new Set(wellness.map((w) => w.date).filter((d) => d >= a && d <= b))].sort();
  return days
    .filter((d) => restingHrTrend([...wellness], d).flag === 'elevated')
    .map((date) => ({ date, kind: 'readiness' as const }));
}
