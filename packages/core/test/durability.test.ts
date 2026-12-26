import { describe, expect, it } from 'vitest';
import {
  DURABILITY_TREND_MIN_RUNS,
  type DurabilityRun,
  durabilityRunsMissing,
  durabilityTrend,
  type RunDurability,
  runDurability,
  runSplits,
} from '../src/science/index';
import { reps, runOf } from './run-fixtures';

const LONG = [{ sec: 7200, pace: 335 }];

describe('runs missing for a trend', () => {
  it('counts down to the trend and then stays at 0', () => {
    expect([0, 1, 2, 3, 4, 9].map(durabilityRunsMissing)).toEqual([4, 3, 2, 1, 0, 0]);
    expect(durabilityRunsMissing(DURABILITY_TREND_MIN_RUNS)).toBe(0);
  });
});

describe('long-run durability', () => {
  it('compares early and late in a steady long run', () => {
    const held = runDurability(runOf(LONG, { drift: 4, dt: 5 }));
    expect(held).toMatchObject({ comparable: true, word: 'held', heatChecked: false });
    expect(Math.abs(held.paceFadePct ?? 99)).toBeLessThan(1);
    const faded = runDurability(
      runOf(
        [
          { sec: 3600, pace: 330 },
          { sec: 1800, pace: 345 },
          { sec: 1800, pace: 365 },
        ],
        {
          drift: 10,
          dt: 5,
        },
      ),
    );
    expect(faded.word).toBe('faded');
    expect(faded.paceFadePct).toBeGreaterThan(5);
    expect(faded.hrDriftPct).toBeGreaterThan(2);
  });

  it('does not read rolling hills run at one pace as a workout', () => {
    const rolling = Array.from({ length: 12 }, (_, i) => ({
      sec: 600,
      pace: 335,
      grade: i % 2 === 0 ? 0.035 : -0.035,
    }));
    expect(runDurability(runOf(rolling, { dt: 5 })).comparable).toBe(true);
  });

  it('gives only the pace fade without heart rate', () => {
    const run = runOf(LONG, { dt: 5 });
    if (run.streams) run.streams.heartrate = undefined;
    const r = runDurability(run);
    expect(r.comparable).toBe(true);
    expect(r.hrDriftPct).toBeUndefined();
    expect(r.efficiencyLossPct).toBeUndefined();
  });

  it('says why a run is not comparable', () => {
    const reason = (...args: Parameters<typeof runDurability>) => runDurability(...args).reason;
    const o = { dt: 5 };
    expect(reason(runOf([{ sec: 3000, pace: 335 }], o))).toBe('too_short');
    expect(reason({ ...runOf(LONG, o), streams: undefined })).toBe('no_streams');
    expect(reason(runOf(LONG, { ...o, over: { sportType: 'other' } }))).toBe('not_a_run');
    expect(reason(runOf(LONG, { ...o, over: { trainer: true } }))).toBe('treadmill');
    expect(reason(runOf(LONG, { ...o, over: { isRaceFlagged: true } }))).toBe('race');
    expect(reason(runOf(LONG, o), { workout: true })).toBe('workout');
    expect(reason(runOf([{ sec: 1200, pace: 335 }, ...reps(Array(14).fill(240))], o))).toBe(
      'workout',
    );
    expect(
      reason(
        runOf(
          [
            { sec: 3600, pace: 335 },
            { sec: 400, pace: 0 },
            { sec: 3600, pace: 335 },
          ],
          o,
        ),
      ),
    ).toBe('stop_start');
    expect(reason(runOf(LONG, o), { conditions: { tempC: 30, dewPointC: 20 } })).toBe('hot');
    const hills = Array.from({ length: 12 }, (_, i) => ({
      sec: 600,
      pace: 335,
      grade: i % 2 === 0 ? 0.05 : -0.05,
    }));
    expect(reason(runOf(hills, o))).toBe('hilly');
  });
});

describe('durability trend', () => {
  const run = (
    date: string,
    lossPct?: number,
    over: Partial<RunDurability> = {},
  ): DurabilityRun => ({
    activityId: date,
    date,
    result: { comparable: lossPct !== undefined, efficiencyLossPct: lossPct, ...over },
  });
  const block = (losses: number[]) => losses.map((l, i) => run(`2026-05-${10 + i}`, l));
  const trend = (runs: DurabilityRun[]) => durabilityTrend(runs, '2026-05-01', '2026-05-31');

  it('needs enough comparable runs', () => {
    const t = trend([
      ...block([6, 5, 4]),
      run('2026-05-20', undefined, { reason: 'hot' }),
      run('2026-05-21', undefined, { reason: 'too_short' }),
      run('2026-06-20', 1),
    ]);
    expect(t.direction).toBe('not_enough');
    expect(t.points).toHaveLength(3);
    expect(t.leftOut).toEqual([{ activityId: '2026-05-20', date: '2026-05-20', reason: 'hot' }]);
    expect(t.caveat).toContain('races');
  });

  it('names the direction', () => {
    expect(trend(block([8, 7, 5, 4])).direction).toBe('improving');
    expect(trend(block([5, 5, 5.5, 5])).direction).toBe('steady');
    expect(trend(block([3, 4, 9, 6, 7])).direction).toBe('slipping');
  });
});

describe('run splits', () => {
  it('cuts the run into km with bars that shrink with pace', () => {
    const splits = runSplits(
      runOf([
        { sec: 600, pace: 300 },
        { sec: 900, pace: 360 },
      ]),
      [],
    );
    expect(splits.map((s) => s.distanceM).slice(0, 4)).toEqual([1000, 1000, 1000, 1000]);
    expect(splits[splits.length - 1].partial).toBe(true);
    expect(Math.max(...splits.map((s) => s.fraction))).toBe(1);
    expect(splits[3].fraction).toBeCloseTo(0.6, 1);
  });

  it('falls back to unit laps, and to nothing for other laps', () => {
    const run = { ...runOf([{ sec: 600, pace: 300 }]), streams: undefined };
    const lap = (distanceM: number, i: number) => ({
      startOffsetSec: i * 300,
      durationSec: 300,
      distanceM,
    });
    expect(runSplits(run, [1000, 1000, 400].map(lap))).toHaveLength(3);
    expect(runSplits(run, [1500, 800, 400].map(lap))).toEqual([]);
  });
});
