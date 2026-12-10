/**
 * PLAN-023: the Daniels season builder for 5k, 10k and half marathon (the
 * marathon's 2Q programme is tested in `marathon-plan.test.ts`).
 * Behaviour tests; the property grid lives in `daniels-plan.guardrail.test.ts`.
 */
import type { PlanWeek, RaceDistance, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildDanielsPlan,
  type DanielsPlanParams,
  danielsWeekFocus,
  danielsWorkout,
  fitQualityToDistance,
  HALF_LONG_RUN_MAX_M,
  padCooldown,
  SHORT_RACE_LONG_RUN_CAP_MIN,
  STRIDE_MAX_SEC,
  sessionTotals,
  structuredSessionTss,
  taperLengthDays,
  validateDanielsPlan,
  validatePlan,
  weekEmphasis,
} from '../src/coach/index';
import { resolveCurrentVdot } from '../src/science/index';

const BASE: Omit<DanielsPlanParams, 'goal'> = {
  vdot: 50,
  recentWeeklyKm: 50,
  startDate: '2027-01-04',
  weeks: 12,
  asOf: '2026-12-09T00:00:00Z',
  planId: 'p',
};

function plan(distance: RaceDistance, over: Partial<DanielsPlanParams> = {}) {
  return buildDanielsPlan({ ...BASE, goal: { distance }, ...over });
}

const sessions = (w: PlanWeek) => w.days.flatMap((d) => d.sessions);
const all = (p: TrainingPlan) => p.weeks.flatMap(sessions);
const loading = (p: TrainingPlan) => p.weeks.filter((w) => w.phase !== 'taper');
const isQuality = (s: WorkoutSuggestion) =>
  s.libraryId !== undefined && s.type !== 'long' && s.type !== 'easy';

