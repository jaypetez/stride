import {
  AthleteProfile,
  type DailyLoad,
  type PmcPoint,
  RaceGoal,
  type TrainingPlan,
} from '@stride/schemas';
import { NO_RACE_FOR_NOW, NO_RACE_WHILE_PAUSED } from './coach/check-in-hold';
import { generatePlan } from './coach/coach';
import { buildCoachContext } from './coach/context';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory } from './fixtures';
import { isHeldOn, loadKeptCheckIn } from './kept-check-in';
import { DEMO_GOAL_TIME_SEC, demoRacePredictionsView } from './predictions-view';
import { toDateKey } from './science/dates';
import {
  type ElevationPoint,
  type PacingPlan,
  type PacingStrategy,
  pacingInputError,
  pacingPlan,
  type RaceDayReadiness,
  raceDayReadiness,
  TAPER_TSB_MAX,
  TAPER_TSB_MIN,
} from './science/pacing';
import { buildPmcSeries, toDailyLoads } from './science/pmc';
import { goalDistanceM, predictRaces, type RacePredictions } from './science/predictions';
import { predictRaceTimeSec } from './science/vdot';
import type { LocalStore } from './store/index';
import { demoCurrentVdot } from './time-trials';

/**
 * The race-day pacing view (RACE-015) every surface shows: the goal, the target
 * time and where it came from, the per-km/per-mile splits and the race-day
 * taper check. CLI, API and web render this one object.
 */

/** What the athlete asks for. Every field is optional. */
export interface PacePlanRequest {
  strategy?: PacingStrategy;
  /** Overrides the goal time and the prediction, s. */
  targetSec?: number;
  /** Course elevation profile (e.g. from a GPX file). */
  profile?: ElevationPoint[];
  /** Race-day temperature and dew point, °C (both or neither). */
  tempC?: number;
  dewPointC?: number;
}

export type PaceTargetSource = 'input' | 'goal' | 'prediction';
export type PaceCourseSource = 'flat' | 'profile' | 'demo';

export interface PacePlanView {
  goal: RaceGoal | null;
  /** Race distance, m (0 without a goal). */
  distanceM: number;
  target: { sec: number; source: PaceTargetSource } | null;
  course: { source: PaceCourseSource; points: number };
  /** Null when the race can't be paced; `reason` then says why. */
  pacing: PacingPlan | null;
  reason?: string;
  readiness: RaceDayReadiness;
}

/**
 * A rolling demo 10k course: flat start, a 30 m climb through km 3, a ridge,
 * the descent through km 6 and a flat finish. Elevations in metres.
 */
export const DEMO_COURSE_PROFILE: readonly ElevationPoint[] = [
  { distanceM: 0, elevationM: 20 },
  { distanceM: 2000, elevationM: 20 },
  { distanceM: 3000, elevationM: 50 },
  { distanceM: 5000, elevationM: 52 },
  { distanceM: 6000, elevationM: 22 },
  { distanceM: 10_000, elevationM: 20 },
];

function noReadiness(message: string): RaceDayReadiness {
  return {
    raceDate: null,
    asOfDate: null,
    daysToRace: null,
    projectedTsb: null,
    projectedCtl: null,
    projectedAtl: null,
    window: { min: TAPER_TSB_MIN, max: TAPER_TSB_MAX },
    verdict: 'unknown',
    inWindow: false,
    message,
  };
}

export interface PacePlanInputs {
  goal: RaceGoal | null;
  predictions: RacePredictions;
  plan: TrainingPlan | null;
  /** The athlete's PMC, ending today. */
  pmc: PmcPoint[];
  request?: PacePlanRequest;
  /** Course source to report when `request.profile` is set (default `profile`). */
  courseSource?: PaceCourseSource;
}

/** The target time: the request's, else the goal time, else the VDOT estimate. */
function resolveTarget(
  goal: RaceGoal,
  distanceM: number,
  predictions: RacePredictions,
  request: PacePlanRequest,
): PacePlanView['target'] {
  if (request.targetSec !== undefined) return { sec: request.targetSec, source: 'input' };
  if (goal.goalTimeSec !== undefined) return { sec: goal.goalTimeSec, source: 'goal' };
  if (predictions.source && distanceM > 0) {
    return {
      sec: Math.round(predictRaceTimeSec(predictions.source.vdot, distanceM)),
      source: 'prediction',
    };
  }
  return null;
}

