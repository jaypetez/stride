/**
 * Chart-ready aggregations (RACE-003). The web charts only draw what these
 * return: form bands, weekly volume and the HR-zone split are computed here so
 * every number stays deterministic and tested (compute-in-code).
 */
import type { ActivityMetrics, DailyLoad, HrZone } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from './dates';
import { runDistanceM } from './pmc';

export type FormBandKey = 'fresh' | 'neutral' | 'optimal' | 'overreaching';

/** A TSB (form) range. `min` is inclusive, `max` exclusive; `null` is unbounded. */
export interface FormBand {
  key: FormBandKey;
  label: string;
  min: number | null;
  max: number | null;
}

/**
 * Form (TSB) bands, highest first. The overreaching edge (-30) matches the
 * safety layer's deep-fatigue flag and readiness's deepest TSB penalty; the
 * optimal edge (-10) is where readiness starts taking points off for fatigue.
 */
export const FORM_BANDS: readonly FormBand[] = [
  { key: 'fresh', label: 'Fresh', min: 5, max: null },
  { key: 'neutral', label: 'Neutral', min: -10, max: 5 },
  { key: 'optimal', label: 'Optimal training', min: -30, max: -10 },
  { key: 'overreaching', label: 'Overreaching', min: null, max: -30 },
];

/** The form band a TSB value falls in. */
export function classifyForm(tsb: number): FormBand {
  return (
    FORM_BANDS.find((b) => (b.min === null || tsb >= b.min) && (b.max === null || tsb < b.max)) ??
    (FORM_BANDS[FORM_BANDS.length - 1] as FormBand)
  );
}

/** One Monday-to-Sunday training week. */
export interface WeeklyVolume {
  /** Monday of the week (YYYY-MM-DD). */
  weekStart: string;
  distanceKm: number;
  durationSec: number;
  tss: number;
}

/** Monday on or before a day key (weeks start on Monday, ISO 8601). */
export function weekStartOf(dateKey: string): string {
  const key = toDateKey(dateKey);
  const day = new Date(`${key}T00:00:00Z`).getUTCDay(); // 0 = Sunday
  return addDays(key, -((day + 6) % 7));
}

export interface WeeklyVolumeOptions {
  /** Number of weeks to return, ending with the week of `throughDate`. Default 12. */
  weeks?: number;
  /** Last day counted. Default: the last daily load. */
  throughDate?: string;
}

/**
 * Running distance (#1182), and the time and load of every sport, per calendar
 * week, oldest first, with empty weeks filled with zeros so a bar chart shows
 * rest weeks as gaps. The window starts no earlier than the week of the first
 * load, and loads after `throughDate` are ignored.
 */
export function weeklyVolume(
  dailyLoads: DailyLoad[],
  options: WeeklyVolumeOptions = {},
): WeeklyVolume[] {
  const weeks = Math.max(1, Math.floor(options.weeks ?? 12));
  const last = dailyLoads[dailyLoads.length - 1];
  const end = options.throughDate ? toDateKey(options.throughDate) : last?.date;
  if (!end) return [];
  const lastWeek = weekStartOf(end);
  // Never before the first recorded week: "no history yet" is not a rest week.
  const first = dailyLoads[0];
  const windowStart = addDays(lastWeek, -7 * (weeks - 1));
  const historyStart = first ? weekStartOf(first.date) : windowStart;
  const firstWeek = daysBetween(windowStart, historyStart) > 0 ? historyStart : windowStart;
  const count = firstWeek > lastWeek ? 0 : daysBetween(firstWeek, lastWeek) / 7 + 1;

  const out: WeeklyVolume[] = [];
  for (let i = 0; i < count; i++) {
    out.push({ weekStart: addDays(firstWeek, 7 * i), distanceKm: 0, durationSec: 0, tss: 0 });
  }
  const totals = out.map(() => ({ distanceM: 0, durationSec: 0, tss: 0 }));
  for (const d of dailyLoads) {
    if (d.date < firstWeek || d.date > end) continue;
    const idx = Math.floor(daysBetween(firstWeek, d.date) / 7);
    const t = totals[idx];
    if (!t) continue;
    t.distanceM += runDistanceM(d);
    t.durationSec += d.durationSec;
    t.tss += d.tss;
  }
  return out.map((w, i) => {
    const t = totals[i] as (typeof totals)[number];
    return {
      weekStart: w.weekStart,
      distanceKm: Number((t.distanceM / 1000).toFixed(1)),
      durationSec: Math.round(t.durationSec),
      tss: Math.round(t.tss),
    };
  });
}

/** The ~80/20 rule: share of time that should be easy (zones 1-2). */
export const EASY_TARGET_PCT = 80;

/** Time in one HR zone of an activity. */
export interface HrZoneShare {
  zone: number;
  name: string;
  minBpm: number;
  maxBpm: number;
  seconds: number;
  pct: number;
}

/** HR-zone time for one activity plus its easy/hard split against 80/20. */
export interface HrZoneBreakdown {
  zones: HrZoneShare[];
  totalSec: number;
  /** Share of time in zones 1-2 (below 90% of LTHR, the planner's "easy"). */
  easyPct: number;
  /** Share of time in zones 3-5. */
  hardPct: number;
  targetEasyPct: number;
  meetsTarget: boolean;
}

/** Highest zone counted as easy: Z1 recovery + Z2 aerobic (< 0.9 x LTHR). */
const EASY_MAX_ZONE = 2;

/**
 * Turn an activity's `hrZoneSeconds` into chart rows (zone name, bpm range,
 * seconds, %) and the easy/hard split. Returns `null` without HR-zone data.
 */
export function hrZoneBreakdown(
  metrics: Pick<ActivityMetrics, 'hrZoneSeconds'>,
  hrZones: HrZone[],
): HrZoneBreakdown | null {
  const secs = metrics.hrZoneSeconds;
  if (!secs || hrZones.length === 0) return null;
  const rows = hrZones.map((z) => ({ ...z, seconds: Math.round(secs[String(z.zone)] ?? 0) }));
  const totalSec = rows.reduce((s, r) => s + r.seconds, 0);
  if (totalSec <= 0) return null;
  const pct = (x: number) => Number(((100 * x) / totalSec).toFixed(1));
  const easySec = rows.filter((r) => r.zone <= EASY_MAX_ZONE).reduce((s, r) => s + r.seconds, 0);
  const easyPct = pct(easySec);
  return {
    zones: rows.map((r) => ({
      zone: r.zone,
      name: r.name,
      minBpm: r.minBpm,
      maxBpm: r.maxBpm,
      seconds: r.seconds,
      pct: pct(r.seconds),
    })),
    totalSec,
    easyPct,
    hardPct: pct(totalSec - easySec),
    targetEasyPct: EASY_TARGET_PCT,
    meetsTarget: easyPct >= EASY_TARGET_PCT,
  };
}
