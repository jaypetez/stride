import { describe, expect, it } from 'vitest';
import {
  Activity,
  AthleteProfile,
  IsoDate,
  RaceOverride,
  RaceResult,
  Shoe,
  TimeTrial,
  TrainingPlan,
  WorkoutSuggestion,
} from '../src/index';

describe('Shoe (RACE-021)', () => {
  it('defaults the retire limit to 700 km and starts with an empty ledger', () => {
    const shoe = Shoe.parse({ id: 'g1', name: 'Pegasus' });
    expect(shoe).toMatchObject({ retireLimitKm: 700, ledger: {}, primary: false, retired: false });
  });

  it('rejects a non-positive or absurd retire limit and negative ledger distances', () => {
    for (const retireLimitKm of [0, -1, 5001]) {
      expect(Shoe.safeParse({ id: 'g1', name: 'x', retireLimitKm }).success).toBe(false);
    }
    expect(Shoe.safeParse({ id: 'g1', name: 'x', ledger: { a1: -3 } }).success).toBe(false);
    expect(Shoe.safeParse({ id: '', name: 'x' }).success).toBe(false);
  });
});

describe('@stride/schemas', () => {
  it('parses a minimal activity and applies defaults', () => {
    const a = Activity.parse({
      id: '123',
      source: 'strava',
      sportType: 'run',
      name: 'Morning Run',
      startDate: '2026-07-01T06:00:00Z',
      distance: 10000,
      movingTime: 3000,
      elapsedTime: 3100,
    });
    expect(a.totalElevationGain).toBe(0);
    expect(a.hasHeartrate).toBe(false);
    expect(a.trainer).toBe(false);
  });

  it('parses a legacy stored activity without the race/PR/gear/route fields', () => {
    // Shape of an activity cached before RACE-010: none of the new keys present.
    const legacy = {
      id: '42',
      source: 'strava',
      sportType: 'run',
      name: 'Old Run',
      startDate: '2025-05-01T06:00:00Z',
      distance: 5000,
      movingTime: 1500,
      elapsedTime: 1520,
      totalElevationGain: 12,
      hasHeartrate: true,
      trainer: false,
      manual: false,
      fetchedAt: '2025-05-01T07:00:00Z',
    };
    const a = Activity.parse(legacy);
    expect(a.stravaWorkoutType).toBeUndefined();
    expect(a.isRaceFlagged).toBeUndefined();
    expect(a.prCount).toBeUndefined();
    expect(a.achievementCount).toBeUndefined();
    expect(a.gearId).toBeUndefined();
    expect(a.summaryPolyline).toBeUndefined();
    expect(a).toEqual(legacy);
  });

  it('parses an activity carrying the race/PR/gear/route fields', () => {
    const a = Activity.parse({
      id: '43',
      source: 'strava',
      sportType: 'run',
      name: 'Race',
      startDate: '2026-10-04T08:00:00Z',
      distance: 10000,
      movingTime: 2600,
      elapsedTime: 2610,
      stravaWorkoutType: 1,
      isRaceFlagged: true,
      prCount: 1,
      achievementCount: 3,
      gearId: 'g1',
      summaryPolyline: '_p~iF~ps|U',
    });
    expect(a.isRaceFlagged).toBe(true);
    expect(a.prCount).toBe(1);
    expect(() => Activity.parse({ ...a, prCount: -1 })).toThrow();
  });

  it('applies athlete profile defaults', () => {
    const p = AthleteProfile.parse({});
    expect(p.id).toBe('me');
    expect(p.experienceLevel).toBe('intermediate');
    expect(p.injuryHistory).toEqual([]);
    expect(p.medicalClearance).toBe(false);
  });

  it('rejects an out-of-range plan day', () => {
    const bad = () =>
      TrainingPlan.parse({
        id: 'p1',
        createdAt: '2026-07-01T00:00:00Z',
        goal: { distance: '10k' },
        startDate: '2026-07-01',
        weeks: [
          {
            weekNumber: 1,
            phase: 'base',
            focus: 'aerobic',
            days: [{ day: 9, sessions: [] }],
          },
        ],
      });
    expect(bad).toThrow();
  });

  it('validates a workout suggestion', () => {
    const w = WorkoutSuggestion.parse({
      type: 'easy',
      label: 'E',
      title: 'Easy 40 min',
      description: 'Conversational pace',
      rationale: 'Aerobic base; keep it easy after yesterday.',
    });
    expect(w.type).toBe('easy');
  });
});

describe('IsoDate', () => {
  it('accepts real calendar dates, including 29 February in a leap year', () => {
    for (const d of ['2026-07-09', '2024-02-29', '2000-02-29']) {
      expect(IsoDate.safeParse(d).success, d).toBe(true);
    }
  });

  it('rejects impossible dates and other formats', () => {
    for (const d of ['2026-02-30', '2025-02-29', '1900-02-29', '2026-13-01', '07/09/2026', 'x']) {
      expect(IsoDate.safeParse(d).success, d).toBe(false);
    }
  });

  it('parses a race result and rejects an out-of-range score or unknown verdict', () => {
    const base = {
      activityId: '1',
      date: '2026-07-04',
      startDate: '2026-07-04T07:00:00Z',
      name: 'Saturday parkrun',
      source: 'strava',
      sportType: 'run',
      distance: 5000,
      movingTime: 1230,
      elapsedTime: 1236,
      vdot: 48.4,
      score: 0.95,
      isRace: true,
      detectedAt: '2026-07-08T00:00:00Z',
    };
    expect(RaceResult.parse(base).reasons).toEqual([]);
    expect(RaceResult.safeParse({ ...base, score: 1.2 }).success).toBe(false);
    expect(RaceOverride.safeParse({ activityId: '1', verdict: 'maybe', setAt: 'x' }).success).toBe(
      false,
    );
  });
});

describe('TimeTrial (PLAN-003)', () => {
  const base = {
    id: 'tt-2026-07-01-5000m-1200s',
    date: '2026-07-01',
    distanceM: 5000,
    timeSec: 1200,
  };

  it('parses a minimal record; a store with no time trials is an empty list', () => {
    expect(TimeTrial.parse(base)).toEqual(base);
    // `time-trials.json` is optional: the store reads a missing file as [].
    expect(TimeTrial.array().parse([])).toEqual([]);
    expect(
      TimeTrial.parse({ ...base, altitudeM: 1600, tempC: 24, dewPointC: 12, note: 'track' }),
    ).toMatchObject({ altitudeM: 1600, tempC: 24, dewPointC: 12, note: 'track' });
  });

  it('rejects efforts outside 1500 m-44.3 km and 3.5-300 min, and bad dates', () => {
    for (const over of [
      { distanceM: 1499 },
      { distanceM: 44_301 },
      { timeSec: 209 },
      { timeSec: 18_001 },
      { date: '2026-02-30' },
      { id: '' },
    ]) {
      expect(TimeTrial.safeParse({ ...base, ...over }).success, JSON.stringify(over)).toBe(false);
    }
  });
});
