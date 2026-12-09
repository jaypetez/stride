import type { DailyLoad } from '@stride/schemas';
import { danielsPaces } from './daniels';
import { addDays, daysBetween, toDateKey } from './dates';

/**
 * Marathon realism (PLAN-005). VDOT equivalence and Riegel's 1.06 both predict
 * marathons too fast for most non-elite runners (Vickers & Vertosick 2016, BMC
 * Sports Sci Med Rehabil 8:26, n = 2,303: Riegel is ~10 min fast for half of
 * runners), and neither sees training volume. This module adds estimators that
 * do, and fuses them into a median with an 80% interval:
 *
 * - {@link individualRiegelExponent}: a per-runner fatigue exponent from two or
 *   more maximal races, shrunk toward the population value (Blythe & Király
 *   2016, PLoS One 11:e0157257).
 * - {@link vickersModel1} / {@link vickersModel2}: one race (or two) plus weekly
 *   mileage (Vickers & Vertosick 2016).
 * - {@link tandaMarathon}: weekly km and mean training pace (Tanda 2011, J Hum
 *   Sport Exerc 6:511-520), suppressed outside its calibration range.
 * - {@link fusePredictions}: log-time inverse-variance fusion with correlated
 *   errors, reported as exp(μ ± 1.28σ).
 * - {@link marathonTrainingPaceSecPerKm}: the M pace PLAN-024 should train at.
 *
 * Every number is deterministic; no estimator is a measurement. Distances are
 * meters, times seconds, mileage miles/week unless a name says km.
 */

/** The marathon, meters. */
export const MARATHON_M = 42_195;
const METERS_PER_MILE = 1609.344;
const DAYS_PER_MONTH = 30.44;

// --- Individual Riegel exponent (Blythe & Király 2016) -----------------------

/** Population median exponent, Blythe & Király 2016 (5th-95th pct 1.10-1.15). Reference only. */
export const BLYTHE_KIRALY_MEDIAN_EXPONENT = 1.12;
/**
 * Prior the individual exponent is shrunk toward: the elite value ≈ 1.08
 * (Blythe & Király 2016). Engineering default for the prior choice.
 */
export const INDIVIDUAL_RIEGEL_PRIOR = 1.08;
/** Prior weight, in pseudo-races, of {@link INDIVIDUAL_RIEGEL_PRIOR}. Engineering default (PLAN-005). */
export const INDIVIDUAL_RIEGEL_PRIOR_WEIGHT = 2;
/** Clamp for the raw fitted exponent. Engineering default (PLAN-005), brackets Blythe & Király's 5th-95th. */
export const INDIVIDUAL_RIEGEL_MIN = 1.02;
export const INDIVIDUAL_RIEGEL_MAX = 1.2;
/** Races older than this (days) don't feed the individual exponent. Engineering default (PLAN-005: 6 months). */
export const INDIVIDUAL_RIEGEL_WINDOW_DAYS = 183;

// --- Vickers & Vertosick 2016 -------------------------------------------------

/** Model 1 scales the race to a marathon speed with this exponent before regressing. Vickers & Vertosick 2016. */
export const VICKERS_M1_EXPONENT = 1.07;
/** Model 1: v (m/s) = a + b·vRiegel + c·(miles/week / 10). Vickers & Vertosick 2016 Table 3. */
export const VICKERS_M1_INTERCEPT = 0.16018617;
export const VICKERS_M1_SPEED_COEF = 0.83076202;
export const VICKERS_M1_MILEAGE_COEF = 0.06423826;
/** Model 2: kM = a + b·k + c·(miles/week / 10). Vickers & Vertosick 2016 (reprinted in Dracopoulos 2017). */
export const VICKERS_M2_INTERCEPT = 1.4510756;
export const VICKERS_M2_EXPONENT_COEF = -0.23797948;
export const VICKERS_M2_MILEAGE_COEF = -0.01410023;

// --- Tanda 2011 ---------------------------------------------------------------

