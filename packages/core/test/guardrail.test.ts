import type {
  CoachContext,
  PlanPhase,
  PlanWeek,
  Readiness,
  TrainingPlan,
  WorkoutSuggestion,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  enforceNextWorkoutReadiness,
  makeSession,
  proposeNextWorkout,
  QUALITY_TYPES,
  repairPlan,
  validateNextWorkout,
  validatePlan,
} from '../src/coach/index';
import { DEMO_PROFILE } from '../src/fixtures';
import { tooFastPlan, tooFastRuns } from './disruptions.fixtures';

const THRESHOLD = 3.33;

/** Build a single-session-per-day week from `[day, session]` tuples. */
function week(
  weekNumber: number,
  phase: PlanPhase,
  sessions: [number, WorkoutSuggestion][],
): PlanWeek {
  return {
    weekNumber,
    phase,
    focus: 'test',
    days: sessions.map(([day, s]) => ({ day, sessions: [s] })),
  };
}

function plan(weeks: PlanWeek[]): TrainingPlan {
  return {
    id: 'test-plan',
    createdAt: '2026-07-09T00:00:00Z',
    goal: { distance: '10k' },
    startDate: '2026-07-13',
    weeks,
  };
}

const rest = (day: number) =>
  [day, makeSession('rest', 0, THRESHOLD)] as [number, WorkoutSuggestion];
const easy = (day: number, min: number) =>
  [day, makeSession('easy', min, THRESHOLD)] as [number, WorkoutSuggestion];
const long = (day: number, min: number) =>
  [day, makeSession('long', min, THRESHOLD)] as [number, WorkoutSuggestion];
const tempo = (day: number, min: number) =>
  [day, makeSession('tempo', min, THRESHOLD)] as [number, WorkoutSuggestion];
const threshold = (day: number, min: number) =>
  [day, makeSession('threshold', min, THRESHOLD)] as [number, WorkoutSuggestion];

const SEED = { seedCtl: 0, seedAtl: 0, experienceLevel: 'intermediate' as const };

describe('guardrail — CTL ramp cap (GOAL §7)', () => {
  // Two heavy build weeks starting from zero fitness: CTL rises far faster than
  // the 5.5 pt/week cap for an intermediate athlete.
  const heavyWeek = (n: number) =>
    week(n, 'build', [
      rest(1),
      threshold(2, 90),
      easy(3, 60),
      tempo(4, 80),
      rest(5),
      easy(6, 60),
      long(7, 150),
    ]);
  const overload = plan([heavyWeek(1), heavyWeek(2)]);

  it('flags a week whose CTL rise exceeds the cap', () => {
    const v = validatePlan(overload, SEED);
    expect(v.valid).toBe(false);
    const ramp = v.violations.filter((x) => x.rule === 'ramp');
    expect(ramp.length).toBeGreaterThan(0);
    expect(ramp[0].severity).toBe('error');
  });

  it('repairs the over-ramp by scaling quality/long volume down', () => {
    const repaired = repairPlan(overload, SEED);
    expect(repaired.fixed.some((f) => f.rule === 'ramp')).toBe(true);
    const after = validatePlan(repaired.plan, SEED);
    expect(after.violations.some((x) => x.rule === 'ramp')).toBe(false);
  });

  it('falls back to the week-over-week TSS ratio when no seed is provided', () => {
    // Week 2 jumps far more than 35% over week 1 — flagged without any seed.
    const spike = plan([
      week(1, 'build', [rest(1), easy(2, 40), rest(3), easy(4, 40), rest(5), rest(6), long(7, 45)]),
      week(2, 'build', [
        rest(1),
        threshold(2, 90),
        easy(3, 60),
        tempo(4, 80),
        rest(5),
        easy(6, 60),
        long(7, 150),
      ]),
    ]);
    const v = validatePlan(spike);
    expect(v.violations.some((x) => x.rule === 'ramp')).toBe(true);
  });
});

