import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  DanielsPhase,
  IntensityLabel,
  PlanPhase,
  PlanWeek,
  TrainingPlan,
  WorkoutType,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  allocateDanielsPhases,
  DANIELS_PRIORITY,
  DANIELS_TO_PLAN_PHASE,
  danielsEntryOptions,
  danielsToPlanPhase,
  marathonWeeklyKmRange,
  mileageStepKm,
  phaseIICapKm,
  progressWeeklyKm,
  seasonSkeleton,
} from '../src/coach/index';

const here = path.dirname(fileURLToPath(import.meta.url));

const counts = (weeks: number, opts = {}) => {
  const c = allocateDanielsPhases(weeks, opts).counts;
  return `${c.I}/${c.II}/${c.III}/${c.IV}`;
};

describe('DANIELS_PRIORITY (DRF4 ch. 10, Figure 10.2)', () => {
  it('has 24 boxes, six per phase', () => {
    expect(DANIELS_PRIORITY).toHaveLength(24);
    for (const p of ['I', 'II', 'III', 'IV'] as const) {
      expect(DANIELS_PRIORITY.filter((x) => x === p)).toHaveLength(6);
    }
  });
});

describe('allocateDanielsPhases', () => {
  it.each([
    [3, '3/0/0/0'],
    [6, '3/0/0/3'],
    [8, '3/2/0/3'],
    [9, '3/3/0/3'],
    [10, '3/3/1/3'],
    [12, '3/3/3/3'],
    [14, '4/3/4/3'],
    [16, '4/3/6/3'],
    [18, '4/4/6/4'],
    [20, '4/6/6/4'],
    [22, '5/6/6/5'],
    [24, '6/6/6/6'],
  ])('%i weeks -> %s', (weeks, expected) => {
    expect(counts(weeks)).toBe(expected);
  });

  it.each([
    // Daniels' worked examples.
    [6, '3/0/0/3'],
    [9, '3/3/0/3'],
    [20, '4/6/6/4'],
    [23, '6/6/6/5'],
  ])('worked example: %i weeks -> %s', (weeks, expected) => {
    expect(counts(weeks)).toBe(expected);
  });

  it('runs the phases in order I -> II -> III -> IV, one entry per week', () => {
    const { weeks } = allocateDanielsPhases(10);
    expect(weeks).toEqual(['I', 'I', 'I', 'II', 'II', 'II', 'III', 'IV', 'IV', 'IV']);
    for (let n = 1; n <= 30; n++) {
      const a = allocateDanielsPhases(n);
      expect(a.weeks).toHaveLength(n);
      const order = a.weeks.map((p) => ['I', 'II', 'III', 'IV'].indexOf(p));
      expect(order).toEqual([...order].sort((x, y) => x - y));
    }
  });

  it('gives weeks beyond 24 to phase I', () => {
    expect(counts(26)).toBe('8/6/6/6');
  });

  it('skips phase I boxes when the runner may skip it', () => {
    expect(counts(6, { skipPhaseI: true })).toBe('0/3/0/3');
    expect(counts(12, { skipPhaseI: true })).toBe('0/3/6/3');
    expect(counts(18, { skipPhaseI: true })).toBe('0/6/6/6');
    expect(counts(20, { skipPhaseI: true })).toBe('0/8/6/6');
  });

  it('starts at phase III when recent weeks held demanding work', () => {
    expect(counts(6, { startAtIII: true })).toBe('0/0/3/3');
    expect(counts(14, { startAtIII: true })).toBe('0/0/8/6');
  });

  it('rebuilds at least 4 weeks of phase I after a break, overriding skips', () => {
    expect(counts(6, { returningFromBreak: true, skipPhaseI: true })).toBe('4/0/0/2');
    expect(counts(12, { returningFromBreak: true })).toBe('4/3/2/3');
    expect(counts(3, { returningFromBreak: true })).toBe('3/0/0/0');
    expect(counts(24, { returningFromBreak: true })).toBe('6/6/6/6');
  });

  it('rejects a non-positive or fractional season', () => {
    expect(() => allocateDanielsPhases(0)).toThrow(RangeError);
    expect(() => allocateDanielsPhases(2.5)).toThrow(RangeError);
  });
});

