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
} from '@stride/schemas';
import { buildCoachContext } from './coach/context';
import { matchPlan, mondayOnOrBefore, summarizeProgress } from './coach/matching';
import { buildAthletePlan, danielsPlanInputs, planHistoryRuns } from './coach/plan-inputs';
import { ReplanError, type ReplanErrorCode, replan, replanWeekStart } from './coach/replan';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory } from './fixtures';
import { addDays, toDateKey } from './science/dates';
import type { VdotResolution } from './science/vdot-resolver';
import type { LocalStore } from './store/index';
import { demoCurrentVdot, loadCurrentVdot } from './time-trials';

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
    reason?: string;
    keptDays: string[];
    regeneratedDays: string[];
    /** The builder inputs: the VDOT and weekly km the rest was built from. */
    vdot: number;
    vdotSource: string;
    recentWeeklyKm: number;
    measuredWeeklyKm: number;
    repairs: GuardrailViolation[];
  };
}

/** Why a surface re-plan was refused. */
export type ReplanViewError =
  | { error: 'no_plan' }
  | { error: ReplanErrorCode; message: string; violations: GuardrailViolation[] };

/** The athlete's state a re-plan reads. */
interface ReplanState {
  plan: TrainingPlan;
  progress: PlanProgress | null;
  profile: AthleteProfile;
  activities: readonly Activity[];
  dailyLoads?: DailyLoad[];
  currentVdot: VdotResolution;
}

/** Run `replan` over a state; the CTL seed is the fitness the day before the rebuilt week. */
function runReplan(
  state: ReplanState,
  nowIso: string,
  reason: string | undefined,
): { view: ReplanView; progress: PlanProgress | null } | ReplanViewError {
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
      ...(reason ? { reason } : {}),
      profile: state.profile,
      runs: planHistoryRuns(state.activities),
      currentVdot: state.currentVdot,
      athleteContext: {
        ...(seed ? { seedCtl: seed.ctl, seedAtl: seed.atl } : {}),
        experienceLevel: state.profile.experienceLevel,
      },
    });
    return {
      progress: r.progress,
      view: {
        plan: r.plan,
        validation: r.validation,
        progress: summarizeProgress(r.plan, r.progress, nowIso),
        replan: {
          revision: r.plan.revision ?? 1,
          replannedFrom: r.replannedFrom,
          fromWeek: r.fromWeek,
          ...(r.plan.replanReason ? { reason: r.plan.replanReason } : {}),
          keptDays: r.keptDays,
          regeneratedDays: r.regeneratedDays,
          vdot: r.inputs.vdot,
          vdotSource: r.inputs.vdotSource,
          recentWeeklyKm: r.inputs.recentWeeklyKm,
          measuredWeeklyKm: r.inputs.measuredWeeklyKm,
          repairs: r.repairs,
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

/** The demo re-plan: read-only, deterministic for a given `nowIso`. */
export function demoReplanView(nowIso: string, reason?: string): ReplanView | ReplanViewError {
  const plan = demoReplanPlan(nowIso);
  const activities = [...demoHistory(), demoActivity()];
  const progress = matchPlan(plan, activities, [], nowIso, { profile: DEMO_PROFILE });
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
 */
export async function replanStoredPlan(
  store: LocalStore,
  nowIso: string,
  reason?: string,
): Promise<ReplanView | ReplanViewError> {
  const plan = await store.loadPlan();
  if (!plan) return { error: 'no_plan' };
  const [activities, storedProfile, dailyLoads, stored, currentVdot] = await Promise.all([
    store.loadActivities(),
    store.loadProfile(),
    store.loadDailyLoads(),
    store.loadPlanProgress(),
    loadCurrentVdot(store, nowIso),
  ]);
  const profile = storedProfile ?? AthleteProfile.parse({});
  const prior = stored?.planId === plan.id ? stored : null;
  const progress = matchPlan(plan, activities, prior?.overrides ?? [], nowIso, { profile, prior });
  const out = runReplan(
    { plan, progress, profile, activities, dailyLoads, currentVdot },
    nowIso,
    reason,
  );
  if ('error' in out) return out;
  await store.savePlanRevision(
    { plan: out.view.plan, progress: out.progress },
    { plan, progress: stored },
  );
  return out.view;
}

/** Undo the last re-plan of the saved plan; null when there is nothing to undo. */
export async function undoStoredReplan(store: LocalStore): Promise<TrainingPlan | null> {
  return store.undoPlanRevision();
}
