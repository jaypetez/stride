/**
 * Re-planning as the surfaces run it (PLAN-031): CLI `stride plan --replan`
 * and `--undo-replan`, API `POST /plan/replan` and `POST /plan/replan/undo`.
 * The pure primitive is `replan` in `coach/replan.ts`; this module reads the
 * athlete's state from the store (or the demo fixtures), and saves.
 */
import {
  type Activity,
  AthleteProfile,
  type DailyLoad,
  type GuardrailViolation,
  type PlanProgress,
  type PlanProgressSummary,
  type PlanValidation,
  type TrainingPlan,
  type WellnessDay,
} from '@stride/schemas';
import { rememberNote } from './check-in';
import {
  type CheckpointEvaluation,
  checkpointFor,
  checkpointVdot,
  evaluateCheckpoint,
  readinessFlags,
  withCheckpoint,
  withoutRaise,
} from './coach/checkpoints';
import { buildCoachContext } from './coach/context';
import type { ExtraLongRunsDone } from './coach/daniels-plan';
import { breakBeforeRaise, raiseWaitsForReturn } from './coach/disruptions';
import { EXTRA_LONG_RUN_WAIT_DAYS, type ExtraLongRuns } from './coach/extra-long-runs';
import { matchPlan, mondayOnOrBefore, planSessions, summarizeProgress } from './coach/matching';
import { buildAthletePlan, danielsPlanInputs, planHistoryRuns } from './coach/plan-inputs';
import { painHoldAhead } from './coach/plan-keep';
import {
  extraLongRunsNotUntil,
  extraLongRunsReplaced,
  ReplanError,
  type ReplanErrorCode,
  replan,
  replanWeekStart,
  restoreLongRuns,
  trimmedDays,
} from './coach/replan';
import { classifyIllness, detectRedFlags } from './coach/safety';
import { localCreatedAt, type StrideConfig } from './config';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory } from './fixtures';
import {
  CHECK_IN_UNSAVED,
  type KeptCheckIn,
  loadKeptCheckIn,
  pausedReasons,
  planAsHeld,
} from './kept-check-in';
import { logger } from './log';
import { addDays, toDateKey } from './science/dates';
import { RUNNING_LOAD_SPORTS, runningDays } from './science/load-series';
import type { VdotResolution } from './science/vdot-resolver';
import type { LocalStore } from './store/index';
import { demoCurrentVdot, loadCurrentVdot } from './time-trials';

const log = logger.child('plan-replan');

/** What every surface returns for a re-plan. */
export interface ReplanView {
  plan: TrainingPlan;
  validation: PlanValidation;
  /** The plan's progress after the re-plan (kept history only). */
  progress: PlanProgressSummary;
  replan: {
    revision: number;
    replannedFrom: string;
    fromWeek: number;
    /** True when the rest could not be rebuilt, so the saved plan was only eased (no VDOT raise either). */
    savedPlanEased?: boolean;
    /** #1219: whether the longer long runs the runner asked for are in, and why not. */
    extraLongRuns?: ExtraLongRuns;
    /** #1323: the days ahead that got less running, to stay close to what was run lately. */
    trimmedDays?: string[];
    reason?: string;
    keptDays: string[];
    regeneratedDays: string[];
    /** The builder inputs: the VDOT and weekly km the rest was built from. */
    vdot: number;
    vdotSource: string;
    recentWeeklyKm: number;
    measuredWeeklyKm: number;
    repairs: GuardrailViolation[];
    /**
     * PLAN-032: the VDOT checkpoint evaluated with the re-plan. A `raise` was
     * applied (and recorded in `plan.checkpoints`) unless `savedPlanEased`;
     * otherwise the rest was
     * rebuilt at the plan's own training VDOT.
     */
    checkpoint: CheckpointEvaluation;
  };
}

/** Why a surface re-plan was refused. */
export type ReplanViewError =
  | { error: 'no_plan' }
  /** The reason describes a STOP symptom: nothing is re-planned or saved. */
  | { error: 'safety-stop'; message: string }
  | { error: ReplanErrorCode; message: string; violations: GuardrailViolation[] };

