import { RaceGoal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { buildDanielsPlan } from '../src/coach/daniels-plan';
import { longRunProgress, longRunReadiness, longRunThresholdM } from '../src/coach/long-runs';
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

describe('longRunReadiness', () => {
  // The last ten weeks before 1 November start on Monday 24 August.
  const run = (date: string, distanceM: number, sportType = 'run') => ({
    date,
    distanceM,
    sportType,
  });
  const at = (asOf: string, runs: ReturnType<typeof run>[] = []) =>
    longRunReadiness({ plan, runs, asOf });

  it('goes by the plan while its long runs are ahead, as the builder does', () => {
    expect(at('2026-06-28')).toEqual({
      windowStart: '2026-08-24',
      basis: 'planned',
      longestM: marathon?.longestFinalWeeksM,
      isShort: false,
    });
  });

  it('goes by the runs done once those weeks are over', () => {
    const late = '2026-10-31';
    expect(at(late, [run('2026-09-20', 18_000)])).toMatchObject({
      basis: 'done',
      longestM: 18_000,
      isShort: true,
    });
    expect(at(late, [run('2026-09-20', 30_000)])).toMatchObject({ basis: 'done', isShort: false });
    // 24.8 km on the watch is a 25 km run.
    expect(at(late, [run('2026-09-20', 24_800)])?.isShort).toBe(false);
    expect(at(late, [run('2026-09-20', 24_700)])?.isShort).toBe(true);
  });

  it('leaves out older runs, rides and the race itself', () => {
    const runs = [
      run('2026-08-23', 32_000),
      run('2026-09-20', 60_000, 'ride'),
      run('2026-11-01', 42_195),
    ];
    expect(at('2026-11-01', runs)).toMatchObject({ basis: 'done', longestM: null, isShort: true });
  });

  it('has nothing to say without a race date', () => {
    const { date: _, ...goal } = plan.goal;
    expect(longRunReadiness({ plan: { ...plan, goal }, runs: [], asOf: '2026-10-01' })).toBeNull();
  });
});
