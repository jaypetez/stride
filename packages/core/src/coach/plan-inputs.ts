/**
 * PLAN-026: what the Daniels builder needs from the athlete's history, read
 * the same way on every surface (CLI, API, MCP, web via the API).
 *
 * - **VDOT:** the resolver's current VDOT (`resolveCurrentVdot`, PLAN-003) when
 *   the caller has one; else the resolver over the profile and the training
 *   estimate; else the VDOT the profile's threshold speed implies (the legacy
 *   planner's threshold rule), so a plan always has paces.
 * - **Weekly km:** the athlete's runs in the 4 weeks ending on the reference
 *   day, divided by 4 (the fitness seed's window, MVP-025), never below
 *   {@link PLAN_MIN_START_WEEKLY_KM}.
 * - **Recent runs:** every run of the 30 days before the reference day: the
 *   single-run spike baseline (Frandsen et al. 2025).
 *
 * Pure and deterministic: everything is read relative to `asOf`.
 */
import type { Activity, AthleteProfile } from '@stride/schemas';
import { addDays, toDateKey } from '../science/dates';
import { SEED_WINDOW_DAYS } from '../science/seed';
import { vdotFromThresholdSpeed } from '../science/vdot';
import { resolveCurrentVdot, type VdotResolution, type VdotSource } from '../science/vdot-resolver';
import {
  afterReplacedLongRun,
  buildDanielsPlan,
  type DanielsPlanParams,
  type DanielsPlanResult,
} from './daniels-plan';
import { waitAfterDaysOff } from './extra-long-runs';
import { type RecentRun, SINGLE_RUN_SPIKE_WINDOW_DAYS } from './guardrail-daniels';
import { planThresholdSpeed } from './planner';

/**
 * Engineering default: a plan never starts below this weekly distance. It is
 * the low corner of the builder's property grid (`daniels-plan.guardrail.test.ts`
 * covers 20–100 km), below which a taper has too little volume to step down
 * and the builder cannot always produce a valid plan. A runner with less (or
 * no) recent running starts here, with the long run still held by the
 * single-run spike rule over their real recent runs.
 */
export const PLAN_MIN_START_WEEKLY_KM = 20;

const RUN_TYPES = new Set(['run', 'trail_run', 'treadmill_run']);

/** Where the plan's VDOT came from: a resolver source, or the profile's threshold speed. */
export type PlanVdotSource = VdotSource | 'threshold';

/** The history-derived inputs of `buildDanielsPlan` (PLAN-026). */
export interface DanielsPlanInputs {
  /** The VDOT the plan is built at, 1 dp. */
  vdot: number;
  vdotSource: PlanVdotSource;
  /** Week 1's weekly km: the measured level, floored at {@link PLAN_MIN_START_WEEKLY_KM}. */
  recentWeeklyKm: number;
  /** The measured average of the last 4 weeks, km (0 without runs). */
  measuredWeeklyKm: number;
  /** Runs of the last 30 days (the spike baseline), oldest first. */
  recentRuns: RecentRun[];
}

/** A run as the inputs read it: an `Activity`, or a coach-context activity summary. */
export interface PlanHistoryRun {
  date: string;
  distanceM: number;
  sportType: string;
  /** The source marked it as a race. */
  race?: boolean;
}

/** Activities as {@link PlanHistoryRun}s (local day, metres). */
export function planHistoryRuns(activities: readonly Activity[]): PlanHistoryRun[] {
  return activities.map((a) => ({
    date: toDateKey(a.startDateLocal ?? a.startDate),
    distanceM: a.distance,
    sportType: a.sportType,
    ...(a.isRaceFlagged ? { race: true } : {}),
  }));
}

const round1 = (x: number) => Number(x.toFixed(1));

/**
 * The builder inputs for an athlete as of `asOf`.
 *
 * `currentVdot`: the resolver's result for the athlete (races, time trials,
 * profile, training estimate). When absent or null the resolver runs over the
 * profile and `trainingVdot` only.
 */
