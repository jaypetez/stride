import { Activity, RaceGoal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { buildCoachContext } from '../src/coach/context';
import { danielsSlotOffers } from '../src/coach/daniels-proposal';
import {
  formatDanielsPaces,
  formatDanielsPlanFacts,
  formatGoalAssessment,
} from '../src/coach/plan-facts';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory, demoNowIso } from '../src/fixtures';
import { demoDanielsPlan } from '../src/pace-plan-view';

const all = () => [...demoHistory(), demoActivity()];

describe('buildCoachContext as-of semantics (AUD-002)', () => {
  it('reports CTL/ATL/TSB as of an older activity, not as of the latest data', () => {
    const activities = all();
    const old = activities.find((a) => a.id === 'demo-hist-10');
    if (!old) throw new Error('fixture missing');
    const asOf = old.startDateLocal ?? old.startDate;

    const atOld = buildCoachContext({ activities, profile: DEMO_PROFILE, asOfDate: asOf });
    const latest = buildCoachContext({ activities, profile: DEMO_PROFILE });

    expect(atOld.fitness?.date).toBe('2026-06-04');
    expect(atOld.acwr?.date).toBe('2026-06-04');
    expect(latest.fitness?.date).toBe('2026-07-08');
    expect(atOld.fitness?.ctl).toBeLessThan(latest.fitness?.ctl ?? 0);
    // No activity after the reference day leaks into the recent list.
    expect(atOld.recentActivities.every((a) => a.date <= '2026-06-04')).toBe(true);
    expect(atOld.recentActivities[0].date).toBe('2026-06-04');
  });

  it('attributes an evening run west of UTC to its LOCAL date', () => {
    // 19:30 in Los Angeles on Jul 8 = 02:30 UTC on Jul 9.
    const evening = Activity.parse({
      id: 'evening',
      source: 'manual',
      sportType: 'run',
      name: 'Evening Run',
      startDate: '2026-07-09T02:30:00Z',
      startDateLocal: '2026-07-08T19:30:00',
      timezone: 'America/Los_Angeles',
      distance: 10_000,
      movingTime: 3000,
      elapsedTime: 3000,
      averageSpeed: 10_000 / 3000,
    });
    const activities = [...demoHistory(), evening];
    const ctx = buildCoachContext({
      activities,
      profile: DEMO_PROFILE,
      asOfDate: evening.startDateLocal ?? evening.startDate,
    });
    expect(ctx.fitness?.date).toBe('2026-07-08');
    expect(ctx.recentActivities[0]).toMatchObject({ name: 'Evening Run', date: '2026-07-08' });
    expect(ctx.weeklyVolumeKm).toBeGreaterThanOrEqual(10);
  });

  it('accepts a full ISO datetime goal date (integer daysToRace, defined phase)', () => {
    const ctx = buildCoachContext({
      activities: all(),
      profile: DEMO_PROFILE,
      goal: RaceGoal.parse({ distance: '10k', date: '2026-09-06T08:00:00Z' }),
      asOfDate: '2026-07-09T00:00:00Z',
    });
    expect(ctx.daysToRace).toBe(59);
    expect(ctx.planPhase).toBe('build');
  });

  it('pins generatedAt to the supplied asOfDate (deterministic output)', () => {
    const ctx = buildCoachContext({
      activities: all(),
      profile: DEMO_PROFILE,
      asOfDate: '2026-07-09T00:00:00Z',
    });
    expect(ctx.generatedAt).toBe('2026-07-09T00:00:00Z');
  });
});

describe('demo goal / now (AUD-008)', () => {
  it('anchors demo "today" to the bundled history unless pinned', () => {
    expect(demoNowIso()).toBe('2026-07-09T00:00:00Z');
    expect(demoNowIso('2027-01-01T00:00:00Z')).toBe('2027-01-01T00:00:00Z');
  });

  it('puts the demo race in the future with a defined phase, wherever "now" is', () => {
    for (const now of [demoNowIso(), '2027-03-15T12:00:00Z']) {
      const ctx = buildCoachContext({
        activities: all(),
        profile: DEMO_PROFILE,
        goal: demoGoal(now),
        asOfDate: now,
      });
      expect(ctx.daysToRace).toBeGreaterThan(0);
      expect(ctx.planPhase).toBeDefined();
    }
    expect(demoGoal().date).toBe('2026-09-06');
  });
});

describe('Daniels plan facts for the coach (PLAN-027)', () => {
  const NOW = '2026-07-09T00:00:00Z';

  it('lists phase names, quality steps, caps and offers, and is deterministic', async () => {
    const plan = await demoDanielsPlan(NOW);
    const offers = danielsSlotOffers(plan);
    const facts = formatDanielsPlanFacts(plan, { offers });
    expect(facts).toBe(formatDanielsPlanFacts(plan, { offers }));
    expect(facts.split('\n')[0]).toMatch(/^DANIELS PLAN FACTS/);
    for (const w of plan.weeks) expect(facts).toContain(`Week ${w.weekNumber} - `);
    expect(facts).toMatch(/Q1 Tue: .+ \[R-B1\] - 10 min E/);
    expect(facts).toContain('libraryId options for this slot: R-B1');
    expect(facts).toMatch(/Cap usage \(session \/ Daniels cap\): .*long run [\d.]+\/[\d.]+ km/);
    // No goal assessment passed: no goal line.
    expect(facts).not.toContain('Goal time');
  });

  it('formats a goal assessment from its computed fields only', () => {
    expect(formatGoalAssessment({ estimate: true, rating: null, reason: 'no race yet' })).toBe(
      'Goal time: not rated (no race yet).',
    );
    expect(
      formatGoalAssessment({
        estimate: true,
        rating: 'stretch',
        goalTimeSec: 2520,
        requiredVdot: 49.1,
        currentVdot: 47.5,
        predictedTimeSec: 2589,
      }),
    ).toBe('Goal time 42:00: stretch (needs VDOT 49.1, current 47.5); predicted 43:09.');
  });

  it('renders the paces with zone letters from danielsPaces', () => {
    const line = formatDanielsPaces(50);
    expect(line).toMatch(/^E \d:\d\d\/km-\d:\d\d\/km, M \d:\d\d\/km, T \d:\d\d\/km, I /);
    expect(line).toMatch(/R \d:\d\d per 400 m$/);
  });
});