describe('guardrail — the ramp cut keeps the long run the longest (#1223)', () => {
  const light = week(1, 'build', [rest(1), easy(2, 40), easy(4, 40), easy(6, 40), long(7, 45)]);
  const minutes = (w: PlanWeek) =>
    w.days.map((d) => Math.round((d.sessions[0].targetDurationSec ?? 0) / 60));
  const typeOn = (w: PlanWeek, day: number) => w.days.find((d) => d.day === day)?.sessions[0].type;

  it('spreads the cut over the easy runs instead of cutting the long run below them', () => {
    const heavy = week(2, 'build', [
      rest(1),
      easy(2, 50),
      easy(3, 45),
      threshold(4, 40),
      easy(5, 50),
      long(7, 120),
    ]);
    const before = plan([light, heavy]);
    const { plan: after, fixed } = repairPlan(before);
    expect(fixed.map((f) => f.rule)).toContain('ramp');
    expect(validatePlan(after).valid).toBe(true);
    const cut = after.weeks[1];
    expect(typeOn(cut, 7)).toBe('long');
    const [, a, b, , c, last] = minutes(cut);
    expect(last).toBeGreaterThanOrEqual(Math.max(a, b, c));
    minutes(cut).forEach((m, i) => {
      expect(m).toBeLessThanOrEqual(minutes(heavy)[i]);
    });
  });

  it('makes a long run that is not the longest an easy run of its length', () => {
    const heavy = week(2, 'build', [rest(1), easy(2, 80), easy(4, 80), easy(5, 50), long(7, 60)]);
    const { plan: after } = repairPlan(plan([light, heavy]));
    expect(validatePlan(after).valid).toBe(true);
    const cut = after.weeks[1];
    expect(typeOn(cut, 7)).toBe('easy');
    expect(cut.days.at(-1)?.sessions[0].rationale).toContain('too light for a long run');
    expect(minutes(cut).at(-1)).toBeLessThan(60);
  });

  it('goes on until the long run keeps to its share of a week the cut made smaller', () => {
    const ctx = { recentRuns: tooFastRuns() };
    const before = tooFastPlan();
    expect(validatePlan(before, ctx).valid).toBe(false);
    const { plan: after } = repairPlan(before, ctx);
    expect(validatePlan(after, ctx).violations.filter((v) => v.severity === 'error')).toEqual([]);
    const metres = (w: PlanWeek) =>
      w.days.flatMap((d) => d.sessions).reduce((sum, s) => sum + (s.targetDistanceM ?? 0), 0);
    after.weeks.forEach((w, i) => {
      expect(metres(w)).toBeLessThanOrEqual(metres(before.weeks[i]) + 1);
    });
  });

  it('cuts no further when more passes do not help', () => {
    // The race is the longest run, which nothing may cut: the easy runs shrink for 5 passes and no more.
    const race = week(2, 'taper', [
      rest(1),
      easy(2, 40),
      rest(3),
      easy(4, 40),
      rest(5),
      rest(6),
      [7, makeSession('race', 100, THRESHOLD)],
    ]);
    const before = { ...plan([light, race]), methodology: 'daniels' as const };
    const { plan: after, fixed } = repairPlan(before);
    expect(validatePlan(after).valid).toBe(false);
    expect(fixed.filter((f) => f.rule === 'long_run_cap')).toHaveLength(5);
    expect(after.weeks[1].days[6]).toEqual(before.weeks[1].days[6]);
    expect(Math.min(...minutes(after.weeks[1]).filter((m) => m > 0))).toBeGreaterThan(10);
  });
});

describe('guardrail — back-to-back-hard downgrade uses the athlete anchor', () => {
  // A fast athlete whose real threshold (4.0 m/s) is far from the 3.0 default.
  const FAST = 4.0;
  const bad = plan([
    week(1, 'build', [
      rest(1),
      [2, makeSession('threshold', 50, FAST)],
      [3, makeSession('interval', 50, FAST)], // hard on consecutive days
      rest(4),
      [5, makeSession('easy', 40, FAST)],
      [6, makeSession('easy', 40, FAST)],
      rest(7),
    ]),
  ]);

  it('paces the downgraded easy day off the recovered threshold, not the 3.0 default', () => {
    const repaired = repairPlan(bad);
    const day3 = repaired.plan.weeks[0].days.find((d) => d.day === 3);
    expect(day3?.sessions[0].type).toBe('easy');

    // Pace/distance if computed from the athlete's real 4.0 m/s anchor (the
    // threshold is recovered from the session's rounded pace, so distance is
    // within rounding of the exact-anchor value).
    const anchored = makeSession('easy', 50, FAST);
    const buggyDefault = makeSession('easy', 50, 3.0);
    expect(day3?.sessions[0].targetPaceSecPerKm).toBe(anchored.targetPaceSecPerKm);
    expect(
      Math.abs((day3?.sessions[0].targetDistanceM ?? 0) - (anchored.targetDistanceM ?? 0)),
    ).toBeLessThan((anchored.targetDistanceM ?? 0) * 0.01);
    // Sanity: the (buggy) 3.0-default pace/distance would have been clearly off.
    expect(day3?.sessions[0].targetPaceSecPerKm).not.toBe(buggyDefault.targetPaceSecPerKm);
    expect(day3?.sessions[0].targetDistanceM ?? 0).toBeGreaterThan(
      buggyDefault.targetDistanceM ?? 0,
    );
  });
});

