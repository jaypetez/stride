import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { DEMO_NOW_ISO } from '../src/fixtures';
import { addDays } from '../src/science/dates';
import { predictionRangeAt, predictRaces } from '../src/science/predictions';
import { predictRaceTimeSec, vdotFromEffort } from '../src/science/vdot';
import {
  trainingBreaks,
  VDOT_HISTORY_DEFAULT_WEEKS,
  VDOT_HISTORY_MAX_WEEKS,
  vdotHistory,
  vdotHistoryWeeks,
  vdotPredictionBand,
} from '../src/science/vdot-history';
import { resolveCurrentVdot, type VdotRaceInput } from '../src/science/vdot-resolver';
import { LocalStore } from '../src/store/index';
import { demoVdotHistoryView, loadVdotHistoryView } from '../src/vdot-history-view';

const AS_OF = '2026-07-09';
const ago = (days: number) => addDays(AS_OF, -days);

function race(id: string, daysAgo: number, distance: number, movingTime: number): VdotRaceInput {
  return {
    activityId: id,
    date: ago(daysAgo),
    distance,
    movingTime,
    vdot: Number(vdotFromEffort(distance, movingTime).toFixed(1)),
    isRace: true,
  };
}

/** Daily training from `from` to `to` days ago (inclusive), skipping `skip`. */
function loads(from: number, to: number, skip: (d: number) => boolean = () => false) {
  const out: Array<{ date: string; durationSec: number }> = [];
  for (let d = from; d >= to; d--) if (!skip(d)) out.push({ date: ago(d), durationSec: 2400 });
  return out;
}

const PREDICTION = { medianSec: 2589, lowSec: 2418, highSec: 2773 };
const GOAL = { distanceM: 10_000, date: addDays(AS_OF, 59), goalTimeSec: 2520 };

describe('vdotHistoryWeeks', () => {
  it('defaults to 12 and clamps to 1-104 whole weeks', () => {
    expect(vdotHistoryWeeks(undefined)).toBe(VDOT_HISTORY_DEFAULT_WEEKS);
    expect(vdotHistoryWeeks(Number.NaN)).toBe(12);
    expect(vdotHistoryWeeks(0)).toBe(1);
    expect(vdotHistoryWeeks(500)).toBe(VDOT_HISTORY_MAX_WEEKS);
    expect(vdotHistoryWeeks(7.6)).toBe(8);
  });
});

describe('trainingBreaks', () => {
  it('finds a finished break at the day training resumed, and an ongoing one at asOf', () => {
    const series = [...loads(60, 40), ...loads(30, 12)];
    expect(trainingBreaks(series, ago(84), AS_OF)).toEqual([
      { date: ago(30), gapDays: 9, ongoing: false },
      { date: AS_OF, gapDays: 11, ongoing: true },
    ]);
  });

  it('ignores short gaps and breaks that end before the window', () => {
    expect(
      trainingBreaks(
        loads(60, 0, (d) => d % 4 === 0),
        ago(84),
        AS_OF,
      ),
    ).toEqual([]);
    expect(trainingBreaks([...loads(90, 80), ...loads(60, 0)], ago(50), AS_OF)).toEqual([]);
    expect(trainingBreaks(undefined, ago(70), AS_OF)).toEqual([]);
  });
});

