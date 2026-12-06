/**
 * Training calendar (RACE-020): a year-at-a-glance heatmap of daily load and
 * the run-day / active-week streaks. Built from the durable `DailyLoad` series
 * (not raw activities), so it still works after the 7-day activity cache
 * expires. Every number and bucket is computed here; the web and Android
 * heatmaps only paint what this returns (compute-in-code).
 *
 * Dates are local `YYYY-MM-DD` keys and all arithmetic is on UTC-midnight
 * keys (see `dates.ts`), so DST changes and the host time zone never add,
 * drop or shift a day.
 */
import type { DailyLoad } from '@stride/schemas';
import { weekStartOf } from './charts';
import { addDays, daysBetween, toDateKey } from './dates';

/** Load bucket of one day: 0 = no activity, 1..4 = quartiles of the window's active days. */
export type CalendarLevel = 0 | 1 | 2 | 3 | 4;

/** Quantiles that split the active days of the window into the four load levels. */
export const CALENDAR_QUANTILES: readonly number[] = [0.25, 0.5, 0.75];

/** Default heatmap width: 53 Monday-start weeks, a full year whatever the weekday. */
export const CALENDAR_DEFAULT_WEEKS = 53;
/** Widest heatmap (two years). */
export const CALENDAR_MAX_WEEKS = 106;

/** One day cell of the heatmap. */
export interface CalendarDay {
  /** YYYY-MM-DD (local). */
  date: string;
  /** Training load that day (sum of the day's activities), 1 dp. */
  tss: number;
  distanceKm: number;
  durationSec: number;
  level: CalendarLevel;
  /** After the window's last day (the rest of the current week): drawn blank, never a rest day. */
  future: boolean;
}

/** One column of the heatmap: Monday to Sunday. */
export interface CalendarWeek {
  /** Monday (YYYY-MM-DD). */
  weekStart: string;
  /** Always 7 days, Monday first. */
  days: CalendarDay[];
}

/** A month label above the column that holds the 1st of that month. */
export interface CalendarMonthLabel {
  weekIndex: number;
  /** YYYY-MM. */
  month: string;
}

export interface CalendarHeatmap {
  /** Monday of the first column; null when there is no data and no `throughDate`. */
  start: string | null;
  /** Last day counted (`throughDate`, else the last daily load). */
  end: string | null;
  /** Oldest first. */
  weeks: CalendarWeek[];
  months: CalendarMonthLabel[];
  /**
   * Upper edges (inclusive, 1 dp) of levels 1, 2 and 3: the 25th, 50th and 75th
   * percentiles of the active days' load; above the last edge is level 4.
   * Empty when the window has no active day.
   */
  thresholds: number[];
  activeDays: number;
  totalTss: number;
  totalDistanceKm: number;
  totalDurationSec: number;
  /** Highest daily load in the window, 1 dp (0 when none). */
  maxTss: number;
}

export interface CalendarHeatmapOptions {
  /** Columns (Monday-start weeks) ending with the week of `throughDate`. Default 53, clamped to 1..106. */
  weeks?: number;
  /** Last day counted (later loads are ignored). Default: the last daily load. */
  throughDate?: string;
}

/** Any activity at all that day (a run with no load estimate still counts). */
export function isActiveDay(d: DailyLoad): boolean {
  return d.tss > 0 || d.durationSec > 0 || d.distanceM > 0;
}

interface DayTotals {
  tss: number;
  distanceM: number;
  durationSec: number;
}

/** Sum duplicate dates (defensive: the store keeps one row per day). */
function totalsByDate(dailyLoads: DailyLoad[]): Map<string, DayTotals> {
  const out = new Map<string, DayTotals>();
  for (const d of dailyLoads) {
    if (!isActiveDay(d)) continue;
    const date = toDateKey(d.date);
    const t = out.get(date) ?? { tss: 0, distanceM: 0, durationSec: 0 };
    t.tss += d.tss;
    t.distanceM += d.distanceM;
    t.durationSec += d.durationSec;
    out.set(date, t);
  }
  return out;
}