describe('guardrail — weekly rest minimum', () => {
  const noRest = plan([
    week(1, 'base', [
      easy(1, 40),
      easy(2, 40),
      easy(3, 40),
      easy(4, 40),
      easy(5, 40),
      easy(6, 40),
      easy(7, 30),
    ]),
  ]);

  it('flags a week with no rest day as an error', () => {
    const v = validatePlan(noRest);
    expect(v.valid).toBe(false);
    expect(v.violations.some((x) => x.rule === 'rest_minimum' && x.severity === 'error')).toBe(
      true,
    );
  });

  it('repairs it by converting the lowest-load day to rest', () => {
    const repaired = repairPlan(noRest);
    expect(repaired.fixed.some((f) => f.rule === 'rest_minimum')).toBe(true);
    const after = validatePlan(repaired.plan);
    expect(after.violations.some((x) => x.rule === 'rest_minimum')).toBe(false);
    // The 30-min day (lowest load) became the rest day.
    const restDay = repaired.plan.weeks[0].days.find((d) => d.sessions[0].type === 'rest');
    expect(restDay?.day).toBe(7);
  });
});

describe('guardrail — long-run cap', () => {
  const bigLong = plan([
    week(1, 'base', [rest(1), easy(2, 30), easy(3, 30), rest(4), rest(5), rest(6), long(7, 180)]),
  ]);

  it('flags a long run over the volume fraction', () => {
    const v = validatePlan(bigLong);
    expect(v.valid).toBe(false);
    expect(v.violations.some((x) => x.rule === 'long_run_cap' && x.severity === 'error')).toBe(
      true,
    );
  });

  it('repairs it by shrinking the long run under the cap', () => {
    const repaired = repairPlan(bigLong);
    expect(repaired.fixed.some((f) => f.rule === 'long_run_cap')).toBe(true);
    const after = validatePlan(repaired.plan);
    expect(after.violations.some((x) => x.rule === 'long_run_cap')).toBe(false);
  });
});

describe('guardrail — unrepairable plan is rejected', () => {
  // All-easy overload for a beginner (cap 4): the ramp repairer only scales
  // quality/long volume, so there is nothing it can trim — it stays invalid.
  const easyOverload = plan([
    week(1, 'build', [
      easy(1, 90),
      easy(2, 90),
      easy(3, 90),
      rest(4),
      easy(5, 90),
      easy(6, 90),
      rest(7),
    ]),
  ]);
  const beginnerSeed = { seedCtl: 0, seedAtl: 0, experienceLevel: 'beginner' as const };

  it('reports valid:false after an unsuccessful repair', () => {
    expect(validatePlan(easyOverload, beginnerSeed).valid).toBe(false);
    const repaired = repairPlan(easyOverload, beginnerSeed);
    const after = validatePlan(repaired.plan, beginnerSeed);
    expect(after.valid).toBe(false);
    expect(after.violations.some((x) => x.rule === 'ramp')).toBe(true);
  });
});

