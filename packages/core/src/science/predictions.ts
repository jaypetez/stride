import type { AthleteProfile, RaceGoal, RaceResult } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from './dates';
import { currentAnchorVdot } from './race';
import { predictRaceTimeSec, vdotFromEffort } from './vdot';

/**
 * Race predictions (RACE-014): estimated 5k / 10k / half / marathon times from
 * the best available evidence of current fitness, cross-checked two ways, plus
 * a feasibility rating for the stored goal time. Everything is an ESTIMATE
 * (GOAL.md §3 "honest about limits"): no prediction is made without data, and
 * the result says why.
 *
 * **Source effort** (one, in this order):
 * 1. The MOST RECENT race result (`isRace` after user overrides, trusted pace
 *    so `vdot > 0`) dated within {@link PREDICTION_RACE_WINDOW_DAYS} of
 *    `asOfDate`, between {@link PREDICTION_MIN_DISTANCE_M} and
 *    {@link PREDICTION_MAX_DISTANCE_M}, with a VDOT inside
 *    [{@link PREDICTION_MIN_VDOT}, {@link PREDICTION_MAX_VDOT}]. Ties on date
 *    go to the higher VDOT, then the activity id. Rejected races never count.
 * 2. Otherwise the profile's VDOT anchor (`vdot`, or the VDOT implied by
 *    `thresholdSpeedMps`). The source effort is then the anchor's 10k
 *    equivalent, so the Riegel column still has an effort to scale from.
 * 3. Otherwise no prediction: `predictions` is empty and `reason` says why.
 *
 * **Two estimates per distance:** the Daniels VDOT time
 * (`predictRaceTimeSec`) and the Riegel time T2 = T1 × (D2 / D1)^1.06 from the
 * source effort. Their difference (`spreadSec`) is a sanity check: they agree
 * near the source distance and diverge with distance.
 *
 * **Confidence** (0..1, 2 decimals) = age × gap × source factor:
 * - age: 1.0 up to {@link PREDICTION_FRESH_DAYS} old, falling linearly to 0.5
 *   at {@link PREDICTION_RACE_WINDOW_DAYS} (and staying there for old anchors);
 *   an anchor with no `anchorsUpdatedAt` scores 0.5.
 * - gap: 1 / (1 + 0.2 × |log2(D_target / D_source)|): 1.0 at the source
 *   distance, ~0.83 one doubling away, ~0.62 for 5k → marathon.
 * - source: 1.0 for a race the user confirmed, 0.9 for an auto-detected race,
 *   0.75 for an anchor.
 * - level: `high` ≥ 0.75, `medium` ≥ 0.5, else `low`.
 *
 * Times are whole seconds; VDOT is 1 decimal.
 */

/** Riegel's fatigue exponent: T2 = T1 × (D2 / D1)^1.06. */
export const RIEGEL_EXPONENT = 1.06;
/** Races older than this (days before `asOfDate`) are not used as the source. */
export const PREDICTION_RACE_WINDOW_DAYS = 120;
/** Sources this recent get the full age factor. */
export const PREDICTION_FRESH_DAYS = 28;
/** Daniels' model is calibrated from ~1500 m to the marathon. */
export const PREDICTION_MIN_DISTANCE_M = 1500;
/** The marathon plus 5% (GPS overshoot), and no ultras. */
export const PREDICTION_MAX_DISTANCE_M = 44_305;
/** Plausible VDOT range (Daniels' tables run ~30-85); outside it we refuse to guess. */
export const PREDICTION_MIN_VDOT = 25;
export const PREDICTION_MAX_VDOT = 90;
/** Confidence level cut-offs. */
export const PREDICTION_CONFIDENCE_HIGH = 0.75;
export const PREDICTION_CONFIDENCE_MEDIUM = 0.5;

/**
 * Goal feasibility thresholds, as the VDOT improvement the goal needs over the
 * current source VDOT (`requiredVdot / vdot − 1`):
 * - `realistic`: ≤ 2% (about one VDOT point: already there, or a good day away)
 * - `stretch`: ≤ 6% (a focused training block can plausibly close it)
 * - `unrealistic`: more than 6%
 */
export const GOAL_REALISTIC_MAX_IMPROVEMENT = 0.02;
export const GOAL_STRETCH_MAX_IMPROVEMENT = 0.06;

export type PredictionDistanceKey = '5k' | '10k' | 'half' | 'marathon';

