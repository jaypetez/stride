/**
 * Guardrail test for the option for longer marathon long runs (#1219, AGENTS.md
 * rule 2). Off, nothing changes. On, only the marked long runs grow, inside
 * their own limits; the single-run rule, rest days, spacing and the taper hold.
 */
import type { PlanWeek, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildDanielsPlan,
  CAP_RULES,
  CAP_TOLERANCE_M,
  type DanielsPlanParams,
  danielsVolumeCaps,
  EXTRA_LONG_RUN_FRACTION,
  EXTRA_LONG_RUN_MAX_M,
  EXTRA_LONG_RUN_MAX_SEC,
  EXTRA_LONG_RUN_MIN_M,
  EXTRA_LONG_RUN_NEXT_WEEK_FRACTION,
  EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE,
  EXTRA_LONG_RUN_WEEKS_OUT,
  type ExtraLongRunCheck,
  easeWeeksAfterLongRuns,
  extraLongRunRefusal,
  LONG_RUN_MAX_SEC,
  longRunLimits,
  makeSession,
  repairPlan,
  singleRunLimitM,
  validateDanielsCaps,
  validateDanielsPlan,
  validateDanielsTaper,
  weekIntensityVsCaps,
} from '../src/coach/index';
import { addDays } from '../src/science/index';

const START = '2026-03-02';

function params(o: {
  km: number;
  vdot: number;
  weeks?: number;
  runDays?: number;
  longest?: number;
  on?: boolean;
  /** A plan under way or a trained runner; a new plan starts with base weeks. */
  trained?: boolean;
  over?: Partial<DanielsPlanParams>;
}): DanielsPlanParams {
  const weeks = o.weeks ?? 18;
  return {
    goal: { distance: 'marathon', date: addDays(START, weeks * 7 - 1) },
    preferences: {
      runDaysPerWeek: o.runDays ?? 5,
      longRunDay: 7,
      ...(o.on === false ? {} : { extraLongRuns: true }),
    },
    vdot: o.vdot,
    recentWeeklyKm: o.km,
    longestRecentRunM: (o.longest ?? o.km * 0.3) * 1000,
    startDate: START,
    weeks,
    asOf: START,
    planId: 'p',
    ...(o.trained ? { entry: { skipPhaseI: true } } : {}),
    ...o.over,
  };
}

const runsOf = (w: PlanWeek): WorkoutSuggestion[] =>
  w.days.flatMap((d) => d.sessions).filter((s) => s.type !== 'rest' && s.type !== 'race');
const m = (s?: WorkoutSuggestion) => s?.targetDistanceM ?? 0;
const longOf = (w: PlanWeek) => runsOf(w).find((s) => s.type === 'long');
const weekM = (w: PlanWeek) => runsOf(w).reduce((a, s) => a + m(s), 0);

