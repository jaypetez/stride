import type { DailyLoad } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { DEMO_PROFILE, demoActivity } from '../src/fixtures';
import {
  classifyForm,
  computeActivityMetrics,
  computeHrZones,
  computeZones,
  EASY_TARGET_PCT,
  FORM_BANDS,
  hrZoneBreakdown,
  weeklyVolume,
  weekStartOf,
} from '../src/science/index';

const load = (date: string, distanceM: number, durationSec: number, tss = 0): DailyLoad => ({
  date,
  tss,
  durationSec,
  distanceM,
  method: 'rtss',
  activityIds: [],
});

describe('form bands (RACE-003)', () => {
  it('covers the whole TSB line with no gaps or overlaps', () => {
    for (let tsb = -60; tsb <= 60; tsb += 0.5) {
      const matches = FORM_BANDS.filter(
        (b) => (b.min === null || tsb >= b.min) && (b.max === null || tsb < b.max),
      );
      expect(matches, `tsb ${tsb}`).toHaveLength(1);
    }
  });

  it('classifies form at and around each edge', () => {
    expect(classifyForm(12).key).toBe('fresh');
    expect(classifyForm(5).key).toBe('fresh');
    expect(classifyForm(4.9).key).toBe('neutral');
    expect(classifyForm(-10).key).toBe('neutral');
    expect(classifyForm(-10.1).key).toBe('optimal');
    expect(classifyForm(-30).key).toBe('optimal');
    expect(classifyForm(-30.1).key).toBe('overreaching');
  });
});

describe('weekStartOf', () => {
  it('returns the Monday on or before the day', () => {
    expect(weekStartOf('2026-07-06')).toBe('2026-07-06'); // Monday
    expect(weekStartOf('2026-07-08')).toBe('2026-07-06'); // Wednesday
    expect(weekStartOf('2026-07-12')).toBe('2026-07-06'); // Sunday
    expect(weekStartOf('2026-07-13T09:00:00Z')).toBe('2026-07-13');
  });
});

describe('weeklyVolume (RACE-003)', () => {
  const loads = [
    load('2026-06-22', 5000, 1800, 40), // week of Jun 22
    load('2026-06-24', 8000, 2700, 60),
    load('2026-07-06', 10000, 3300, 70), // week of Jul 6 (Jun 29 week is empty)
    load('2026-07-12', 21100, 7200, 150),
  ];

  it('sums distance, time and load per Monday-start week, filling empty weeks', () => {
    expect(weeklyVolume(loads, { weeks: 3 })).toEqual([
      { weekStart: '2026-06-22', distanceKm: 13, durationSec: 4500, tss: 100 },
      { weekStart: '2026-06-29', distanceKm: 0, durationSec: 0, tss: 0 },
      { weekStart: '2026-07-06', distanceKm: 31.1, durationSec: 10500, tss: 220 },
    ]);
  });

  it('drops loads before the window and after throughDate', () => {
    const out = weeklyVolume(loads, { weeks: 1, throughDate: '2026-07-08' });
    expect(out).toEqual([{ weekStart: '2026-07-06', distanceKm: 10, durationSec: 3300, tss: 70 }]);
  });

  it('never starts before the week of the first load', () => {
    const out = weeklyVolume(loads);
    expect(out.map((w) => w.weekStart)).toEqual(['2026-06-22', '2026-06-29', '2026-07-06']);
  });

  it('caps a long history at `weeks` (default 12), ending with the last load', () => {
    const long = [load('2025-01-06', 5000, 1800), ...loads];
    const out = weeklyVolume(long);
    expect(out).toHaveLength(12);
    expect(out.at(-1)?.weekStart).toBe('2026-07-06');
    expect(weeklyVolume(long, { weeks: 52 })).toHaveLength(52);
  });

  it('extends to throughDate with zero weeks after the last load', () => {
    const out = weeklyVolume(loads, { throughDate: '2026-07-21' });
    expect(out.at(-1)).toEqual({ weekStart: '2026-07-20', distanceKm: 0, durationSec: 0, tss: 0 });
  });

  it('returns nothing without loads', () => {
    expect(weeklyVolume([])).toEqual([]);
    expect(weeklyVolume([], { weeks: 2, throughDate: '2026-07-08' })).toHaveLength(2);
  });
});

describe('hrZoneBreakdown (RACE-003)', () => {
  const zones = computeHrZones(170, 190);

  it('labels each zone and computes shares and the 80/20 split', () => {
    const out = hrZoneBreakdown(
      { hrZoneSeconds: { '1': 600, '2': 2400, '3': 450, '4': 300, '5': 250 } },
      zones,
    );
    expect(out).not.toBeNull();
    expect(out?.totalSec).toBe(4000);
    expect(out?.zones.map((z) => [z.zone, z.name, z.pct])).toEqual([
      [1, 'Recovery', 15],
      [2, 'Aerobic', 60],
      [3, 'Tempo', 11.3],
      [4, 'Threshold', 7.5],
      [5, 'VO2max', 6.3],
    ]);
    expect(out?.zones[1]).toMatchObject({ minBpm: 145, maxBpm: 153 });
    expect(out?.easyPct).toBe(75);
    expect(out?.hardPct).toBe(25);
    expect(out?.targetEasyPct).toBe(EASY_TARGET_PCT);
    expect(out?.meetsTarget).toBe(false);
  });

  it('meets the target at exactly 80% easy', () => {
    const out = hrZoneBreakdown({ hrZoneSeconds: { '1': 0, '2': 800, '3': 200 } }, zones);
    expect(out?.easyPct).toBe(80);
    expect(out?.meetsTarget).toBe(true);
    expect(out?.zones.find((z) => z.zone === 5)?.seconds).toBe(0);
  });

  it('returns null without HR-zone data', () => {
    expect(hrZoneBreakdown({}, zones)).toBeNull();
    expect(hrZoneBreakdown({ hrZoneSeconds: { '1': 0 } }, zones)).toBeNull();
    expect(hrZoneBreakdown({ hrZoneSeconds: { '1': 60 } }, [])).toBeNull();
  });

  it('works on the demo activity metrics end to end', () => {
    const metrics = computeActivityMetrics(demoActivity(), DEMO_PROFILE);
    const out = hrZoneBreakdown(metrics, computeZones(DEMO_PROFILE).hr);
    expect(out).not.toBeNull();
    expect(out?.zones).toHaveLength(5);
    expect((out?.easyPct ?? 0) + (out?.hardPct ?? 0)).toBeCloseTo(100, 0);
  });
});