/** The distances every prediction covers, shortest first. */
export const PREDICTION_DISTANCES: ReadonlyArray<{
  key: PredictionDistanceKey;
  label: string;
  meters: number;
}> = [
  { key: '5k', label: '5k', meters: 5000 },
  { key: '10k', label: '10k', meters: 10_000 },
  { key: 'half', label: 'Half marathon', meters: 21_097.5 },
  { key: 'marathon', label: 'Marathon', meters: 42_195 },
];

/** Honest-limits caveats every prediction carries (surfaces show them verbatim). */
export const PREDICTION_NOTES: readonly string[] = [
  'Estimates, not promises: they assume training for the distance, a good day and a flat course.',
  'Marathon estimates assume marathon-specific endurance (long runs, weekly volume) and are often optimistic without it.',
];

export type ConfidenceLevel = 'high' | 'medium' | 'low';

/** A race result as predictions read it: resolved results (with overrides) or scorer results. */
export type PredictionRace = Pick<
  RaceResult,
  'activityId' | 'date' | 'name' | 'distance' | 'movingTime' | 'vdot' | 'isRace'
> & { decidedBy?: 'scorer' | 'user' };

export interface PredictionContext {
  profile: AthleteProfile;
  /** Stored race results, ideally with user overrides applied (`resolveRaceResults`). */
  raceResults?: PredictionRace[];
  /** Reference day (YYYY-MM-DD or ISO). */
  asOfDate: string;
}

/** The effort every prediction is scaled from. */
export interface PredictionSource {
  kind: 'race' | 'anchor';
  /** VDOT of the source effort, 1 decimal. */
  vdot: number;
  /** Meters. */
  distanceM: number;
  /** Seconds (whole). */
  timeSec: number;
  /** Day of the race, or of the last anchor update when known. */
  date?: string;
  /** Days from `date` to `asOfDate`. */
  ageDays?: number;
  /** Race only. */
  activityId?: string;
  name?: string;
  /** Race only: `user` when the athlete confirmed it, else `scorer`. */
  decidedBy?: 'scorer' | 'user';
  /** One-line human description of the source. */
  description: string;
}

export interface RacePrediction {
  distance: PredictionDistanceKey;
  label: string;
  meters: number;
  /** Daniels VDOT prediction, whole seconds. */
  vdotTimeSec: number;
  /** Riegel prediction from the source effort, whole seconds. */
  riegelTimeSec: number;
  /** riegelTimeSec − vdotTimeSec. */
  spreadSec: number;
  /** 0..1, 2 decimals. */
  confidence: number;
  confidenceLevel: ConfidenceLevel;
}

export interface RacePredictions {
  /** Always true: these are model estimates, never measurements. */
  estimate: true;
  asOfDate: string;
  /** The effort behind the numbers; null when there is not enough data. */
  source: PredictionSource | null;
  /** One row per {@link PREDICTION_DISTANCES} entry; empty when `reason` is set. */
  predictions: RacePrediction[];
  /** Why there are no predictions (only set when `predictions` is empty). */
  reason?: string;
  notes: readonly string[];
}

export type GoalRating = 'realistic' | 'stretch' | 'unrealistic';

export interface GoalAssessment {
  estimate: true;
  /** Null when the goal can't be rated; `reason` then says why. */
  rating: GoalRating | null;
  reason?: string;
  goalDistanceM?: number;
  goalTimeSec?: number;
  /** Current Daniels VDOT prediction at the goal distance, whole seconds. */
  predictedTimeSec?: number;
  /** Riegel prediction at the goal distance from the source effort, whole seconds. */
  riegelTimeSec?: number;
  /** predictedTimeSec − goalTimeSec: seconds to find. ≤ 0 means the prediction already beats the goal. */
  gapSec?: number;
  /** VDOT the goal time needs, 1 decimal. */
  requiredVdot?: number;
  /** Current source VDOT, 1 decimal. */
  currentVdot?: number;
  /** requiredVdot / currentVdot − 1, 3 decimals (negative = already faster). */
  improvementPct?: number;
  /** Days from `asOfDate` to the goal race, when the goal has a date. */
  daysToRace?: number;
}

function round(x: number, dp: number): number {
  return Number(x.toFixed(dp));
}

/** Riegel's endurance model: time for `d2` meters given `t1` seconds over `d1` meters. */
export function riegelTimeSec(t1Sec: number, d1M: number, d2M: number): number {
  if (t1Sec <= 0 || d1M <= 0 || d2M <= 0) return 0;
  return t1Sec * (d2M / d1M) ** RIEGEL_EXPONENT;
}