describe('buildDanielsPlan', () => {
  it('is deterministic for the same inputs', () => {
    expect(plan('10k')).toEqual(plan('10k'));
  });

  it('is a Daniels plan: methodology, phases, km, focus and anchors on every session', () => {
    const { plan: p, validation } = plan('half');
    expect(p.methodology).toBe('daniels');
    expect(p.kind).toBeUndefined();
    expect(validation.valid).toBe(true);
    for (const w of p.weeks) {
      expect(w.danielsPhase).toMatch(/^(I|II|III|IV)$/);
      expect(w.targetDistanceKm).toBeGreaterThan(0);
      expect(w.focus.length).toBeGreaterThan(0);
    }
    for (const s of all(p)) {
      expect(s.vdot).toBe(50);
      expect(s.thresholdSpeedMps).toBeGreaterThan(0);
    }
  });

  it('starts from the current weekly km, not the peak', () => {
    const { plan: p } = plan('10k', { recentWeeklyKm: 40, peakKm: 80 });
    expect(p.weeks[0]?.targetDistanceKm).toBeCloseTo(40, 0);
    expect(Math.max(...loading(p).map((w) => w.targetDistanceKm ?? 0))).toBeLessThanOrEqual(80);
  });

  it('holds a level then steps it (DRF4 ch. 4): the first step comes after 3 weeks', () => {
    const { plan: p } = plan('10k', { recentWeeklyKm: 40, weeks: 16 });
    const km = p.weeks.map((w) => w.targetDistanceKm ?? 0);
    expect(km[1]).toBeCloseTo(km[0] as number, 0);
    expect(km[2]).toBeCloseTo(km[0] as number, 0);
    expect(km[3]).toBeGreaterThan((km[0] as number) + 1);
  });

  it('ends on the goal date with the race at goal pace', () => {
    const { plan: p } = buildDanielsPlan({
      ...BASE,
      goal: { distance: '10k', date: '2027-03-28', goalTimeSec: 2400 },
    });
    expect(p.endDate).toBe('2027-03-28');
    const last = p.weeks.at(-1) as PlanWeek;
    const race = last.days.find((d) => d.day === 7)?.sessions[0];
    expect(race?.type).toBe('race');
    expect(race?.date).toBe('2027-03-28');
    expect(race?.targetDurationSec).toBe(2400);
  });

  it('phase I has no quality; strides start in phase I week 4', () => {
    const { plan: p } = plan('10k', { weeks: 16 });
    const phaseI = p.weeks.filter((w) => w.danielsPhase === 'I');
    expect(phaseI.length).toBeGreaterThan(3);
    for (const w of phaseI) expect(sessions(w).some(isQuality)).toBe(false);
    const titles = (w: PlanWeek) => sessions(w).map((s) => s.title);
    expect(titles(phaseI[0] as PlanWeek).some((t) => t.includes('strides'))).toBe(false);
    expect(titles(phaseI[3] as PlanWeek).some((t) => t.includes('strides'))).toBe(true);
  });

  it('5k/10k phase emphasis: II R first, III I first, IV T first (DRF4 ch. 13)', () => {
    const { plan: p } = plan('10k', { weeks: 18, recentWeeklyKm: 60 });
    const firstQ = (w: PlanWeek) => sessions(w).find(isQuality)?.label;
    const byPhase = (ph: string) => loading(p).filter((w) => w.danielsPhase === ph);
    expect(
      byPhase('II')
        .filter((w) => !w.focus.includes('(H)'))
        .map(firstQ),
    ).toContain('R');
    for (const w of byPhase('III')) expect(firstQ(w)).toBe('I');
    for (const w of byPhase('IV')) expect(firstQ(w)).toBe('T');
    // Every third phase II week: an H session and an M run.
    const third = byPhase('II')[2] as PlanWeek;
    expect(sessions(third).some((s) => s.label === 'M')).toBe(true);
    expect(
      sessions(third).some((s) =>
        s.steps?.some((st) => 'repeat' in st && st.steps.some((l) => l.note === 'H')),
      ),
    ).toBe(true);
  });

  it('half: the alien rotation alternates the long run and an M run, T every week', () => {
    const { plan: p } = plan('half', { weeks: 16, recentWeeklyKm: 70, vdot: 55 });
    const rotation = loading(p).filter((w) => w.danielsPhase !== 'I');
    const lDay = (w: PlanWeek) => w.days.find((d) => d.day === 7)?.sessions[0];
    const kinds = rotation.map((w) => lDay(w)?.type);
    expect(kinds).toContain('long');
    expect(kinds).toContain('tempo');
    for (const w of rotation) {
      expect(sessions(w).some((s) => s.label === 'T')).toBe(true);
      expect(w.focus).toContain('half-marathon rotation');
    }
    // The 5k/10k plan never puts an M run on the long-run day.
    const short = plan('10k', { weeks: 16, recentWeeklyKm: 70, vdot: 55 }).plan;
    expect(loading(short).every((w) => lDay(w)?.type !== 'tempo')).toBe(true);
  });

  it('half long run: at most 24 km, and over 21 km once volume allows (Fokkema 2020)', () => {
    const { plan: p } = plan('half', { weeks: 16, recentWeeklyKm: 80, vdot: 55, peakKm: 100 });
    const longs = all(p)
      .filter((s) => s.type === 'long')
      .map((s) => s.targetDistanceM ?? 0);
    expect(Math.max(...longs)).toBeLessThanOrEqual(HALF_LONG_RUN_MAX_M);
    expect(Math.max(...longs)).toBeGreaterThan(21_000);
  });

  it('5k/10k: the long run is at most 90 min in the last 4 weeks (DRF4 ch. 13)', () => {
    for (const d of ['5k', '10k'] as const) {
      const { plan: p } = plan(d, { weeks: 12, recentWeeklyKm: 90 });
      for (const w of p.weeks.slice(-4)) {
        for (const s of sessions(w).filter((x) => x.type === 'long')) {
          expect(s.targetDurationSec ?? 0).toBeLessThanOrEqual(
            SHORT_RACE_LONG_RUN_CAP_MIN * 60 + 1,
          );
        }
      }
    }
  });

  it('distances differ: taper length, race distance and the half rotation', () => {
    for (const weeks of [6, 8, 12, 16, 18]) {
      const tapers = (['5k', '10k', 'half'] as const).map(
        (d) => plan(d, { weeks }).plan.weeks.filter((w) => w.phase === 'taper').length,
      );
      expect(tapers).toEqual(
        (['5k', '10k', 'half'] as const).map((d) => Math.ceil(taperLengthDays(d, weeks) / 7)),
      );
      const race = (d: RaceDistance) =>
        all(plan(d, { weeks }).plan).find((s) => s.type === 'race')?.targetDistanceM;
      expect([race('5k'), race('10k'), race('half')]).toEqual([5000, 10_000, 21_097]);
      expect(plan('half', { weeks }).plan.weeks.some((w) => w.focus.includes('rotation'))).toBe(
        weeks > 3,
      );
    }
  });

  it('a request for 7 run days gives 6 runs and a rest day', () => {
    const { plan: p } = plan('10k', { preferences: { runDaysPerWeek: 7 }, recentWeeklyKm: 80 });
    for (const w of loading(p)) {
      const runs = w.days.filter((d) => d.sessions.some((s) => s.type !== 'rest')).length;
      expect(runs).toBe(6);
    }
  });

  it('never puts two quality days back to back outside race week', () => {
    for (const d of ['5k', '10k', 'half'] as const) {
      for (const runDaysPerWeek of [3, 5, 7]) {
        const { plan: p } = plan(d, { preferences: { runDaysPerWeek }, recentWeeklyKm: 70 });
        const days = loading(p).flatMap((w) => w.days.map((x) => x.sessions[0]));
        for (let i = 1; i < days.length; i++) {
          expect(
            isQuality(days[i - 1] as WorkoutSuggestion) && isQuality(days[i] as WorkoutSuggestion),
          ).toBe(false);
        }
      }
    }
  });

  it('honours the preferences: long-run day and unavailable days', () => {
    const { plan: p } = plan('10k', {
      preferences: { runDaysPerWeek: 5, longRunDay: 6, unavailableDays: [3] },
    });
    for (const w of loading(p)) {
      expect(w.days.find((d) => d.day === 3)?.sessions[0]?.type).toBe('rest');
      expect(w.days.find((d) => d.day === 6)?.sessions[0]?.type).toMatch(/long|tempo/);
    }
  });

  it('takes the VDOT from the resolver (PLAN-003)', () => {
    const res = resolveCurrentVdot({
      asOf: '2027-01-01',
      profile: { vdot: 47.3, updatedAt: '2026-12-20' },
    });
    const { plan: p } = plan('10k', { vdot: res.vdot as number });
    expect(all(p).every((s) => s.vdot === 47.3)).toBe(true);
  });

  it('the 30-day longest run bounds the first runs (single-run spike)', () => {
    const { plan: p } = plan('half', { recentWeeklyKm: 80, longestRecentRunM: 10_000 });
    const week1 = sessions(p.weeks[0] as PlanWeek);
    for (const s of week1) expect(s.targetDistanceM ?? 0).toBeLessThanOrEqual(11_000);
  });

  it('build mode: phases I–II then III-lite, no taper, no race, no "taper" text', () => {
    const r = plan('10k', { kind: 'build', weeks: 12 });
    const p = r.plan;
    expect(p.kind).toBe('build');
    expect(p.weeks.map((w) => w.danielsPhase)).not.toContain('IV');
    expect(p.weeks.some((w) => w.phase === 'taper')).toBe(false);
    expect(all(p).some((s) => s.type === 'race')).toBe(false);
    expect(JSON.stringify(p).toLowerCase()).not.toContain('taper');
    expect(
      p.weeks.filter((w) => w.danielsPhase === 'III').every((w) => w.focus.includes('III-lite')),
    ).toBe(true);
    // III-lite: at most two Q a week, one with I work.
    for (const w of p.weeks.filter((x) => x.danielsPhase === 'III')) {
      expect(sessions(w).filter(isQuality).length).toBeLessThanOrEqual(2);
    }
  });

  it('rejects bad params; marathon-length races run the 2Q programme (PLAN-024)', () => {
    expect(plan('marathon').marathon).toBeDefined();
    expect(
      plan('custom', { goal: { distance: 'custom', customDistanceM: 42_195 } }).marathon,
    ).toBeDefined();
    expect(plan('half').marathon).toBeUndefined();
    expect(() => plan('10k', { vdot: 0 })).toThrow(RangeError);
    expect(() => plan('10k', { recentWeeklyKm: -1 })).toThrow(RangeError);
    expect(() => plan('10k', { weeks: 0 })).toThrow(RangeError);
    expect(() => plan('10k', { peakKm: Number.NaN })).toThrow(RangeError);
  });

  it('a custom 15 km race is planned like a half (DRF4 ch. 15)', () => {
    const { plan: p } = buildDanielsPlan({
      ...BASE,
      goal: { distance: 'custom', customDistanceM: 15_000 },
    });
    expect(p.weeks.some((w) => w.focus.includes('half-marathon rotation'))).toBe(true);
    expect(all(p).find((s) => s.type === 'race')?.targetDistanceM).toBe(15_000);
  });
});

