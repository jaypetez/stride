import type { Activity, PersonalBestEffort } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { demoPersonalRecords } from '../src/fixtures';
import {
  activitySegmentEfforts,
  bestEfforts,
  buildPersonalRecords,
  formatEffortTime,
  NEW_PR_WINDOW_DAYS,
  newPersonalRecords,
  PR_DISTANCES,
  personalRecordsFrom,
  raceEfforts,
} from '../src/science/best-efforts';

/** 1 Hz streams from a per-second speed profile (m/s). */
function streamsFrom(speeds: number[]): { time: number[]; distance: number[] } {
  const time = [0];
  const distance = [0];
  for (let s = 0; s < speeds.length; s++) {
    time.push(s + 1);
    distance.push(distance[s] + speeds[s]);
  }
  return { time, distance };
}

/** O(n²) reference: every start/end on a sample, with edge interpolation. */
function bruteForce(time: number[], distance: number[], target: number): number {
  const at = (x: number) => {
    for (let k = 0; k < distance.length - 1; k++) {
      if (distance[k + 1] >= x) {
        const span = distance[k + 1] - distance[k];
        return span <= 0
          ? time[k + 1]
          : time[k] + ((time[k + 1] - time[k]) * (x - distance[k])) / span;
      }
    }
    return Number.POSITIVE_INFINITY;
  };
  let best = Number.POSITIVE_INFINITY;
  for (let j = 0; j < distance.length; j++) {
    if (distance[j] - target >= distance[0])
      best = Math.min(best, time[j] - at(distance[j] - target));
    if (distance[j] + target <= distance[distance.length - 1])
      best = Math.min(best, at(distance[j] + target) - time[j]);
  }
  return best;
}

describe('bestEfforts — fastest contiguous segment (two-pointer)', () => {
  it('finds the constant-pace time exactly', () => {
    const s = streamsFrom(Array(600).fill(4)); // 2400 m at 4 m/s
    const [e400, e1k] = bestEfforts(s, [400, 1000]);
    expect(e400).toEqual({ meters: 400, timeSec: 100, startOffsetSec: 0 });
    expect(e1k.timeSec).toBe(250);
  });

  it('locates a fast surge in the middle of an easy run', () => {
    // 300 s easy (3 m/s), 100 s fast (5 m/s), 300 s easy.
    const speeds = [...Array(300).fill(3), ...Array(100).fill(5), ...Array(300).fill(3)];
    const [e] = bestEfforts(streamsFrom(speeds), [400]);
    expect(e.timeSec).toBe(80);
    expect(e.startOffsetSec).toBeGreaterThanOrEqual(300);
    expect(e.startOffsetSec).toBeLessThanOrEqual(320);
  });

  it('interpolates when a segment edge falls between samples', () => {
    // 10 s at 3 m/s, then 3.5 m/s: the best 50 m is all fast = 14.2857 s,
    // which needs an interpolated edge (50 / 3.5 is not a whole sample).
    const speeds = [...Array(10).fill(3), ...Array(20).fill(3.5)];
    const [e] = bestEfforts(streamsFrom(speeds), [50]);
    expect(e.timeSec).toBeCloseTo(50 / 3.5, 2);
  });

  it('matches an O(n²) brute force on irregular synthetic streams', () => {
    // Deterministic pseudo-random speeds and 1-3 s sample gaps.
    let seed = 7;
    const rnd = () => {
      seed = (seed * 1103515245 + 12345) % 2 ** 31;
      return seed / 2 ** 31;
    };
    const time = [0];
    const distance = [0];
    for (let k = 1; k < 900; k++) {
      const dt = 1 + Math.floor(rnd() * 3);
      time.push(time[k - 1] + dt);
      distance.push(distance[k - 1] + dt * (2.5 + rnd() * 2.5));
    }
    for (const target of [400, 1000, 1609.344]) {
      const [e] = bestEfforts({ time, distance }, [target]);
      expect(e.timeSec).toBeCloseTo(bruteForce(time, distance, target), 1);
    }
  });

  it('omits distances longer than the activity and invalid targets', () => {
    const s = streamsFrom(Array(100).fill(3)); // 300 m
    expect(bestEfforts(s, [400, 0, -5, Number.NaN])).toEqual([]);
    expect(bestEfforts({ time: [0], distance: [0] }, [1])).toEqual([]);
    expect(bestEfforts({}, [400])).toEqual([]);
  });

  it('clamps GPS distance glitches and drops non-advancing samples', () => {
    // A backwards distance blip and a duplicated timestamp must not create a
    // "negative" or instant segment.
    const time = [0, 10, 20, 20, 30, 40, Number.NaN, 50];
    const distance = [0, 40, 30, 999, 120, 160, 170, 200];
    const [e] = bestEfforts({ time, distance }, [100]);
    expect(e.timeSec).toBeGreaterThan(0);
    // Clamped: 0,40,40,120,160,200 at t=0,10,20,30,40,50 -> best 100 m is 120->? = 12.5 s.
    expect(e.timeSec).toBeCloseTo(
      bruteForce([0, 10, 20, 30, 40, 50], [0, 40, 40, 120, 160, 200], 100),
      2,
    );
  });

  it('handles zero-length spans (standing still)', () => {
    const time = [0, 10, 20, 30, 40];
    const distance = [0, 50, 50, 50, 100];
    const [e] = bestEfforts({ time, distance }, [100]);
    expect(e.timeSec).toBe(40);
  });
});

