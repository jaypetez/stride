/**
 * PLAN-024: the marathon 2Q programme (DRF4 ch. 16) in `buildDanielsPlan`:
 * the Q1/Q2 rotation, Table 16.3 session shapes and peak fractions, the
 * long-run rules (Fokkema et al. 2020), training VDOT by thirds and the
 * Vickers-aware M pace. The property grid lives in
 * `marathon-plan.guardrail.test.ts`.
 */
import type { PlanWeek, SimpleStep, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildDanielsPlan,
  type DanielsPlanParams,
  danielsWorkout,
  LONG_RUN_MAX_SEC,
  MARATHON_2Q_SESSIONS,
  MARATHON_LONG_30K_COUNT,
  MARATHON_LONG_RUN_MAX_M,
  MARATHON_LONG_RUN_MIN_M,
  MARATHON_READINESS_LONG_RUN_M,
  marathon2QWeek,
  marathonBaseWeeks,
  marathonLong30kCount,
  marathonLong30kWeeks,
  marathonTrainingVdot,
  marathonVolumeTier,
  marathonWeekFocus,
  withMarathonPace,
} from '../src/coach/index';
import {
  danielsPaces,
  marathonTrainingPaceSecPerKm,
  milesPerWeek,
  vickersModel1,
} from '../src/science/index';

const BASE: Omit<DanielsPlanParams, 'weeks'> = {
  goal: { distance: 'marathon' },
  vdot: 50,
  recentWeeklyKm: 60,
  peakKm: 60,
  startDate: '2027-01-04',
  asOf: '2026-12-09T00:00:00Z',
  planId: 'm',
  entry: { skipPhaseI: true },
  preferences: { runDaysPerWeek: 5, longRunDay: 7 },
};

function plan(weeks: number, over: Partial<DanielsPlanParams> = {}) {
  return buildDanielsPlan({ ...BASE, weeks, ...over });
}

const sessions = (w: PlanWeek) => w.days.flatMap((d) => d.sessions);
const runs = (p: TrainingPlan) =>
  p.weeks.flatMap(sessions).filter((s) => s.type !== 'rest' && s.type !== 'race');
const loading = (p: TrainingPlan) => p.weeks.filter((w) => w.phase !== 'taper');
const lSlot = (w: PlanWeek) => w.days[6]?.sessions[0] as WorkoutSuggestion;
const midweekQ = (w: PlanWeek) =>
  sessions(w).filter((s, i) => i !== 6 && s.libraryId !== undefined);
const isM = (s: WorkoutSuggestion) =>
  s.libraryId === MARATHON_2Q_SESSIONS.mt ||
  s.libraryId === MARATHON_2Q_SESSIONS.splitM ||
  (s.libraryId?.startsWith('M-') ?? false);