/**
 * Linear-interpolation quantile of an ascending list (the "R-7" / Excel
 * PERCENTILE.INC definition): h = (n - 1) * p, interpolate between the two
 * neighbours. Exported for the Kotlin port's tests.
 */
export function quantileSorted(sorted: number[], p: number): number {
  if (sorted.length === 0) return 0;
  const h = (sorted.length - 1) * p;
  const lo = Math.floor(h);
  const hi = Math.min(lo + 1, sorted.length - 1);
  const a = sorted[lo] as number;
  const b = sorted[hi] as number;
  return a + (h - lo) * (b - a);
}

/** Level of an active day's load against the raw (unrounded) quartile edges. */
function levelOf(tss: number, edges: number[]): CalendarLevel {
  let level = 1;
  for (const e of edges) if (tss > e) level++;
  return level as CalendarLevel;
}

const round1 = (x: number) => Number(x.toFixed(1));

/**
 * The heatmap grid: `weeks` Monday-to-Sunday columns ending with the week of
 * the last day, each day bucketed by load. Days before the first load are
 * plain rest days (level 0); days after the last day are `future`.
 */
export function calendarHeatmap(
  dailyLoads: DailyLoad[],
  options: CalendarHeatmapOptions = {},
): CalendarHeatmap {
  const requested = Math.floor(options.weeks ?? CALENDAR_DEFAULT_WEEKS);
  const weekCount = Math.min(
    CALENDAR_MAX_WEEKS,
    Math.max(1, Number.isFinite(requested) ? requested : CALENDAR_DEFAULT_WEEKS),
  );
  const byDate = totalsByDate(dailyLoads);
  const lastLoad = [...byDate.keys()].sort().at(-1);
  const end = options.throughDate ? toDateKey(options.throughDate) : lastLoad;
  if (!end) {
    return {
      start: null,
      end: null,
      weeks: [],
      months: [],
      thresholds: [],
      activeDays: 0,
      totalTss: 0,
      totalDistanceKm: 0,
      totalDurationSec: 0,
      maxTss: 0,
    };
  }
  const start = addDays(weekStartOf(end), -7 * (weekCount - 1));
  const inWindow = (date: string) => date >= start && date <= end;

  const activeLoads = [...byDate.entries()]
    .filter(([date]) => inWindow(date))
    .map(([, t]) => t.tss)
    .sort((a, b) => a - b);
  const edges =
    activeLoads.length === 0 ? [] : CALENDAR_QUANTILES.map((p) => quantileSorted(activeLoads, p));

  let totalTss = 0;
  let totalDistanceM = 0;
  let totalDurationSec = 0;
  const weeks: CalendarWeek[] = [];
  const months: CalendarMonthLabel[] = [];
  for (let w = 0; w < weekCount; w++) {
    const weekStart = addDays(start, 7 * w);
    const days: CalendarDay[] = [];
    let firstOfMonth: string | null = null;
    for (let i = 0; i < 7; i++) {
      const date = addDays(weekStart, i);
      if (date.endsWith('-01')) firstOfMonth = date.slice(0, 7);
      const future = date > end;
      const t = future ? undefined : byDate.get(date);
      if (t) {
        totalTss += t.tss;
        totalDistanceM += t.distanceM;
        totalDurationSec += t.durationSec;
      }
      days.push({
        date,
        tss: t ? round1(t.tss) : 0,
        distanceKm: t ? round1(t.distanceM / 1000) : 0,
        durationSec: t ? Math.round(t.durationSec) : 0,
        level: t ? levelOf(t.tss, edges) : 0,
        future,
      });
    }
    weeks.push({ weekStart, days });
    if (firstOfMonth) months.push({ weekIndex: w, month: firstOfMonth });
  }

  return {
    start,
    end,
    weeks,
    months,
    thresholds: edges.map(round1),
    activeDays: activeLoads.length,
    totalTss: Math.round(totalTss),
    totalDistanceKm: round1(totalDistanceM / 1000),
    totalDurationSec: Math.round(totalDurationSec),
    maxTss: activeLoads.length === 0 ? 0 : round1(activeLoads[activeLoads.length - 1] as number),
  };
}

