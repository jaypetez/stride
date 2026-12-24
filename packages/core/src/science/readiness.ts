import type { AcwrFlag, Readiness, ReadinessLevel, RhrTrend, WellnessDay } from '@stride/schemas';
import { addDays, toDateKey } from './dates';
import { clamp, mean } from './util';

// --- Resting-HR trend (RACE-023) ---

/** The recent window: the 7 days ending on the reference day. */
export const RHR_RECENT_DAYS = 7;
/** The baseline window: the 30 days before the recent window. */
export const RHR_BASELINE_DAYS = 30;
/** A baseline needs at least this many readings to be trusted. */
export const RHR_MIN_BASELINE_READINGS = 5;
/** Elevated when a reading is more than this many bpm above the baseline... */
export const RHR_ELEVATED_BPM = 5;
/** ...or more than this many baseline standard deviations above it (whichever is lower). */
export const RHR_ELEVATED_SD = 2;
/**
 * Floor for the baseline SD in the 2-SD rule. A very steady baseline (SD ~0.5)
 * would otherwise flag a 1-bpm wobble, which is inside manual-entry noise.
 */
export const RHR_SD_FLOOR = 1.5;

const r1 = (x: number): number => Number(x.toFixed(1));

/**
 * One reading per day: the LAST entry for a date in input order wins (the same
 * rule as the store's upsert), sorted by date ascending.
 */
export function dedupeWellness(days: WellnessDay[]): WellnessDay[] {
  const byDate = new Map<string, WellnessDay>();
  for (const d of days) byDate.set(toDateKey(d.date), { ...d, date: toDateKey(d.date) });
  return [...byDate.values()].sort((a, b) => a.date.localeCompare(b.date));
}

/** Why a check-in can't be saved for `date`, or null: a day after today has not happened yet (#1055). */
export function checkInDateError(date: string, todayKey: string): string | null {
  return toDateKey(date) > toDateKey(todayKey)
    ? `A check-in cannot be dated after today (${toDateKey(todayKey)}).`
    : null;
}

/** Insert or replace the reading for `day.date`, returning the deduped, sorted series. */
export function upsertWellnessDay(days: WellnessDay[], day: WellnessDay): WellnessDay[] {
  return dedupeWellness([...days, day]);
}

/**
 * The readings the trend looks at: the baseline + recent windows ending on
 * `asOf` (37 days), deduped and sorted. This is what a chart should draw.
 */
export function wellnessWindow(days: WellnessDay[], asOf: string): WellnessDay[] {
  const end = toDateKey(asOf);
  const start = addDays(end, -(RHR_RECENT_DAYS + RHR_BASELINE_DAYS - 1));
  return dedupeWellness(days).filter((d) => d.date >= start && d.date <= end);
}

/**
 * Resting-HR trend as of `asOf` (RACE-023).
 *
 * - Recent window: `asOf-6 .. asOf`. `latest` is its most recent reading and
 *   `mean7` the mean of its readings.
 * - Baseline window: the 30 days before it (`asOf-36 .. asOf-7`), so a sick
 *   week never drags its own baseline up. `baseline` is the mean, `sd` the
 *   population standard deviation.
 * - Normal band: `baseline ± margin`, `margin = min(5, 2 * max(sd, 1.5))`.
 * - `elevated` when `latest` or `mean7` is above `baseline + margin` (more than
 *   5 bpm or 2 SD above the baseline, whichever is lower).
 * - `insufficient_data` when the recent window has no reading or the baseline
 *   has fewer than 5; the trend then never penalises readiness.
 *
 * Comparisons use the unrounded values; reported numbers are rounded to 1 dp.
 * Readings after `asOf` are ignored.
 */
