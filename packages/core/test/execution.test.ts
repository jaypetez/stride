import { describe, expect, it } from 'vitest';
import { type ExecutionReport, executionReport } from '../src/coach/execution';
import { buildRunTrack, recordingGaps } from '../src/science/run-track';
import {
  EASY,
  frozenGps,
  INTERVALS,
  LONG,
  lostSamples,
  reps,
  runOf,
  session,
  TEMPO,
} from './run-fixtures';

const WARM = { sec: 900, pace: 340 };
const COOL = { sec: 600, pace: 345 };
const GOOD = [240, 239, 241, 238, 240];

const report = (...args: Parameters<typeof executionReport>): ExecutionReport => {
  const r = executionReport(...args);
  if (!r) throw new Error('no report');
  return r;
};
const statuses = (r: ExecutionReport) => r.steps.filter((s) => s.key).map((s) => s.status);
const codes = (r: ExecutionReport) => r.notes.map((n) => n.code);

describe('execution report: intervals from streams', () => {
  it('finds every rep of a run as planned', () => {
    const r = report(INTERVALS, runOf([WARM, ...reps(GOOD), COOL]));
    expect(r.basis).toBe('streams');
    expect(statuses(r)).toEqual(Array(5).fill('on_target'));
    expect(r.summary).toBe('All 5 faster parts were on target.');
    for (const s of r.steps.filter((x) => x.key)) {
      expect(Math.abs((s.actualDurationSec ?? 0) - 180)).toBeLessThanOrEqual(10);
      expect(Math.abs((s.actualPaceSecPerKm ?? 0) - 240)).toBeLessThanOrEqual(6);
    }
    expect(r.steps[3]).toMatchObject({ rep: 2, reps: 5, kind: 'work', intensity: 'I' });
  });

  it('copes with heavy GPS noise', () => {
    const r = report(INTERVALS, runOf([WARM, ...reps(GOOD), COOL], { noise: 0.3, dt: 1 }));
    expect(statuses(r)).toEqual(Array(5).fill('on_target'));
  });

  it('drops GPS jumps', () => {
    const run = runOf([WARM, ...reps(GOOD), COOL]);
    const streams = run.streams;
    if (!streams?.distance) throw new Error('no distance');
    // A 400 m jump inside the first rep.
    streams.distance = streams.distance.map((d, i) => (i > 500 ? d + 400 : d));
    const r = report(INTERVALS, run);
    expect(statuses(r)).toEqual(Array(5).fill('on_target'));
  });

  it('says which reps were a little fast or slow', () => {
    const r = report(INTERVALS, runOf([WARM, ...reps([220, 225, 240, 255, 262]), COOL]));
    expect(statuses(r)).toEqual([
      'a_little_fast',
      'a_little_fast',
      'on_target',
      'a_little_slow',
      'a_little_slow',
    ]);
    expect(r.summary).toBe('1 of 5 faster parts on target; 2 a little fast, 2 a little slow.');
  });

  it('keeps the reps in place without a warm-up', () => {
    const r = report(INTERVALS, runOf([...reps(GOOD), COOL]));
    expect(r.steps[0]).toMatchObject({ kind: 'warmup', status: 'not_found' });
    expect(statuses(r)).toEqual(Array(5).fill('on_target'));
  });

  it('keeps the reps in place after a much longer warm-up', () => {
    const r = report(INTERVALS, runOf([{ sec: 2700, pace: 340 }, ...reps(GOOD), COOL]));
    expect(statuses(r)).toEqual(Array(5).fill('on_target'));
    expect(r.extraBeforeSec).toBeGreaterThan(600);
    expect(codes(r)).toContain('extra');
  });

  it('reports the last reps as not found when the run stops early', () => {
    const r = report(INTERVALS, runOf([WARM, ...reps([240, 240, 240])]));
    expect(statuses(r)).toEqual(['on_target', 'on_target', 'on_target', 'not_found', 'not_found']);
  });

  it('does not invent reps in an easy run', () => {
    const r = report(INTERVALS, runOf([{ sec: 3000, pace: 340 }]));
    expect(statuses(r)).toEqual(Array(5).fill('not_found'));
    expect(r.status).toBe('not_found');
  });

  it('accepts standing recoveries, and leaves a stop in the warm-up out', () => {
    const standing = report(INTERVALS, runOf([WARM, ...reps(GOOD, 0), COOL]));
    expect(statuses(standing)).toEqual(Array(5).fill('on_target'));
    const light = [
      { sec: 400, pace: 340 },
      { sec: 240, pace: 0 },
      { sec: 500, pace: 340 },
    ];
    const stopped = report(INTERVALS, runOf([...light, ...reps(GOOD), COOL]));
    expect(statuses(stopped)).toEqual(Array(5).fill('on_target'));
    expect(stopped.steps[0].actualPaceSecPerKm).toBeLessThan(350);
  });

  it('judges hill reps on grade-adjusted pace and says so', () => {
    const uphill = reps([268, 270, 269, 271, 268]).map((s) => ({
      ...s,
      grade: s.pace < 300 ? 0.02 : -0.03,
    }));
    const r = report(INTERVALS, runOf([WARM, ...uphill, COOL]));
    expect(r.paceBasis).toBe('grade_adjusted');
    expect(codes(r)).toContain('grade_adjusted');
    expect(statuses(r)).toEqual(Array(5).fill('on_target'));
    expect(r.steps[1].actualPaceSecPerKm).toBeGreaterThan(260);
  });

  it('judges a treadmill run on time only', () => {
    const r = report(
      INTERVALS,
      runOf([WARM, ...reps([200, 200, 200, 200, 200]), COOL], {
        over: { trainer: true, sportType: 'treadmill_run' },
      }),
    );
    expect(r.paceBasis).toBe('none');
    expect(statuses(r)).toEqual(Array(5).fill('on_target'));
    expect(r.steps.every((s) => s.judgedBy === 'length')).toBe(true);
    expect(codes(r)).toContain('treadmill');
  });
});

