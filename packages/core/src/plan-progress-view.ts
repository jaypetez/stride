import {
  type Activity,
  AthleteProfile,
  type PlanProgress,
  type PlanProgressAction,
  type PlanProgressOverride,
  type PlanProgressSummary,
  type PlanSessionStatus,
  type TrainingPlan,
  type WorkoutType,
} from '@stride/schemas';
import {
  markedTooEarly,
  matchPlan,
  mondayOnOrBefore,
  planSessions,
  sessionKey,
  summarizeProgress,
} from './coach/matching';
import { planAsShown } from './coach/plan-shown';
import { buildPlanSkeleton } from './coach/planner';
import { planDayDate } from './coach/replan';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory } from './fixtures';
import { loadKeptCheckIn, planAsHeld } from './kept-check-in';
import { addDays, toDateKey } from './science/dates';
import type { LocalStore } from './store/index';

/**
 * Plan progress (PLAN-030) as every surface shows it: the summary counts plus
 * one row per matchable session, its status (or `pending`) and, when matched,
 * the activity's actuals. CLI and API render this one object.
 */
export interface PlanProgressSession {
  key: string;
  date: string;
  index: number;
  type: WorkoutType;
  title: string;
  targetDistanceM?: number;
  targetDurationSec?: number;
  status: PlanSessionStatus | 'pending';
  activityId?: string;
  actualDistanceM?: number;
  actualDurationSec?: number;
  actualPaceSecPerKm?: number;
  matchedAt?: string;
  source?: 'matcher' | 'user';
}

export interface PlanProgressView {
  planId: string;
  summary: PlanProgressSummary;
  sessions: PlanProgressSession[];
  overrides: PlanProgressOverride[];
}

/**
 * Join a plan's sessions with their progress entries. `held` is the plan as a kept
 * illness leaves it (#1279): a session still to come reads as it is there.
 */
export function planProgressView(
  plan: TrainingPlan,
  progress: PlanProgress,
  asOf: string,
  held: TrainingPlan = plan,
): PlanProgressView {
  const shown = planAsShown(held, progress);
  const now = new Map(
    shown.weeks.flatMap((w) =>
      w.days.flatMap((d) =>
        d.sessions.map((s, i) => [sessionKey(planDayDate(shown, w, d), i), s] as const),
      ),
    ),
  );
  const byKey = new Map(
    (progress.planId === plan.id ? progress.entries : []).map((e) => [e.key, e]),
  );
  const sessions = planSessions(planAsShown(plan, progress)).map((s): PlanProgressSession => {
    const e = byKey.get(s.key);
    const session = e ? s.session : (now.get(s.key) ?? s.session);
    const row: PlanProgressSession = {
      key: s.key,
      date: s.date,
      index: s.index,
      type: session.type,
      title: session.title,
      status: e?.status ?? 'pending',
    };
    if (session.targetDistanceM !== undefined) row.targetDistanceM = session.targetDistanceM;
    if (session.targetDurationSec !== undefined) row.targetDurationSec = session.targetDurationSec;
    if (e) {
      for (const k of ENTRY_FIELDS) if (e[k] !== undefined) Object.assign(row, { [k]: e[k] });
    }
    return row;
  });
  return {
    planId: plan.id,
    summary: summarizeProgress(plan, progress, asOf),
    sessions,
    overrides: progress.planId === plan.id ? progress.overrides : [],
  };
}

/** Entry fields copied onto a session row when present. */
const ENTRY_FIELDS = [
  'activityId',
  'actualDistanceM',
  'actualDurationSec',
  'actualPaceSecPerKm',
  'matchedAt',
  'source',
] as const;

/** Days before the demo "today" the demo progress plan starts (then back to a Monday). */
export const DEMO_PROGRESS_LEAD_DAYS = 21;