export function restingHrTrend(days: WellnessDay[], asOf: string): RhrTrend {
  const end = toDateKey(asOf);
  const recentStart = addDays(end, -(RHR_RECENT_DAYS - 1));
  const baselineEnd = addDays(recentStart, -1);
  const baselineStart = addDays(baselineEnd, -(RHR_BASELINE_DAYS - 1));
  const series = dedupeWellness(days);
  const recent = series.filter((d) => d.date >= recentStart && d.date <= end);
  const base = series.filter((d) => d.date >= baselineStart && d.date <= baselineEnd);

  const last = recent[recent.length - 1];
  const latest = last ? last.restingHr : null;
  const mean7 = recent.length ? mean(recent.map((d) => d.restingHr)) : null;
  const baseline = base.length ? mean(base.map((d) => d.restingHr)) : null;
  const sd =
    baseline !== null ? Math.sqrt(mean(base.map((d) => (d.restingHr - baseline) ** 2))) : null;
  const margin =
    sd !== null ? Math.min(RHR_ELEVATED_BPM, RHR_ELEVATED_SD * Math.max(sd, RHR_SD_FLOOR)) : null;

  const out = {
    asOf: end,
    latest,
    latestDate: last ? last.date : null,
    mean7: mean7 !== null ? r1(mean7) : null,
    baseline: baseline !== null ? r1(baseline) : null,
    sd: sd !== null ? r1(sd) : null,
    latestDelta: latest !== null && baseline !== null ? r1(latest - baseline) : null,
    mean7Delta: mean7 !== null && baseline !== null ? r1(mean7 - baseline) : null,
    bandLow: baseline !== null && margin !== null ? r1(baseline - margin) : null,
    bandHigh: baseline !== null && margin !== null ? r1(baseline + margin) : null,
    recentCount: recent.length,
    baselineCount: base.length,
  };

  if (latest === null || mean7 === null) {
    return {
      ...out,
      flag: 'insufficient_data',
      reason: `No resting-HR reading in the last ${RHR_RECENT_DAYS} days, so the trend can't be judged.`,
    };
  }
  if (baseline === null || margin === null || base.length < RHR_MIN_BASELINE_READINGS) {
    return {
      ...out,
      flag: 'insufficient_data',
      reason: `Only ${base.length} resting-HR reading${base.length === 1 ? '' : 's'} in the ${RHR_BASELINE_DAYS}-day baseline (needs ${RHR_MIN_BASELINE_READINGS}), so the trend can't be judged yet.`,
    };
  }

  const limit = baseline + margin;
  const why = 'a possible sign of illness, poor recovery or overreaching';
  if (latest > limit) {
    return {
      ...out,
      flag: 'elevated',
      reason: `Resting HR ${latest} bpm is ${out.latestDelta} bpm above your ${RHR_BASELINE_DAYS}-day baseline of ${out.baseline} bpm, ${why}.`,
    };
  }
  if (mean7 > limit) {
    return {
      ...out,
      flag: 'elevated',
      reason: `Your ${RHR_RECENT_DAYS}-day mean resting HR of ${out.mean7} bpm is ${out.mean7Delta} bpm above your ${RHR_BASELINE_DAYS}-day baseline of ${out.baseline} bpm, ${why}.`,
    };
  }
  return {
    ...out,
    flag: 'normal',
    reason: `Resting HR ${latest} bpm is within your normal range (${RHR_BASELINE_DAYS}-day baseline ${out.baseline} bpm, ${RHR_RECENT_DAYS}-day mean ${out.mean7} bpm).`,
  };
}

// --- Readiness score (RACE-023) ---

/** Score used when there is not enough resting-HR data: neutral, never a downgrade. */
export const READINESS_NEUTRAL_SCORE = 50;
/** At or above: `high`. */
export const READINESS_HIGH_MIN = 75;
/** At or above (and below high): `moderate`. Below: `low`, which forbids hard sessions. */
export const READINESS_MODERATE_MIN = 60;
/** Points taken off for an elevated resting HR (alone it makes readiness low). */
export const READINESS_RHR_ELEVATED_PENALTY = 45;