/** Pm (s/km) = a + b·exp(c·K) + d·P. Tanda 2011, J Hum Sport Exerc 6:511-520. */
export const TANDA_A = 17.1;
export const TANDA_B = 140.0;
export const TANDA_C = -0.0053;
export const TANDA_D = 0.55;
/** Tanda's calibration range: mean weekly km 30-150 and marathon results 2:45-3:40. */
export const TANDA_MIN_WEEKLY_KM = 30;
export const TANDA_MAX_WEEKLY_KM = 150;
export const TANDA_MIN_RESULT_SEC = 2 * 3600 + 45 * 60;
export const TANDA_MAX_RESULT_SEC = 3 * 3600 + 40 * 60;
/** Training window Tanda averages over (8 weeks). Tanda 2011. */
export const TANDA_WINDOW_DAYS = 56;

// --- Fusion -------------------------------------------------------------------

/** Relative SD of an estimate scaled from a race within 2x the target distance. Engineering default (PLAN-005). */
export const FUSION_SD_NEAR_RACE = 0.03;
/** Relative SD of a Riegel/VDOT scale beyond 2x the source distance. Engineering default (PLAN-005). */
export const FUSION_SD_FAR_RIEGEL = 0.06;
/** Relative SD of a Vickers model. Engineering default (PLAN-005), from Vickers & Vertosick's residuals. */
export const FUSION_SD_VICKERS = 0.065;
/** Relative SD of Tanda inside its calibration range. Engineering default (PLAN-005). */
export const FUSION_SD_TANDA = 0.03;
/** Added relative SD per month of source-race age. Engineering default (PLAN-005). */
export const FUSION_SD_PER_MONTH = 0.005;
/** Assumed pairwise error correlation between estimators. Engineering default (PLAN-005). */
export const FUSION_CORRELATION = 0.5;
/** Lowest relative SD the fused estimate may claim. Engineering default (PLAN-005). */
export const FUSION_SD_FLOOR = 0.025;
/** Extra relative SD for a first marathon or under {@link FUSION_LOW_VOLUME_KM} km/week. Engineering default (PLAN-005). */
export const FUSION_SD_INEXPERIENCE = 0.02;
export const FUSION_LOW_VOLUME_KM = 40;
/** Interval coverage and its normal quantile (z for a central 80%). */
export const FUSION_COVERAGE = 0.8;
export const FUSION_Z = 1.28;

/** Below this weekly km, M pace is never faster than the Vickers pace. Engineering default (PLAN-005). */
export const MARATHON_PACE_VOLUME_KM = 80;

export interface MaximalEffort {
  distanceM: number;
  timeSec: number;
  /** YYYY-MM-DD; efforts without a date are always used. */
  date?: string;
}

export interface IndividualExponent {
  /** Shrunk, clamped exponent: (n·k + 2·1.08) / (n + 2). */
  exponent: number;
  /** Clamped least-squares exponent before shrinkage. */
  rawExponent: number;
  /** Races that fed the fit. */
  n: number;
}

/**
 * Per-runner Riegel exponent from ≥ 2 maximal efforts at different distances
 * within {@link INDIVIDUAL_RIEGEL_WINDOW_DAYS} of `asOfDate`: k is the slope
 * of ln t on ln d (exactly ln(t2/t1)/ln(d2/d1) for two races), clamped to
 * 1.02-1.20, then shrunk k' = (n·k + 2·1.08)/(n + 2). Null with fewer than two
 * distinct distances.
 */
export function individualRiegelExponent(
  efforts: readonly MaximalEffort[],
  asOfDate?: string,
): IndividualExponent | null {
  const asOf = asOfDate ? toDateKey(asOfDate) : undefined;
  const from = asOf ? addDays(asOf, -INDIVIDUAL_RIEGEL_WINDOW_DAYS) : undefined;
  const used = efforts.filter(
    (e) =>
      e.distanceM > 0 &&
      e.timeSec > 0 &&
      (!e.date || !asOf || !from || (e.date >= from && e.date <= asOf)),
  );
  const distinct = new Set(used.map((e) => Math.round(e.distanceM)));
  if (distinct.size < 2) return null;
  const xs = used.map((e) => Math.log(e.distanceM));
  const ys = used.map((e) => Math.log(e.timeSec));
  const n = used.length;
  const mx = xs.reduce((a, b) => a + b, 0) / n;
  const my = ys.reduce((a, b) => a + b, 0) / n;
  let sxy = 0;
  let sxx = 0;
  for (let i = 0; i < n; i++) {
    sxy += (xs[i]! - mx) * (ys[i]! - my);
    sxx += (xs[i]! - mx) ** 2;
  }
  const k = Math.min(INDIVIDUAL_RIEGEL_MAX, Math.max(INDIVIDUAL_RIEGEL_MIN, sxy / sxx));
  const exponent =
    (n * k + INDIVIDUAL_RIEGEL_PRIOR_WEIGHT * INDIVIDUAL_RIEGEL_PRIOR) /
    (n + INDIVIDUAL_RIEGEL_PRIOR_WEIGHT);
  return { exponent, rawExponent: k, n };
}

