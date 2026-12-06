import type { DailyLoad } from '@stride/schemas';
import { afterEach, describe, expect, it } from 'vitest';
import { DEMO_PROFILE, demoActivity, demoHistory, demoNowIso } from '../src/fixtures';
import {
  CALENDAR_DEFAULT_WEEKS,
  CALENDAR_MAX_WEEKS,
  calendarHeatmap,
  isActiveDay,
  quantileSorted,
  streaks,
  trainingCalendar,
} from '../src/science/calendar';
import { addDays } from '../src/science/dates';
import { toDailyLoads } from '../src/science/pmc';

/** A daily load with only the fields the calendar reads. */
function day(date: string, tss: number, over: Partial<DailyLoad> = {}): DailyLoad {
  return {
    date,
    tss,
    durationSec: tss > 0 ? tss * 60 : 0,
    distanceM: tss > 0 ? tss * 100 : 0,
    method: tss > 0 ? 'rtss' : 'none',
    activityIds: tss > 0 ? [`a-${date}`] : [],
    ...over,
  };
}

/** Consecutive days from `start`, one per load value. */
function series(start: string, loads: number[]): DailyLoad[] {
  return loads.map((tss, i) => day(addDays(start, i), tss));
}

const cells = (h: ReturnType<typeof calendarHeatmap>) => h.weeks.flatMap((w) => w.days);
const cell = (h: ReturnType<typeof calendarHeatmap>, date: string) =>
  cells(h).find((d) => d.date === date);

describe('quantileSorted', () => {
  it('interpolates linearly between neighbours (R-7)', () => {
    expect(quantileSorted([10, 20, 30, 40], 0.25)).toBe(17.5);
    expect(quantileSorted([10, 20, 30, 40], 0.5)).toBe(25);
    expect(quantileSorted([10, 20, 30, 40], 0.75)).toBe(32.5);
    expect(quantileSorted([7], 0.5)).toBe(7);
    expect(quantileSorted([], 0.5)).toBe(0);
    expect(quantileSorted([1, 2, 3], 1)).toBe(3);
  });
});

describe('isActiveDay', () => {
  it('counts any load, time or distance', () => {
    expect(isActiveDay(day('2026-07-01', 0))).toBe(false);
    expect(isActiveDay(day('2026-07-01', 0, { durationSec: 1800 }))).toBe(true);
    expect(isActiveDay(day('2026-07-01', 0, { distanceM: 5000 }))).toBe(true);
    expect(isActiveDay(day('2026-07-01', 40))).toBe(true);
  });
});

