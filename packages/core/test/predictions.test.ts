import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { AthleteProfile, RaceGoal, type RaceResult } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { DEMO_PROFILE } from '../src/fixtures';
import {
  DEMO_GOAL_TIME_SEC,
  demoRacePredictionsView,
  loadRacePredictionsView,
  racePredictionsView,
} from '../src/predictions-view';
import {
  assessGoal,
  formatRaceTime,
  GOAL_REALISTIC_MAX_IMPROVEMENT,
  GOAL_STRETCH_MAX_IMPROVEMENT,
  goalDistanceM,
  PREDICTION_DISTANCES,
  PREDICTION_RACE_WINDOW_DAYS,
  type PredictionRace,
  predictRaces,
  RIEGEL_EXPONENT,
  riegelTimeSec,
} from '../src/science/predictions';
import { predictRaceTimeSec, vdotFromEffort } from '../src/science/vdot';
import { LocalStore } from '../src/store/index';

const AS_OF = '2026-07-09';
const EMPTY = AthleteProfile.parse({});
const vdotProfile = (vdot: number, anchorsUpdatedAt?: string) =>
  AthleteProfile.parse({ vdot, ...(anchorsUpdatedAt ? { anchorsUpdatedAt } : {}) });

function race(over: Partial<PredictionRace> & { distance: number; movingTime: number }) {
  return {
    activityId: 'r1',
    date: '2026-06-28',
    name: 'Race',
    isRace: true,
    vdot: Number(vdotFromEffort(over.distance, over.movingTime).toFixed(1)),
    ...over,
  } satisfies PredictionRace;
}

const FIVE_K = race({ activityId: '5k', date: '2026-06-13', distance: 5000, movingTime: 1200 });
const HALF = race({ activityId: 'half', date: '2026-06-28', distance: 21097.5, movingTime: 5760 });

const at = (preds: ReturnType<typeof predictRaces>, key: string) =>
  preds.predictions.find((p) => p.distance === key)!;

describe('Daniels table checkpoints (predictRaceTimeSec)', () => {
  // Daniels' Running Formula VDOT table: 5k, 10k, half, marathon (seconds).
  const TABLE: Array<[number, number[]]> = [
    [40, [24 * 60 + 8, 50 * 60 + 3, 3600 + 50 * 60 + 59, 3 * 3600 + 49 * 60 + 45]],
    [50, [19 * 60 + 57, 41 * 60 + 21, 3600 + 31 * 60 + 35, 3 * 3600 + 10 * 60 + 49]],
    [60, [17 * 60 + 3, 35 * 60 + 22, 3600 + 18 * 60 + 9, 2 * 3600 + 43 * 60 + 25]],
  ];
  for (const [vdot, times] of TABLE) {
    it(`VDOT ${vdot} matches the table within 0.25%`, () => {
      const preds = predictRaces({ profile: vdotProfile(vdot), asOfDate: AS_OF });
      PREDICTION_DISTANCES.forEach((d, i) => {
        const p = at(preds, d.key);
        expect(Math.abs(p.vdotTimeSec - times[i]) / times[i]).toBeLessThan(0.0025);
      });
    });
  }
});

describe('Riegel', () => {
  it('uses the 1.06 exponent: known values', () => {
    expect(RIEGEL_EXPONENT).toBe(1.06);
    // 20:00 5k -> 41:42 10k, 1:32:00 half, 3:11:49 marathon.
    expect(Math.round(riegelTimeSec(1200, 5000, 10_000))).toBe(2502);
    expect(Math.round(riegelTimeSec(1200, 5000, 21_097.5))).toBe(5520);
    expect(Math.round(riegelTimeSec(1200, 5000, 42_195))).toBe(11_509);
    // 40:00 10k -> 3:04:00 marathon.
    expect(Math.round(riegelTimeSec(2400, 10_000, 42_195))).toBe(11_040);
    expect(riegelTimeSec(1200, 5000, 5000)).toBe(1200);
    expect(riegelTimeSec(0, 5000, 10_000)).toBe(0);
  });

  it('formats race times', () => {
    expect(formatRaceTime(1254)).toBe('20:54');
    expect(formatRaceTime(5760)).toBe('1:36:00');
    expect(formatRaceTime(59.6)).toBe('1:00');
    expect(formatRaceTime(0)).toBe('—');
  });
});

