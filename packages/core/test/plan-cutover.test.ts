/**
 * PLAN-026: what the cut-over must keep working.
 *
 * - Plan progress (PLAN-030) matches activities to the sessions of a Daniels
 *   plan, keyed the same way as a legacy plan.
 * - A plan stored by the legacy planner (no `methodology`, no steps, no
 *   per-session VDOT) still parses, renders to ICS and shows progress.
 * - Demo output is byte-identical for a pinned clock.
 */
import { TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildCoachContext,
  buildPlanSkeleton,
  generatePlan,
  matchPlan,
  mondayOnOrBefore,
  planSessions,
  planToIcs,
} from '../src/coach/index';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory } from '../src/fixtures';
import { planProgressView } from '../src/plan-progress-view';
import { addDays } from '../src/science/index';
import { demoCurrentVdot } from '../src/time-trials';

const NOW = '2026-07-09T00:00:00Z';
const history = () => [...demoHistory(), demoActivity()];

/** A Daniels build plan that starts 3 weeks back, so the demo history falls in it. */
async function danielsPlanOverHistory(): Promise<TrainingPlan> {
  const start = mondayOnOrBefore(addDays('2026-07-09', -21));
  const asOf = addDays(start, -1);
  const activities = history().filter(
    (a) => (a.startDateLocal ?? a.startDate).slice(0, 10) <= asOf,
  );
  const context = buildCoachContext({
    activities,
    profile: DEMO_PROFILE,
    asOfDate: `${asOf}T12:00:00Z`,
  });
  const { plan } = await generatePlan({
    profile: DEMO_PROFILE,
    goal: demoGoal(NOW),
    weeks: 8,
    kind: 'build',
    startDate: start,
    context,
    activities,
    deps: { nowIso: () => NOW },
  });
  return plan;
}

describe('plan progress on a Daniels plan (PLAN-030 x PLAN-026)', () => {
  it('matches the demo runs to Daniels sessions by the usual session keys', async () => {
    const plan = await danielsPlanOverHistory();
    expect(plan.methodology).toBe('daniels');
    const sessions = planSessions(plan);
    expect(sessions.length).toBeGreaterThan(0);
    for (const s of sessions) expect(s.key).toMatch(/^\d{4}-\d{2}-\d{2}\.\d+$/);

    const progress = matchPlan(plan, history(), [], NOW, { profile: DEMO_PROFILE });
    const view = planProgressView(plan, progress, NOW);
    expect(view.summary.completed + view.summary.partial).toBeGreaterThan(0);
    // Structured Daniels sessions keep their steps through the view.
    expect(view.sessions.length).toBe(sessions.length);
  });
});

describe('a plan stored by the legacy planner still loads and renders', () => {
  const legacy = () =>
    buildPlanSkeleton({
      profile: DEMO_PROFILE,
      goal: demoGoal(NOW),
      weeks: 8,
      startDate: '2026-06-15',
      planId: 'legacy-plan',
      kind: 'build',
      createdAt: NOW,
    });

  it('parses as a TrainingPlan with no methodology', () => {
    const stored = JSON.parse(JSON.stringify(legacy()));
    const parsed = TrainingPlan.parse(stored);
    expect(parsed.methodology).toBeUndefined();
    expect(parsed).toEqual(stored);
  });

  it('renders to ICS and shows progress', () => {
    const plan = TrainingPlan.parse(JSON.parse(JSON.stringify(legacy())));
    expect(planToIcs(plan, { now: NOW })).toContain('BEGIN:VCALENDAR');
    const view = planProgressView(
      plan,
      matchPlan(plan, history(), [], NOW, { profile: DEMO_PROFILE }),
      NOW,
    );
    expect(view.summary.completed).toBeGreaterThan(0);
  });
});

describe('demo plans are byte-identical for a pinned clock', () => {
  it('generatePlan with the demo inputs twice gives the same JSON', async () => {
    const run = async () => {
      const activities = demoHistory();
      const goal = { distance: '10k' as const, name: '10k' };
      const context = buildCoachContext({
        activities,
        profile: DEMO_PROFILE,
        goal,
        asOfDate: NOW,
      });
      const r = await generatePlan({
        profile: DEMO_PROFILE,
        goal,
        weeks: 6,
        startDate: NOW.slice(0, 10),
        context,
        activities,
        currentVdot: demoCurrentVdot(NOW),
        deps: { nowIso: () => NOW },
      });
      return JSON.stringify(r);
    };
    const a = await run();
    expect(await run()).toBe(a);
    expect(JSON.parse(a).plan.methodology).toBe('daniels');
  });
});