describe('danielsEntryOptions', () => {
  it('applies the DRF4 ch. 10 skip rules', () => {
    expect(danielsEntryOptions({ weeksOfRegularRunning: 2 })).toEqual({
      skipPhaseI: false,
      startAtIII: false,
    });
    expect(danielsEntryOptions({ weeksOfRegularRunning: 6 })).toEqual({
      skipPhaseI: true,
      startAtIII: false,
    });
    expect(danielsEntryOptions({ weeksOfRegularRunning: 8, demandingWeeks: 3 })).toEqual({
      skipPhaseI: true,
      startAtIII: true,
    });
    expect(danielsEntryOptions({ weeksOfRegularRunning: 2, demandingWeeks: 4 })).toEqual({
      skipPhaseI: false,
      startAtIII: false,
    });
    expect(
      danielsEntryOptions({ weeksOfRegularRunning: 20, demandingWeeks: 4, breakWeeks: 4 }),
    ).toEqual({ returningFromBreak: true });
  });
});

describe('danielsToPlanPhase', () => {
  it('uses the fixed mapping into the legacy enum', () => {
    expect(DANIELS_TO_PLAN_PHASE).toEqual({ I: 'base', II: 'build', III: 'build', IV: 'peak' });
    expect(danielsToPlanPhase('III')).toBe('build');
    expect(danielsToPlanPhase('IV', 'taper')).toBe('taper');
    expect(danielsToPlanPhase('I', 'recovery')).toBe('recovery');
    for (const p of DanielsPhase.options) {
      expect(PlanPhase.options).toContain(danielsToPlanPhase(p));
    }
  });
});

describe('progressWeeklyKm (DRF4 ch. 4, 13)', () => {
  it('steps by min(16 km, 1.6 km per run)', () => {
    expect(mileageStepKm(3)).toBe(4.8);
    expect(mileageStepKm(5)).toBe(8);
    expect(mileageStepKm(10)).toBe(16);
    expect(mileageStepKm(12)).toBe(16);
  });

  it('holds a level for 3 weeks, then steps', () => {
    expect(progressWeeklyKm([40], 5, 100)).toBe(40);
    expect(progressWeeklyKm([40, 40], 5, 100)).toBe(40);
    expect(progressWeeklyKm([40, 40, 40], 5, 100)).toBe(48);
    expect(progressWeeklyKm([40, 40, 40, 48], 5, 100)).toBe(48);
    expect(progressWeeklyKm([40, 40, 48, 48], 5, 100)).toBe(48);
    expect(progressWeeklyKm([40, 48, 48, 48], 5, 100)).toBe(56);
  });

  it('a configurable 4-week hold', () => {
    expect(progressWeeklyKm([40, 40, 40], 5, 100, { holdWeeks: 4 })).toBe(40);
    expect(progressWeeklyKm([40, 40, 40, 40], 5, 100, { holdWeeks: 4 })).toBe(48);
    expect(() => progressWeeklyKm([40], 5, 100, { holdWeeks: 2 })).toThrow(RangeError);
    expect(() => progressWeeklyKm([40], 5, 100, { holdWeeks: 5 })).toThrow(RangeError);
  });

  it('treats noisy weeks within half a step as one level and steps from the lowest', () => {
    expect(progressWeeklyKm([30, 31, 30.5], 5, 100)).toBe(38);
    expect(progressWeeklyKm([30, 36, 30.5], 5, 100)).toBe(30.5);
  });

  it('never exceeds the chosen peak', () => {
    expect(progressWeeklyKm([95, 95, 95], 10, 100)).toBe(100);
    expect(progressWeeklyKm([120], 5, 100)).toBe(100);
  });

  it('rejects bad input', () => {
    expect(() => progressWeeklyKm([], 5, 100)).toThrow(RangeError);
    expect(() => progressWeeklyKm([40], 0, 100)).toThrow(RangeError);
    expect(() => progressWeeklyKm([40], 5, 0)).toThrow(RangeError);
    expect(() => progressWeeklyKm([-1], 5, 100)).toThrow(RangeError);
  });
});