describe('2Q rotation (DRF4 ch. 16, Table 16.3)', () => {
  it('Q1 rotates M run -> T-L-T -> long run, Q2 T -> I+R -> T, from 18 weeks out', () => {
    expect([18, 17, 16, 15, 14, 13].map((w) => marathon2QWeek(w).q1)).toEqual([
      'M',
      'TLT',
      'long',
      'M',
      'TLT',
      'long',
    ]);
    expect([18, 17, 16, 15].map((w) => marathon2QWeek(w).q2)).toEqual(['T', 'IR', 'T', 'T']);
    // Weekly distance stays within 0.8–1.0 of the peak; the T-L-T week is the lighter one.
    expect(marathon2QWeek(18).fraction).toBe(1);
    expect(marathon2QWeek(17).fraction).toBe(0.8);
    expect(marathon2QWeek(16).fraction).toBe(1);
    expect(() => marathon2QWeek(0)).toThrow(RangeError);
  });

  it.each([12, 16, 18])('a %i-week plan follows the rotation in every loading week', (weeks) => {
    const { plan: p } = plan(weeks, { recentWeeklyKm: 70, peakKm: 70 });
    for (const w of loading(p)) {
      const togo = weeks - w.weekNumber + 1;
      const want = marathon2QWeek(togo);
      const q1 = lSlot(w);
      if (want.q1 === 'M') expect(isM(q1), `week ${w.weekNumber} Q1`).toBe(true);
      if (want.q1 === 'TLT') expect(q1.libraryId).toBe(MARATHON_2Q_SESSIONS.tlt);
      if (want.q1 === 'long') {
        expect(q1.type).toBe('long');
        expect(q1.libraryId).toBeUndefined();
      }
      const q2 = midweekQ(w);
      expect(q2.length, `week ${w.weekNumber} has one mid-week Q`).toBe(1);
      if (want.q2 === 'IR') expect(q2[0]?.libraryId).toBe(MARATHON_2Q_SESSIONS.ir);
      else expect(q2[0]?.libraryId).toMatch(/^T-/);
      // 2Q weeks have no named phase.
      expect(w.danielsPhase).toBeUndefined();
      expect(w.focus).toContain(`${togo} weeks to go`);
    }
  });

  it('an 18-week plan up to 64 km/week matches Table 16.3 shapes and peak fractions', () => {
    const peak = 60;
    const { plan: p, marathon } = plan(18, { recentWeeklyKm: peak, peakKm: peak });
    expect(marathon?.baseWeeks).toBe(0);
    expect(marathon?.twoQWeeks).toBe(18);
    const [w18, w17, w16] = p.weeks as [PlanWeek, PlanWeek, PlanWeek];
    // Week 18: Q1 3 E + 4 M + 1 T + 1 M + 2 E (miles), Q2 a T session.
    expect(lSlot(w18).libraryId).toBe('COMBO-MT');
    const mt = danielsWorkout('COMBO-MT', { vdot: 48, weeklyKm: peak });
    expect(lSlot(w18).steps?.length).toBe(mt.steps?.length);
    expect(midweekQ(w18)[0]?.type).toBe('threshold');
    // Week 17: Q1 T-L-T, Q2 I + R.
    expect(lSlot(w17).libraryId).toBe('COMBO-TLT');
    expect(midweekQ(w17)[0]?.libraryId).toBe('COMBO-IR');
    // Week 16: a steady long E run, Q2 T.
    expect(lSlot(w16).type).toBe('long');
    expect(midweekQ(w16)[0]?.type).toBe('threshold');
    // Q2 sits mid-week, with 2–3 E days between it and Q1.
    for (const w of [w18, w17, w16]) {
      const q2Day = w.days.findIndex((d) => d.sessions[0]?.libraryId === midweekQ(w)[0]?.libraryId);
      expect(q2Day + 1).toBeGreaterThanOrEqual(3);
      expect(q2Day + 1).toBeLessThanOrEqual(4);
    }
    // Peak fractions: every loading week within 0.8–1.0 of the peak.
    for (const w of loading(p)) {
      const km = w.targetDistanceKm ?? 0;
      expect(km).toBeLessThanOrEqual(peak + 0.5);
      expect(km).toBeGreaterThanOrEqual(peak * 0.8 - 1);
    }
    // Strides on at least two E days a week.
    for (const w of loading(p)) {
      expect(sessions(w).filter((s) => s.title.includes('strides')).length).toBeGreaterThanOrEqual(
        2,
      );
    }
  });

  it('a short plan takes the last N weeks after a 3-week base when the runner lacks 6 weeks', () => {
    expect(marathonBaseWeeks(12)).toBe(3);
    expect(marathonBaseWeeks(12, { skipPhaseI: true })).toBe(0);
    expect(marathonBaseWeeks(24, { skipPhaseI: true })).toBe(6);
    expect(marathonBaseWeeks(20)).toBe(3);
    expect(marathonBaseWeeks(12, { returningFromBreak: true })).toBe(4);
    expect(marathonBaseWeeks(2)).toBe(1);
    const { plan: p, marathon } = plan(12, { entry: {} });
    expect(marathon?.baseWeeks).toBe(3);
    for (const w of p.weeks.slice(0, 3)) {
      expect(w.danielsPhase).toBe('I');
      expect(sessions(w).every((s) => s.libraryId === undefined)).toBe(true);
    }
    // Week 4 is 9 weeks out: an M-run week of the template.
    expect(isM(lSlot(p.weeks[3] as PlanWeek))).toBe(true);
  });
});