const run = (o: Partial<Activity> = {}): Activity => ({
  id: 'a1',
  source: 'strava',
  sportType: 'run',
  name: 'Run',
  startDate: '2026-07-01T07:00:00Z',
  startDateLocal: '2026-07-01T09:00:00',
  distance: 2400,
  movingTime: 600,
  elapsedTime: 600,
  totalElevationGain: 0,
  hasHeartrate: false,
  trainer: false,
  manual: false,
  streams: streamsFrom(Array(600).fill(4)),
  ...o,
});

describe('activitySegmentEfforts', () => {
  it('maps a streamed run to the tracked distances it covers', () => {
    const efforts = activitySegmentEfforts(run());
    expect(efforts.map((e) => e.distance)).toEqual(['400m', '1k', '1mi']);
    expect(efforts[0]).toMatchObject({
      method: 'segment',
      activityId: 'a1',
      date: '2026-07-01',
      timeSec: 100,
      startOffsetSec: 0,
    });
  });

  it('skips untrusted pace, non-runs and runs without streams', () => {
    expect(activitySegmentEfforts(run({ sportType: 'treadmill_run' }))).toEqual([]);
    expect(activitySegmentEfforts(run({ trainer: true }))).toEqual([]);
    expect(activitySegmentEfforts(run({ manual: true }))).toEqual([]);
    expect(activitySegmentEfforts(run({ sportType: 'walk' }))).toEqual([]);
    expect(activitySegmentEfforts(run({ streams: undefined }))).toEqual([]);
    expect(activitySegmentEfforts(run({ streams: { time: [0, 1] } }))).toEqual([]);
  });

  it('uses the UTC start when there is no local start', () => {
    const [e] = activitySegmentEfforts(run({ startDateLocal: undefined }));
    expect(e.date).toBe('2026-07-01');
  });
});

const race = (o: Partial<Parameters<typeof raceEfforts>[0][number]> = {}) => ({
  activityId: 'r1',
  name: 'City 5k',
  date: '2026-06-13',
  startDate: '2026-06-13T08:00:00Z',
  distance: 5030,
  movingTime: 1230,
  elapsedTime: 1235,
  isRace: true,
  sportType: 'run' as const,
  vdot: 48,
  ...o,
});

describe('raceEfforts — whole-activity race times', () => {
  it('counts a race within 2% of a standard distance at its elapsed time', () => {
    expect(raceEfforts([race()])).toEqual([
      expect.objectContaining({ distance: '5k', meters: 5000, timeSec: 1235, method: 'race' }),
    ]);
    // A GPS-short certified course still counts.
    expect(raceEfforts([race({ distance: 4920 })])[0].distance).toBe('5k');
  });

  it('excludes rejected/non-races, untrusted pace and off-distance runs', () => {
    expect(raceEfforts([race({ isRace: false })])).toEqual([]);
    expect(raceEfforts([race({ vdot: 0 })])).toEqual([]);
    expect(raceEfforts([race({ sportType: 'treadmill_run' })])).toEqual([]);
    expect(raceEfforts([race({ distance: 7000 })])).toEqual([]);
    expect(raceEfforts([race({ elapsedTime: 0, movingTime: 0 })])).toEqual([]);
  });

  it('falls back to moving time when elapsed time is missing', () => {
    expect(raceEfforts([race({ elapsedTime: 0 })])[0].timeSec).toBe(1230);
  });
});

const effort = (o: Partial<PersonalBestEffort>): PersonalBestEffort => ({
  distance: '5k',
  meters: 5000,
  timeSec: 1300,
  method: 'segment',
  activityId: 'x',
  activityName: 'Run',
  date: '2026-06-01',
  startDate: '2026-06-01T07:00:00Z',
  ...o,
});