describe('calendarHeatmap: grid', () => {
  it('returns weeks x 7 Monday-start cells ending with the week of throughDate', () => {
    // 2026-07-09 is a Thursday; its week starts Monday 2026-07-06.
    const h = calendarHeatmap(series('2026-07-01', [30]), { weeks: 4, throughDate: '2026-07-09' });
    expect(h.weeks).toHaveLength(4);
    expect(h.weeks.every((w) => w.days.length === 7)).toBe(true);
    expect(h.start).toBe('2026-06-15');
    expect(h.end).toBe('2026-07-09');
    expect(h.weeks.map((w) => w.weekStart)).toEqual([
      '2026-06-15',
      '2026-06-22',
      '2026-06-29',
      '2026-07-06',
    ]);
    expect(h.weeks[3]?.days.map((d) => d.date)).toEqual([
      '2026-07-06',
      '2026-07-07',
      '2026-07-08',
      '2026-07-09',
      '2026-07-10',
      '2026-07-11',
      '2026-07-12',
    ]);
    // The rest of the current week is future (blank), not rest days.
    expect(h.weeks[3]?.days.map((d) => d.future)).toEqual([
      false,
      false,
      false,
      false,
      true,
      true,
      true,
    ]);
  });

  it('defaults to 53 weeks ending at the last load and clamps the width', () => {
    const loads = series('2026-07-01', [30, 40]);
    expect(calendarHeatmap(loads).weeks).toHaveLength(CALENDAR_DEFAULT_WEEKS);
    expect(calendarHeatmap(loads).end).toBe('2026-07-02');
    expect(calendarHeatmap(loads, { weeks: 0 }).weeks).toHaveLength(1);
    expect(calendarHeatmap(loads, { weeks: 2.9 }).weeks).toHaveLength(2);
    expect(calendarHeatmap(loads, { weeks: 999 }).weeks).toHaveLength(CALENDAR_MAX_WEEKS);
    expect(calendarHeatmap(loads, { weeks: Number.NaN }).weeks).toHaveLength(
      CALENDAR_DEFAULT_WEEKS,
    );
  });

  it('is empty with no loads and no throughDate', () => {
    const h = calendarHeatmap([]);
    expect(h).toMatchObject({ start: null, end: null, weeks: [], months: [], thresholds: [] });
    expect(h.activeDays).toBe(0);
    expect(h.maxTss).toBe(0);
  });

  it('with no loads but a throughDate draws an all-rest grid', () => {
    const h = calendarHeatmap([], { weeks: 2, throughDate: '2026-07-09' });
    expect(cells(h).every((d) => d.level === 0 && d.tss === 0)).toBe(true);
    expect(h.thresholds).toEqual([]);
  });

  it('ignores loads after throughDate and before the window', () => {
    const loads = [day('2026-01-01', 99), day('2026-07-08', 30), day('2026-07-10', 80)];
    const h = calendarHeatmap(loads, { weeks: 2, throughDate: '2026-07-09' });
    expect(h.activeDays).toBe(1);
    expect(h.totalTss).toBe(30);
    expect(cell(h, '2026-07-10')).toMatchObject({ tss: 0, level: 0, future: true });
  });

  it('labels the column holding the 1st of each month', () => {
    const h = calendarHeatmap([], { weeks: 9, throughDate: '2026-07-09' });
    // Window starts Monday 2026-05-11; June 1st is a Monday, July 1st a Wednesday.
    expect(h.months).toEqual([
      { weekIndex: 3, month: '2026-06' },
      { weekIndex: 7, month: '2026-07' },
    ]);
  });

  it('sums totals and rounds the cell values', () => {
    const loads = [
      day('2026-07-06', 33.333, { distanceM: 8049, durationSec: 2700.4 }),
      day('2026-07-07', 0, { distanceM: 3000, durationSec: 1200 }),
    ];
    const h = calendarHeatmap(loads, { weeks: 1, throughDate: '2026-07-09' });
    expect(cell(h, '2026-07-06')).toMatchObject({
      tss: 33.3,
      distanceKm: 8,
      durationSec: 2700,
    });
    expect(h).toMatchObject({
      activeDays: 2,
      totalTss: 33,
      totalDistanceKm: 11,
      totalDurationSec: 3900,
    });
  });
});

describe('calendarHeatmap: load buckets', () => {
  it('splits active days into quartile levels with inclusive upper edges', () => {
    const h = calendarHeatmap(series('2026-07-06', [10, 20, 30, 40]), {
      weeks: 1,
      throughDate: '2026-07-12',
    });
    expect(h.thresholds).toEqual([17.5, 25, 32.5]);
    expect(h.weeks[0]?.days.slice(0, 4).map((d) => d.level)).toEqual([1, 2, 3, 4]);
    expect(h.maxTss).toBe(40);
  });

  it('a load exactly on an edge stays in the lower level', () => {
    // [10, 20, 30]: edges 15, 20, 25 -> 20 sits on the 2nd edge (level 2, not 3).
    const h = calendarHeatmap(series('2026-07-06', [10, 20, 30]), {
      weeks: 1,
      throughDate: '2026-07-12',
    });
    expect(h.thresholds).toEqual([15, 20, 25]);
    expect(h.weeks[0]?.days.slice(0, 3).map((d) => d.level)).toEqual([1, 2, 4]);
  });

  it('rest days are level 0; equal loads all share level 1', () => {
    const h = calendarHeatmap(series('2026-07-06', [50, 0, 50, 50]), {
      weeks: 1,
      throughDate: '2026-07-12',
    });
    expect(h.weeks[0]?.days.slice(0, 4).map((d) => d.level)).toEqual([1, 0, 1, 1]);
    expect(h.activeDays).toBe(3);
  });

  it('an activity without a load estimate still shows (level 1)', () => {
    const loads = [
      day('2026-07-06', 0, { durationSec: 1800, method: 'none' }),
      ...series('2026-07-07', [20, 40, 60]),
    ];
    const h = calendarHeatmap(loads, { weeks: 1, throughDate: '2026-07-12' });
    expect(cell(h, '2026-07-06')?.level).toBe(1);
    expect(cell(h, '2026-07-09')?.level).toBe(4);
  });

  it('a single active day is level 1 and every edge equals its load', () => {
    const h = calendarHeatmap([day('2026-07-08', 42)], { weeks: 1, throughDate: '2026-07-09' });
    expect(h.thresholds).toEqual([42, 42, 42]);
    expect(cell(h, '2026-07-08')?.level).toBe(1);
  });

  it('classifies on raw loads, not the rounded edges shown in the legend', () => {
    // Raw edges are 10.025, 10.05, 10.075 (shown as 10, 10.1, 10.1).
    const h = calendarHeatmap(series('2026-07-06', [10, 10.04, 10.06, 10.1]), {
      weeks: 1,
      throughDate: '2026-07-12',
    });
    expect(h.weeks[0]?.days.slice(0, 4).map((d) => d.level)).toEqual([1, 2, 3, 4]);
  });

  it('sums duplicate rows for one day and accepts unsorted input', () => {
    const loads = [day('2026-07-08', 20), day('2026-07-06', 10), day('2026-07-08', 15)];
    const h = calendarHeatmap(loads, { weeks: 1, throughDate: '2026-07-09' });
    expect(cell(h, '2026-07-08')?.tss).toBe(35);
    expect(h.activeDays).toBe(2);
  });
});