/** Miles per week from km per week. */
export function milesPerWeek(weeklyKm: number): number {
  return (weeklyKm * 1000) / METERS_PER_MILE;
}

/**
 * Vickers Model 1 (one race + mileage): vR = 42195 / (t1·(42195/d1)^1.07);
 * v = 0.16018617 + 0.83076202·vR + 0.06423826·(miles/10) m/s; marathon =
 * 42195 / v seconds. 0 for invalid input.
 */
export function vickersModel1(
  raceDistanceM: number,
  raceTimeSec: number,
  weeklyMiles: number,
): number {
  if (raceDistanceM <= 0 || raceTimeSec <= 0 || weeklyMiles < 0) return 0;
  const vR = MARATHON_M / (raceTimeSec * (MARATHON_M / raceDistanceM) ** VICKERS_M1_EXPONENT);
  const v =
    VICKERS_M1_INTERCEPT +
    VICKERS_M1_SPEED_COEF * vR +
    VICKERS_M1_MILEAGE_COEF * (weeklyMiles / 10);
  return v > 0 ? MARATHON_M / v : 0;
}

/**
 * Vickers Model 2 (two races + mileage): k = ln(t2/t1)/ln(d2/d1) with r2 the
 * longer race; kM = 1.4510756 − 0.23797948·k − 0.01410023·(miles/10);
 * marathon = t2·(42195/d2)^kM seconds. 0 when the races share a distance.
 */
export function vickersModel2(a: MaximalEffort, b: MaximalEffort, weeklyMiles: number): number {
  if (a.distanceM <= 0 || b.distanceM <= 0 || a.timeSec <= 0 || b.timeSec <= 0) return 0;
  if (Math.round(a.distanceM) === Math.round(b.distanceM) || weeklyMiles < 0) return 0;
  const [r1, r2] = a.distanceM < b.distanceM ? [a, b] : [b, a];
  const k = Math.log(r2.timeSec / r1.timeSec) / Math.log(r2.distanceM / r1.distanceM);
  const kM =
    VICKERS_M2_INTERCEPT +
    VICKERS_M2_EXPONENT_COEF * k +
    VICKERS_M2_MILEAGE_COEF * (weeklyMiles / 10);
  return r2.timeSec * (MARATHON_M / r2.distanceM) ** kM;
}

/**
 * Tanda 2011: Pm (s/km) = 17.1 + 140·exp(−0.0053·K) + 0.55·P, with K the mean
 * weekly km and P the mean training pace (s/km) over 8 weeks. Returns the
 * marathon time in seconds, or null (suppressed) when K is outside 30-150
 * km/week or the result outside 2:45-3:40, Tanda's calibration range.
 */
export function tandaMarathon(weeklyKm: number, paceSecPerKm: number): number | null {
  if (!(weeklyKm >= TANDA_MIN_WEEKLY_KM && weeklyKm <= TANDA_MAX_WEEKLY_KM)) return null;
  if (!(paceSecPerKm > 0)) return null;
  const pm = TANDA_A + TANDA_B * Math.exp(TANDA_C * weeklyKm) + TANDA_D * paceSecPerKm;
  const t = pm * (MARATHON_M / 1000);
  return t >= TANDA_MIN_RESULT_SEC && t <= TANDA_MAX_RESULT_SEC ? t : null;
}

export interface TrainingVolume {
  /** Mean km per week over the window. */
  weeklyKm: number;
  /** Mean pace (s/km) of all logged distance; null when no distance. */
  paceSecPerKm: number | null;
  /** Window, inclusive. */
  from: string;
  to: string;
}

/**
 * Mean weekly km and mean pace over the {@link TANDA_WINDOW_DAYS} days ending
 * `asOfDate` (inclusive), from the durable daily-load series (raw activities
 * are pruned at 7 days). Null when no daily load falls in the window, so
 * "unknown" is never read as "zero volume".
 */