describe('validateDanielsPlan', () => {
  it('adds the taper guardrail to validatePlan for race plans only', () => {
    const { plan: p } = plan('10k');
    // Undo the taper: copy the last loading week over the taper weeks.
    const last = loading(p).at(-1) as PlanWeek;
    const flat: TrainingPlan = {
      ...p,
      weeks: p.weeks.map((w) =>
        w.phase === 'taper' ? { ...last, weekNumber: w.weekNumber, phase: 'taper' } : w,
      ),
    };
    const v = validateDanielsPlan(flat);
    expect(v.violations.some((x) => x.rule.startsWith('daniels.taper'))).toBe(true);
    expect(validatePlan(flat).violations.some((x) => x.rule.startsWith('daniels.taper'))).toBe(
      false,
    );
    expect(
      validateDanielsPlan({ ...flat, kind: 'build' }).violations.some((x) =>
        x.rule.startsWith('daniels.taper'),
      ),
    ).toBe(false);
  });
});

describe('weekEmphasis', () => {
  it('maps phase and distance to Q families', () => {
    expect(weekEmphasis('10k', 'I', 1, 0)).toEqual({ q: [], long: 'long' });
    expect(weekEmphasis('5k', 'II', 1, 1).q).toEqual(['R', 'T', 'R']);
    expect(weekEmphasis('5k', 'II', 3, 3).q).toEqual(['H', 'M', 'R']);
    expect(weekEmphasis('10k', 'III', 1, 4).q).toEqual(['I', 'T', 'R']);
    expect(weekEmphasis('10k', 'III', 2, 5).q).toEqual(['I', 'M', 'R']);
    expect(weekEmphasis('10k', 'III', 2, 5, true).q).toEqual(['I', 'M']);
    expect(weekEmphasis('10k', 'IV', 1, 6).q).toEqual(['T', 'R', 'T']);
    expect(weekEmphasis('10k', 'IV', 2, 7).q).toEqual(['T', 'I', 'T']);
    expect(weekEmphasis('half', 'II', 1, 1)).toEqual({ q: ['T', 'R'], long: 'long' });
    expect(weekEmphasis('half', 'III', 1, 2)).toEqual({ q: ['T', 'I'], long: 'M' });
  });

  it('the focus line names only the Q sessions the week holds', () => {
    expect(danielsWeekFocus('10k', 'II', ['R', 'T'])).toBe(
      'Phase II, early quality: Q1 repetitions (R), Q2 threshold (T), plus the long run.',
    );
    expect(danielsWeekFocus('half', 'III', ['T', 'I'], 'M')).toBe(
      'Phase III, transition quality: half-marathon rotation, Q1 an M run, Q2 threshold (T), Q3 intervals (I).',
    );
    expect(danielsWeekFocus('10k', 'IV', [])).toContain('easy running and the long run');
    expect(danielsWeekFocus('10k', 'III', ['I'], 'long', true)).toContain('III-lite');
  });
});