/** Current and longest streaks of active days and active (Monday-start) weeks. */
export interface Streaks {
  /** The reference day (YYYY-MM-DD); loads after it are ignored. */
  asOf: string;
  /** There is already an activity on `asOf`. */
  activeToday: boolean;
  /**
   * Consecutive active days ending today, or ending yesterday when today has
   * no activity yet (the streak is still alive until the day is over).
   */
  currentDays: number;
  currentDaysStart: string | null;
  longestDays: number;
  longestDaysStart: string | null;
  longestDaysEnd: string | null;
  /** Consecutive weeks with at least one active day, ending this week (or last week if this one is still empty). */
  currentWeeks: number;
  /** Monday of the streak's first week. */
  currentWeeksStart: string | null;
  longestWeeks: number;
  longestWeeksStart: string | null;
  /** Monday of the streak's last week. */
  longestWeeksEnd: string | null;
  /** Active days up to `asOf`. */
  totalActiveDays: number;
}

interface Run {
  start: string;
  end: string;
  length: number;
}

/** Runs of consecutive keys `step` days apart in an ascending, de-duplicated list. */
function runsOf(sortedKeys: string[], step: number): Run[] {
  const runs: Run[] = [];
  for (const key of sortedKeys) {
    const last = runs[runs.length - 1];
    if (last && daysBetween(last.end, key) === step) {
      last.end = key;
      last.length++;
    } else {
      runs.push({ start: key, end: key, length: 1 });
    }
  }
  return runs;
}

/** The longest run; on a tie the most recent one wins. */
function longest(runs: Run[]): Run | null {
  let best: Run | null = null;
  for (const r of runs) if (!best || r.length >= best.length) best = r;
  return best;
}

/** The run that ends on `key` or on `key - step`, if any. */
function currentRun(runs: Run[], key: string, step: number): Run | null {
  const last = runs[runs.length - 1];
  if (!last) return null;
  return last.end === key || last.end === addDays(key, -step) ? last : null;
}

/**
 * Day and week streaks as of a day. A day breaks the day streak only once it
 * is over with no activity; a week breaks the week streak only once it is over
 * with no active day. Loads after `asOf` are ignored.
 */
export function streaks(dailyLoads: DailyLoad[], asOf: string): Streaks {
  const today = toDateKey(asOf);
  const days = [...totalsByDate(dailyLoads).keys()].filter((d) => d <= today).sort();
  const weeks = [...new Set(days.map(weekStartOf))].sort();
  const dayRuns = runsOf(days, 1);
  const weekRuns = runsOf(weeks, 7);
  const curDays = currentRun(dayRuns, today, 1);
  const curWeeks = currentRun(weekRuns, weekStartOf(today), 7);
  const bestDays = longest(dayRuns);
  const bestWeeks = longest(weekRuns);
  return {
    asOf: today,
    activeToday: days[days.length - 1] === today,
    currentDays: curDays?.length ?? 0,
    currentDaysStart: curDays?.start ?? null,
    longestDays: bestDays?.length ?? 0,
    longestDaysStart: bestDays?.start ?? null,
    longestDaysEnd: bestDays?.end ?? null,
    currentWeeks: curWeeks?.length ?? 0,
    currentWeeksStart: curWeeks?.start ?? null,
    longestWeeks: bestWeeks?.length ?? 0,
    longestWeeksStart: bestWeeks?.start ?? null,
    longestWeeksEnd: bestWeeks?.end ?? null,
    totalActiveDays: days.length,
  };
}

/** The `/calendar` payload every surface renders: the heatmap through `asOf` and the streaks. */
export interface TrainingCalendar {
  asOf: string;
  heatmap: CalendarHeatmap;
  streaks: Streaks;
}

export function trainingCalendar(
  dailyLoads: DailyLoad[],
  asOf: string,
  options: { weeks?: number } = {},
): TrainingCalendar {
  const day = toDateKey(asOf);
  return {
    asOf: day,
    heatmap: calendarHeatmap(dailyLoads, { weeks: options.weeks, throughDate: day }),
    streaks: streaks(dailyLoads, day),
  };
}