describe('vdotHistory', () => {
  it('steps only at evidence dates, each step carrying its evidence', () => {
    const input = {
      asOf: AS_OF,
      races: [race('r1', 60, 5000, 1260), race('r2', 30, 10_000, 2520)],
      timeTrials: [{ id: 'tt1', date: ago(10), distanceM: 5000, timeSec: 1170 }],
      profile: { vdot: 44, updatedAt: ago(100) },
    };
    const h = vdotHistory(input);
    expect(h.estimate).toBe(true);
    expect(h.from).toBe(ago(84));
    expect(h.steps.map((s) => s.date)).toEqual([ago(84), ago(60), ago(30), ago(10)]);
    expect(h.steps[0]?.evidence[0]).toMatchObject({ kind: 'start', ref: 'profile', vdot: 44 });
    expect(h.steps.map((s) => s.evidence[0]?.kind)).toEqual([
      'start',
      'race',
      'race',
      'time_trial',
    ]);
    // Each step is the resolver's current VDOT as of its day.
    for (const s of h.steps) {
      expect(s.vdot).toBe(resolveCurrentVdot({ ...input, asOf: s.date }).vdot);
    }
    expect(h.current).toBe(h.steps[h.steps.length - 1]?.vdot);
  });

  it('never lowers VDOT for one slower race (the dot shows the race, the line holds)', () => {
    const h = vdotHistory({
      asOf: AS_OF,
      races: [race('fast', 40, 10_000, 2400), race('slow', 20, 10_000, 2700)],
    });
    const [first, second] = h.steps;
    expect(second?.vdot).toBe(first?.vdot);
    expect(second?.evidence[0]).toMatchObject({ ref: 'slow', used: false });
    expect(second?.evidence[0]?.vdot).toBeLessThan(second?.vdot ?? 0);
  });

  it('applies the Table 9.1 break factor on the day training resumed', () => {
    const h = vdotHistory({
      asOf: AS_OF,
      races: [race('r', 50, 10_000, 2520)],
      dailyLoads: [...loads(55, 40), ...loads(19, 0)],
    });
    const brk = h.steps.find((s) => s.evidence.some((e) => e.kind === 'break'));
    expect(brk?.date).toBe(ago(19));
    expect(brk?.evidence[0]).toMatchObject({
      kind: 'break',
      gapDays: 20,
      factor: 0.955,
      used: true,
    });
    expect(brk?.vdot).toBeLessThan(h.steps[0]?.vdot ?? 0);
  });

  it('a checkpoint sets VDOT on its day', () => {
    const h = vdotHistory({
      asOf: AS_OF,
      races: [race('r', 50, 10_000, 2520)],
      checkpoints: [{ date: ago(20), from: 49.2, to: 50.6, reason: 'Race-proven raise' }],
    });
    const cp = h.steps.find((s) => s.source === 'checkpoint');
    expect(cp).toMatchObject({ date: ago(20), vdot: 50.6 });
    expect(cp?.evidence[0]).toMatchObject({ kind: 'checkpoint', note: 'Race-proven raise' });
  });

  it('maps each step to the goal-distance time with predictRaceTimeSec', () => {
    const h = vdotHistory({ asOf: AS_OF, races: [race('r', 30, 5000, 1230)], goal: GOAL });
    for (const s of h.steps) {
      expect(s.goalTimeSec).toBe(Math.round(predictRaceTimeSec(s.vdot, 10_000)));
    }
    expect(h.goal?.vdot).toBe(Number(vdotFromEffort(10_000, 2520).toFixed(1)));
    for (const t of h.axis?.ticks ?? []) {
      expect(t.goalTimeSec).toBe(Math.round(predictRaceTimeSec(t.vdot, 10_000)));
    }
  });

  it('builds a band that widens monotonically to race day, labelled an estimate', () => {
    const h = vdotHistory({
      asOf: AS_OF,
      races: [race('r', 30, 5000, 1230)],
      goal: GOAL,
      prediction: PREDICTION,
    });
    const band = h.band;
    expect(band?.estimate).toBe(true);
    expect(band?.coverage).toBe(0.8);
    const pts = band?.points ?? [];
    expect(pts[0]).toMatchObject({ date: AS_OF, daysAhead: 0, ...PREDICTION });
    expect(pts[pts.length - 1]?.date).toBe(GOAL.date);
    for (let i = 1; i < pts.length; i++) {
      const a = pts[i - 1];
      const b = pts[i];
      if (!a || !b) continue;
      expect(b.highSec - b.lowSec).toBeGreaterThan(a.highSec - a.lowSec);
      expect(b.highVdot - b.lowVdot).toBeGreaterThanOrEqual(a.highVdot - a.lowVdot);
      expect(b.medianSec).toBe(a.medianSec);
    }
    expect(h.prediction).toMatchObject({ ...PREDICTION, vdot: 47.5 });
    // The axis covers the band and the goal.
    expect(h.axis?.min).toBeLessThanOrEqual(Math.min(...pts.map((p) => p.lowVdot)));
    expect(h.axis?.max).toBeGreaterThanOrEqual(Math.max(...pts.map((p) => p.highVdot)));
  });

  it('says why there is no band', () => {
    const base = { asOf: AS_OF, races: [race('r', 30, 5000, 1230)] };
    expect(vdotHistory(base).bandReason).toMatch(/No goal race/);
    expect(vdotHistory({ ...base, goal: { distanceM: 10_000 } }).bandReason).toMatch(/no date/);
    expect(
      vdotHistory({ ...base, goal: { ...GOAL, date: ago(1) }, prediction: PREDICTION }).bandReason,
    ).toMatch(/not in the future/);
    expect(vdotHistory({ ...base, goal: GOAL }).bandReason).toMatch(/No race prediction/);
  });

  it('with nothing to go on: no steps and a reason', () => {
    const h = vdotHistory({ asOf: AS_OF });
    expect(h.steps).toEqual([]);
    expect(h.current).toBeNull();
    expect(h.axis).toBeNull();
    expect(h.reason).toMatch(/race or run a time trial/);
  });

  it('band helper falls back to the fusion floor for a degenerate range', () => {
    const band = vdotPredictionBand(
      { medianSec: 1200, lowSec: 1200, highSec: 1200 },
      5000,
      AS_OF,
      addDays(AS_OF, 3),
    );
    expect(band.points.map((p) => p.daysAhead)).toEqual([0, 3]);
    expect(band.points[0]?.lowSec).toBeLessThan(1200);
  });
});

describe('predictionRangeAt', () => {
  const preds = predictRaces({
    profile: { vdot: 50 } as never,
    raceResults: [],
    asOfDate: AS_OF,
  });
  it('is exact at a standard distance and null outside the range', () => {
    const tenK = preds.predictions.find((p) => p.distance === '10k');
    expect(predictionRangeAt(preds, 10_000)).toEqual({
      medianSec: tenK?.range?.medianSec,
      lowSec: tenK?.range?.lowSec,
      highSec: tenK?.range?.highSec,
    });
    expect(predictionRangeAt(preds, 800)).toBeNull();
    expect(predictionRangeAt({ ...preds, predictions: [] }, 10_000)).toBeNull();
  });
});

describe('views', () => {
  it('demo: carried profile VDOT, the parkrun step, the half as a non-lowering dot and a band', () => {
    const h = demoVdotHistoryView(DEMO_NOW_ISO);
    expect(h.steps.map((s) => [s.date, s.vdot])).toEqual([
      ['2026-04-16', 40.9],
      ['2026-06-13', 48.4],
      ['2026-06-28', 48.4],
    ]);
    expect(h.band?.raceDate).toBe('2026-09-06');
    expect(h.goal).toMatchObject({ distanceM: 10_000, goalTimeSec: 2520 });
    expect(demoVdotHistoryView(DEMO_NOW_ISO, 4).steps[0]?.date).toBe('2026-06-11');
  });

  it('live with an empty store: no steps, a reason, no band', async () => {
    const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-vdot-history-'));
    try {
      const h = await loadVdotHistoryView(new LocalStore(dir), `${AS_OF}T00:00:00Z`);
      expect(h.steps).toEqual([]);
      expect(h.reason).toBeDefined();
      expect(h.band).toBeNull();
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });
});
