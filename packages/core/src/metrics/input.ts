/**
 * NAV-001: the plain-data input `metricTiles` / `metricDetail` read. It holds
 * only what the engine already computes (daily loads, wellness, each day's
 * easy/moderate/hard running time, the VDOT history steps, the resolved VDOT
 * and the fused prediction), so the Kotlin port (NAV-002) can build the same
 * input from the rows a sync stores and replay the golden from it.
 */
import {
  type Activity,
  AthleteProfile,
  type DailyLoad,
  type ExperienceLevel,
  type RaceGoal,
  type WellnessDay,
} from '@stride/schemas';
import { DEMO_PROFILE, demoHistory, demoWellness } from '../fixtures';
import { demoRacePredictionsView, loadRacePredictionsView } from '../predictions-view';
import { toDateKey } from '../science/dates';
import { runDistanceM, toDailyLoads } from '../science/pmc';
import {
  type ConfidenceLevel,
  goalDistanceM,
  predictionRangeAt,
  type RacePredictions,
} from '../science/predictions';
import { VDOT_HISTORY_MAX_WEEKS, type VdotHistory } from '../science/vdot-history';
import type { VdotFreshness, VdotResolution, VdotSource } from '../science/vdot-resolver';
import { activityZoneSeconds } from '../science/zones';
import type { LocalStore } from '../store/index';
import { demoCurrentVdot, loadCurrentVdot } from '../time-trials';
import { demoVdotHistoryView, loadVdotHistoryView } from '../vdot-history-view';

/** Race distance the prediction tile uses without a goal race: 10k. */
export const METRIC_DEFAULT_PREDICTION_M = 10_000;

/** One day's training time by intensity (`activityZoneSeconds`, summed over the day's activities). */
export interface MetricIntensityDay {
  /** YYYY-MM-DD (local), the day `toDailyLoads` counts the activities in. */
  date: string;
  easySec: number;
  moderateSec: number;
  hardSec: number;
}

/** One day's running distance: runs of every kind, no other sport. */
export interface MetricRunDay {
  /** YYYY-MM-DD (local). */
  date: string;
  distanceM: number;
}

/** A VDOT step: the value from `date` until the next step (`VdotHistory.steps`). */
export interface MetricVdotStep {
  date: string;
  vdot: number;
}

/** The resolved current VDOT's provenance (`resolveCurrentVdot`). */
export interface MetricVdotNow {
  source: VdotSource;
  ageDays: number;
  freshness: VdotFreshness;
}

/** The fused prediction at the tile's distance (`predictionRangeAt`) and its confidence. */
export interface MetricPrediction {
  distanceM: number;
  medianSec: number;
  lowSec: number;
  highSec: number;
  confidence: ConfidenceLevel;
}

/** Everything the metric tiles read. Plain data: no functions, no classes. */
export interface MetricInput {
  dailyLoads: DailyLoad[];
  wellness: WellnessDay[];
  intensity: MetricIntensityDay[];
  /** Sets the fitness tile's CTL ramp cap (`ctlRampCap`). */
  experienceLevel: ExperienceLevel;
  vdotSteps: MetricVdotStep[];
  vdotNow: MetricVdotNow | null;
  prediction: MetricPrediction | null;
  /**
   * The runs' distance by day. When given, the weekly-volume tile counts it instead of the daily loads' distance,
   * which holds every sport, so the tile equals the week review and the plan. Loads still count every sport.
   */
  runDays?: MetricRunDay[];
}

/** What {@link buildMetricInput} gathers from. */
export interface MetricInputSources {
  profile: AthleteProfile;
  /** Activities with raw data (the live store keeps 7 days), for the intensity split. */
  activities: Activity[];
  dailyLoads: DailyLoad[];
  wellness: WellnessDay[];
  vdotHistory: VdotHistory | null;
  vdotResolution: VdotResolution | null;
  predictions: RacePredictions | null;
  goal: RaceGoal | null;
}

/**
 * Each day's easy/moderate/hard seconds, oldest first: every activity, as the
 * coach's weekly intensity split (`zoneDistribution`) counts them.
 */