/** Build the view from already-loaded inputs (pure). */
export function pacePlanView(inputs: PacePlanInputs): PacePlanView {
  const { goal, predictions, plan, pmc } = inputs;
  const request = inputs.request ?? {};
  const readiness = plan
    ? raceDayReadiness(plan, pmc)
    : noReadiness('No saved training plan: run `stride plan` to project race-day form.');
  const course = {
    source: request.profile ? (inputs.courseSource ?? 'profile') : ('flat' as PaceCourseSource),
    points: request.profile?.length ?? 0,
  };
  const base = { goal, course, readiness };
  if (!goal) {
    return {
      ...base,
      distanceM: 0,
      target: null,
      pacing: null,
      reason: 'No goal race set: run `stride plan --race <distance>` first.',
    };
  }
  const distanceM = goalDistanceM(goal);
  const target = resolveTarget(goal, distanceM, predictions, request);
  if (!target) {
    return {
      ...base,
      distanceM,
      target,
      pacing: null,
      reason: 'No goal time and not enough data to predict one: give a target time.',
    };
  }
  const input = {
    distanceM,
    targetSec: target.sec,
    strategy: request.strategy,
    profile: request.profile,
    tempC: request.tempC,
    dewPointC: request.dewPointC,
  };
  const error = pacingInputError(input);
  if (error) return { ...base, distanceM, target, pacing: null, reason: error };
  return { ...base, distanceM, target, pacing: pacingPlan(input) };
}

/** The demo goal the demo plan races: the demo 10k with the demo goal time. */
function demoPlanGoal(nowIso: string): RaceGoal {
  return RaceGoal.parse({ ...demoGoal(nowIso), goalTimeSec: DEMO_GOAL_TIME_SEC });
}

/**
 * The deterministic demo plan (no LLM): 8 Daniels weeks from the demo "today"
 * toward {@link demoPlanGoal}, at the demo's resolved current VDOT. The pace
 * plan's taper check and the `get_plan_week` coach/MCP tool (PLAN-027) read it.
 */
export async function demoDanielsPlan(nowIso: string): Promise<TrainingPlan> {
  const goal = demoPlanGoal(nowIso);
  const activities = [...demoHistory(), demoActivity()];
  const context = buildCoachContext({ activities, profile: DEMO_PROFILE, goal, asOfDate: nowIso });
  const { plan } = await generatePlan({
    profile: DEMO_PROFILE,
    goal,
    weeks: 8,
    startDate: nowIso.slice(0, 10),
    context,
    activities,
    currentVdot: demoCurrentVdot(nowIso),
    deps: { nowIso: () => nowIso },
  });
  return plan;
}

/**
 * The demo view: the demo goal (10k with the demo goal time), the bundled
 * history's predictions and PMC, the deterministic demo plan (no LLM) and, when
 * the request has no profile, {@link DEMO_COURSE_PROFILE}.
 */
export async function demoPacePlanView(
  nowIso: string,
  request: PacePlanRequest = {},
): Promise<PacePlanView> {
  const goal = demoPlanGoal(nowIso);
  const predictions = demoRacePredictionsView(nowIso);
  const activities = [...demoHistory(), demoActivity()];
  const asOf = nowIso.slice(0, 10);
  const plan = await demoDanielsPlan(nowIso);
  const pmc = buildPmcSeries(toDailyLoads(activities, DEMO_PROFILE), { throughDate: asOf });
  const profile = request.profile ?? [...DEMO_COURSE_PROFILE];
  return pacePlanView({
    goal,
    predictions,
    plan,
    pmc,
    request: { ...request, profile },
    courseSource: request.profile ? 'profile' : 'demo',
  });
}

/** The live view from the local store: goal, predictions, saved plan and the durable PMC. */
export async function loadPacePlanView(
  store: LocalStore,
  asOfDate: string,
  request: PacePlanRequest = {},
): Promise<PacePlanView> {
  const [profile, raceResults, timeTrials, goal, plan, dailyLoads, kept] = await Promise.all([
    store.loadProfile(),
    store.loadResolvedRaceResults(),
    store.loadTimeTrials(),
    store.loadGoal(),
    store.loadPlan(),
    store.loadDailyLoads(),
    loadKeptCheckIn(store, asOfDate),
  ]);
  const predictions = predictRaces({
    profile: profile ?? AthleteProfile.parse({}),
    raceResults,
    timeTrials,
    asOfDate,
  });
  const view = pacePlanView({
    goal,
    predictions,
    plan,
    pmc: pmcThrough(dailyLoads, asOfDate),
    request,
  });
  // #1279: no target and no splits for a race while a kept illness stops training, or on a day it holds.
  if (!kept.stopped && !(goal?.date && isHeldOn(kept, toDateKey(goal.date), asOfDate))) return view;
  const reason = kept.stopped ? NO_RACE_WHILE_PAUSED : NO_RACE_FOR_NOW;
  return { ...view, target: null, pacing: null, reason };
}

function pmcThrough(dailyLoads: DailyLoad[], asOfDate: string): PmcPoint[] {
  return dailyLoads.length ? buildPmcSeries(dailyLoads, { throughDate: asOfDate }) : [];
}