/** The athlete's state a re-plan reads. */
interface ReplanState {
  plan: TrainingPlan;
  /** When the plan was made, on the athlete's day; the plan's own `createdAt` when absent. */
  madeAt?: string;
  progress: PlanProgress | null;
  profile: AthleteProfile;
  activities: readonly Activity[];
  dailyLoads?: DailyLoad[];
  currentVdot: VdotResolution;
  /** Resting-HR check-ins, for the checkpoint's readiness flags. */
  wellness?: readonly WellnessDay[];
  /** #1279: the illness the runner told in a note, as it holds today (live only). */
  kept?: KeptCheckIn;
}

/** Days of wellness history read for readiness flags: the unproven window plus slack. */
const CHECKPOINT_FLAG_LOOKBACK_DAYS = 56;

/** The days with a run: the durable loads, and the stored runs they may not hold yet. */
function daysRun({ dailyLoads, activities }: ReplanState) {
  const runs = activities.filter((a) => RUNNING_LOAD_SPORTS.has(a.sportType));
  return [
    ...runningDays(dailyLoads ?? [], activities),
    ...runs.map((a) => ({ date: a.startDateLocal ?? a.startDate, durationSec: a.movingTime })),
  ];
}

/**
 * Evaluate the plan's VDOT checkpoint as of `nowIso` (PLAN-032). A raise waits for the days a kept illness holds, for the
 * pain days saved in the plan, and for the return from a break.
 */
function evaluateStateCheckpoint(state: ReplanState, nowIso: string): CheckpointEvaluation {
  const day = toDateKey(nowIso);
  const plan = state.madeAt ? { ...state.plan, createdAt: state.madeAt } : state.plan;
  const evaluated = evaluateCheckpoint(plan, state.progress, state.currentVdot, day, {
    flags: readinessFlags(state.wellness ?? [], addDays(day, -CHECKPOINT_FLAG_LOOKBACK_DAYS), day),
  });
  const waits =
    Boolean(state.kept?.hold) ||
    painHoldAhead(state.plan, day) ||
    raiseWaitsForReturn(state.progress, daysRun(state), day);
  return evaluated.action === 'raise' && waits
    ? { action: 'none', from: evaluated.from, reason: 'The VDOT raise waits for now.' }
    : evaluated;
}

/** The refusal when the athlete's reason describes a STOP symptom, else null. */
function reasonStop(
  reason: string | undefined,
): Extract<ReplanViewError, { error: 'safety-stop' }> | null {
  const stop = detectRedFlags({ text: reason }).find((f) => f.severity === 'stop');
  return stop
    ? { error: 'safety-stop', message: `${stop.message} The plan was not changed.` }
    : null;
}

/** The refusal while the kept answer stops training (#1279), else null. */
function pausedStop(kept: KeptCheckIn | undefined): ReplanViewError | null {
  const paused = pausedReasons(kept);
  return paused
    ? { error: 'safety-stop', message: `${paused.join(' ')} The plan was not changed.` }
    : null;
}

/** What a kept answer asks of a rebuild or an undo: the days it holds, and the last one for the longer long runs. */
const heldBy = (kept: KeptCheckIn | undefined) => ({
  ...(kept?.held.length ? { held: kept.held } : {}),
  ...(kept?.easedUntil ? { easedUntil: kept.easedUntil } : {}),
});

/** The last day `kept` holds or held, and at least `day`. */
const easedUntilOr = (day: string, kept: KeptCheckIn): string =>
  [day, kept.easedUntil ?? day].sort()[1] as string;