/**
 * The demo plan progress is tracked against: an 8-week build plan from the
 * deterministic skeleton (no LLM), starting on the Monday on or before
 * {@link DEMO_PROGRESS_LEAD_DAYS} days before `nowIso`, so the bundled demo
 * history falls in its first weeks. With the default demo "today"
 * (2026-07-09) it starts on Monday 2026-06-15.
 */
export function demoProgressPlan(nowIso: string): TrainingPlan {
  const start = mondayOnOrBefore(addDays(toDateKey(nowIso), -DEMO_PROGRESS_LEAD_DAYS));
  return buildPlanSkeleton({
    profile: DEMO_PROFILE,
    goal: demoGoal(nowIso),
    weeks: 8,
    startDate: start,
    planId: `demo-progress-${start}`,
    createdAt: nowIso,
    kind: 'build',
  });
}

/**
 * The demo progress view: {@link demoProgressPlan} matched against the bundled
 * history as of `nowIso`, with `overrides` applied in memory. Read-only and
 * deterministic for a given `nowIso`.
 */
export function demoPlanProgressView(
  nowIso: string,
  overrides: readonly PlanProgressOverride[] = [],
): PlanProgressView {
  const plan = demoProgressPlan(nowIso);
  const progress = matchPlan(plan, [...demoHistory(), demoActivity()], overrides, nowIso, {
    profile: DEMO_PROFILE,
  });
  return planProgressView(plan, progress, nowIso);
}

/**
 * Recompute the stored plan's progress from the store's activities, the stored
 * progress (kept matches of pruned activities) and its overrides. Pure read.
 */
async function computeLive(
  store: LocalStore,
  plan: TrainingPlan,
  nowIso: string,
  extra: {
    activities?: Activity[];
    profile?: AthleteProfile;
    removedActivityIds?: Iterable<string>;
  },
  prior: PlanProgress | null,
): Promise<PlanProgress> {
  const current = prior?.planId === plan.id ? prior : null;
  return matchPlan(
    plan,
    extra.activities ?? (await store.loadActivities()),
    current?.overrides ?? [],
    nowIso,
    {
      profile: extra.profile ?? (await store.loadProfile()) ?? AthleteProfile.parse({}),
      prior: current,
      removedActivityIds: extra.removedActivityIds,
    },
  );
}

/**
 * The live view: the saved plan's progress recomputed in memory as of
 * `nowIso` (nothing is written). Null when no plan is saved.
 */
export async function loadPlanProgressView(
  store: LocalStore,
  nowIso: string,
): Promise<PlanProgressView | null> {
  const plan = await store.loadPlan();
  if (!plan) return null;
  const progress = await computeLive(store, plan, nowIso, {}, await store.loadPlanProgress());
  const kept = await loadKeptCheckIn(store, nowIso);
  return planProgressView(plan, progress, nowIso, planAsHeld(plan, kept, nowIso, progress));
}

/** The saved plan's progress recomputed in memory as of `nowIso` (never written). */
export async function loadLivePlanProgress(
  store: LocalStore,
  plan: TrainingPlan,
  nowIso: string,
): Promise<PlanProgress> {
  return computeLive(store, plan, nowIso, {}, await store.loadPlanProgress());
}

/** The progress summary for `GET /plan` (computed in memory, never written). */
export async function loadPlanProgressSummary(
  store: LocalStore,
  plan: TrainingPlan,
  nowIso: string,
): Promise<PlanProgressSummary> {
  const progress = await computeLive(store, plan, nowIso, {}, await store.loadPlanProgress());
  return summarizeProgress(plan, progress, nowIso);
}

/**
 * Sync step (PLAN-030): match the retained activities to the saved plan and
 * write `plan-progress.json`, so each match is stored before its raw activity
 * expires. No-op (null) when no plan is saved.
 */