export function trainingVolume(
  dailyLoads: readonly DailyLoad[],
  asOfDate: string,
): TrainingVolume | null {
  const to = toDateKey(asOfDate);
  const from = addDays(to, -(TANDA_WINDOW_DAYS - 1));
  let distanceM = 0;
  let durationSec = 0;
  let days = 0;
  for (const d of dailyLoads) {
    if (d.date < from || d.date > to) continue;
    days++;
    distanceM += d.distanceM;
    durationSec += d.durationSec;
  }
  if (days === 0) return null;
  const weeks = (daysBetween(from, to) + 1) / 7;
  return {
    weeklyKm: distanceM / 1000 / weeks,
    paceSecPerKm: distanceM > 0 ? durationSec / (distanceM / 1000) : null,
    from,
    to,
  };
}

export interface FusionInput {
  timeSec: number;
  /** Relative SD (0.03 = 3%), already including any age inflation. */
  relSd: number;
}

export interface FusedRange {
  medianSec: number;
  lowSec: number;
  highSec: number;
  coverage: 0.8;
  /** Log-time SD of the fused estimate, 4 decimals. */
  sigma: number;
}

/**
 * Log-time inverse-variance fusion. Weights w = 1/σ²; μ = Σw·ln t / Σw. The
 * fused variance assumes pairwise correlation ρ ({@link FUSION_CORRELATION}):
 * Var = ΣΣ wᵢwⱼρᵢⱼσᵢσⱼ / (Σw)², floored at {@link FUSION_SD_FLOOR}, then
 * `extraSd` (e.g. {@link FUSION_SD_INEXPERIENCE}) is added. Reports the median
 * exp(μ) and the 80% interval exp(μ ± 1.28σ), whole seconds. Null with no
 * valid input.
 */
export function fusePredictions(
  inputs: readonly FusionInput[],
  opts: { extraSd?: number; correlation?: number } = {},
): FusedRange | null {
  const xs = inputs.filter((i) => i.timeSec > 0 && i.relSd > 0);
  if (xs.length === 0) return null;
  const rho = opts.correlation ?? FUSION_CORRELATION;
  const w = xs.map((x) => 1 / x.relSd ** 2);
  const sw = w.reduce((a, b) => a + b, 0);
  const mu = xs.reduce((acc, x, i) => acc + w[i]! * Math.log(x.timeSec), 0) / sw;
  let v = 0;
  for (let i = 0; i < xs.length; i++) {
    for (let j = 0; j < xs.length; j++) {
      v += w[i]! * w[j]! * (i === j ? 1 : rho) * xs[i]!.relSd * xs[j]!.relSd;
    }
  }
  const sigma = Math.max(FUSION_SD_FLOOR, Math.sqrt(v) / sw) + (opts.extraSd ?? 0);
  return {
    medianSec: Math.round(Math.exp(mu)),
    lowSec: Math.round(Math.exp(mu - FUSION_Z * sigma)),
    highSec: Math.round(Math.exp(mu + FUSION_Z * sigma)),
    coverage: FUSION_COVERAGE,
    sigma: Number(sigma.toFixed(4)),
  };
}

/** Relative SD added for a source effort `ageDays` old (0.5% per month). */
export function ageSd(ageDays: number | undefined): number {
  return ageDays && ageDays > 0 ? (FUSION_SD_PER_MONTH * ageDays) / DAYS_PER_MONTH : 0;
}

/**
 * Marathon training pace (s/km). Under {@link MARATHON_PACE_VOLUME_KM}
 * km/week, max(Daniels M, Vickers pace): never faster than the volume-aware
 * Vickers marathon pace (DRF4 ch. 5 Table 5.2 M is slower than the race table
 * below VDOT 46, and ch. 16 starts marathon plans 2-3 VDOT below goal). At or
 * above that volume, or without a Vickers time, Daniels M. For PLAN-024.
 */
export function marathonTrainingPaceSecPerKm(
  vdot: number,
  opts: { weeklyKm?: number | null; vickersMarathonSec?: number | null } = {},
): number {
  const danielsM = danielsPaces(vdot).marathon.secPerKm;
  const { weeklyKm, vickersMarathonSec } = opts;
  if (weeklyKm == null || weeklyKm >= MARATHON_PACE_VOLUME_KM || !vickersMarathonSec) {
    return danielsM;
  }
  return Math.max(danielsM, vickersMarathonSec / (MARATHON_M / 1000));
}