/** Format seconds as `M:SS` or `H:MM:SS` (whole seconds), for every surface. */
export function formatRaceTime(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return '—';
  const total = Math.round(sec);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = String(total % 60).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${m}:${s}`;
}

function formatKm(m: number): string {
  return `${round(m / 1000, 1)} km`;
}

function inVdotRange(v: number): boolean {
  return v >= PREDICTION_MIN_VDOT && v <= PREDICTION_MAX_VDOT;
}

function ageFactor(ageDays: number | undefined): number {
  if (ageDays === undefined) return 0.5;
  if (ageDays <= PREDICTION_FRESH_DAYS) return 1;
  if (ageDays >= PREDICTION_RACE_WINDOW_DAYS) return 0.5;
  const t =
    (ageDays - PREDICTION_FRESH_DAYS) / (PREDICTION_RACE_WINDOW_DAYS - PREDICTION_FRESH_DAYS);
  return 1 - 0.5 * t;
}

function gapFactor(targetM: number, sourceM: number): number {
  return 1 / (1 + 0.2 * Math.abs(Math.log2(targetM / sourceM)));
}

function sourceFactor(source: PredictionSource): number {
  if (source.kind === 'anchor') return 0.75;
  return source.decidedBy === 'user' ? 1 : 0.9;
}

function confidenceLevel(c: number): ConfidenceLevel {
  if (c >= PREDICTION_CONFIDENCE_HIGH) return 'high';
  if (c >= PREDICTION_CONFIDENCE_MEDIUM) return 'medium';
  return 'low';
}

/** The source effort and its unrounded VDOT, or a reason there is none. */
function pickSource(
  ctx: PredictionContext,
): { source: PredictionSource; vdot: number } | { reason: string } {
  const asOf = toDateKey(ctx.asOfDate);
  const from = addDays(asOf, -PREDICTION_RACE_WINDOW_DAYS);
  let best: { race: PredictionRace; vdot: number } | undefined;
  for (const r of ctx.raceResults ?? []) {
    if (!r.isRace || r.vdot <= 0 || r.movingTime <= 0) continue;
    if (r.distance < PREDICTION_MIN_DISTANCE_M || r.distance > PREDICTION_MAX_DISTANCE_M) continue;
    if (r.date < from || r.date > asOf) continue;
    const vdot = vdotFromEffort(r.distance, Math.round(r.movingTime));
    if (!inVdotRange(vdot)) continue;
    if (
      !best ||
      r.date > best.race.date ||
      (r.date === best.race.date &&
        (vdot > best.vdot || (vdot === best.vdot && r.activityId < best.race.activityId)))
    ) {
      best = { race: r, vdot };
    }
  }
  if (best) {
    const { race, vdot } = best;
    const timeSec = Math.round(race.movingTime);
    return {
      vdot,
      source: {
        kind: 'race',
        vdot: round(vdot, 1),
        distanceM: race.distance,
        timeSec,
        date: race.date,
        ageDays: daysBetween(race.date, asOf),
        activityId: race.activityId,
        name: race.name,
        decidedBy: race.decidedBy ?? 'scorer',
        description: `${race.name} on ${race.date}: ${formatKm(race.distance)} in ${formatRaceTime(timeSec)}`,
      },
    };
  }

  const anchor = currentAnchorVdot(ctx.profile);
  if (anchor <= 0) {
    return {
      reason: `Not enough data to predict race times: no race in the last ${PREDICTION_RACE_WINDOW_DAYS} days and no VDOT or threshold-pace anchor. Race or time-trial a 5k to half marathon, or set your anchors.`,
    };
  }
  if (!inVdotRange(anchor)) {
    return {
      reason: `Not enough data to predict race times: the anchor VDOT ${round(anchor, 1)} is outside the plausible range ${PREDICTION_MIN_VDOT}-${PREDICTION_MAX_VDOT}. Check your anchors or log a race.`,
    };
  }
  const timeSec = Math.round(predictRaceTimeSec(anchor, 10_000));
  const date = ctx.profile.anchorsUpdatedAt ? toDateKey(ctx.profile.anchorsUpdatedAt) : undefined;
  const ageDays = date && date <= asOf ? daysBetween(date, asOf) : undefined;
  return {
    // Scale from the 10k equivalent (whole seconds) so every surface and
    // assessGoal derive the same VDOT from the same effort.
    vdot: vdotFromEffort(10_000, timeSec),
    source: {
      kind: 'anchor',
      vdot: round(anchor, 1),
      distanceM: 10_000,
      timeSec,
      ...(date ? { date } : {}),
      ...(ageDays !== undefined ? { ageDays } : {}),
      description: `Profile anchor VDOT ${round(anchor, 1)} (10k equivalent ${formatRaceTime(timeSec)}); no recent race`,
    },
  };
}

/**
 * Predict 5k / 10k / half / marathon times. See the module doc for the source
 * preference, the Riegel cross-check and the confidence model.
 */
export function predictRaces(ctx: PredictionContext): RacePredictions {
  const asOfDate = toDateKey(ctx.asOfDate);
  const picked = pickSource(ctx);
  if ('reason' in picked) {
    return {
      estimate: true,
      asOfDate,
      source: null,
      predictions: [],
      reason: picked.reason,
      notes: PREDICTION_NOTES,
    };
  }
  const { source, vdot } = picked;
  const age = ageFactor(source.ageDays);
  const kind = sourceFactor(source);
  const predictions = PREDICTION_DISTANCES.map((d): RacePrediction => {
    const vdotTimeSec = Math.round(predictRaceTimeSec(vdot, d.meters));
    const riegel = Math.round(riegelTimeSec(source.timeSec, source.distanceM, d.meters));
    const confidence = round(age * gapFactor(d.meters, source.distanceM) * kind, 2);
    return {
      distance: d.key,
      label: d.label,
      meters: d.meters,
      vdotTimeSec,
      riegelTimeSec: riegel,
      spreadSec: riegel - vdotTimeSec,
      confidence,
      confidenceLevel: confidenceLevel(confidence),
    };
  });
  return { estimate: true, asOfDate, source, predictions, notes: PREDICTION_NOTES };
}

/** Goal race distance in meters (standard distances use the exact race length). */
export function goalDistanceM(goal: Pick<RaceGoal, 'distance' | 'customDistanceM'>): number {
  if (goal.distance === 'custom') return goal.customDistanceM ?? 0;
  return PREDICTION_DISTANCES.find((d) => d.key === goal.distance)?.meters ?? 0;
}

/**
 * Rate a goal time against the predictions: `realistic` / `stretch` /
 * `unrealistic` by the VDOT improvement it needs (thresholds
 * {@link GOAL_REALISTIC_MAX_IMPROVEMENT} and {@link GOAL_STRETCH_MAX_IMPROVEMENT}).
 * Returns `rating: null` with a `reason` when there is no goal time, no
 * prediction, or the goal distance is outside the model's range.
 */
export function assessGoal(
  goal: RaceGoal | null | undefined,
  predictions: RacePredictions,
): GoalAssessment {
  const none = (reason: string): GoalAssessment => ({ estimate: true, rating: null, reason });
  if (!goal) return none('No goal race set.');
  if (!goal.goalTimeSec) return none('The goal race has no goal time to rate.');
  const source = predictions.source;
  if (!source || predictions.predictions.length === 0) {
    return none(predictions.reason ?? 'No race predictions to compare the goal with.');
  }
  const distanceM = goalDistanceM(goal);
  if (distanceM < PREDICTION_MIN_DISTANCE_M || distanceM > PREDICTION_MAX_DISTANCE_M) {
    return none(
      `The goal distance is outside the prediction range (${PREDICTION_MIN_DISTANCE_M / 1000}-${round(PREDICTION_MAX_DISTANCE_M / 1000, 1)} km).`,
    );
  }
  // Recompute the source VDOT from its effort (as predictRaces does) so ratings
  // don't depend on the 1-decimal rounding.
  const current = vdotFromEffort(source.distanceM, source.timeSec);
  const predicted = Math.round(predictRaceTimeSec(current, distanceM));
  const riegel = Math.round(riegelTimeSec(source.timeSec, source.distanceM, distanceM));
  const required = vdotFromEffort(distanceM, goal.goalTimeSec);
  const improvement = required / current - 1;
  const rating: GoalRating =
    improvement <= GOAL_REALISTIC_MAX_IMPROVEMENT
      ? 'realistic'
      : improvement <= GOAL_STRETCH_MAX_IMPROVEMENT
        ? 'stretch'
        : 'unrealistic';
  const daysToRace = goal.date ? daysBetween(predictions.asOfDate, goal.date) : undefined;
  return {
    estimate: true,
    rating,
    goalDistanceM: distanceM,
    goalTimeSec: goal.goalTimeSec,
    predictedTimeSec: predicted,
    riegelTimeSec: riegel,
    gapSec: Math.round(predicted - goal.goalTimeSec),
    requiredVdot: round(required, 1),
    currentVdot: round(current, 1),
    improvementPct: round(improvement, 3),
    ...(daysToRace !== undefined ? { daysToRace } : {}),
  };
}
