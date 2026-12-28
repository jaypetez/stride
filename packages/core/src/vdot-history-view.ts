import type { RaceGoal, Units } from '@stride/schemas';
import { DEMO_PROFILE } from './fixtures';
import { demoRacePredictionsView, loadRacePredictionsView } from './predictions-view';
import { goalDistanceM, predictionRangeAt, type RacePredictions } from './science/predictions';
import { type VdotHistory, type VdotHistoryInput, vdotHistory } from './science/vdot-history';
import type { ResolveVdotInput } from './science/vdot-resolver';
import type { LocalStore } from './store/index';
import { demoVdotInputs, loadVdotInputs } from './time-trials';

/**
 * PLAN-045: the VDOT progression view every surface renders (API `GET /vdot`,
 * web chart, CLI `stride predict`). It only gathers inputs; the series, band
 * and axis come from `science/vdot-history.ts`.
 */

/** A {@link VdotHistory} with what a surface needs to print it. */
export interface VdotHistoryView extends VdotHistory {
  /** The runner's units, for the races and time trials behind each step. */
  units: Units;
}

/** Combine the resolver inputs, the goal and the fused predictions into a history. */
export function vdotHistoryView(
  inputs: ResolveVdotInput,
  goal: RaceGoal | null,
  predictions: RacePredictions,
  weeks?: number,
  checkpoints?: VdotHistoryInput['checkpoints'],
): VdotHistory {
  const distanceM = goal ? goalDistanceM(goal) : 0;
  return vdotHistory({
    ...inputs,
    weeks,
    checkpoints,
    goal:
      goal && distanceM > 0
        ? {
            distanceM,
            date: goal.date ?? null,
            goalTimeSec: goal.goalTimeSec ?? null,
            name: goal.name ?? null,
          }
        : null,
    prediction: distanceM > 0 ? predictionRangeAt(predictions, distanceM) : null,
  });
}

/** Demo: the bundled history, the demo goal (with its demo goal time) and its predictions. */
export function demoVdotHistoryView(nowIso: string, weeks?: number): VdotHistoryView {
  const predictions = demoRacePredictionsView(nowIso);
  const history = vdotHistoryView(demoVdotInputs(nowIso), predictions.goal, predictions, weeks);
  return { ...history, units: DEMO_PROFILE.units };
}

/**
 * Live: the store's races, time trials, profile, loads, goal and predictions,
 * plus the saved plan's VDOT checkpoints (PLAN-032). Read-only.
 */
export async function loadVdotHistoryView(
  store: LocalStore,
  nowIso: string,
  weeks?: number,
): Promise<VdotHistoryView> {
  const [inputs, predictions, plan, profile] = await Promise.all([
    loadVdotInputs(store, nowIso),
    loadRacePredictionsView(store, nowIso),
    store.loadPlan(),
    store.loadProfile(),
  ]);
  const history = vdotHistoryView(
    inputs,
    predictions.goal,
    predictions,
    weeks,
    plan?.checkpoints,
  );
  return { ...history, units: profile?.units ?? 'metric' };
}
