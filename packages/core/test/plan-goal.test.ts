import { AthleteProfile, RaceGoal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  CustomDistanceM,
  demoPlanGoalAssessment,
  GoalTimeSec,
  planGoalAssessment,
  resolvePlanGoal,
} from '../src/plan-goal';

const NOW = '2026-07-09T00:00:00Z';

describe('resolvePlanGoal (PLAN-025)', () => {
  it('names the goal after the new race when the race changes (#865)', () => {
    const stored = RaceGoal.parse({ distance: '10k', name: '10k', goalTimeSec: 2700 });
    expect(
      resolvePlanGoal(stored, { today: '2026-09-01', build: false, race: 'marathon' }),
    ).toEqual({
      goal: { distance: 'marathon', name: 'marathon' },
    });
    expect(resolvePlanGoal(stored, { today: '2026-09-01', build: true })).toMatchObject({
      goal: { distance: '10k', name: '10k' },
    });
  });

  it('keeps a stored name while the race stays the same (#865)', () => {
    const stored = RaceGoal.parse({ distance: 'half', name: 'Lisbon Half' });
    expect(
      resolvePlanGoal(stored, { today: '2026-09-01', build: false, race: 'half' }),
    ).toMatchObject({
      goal: { distance: 'half', name: 'Lisbon Half' },
    });
    const custom = RaceGoal.parse({
      distance: 'custom',
      name: 'Trail 15',
      customDistanceM: 15_000,
    });
    expect(
      resolvePlanGoal(custom, {
        today: '2026-09-01',
        build: false,
        race: 'custom',
        customDistanceM: 21_000,
      }),
    ).toMatchObject({ goal: { name: 'custom', customDistanceM: 21_000 } });
  });

  it('defaults to a 10k with no goal time', () => {
    expect(resolvePlanGoal(null, { today: '2026-09-01', build: false })).toEqual({
      goal: { distance: '10k', name: '10k' },
    });
  });

  it('takes the goal time and custom distance from the request', () => {
    const r = resolvePlanGoal(null, {
      today: '2026-09-01',
      build: false,
      race: 'custom',
      customDistanceM: 15_000,
      goalTimeSec: 3900,
      date: '2026-10-01',
    });
    expect(r).toEqual({
      goal: {
        distance: 'custom',
        name: 'custom',
        customDistanceM: 15_000,
        goalTimeSec: 3900,
        date: '2026-10-01',
      },
    });
  });

  it('keeps the stored goal time and custom distance when the request leaves them out', () => {
    const stored = RaceGoal.parse({
      distance: 'custom',
      name: 'Bridge run',
      customDistanceM: 15_000,
      goalTimeSec: 3900,
      date: '2026-10-01',
    });
    expect(resolvePlanGoal(stored, { today: '2026-09-01', build: false })).toEqual({
      goal: stored,
    });
    // Same race named explicitly: still kept.
    expect(resolvePlanGoal(stored, { today: '2026-09-01', build: false, race: 'custom' })).toEqual({
      goal: stored,
    });
    // A new goal time replaces the stored one; the distance stays.
    const r = resolvePlanGoal(stored, { today: '2026-09-01', build: false, goalTimeSec: 3800 });
    expect(r).toEqual({ goal: { ...stored, goalTimeSec: 3800 } });
  });

  it('does not carry a goal time onto a different race', () => {
    const stored = RaceGoal.parse({ distance: '10k', goalTimeSec: 2460 });
    const r = resolvePlanGoal(stored, { today: '2026-09-01', build: false, race: 'marathon' });
    expect('goal' in r && r.goal.goalTimeSec).toBe(undefined);
    const custom = RaceGoal.parse({ distance: 'custom', customDistanceM: 15_000, goalTimeSec: 1 });
    const moved = resolvePlanGoal(custom, {
      today: '2026-09-01',
      build: false,
      customDistanceM: 16_000,
    });
    expect(moved).toEqual({
      goal: { distance: 'custom', name: 'custom', customDistanceM: 16_000 },
    });
  });

  it('refuses a custom race without a distance and a distance on a standard race', () => {
    expect(
      resolvePlanGoal(null, { today: '2026-09-01', build: false, race: 'custom' }),
    ).toMatchObject({
      code: 'custom-needs-distance',
    });
    expect(
      resolvePlanGoal(null, {
        today: '2026-09-01',
        build: false,
        race: '10k',
        customDistanceM: 15_000,
      }),
    ).toMatchObject({ code: 'distance-needs-custom' });
  });

  it('refuses goal fields on a build plan and leaves the build goal date-less', () => {
    expect(
      resolvePlanGoal(null, { today: '2026-09-01', build: true, goalTimeSec: 2460 }),
    ).toMatchObject({
      code: 'build-has-no-race',
    });
    const stored = RaceGoal.parse({ distance: 'half', date: '2026-10-01', goalTimeSec: 6000 });
    expect(resolvePlanGoal(stored, { today: '2026-09-01', build: true })).toEqual({
      goal: { distance: 'half', name: 'half' },
    });
  });

  it('drops a stored race date that has passed or belongs to another race (#1165)', () => {
    const stored = RaceGoal.parse({ distance: 'marathon', date: '2026-09-06' });
    const dateOf = (today: string, race?: 'marathon' | 'half', date?: string) => {
      const r = resolvePlanGoal(stored, { build: false, today, race, date });
      return 'goal' in r ? r.goal.date : r.code;
    };
    expect(dateOf('2026-09-06')).toBe('2026-09-06');
    expect(dateOf('2026-09-07')).toBe(undefined);
    expect(dateOf('2026-08-01', 'half')).toBe(undefined);
    expect(dateOf('2026-08-01', 'half', '2026-10-04')).toBe('2026-10-04');
    expect(dateOf('2026-10-01', 'half', '2026-09-30')).toBe('race-in-the-past');
  });

  it('bounds the inputs', () => {
    expect(GoalTimeSec.safeParse(2460).success).toBe(true);
    expect(GoalTimeSec.safeParse(0).success).toBe(false);
    expect(GoalTimeSec.safeParse(12.5).success).toBe(false);
    expect(CustomDistanceM.safeParse(15_000).success).toBe(true);
    expect(CustomDistanceM.safeParse(-1).success).toBe(false);
  });
});