export function intensityDays(
  activities: Activity[],
  profile: AthleteProfile,
): MetricIntensityDay[] {
  const byDate = new Map<string, MetricIntensityDay>();
  for (const a of activities) {
    const z = activityZoneSeconds(a, profile);
    const date = toDateKey(a.startDateLocal ?? a.startDate);
    const day = byDate.get(date) ?? { date, easySec: 0, moderateSec: 0, hardSec: 0 };
    day.easySec += z.easy;
    day.moderateSec += z.moderate;
    day.hardSec += z.hard;
    byDate.set(date, day);
  }
  return [...byDate.values()]
    .map((d) => ({
      date: d.date,
      easySec: Math.round(d.easySec),
      moderateSec: Math.round(d.moderateSec),
      hardSec: Math.round(d.hardSec),
    }))
    .sort((a, b) => a.date.localeCompare(b.date));
}

/**
 * The distance run on each day with a run, oldest first. From the daily loads,
 * which outlive the 7-day activity cache (#1182).
 */
export function metricRunDays(dailyLoads: readonly DailyLoad[]): MetricRunDay[] {
  return dailyLoads
    .map((d) => ({ date: toDateKey(d.date), distanceM: runDistanceM(d) }))
    .filter((d) => d.distanceM > 0)
    .sort((a, b) => a.date.localeCompare(b.date));
}

/**
 * The prediction at the goal distance (10k without a goal), with the
 * confidence of the standard distance nearest it in log terms.
 */
export function metricPrediction(
  predictions: RacePredictions | null,
  goal: RaceGoal | null,
): MetricPrediction | null {
  if (!predictions) return null;
  const goalM = goal ? goalDistanceM(goal) : 0;
  const distanceM = goalM > 0 ? goalM : METRIC_DEFAULT_PREDICTION_M;
  const range = predictionRangeAt(predictions, distanceM);
  if (!range) return null;
  let nearest = predictions.predictions[0];
  for (const p of predictions.predictions) {
    if (!nearest) break;
    if (Math.abs(Math.log(p.meters / distanceM)) < Math.abs(Math.log(nearest.meters / distanceM))) {
      nearest = p;
    }
  }
  if (!nearest) return null;
  return { distanceM, ...range, confidence: nearest.confidenceLevel };
}

/** Gather the plain {@link MetricInput} from already-loaded engine outputs. */
export function buildMetricInput(src: MetricInputSources): MetricInput {
  const res = src.vdotResolution;
  return {
    dailyLoads: src.dailyLoads,
    wellness: src.wellness,
    intensity: intensityDays(src.activities, src.profile),
    experienceLevel: src.profile.experienceLevel,
    vdotSteps: (src.vdotHistory?.steps ?? []).map((s) => ({ date: s.date, vdot: s.vdot })),
    vdotNow:
      res && res.source !== null && res.ageDays !== null && res.freshness !== null
        ? { source: res.source, ageDays: res.ageDays, freshness: res.freshness }
        : null,
    prediction: metricPrediction(src.predictions, src.goal),
    runDays: metricRunDays(src.dailyLoads),
  };
}

/** The demo season's input at `nowIso`: bundled history, demo wellness, VDOT history and predictions. */
export function demoMetricInput(nowIso: string): MetricInput {
  const history = demoHistory();
  const predictions = demoRacePredictionsView(nowIso);
  return buildMetricInput({
    profile: DEMO_PROFILE,
    activities: history,
    dailyLoads: toDailyLoads(history, DEMO_PROFILE),
    wellness: demoWellness(nowIso),
    vdotHistory: demoVdotHistoryView(nowIso, VDOT_HISTORY_MAX_WEEKS),
    vdotResolution: demoCurrentVdot(nowIso),
    predictions,
    goal: predictions.goal,
  });
}

/** The live input from the local store. Read-only. */
export async function loadMetricInput(store: LocalStore, nowIso: string): Promise<MetricInput> {
  const [profile, activities, dailyLoads, wellness, vdotHistory, vdotResolution, predictions] =
    await Promise.all([
      store.loadProfile(),
      store.loadActivities(),
      store.loadDailyLoads(),
      store.loadWellness(),
      loadVdotHistoryView(store, nowIso, VDOT_HISTORY_MAX_WEEKS),
      loadCurrentVdot(store, nowIso),
      loadRacePredictionsView(store, nowIso),
    ]);
  return buildMetricInput({
    profile: profile ?? AthleteProfile.parse({}),
    activities,
    dailyLoads,
    wellness,
    vdotHistory,
    vdotResolution,
    predictions,
    goal: predictions.goal,
  });
}