export function danielsPlanInputs(params: {
  profile: AthleteProfile;
  runs: readonly PlanHistoryRun[];
  asOf: string;
  currentVdot?: Pick<VdotResolution, 'vdot' | 'source'> | null;
  trainingVdot?: number | null;
}): DanielsPlanInputs {
  const asOf = toDateKey(params.asOf);
  let vdot: number | null = null;
  let vdotSource: PlanVdotSource = 'threshold';
  const given = params.currentVdot;
  if (given?.vdot != null && given.vdot > 0 && given.source) {
    vdot = given.vdot;
    vdotSource = given.source;
  } else {
    const res = resolveCurrentVdot({
      asOf,
      profile:
        params.profile.vdot !== undefined
          ? { vdot: params.profile.vdot, updatedAt: params.profile.anchorsUpdatedAt ?? null }
          : null,
      trainingVdot: params.trainingVdot ?? null,
    });
    if (res.vdot !== null && res.vdot > 0 && res.source) {
      vdot = res.vdot;
      vdotSource = res.source;
    }
  }
  if (vdot === null) vdot = round1(vdotFromThresholdSpeed(planThresholdSpeed(params.profile)));

  const volumeStart = addDays(asOf, -(SEED_WINDOW_DAYS - 1));
  const spikeStart = addDays(asOf, -SINGLE_RUN_SPIKE_WINDOW_DAYS);
  let totalM = 0;
  const recentRuns: RecentRun[] = [];
  for (const r of params.runs) {
    if (!RUN_TYPES.has(r.sportType) || !(r.distanceM > 0)) continue;
    const day = toDateKey(r.date);
    if (day > asOf) continue;
    if (day >= volumeStart) totalM += r.distanceM;
    if (day >= spikeStart) {
      const race = r.race ? { race: true } : {};
      recentRuns.push({ date: day, distanceM: Math.round(r.distanceM), ...race });
    }
  }
  recentRuns.sort((a, b) => a.date.localeCompare(b.date) || a.distanceM - b.distanceM);
  const measuredWeeklyKm = round1(totalM / 1000 / (SEED_WINDOW_DAYS / 7));
  return {
    vdot,
    vdotSource,
    recentWeeklyKm: Math.max(PLAN_MIN_START_WEEKLY_KM, measuredWeeklyKm),
    measuredWeeklyKm,
    recentRuns,
  };
}

/** How the single-run spike baseline was given to the builder (see {@link buildAthletePlan}). */
export type PlanSpikeBaseline = 'recent-runs' | 'longest-run' | 'default';

/**
 * `buildDanielsPlan` from {@link danielsPlanInputs}, trying the spike baseline
 * from most to least detailed until the plan validates:
 *
 * 1. `recent-runs`: every run of the last 30 days;
 * 2. `longest-run`: only the longest of them, the day before the plan;
 * 3. `default`: none, so the builder assumes `DEFAULT_LONGEST_RUN_SHARE`
 *    of the start km (what a runner with no recent runs gets).
 *
 * The builder is validated (and repaired) every time; only when all three
 * throw does this throw too (`generatePlan` then falls back to the legacy
 * skeleton). Deterministic: the same inputs always take the same step.
 *
 * #1219: a break in the runs keeps longer long runs away for 14 days, as
 * `extraLongRunsNotUntil` does for what only the caller knows. The plan keeps
 * the day while it is ahead, also when it gets none, for the plan after it. So
 * it does for a longer long run of the plan it replaces (`extraLongRunsDone`).
 */
export function buildAthletePlan(
  inputs: DanielsPlanInputs,
  params: Omit<DanielsPlanParams, 'vdot' | 'recentWeeklyKm' | 'recentRuns' | 'longestRecentRunM'>,
): { result: DanielsPlanResult; baseline: PlanSpikeBaseline } {
  const history = params.extraLongRunsHistory ?? {
    runs: inputs.recentRuns,
    to: [toDateKey(params.asOf), addDays(params.startDate, -1)].sort()[0] as string,
  };
  const notUntil = [waitAfterDaysOff(history) ?? '', params.extraLongRunsNotUntil ?? '']
    .sort()
    .at(-1);
  const base: DanielsPlanParams = {
    ...params,
    vdot: inputs.vdot,
    recentWeeklyKm: inputs.recentWeeklyKm,
    extraLongRunsHistory: history,
    ...(notUntil ? { extraLongRunsNotUntil: notUntil } : {}),
  };
  const longest = Math.max(0, ...inputs.recentRuns.map((r) => r.distanceM));
  const steps: Array<[PlanSpikeBaseline, Partial<DanielsPlanParams>]> = [
    ['recent-runs', { recentRuns: inputs.recentRuns }],
    ...(longest > 0
      ? ([['longest-run', { longestRecentRunM: longest }]] as Array<
          [PlanSpikeBaseline, Partial<DanielsPlanParams>]
        >)
      : []),
    ['default', {}],
  ];
  let last: unknown;
  for (const [baseline, extra] of steps) {
    try {
      const result = buildDanielsPlan({ ...base, ...extra });
      const { notUntil: beside } = afterReplacedLongRun(
        params.extraLongRunsDone,
        result.plan.startDate,
      );
      const until = [notUntil ?? '', beside ?? ''].sort()[1] ?? '';
      const waits =
        (params.preferences ?? params.goal.preferences)?.extraLongRuns && until > history.to;
      return {
        result: waits ? { ...result, plan: { ...result.plan, longRunsNotUntil: until } } : result,
        baseline,
      };
    } catch (err) {
      last = err;
    }
  }
  throw last;
}