/** Run `replan` over a state; the CTL seed is the fitness the day before the rebuilt week. */
function runReplan(
  state: ReplanState,
  nowIso: string,
  reason: string | undefined,
  checkpoint: CheckpointEvaluation = evaluateStateCheckpoint(state, nowIso),
): { view: ReplanView; progress: PlanProgress | null } | ReplanViewError {
  const cp = checkpointFor(checkpoint, nowIso);
  const weekStart = replanWeekStart(state.plan, nowIso);
  const seed = buildCoachContext({
    activities: [...state.activities],
    profile: state.profile,
    asOfDate: `${addDays(weekStart, -1)}T23:59:59Z`,
    dailyLoads: state.dailyLoads,
  }).fitness;
  try {
    const r = replan(state.plan, state.progress, {
      asOf: nowIso,
      ...(reason ? { reason } : cp ? { reason: cp.reason } : {}),
      profile: state.profile,
      runs: planHistoryRuns(state.activities),
      currentVdot: checkpointVdot(state.plan, checkpoint, state.currentVdot),
      ...(cp ? { gap: breakBeforeRaise(state.progress, daysRun(state), nowIso) } : {}),
      ...heldBy(state.kept),
      athleteContext: {
        ...(seed ? { seedCtl: seed.ctl, seedAtl: seed.atl } : {}),
        experienceLevel: state.profile.experienceLevel,
      },
    });
    let plan = r.plan;
    if (cp) plan = r.savedPlanEased ? withoutRaise(plan, reason) : withCheckpoint(plan, cp);
    return {
      progress: r.progress,
      view: {
        plan,
        validation: r.validation,
        progress: summarizeProgress(r.plan, r.progress, nowIso),
        replan: {
          revision: r.plan.revision ?? 1,
          replannedFrom: r.replannedFrom,
          fromWeek: r.fromWeek,
          ...(r.savedPlanEased ? { savedPlanEased: true } : {}),
          ...(r.extraLongRuns ? { extraLongRuns: r.extraLongRuns } : {}),
          ...(r.untrimmed ? { trimmedDays: trimmedDays(r) } : {}),
          ...(plan.replanReason ? { reason: plan.replanReason } : {}),
          keptDays: r.keptDays,
          regeneratedDays: r.regeneratedDays,
          vdot: r.inputs.vdot,
          vdotSource: r.inputs.vdotSource,
          recentWeeklyKm: r.inputs.recentWeeklyKm,
          measuredWeeklyKm: r.inputs.measuredWeeklyKm,
          repairs: r.repairs,
          checkpoint,
        },
      },
    };
  } catch (err) {
    if (err instanceof ReplanError) {
      return { error: err.code, message: err.message, violations: err.violations };
    }
    throw err;
  }
}

/** Days before the demo "today" the demo re-plan's original plan starts (then back to a Monday). */
export const DEMO_REPLAN_LEAD_DAYS = 21;

/**
 * The plan the demo re-plans: the demo 10k goal's Daniels plan, started on the
 * Monday on or before {@link DEMO_REPLAN_LEAD_DAYS} days before `nowIso` and
 * built from the demo history as of then, so the bundled runs fill its first
 * weeks and the days since are missed. Deterministic for a given `nowIso`.
 */
export function demoReplanPlan(nowIso: string): TrainingPlan {
  const goal = demoGoal(nowIso);
  const start = mondayOnOrBefore(addDays(toDateKey(nowIso), -DEMO_REPLAN_LEAD_DAYS));
  const weeks =
    Math.floor((Date.parse(goal.date ?? start) - Date.parse(start)) / 86_400_000 / 7) + 1;
  const asOf = addDays(start, -1);
  const inputs = danielsPlanInputs({
    profile: DEMO_PROFILE,
    runs: planHistoryRuns(demoHistory()),
    asOf,
    currentVdot: demoCurrentVdot(`${asOf}T00:00:00Z`),
  });
  return buildAthletePlan(inputs, {
    goal,
    startDate: start,
    weeks,
    asOf: `${asOf}T00:00:00Z`,
    planId: `demo-replan-${start}`,
  }).result.plan;
}

/** What was done of {@link demoReplanPlan}: the bundled runs matched to it. */
export function demoReplanProgress(nowIso: string): PlanProgress {
  const activities = [...demoHistory(), demoActivity()];
  return matchPlan(demoReplanPlan(nowIso), activities, [], nowIso, { profile: DEMO_PROFILE });
}