describe('session helpers', () => {
  const t = danielsWorkout('T-B3', { vdot: 50, weeklyKm: 80 });

  it('fitQualityToDistance shrinks E first, then reps; paces unchanged; undefined when hopeless', () => {
    expect(fitQualityToDistance(t, 1e9)).toBe(t);
    const d = t.targetDistanceM ?? 0;
    const fit = fitQualityToDistance(t, d - 1000) as WorkoutSuggestion;
    expect(fit.targetDistanceM).toBeLessThanOrEqual(d - 1000);
    expect(sessionTotals(fit.steps ?? []).byIntensity.T.durationSec).toBe(
      sessionTotals(t.steps ?? []).byIntensity.T.durationSec,
    );
    const fewer = fitQualityToDistance(t, d - 4000) as WorkoutSuggestion;
    expect(sessionTotals(fewer.steps ?? []).byIntensity.T.durationSec).toBeLessThan(
      sessionTotals(t.steps ?? []).byIntensity.T.durationSec,
    );
    // Strides in the warm-up are never dropped.
    const strides = (s: WorkoutSuggestion) =>
      (s.steps ?? []).filter(
        (st) =>
          'repeat' in st &&
          st.steps.every((l) => l.kind !== 'work' || (l.durationSec ?? 99) <= STRIDE_MAX_SEC),
      );
    expect(strides(fewer)).toEqual(strides(t));
    expect(fitQualityToDistance(t, 1000)).toBeUndefined();
    expect(fitQualityToDistance({ ...t, steps: undefined }, 1000)).toBeUndefined();
  });

  it('padCooldown adds E to the cool-down (or a new one), work unchanged', () => {
    const padded = padCooldown(t, 2000, 'metric', { vdot: 50 });
    expect((padded.targetDistanceM ?? 0) - (t.targetDistanceM ?? 0)).toBeGreaterThan(1900);
    expect(sessionTotals(padded.steps ?? []).byIntensity.T).toEqual(
      sessionTotals(t.steps ?? []).byIntensity.T,
    );
    const bare = {
      ...t,
      steps: (t.steps ?? []).filter((s) => 'repeat' in s || s.kind !== 'cooldown'),
    };
    const added = padCooldown(bare, 1500, 'metric', { vdot: 50 });
    expect(added.steps?.at(-1)).toMatchObject({ kind: 'cooldown', intensity: 'E' });
    expect(padCooldown(t, 0, 'metric', { vdot: 50 })).toBe(t);
  });

  it('structuredSessionTss scores E time as easy, not as quality', () => {
    const easyOnly = structuredSessionTss(
      [{ kind: 'steady', intensity: 'E', durationSec: 3600 }],
      4,
    );
    const tOnly = structuredSessionTss([{ kind: 'work', intensity: 'T', durationSec: 3600 }], 4);
    expect(easyOnly).toBe(46);
    expect(tOnly).toBe(77);
    expect(
      structuredSessionTss([{ kind: 'recovery', intensity: 'walk', durationSec: 600 }], 4),
    ).toBe(0);
  });
});
