import { AthleteProfile, RaceGoal } from '@stride/schemas';
import { DEMO_PROFILE, demoGoal, demoHistory } from './fixtures';
import { toDailyLoads } from './science/pmc';
import {
  assessGoal,
  type GoalAssessment,
  type PredictionContext,
  predictRaces,
  type RacePredictions,
} from './science/predictions';
import { detectRaceResults } from './science/race';
import type { LocalStore } from './store/index';

/**
 * The race-predictions view (RACE-014, ranges PLAN-005) every surface shows: the predictions,
 * the goal they are rated against and its assessment. CLI, API, MCP and web all
 * render this one object, so they can never disagree.
 */
export interface RacePredictionsView extends RacePredictions {
  goal: RaceGoal | null;
  assessment: GoalAssessment;
}

/**
 * Goal time for the demo predictions only (10k in 42:00, a stretch for the
 * demo's half-marathon VDOT). Kept out of `demoGoal()` so the planner and
 * guardrail goldens, which embed the demo goal, are unchanged.
 */
export const DEMO_GOAL_TIME_SEC = 42 * 60;

/** Build the view from already-loaded inputs. */
export function racePredictionsView(
  ctx: PredictionContext & { goal?: RaceGoal | null },
): RacePredictionsView {
  const predictions = predictRaces(ctx);
  const goal = ctx.goal ?? null;
  return { ...predictions, goal, assessment: assessGoal(goal, predictions) };
}

/** The demo view: races detected in the bundled history, plus the demo goal with a goal time. */
export function demoRacePredictionsView(nowIso: string): RacePredictionsView {
  const history = demoHistory();
  const raceResults = detectRaceResults(history, { profile: DEMO_PROFILE }, nowIso);
  const dailyLoads = toDailyLoads(history, DEMO_PROFILE);
  const goal = RaceGoal.parse({ ...demoGoal(nowIso), goalTimeSec: DEMO_GOAL_TIME_SEC });
  return racePredictionsView({
    profile: DEMO_PROFILE,
    raceResults,
    dailyLoads,
    goal,
    asOfDate: nowIso,
  });
}

/** The live view from the local store: profile, resolved race results (overrides win), time trials, daily loads and goal. */
export async function loadRacePredictionsView(
  store: LocalStore,
  asOfDate: string,
): Promise<RacePredictionsView> {
  const [profile, raceResults, timeTrials, goal, dailyLoads] = await Promise.all([
    store.loadProfile(),
    store.loadResolvedRaceResults(),
    store.loadTimeTrials(),
    store.loadGoal(),
    store.loadDailyLoads(),
  ]);
  return racePredictionsView({
    profile: profile ?? AthleteProfile.parse({}),
    raceResults,
    timeTrials,
    dailyLoads,
    goal,
    asOfDate,
  });
}