/** The demo re-plan: read-only, deterministic for a given `nowIso`. */
export function demoReplanView(nowIso: string, reason?: string): ReplanView | ReplanViewError {
  const stop = reasonStop(reason);
  if (stop) return stop;
  const plan = demoReplanPlan(nowIso);
  const activities = [...demoHistory(), demoActivity()];
  const progress = demoReplanProgress(nowIso);
  const out = runReplan(
    {
      plan,
      progress,
      profile: DEMO_PROFILE,
      activities,
      currentVdot: demoCurrentVdot(nowIso),
    },
    nowIso,
    reason,
  );
  return 'error' in out ? out : out.view;
}

/**
 * Re-plan the saved plan as of `nowIso` and save it, keeping the previous
 * revision for one level of undo. Progress is first recomputed (as
 * `stride sync` would store it) so today's matched runs count as history.
 * A reason that describes a STOP symptom is refused and changes nothing, and so is
 * any re-plan while a kept answer stops training (#1279). The days that answer holds
 * get no more running than they had, and the view shows them as they are held.
 * `clock` is the config, so a pinned STRIDE_NOW stays independent of the zone.
 */
export async function replanStoredPlan(
  store: LocalStore,
  nowIso: string,
  reason?: string,
  clock: Pick<StrideConfig, 'now'> = {},
): Promise<ReplanView | ReplanViewError> {
  const stop = reasonStop(reason);
  if (stop) {
    // As in a note (#1279): the stop is kept until a clinician has cleared the runner.
    const kept = await rememberNote(store, reason, nowIso);
    return kept.unsaved ? { ...stop, message: `${stop.message} ${CHECK_IN_UNSAVED}` } : stop;
  }
  const state = await loadReplanState(store, nowIso, clock);
  if (!state) return { error: 'no_plan' };
  // A reason mostly tells of an illness that is over ("back from the flu"), so it holds no day. But a
  // longer long run waits after it.
  if (state.kept && classifyIllness(reason) !== 'none') {
    state.kept = { ...state.kept, easedUntil: easedUntilOr(toDateKey(nowIso), state.kept) };
  }
  const paused = pausedStop(state.kept);
  if (paused) return paused;
  const out = runReplan(state, nowIso, reason);
  if ('error' in out) return out;
  await store.savePlanRevision(
    { plan: out.view.plan, progress: out.progress },
    { plan: state.plan, progress: state.stored },
  );
  return { ...out.view, plan: planAsHeld(out.view.plan, state.kept, nowIso, out.progress) };
}

/** The saved plan and the athlete's state, with progress re-matched as of `nowIso`. */
async function loadReplanState(
  store: LocalStore,
  nowIso: string,
  clock: Pick<StrideConfig, 'now'>,
): Promise<(ReplanState & { stored: PlanProgress | null }) | null> {
  const plan = await store.loadPlan();
  if (!plan) return null;
  const [activities, storedProfile, dailyLoads, stored, currentVdot, wellness, kept] =
    await Promise.all([
      store.loadActivities(),
      store.loadProfile(),
      store.loadDailyLoads(),
      store.loadPlanProgress(),
      loadCurrentVdot(store, nowIso),
      store.loadWellness(),
      loadKeptCheckIn(store, nowIso),
    ]);
  const profile = storedProfile ?? AthleteProfile.parse({});
  const prior = stored?.planId === plan.id ? stored : null;
  const progress = matchPlan(plan, activities, prior?.overrides ?? [], nowIso, { profile, prior });
  const madeAt = localCreatedAt(plan.createdAt, clock);
  return {
    plan,
    madeAt,
    progress,
    profile,
    activities,
    dailyLoads,
    currentVdot,
    wellness,
    kept,
    stored,
  };
}

/**
 * #1219: the last day without a longer long run for a new plan that replaces the
 * saved one, from that plan's breaks, holds and own wait, and from the kept illness
 * (#1279); undefined without any.
 * Never throws: a saved plan that cannot be read must not block the new one, and
 * could hide a break, so the wait is then the full 14 days from today.
 */