describe('predictRaces: source preference', () => {
  it('uses the most recent race, not the fastest one', () => {
    const preds = predictRaces({
      profile: DEMO_PROFILE,
      raceResults: [FIVE_K, HALF],
      asOfDate: AS_OF,
    });
    expect(preds.estimate).toBe(true);
    expect(preds.reason).toBeUndefined();
    expect(preds.source).toMatchObject({
      kind: 'race',
      activityId: 'half',
      distanceM: 21_097.5,
      timeSec: 5760,
      ageDays: 11,
      decidedBy: 'scorer',
    });
    // The source distance reproduces the source time both ways.
    expect(at(preds, 'half')).toMatchObject({
      vdotTimeSec: 5760,
      riegelTimeSec: 5760,
      spreadSec: 0,
    });
    expect(preds.predictions.map((p) => p.distance)).toEqual(['5k', '10k', 'half', 'marathon']);
  });

  it('per distance: VDOT time from the source VDOT, Riegel time from the source effort', () => {
    const preds = predictRaces({ profile: EMPTY, raceResults: [FIVE_K], asOfDate: AS_OF });
    const vdot = vdotFromEffort(5000, 1200);
    for (const d of PREDICTION_DISTANCES) {
      const p = at(preds, d.key);
      expect(p.vdotTimeSec).toBe(Math.round(predictRaceTimeSec(vdot, d.meters)));
      expect(p.riegelTimeSec).toBe(Math.round(riegelTimeSec(1200, 5000, d.meters)));
      expect(p.spreadSec).toBe(p.riegelTimeSec - p.vdotTimeSec);
    }
  });

  it('ties on date go to the higher VDOT', () => {
    const slow = race({ activityId: 'a', date: '2026-07-04', distance: 5000, movingTime: 1300 });
    const fast = race({ activityId: 'b', date: '2026-07-04', distance: 5000, movingTime: 1250 });
    const preds = predictRaces({ profile: EMPTY, raceResults: [slow, fast], asOfDate: AS_OF });
    expect(preds.source?.activityId).toBe('b');
  });

  it('skips rejected, untrusted, too-short, too-long, old and future races', () => {
    const skipped: PredictionRace[] = [
      { ...HALF, activityId: 'rejected', isRace: false },
      { ...HALF, activityId: 'treadmill', vdot: 0 },
      race({ activityId: 'mile-ish', date: '2026-07-05', distance: 1200, movingTime: 240 }),
      race({ activityId: 'ultra', date: '2026-07-05', distance: 50_000, movingTime: 18_000 }),
      { ...HALF, activityId: 'old', date: '2026-03-01' },
      { ...HALF, activityId: 'future', date: '2026-07-20' },
    ];
    const preds = predictRaces({ profile: vdotProfile(45), raceResults: skipped, asOfDate: AS_OF });
    expect(preds.source?.kind).toBe('anchor');
  });

  it('a race exactly at the window edge still counts', () => {
    const edge = { ...HALF, date: '2026-03-11' };
    const preds = predictRaces({ profile: EMPTY, raceResults: [edge], asOfDate: AS_OF });
    expect(preds.source?.ageDays).toBe(PREDICTION_RACE_WINDOW_DAYS);
  });

  it('falls back to the VDOT anchor (10k equivalent as the effort)', () => {
    const preds = predictRaces({ profile: vdotProfile(50, '2026-06-01'), asOfDate: AS_OF });
    expect(preds.source).toMatchObject({
      kind: 'anchor',
      vdot: 50,
      distanceM: 10_000,
      timeSec: Math.round(predictRaceTimeSec(50, 10_000)),
      date: '2026-06-01',
      ageDays: 38,
    });
    expect(at(preds, '10k').spreadSec).toBe(0);
  });

  it('derives the anchor VDOT from threshold speed when no VDOT is set', () => {
    const preds = predictRaces({
      profile: AthleteProfile.parse({ thresholdSpeedMps: 3.33 }),
      asOfDate: AS_OF,
    });
    expect(preds.source?.kind).toBe('anchor');
    // 3.33 m/s threshold (~88% of VO2max) -> VDOT 40.9.
    expect(preds.source?.vdot).toBe(40.9);
  });

  it('returns an explicit reason instead of numbers when there is no data', () => {
    const preds = predictRaces({ profile: EMPTY, raceResults: [], asOfDate: AS_OF });
    expect(preds).toMatchObject({ estimate: true, source: null, predictions: [] });
    expect(preds.reason).toMatch(/no race in the last 120 days and no VDOT/);
  });

  it('refuses an implausible anchor', () => {
    const preds = predictRaces({ profile: vdotProfile(95), asOfDate: AS_OF });
    expect(preds.predictions).toEqual([]);
    expect(preds.reason).toMatch(/outside the plausible range 25-90/);
  });
});