describe('buildPersonalRecords — the PR ledger fold', () => {
  it('replaces a PR only with a strictly faster effort and keeps the progression', () => {
    const table = buildPersonalRecords(
      [
        effort({
          activityId: 'c',
          timeSec: 1250,
          date: '2026-06-20',
          startDate: '2026-06-20T07:00:00Z',
        }),
        effort({ activityId: 'a', timeSec: 1300 }),
        effort({
          activityId: 'b',
          timeSec: 1300,
          date: '2026-06-10',
          startDate: '2026-06-10T07:00:00Z',
        }),
        effort({
          activityId: 'd',
          timeSec: 1280,
          date: '2026-06-25',
          startDate: '2026-06-25T07:00:00Z',
        }),
      ],
      '2026-07-09',
    );
    const r5k = table.records[0];
    expect(r5k.distance).toBe('5k');
    // The tie (b) does not replace a; the slower d never becomes a PR.
    expect(r5k.history.map((e) => e.activityId)).toEqual(['a', 'c']);
    expect(r5k.best.activityId).toBe('c');
    expect(r5k.improvementSec).toBe(50);
    expect(r5k.isNew).toBe(false);
    expect(table.missing).toEqual(PR_DISTANCES.map((p) => p.key).filter((k) => k !== '5k'));
  });

  it('is order-independent (a late backfill re-folds into the right progression)', () => {
    const efforts = [
      effort({
        activityId: 'late',
        timeSec: 1200,
        date: '2026-05-01',
        startDate: '2026-05-01T07:00:00Z',
      }),
      effort({ activityId: 'a', timeSec: 1300 }),
    ];
    const t1 = buildPersonalRecords(efforts, '2026-07-01');
    const t2 = buildPersonalRecords([...efforts].reverse(), '2026-07-01');
    expect(t1).toEqual(t2);
    expect(t1.records[0].history.map((e) => e.activityId)).toEqual(['late']);
  });

  it('ignores efforts after the reference day and flags new PRs inside the window', () => {
    const efforts = [
      effort({ activityId: 'old', timeSec: 1300 }),
      effort({
        activityId: 'new',
        timeSec: 1290,
        date: '2026-07-05',
        startDate: '2026-07-05T07:00:00Z',
      }),
      effort({
        activityId: 'future',
        timeSec: 1000,
        date: '2026-08-01',
        startDate: '2026-08-01T07:00:00Z',
      }),
    ];
    const t = buildPersonalRecords(efforts, '2026-07-09T00:00:00Z');
    expect(t.asOf).toBe('2026-07-09');
    expect(t.newWindowDays).toBe(NEW_PR_WINDOW_DAYS);
    expect(t.records[0].best.activityId).toBe('new');
    expect(t.records[0].isNew).toBe(true);
    expect(buildPersonalRecords(efforts, '2026-07-20').records[0].isNew).toBe(false);
  });

  it('keeps one history entry per activity, preferring its faster effort', () => {
    const t = buildPersonalRecords(
      [
        effort({ activityId: 'r', method: 'race', timeSec: 1240 }),
        effort({ activityId: 'r', method: 'segment', timeSec: 1230 }),
      ],
      '2026-07-01',
    );
    expect(t.records[0].history).toHaveLength(1);
    expect(t.records[0].best).toMatchObject({ method: 'segment', timeSec: 1230 });
    expect(t.records[0].improvementSec).toBeUndefined();
  });

  it('reports which distances got a new PR between two tables', () => {
    const before = buildPersonalRecords([effort({ timeSec: 1300 })], '2026-07-01');
    const faster = buildPersonalRecords(
      [
        effort({ timeSec: 1300 }),
        effort({ activityId: 'y', timeSec: 1290 }),
        effort({ distance: '1k', meters: 1000, timeSec: 240 }),
      ],
      '2026-07-01',
    );
    expect(newPersonalRecords(before, faster)).toEqual(['1k', '5k']);
    expect(newPersonalRecords(faster, before)).toEqual([]);
    expect(newPersonalRecords(before, before)).toEqual([]);
  });
});

describe('demo personal records', () => {
  it('is deterministic: race PRs from the demo races, segment PRs from the streamed run', () => {
    const t = demoPersonalRecords();
    expect(t).toEqual(demoPersonalRecords('2026-07-09T00:00:00Z'));
    const by = Object.fromEntries(t.records.map((r) => [r.distance, r]));
    expect(by['5k'].best).toMatchObject({
      method: 'race',
      activityId: 'demo-race-parkrun',
      timeSec: 1235,
    });
    expect(by.half.best).toMatchObject({
      method: 'race',
      activityId: 'demo-race-half',
      timeSec: 5765,
    });
    expect(by['400m'].best).toMatchObject({ method: 'segment', activityId: 'demo-activity' });
    expect(by['400m'].isNew).toBe(true);
    expect(by['5k'].isNew).toBe(false);
    expect(t.missing).toEqual(['10k', 'marathon']);
  });

  it('a pinned clock before the streamed run hides its PRs', () => {
    const t = demoPersonalRecords('2026-07-01T00:00:00Z');
    expect(t.records.map((r) => r.distance)).toEqual(['5k', 'half']);
  });

  it('personalRecordsFrom with nothing yields every distance missing', () => {
    expect(personalRecordsFrom([], [], '2026-07-01').missing).toHaveLength(PR_DISTANCES.length);
  });
});

describe('formatEffortTime', () => {
  it('formats m:ss and h:mm:ss', () => {
    expect(formatEffortTime(80)).toBe('1:20');
    expect(formatEffortTime(1235)).toBe('20:35');
    expect(formatEffortTime(5765)).toBe('1:36:05');
    expect(formatEffortTime(59.6)).toBe('1:00');
  });
});