export async function loadLongRunsWait(
  store: LocalStore,
  nowIso: string,
): Promise<string | undefined> {
  const today = toDateKey(nowIso);
  try {
    const state = await loadReplanState(store, nowIso, {});
    if (!state) {
      const { easedUntil } = await loadKeptCheckIn(store, nowIso);
      return easedUntil && addDays(easedUntil, EXTRA_LONG_RUN_WAIT_DAYS);
    }
    return extraLongRunsNotUntil(
      state.plan,
      state.progress,
      { asOf: nowIso, runs: planHistoryRuns(state.activities), ...heldBy(state.kept) },
      today,
    );
  } catch (err) {
    // The class only: the message can quote the file.
    log.warn('The saved plan cannot be read; no longer long run for 14 days', {
      error: err instanceof Error ? err.name : 'unknown',
    });
    const kept = await loadKeptCheckIn(store, nowIso);
    return addDays(easedUntilOr(today, kept), EXTRA_LONG_RUN_WAIT_DAYS);
  }
}

/**
 * #1219: the longer long runs of the saved plan, for a new plan that replaces it: the
 * easier week after the last one stays. Never throws: a plan that cannot be read must
 * not block the new one, which then waits 14 days ({@link loadLongRunsWait}).
 */
export async function loadLongRunsReplaced(
  store: LocalStore,
  nowIso: string,
): Promise<ExtraLongRunsDone | undefined> {
  try {
    const plan = await store.loadPlan();
    if (!plan?.weeks.some((w) => w.extraLongRun)) return undefined;
    const runs = planHistoryRuns(await store.loadActivities());
    return extraLongRunsReplaced(plan, runs, toDateKey(nowIso));
  } catch {
    return undefined;
  }
}

/**
 * The saved plan a new one replaces, for the days a kept illness holds (#1279). A plan that
 * cannot be read is none: it must not block a new one, whose held days are then only made easy.
 */
export async function loadReplacedPlan(store: LocalStore): Promise<TrainingPlan | null> {
  return store.loadPlan().catch(() => null);
}

/**
 * #1279: hold the longer long runs (#1219) of the saved plan to what the kept illness
 * leaves: back to the normal limits while it holds, none for 14 days after it. Saved
 * in the plan, with the day it waits for and not why, so it outlives a deleted answer.
 * No new revision: an undo of an earlier re-plan stays possible, and keeps to the same.
 * `kept`: when the store does not have it. Never throws, and never shows a plan it
 * could not read: a check-in must work whatever the plan is like.
 */
export async function settleLongRuns(
  store: LocalStore,
  nowIso: string,
  kept?: KeptCheckIn,
): Promise<void> {
  try {
    const state = await loadReplanState(store, nowIso, {});
    const by = kept ?? state?.kept;
    if (!state || !by?.easedUntil) return;
    const { plan } = restoreLongRuns(state.plan, state.plan, state.progress, {
      asOf: nowIso,
      runs: planHistoryRuns(state.activities),
      ...heldBy(by),
    });
    if (JSON.stringify(plan) === JSON.stringify(state.plan)) return;
    const was = JSON.stringify(state.plan);
    // Only the plan this was worked out for: another one may have been saved meanwhile.
    await store.updatePlan((current) => (JSON.stringify(current) === was ? plan : null));
  } catch (err) {
    log.warn('The long runs of the saved plan could not be checked', {
      error: err instanceof Error ? err.name : 'unknown',
    });
  }
}

/** What a sync-time checkpoint did (PLAN-032). */
export interface PlanCheckpointRun {
  checkpoint: CheckpointEvaluation;
  /** True when a raise was applied and the re-planned plan saved. */
  applied: boolean;
  /**
   * True when the plan was only made easier for now, at its old paces, and
   * saved like that: the raise is still to come.
   */
  eased?: true;
  /** The saved plan's revision after an applied raise or an easing. */
  revision?: number;
  /** Why an evaluated raise could not be applied (the re-plan was refused). */
  error?: string;
}