describe('long runs (Fokkema 2020, DRF4 ch. 4 and 16)', () => {
  it('never over 35 km or 150 min', () => {
    for (const over of [
      {},
      { vdot: 70, recentWeeklyKm: 130, peakKm: 130, longestRecentRunM: 30_000 },
      { vdot: 35, recentWeeklyKm: 45, peakKm: 50 },
    ]) {
      const { plan: p } = plan(18, over);
      for (const s of runs(p)) {
        expect(s.targetDistanceM ?? 0).toBeLessThanOrEqual(MARATHON_LONG_RUN_MAX_M);
        expect(s.targetDurationSec ?? 0).toBeLessThanOrEqual(LONG_RUN_MAX_SEC + 1);
      }
    }
  });

  it('the 30 km weeks are the latest long-run weeks, the last 3–4 weeks out', () => {
    expect(marathonLong30kWeeks(18)).toEqual([4, 7, 10]);
    expect(marathonLong30kWeeks(18, 2)).toEqual([4, 7]);
    expect(marathonLong30kWeeks(18, 5)).toEqual([4, 7, 10, 13, 16]);
    expect(marathonLong30kWeeks(6)).toEqual([4]);
    expect(marathonLong30kCount()).toBe(MARATHON_LONG_30K_COUNT);
    expect(marathonLong30kCount(9)).toBe(5);
    expect(marathonLong30kCount(1)).toBe(2);
  });

  it('when the caps allow it, 3 runs reach 30 km in the last 12 weeks, the last 3–4 weeks out', () => {
    for (const weeks of [12, 16, 18]) {
      const { plan: p, marathon } = plan(weeks, {
        vdot: 70,
        recentWeeklyKm: 130,
        peakKm: 130,
        longestRecentRunM: 30_000,
        preferences: { runDaysPerWeek: 6, longRunDay: 7 },
      });
      const long = marathon?.longRuns30k ?? [];
      expect(long.length, `${weeks} weeks`).toBeGreaterThanOrEqual(2);
      expect(long.length).toBeLessThanOrEqual(MARATHON_LONG_30K_COUNT);
      for (const r of long) {
        expect(r.weeksToRace).toBeLessThanOrEqual(12);
        expect(r.distanceM).toBeGreaterThanOrEqual(MARATHON_LONG_RUN_MIN_M);
      }
      const last = long.at(-1);
      expect(last?.weeksToRace).toBe(4);
      // 21–28 days before race day.
      const race = p.weeks.at(-1)?.days.at(-1)?.date as string;
      const lastDate = p.weeks[(last?.weekNumber ?? 1) - 1]?.days.find(
        (d) => (d.sessions[0]?.targetDistanceM ?? 0) >= MARATHON_LONG_RUN_MIN_M,
      )?.date as string;
      const days = (Date.parse(race) - Date.parse(lastDate)) / 86_400_000;
      expect(days).toBeGreaterThanOrEqual(21);
      expect(days).toBeLessThanOrEqual(28);
      expect(marathon?.readinessWarning).toBeUndefined();
    }
  });

  it('the 30 km count follows longRuns30k (2–5)', () => {
    const over = {
      vdot: 70,
      recentWeeklyKm: 130,
      peakKm: 130,
      longestRecentRunM: 30_000,
      preferences: { runDaysPerWeek: 6, longRunDay: 7 },
    };
    expect(plan(18, { ...over, longRuns30k: 2 }).marathon?.longRuns30k.length).toBe(2);
    expect(plan(18, { ...over, longRuns30k: 5 }).marathon?.longRuns30k.length).toBeGreaterThan(3);
  });

  it('warns when the longest run of the final 10 weeks is under 25 km', () => {
    // At 60 km a week Daniels' 30% share holds the long run near 18 km.
    const { marathon, plan: p } = plan(18);
    expect(marathon?.longestFinalWeeksM).toBeLessThan(MARATHON_READINESS_LONG_RUN_M);
    expect(marathon?.readinessWarning).toMatch(/Fokkema/);
    expect(marathon?.advisories).toContain(marathon?.readinessWarning);
    expect(marathon?.longRuns30k).toEqual([]);
    // Every long run still sits under its share of the week.
    for (const w of loading(p)) {
      const l = lSlot(w);
      if (l.type !== 'long') continue;
      const share = (w.targetDistanceKm ?? 0) < 64 ? 0.3 : 0.25;
      expect((l.targetDistanceM ?? 0) / 1000).toBeLessThanOrEqual(
        (w.targetDistanceKm ?? 0) * share + 0.01,
      );
    }
  });
});