describe('AUD-004 guardrail hardening', () => {
  const S = {
    rest: (d: number): [number, WorkoutSuggestion] => [d, makeSession('rest', 0, THRESHOLD)],
    easy: (d: number, m = 40): [number, WorkoutSuggestion] => [
      d,
      makeSession('easy', m, THRESHOLD),
    ],
    rec: (d: number, m = 30): [number, WorkoutSuggestion] => [
      d,
      makeSession('recovery', m, THRESHOLD),
    ],
    int: (d: number, m = 50): [number, WorkoutSuggestion] => [
      d,
      makeSession('interval', m, THRESHOLD),
    ],
    thr: (d: number, m = 50): [number, WorkoutSuggestion] => [
      d,
      makeSession('threshold', m, THRESHOLD),
    ],
    long: (d: number, m = 70): [number, WorkoutSuggestion] => [
      d,
      makeSession('long', m, THRESHOLD),
    ],
  };

  const acrossWeeks = plan([
    week(1, 'build', [S.rest(1), S.easy(2), S.easy(3), S.easy(4), S.rest(5), S.easy(6), S.int(7)]),
    week(2, 'build', [S.thr(1), S.easy(2), S.easy(3), S.rest(4), S.easy(5), S.rest(6), S.long(7)]),
  ]);

  it('flags hard sessions on week N day 7 and week N+1 day 1', () => {
    const v = validatePlan(acrossWeeks);
    expect(v.valid).toBe(false);
    const b2b = v.violations.filter((x) => x.rule === 'back_to_back_hard');
    expect(b2b).toHaveLength(1);
    expect(b2b[0].weekNumber).toBe(2);
    expect(b2b[0].message).toMatch(/week 1 day 7 & week 2 day 1/);
  });

  it('repairs a cross-week back-to-back by easing day 1 of the later week', () => {
    const { plan: repaired, fixed } = repairPlan(acrossWeeks);
    expect(fixed.some((f) => f.rule === 'back_to_back_hard' && f.weekNumber === 2)).toBe(true);
    const day1 = repaired.weeks[1].days.find((d) => d.day === 1);
    expect(day1?.sessions[0].type).toBe('easy');
    expect(validatePlan(repaired).violations.some((x) => x.rule === 'back_to_back_hard')).toBe(
      false,
    );
    // Input untouched.
    expect(acrossWeeks.weeks[1].days[0].sessions[0].type).toBe('threshold');
  });

  it('does not flag non-consecutive weeks (week 1 day 7 then week 3 day 1)', () => {
    const p = plan([
      week(1, 'build', [
        S.rest(1),
        S.easy(2),
        S.easy(3),
        S.easy(4),
        S.rest(5),
        S.easy(6),
        S.int(7),
      ]),
      week(3, 'build', [
        S.thr(1),
        S.easy(2),
        S.easy(3),
        S.rest(4),
        S.easy(5),
        S.rest(6),
        S.long(7),
      ]),
    ]);
    expect(validatePlan(p).violations.some((x) => x.rule === 'back_to_back_hard')).toBe(false);
  });

  it('a week of daily recovery runs fails rest_minimum (recovery is not rest)', () => {
    const p = plan([
      week(1, 'recovery', [S.rec(1), S.rec(2), S.rec(3), S.rec(4), S.rec(5), S.rec(6), S.rec(7)]),
    ]);
    const v = validatePlan(p);
    expect(v.violations.some((x) => x.rule === 'rest_minimum')).toBe(true);
    const { plan: repaired } = repairPlan(p);
    expect(validatePlan(repaired).violations.some((x) => x.rule === 'rest_minimum')).toBe(false);
    expect(repaired.weeks[0].days.some((d) => d.sessions[0].type === 'rest')).toBe(true);
  });

  it('an empty day still counts as rest', () => {
    const p = plan([
      {
        weekNumber: 1,
        phase: 'base',
        focus: 'test',
        days: [
          { day: 1, sessions: [] },
          ...[2, 3, 4].map((d) => ({ day: d, sessions: [S.easy(d)[1]] })),
        ],
      },
    ]);
    expect(validatePlan(p).violations.some((x) => x.rule === 'rest_minimum')).toBe(false);
  });

  it('a race session is exempt from the long-run cap', () => {
    const raceWeek = plan([
      week(1, 'taper', [
        S.rest(1),
        S.thr(2, 30),
        S.easy(3, 30),
        S.rest(4),
        S.easy(5, 25),
        S.rest(6),
        [7, makeSession('race', 210, THRESHOLD)],
      ]),
    ]);
    const v = validatePlan(raceWeek);
    expect(v.violations.some((x) => x.rule === 'long_run_cap')).toBe(false);
    expect(v.valid).toBe(true);
  });
});

