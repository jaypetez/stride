/**
 * Series the Progress charts draw beside the raw ones (revamp, RVP-014/042):
 * the 7-day average of a noisy daily series, and each week's load split into
 * running and other sports. They describe stored numbers and feed no status,
 * plan or limit.
 */
import { addDays, toDateKey } from '../science/dates';
import type { LoadSeries } from '../science/load-series';
import { mean } from '../science/util';
import { METRIC_WEEK_DAYS } from './catalogue';
import type { MetricSeriesPoint } from './tiles';

/** Days averaged by the trend line: the same window the resting-HR and HRV statuses use. */
export const METRIC_TREND_DAYS = 7;
/** Values the window needs; fewer say nothing about a trend. Engineering default. */
export const METRIC_TREND_MIN_VALUES = 3;

/**
 * The trailing {@link METRIC_TREND_DAYS}-day mean at every point of a daily
 * series, 2 dp. Days without a value are skipped, not read as zero; null where
 * the window holds fewer than {@link METRIC_TREND_MIN_VALUES} values.
 */
export function metricTrend(series: readonly MetricSeriesPoint[]): MetricSeriesPoint[] {
  return series.map(({ date }) => {
    const from = addDays(date, -(METRIC_TREND_DAYS - 1));
    const values = series.flatMap((p) =>
      p.value !== null && p.date >= from && p.date <= date ? [p.value] : [],
    );
    const value = values.length < METRIC_TREND_MIN_VALUES ? null : Number(mean(values).toFixed(2));
    return { date, value };
  });
}

/** The load of the 7 days `from`..`to`: `total` is `running` plus `other`. */
export interface WeekLoadSplit {
  from: string;
  to: string;
  total: number;
  running: number;
  other: number;
}

/**
 * Up to `weeks` 7-day windows ending on `asOf`, oldest first, so the last one is
 * never a part week (as the weekly-volume tile). Windows before the first load
 * are left out; empty without any load.
 */
export function weeklyLoadSplit(series: LoadSeries, asOf: string, weeks: number): WeekLoadSplit[] {
  const day = toDateKey(asOf);
  const first = series.total.find((l) => l.date <= day)?.date;
  if (first === undefined) return [];
  const sum = (rows: LoadSeries['total'], from: string, to: string): number =>
    Number(rows.reduce((s, l) => s + (l.date >= from && l.date <= to ? l.tss : 0), 0).toFixed(1));
  const out: WeekLoadSplit[] = [];
  for (let i = weeks - 1; i >= 0; i--) {
    const to = addDays(day, -i * METRIC_WEEK_DAYS);
    if (to < first) continue;
    const from = addDays(to, -(METRIC_WEEK_DAYS - 1));
    const total = sum(series.total, from, to);
    const running = sum(series.running, from, to);
    out.push({ from, to, total, running, other: Number((total - running).toFixed(1)) });
  }
  return out;
}