describe('execution report: heat', () => {
  const run = runOf([WARM, ...reps([252, 252, 253, 251, 252]), COOL]);

  it('widens the slow side only', () => {
    expect(statuses(report(INTERVALS, run))).toEqual(Array(5).fill('a_little_slow'));
    const warm = report(INTERVALS, run, { conditions: { tempC: 28, dewPointC: 18 } });
    expect(statuses(warm)).toEqual(Array(5).fill('on_target'));
    expect(warm.steps[1].targetFastSecPerKm).toBe(236);
    expect(warm.steps[1].targetSlowSecPerKm).toBeGreaterThan(242);
    expect(codes(warm)).toContain('heat');
  });

  it('does not slow a session twice, and judges no pace when it is too hot', () => {
    const slowed = { ...INTERVALS, heat: { sumF: 150, pct: 4.5 } } as typeof INTERVALS;
    const once = report(slowed, run, { conditions: { tempC: 28, dewPointC: 18 } });
    expect(once.heatPct).toBe(0);
    const hot = report(INTERVALS, run, { conditions: { tempC: 40, dewPointC: 30 } });
    expect(hot.paceBasis).toBe('none');
    expect(codes(hot)).toContain('too_hot');
  });
});

describe('execution report: laps, totals and single steps', () => {
  const tempo = session([
    { kind: 'warmup', intensity: 'E', distanceM: 2000, paceRange: EASY },
    { kind: 'work', intensity: 'T', distanceM: 5000, paceRange: TEMPO },
    { kind: 'cooldown', intensity: 'E', distanceM: 2000, paceRange: EASY },
  ]);
  const run = runOf([
    { sec: 680, pace: 340 },
    { sec: 1290, pace: 258 },
    { sec: 680, pace: 340 },
  ]);

  it('uses one lap per step when the watch recorded the workout', () => {
    const laps = [
      { startOffsetSec: 0, durationSec: 680, distanceM: 2000 },
      { startOffsetSec: 680, durationSec: 1290, distanceM: 5000, averageHr: 168 },
      { startOffsetSec: 1970, durationSec: 680, distanceM: 2000 },
    ];
    const r = report(tempo, run, { laps });
    expect(r.basis).toBe('laps');
    expect(r.steps[1]).toMatchObject({
      actualPaceSecPerKm: 258,
      averageHr: 168,
      startDistanceM: 2000,
      status: 'on_target',
    });
  });

  it('ignores automatic kilometre laps', () => {
    const laps = Array.from({ length: 9 }, (_, i) => ({
      startOffsetSec: i * 300,
      durationSec: 300,
      distanceM: 1000,
    }));
    expect(report(tempo, run, { laps }).basis).toBe('streams');
  });

  it('calls a shortened tempo cut short', () => {
    const short = runOf([
      { sec: 680, pace: 340 },
      { sec: 800, pace: 258 },
      { sec: 680, pace: 340 },
    ]);
    const r = report(tempo, short);
    expect(statuses(r)).toEqual(['cut_short']);
    expect(r.summary).toBe('The faster part was cut short.');
  });

  it('compares only totals without streams, and says so', () => {
    const summaryOnly = { ...run, streams: undefined };
    const r = report(tempo, summaryOnly);
    expect(r.basis).toBe('summary');
    expect(r.steps).toEqual([]);
    expect(codes(r)).toEqual(['summary_only']);
    expect(r.summary).toContain('cannot be checked');
  });

  it('never calls an easy run too slow', () => {
    const slow = report(LONG, runOf([{ sec: 7200, pace: 430 }]));
    expect(slow.status).toBe('on_target');
    const fast = report(LONG, runOf([{ sec: 7200, pace: 300 }]));
    expect(fast.status).toBe('a_little_fast');
    expect(report(LONG, runOf([{ sec: 4000, pace: 340 }])).status).toBe('cut_short');
    expect(report(LONG, runOf([{ sec: 9600, pace: 340 }])).summary).toContain('Longer');
  });

  it('leaves the advice for the next runs out while a check-in rests today', () => {
    const longer = runOf([{ sec: 9600, pace: 340 }]);
    const fast = runOf([{ sec: 7200, pace: 300 }]);
    const rows = [
      [longer, 'Longer than planned.', ' Keep the next easy day easy.'],
      [fast, 'A little faster than easy.', ' Slower is fine on easy days.'],
    ] as const;
    for (const [activity, fact, advice] of rows) {
      const plain = executionReport(LONG, activity);
      expect(plain?.summary).toBe(fact + advice);
      expect(executionReport(LONG, activity, { resting: true })).toEqual({
        ...plain,
        summary: fact,
      });
    }
  });

  it('counts the whole easy range when an easy session names one pace', () => {
    const easy = (vdot?: number) =>
      session(undefined, {
        type: 'easy',
        label: 'E',
        targetDurationSec: 2640,
        targetPaceSecPerKm: 363,
        ...(vdot ? { vdot } : {}),
      });
    const at = (pace: number) => runOf([{ sec: 2700, pace }]);
    for (const s of [easy(45), easy()]) {
      expect(report(s, at(335)).status).toBe('on_target');
      expect(report(s, at(300)).status).toBe('a_little_fast');
    }
    expect(report(easy(45), at(335)).steps[0].targetFastSecPerKm).toBe(323);
  });

  it('has nothing to say about rest days, rides and empty sessions', () => {
    const ride = runOf([WARM], { over: { sportType: 'other' } });
    expect(executionReport(INTERVALS, ride)).toBeNull();
    expect(executionReport(session(undefined, { type: 'rest' }), run)).toBeNull();
    expect(executionReport(session(undefined), run)).toBeNull();
  });
});