describe('calendarHeatmap + streaks: DST and time zones', () => {
  const originalTz = process.env.TZ;
  afterEach(() => {
    if (originalTz === undefined) delete process.env.TZ;
    else process.env.TZ = originalTz;
  });

  it('crosses the US and EU spring-forward and fall-back days without gaps or doubles', () => {
    for (const [from, to] of [
      ['2026-03-02', '2026-04-05'], // US 03-08, EU 03-29 (spring forward)
      ['2026-10-19', '2026-11-08'], // EU 10-25, US 11-01 (fall back)
    ] as const) {
      const h = calendarHeatmap([], { weeks: 6, throughDate: to });
      const dates = cells(h).map((d) => d.date);
      for (let i = 1; i < dates.length; i++) {
        expect(addDays(dates[i - 1] as string, 1)).toBe(dates[i]);
      }
      expect(dates).toContain(from);
    }
  });

  it('keeps a streak unbroken across a DST change', () => {
    const spring = series('2026-03-05', [30, 30, 30, 30, 30, 30, 30]); // through 03-11
    expect(streaks(spring, '2026-03-11').currentDays).toBe(7);
    const fallBack = series('2026-10-23', [30, 30, 30, 30, 30]); // through 10-27
    expect(streaks(fallBack, '2026-10-27').currentDays).toBe(5);
  });

  it('gives identical results whatever the host time zone', () => {
    const loads = toDailyLoads([...demoHistory(), demoActivity()], DEMO_PROFILE);
    const run = () => JSON.stringify(trainingCalendar(loads, demoNowIso(), { weeks: 20 }));
    process.env.TZ = 'UTC';
    const utc = run();
    for (const tz of ['America/New_York', 'Pacific/Auckland', 'Asia/Kolkata']) {
      process.env.TZ = tz;
      expect(run()).toBe(utc);
    }
  });

  it('uses the calendar day of an ISO asOf/throughDate, ignoring its offset', () => {
    const loads = [day('2026-07-09', 30)];
    expect(streaks(loads, '2026-07-09T23:30:00-07:00').activeToday).toBe(true);
    expect(calendarHeatmap(loads, { weeks: 1, throughDate: '2026-07-09T23:30:00-07:00' }).end).toBe(
      '2026-07-09',
    );
  });
});