describe('RACE-023 guardrail — low readiness never yields a hard session', () => {
  const low: Readiness = {
    score: 55,
    level: 'low',
    reasons: ['Resting HR 58 bpm is 8 bpm above your 30-day baseline of 50 bpm.'],
    insufficientData: false,
  };
  const veryLow: Readiness = { ...low, score: 20 };
  const recent = (tss: number, durationSec: number, distanceKm = 8) => ({
    date: '2026-07-08',
    name: 'Run',
    sportType: 'run' as const,
    distanceKm,
    durationSec,
    tss,
    loadMethod: 'rtss' as const,
  });
  const dist = (hardPct: number) => ({
    easySec: 0,
    moderateSec: 0,
    hardSec: 0,
    easyPct: 100 - hardPct,
    moderatePct: 0,
    hardPct,
  });

  // Every branch of proposeNextWorkout: fresh / tired, every ACWR flag, every
  // plan phase, with and without a hard last session or a recent long run.
  const contexts: CoachContext[] = [];
  for (const tsb of [15, 0, -5, -11, -15, -26, -40])
    for (const flag of ['low', 'ok', 'high', 'very_high'] as const)
      for (const planPhase of [undefined, 'base', 'build', 'peak', 'taper'] as const)
        for (const hardPct of [0, 10, 30])
          for (const recentActivities of [[], [recent(90, 3600, 12)], [recent(40, 3000, 16)]])
            contexts.push({
              generatedAt: '2026-07-09T00:00:00Z',
              profile: DEMO_PROFILE,
              fitness: { date: '2026-07-08', ctl: 40, atl: 40 - tsb, tsb },
              acwr: { date: '2026-07-08', acwr: 1, acuteLoad: 40, chronicLoad: 40, flag },
              weeklyDistribution: dist(hardPct),
              recentActivities,
              ...(planPhase ? { planPhase } : {}),
            });

  it('proposeNextWorkout returns only easy/recovery across every branch when readiness is low', () => {
    for (const ctx of contexts) {
      for (const readiness of [low, veryLow]) {
        const w = proposeNextWorkout({ ...ctx, readiness }, DEMO_PROFILE);
        expect(QUALITY_TYPES.has(w.type)).toBe(false);
        expect(w.type).not.toBe('long');
        expect(validateNextWorkout(w, readiness)).toEqual([]);
      }
    }
  });

  it('the same contexts DO produce hard sessions without low readiness (the guard does the work)', () => {
    const types = new Set(contexts.map((c) => proposeNextWorkout(c, DEMO_PROFILE).type));
    expect([...types].some((t) => QUALITY_TYPES.has(t))).toBe(true);
    const moderate: Readiness = { ...low, score: 65, level: 'moderate' };
    const unknown: Readiness = { ...low, score: 50, level: 'unknown', insufficientData: true };
    for (const ctx of contexts) {
      expect(proposeNextWorkout({ ...ctx, readiness: moderate }, DEMO_PROFILE)).toEqual(
        proposeNextWorkout(ctx, DEMO_PROFILE),
      );
      expect(proposeNextWorkout({ ...ctx, readiness: unknown }, DEMO_PROFILE)).toEqual(
        proposeNextWorkout(ctx, DEMO_PROFILE),
      );
    }
  });

  it('very low readiness (< 40) gets recovery, low gets a short easy run', () => {
    const fresh = contexts[0] as CoachContext;
    expect(proposeNextWorkout({ ...fresh, readiness: veryLow }, DEMO_PROFILE).type).toBe(
      'recovery',
    );
    expect(proposeNextWorkout({ ...fresh, readiness: low }, DEMO_PROFILE)).toMatchObject({
      type: 'easy',
      targetDurationSec: 2400,
    });
  });

  it('validateNextWorkout rejects every hard type and the long run under low readiness only', () => {
    for (const type of ['tempo', 'threshold', 'interval', 'repetition', 'race', 'long'] as const) {
      const s = makeSession(type, 50, THRESHOLD);
      expect(validateNextWorkout(s, low).map((v) => v.rule)).toEqual(['readiness-low-no-hard']);
      expect(validateNextWorkout(s, { ...low, level: 'moderate', score: 65 })).toEqual([]);
      expect(validateNextWorkout(s, undefined)).toEqual([]);
    }
    for (const type of ['easy', 'recovery', 'rest', 'cross_training'] as const) {
      expect(validateNextWorkout(makeSession(type, 30, THRESHOLD), low)).toEqual([]);
    }
  });

  it('enforceNextWorkoutReadiness swaps a hard session for easy at the same anchor', () => {
    const hard = makeSession('interval', 50, THRESHOLD, { date: '2026-07-09' });
    const out = enforceNextWorkoutReadiness(hard, low);
    expect(out).toMatchObject({ type: 'easy', date: '2026-07-09', targetDurationSec: 2400 });
    expect(out.targetPaceSecPerKm).toBe(makeSession('easy', 40, THRESHOLD).targetPaceSecPerKm);
    expect(out.rationale).toMatch(/readiness is low \(55\/100\)/);
    expect(validateNextWorkout(out, low)).toEqual([]);
    expect(enforceNextWorkoutReadiness(hard, undefined)).toBe(hard);
  });
});