describe('predictRaces: confidence', () => {
  it('is highest at the source distance and falls with the distance gap', () => {
    const preds = predictRaces({ profile: EMPTY, raceResults: [HALF], asOfDate: AS_OF });
    expect(at(preds, 'half').confidence).toBe(0.9);
    expect(at(preds, 'marathon').confidence).toBe(0.75);
    expect(at(preds, '10k').confidence).toBe(0.74);
    expect(at(preds, '5k').confidence).toBe(0.64);
    expect(at(preds, 'half').confidenceLevel).toBe('high');
    expect(at(preds, '5k').confidenceLevel).toBe('medium');
  });

  it('a user-confirmed race beats an auto-detected one', () => {
    const preds = predictRaces({
      profile: EMPTY,
      raceResults: [{ ...HALF, decidedBy: 'user' }],
      asOfDate: AS_OF,
    });
    expect(at(preds, 'half').confidence).toBe(1);
    expect(preds.source?.decidedBy).toBe('user');
  });

  it('decays with age to half at the window edge', () => {
    const old = predictRaces({
      profile: EMPTY,
      raceResults: [{ ...HALF, date: '2026-03-11', decidedBy: 'user' }],
      asOfDate: AS_OF,
    });
    expect(at(old, 'half').confidence).toBe(0.5);
    const mid = predictRaces({
      profile: EMPTY,
      raceResults: [{ ...HALF, date: '2026-04-25', decidedBy: 'user' }],
      asOfDate: AS_OF,
    });
    // 75 days: 1 - 0.5 * (75 - 28) / 92.
    expect(at(mid, 'half').confidence).toBe(0.74);
  });

  it('anchors are less trusted, and an undated anchor less still', () => {
    const dated = predictRaces({ profile: vdotProfile(50, '2026-07-01'), asOfDate: AS_OF });
    expect(at(dated, '10k').confidence).toBe(0.75);
    const undated = predictRaces({ profile: vdotProfile(50), asOfDate: AS_OF });
    expect(at(undated, '10k').confidence).toBe(0.38);
    expect(at(undated, 'marathon').confidenceLevel).toBe('low');
  });
});