describe('streaks', () => {
  it('is all zeros with no activity', () => {
    expect(streaks([], '2026-07-09')).toEqual({
      asOf: '2026-07-09',
      activeToday: false,
      currentDays: 0,
      currentDaysStart: null,
      longestDays: 0,
      longestDaysStart: null,
      longestDaysEnd: null,
      currentWeeks: 0,
      currentWeeksStart: null,
      longestWeeks: 0,
      longestWeeksStart: null,
      longestWeeksEnd: null,
      totalActiveDays: 0,
    });
  });

  it('counts consecutive days ending today', () => {
    const s = streaks(series('2026-07-06', [10, 10, 10, 10]), '2026-07-09');
    expect(s).toMatchObject({
      activeToday: true,
      currentDays: 4,
      currentDaysStart: '2026-07-06',
      longestDays: 4,
      longestDaysStart: '2026-07-06',
      longestDaysEnd: '2026-07-09',
      totalActiveDays: 4,
    });
  });

  it('today without a run yet does not break the streak; a missed full day does', () => {
    const loads = series('2026-07-05', [10, 10, 10, 10]); // 07-05..07-08
    expect(streaks(loads, '2026-07-09')).toMatchObject({ activeToday: false, currentDays: 4 });
    expect(streaks(loads, '2026-07-10')).toMatchObject({ currentDays: 0, longestDays: 4 });
  });

  it('a rest day breaks the day streak; the longest run is kept', () => {
    const loads = series('2026-06-20', [10, 10, 10, 10, 10, 0, 10, 10]); // rest on 06-25
    expect(streaks(loads, '2026-06-27')).toMatchObject({
      currentDays: 2,
      currentDaysStart: '2026-06-26',
      longestDays: 5,
      longestDaysStart: '2026-06-20',
      longestDaysEnd: '2026-06-24',
      totalActiveDays: 7,
    });
  });

  it('on a tie the most recent longest run wins', () => {
    const loads = series('2026-06-01', [10, 10, 0, 10, 10]);
    expect(streaks(loads, '2026-06-20')).toMatchObject({
      currentDays: 0,
      longestDays: 2,
      longestDaysStart: '2026-06-04',
    });
  });

  it('ignores loads after asOf', () => {
    const loads = series('2026-07-08', [10, 10, 10, 10]);
    expect(streaks(loads, '2026-07-09')).toMatchObject({ currentDays: 2, totalActiveDays: 2 });
  });

  it('counts Monday-start weeks with at least one active day', () => {
    // Sundays 05-31, 06-07, 06-14, then Monday 06-15 (the week of 06-21).
    const loads = ['2026-05-31', '2026-06-07', '2026-06-14', '2026-06-15'].map((d) => day(d, 20));
    expect(streaks(loads, '2026-06-21')).toMatchObject({
      currentWeeks: 4,
      currentWeeksStart: '2026-05-25',
      longestWeeks: 4,
      longestWeeksStart: '2026-05-25',
      longestWeeksEnd: '2026-06-15',
      currentDays: 0,
      longestDays: 2,
    });
  });

  it('an empty current week keeps the week streak until it ends; an empty full week breaks it', () => {
    const loads = ['2026-06-01', '2026-06-08'].map((d) => day(d, 20));
    // Mid-week 06-17 (week of 06-15): last week was active, so the streak is alive.
    expect(streaks(loads, '2026-06-17').currentWeeks).toBe(2);
    // 06-22: the whole week of 06-15 passed without a run.
    expect(streaks(loads, '2026-06-22')).toMatchObject({ currentWeeks: 0, longestWeeks: 2 });
  });

  it('a week streak survives the new year', () => {
    const loads = ['2026-12-21', '2026-12-28', '2027-01-04'].map((d) => day(d, 20));
    expect(streaks(loads, '2027-01-06')).toMatchObject({ currentWeeks: 3, currentDays: 0 });
  });
});

describe('trainingCalendar (demo)', () => {
  it('builds the heatmap through asOf and the streaks from the demo history', () => {
    const loads = toDailyLoads([...demoHistory(), demoActivity()], DEMO_PROFILE);
    const cal = trainingCalendar(loads, demoNowIso());
    expect(cal.asOf).toBe(demoNowIso().slice(0, 10));
    expect(cal.heatmap.end).toBe(cal.asOf);
    expect(cal.heatmap.weeks).toHaveLength(CALENDAR_DEFAULT_WEEKS);
    expect(cal.heatmap.activeDays).toBe(cal.streaks.totalActiveDays);
    expect(cal.heatmap.thresholds).toHaveLength(3);
    const levels = new Set(cells(cal.heatmap).map((d) => d.level));
    expect([...levels].sort()).toEqual([0, 1, 2, 3, 4]);
    expect(cal.streaks.longestWeeks).toBeGreaterThanOrEqual(6);
    expect(trainingCalendar(loads, demoNowIso(), { weeks: 12 }).heatmap.weeks).toHaveLength(12);
  });
});