describe('execution report: what cannot be compared', () => {
  const run = () => runOf([WARM, ...reps(GOOD), COOL]);
  const gapsOf = (a: ReturnType<typeof run>) => {
    const track = buildRunTrack(a);
    return track ? recordingGaps(a, track) : [];
  };

  it('does not judge the part a lost GPS signal hides, and still judges the rest', () => {
    // The second rep, 1200 to 1380 s.
    for (const [name, broken] of [
      ['no samples', lostSamples(run(), 1200, 1380)],
      ['distance stands still, then jumps', frozenGps(run(), 1200, 1380)],
    ] as const) {
      const r = report(INTERVALS, broken);
      expect(gapsOf(broken), name).toHaveLength(1);
      expect(statuses(r), name).toEqual([
        'on_target',
        'could_not_compare',
        'on_target',
        'on_target',
        'on_target',
      ]);
      expect(r.status, name).toBe('on_target');
      expect(r.keySteps, name).toMatchObject({ total: 5, could_not_compare: 1, not_found: 0 });
      expect(r.summary, name).toContain('1 could not be compared');
      expect(codes(r), name).toEqual(['recording_gap']);
      expect(r.pausedSec, name).toBe(0);
      expect(r.steps[3].actualPaceSecPerKm, name).toBeUndefined();
    }
  });

  it('says "could not compare" for the session when the gap hides half of it', () => {
    for (const broken of [lostSamples(run(), 900, 2000), frozenGps(run(), 900, 2000)]) {
      const r = report(INTERVALS, broken);
      expect(r.status).toBe('could_not_compare');
      expect(r.summary).toBe(
        'Part of this run was not recorded, so it could not be compared with the plan. What you ran still counts.',
      );
      expect(r.keySteps.not_found).toBe(0);
      expect(codes(r)).not.toContain('extra');
    }
  });

  it('a stop, a pause and ordinary sampling are not gaps', () => {
    const stop = runOf([WARM, { sec: 200, pace: 0 }, ...reps(GOOD), COOL]);
    expect(gapsOf(stop)).toEqual([]);
    expect(gapsOf(lostSamples(stop, 902, 1098))).toEqual([]);
    expect(gapsOf(run())).toEqual([]);
    expect(gapsOf(runOf([{ sec: 3600, pace: 340 }], { dt: 90 }))).toEqual([]);
  });

  it('a run without a gap that has no reps is still "not found"', () => {
    const r = report(INTERVALS, runOf([{ sec: 3000, pace: 340 }]));
    expect(r.status).toBe('not_found');
    expect(r.keySteps).not.toHaveProperty('could_not_compare');
  });

  it('a single long lap: steps come from the streams, and without them cannot be compared', () => {
    const whole = run();
    const laps = [{ startOffsetSec: 0, durationSec: whole.elapsedTime, distanceM: whole.distance }];
    const withStreams = report(INTERVALS, whole, { laps });
    expect(withStreams.basis).toBe('streams');
    expect(statuses(withStreams)).toEqual(Array(5).fill('on_target'));

    const totals = report(INTERVALS, { ...whole, streams: undefined }, { laps });
    expect(totals).toMatchObject({ basis: 'summary', status: 'could_not_compare', steps: [] });
    expect(totals.summary).toBe('You ran the planned length. The single steps cannot be checked.');
    expect(codes(totals)).toContain('summary_only');

    const short = report(
      INTERVALS,
      { ...whole, streams: undefined, distance: 5000, movingTime: 1500, elapsedTime: 1500 },
      { laps },
    );
    expect(short.status).toBe('could_not_compare');
    expect(short.summary).toContain('What you ran still counts.');
  });
});