describe('assessGoal', () => {
  const preds = predictRaces({ profile: EMPTY, raceResults: [HALF], asOfDate: AS_OF });
  const current = vdotFromEffort(21_097.5, 5760);
  const tenK = (goalTimeSec?: number, date?: string) =>
    RaceGoal.parse({
      distance: '10k',
      ...(goalTimeSec ? { goalTimeSec } : {}),
      ...(date ? { date } : {}),
    });
  /** Goal time for a 10k needing exactly `pct` more VDOT. */
  const goalFor = (pct: number) => {
    const target = current * (1 + pct);
    let lo = 1200;
    let hi = 4000;
    for (let i = 0; i < 80; i++) {
      const mid = (lo + hi) / 2;
      if (vdotFromEffort(10_000, mid) > target) lo = mid;
      else hi = mid;
    }
    return (lo + hi) / 2;
  };

  it('realistic when the goal is already predicted', () => {
    const a = assessGoal(tenK(2700, '2026-09-06'), preds);
    expect(a).toMatchObject({
      estimate: true,
      rating: 'realistic',
      goalDistanceM: 10_000,
      daysToRace: 59,
    });
    expect(a.gapSec).toBe(a.predictedTimeSec! - 2700);
    expect(a.gapSec).toBeLessThan(0);
    expect(a.improvementPct).toBeLessThan(0);
  });

  it('thresholds: 2% is realistic, just over is stretch, 6% stretch, just over unrealistic', () => {
    expect(assessGoal(tenK(goalFor(GOAL_REALISTIC_MAX_IMPROVEMENT - 1e-4)), preds).rating).toBe(
      'realistic',
    );
    expect(assessGoal(tenK(goalFor(GOAL_REALISTIC_MAX_IMPROVEMENT + 1e-3)), preds).rating).toBe(
      'stretch',
    );
    expect(assessGoal(tenK(goalFor(GOAL_STRETCH_MAX_IMPROVEMENT - 1e-4)), preds).rating).toBe(
      'stretch',
    );
    expect(assessGoal(tenK(goalFor(GOAL_STRETCH_MAX_IMPROVEMENT + 1e-3)), preds).rating).toBe(
      'unrealistic',
    );
  });

  it('reports the gap and the VDOT the goal needs', () => {
    const a = assessGoal(tenK(2400), preds);
    expect(a.rating).toBe('unrealistic');
    expect(a.requiredVdot).toBe(Number(vdotFromEffort(10_000, 2400).toFixed(1)));
    expect(a.currentVdot).toBe(47.3);
    expect(a.predictedTimeSec).toBe(at(preds, '10k').vdotTimeSec);
    expect(a.riegelTimeSec).toBe(at(preds, '10k').riegelTimeSec);
    expect(a.gapSec).toBe(at(preds, '10k').vdotTimeSec - 2400);
  });

  it('rates custom distances inside the model range', () => {
    const a = assessGoal(
      RaceGoal.parse({ distance: 'custom', customDistanceM: 15_000, goalTimeSec: 4200 }),
      preds,
    );
    expect(a.goalDistanceM).toBe(15_000);
    expect(a.rating).not.toBeNull();
  });

  it('explains why it cannot rate', () => {
    expect(assessGoal(null, preds)).toEqual({
      estimate: true,
      rating: null,
      reason: 'No goal race set.',
    });
    expect(assessGoal(tenK(), preds).reason).toMatch(/no goal time/);
    const none = predictRaces({ profile: EMPTY, asOfDate: AS_OF });
    expect(assessGoal(tenK(2400), none).reason).toBe(none.reason);
    const ultra = RaceGoal.parse({
      distance: 'custom',
      customDistanceM: 100_000,
      goalTimeSec: 36_000,
    });
    expect(assessGoal(ultra, preds).reason).toMatch(/outside the prediction range/);
  });

  it('goal distance uses exact race lengths', () => {
    expect(goalDistanceM({ distance: 'half' })).toBe(21_097.5);
    expect(goalDistanceM({ distance: 'custom' })).toBe(0);
  });
});

describe('predictions view', () => {
  it('demo: half marathon source, 42:00 10k goal is a stretch', () => {
    const v = demoRacePredictionsView('2026-07-09T00:00:00Z');
    expect(v.source?.activityId).toBe('demo-race-half');
    expect(v.goal?.goalTimeSec).toBe(DEMO_GOAL_TIME_SEC);
    expect(v.assessment).toMatchObject({ rating: 'stretch', gapSec: 80, requiredVdot: 49.1 });
    expect(formatRaceTime(at(v, '10k').vdotTimeSec)).toBe('43:20');
  });

  it('live: resolved race results from the store, so a rejected race is ignored', async () => {
    const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-predict-'));
    try {
      const store = new LocalStore(dir);
      const stored = (r: PredictionRace): RaceResult => ({
        ...r,
        startDate: `${r.date}T08:00:00Z`,
        source: 'strava',
        sportType: 'run',
        elapsedTime: r.movingTime,
        score: 0.9,
        reasons: [],
        detectedAt: '2026-07-09T00:00:00Z',
      });
      await store.saveRaceResults([stored(FIVE_K), stored(HALF)]);
      await store.setRaceOverride('half', 'rejected', '2026-07-09T00:00:00Z');
      await store.saveGoal(RaceGoal.parse({ distance: '5k', goalTimeSec: 1195 }));
      const v = await loadRacePredictionsView(store, AS_OF);
      expect(v.source?.activityId).toBe('5k');
      expect(v.assessment.rating).toBe('realistic');
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });

  it('live with an empty store: explicit reason, unrated goal', async () => {
    const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-predict-'));
    try {
      const v = await loadRacePredictionsView(new LocalStore(dir), AS_OF);
      expect(v.predictions).toEqual([]);
      expect(v.reason).toBeTruthy();
      expect(v.assessment.rating).toBeNull();
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });

  it('racePredictionsView without a goal', () => {
    const v = racePredictionsView({ profile: EMPTY, raceResults: [HALF], asOfDate: AS_OF });
    expect(v.goal).toBeNull();
    expect(v.assessment.reason).toBe('No goal race set.');
  });
});