describe('training VDOT and M pace (DRF4 ch. 16, PLAN-005)', () => {
  it('goal − 2, then +1 and +1 by thirds, never above the current VDOT', () => {
    expect([18, 13, 12, 7, 6, 1].map((w) => marathonTrainingVdot(w, 50, 50))).toEqual([
      48, 48, 49, 49, 50, 50,
    ]);
    expect(marathonTrainingVdot(20, 50, 50)).toBe(48);
    // A goal above current: training stays at current.
    expect([18, 12, 6].map((w) => marathonTrainingVdot(w, 50, 56))).toEqual([50, 50, 50]);
    // A goal below current: goal − 2, − 1, goal.
    expect([18, 12, 6].map((w) => marathonTrainingVdot(w, 50, 46))).toEqual([44, 45, 46]);
    // No goal time: the goal is the current VDOT.
    expect(marathonTrainingVdot(18, 50)).toBe(48);
  });

  it('every loading session is paced from its week’s training VDOT', () => {
    const { plan: p, marathon } = plan(18);
    expect(marathon?.trainingVdot.slice(0, 6)).toEqual([48, 48, 48, 48, 48, 48]);
    expect(marathon?.trainingVdot.slice(6, 12)).toEqual([49, 49, 49, 49, 49, 49]);
    expect(marathon?.trainingVdot.slice(12)).toEqual([50, 50, 50, 50, 50, 50]);
    for (const w of loading(p)) {
      for (const s of sessions(w)) {
        expect(s.vdot).toBe(marathon?.trainingVdot[w.weekNumber - 1]);
      }
    }
    for (const s of p.weeks.flatMap(sessions)) expect(s.vdot ?? 0).toBeLessThanOrEqual(50);
  });

  it('a goal time sets the goal VDOT, capped at the current VDOT', () => {
    const { marathon } = plan(18, { goal: { distance: 'marathon', goalTimeSec: 3 * 3600 } });
    expect(marathon?.goalVdot).toBeGreaterThan(50);
    expect(Math.max(...(marathon?.trainingVdot ?? []))).toBe(50);
    expect(marathon?.advisories.some((a) => a.includes('until a race proves more'))).toBe(true);
  });

  it('M pace is the Vickers-aware training pace under 80 km/week', () => {
    const recentRace = { distanceM: 10_000, timeSec: 42 * 60 };
    const { plan: p, marathon } = plan(18, { recentRace });
    const vickers = Math.round(vickersModel1(10_000, 42 * 60, milesPerWeek(60)));
    expect(marathon?.vickersMarathonSec).toBe(vickers);
    const v = marathon?.trainingVdot[0] as number;
    const want = marathonTrainingPaceSecPerKm(v, { weeklyKm: 60, vickersMarathonSec: vickers });
    expect(want).toBeGreaterThan(danielsPaces(v).marathon.secPerKm);
    expect(marathon?.mPaceSecPerKm[0]).toBe(Math.round(want));
    // The M steps of week 1's M run are at that pace.
    const steps = (lSlot(p.weeks[0] as PlanWeek).steps ?? []) as SimpleStep[];
    const m = steps.filter((s) => s.intensity === 'M');
    expect(m.length).toBeGreaterThan(0);
    for (const s of m) expect(s.paceRange?.fastSecPerKm).toBe(Math.round(want));

    // From 80 km/week, Daniels M.
    const fast = plan(18, { recentRace, recentWeeklyKm: 90, peakKm: 90 }).marathon;
    expect(fast?.mPaceSecPerKm[0]).toBe(
      Math.round(danielsPaces(fast?.trainingVdot[0] as number).marathon.secPerKm),
    );
  });

  it('withMarathonPace only ever slows M steps', () => {
    const s = danielsWorkout('COMBO-MT', { vdot: 50, weeklyKm: 60 });
    expect(withMarathonPace(s, 200)).toBe(s);
    const slow = withMarathonPace(s, 300);
    expect(slow.targetDurationSec ?? 0).toBeGreaterThan(s.targetDurationSec ?? 0);
    expect(slow.targetPaceSecPerKm).toBe(300);
  });
});

describe('summary and advisories', () => {
  it('notes the 14 easy days after the race and the volume tier', () => {
    const { plan: p, marathon } = plan(18);
    expect(p.summary).toContain('2Q');
    expect(p.summary).toContain('14 days of easy running');
    expect(marathon?.postRaceEasyDays).toBe(14);
    expect(marathon?.volumeTier).toBe('standard');
    expect(marathonVolumeTier(35, 40)).toBe('low');
    expect(marathonVolumeTier(65, 40)).toBe('performance');
    const low = plan(16, { recentWeeklyKm: 35, peakKm: 38 }).marathon;
    expect(low?.volumeTier).toBe('low');
    expect(low?.advisories.some((a) => a.startsWith('Low volume'))).toBe(true);
  });

  it('the focus line names what the week holds', () => {
    const { plan: p } = plan(18);
    expect(p.weeks[0]?.focus).toBe(
      '2Q marathon, 18 weeks to go: Q1 an M run, Q2 threshold (T); training VDOT 48.',
    );
    expect(p.weeks[1]?.focus).toBe(
      '2Q marathon, 17 weeks to go: Q1 T-L-T, Q2 intervals and repetitions (I+R); training VDOT 48.',
    );
    expect(marathonWeekFocus(16, p.weeks[2] as PlanWeek, 48)).toBe(
      '2Q marathon, 16 weeks to go: Q1 the long run, Q2 threshold (T); training VDOT 48.',
    );
  });

  it('is deterministic and keeps the race on the goal date', () => {
    const a = plan(16, { goal: { distance: 'marathon', date: '2027-05-02' } });
    expect(a).toEqual(plan(16, { goal: { distance: 'marathon', date: '2027-05-02' } }));
    const race = a.plan.weeks.at(-1)?.days.at(-1)?.sessions[0];
    expect(race?.type).toBe('race');
    expect(race?.date).toBe('2027-05-02');
    expect(race?.targetDistanceM).toBe(42_195);
  });
});