export async function refreshPlanProgress(
  store: LocalStore,
  params: {
    nowIso: string;
    activities?: Activity[];
    profile?: AthleteProfile;
    removedActivityIds?: Iterable<string>;
  },
): Promise<PlanProgressSummary | null> {
  const plan = await store.loadPlan();
  if (!plan) return null;
  const activities = params.activities ?? (await store.loadActivities());
  const profile = params.profile ?? (await store.loadProfile()) ?? AthleteProfile.parse({});
  const removed = [...(params.removedActivityIds ?? [])];
  const stored = await store.updatePlanProgress((prior) => {
    const current = prior?.planId === plan.id ? prior : null;
    return matchPlan(plan, activities, current?.overrides ?? [], params.nowIso, {
      profile,
      prior: current,
      removedActivityIds: removed,
    });
  });
  return summarizeProgress(plan, stored, params.nowIso);
}

/**
 * The session key for a `stride plan mark` argument: a full key
 * (`2026-07-06.0`) as-is when the plan has it, or a date (`2026-07-06`) with an
 * optional index, defaulting to that day's first matchable session. Null when
 * the plan has no such session.
 */
export function resolveSessionKey(
  plan: TrainingPlan,
  dateOrKey: string,
  index?: number,
): string | null {
  const sessions = planSessions(plan);
  if (sessions.some((s) => s.key === dateOrKey) && index === undefined) return dateOrKey;
  const onDay = sessions.filter((s) => s.date === dateOrKey);
  const hit = index === undefined ? onDay[0] : onDay.find((s) => s.index === index);
  return hit?.key ?? null;
}

/** Why a plan-progress override was refused. */
export type MarkSessionError = 'no_plan' | 'not_found' | 'too_early';

/** Upsert `override` into `overrides` (one per key, the new one wins). */
export function withOverride(
  overrides: readonly PlanProgressOverride[],
  override: PlanProgressOverride,
): PlanProgressOverride[] {
  return [...overrides.filter((o) => o.key !== override.key), override].sort((a, b) =>
    a.key.localeCompare(b.key),
  );
}

/**
 * Record the user's override of one session of the saved plan and re-match:
 * writes `plan-progress.json`. Overrides always win over the matcher, also
 * across later syncs. `too_early` for a race marked done before its day:
 * nothing is written then, so an earlier mark stays.
 */
export async function markPlanSession(
  store: LocalStore,
  key: string,
  action: PlanProgressAction,
  nowIso: string,
): Promise<{ view: PlanProgressView } | { error: MarkSessionError }> {
  const plan = await store.loadPlan();
  if (!plan) return { error: 'no_plan' };
  if (!planSessions(plan).some((s) => s.key === key)) return { error: 'not_found' };
  const override: PlanProgressOverride = { key, action, setAt: nowIso };
  if (markedTooEarly(plan, override, nowIso)) return { error: 'too_early' };
  const [activities, profile] = await Promise.all([store.loadActivities(), store.loadProfile()]);
  const stored = await store.updatePlanProgress((prior) => {
    const current = prior?.planId === plan.id ? prior : null;
    return matchPlan(plan, activities, withOverride(current?.overrides ?? [], override), nowIso, {
      profile: profile ?? AthleteProfile.parse({}),
      prior: current,
    });
  });
  const kept = await loadKeptCheckIn(store, nowIso);
  return {
    view: planProgressView(plan, stored, nowIso, planAsHeld(plan, kept, nowIso, stored)),
  };
}

/**
 * The demo override: applied to the demo progress in memory, never saved.
 * `not_found` when the demo plan has no such session.
 */
export function markDemoPlanSession(
  key: string,
  action: PlanProgressAction,
  nowIso: string,
): { view: PlanProgressView } | { error: MarkSessionError } {
  const plan = demoProgressPlan(nowIso);
  if (!planSessions(plan).some((s) => s.key === key)) return { error: 'not_found' };
  const override: PlanProgressOverride = { key, action, setAt: nowIso };
  if (markedTooEarly(plan, override, nowIso)) return { error: 'too_early' };
  return { view: demoPlanProgressView(nowIso, [override]) };
}
