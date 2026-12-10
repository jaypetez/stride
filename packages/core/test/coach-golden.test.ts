import { describe, expect, it } from 'vitest';
import { analyzeWorkout, generatePlan } from '../src/coach/index';
import { DEMO_PROFILE, demoActivity } from '../src/fixtures';

describe('coach golden snapshots (deterministic, offline)', () => {
  it('analyzes a demo workout the same way every time', async () => {
    const r = await analyzeWorkout({ activity: demoActivity(), profile: DEMO_PROFILE });
    expect({ headline: r.headline, explanation: r.explanation }).toMatchSnapshot();
  });

  // PLAN-026: the Daniels builder's plan (phases I-IV, distance-first sessions,
  // the taper and race week), no longer the legacy skeleton's. With no history
  // it starts at PLAN_MIN_START_WEEKLY_KM at the profile's VDOT.
  it('builds a stable periodized 10k plan', async () => {
    const { plan } = await generatePlan({
      profile: DEMO_PROFILE,
      goal: { distance: '10k', name: '10k' },
      weeks: 8,
      startDate: '2026-07-13',
      deps: { nowIso: () => '2026-07-09T00:00:00Z' },
    });
    expect(plan.methodology).toBe('daniels');
    const sessions = plan.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions));
    expect(sessions.every((s) => s.vdot === DEMO_PROFILE.vdot)).toBe(true);
    // Snapshot only stable structure — never volatile ids/dates.
    const projection = plan.weeks.map((w) => ({
      week: w.weekNumber,
      phase: w.phase,
      danielsPhase: w.danielsPhase,
      targetTss: w.targetTss,
      targetDistanceKm: w.targetDistanceKm,
      sessions: w.days
        .flatMap((d) => d.sessions)
        .filter((s) => s.type !== 'rest')
        .map((s) => s.type),
    }));
    expect(projection).toMatchSnapshot();
  });
});
