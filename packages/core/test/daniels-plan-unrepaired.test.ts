import { describe, expect, it } from 'vitest';
import { buildDanielsPlan, type DanielsPlanParams, validateDanielsPlan } from '../src/index';

const params: DanielsPlanParams = {
  goal: { distance: 'marathon', date: '2027-02-28' },
  vdot: 45,
  recentWeeklyKm: 30,
  recentRuns: [
    { date: '2026-12-25', distanceM: 14_000 },
    { date: '2026-12-30', distanceM: 8_000 },
  ],
  weeks: 8,
  startDate: '2027-01-04',
  asOf: '2027-01-01T08:00:00Z',
  planId: 'unrepaired',
  preferences: { runDaysPerWeek: 3, longRunDay: 7 },
};

describe('buildDanielsPlan: the plan before its repairs (#1088)', () => {
  it('is returned with the repairs, breaks a limit and differs from the safe plan', () => {
    const r = buildDanielsPlan(params);
    expect(r.repairs.length).toBeGreaterThan(0);
    const first = r.unrepaired;
    if (!first) throw new Error('no unrepaired plan');
    expect(validateDanielsPlan(first, r.guardrailContext).valid).toBe(false);
    expect(validateDanielsPlan(r.plan, r.guardrailContext).valid).toBe(true);
    expect(first.weeks).not.toEqual(r.plan.weeks);
  });

  it('is absent when nothing had to change', () => {
    const r = buildDanielsPlan({
      ...params,
      goal: { distance: '10k', date: '2027-02-28' },
      recentWeeklyKm: 50,
      preferences: { runDaysPerWeek: 5 },
    });
    expect(r.repairs).toEqual([]);
    expect(r.unrepaired).toBeUndefined();
  });
});