/** Points taken off for form (TSB): `[minimum TSB, penalty]`, checked in order. */
const TSB_PENALTIES: ReadonlyArray<readonly [number, number]> = [
  [-10, 0],
  [-20, 10],
  [-30, 20],
];
/** TSB below the last band above. */
const TSB_DEEP_PENALTY = 35;
const ACWR_PENALTY: Record<AcwrFlag, number> = { ok: 0, low: 0, high: 15, very_high: 30 };

function tsbPenalty(tsb: number): number {
  for (const [min, penalty] of TSB_PENALTIES) if (tsb >= min) return penalty;
  return TSB_DEEP_PENALTY;
}

function levelFor(score: number): ReadinessLevel {
  if (score >= READINESS_HIGH_MIN) return 'high';
  if (score >= READINESS_MODERATE_MIN) return 'moderate';
  return 'low';
}

export interface ReadinessParams {
  /** The resting-HR trend (from {@link restingHrTrend}). */
  rhr: RhrTrend;
  /** Today's form (TSB = CTL - ATL); undefined without training-load data. */
  tsb?: number;
  /** Today's ACWR flag; undefined without training-load data. */
  acwrFlag?: AcwrFlag;
}

/**
 * Readiness to train today, 0-100 (RACE-023).
 *
 * `score = clamp(100 - rhrPenalty - tsbPenalty - acwrPenalty, 0, 100)`:
 * - resting HR `elevated`: 45 (alone it makes readiness low);
 * - TSB >= -10: 0; >= -20: 10; >= -30: 20; below -30: 35 (no TSB: 0);
 * - ACWR `high`: 15; `very_high`: 30; `ok`/`low`/none: 0.
 *
 * Level: `high` >= 75, `moderate` >= 60, else `low`. When the resting-HR
 * trend is `insufficient_data` the score is a neutral 50 with level `unknown`
 * (it never downgrades a workout; TSB/ACWR still steer `proposeNextWorkout`
 * directly). Every reason is a plain sentence; resting HR comes first.
 */
export function readiness(params: ReadinessParams): Readiness {
  const { rhr, tsb, acwrFlag } = params;
  if (rhr.flag === 'insufficient_data') {
    return {
      score: READINESS_NEUTRAL_SCORE,
      level: 'unknown',
      reasons: [
        rhr.reason,
        'Readiness stays neutral until there are enough resting-HR readings; log one each morning.',
      ],
      insufficientData: true,
    };
  }

  const reasons: string[] = [rhr.reason];
  let penalty = rhr.flag === 'elevated' ? READINESS_RHR_ELEVATED_PENALTY : 0;

  if (tsb === undefined) {
    reasons.push('No training-load data yet, so form is not part of the score.');
  } else {
    const p = tsbPenalty(tsb);
    penalty += p;
    reasons.push(
      p === 0
        ? `Form (TSB ${tsb}) is fresh enough for quality work.`
        : p === TSB_DEEP_PENALTY
          ? `Form (TSB ${tsb}) shows deep accumulated fatigue.`
          : `Form (TSB ${tsb}) shows accumulated fatigue.`,
    );
  }

  if (acwrFlag === 'high' || acwrFlag === 'very_high') {
    penalty += ACWR_PENALTY[acwrFlag];
    reasons.push(
      acwrFlag === 'very_high'
        ? 'Your recent workload is spiking well above your usual (ACWR very high).'
        : 'Your recent workload is above your usual (ACWR high).',
    );
  } else if (acwrFlag !== undefined) {
    reasons.push('Your recent workload is in line with your usual (ACWR not elevated).');
  }

  const score = clamp(100 - penalty, 0, 100);
  return { score, level: levelFor(score), reasons, insufficientData: false };
}

/** True when readiness forbids a hard (quality) session today. */
export function isLowReadiness(r: Readiness | undefined | null): boolean {
  return r?.level === 'low';
}