describe('phase II cap and marathon range', () => {
  it('phase II <= the last 3 phase I weeks + 16 km', () => {
    expect(phaseIICapKm([20, 30, 30, 30])).toBe(46);
    expect(phaseIICapKm([30, 30, 34])).toBe(46);
    expect(phaseIICapKm([])).toBeUndefined();
  });

  it('marathon weeks vary 0.8-1.0 of peak (DRF4 ch. 16)', () => {
    expect(marathonWeeklyKmRange(110)).toEqual({ minKm: 88, maxKm: 110 });
  });
});

describe('seasonSkeleton', () => {
  it('holds and steps mileage, never above peak, phase II under its cap', () => {
    const season = seasonSkeleton(18, { startKm: 30, runsPerWeek: 6, peakKm: 70 });
    expect(season.map((w) => w.danielsPhase).join('')).toBe(
      `${'I'.repeat(4)}${'II'.repeat(4)}${'III'.repeat(6)}${'IV'.repeat(4)}`,
    );
    const km = season.map((w) => w.weeklyKm);
    expect(km).toEqual([
      30, 30, 30, 39.6, 39.6, 39.6, 46, 46, 46, 55.6, 55.6, 55.6, 65.2, 65.2, 65.2, 70, 70, 70,
    ]);
    // Every rise is one step after a hold of >= 3 weeks.
    for (let i = 1; i < km.length; i++) {
      const rise = (km[i] as number) - (km[i - 1] as number);
      if (rise > 0) {
        expect(rise).toBeLessThanOrEqual(mileageStepKm(6) + 1e-9);
        expect(km.slice(Math.max(0, i - 3), i).every((k) => k === km[i - 1])).toBe(true);
      }
    }
    expect(Math.max(...km)).toBeLessThanOrEqual(70);
    const cap = phaseIICapKm(season.filter((w) => w.danielsPhase === 'I').map((w) => w.weeklyKm));
    for (const w of season.filter((x) => x.danielsPhase === 'II')) {
      expect(w.weeklyKm).toBeLessThanOrEqual(cap as number);
    }
    for (const w of season) expect(w.phase).toBe(danielsToPlanPhase(w.danielsPhase));
  });

  it('caps phase II at start + 16 km when phase I is skipped', () => {
    const season = seasonSkeleton(20, {
      startKm: 40,
      runsPerWeek: 10,
      peakKm: 120,
      skipPhaseI: true,
    });
    const phaseII = season.filter((w) => w.danielsPhase === 'II').map((w) => w.weeklyKm);
    expect(phaseII).toEqual([40, 40, 40, 56, 56, 56, 56, 56]);
    // Phase III is free of the phase II cap.
    expect(season.at(-1)?.weeklyKm).toBeGreaterThan(56);
  });
});

describe('schema compatibility (additive only)', () => {
  it('a plan.json written by main still parses and has no danielsPhase', () => {
    const raw = JSON.parse(readFileSync(path.join(here, 'fixtures', 'plan-main.json'), 'utf8'));
    const plan = TrainingPlan.parse(raw);
    expect(plan.weeks.length).toBeGreaterThan(0);
    for (const w of plan.weeks) expect(w.danielsPhase).toBeUndefined();
    // Round-trips byte-for-byte: no defaults injected.
    expect(JSON.parse(JSON.stringify(plan))).toEqual(raw);
  });

  it('a week may carry danielsPhase; an unknown value is rejected', () => {
    const week = { weekNumber: 1, phase: 'base', focus: 'x', days: [] };
    expect(PlanWeek.parse({ ...week, danielsPhase: 'III' }).danielsPhase).toBe('III');
    expect(() => PlanWeek.parse({ ...week, danielsPhase: 'V' })).toThrow();
  });

  it('leaves the stored-plan enums unchanged', () => {
    expect(PlanPhase.options).toEqual(['base', 'build', 'peak', 'taper', 'recovery']);
    expect(IntensityLabel.options).toEqual(['E', 'M', 'T', 'I', 'R']);
    expect(WorkoutType.options).toEqual([
      'easy',
      'long',
      'recovery',
      'tempo',
      'threshold',
      'interval',
      'repetition',
      'race',
      'rest',
      'cross_training',
    ]);
  });
});