describe('longer marathon long runs (#1219)', () => {
  const kms = [55, 60, 75, 90, 120];
  const cases = kms.flatMap((km) =>
    [38, 45, 52, 60].flatMap((vdot) =>
      [4, 5, 7].flatMap((runDays) =>
        [12, 14, 18, 22].flatMap((weeks) =>
          [false, true].map((trained) => ({ km, vdot, runDays, weeks, trained, longest: 22 })),
        ),
      ),
    ),
  );

  it.each(cases)('$km km, VDOT $vdot, $runDays days, $weeks weeks, trained $trained', (c) => {
    const today = buildDanielsPlan(params({ ...c, on: false }));
    const asked = buildDanielsPlan(params(c));
    const { plan } = asked;
    expect(asked.extraLongRuns).toBeDefined();
    expect(today.extraLongRuns).toBeUndefined();
    if (!asked.extraLongRuns?.on) {
      // Refused: today's plan, byte for byte, with a reason.
      expect(JSON.stringify(plan)).toBe(JSON.stringify(today.plan));
      expect(asked.extraLongRuns?.reason).toBeTruthy();
      return;
    }
    const n = plan.weeks.length;
    expect(validateDanielsPlan(plan, asked.guardrailContext).valid).toBe(true);
    expect(validateDanielsTaper(plan).filter((v) => v.severity === 'error')).toEqual([]);

    const marked = plan.weeks.filter((w) => w.extraLongRun);
    const real = marked.filter((w) => m(longOf(w)) >= EXTRA_LONG_RUN_MIN_M);
    expect(real.length).toBeGreaterThanOrEqual(1);
    expect(real.length).toBeLessThanOrEqual(3);
    for (const w of real) expect(EXTRA_LONG_RUN_WEEKS_OUT).toContain(n - w.weekNumber + 1);
    for (const w of marked) {
      const long = longOf(w);
      expect(m(long)).toBeLessThanOrEqual(EXTRA_LONG_RUN_MAX_M);
      expect(long?.targetDurationSec ?? 0).toBeLessThanOrEqual(EXTRA_LONG_RUN_MAX_SEC);
      expect(m(long)).toBeLessThanOrEqual(weekM(w) * EXTRA_LONG_RUN_FRACTION + CAP_TOLERANCE_M);
      expect(long?.rationale).toContain('You asked for longer long runs');
      // An easier week follows.
      const next = plan.weeks[w.weekNumber] as PlanWeek;
      expect(weekM(next)).toBeLessThanOrEqual(weekM(w) * 0.9 + 100);
      expect(m(longOf(next))).toBeLessThan(m(long));
      // Never next to a hard session.
      const all = plan.weeks.flatMap((x) => x.days.flatMap((d) => d.sessions));
      const at = all.indexOf(long as WorkoutSuggestion);
      for (const s of [all[at - 1], all[at + 1]]) {
        expect(['rest', 'easy', 'recovery', undefined]).toContain(s?.type);
      }
    }
    // Every other week is inside the normal limits.
    for (const w of plan.weeks.filter((x) => !x.extraLongRun)) {
      expect(m(longOf(w))).toBeLessThanOrEqual(danielsVolumeCaps(weekM(w)).longM + CAP_TOLERANCE_M);
      expect(longOf(w)?.targetDurationSec ?? 0).toBeLessThanOrEqual(LONG_RUN_MAX_SEC);
    }
    // The other runs are held to +10% as if the longer long runs were normal ones.
    const normal: Array<{ day: number; m: number }> = [{ day: -1, m: c.longest * 1000 }];
    for (const w of plan.weeks) {
      const caps = danielsVolumeCaps(weekM(w));
      w.days.forEach((d, i) => {
        const day = (w.weekNumber - 1) * 7 + i;
        for (const s of d.sessions.filter((x) => x.type !== 'rest' && x.type !== 'race')) {
          const extra = w.extraLongRun === true && s.type === 'long';
          const before = normal.filter((r) => r.day < day && r.day >= day - 30).map((r) => r.m);
          const limit = singleRunLimitM(Math.max(0, ...before));
          if (!extra) expect(m(s)).toBeLessThanOrEqual(limit + CAP_TOLERANCE_M);
          normal.push({ day, m: extra ? Math.min(m(s), caps.longM, limit) : m(s) });
        }
      });
    }
    // The taper is today's, week for week.
    expect(plan.weeks.slice(-3)).toEqual(today.plan.weeks.slice(-3));
  });

  it('is refused at 50 km a week and at a pace of 7:00, and on at 60 and 75 km', () => {
    const of = (km: number, vdot: number) =>
      buildDanielsPlan(params({ km, vdot })).extraLongRuns?.refusal ?? 'on';
    expect(of(50, 50)).toBe('weekly_km');
    expect(of(75, 37.4)).toBe('over_time');
    expect(of(60, 50)).toBe('on');
    expect(of(75, 50)).toBe('on');
  });

  it('asks for nothing when off: absent and false build the same weeks', () => {
    const off = buildDanielsPlan(params({ km: 75, vdot: 50, on: false }));
    const no = buildDanielsPlan(
      params({
        km: 75,
        vdot: 50,
        over: { preferences: { runDaysPerWeek: 5, longRunDay: 7, extraLongRuns: false } },
      }),
    );
    expect(no).toEqual(off);
  });

  it('gives no longer run in the first weeks of a return after missed training', () => {
    const weekMaxKm = [40, 45, 50, 55, 60, 65, 70, 75, 75];
    const r = buildDanielsPlan(params({ km: 75, vdot: 50, over: { weekMaxKm } }));
    for (const w of r.plan.weeks.slice(0, weekMaxKm.length)) expect(w.extraLongRun).toBeUndefined();
  });

  describe('the limits of who may have it', () => {
    const ready: ExtraLongRunCheck = {
      marathon: true,
      weeks: 18,
      runDays: 4,
      recentWeeklyKm: 55,
      peakKm: 70,
      minRunSec: 180 * 60,
      longestRecentM: 18_000,
      underWay: false,
      imperial: false,
    };
    it.each([
      [{}, undefined],
      [{ recentWeeklyKm: 54.9 }, 'weekly_km'],
      [{ runDays: 3 }, 'run_days'],
      [{ minRunSec: 180 * 60 + 1 }, 'over_time'],
      [{ peakKm: 69.9 }, 'over_share'],
      [{ longestRecentM: 17_999 }, 'longest_run'],
      [{ weeks: 14, longestRecentM: 19_999 }, 'longest_run'],
      [{ weeks: 12, longestRecentM: 21_999 }, 'longest_run'],
      [{ weeks: 12, longestRecentM: 22_000 }, undefined],
      [{ weeks: 3 }, 'race_too_close'],
      [{ marathon: false }, 'not_marathon'],
    ] as const)('%j -> %s', (over, want) => {
      expect(extraLongRunRefusal({ ...ready, ...over })).toBe(want);
    });
  });

  describe('the check of a marked week', () => {
    const plan = (km: number, minutes: number, marked: boolean, over: object = {}) => {
      const run = (type: 'easy' | 'long', d: number, min: number) => ({
        ...makeSession(type, min, 3.8),
        targetDistanceM: d,
        targetDurationSec: min * 60,
      });
      const e = (70_000 - km * 1000) / 4;
      const days = [2, 3, 5, 6].map((day) => ({ day, sessions: [run('easy', e, e / 180)] }));
      return {
        id: 'p',
        createdAt: START,
        methodology: 'daniels',
        goal: { distance: 'marathon' },
        startDate: START,
        weeks: [
          {
            weekNumber: 1,
            phase: 'build',
            focus: '',
            ...(marked ? { extraLongRun: true } : {}),
            days: [...days, { day: 7, sessions: [run('long', km * 1000, minutes)] }],
          },
        ],
        ...over,
      } as TrainingPlan;
    };
    const rules = (p: TrainingPlan) =>
      validateDanielsCaps(p)
        .filter((v) => v.severity === 'error')
        .map((v) => v.rule);

    it('passes at 40% and 180 min, and fails just past either', () => {
      expect(rules(plan(28, 180, true))).toEqual([]);
      expect(rules(plan(28.2, 180, true))).toEqual([CAP_RULES.longCap]);
      expect(rules(plan(28, 180.1, true))).toEqual([CAP_RULES.longTime]);
    });
    it('uses the normal limits without a mark, or outside a Daniels marathon plan', () => {
      const both = [CAP_RULES.longCap, CAP_RULES.longTime];
      expect(rules(plan(28, 180, false))).toEqual(both);
      expect(rules(plan(28, 180, true, { goal: { distance: 'half' } }))).toEqual(both);
      expect(rules(plan(28, 180, true, { kind: 'build' }))).toEqual(both);
    });
    it('is never over 32 km, however big the week', () => {
      expect(longRunLimits(100_000, true).maxM).toBe(EXTRA_LONG_RUN_MAX_M);
      expect(longRunLimits(70_000, true).maxM).toBe(28_000);
      expect(longRunLimits(70_000)).toMatchObject({ maxM: 17_500, maxSec: LONG_RUN_MAX_SEC });
    });
    it('is what the caps view shows', () => {
      const [week] = plan(28, 180, true).weeks as [PlanWeek];
      expect(weekIntensityVsCaps(week).long).toMatchObject({ capKm: 28, capSec: 10_800 });
    });
  });

  describe('the easier week after a longer long run', () => {
    const limit = EXTRA_LONG_RUN_NEXT_WEEK_FRACTION + EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE;
    const run = (type: 'easy' | 'long' | 'tempo', d: number) => ({
      ...makeSession(type, d / 180, 3.8),
      targetDistanceM: d,
      targetDurationSec: Math.round(d / 3),
    });
    const week = (weekNumber: number, easyKm: number, longKm: number, over: object = {}) => ({
      weekNumber,
      phase: 'build',
      focus: '',
      days: [
        ...[2, 3, 5, 6].map((day) => ({ day, sessions: [run('easy', easyKm * 250)] })),
        { day: 7, sessions: [run('long', longKm * 1000)] },
      ],
      ...over,
    });
    /** 70 km with a 28 km run, then `next`. */
    const two = (next: object, longKm = 28) =>
      ({
        id: 'p',
        createdAt: START,
        methodology: 'daniels',
        goal: { distance: 'marathon' },
        startDate: START,
        weeks: [week(1, 70 - longKm, longKm, { extraLongRun: true }), next],
      }) as TrainingPlan;
    const errors = (p: TrainingPlan) =>
      validateDanielsCaps(p)
        .filter((v) => v.severity === 'error')
        .map((v) => v.rule);
    const w2 = (p: TrainingPlan) => p.weeks[1] as PlanWeek;

    it('is an error past 90.5% of the week before, and only then', () => {
      expect(limit).toBeCloseTo(0.905);
      expect(errors(two(week(2, 48.3, 15)))).toEqual([]);
      expect(errors(two(week(2, 48.4, 15)))).toEqual([CAP_RULES.longRecovery]);
      // A taper week is recovery already, and a long run within the normal limits needs no easier week.
      expect(errors(two(week(2, 48.4, 15, { phase: 'taper' })))).toEqual([]);
      expect(errors(two(week(2, 55, 15), 17))).toEqual([]);
    });

    it('is put back by shorter easy runs; the long run stays', () => {
      const before = two(week(2, 53, 15));
      expect(errors(repairPlan(before).plan)).toEqual([]);
      const { plan } = easeWeeksAfterLongRuns(before);
      expect(errors(plan)).toEqual([]);
      expect(weekM(w2(plan))).toBeLessThanOrEqual(70_000 * 0.9 + 1);
      expect(weekM(w2(plan))).toBeGreaterThan(60_000);
      expect(plan.weeks[0]?.extraLongRun).toBe(true);
      expect(m(longOf(plan.weeks[0] as PlanWeek))).toBe(28_000);
    });

    it('costs the long run its extra when the easy runs cannot give enough', () => {
      const tempo = (d: number) => ({ day: d, sessions: [run('tempo', 20_000)] });
      const heavy = {
        ...week(2, 0, 15),
        days: [tempo(2), tempo(4), tempo(6), { day: 7, sessions: [run('easy', 10_000)] }],
      };
      const { plan } = easeWeeksAfterLongRuns(two(heavy));
      expect(plan.weeks[0]?.extraLongRun).toBeUndefined();
      const first = plan.weeks[0] as PlanWeek;
      expect(m(longOf(first))).toBeLessThanOrEqual(longRunLimits(weekM(first)).maxM);
      expect(w2(plan)).toEqual(heavy);
      // Already run: the rest of the next week gives instead, and the hard work goes first.
      const done = easeWeeksAfterLongRuns(two(heavy), (w) => w.weekNumber === 2).plan;
      expect(done.weeks[0]).toEqual(two(heavy).weeks[0]);
      expect(weekM(w2(done))).toBeLessThanOrEqual(63_001);
      expect(runsOf(w2(done)).map((s) => s.type)).toEqual(['easy', 'easy', 'easy', 'easy']);
    });

    it('changes nothing where it holds', () => {
      const plan = two(week(2, 45, 15));
      expect(easeWeeksAfterLongRuns(plan).plan).toBe(plan);
    });
  });
});
