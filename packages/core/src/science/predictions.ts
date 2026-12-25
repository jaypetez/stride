import type { AthleteProfile, DailyLoad, RaceGoal, RaceResult, TimeTrial } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from './dates';
import {
  ageSd,
  FUSION_LOW_VOLUME_KM,
  FUSION_SD_FAR_RIEGEL,
  FUSION_SD_INEXPERIENCE,
  FUSION_SD_NEAR_RACE,
  FUSION_SD_TANDA,
  FUSION_SD_VICKERS,
  type FusedRange,
  fusePredictions,
  INDIVIDUAL_RIEGEL_PRIOR,
  INDIVIDUAL_RIEGEL_WINDOW_DAYS,
  individualRiegelExponent,
  MARATHON_M,
  type MaximalEffort,
  milesPerWeek,
  tandaMarathon,
  trainingVolume,
  vickersModel1,
  vickersModel2,
} from './marathon';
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
 *    A logged time trial (the newest within the same limits) is used instead
 *    when there is no such race, or when it is both newer and faster (#1153).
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
 *   or a time trial, 0.75 for an anchor.
 * - level: `high` ≥ 0.75, `medium` ≥ 0.5, else `low`.
 *
 * **Range (PLAN-005):** every distance also gets `estimators[]` and a fused
 * `range` (median + 80% interval, `fusePredictions` in `./marathon`). Up to
 * the half, the VDOT and Riegel times are fused (3% SD within 2x the source
 * distance, else 6%, +0.5%/month of source age); Riegel uses the runner's
 * individual exponent when ≥ 2 recent races allow, else 1.06. For the
 * marathon, raw Riegel 1.06 is never used: Riegel takes the individual
 * exponent (or its 1.08 prior), Vickers Model 1/2 and Tanda add training
 * volume from `dailyLoads`, and the VDOT time is reported only as the
 * optimistic bound. `assessGoal` rates the goal against the fused median.
 *
 * Times are whole seconds; VDOT is 1 decimal.
 */

/**
 * Riegel's fatigue exponent: T2 = T1 × (D2 / D1)^1.06. Since PLAN-005 only the
 * population default up to the half marathon; never used for the marathon.
 */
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

/** A time trial as predictions read it. */
export type PredictionTimeTrial = Pick<TimeTrial, 'id' | 'date' | 'distanceM' | 'timeSec'>;

export interface PredictionContext {
  profile: AthleteProfile;
  /** Stored race results, ideally with user overrides applied (`resolveRaceResults`). */
  raceResults?: PredictionRace[];
  /** The athlete's logged time trials (PLAN-003), used like races (#1153). */
  timeTrials?: readonly PredictionTimeTrial[];
  /** Reference day (YYYY-MM-DD or ISO). */
  asOfDate: string;
  /** Durable daily-load series: weekly volume and pace for Vickers and Tanda (PLAN-005). */
  dailyLoads?: readonly DailyLoad[];
}

export type EstimatorId = 'vdot' | 'riegel' | 'vickers1' | 'vickers2' | 'tanda';

/** One model's estimate for a distance (PLAN-005). */
export interface PredictionEstimator {
  id: EstimatorId;
  /** Whole seconds. */
  timeSec: number;
  /** `fused` feeds the range; `optimistic-bound` (marathon VDOT) is shown, not fused. */
  role: 'fused' | 'optimistic-bound';
  /** Relative SD used in the fusion, 4 decimals; null for the optimistic bound. */
  relSd: number | null;
  /** One-line human description of the inputs. */
  detail: string;
}

/** Fused median and 80% interval, whole seconds (PLAN-005). */
export type PredictionRange = Omit<FusedRange, 'sigma'>;

/** The effort every prediction is scaled from. */
export interface PredictionSource {
  kind: 'race' | 'time_trial' | 'anchor';
  /** VDOT of the source effort, 1 decimal. */
  vdot: number;
  /** Meters. */
  distanceM: number;
  /** Seconds (whole). */
  timeSec: number;
  /** Day of the race or time trial, or of the last anchor update when known. */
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
  /** Fused median + 80% interval of the `fused` estimators (PLAN-005). */
  range?: PredictionRange;
  /** Every estimator behind `range`, plus the optimistic VDOT bound for the marathon. */
  estimators?: PredictionEstimator[];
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
  /** Mean weekly km and pace over the last 8 weeks, when the daily-load series covers them. */
  volume?: { weeklyKm: number; paceSecPerKm: number | null } | null;
  /** The individual Riegel exponent, when ≥ 2 recent races at different distances allow one. */
  riegelExponent?: { exponent: number; rawExponent: number; n: number } | null;
}

export type GoalRating = 'realistic' | 'stretch' | 'unrealistic';

export interface GoalAssessment {
  estimate: true;
  /** Null when the goal can't be rated; `reason` then says why. */
  rating: GoalRating | null;
  reason?: string;
  goalDistanceM?: number;
  goalTimeSec?: number;
  /** Fused median prediction at the goal distance (PLAN-005), whole seconds. */
  predictedTimeSec?: number;
  /** Riegel prediction at the goal distance from the source effort, whole seconds. */
  riegelTimeSec?: number;
  /** Daniels VDOT time at the goal distance, whole seconds (the optimistic bound for the marathon). */
  vdotTimeSec?: number;
  /** Fused 80% interval at the goal distance, whole seconds. */
  range?: { lowSec: number; highSec: number };
  /** predictedTimeSec − goalTimeSec: seconds to find. ≤ 0 means the prediction already beats the goal. */
  gapSec?: number;
  /** VDOT the goal time needs, 1 decimal. */
  requiredVdot?: number;
  /** VDOT equivalent of the fused median at the goal distance, 1 decimal. */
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
export function riegelTimeSec(
  t1Sec: number,
  d1M: number,
  d2M: number,
  exponent: number = RIEGEL_EXPONENT,
): number {
  if (t1Sec <= 0 || d1M <= 0 || d2M <= 0) return 0;
  return t1Sec * (d2M / d1M) ** exponent;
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

/** The newest usable time trial in the window (the faster one on a tie). */
function bestTimeTrial(
  ctx: PredictionContext,
  from: string,
  asOf: string,
): { trial: PredictionTimeTrial; vdot: number } | undefined {
  let best: { trial: PredictionTimeTrial; vdot: number } | undefined;
  for (const t of ctx.timeTrials ?? []) {
    if (t.timeSec <= 0 || t.date < from || t.date > asOf) continue;
    if (t.distanceM < PREDICTION_MIN_DISTANCE_M || t.distanceM > PREDICTION_MAX_DISTANCE_M)
      continue;
    const vdot = vdotFromEffort(t.distanceM, Math.round(t.timeSec));
    if (!inVdotRange(vdot)) continue;
    if (
      !best ||
      t.date > best.trial.date ||
      (t.date === best.trial.date &&
        (vdot > best.vdot || (vdot === best.vdot && t.id < best.trial.id)))
    ) {
      best = { trial: t, vdot };
    }
  }
  return best;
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
  const trial = bestTimeTrial(ctx, from, asOf);
  // A time trial never lowers a race inside the window (PLAN-003), and gives
  // way to a newer race; otherwise the newer, faster effort is the better guide.
  if (trial && (!best || (trial.vdot > best.vdot && trial.trial.date >= best.race.date))) {
    const { trial: t, vdot } = trial;
    const timeSec = Math.round(t.timeSec);
    return {
      vdot,
      source: {
        kind: 'time_trial',
        vdot: round(vdot, 1),
        distanceM: t.distanceM,
        timeSec,
        date: t.date,
        ageDays: daysBetween(t.date, asOf),
        description: `Time trial on ${t.date}: ${formatKm(t.distanceM)} in ${formatRaceTime(timeSec)}`,
      },
    };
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

  // PLAN-005 inputs: recent maximal races (individual exponent, Vickers 2)
  // and training volume (Vickers 1/2, Tanda).
  const recent = recentRaces(ctx, asOfDate);
  const efforts: MaximalEffort[] = recent.map((r) => ({
    distanceM: r.distance,
    timeSec: Math.round(r.movingTime),
    date: r.date,
  }));
  const indiv = individualRiegelExponent(efforts, asOfDate);
  const vol = ctx.dailyLoads ? trainingVolume(ctx.dailyLoads, asOfDate) : null;
  const firstMarathon = !(ctx.raceResults ?? []).some(
    (r) => r.isRace && r.distance >= MARATHON_MIN_COUNT_M,
  );
  const sourceAgeSd = ageSd(source.ageDays);

  const predictions = PREDICTION_DISTANCES.map((d): RacePrediction => {
    const isMarathon = d.meters >= MARATHON_M;
    const exponent = indiv?.exponent ?? (isMarathon ? INDIVIDUAL_RIEGEL_PRIOR : RIEGEL_EXPONENT);
    const vdotTimeSec = Math.round(predictRaceTimeSec(vdot, d.meters));
    const riegel = Math.round(riegelTimeSec(source.timeSec, source.distanceM, d.meters, exponent));
    const confidence = round(age * gapFactor(d.meters, source.distanceM) * kind, 2);
    const ratio = d.meters / source.distanceM;
    const scaleSd =
      (ratio <= 2 && ratio >= 0.5 ? FUSION_SD_NEAR_RACE : FUSION_SD_FAR_RIEGEL) + sourceAgeSd;
    const expLabel = indiv
      ? `individual exponent ${round(exponent, 3)} from ${indiv.n} races`
      : isMarathon
        ? `prior exponent ${INDIVIDUAL_RIEGEL_PRIOR} (fewer than 2 recent races)`
        : `population exponent ${RIEGEL_EXPONENT}`;
    const estimators: PredictionEstimator[] = [
      isMarathon
        ? {
            id: 'vdot',
            timeSec: vdotTimeSec,
            role: 'optimistic-bound',
            relSd: null,
            detail: `Daniels VDOT ${source.vdot} equivalent: the optimistic bound, not the estimate`,
          }
        : {
            id: 'vdot',
            timeSec: vdotTimeSec,
            role: 'fused',
            relSd: round(scaleSd, 4),
            detail: `Daniels VDOT ${source.vdot} equivalent`,
          },
      {
        id: 'riegel',
        timeSec: riegel,
        role: 'fused',
        relSd: round(scaleSd, 4),
        detail: `Riegel from ${formatKm(source.distanceM)} with ${expLabel}`,
      },
    ];
    if (isMarathon && vol) {
      const miles = milesPerWeek(vol.weeklyKm);
      const volLabel = `${round(vol.weeklyKm, 1)} km/week`;
      const m1 = Math.round(vickersModel1(source.distanceM, source.timeSec, miles));
      if (m1 > 0) {
        estimators.push({
          id: 'vickers1',
          timeSec: m1,
          role: 'fused',
          relSd: round(FUSION_SD_VICKERS + sourceAgeSd, 4),
          detail: `Vickers model 1: ${formatKm(source.distanceM)} in ${formatRaceTime(source.timeSec)} at ${volLabel}`,
        });
      }
      const pair = source.kind !== 'anchor' ? pairFor(source, recent) : undefined;
      if (pair) {
        const m2 = Math.round(
          vickersModel2(
            { distanceM: source.distanceM, timeSec: source.timeSec },
            { distanceM: pair.distance, timeSec: Math.round(pair.movingTime) },
            miles,
          ),
        );
        const oldest = Math.max(source.ageDays ?? 0, daysBetween(pair.date, asOfDate));
        if (m2 > 0) {
          estimators.push({
            id: 'vickers2',
            timeSec: m2,
            role: 'fused',
            relSd: round(FUSION_SD_VICKERS + ageSd(oldest), 4),
            detail: `Vickers model 2: ${formatKm(source.distanceM)} and ${formatKm(pair.distance)} at ${volLabel}`,
          });
        }
      }
      const pace = vol.paceSecPerKm;
      const tanda = pace !== null ? tandaMarathon(vol.weeklyKm, pace) : null;
      if (tanda !== null && pace !== null) {
        estimators.push({
          id: 'tanda',
          timeSec: Math.round(tanda),
          role: 'fused',
          relSd: FUSION_SD_TANDA,
          detail: `Tanda: ${volLabel} at ${formatRaceTime(pace)}/km over 8 weeks`,
        });
      }
    }
    const inexperienced =
      isMarathon && (firstMarathon || !vol || vol.weeklyKm < FUSION_LOW_VOLUME_KM);
    const fused = fusePredictions(
      estimators
        .filter((e) => e.role === 'fused' && e.relSd !== null)
        .map((e) => ({ timeSec: e.timeSec, relSd: Number(e.relSd) })),
      { extraSd: inexperienced ? FUSION_SD_INEXPERIENCE : 0 },
    );
    return {
      distance: d.key,
      label: d.label,
      meters: d.meters,
      vdotTimeSec,
      riegelTimeSec: riegel,
      spreadSec: riegel - vdotTimeSec,
      confidence,
      confidenceLevel: confidenceLevel(confidence),
      ...(fused
        ? {
            range: {
              medianSec: fused.medianSec,
              lowSec: fused.lowSec,
              highSec: fused.highSec,
              coverage: fused.coverage,
            },
          }
        : {}),
      estimators,
    };
  });
  return {
    estimate: true,
    asOfDate,
    source,
    predictions,
    notes: PREDICTION_NOTES,
    volume: vol
      ? {
          weeklyKm: round(vol.weeklyKm, 1),
          paceSecPerKm: vol.paceSecPerKm === null ? null : Math.round(vol.paceSecPerKm),
        }
      : null,
    riegelExponent: indiv
      ? { exponent: round(indiv.exponent, 4), rawExponent: round(indiv.rawExponent, 4), n: indiv.n }
      : null,
  };
}

/** A race at least this long counts as a completed marathon (GPS-short courses included). Engineering default (PLAN-005). */
export const MARATHON_MIN_COUNT_M = 40_000;

/** Two races must be at least this far apart in distance for Vickers model 2. Engineering default (PLAN-005). */
export const VICKERS_PAIR_MIN_RATIO = 1.5;

/**
 * Trusted maximal races within {@link INDIVIDUAL_RIEGEL_WINDOW_DAYS} of
 * `asOf`, with the same filters as the prediction source.
 */
function recentRaces(ctx: PredictionContext, asOf: string): PredictionRace[] {
  const from = addDays(asOf, -INDIVIDUAL_RIEGEL_WINDOW_DAYS);
  return (ctx.raceResults ?? []).filter(
    (r) =>
      r.isRace &&
      r.vdot > 0 &&
      r.movingTime > 0 &&
      r.distance >= PREDICTION_MIN_DISTANCE_M &&
      r.distance <= PREDICTION_MAX_DISTANCE_M &&
      r.date >= from &&
      r.date <= asOf &&
      inVdotRange(vdotFromEffort(r.distance, Math.round(r.movingTime))),
  );
}

/** The most recent other race at a clearly different distance, for Vickers model 2. */
function pairFor(source: PredictionSource, recent: PredictionRace[]): PredictionRace | undefined {
  let best: PredictionRace | undefined;
  for (const r of recent) {
    if (r.activityId === source.activityId) continue;
    const ratio = Math.max(r.distance, source.distanceM) / Math.min(r.distance, source.distanceM);
    if (ratio < VICKERS_PAIR_MIN_RATIO) continue;
    if (!best || r.date > best.date || (r.date === best.date && r.activityId < best.activityId)) {
      best = r;
    }
  }
  return best;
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
  // PLAN-005: rate against the fused median at the goal distance (log-log
  // interpolated between the standard distances for a custom goal), through
  // its VDOT equivalent so the rating thresholds are unchanged.
  const sourceVdot = vdotFromEffort(source.distanceM, source.timeSec);
  const at = (pick: (p: RacePrediction) => number): number =>
    interpolateLogLog(predictions.predictions, distanceM, pick);
  const predicted = Math.round(at((p) => p.range?.medianSec ?? p.vdotTimeSec));
  const vdotTime = Math.round(predictRaceTimeSec(sourceVdot, distanceM));
  const riegel = Math.round(at((p) => p.riegelTimeSec));
  const low = Math.round(at((p) => p.range?.lowSec ?? p.vdotTimeSec));
  const high = Math.round(at((p) => p.range?.highSec ?? p.vdotTimeSec));
  const current = vdotFromEffort(distanceM, predicted);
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
    vdotTimeSec: vdotTime,
    range: { lowSec: low, highSec: high },
    gapSec: Math.round(predicted - goal.goalTimeSec),
    requiredVdot: round(required, 1),
    currentVdot: round(current, 1),
    improvementPct: round(improvement, 3),
    ...(daysToRace !== undefined ? { daysToRace } : {}),
  };
}

/**
 * The fused median and 80% interval at any distance (PLAN-045): exact at a
 * standard distance, else log-log interpolated as `assessGoal` does. Null
 * without predictions or outside the prediction range.
 */
export function predictionRangeAt(
  predictions: RacePredictions,
  meters: number,
): { medianSec: number; lowSec: number; highSec: number } | null {
  if (predictions.predictions.length === 0) return null;
  if (meters < PREDICTION_MIN_DISTANCE_M || meters > PREDICTION_MAX_DISTANCE_M) return null;
  const at = (pick: (p: RacePrediction) => number): number =>
    Math.round(interpolateLogLog(predictions.predictions, meters, pick));
  return {
    medianSec: at((p) => p.range?.medianSec ?? p.vdotTimeSec),
    lowSec: at((p) => p.range?.lowSec ?? p.vdotTimeSec),
    highSec: at((p) => p.range?.highSec ?? p.vdotTimeSec),
  };
}

/**
 * A per-distance value at `meters`: exact at a standard distance, else
 * log-time linear in log-distance between the two nearest rows (extrapolated
 * from the end pair outside 5k-marathon).
 */
function interpolateLogLog(
  rows: readonly RacePrediction[],
  meters: number,
  pick: (p: RacePrediction) => number,
): number {
  const exact = rows.find((r) => Math.abs(r.meters - meters) < 0.5);
  if (exact) return pick(exact);
  let i = rows.findIndex((r) => r.meters > meters);
  if (i <= 0) i = i === 0 ? 1 : rows.length - 1;
  const a = rows[i - 1] as RacePrediction;
  const b = rows[i] as RacePrediction;
  const t = Math.log(meters / a.meters) / Math.log(b.meters / a.meters);
  return Math.exp(Math.log(pick(a)) + t * (Math.log(pick(b)) - Math.log(pick(a))));
}
