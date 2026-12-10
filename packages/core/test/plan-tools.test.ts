import { AthleteProfile, type TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  COACH_TOOLS,
  type CoachDataProvider,
  currentPlanWeekNumber,
  describeSteps,
  pacesProvenance,
  planWeekFacts,
  runCoachTool,
  weekIntensityVsCaps,
} from '../src/coach/index';
import { buildPlanSkeleton } from '../src/coach/planner';
import { DEMO_PROFILE, demoGoal } from '../src/fixtures';
import { demoDanielsPlan } from '../src/pace-plan-view';
import { danielsPaces } from '../src/science/daniels';
import { resolveCurrentVdot } from '../src/science/vdot-resolver';
import { demoVdotInputs } from '../src/time-trials';

const NOW = '2026-07-09T00:00:00Z';

/** The tool list before PLAN-027; the new list must extend it, never reorder it. */
const BEFORE_PLAN_027 = [
  'get_training_load',
  'get_recent_activities',
  'get_pace_zones',
  'get_next_workout_inputs',
  'get_plan_context',
  'get_races',
];

const base: CoachDataProvider = {
  getContext: () => ({ generatedAt: NOW, profile: AthleteProfile.parse({}), recentActivities: [] }),
  getZones: () => ({ hr: [], pace: [] }),
};

describe('coach toolset is append-only (PLAN-027)', () => {
  it('is a strict prefix-extension of the previous list', () => {
    const names = COACH_TOOLS.map((t) => t.name);
    expect(names.slice(0, BEFORE_PLAN_027.length)).toEqual(BEFORE_PLAN_027);
    expect(names.slice(BEFORE_PLAN_027.length)).toEqual(['get_training_paces', 'get_plan_week']);
  });
});

describe('get_training_paces', () => {
  it('returns the resolved VDOT, its provenance and the Daniels paces', async () => {
    const inputs = demoVdotInputs(NOW);
    const r = await runCoachTool({ ...base, getVdotInputs: () => inputs }, 'get_training_paces');
    const resolution = resolveCurrentVdot(inputs);
    const vdot = resolution.vdot as number;
    expect(r.data).toEqual({
      asOf: '2026-07-09',
      vdot,
      source: resolution.source,
      provenance: pacesProvenance(resolution, inputs.races),
      danielsPaces: danielsPaces(vdot),
    });
    expect(r.summary).toMatch(/^VDOT [\d.]+ from a .*\. Paces: E .* M .* T .* I .* R .*\.$/);
  });

  it('reports no VDOT without inputs, or when nothing resolves', async () => {
    const none = await runCoachTool(base, 'get_training_paces');
    expect(none.data).toMatchObject({ vdot: null, danielsPaces: null, asOf: null });
    expect(none.summary).toMatch(/No current VDOT/);
    const empty = await runCoachTool(
      { ...base, getVdotInputs: () => ({ asOf: NOW }) },
      'get_training_paces',
    );
    expect(empty.data).toMatchObject({ vdot: null, asOf: '2026-07-09', provenance: null });
  });
});

describe('get_plan_week', () => {
  it('returns the week holding today with steps, step text and cap usage', async () => {
    const plan = await demoDanielsPlan(NOW);
    const provider = { ...base, getPlan: () => plan };
    const r = await runCoachTool(provider, 'get_plan_week');
    const week = plan.weeks[0];
    expect(r.data).toEqual(planWeekFacts(plan, week));
    const facts = r.data as ReturnType<typeof planWeekFacts>;
    expect(facts.weekNumber).toBe(1);
    expect(facts.phaseName).toBe('Phase I (foundation and injury prevention)');
    expect(facts.caps).toEqual(weekIntensityVsCaps(week));
    expect(r.summary).toMatch(/^Week 1 of 8, Phase I \(foundation and injury prevention\): /);
  });

  it('returns a chosen week; its quality sessions carry steps and describeSteps text', async () => {
    const plan = await demoDanielsPlan(NOW);
    const r = await runCoachTool({ ...base, getPlan: () => plan }, 'get_plan_week', { week: 4 });
    const facts = r.data as ReturnType<typeof planWeekFacts>;
    expect(facts.danielsPhase).toBe('II');
    const quality = facts.days.flatMap((d) => d.sessions).filter((s) => s.libraryId);
    expect(quality.length).toBeGreaterThan(0);
    for (const s of quality) {
      expect(s.steps).not.toBeNull();
      expect(s.stepsText).toBe(describeSteps(s.steps ?? []));
    }
  });

  it('reports a week outside the plan, and no plan', async () => {
    const plan = await demoDanielsPlan(NOW);
    const out = await runCoachTool({ ...base, getPlan: () => plan }, 'get_plan_week', { week: 20 });
    expect(out.summary).toBe('Week 20 is not in this 8-week plan.');
    expect(out.data).toEqual({ planId: plan.id, weeksTotal: 8, weekNumber: null });
    const none = await runCoachTool({ ...base, getPlan: () => null }, 'get_plan_week');
    expect(none.data).toBeNull();
    expect(none.summary).toMatch(/No saved plan/);
    await expect(runCoachTool(base, 'get_plan_week', { week: 0 })).rejects.toThrow();
  });

  it('projects a legacy plan without Daniels fields or caps', () => {
    const legacy: TrainingPlan = buildPlanSkeleton({
      profile: DEMO_PROFILE,
      goal: demoGoal(NOW),
      weeks: 4,
      startDate: '2026-07-06',
      planId: 'legacy',
      createdAt: NOW,
    });
    const facts = planWeekFacts(legacy, legacy.weeks[0]);
    expect(facts.methodology).toBeNull();
    expect(facts.danielsPhase).toBeNull();
    expect(facts.caps).toBeNull();
  });
});

describe('currentPlanWeekNumber', () => {
  it('finds the week holding a day, clamping before and after the plan', async () => {
    const plan = await demoDanielsPlan(NOW);
    // The demo plan's week 1 is Mon 2026-07-13 .. Sun 2026-07-19.
    expect(currentPlanWeekNumber(plan, '2026-07-01')).toBe(1);
    expect(currentPlanWeekNumber(plan, NOW)).toBe(1);
    expect(currentPlanWeekNumber(plan, '2026-07-19')).toBe(1);
    expect(currentPlanWeekNumber(plan, '2026-07-20')).toBe(2);
    expect(currentPlanWeekNumber(plan, '2026-08-20T10:00:00Z')).toBe(6);
    expect(currentPlanWeekNumber(plan, '2027-01-01')).toBe(8);
    expect(currentPlanWeekNumber({ ...plan, weeks: [] }, NOW)).toBe(1);
  });
});
