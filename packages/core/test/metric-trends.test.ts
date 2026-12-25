import type { DailyLoad } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { metricTrend, weeklyLoadSplit } from '../src/metrics';
import { addDays } from '../src/science/dates';

const points = (values: Array<number | null>) =>
  values.map((value, i) => ({ date: addDays('2026-06-01', i), value }));
const load = (date: string, tss: number): DailyLoad => ({
  date,
  tss,
  durationSec: 3600,
  distanceM: 10000,
  method: 'rtss',
  activityIds: [],
});

describe('metricTrend', () => {
  it('averages the last 7 days and needs 3 values', () => {
    const trend = metricTrend(points([1, 2, 3, 4, 5, 6, 7, 8])).map((p) => p.value);
    expect(trend).toEqual([null, null, 2, 2.5, 3, 3.5, 4, 5]);
  });

  it('skips days without a value instead of reading them as zero', () => {
    const trend = metricTrend(points([50, null, 52, null, 54, null, null, null, null, null]));
    expect(trend.map((p) => p.value)).toEqual([
      null,
      null,
      null,
      null,
      52,
      52,
      52,
      null,
      null,
      null,
    ]);
  });

  it('smooths a hard/easy saw-tooth to a near-flat line', () => {
    const trend = metricTrend(points(Array.from({ length: 28 }, (_, i) => (i % 2 ? 10 : -10))));
    expect(trend.slice(6).every((p) => Math.abs(p.value as number) < 1.5)).toBe(true);
  });

  it('has a point for every day, none without data', () => {
    expect(metricTrend([])).toEqual([]);
    expect(metricTrend(points([null, null, null])).every((p) => p.value === null)).toBe(true);
  });
});

describe('weeklyLoadSplit', () => {
  const total = [load('2026-06-01', 40), load('2026-06-09', 60), load('2026-06-14', 80.25)];
  const running = [load('2026-06-01', 40), load('2026-06-14', 50)];

  it('splits the 7-day windows ending on asOf', () => {
    expect(weeklyLoadSplit({ total, running }, '2026-06-14', 8)).toEqual([
      { from: '2026-06-01', to: '2026-06-07', total: 40, running: 40, other: 0 },
      { from: '2026-06-08', to: '2026-06-14', total: 140.3, running: 50, other: 90.3 },
    ]);
  });

  it('keeps a week without training as zero and ignores later days', () => {
    const weeks = weeklyLoadSplit({ total, running }, '2026-07-05T08:00:00Z', 3);
    expect(weeks.map((w) => w.total)).toEqual([0, 0, 0]);
    expect(weeklyLoadSplit({ total, running }, '2026-05-01', 4)).toEqual([]);
    expect(weeklyLoadSplit({ total: [], running: [] }, '2026-06-14', 4)).toEqual([]);
  });
});