/**
 * The sync-time checkpoint (PLAN-032): evaluate the saved plan's VDOT as of
 * `nowIso` and, on a raise, re-plan from today at the new VDOT and save it
 * (the previous revision is kept for one undo). Null without a saved plan.
 * Every other outcome (none, deferred, deload) only reports.
 */
export async function checkpointStoredPlan(
  store: LocalStore,
  nowIso: string,
  clock: Pick<StrideConfig, 'now'> = {},
): Promise<PlanCheckpointRun | null> {
  const state = await loadReplanState(store, nowIso, clock);
  if (!state) return null;
  const checkpoint = evaluateStateCheckpoint(state, nowIso);
  if (checkpoint.action !== 'raise') return { checkpoint, applied: false };
  const out = runReplan(state, nowIso, undefined, checkpoint);
  if ('error' in out) {
    return { checkpoint, applied: false, error: 'message' in out ? out.message : out.error };
  }
  await store.savePlanRevision(
    { plan: out.view.plan, progress: out.progress },
    { plan: state.plan, progress: state.stored },
  );
  const { revision, savedPlanEased } = out.view.replan;
  return savedPlanEased
    ? { checkpoint, applied: false, eased: true, revision }
    : { checkpoint, applied: true, revision };
}

/**
 * The restored plan's progress after an undo (#1028): what the re-plan replaced
 * plus what was recorded since, for the days the restored plan has a session.
 * The newer record wins. A run already pruned from the raw cache can't be
 * matched again, so its match has to come from here.
 */
function restoredProgress(
  plan: TrainingPlan,
  prev: PlanProgress | null,
  current: PlanProgress | null,
): PlanProgress | null {
  if (current?.planId !== plan.id) return prev;
  const keys = new Set(planSessions(plan).map((s) => s.key));
  const overrides = new Map(
    [...(prev?.overrides ?? []), ...current.overrides]
      .filter((o) => keys.has(o.key))
      .map((o) => [o.key, o]),
  );
  const entries = new Map(
    current.entries.filter((e) => keys.has(e.key)).map((e) => [e.key, e] as const),
  );
  const matched = new Set([...entries.values()].map((e) => e.activityId));
  for (const e of prev?.entries ?? []) {
    // Not when the user released the session or its run has moved to another one.
    const action = overrides.get(e.key)?.action;
    if (entries.has(e.key) || action === 'skipped' || action === 'unlink') continue;
    if (e.activityId !== undefined && matched.has(e.activityId)) continue;
    entries.set(e.key, e);
  }
  const byKey = (a: { key: string }, b: { key: string }) => a.key.localeCompare(b.key);
  return {
    ...current,
    entries: [...entries.values()].sort(byKey),
    overrides: [...overrides.values()].sort(byKey),
  };
}

/** What an undo restored; `reasons` says why some longer long runs (#1219) did not come back. */
export interface RestoredReplan {
  plan: TrainingPlan;
  reasons: string[];
}

/**
 * Undo the last re-plan of the saved plan as of `nowIso`; null when there is
 * nothing to undo. The plan comes back as it was, but no longer long run comes
 * back over its limits ({@link restoreLongRuns}). It is returned as a kept illness
 * leaves it today (#1279).
 */
export async function undoStoredReplan(
  store: LocalStore,
  nowIso: string,
  clock: Pick<StrideConfig, 'now'> = {},
): Promise<RestoredReplan | null> {
  const state = await loadReplanState(store, nowIso, clock);
  let reasons: string[] = [];
  const plan = await store.undoPlanRevision(restoredProgress, (prev, current) => {
    const r = restoreLongRuns(prev, current, state?.progress ?? null, {
      asOf: nowIso,
      runs: planHistoryRuns(state?.activities ?? []),
      ...heldBy(state?.kept),
    });
    reasons = r.reasons;
    return r.plan;
  });
  return plan && { plan: planAsHeld(plan, state?.kept, nowIso, state?.progress ?? null), reasons };
}