describe('resolvePlanGoal preferences (PLAN-026)', () => {
  const stored = RaceGoal.parse({
    distance: '10k',
    preferences: { runDaysPerWeek: 4, longRunDay: 6, unavailableDays: [3] },
  });

  it('merges the request over the stored preferences, field by field', () => {
    const r = resolvePlanGoal(stored, {
      today: '2026-09-01',
      build: false,
      preferences: { runDaysPerWeek: 6 },
    });
    expect(r).toMatchObject({
      goal: {
        preferences: { runDaysPerWeek: 6, longRunDay: 6, unavailableDays: [3], units: 'km' },
      },
    });
    const build = resolvePlanGoal(stored, {
      today: '2026-09-01',
      build: true,
      preferences: { longRunDay: 7 },
    });
    expect(build).toMatchObject({ goal: { preferences: { runDaysPerWeek: 4, longRunDay: 7 } } });
  });

  it('fills the defaults when nothing is stored, and keeps the stored ones when nothing is asked', () => {
    expect(
      resolvePlanGoal(null, { today: '2026-09-01', build: false, preferences: { longRunDay: 1 } }),
    ).toMatchObject({
      goal: { preferences: { runDaysPerWeek: 5, longRunDay: 1, units: 'km' } },
    });
    expect(resolvePlanGoal(stored, { today: '2026-09-01', build: false })).toMatchObject({
      goal: { preferences: stored.preferences },
    });
    const none = resolvePlanGoal(null, { today: '2026-09-01', build: false });
    expect('goal' in none && none.goal.preferences).toBeUndefined();
  });

  it('refuses invalid preferences and a week with fewer than 3 days to run', () => {
    expect(
      resolvePlanGoal(null, {
        today: '2026-09-01',
        build: false,
        preferences: { runDaysPerWeek: 9 },
      }),
    ).toMatchObject({ code: 'invalid-preferences' });
    expect(
      resolvePlanGoal(null, {
        today: '2026-09-01',
        build: false,
        preferences: { unavailableDays: [1, 2, 3, 4, 5] },
      }),
    ).toMatchObject({ code: 'invalid-preferences', error: expect.stringContaining('at least 3') });
  });
});

describe('planGoalAssessment (PLAN-025)', () => {
  it('suggests the predicted time when the goal is unrealistic', () => {
    const goal = RaceGoal.parse({ distance: '10k', goalTimeSec: 2460 });
    expect(demoPlanGoalAssessment(goal, NOW)).toMatchObject({
      rating: 'unrealistic',
      // PLAN-005: the fused median, not the raw VDOT time (2600).
      predictedTimeSec: 2589,
      gapSec: 129,
      requiredVdot: 50.5,
      suggestedGoalSec: 2589,
    });
  });

  it('has no suggestion for a realistic goal, and a reason when there is no goal time', () => {
    const ok = demoPlanGoalAssessment(RaceGoal.parse({ distance: '10k', goalTimeSec: 3600 }), NOW);
    expect(ok.rating).toBe('realistic');
    expect(ok.suggestedGoalSec).toBeUndefined();
    const none = demoPlanGoalAssessment(RaceGoal.parse({ distance: '10k' }), NOW);
    expect(none).toMatchObject({ rating: null, reason: expect.any(String) });
    expect(demoPlanGoalAssessment(null, NOW).rating).toBeNull();
  });

  it('rates a custom distance against the anchors', () => {
    const goal = RaceGoal.parse({ distance: 'custom', customDistanceM: 15_000, goalTimeSec: 4500 });
    const a = planGoalAssessment(goal, {
      profile: AthleteProfile.parse({ vdot: 45 }),
      asOfDate: NOW,
    });
    expect(a.goalDistanceM).toBe(15_000);
    expect(a.rating).not.toBeNull();
  });
});
