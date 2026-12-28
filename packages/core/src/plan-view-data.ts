import type { PlanProgress, PlanProgressSummary, TrainingPlan, Units } from '@stride/schemas';
import { generatePlan } from './coach/coach';
import { buildCoachContext } from './coach/context';
import { matchPlan, mondayOnOrBefore, summarizeProgress } from './coach/matching';
import { type PlanView, planView } from './coach/plan-view';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory } from './fixtures';
import { loadKeptCheckIn, planAsHeld } from './kept-check-in';
import { loadLivePlanProgress } from './plan-progress-view';
import { addDays, toDateKey } from './science/dates';
import type { LocalStore } from './store/index';
import { demoCurrentVdot } from './time-trials';

/**
 * PLAN-043: gathers the plan view's inputs (the bundled demo data or the
 * store) for `GET /plan`, `POST /plan` and the web "Training plan" card. The
 * view itself is `coach/plan-view.ts`. Read-only.
 */

/** Days before the demo "today" the demo season starts (then back to a Monday). */
export const DEMO_PLAN_LEAD_DAYS = 21;

export interface StoredPlanView {
  plan: TrainingPlan;
  progress: PlanProgressSummary;
  visuals: PlanView;
}

/** Whole plan weeks from Monday `start` through `raceDay` (at least 1). */
function weeksThrough(start: string, raceDay: string): number {
  const days = Math.round((Date.parse(raceDay) - Date.parse(start)) / 86_400_000) + 1;
  return Math.max(1, Math.ceil(days / 7));
}

/**
 * The demo season: the deterministic Daniels race plan (no LLM) toward the
 * demo 10k goal, starting on the Monday on or before
 * {@link DEMO_PLAN_LEAD_DAYS} days before `nowIso` and running through race
 * week, matched against the bundled history so its first weeks show completed
 * runs. With the default demo "today" (2026-07-09) it runs 2026-06-15 to
 * 2026-09-06. Read-only and deterministic for a given `nowIso`.
 */
export async function demoPlanView(nowIso: string): Promise<StoredPlanView> {
  const goal = demoGoal(nowIso);
  const start = mondayOnOrBefore(addDays(toDateKey(nowIso), -DEMO_PLAN_LEAD_DAYS));
  const weeks = weeksThrough(start, toDateKey(goal.date ?? addDays(start, 83)));
  const context = buildCoachContext({
    activities: demoHistory(),
    profile: DEMO_PROFILE,
    goal,
    asOfDate: nowIso,
  });
  const { plan } = await generatePlan({
    profile: DEMO_PROFILE,
    goal,
    weeks,
    startDate: start,
    context,
    activities: demoHistory(),
    currentVdot: demoCurrentVdot(nowIso),
    deps: { nowIso: () => nowIso },
  });
  const progress = matchPlan(plan, [...demoHistory(), demoActivity()], [], nowIso, {
    profile: DEMO_PROFILE,
  });
  return withVisuals(plan, progress, nowIso, DEMO_PROFILE.units);
}

/** The plan, its progress summary and its view, from one progress snapshot. */
export function withVisuals(
  plan: TrainingPlan,
  progress: PlanProgress,
  nowIso: string,
  units: Units = 'metric',
): StoredPlanView {
  return {
    plan,
    progress: summarizeProgress(plan, progress, nowIso),
    visuals: planView(plan, progress, nowIso, units),
  };
}

/**
 * Live: the saved plan (or the given `plan`, e.g. one just generated), its
 * progress recomputed in memory (never written), and its view in the
 * profile's units. Null without a plan. The plan and its view are as a kept illness
 * leaves them today (#1279); the progress is still counted against the saved plan.
 */
export async function loadPlanView(
  store: LocalStore,
  nowIso: string,
  plan?: TrainingPlan,
): Promise<StoredPlanView | null> {
  const p = plan ?? (await store.loadPlan());
  if (!p) return null;
  const [progress, profile, kept] = await Promise.all([
    loadLivePlanProgress(store, p, nowIso),
    store.loadProfile(),
    loadKeptCheckIn(store, nowIso),
  ]);
  const shown = planAsHeld(p, kept, nowIso, progress);
  return {
    ...withVisuals(shown, progress, nowIso, profile?.units ?? 'metric'),
    progress: summarizeProgress(p, progress, nowIso),
  };
}
