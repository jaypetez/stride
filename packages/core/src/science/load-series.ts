/**
 * Two load series side by side: total load (every sport) and running load
 * (runs only). Total load drives fatigue and readiness; running load drives the
 * limits on running, because legs adapt to running by running. No sport is
 * converted into another (docs/science/daniels.md#load-series).
 */
import type { Activity, AcwrPoint, AthleteProfile, DailyLoad, SportType } from '@stride/schemas';
import { buildAcwrSeries } from './acwr';
import { addDays, toDateKey } from './dates';
import {
  type ActivityDayLoad,
  buildPmcSeries,
  otherDistance,
  RUNNING_SPORTS,
  strongerLoadMethod,
  toActivityLoads,
} from './pmc';

/** The sports whose load counts as running load. */
export const RUNNING_LOAD_SPORTS: ReadonlySet<SportType> = RUNNING_SPORTS;

/**
 * The training days that count as running: all of `dailyLoads` but those whose stored activities are all other sports.
 * A day whose activities are no longer stored stays a running day, so no break is made up.
 *
 * Limit: Strava activities leave the store after 7 days, and the daily loads that stay do not say which sport they were.
 * So on web and the CLI a day with only rides counts as a run again after a week, and a longer break from running then
 * looks shorter. The mobile apps keep the activities and do not have this limit.
 */
export function runningDays(
  dailyLoads: readonly DailyLoad[],
  activities: readonly Activity[],
): DailyLoad[] {
  const ran = new Map<string, boolean>();
  for (const a of activities) {
    const day = toDateKey(a.startDateLocal ?? a.startDate);
    ran.set(day, ran.get(day) === true || RUNNING_LOAD_SPORTS.has(a.sportType));
  }
  return dailyLoads.filter((d) => ran.get(toDateKey(d.date)) !== false);
}

export const TOTAL_LOAD_TEXT =
  'Total load counts every activity: runs, rides, swims, walks and gym work. It shows how tired training has made you.';
export const RUNNING_LOAD_TEXT =
  'Running load counts only your runs. Your running limits use it, because a bike ride does not prepare your legs for more running.';

/** One activity's stored load with its sport. */
export interface SportLoad extends ActivityDayLoad {
  sportType: SportType;
}

export interface LoadSeries {
  /** Every sport: fatigue, form, readiness. */
  total: DailyLoad[];
  /** Runs only: the running ramp, the running load ratio. */
  running: DailyLoad[];
}

function sumByDay(rows: readonly SportLoad[]): DailyLoad[] {
  const byDate = new Map<string, DailyLoad>();
  for (const r of rows) {
    const day = byDate.get(r.date);
    if (day) {
      day.tss += r.tss;
      day.durationSec += r.durationSec;
      day.distanceM += r.distanceM;
      Object.assign(day, otherDistance(day.otherDistanceM, r.otherDistanceM));
      day.activityIds.push(r.id);
      day.method = strongerLoadMethod(day.method, r.method);
    } else {
      byDate.set(r.date, {
        date: r.date,
        tss: r.tss,
        durationSec: r.durationSec,
        distanceM: r.distanceM,
        method: r.method,
        activityIds: [r.id],
        ...otherDistance(r.otherDistanceM),
      });
    }
  }
  return [...byDate.values()].sort((a, b) => a.date.localeCompare(b.date));
}

/** Both series from loads that are already computed. */
export function splitLoads(rows: readonly SportLoad[]): LoadSeries {
  return {
    total: sumByDay(rows),
    running: sumByDay(rows.filter((r) => RUNNING_LOAD_SPORTS.has(r.sportType))),
  };
}

/** Both series from activities; `total` equals `toDailyLoads`. */
export function buildLoadSeries(activities: Activity[], profile: AthleteProfile): LoadSeries {
  const loads = toActivityLoads(activities, profile);
  return splitLoads(
    loads.map((l, i) => ({ ...l, sportType: (activities[i] as Activity).sportType })),
  );
}

export interface LoadOverview {
  asOf: string;
  /** Load of the 7 days ending `asOf`. */
  total7: number;
  running7: number;
  other7: number;
  /** Fatigue (7-day) and form, from total load. */
  fatigue: number | null;
  form: number | null;
  /** Running fitness and fatigue (42 and 7 days), and the running load ratio: the running limits' inputs. */
  runningFitness: number | null;
  runningFatigue: number | null;
  runningRatio: AcwrPoint | null;
  sentence: string;
}

/** What the two series say as of `asOf`. */
export function loadOverview(series: LoadSeries, asOf: string): LoadOverview {
  const day = toDateKey(asOf);
  const from = addDays(day, -6);
  const last7 = (rows: DailyLoad[]) =>
    rows.filter((r) => r.date >= from && r.date <= day).reduce((a, r) => a + r.tss, 0);
  const upTo = (rows: DailyLoad[]) => rows.filter((r) => r.date <= day);
  const total = buildPmcSeries(upTo(series.total), { throughDate: day }).at(-1);
  const running = buildPmcSeries(upTo(series.running), { throughDate: day }).at(-1);
  const total7 = Number(last7(series.total).toFixed(1));
  const running7 = Number(last7(series.running).toFixed(1));
  const other7 = Number((total7 - running7).toFixed(1));
  return {
    asOf: day,
    total7,
    running7,
    other7,
    fatigue: total?.atl ?? null,
    form: total?.tsb ?? null,
    runningFitness: running?.ctl ?? null,
    runningFatigue: running?.atl ?? null,
    runningRatio: buildAcwrSeries(upTo(series.running), { throughDate: day }).at(-1) ?? null,
    sentence:
      total7 <= 0
        ? 'No training load in the last 7 days.'
        : other7 <= 0
          ? `All of your last 7 days' load of ${total7.toFixed(0)} came from running.`
          : `Your last 7 days add up to ${total7.toFixed(0)} load: ${running7.toFixed(0)} from running and ${other7.toFixed(0)} from other sports.`,
  };
}
