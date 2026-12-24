import { RaceGoal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { buildDanielsPlan } from '../src/coach/daniels-plan';
import { longRunProgress, longRunThresholdM } from '../src/coach/long-runs';
import { planSessions } from '../src/coach/matching';
import { sessionTotals } from '../src/coach/steps';

const { plan, marathon } = buildDanielsPlan({
  goal: RaceGoal.parse({ distance: 'marathon', date: '2026-11-01' }),
  vdot: 50,
  recentWeeklyKm: 70,
  startDate: '2026-06-29',
  weeks: 18,
  asOf: '2026-06-28T00:00:00Z',
  planId: 'm',
});

describe('longRunProgress', () => {
  it('counts the same 30 km runs the marathon builder planned', () => {
    const p = longRunProgress({ plan, runs: [], asOf: '2026-06-28' });
    expect(p.plannedCount).toBe(marathon?.longRuns30k.length);
    expect(p).toMatchObject({
      longestM: null,
      longestDate: null,
      count: 0,
      marathonPaceDoneSec: 0,
    });
    expect(p.marathonPacePlannedSec).toBeGreaterThan(0);
  });

  it('moves a session from planned to done when it is completed, never both', () => {
    const m = planSessions(plan).find(
      (s) =>
        s.session.type !== 'race' &&
        sessionTotals(s.session.steps ?? []).byIntensity.M.durationSec > 0,
    );
    if (!m) throw new Error('no M session');
    const p = longRunProgress({
      plan,
      runs: [],
      asOf: m.date,
      progress: {
        planId: 'm',
        updatedAt: '',
        overrides: [],
        entries: [
          { key: m.key, date: m.date, index: m.index, status: 'completed', source: 'matcher' },
        ],
      },
    });
    expect(p.marathonPaceDoneSec).toBe(
      sessionTotals(m.session.steps ?? []).byIntensity.M.durationSec,
    );
    expect(p.marathonPaceDoneSec).toBeLessThan(p.marathonPacePlannedSec);
  });

  it('leaves the plan untouched', () => {
    const before = structuredClone(plan);
    longRunProgress({ plan, runs: [], asOf: '2026-08-01' });
    expect(plan).toEqual(before);
  });

  it('sets the threshold by race class', () => {
    expect(longRunThresholdM(42_195)).toBe(30_000);
    expect(longRunThresholdM(10_000)).toBe(14_000);
  });
});
