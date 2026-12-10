/**
 * PLAN-043: the plan view behind the web "Training plan" card. It only gathers
 * the PLAN-040 view models; these tests pin the gathering, the legacy-plan
 * fallbacks and the bullet positions (the only numbers it adds).
 */
import type { PlanProgress, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildPlanSkeleton,
  PLAN_DOCS_LINKS,
  planView,
  seasonStrip,
  sessionPaces,
  WEEKDAY_SHORT,
  weekdayOf,
  workoutGlyph,
} from '../src/coach/index';
import { DEMO_NOW_ISO, DEMO_PROFILE, demoGoal } from '../src/fixtures';
import { DEMO_PLAN_LEAD_DAYS, demoPlanView } from '../src/plan-view-data';

const NOW = DEMO_NOW_ISO; // 2026-07-09, a Thursday

describe('demoPlanView', () => {
  it('is the 12-week Daniels season through the demo race, with today in week 4', async () => {
    const { plan, progress, visuals } = await demoPlanView(NOW);
    expect(DEMO_PLAN_LEAD_DAYS).toBe(21);
    expect(plan.startDate).toBe('2026-06-15');
    expect(plan.weeks).toHaveLength(12);
    expect(visuals.legacy).toBe(false);
    expect(visuals.focusWeek).toBe(4);
    expect(visuals.strip.raceWeek).toBe(12);
    expect(visuals.summary).toBe('Week 4 of 12, phase II, 7 of 53 km done, two quality sessions.');
    expect(progress.planId).toBe(plan.id);
    // Completed (solid) bars in the weeks the bundled history covers.
    expect(visuals.strip.weeks.slice(0, 3).every((w) => w.completedKm > 0)).toBe(true);
  });

  it('is deterministic for a pinned clock', async () => {
    const a = JSON.stringify(await demoPlanView(NOW));
    const b = JSON.stringify(await demoPlanView(NOW));
    expect(a).toBe(b);
  });
});

describe('planView', () => {
  it('lays every week out as seven Monday-first day lanes with today flagged once', async () => {
    const { visuals } = await demoPlanView(NOW);
    for (const w of visuals.weeks) {
      expect(w.days.map((d) => d.weekday)).toEqual([...WEEKDAY_SHORT]);
      expect(w.days[0]?.date).toBe(w.startDate);
      expect(w.days[6]?.date).toBe(w.endDate);
    }
    const todays = visuals.weeks.flatMap((w) => w.days.filter((d) => d.isToday));
    expect(todays.map((d) => d.date)).toEqual(['2026-07-09']);
    expect(visuals.weeks.find((w) => w.isToday)?.weekNumber).toBe(4);
  });

  it('gives structured sessions a glyph, steps text, pace ranges and a progress status', async () => {
    const { plan, visuals } = await demoPlanView(NOW);
    const week4 = visuals.weeks[3];
    const thursday = week4?.days[3]?.sessions[0];
    const source = plan.weeks[3]?.days.find((d) => d.day === 4)?.sessions[0] as WorkoutSuggestion;
    expect(thursday).toMatchObject({ key: '2026-07-09.0', quality: 'T', status: 'pending' });
    expect(thursday?.glyph).toEqual(workoutGlyph(source.steps));
    expect(thursday?.stepsText).toMatch(/T/);
    expect(thursday?.paces.map((p) => p.zone)).toEqual(['E', 'T', 'R']);
    expect(thursday?.paces.every((p) => /^\d+:\d\d(–\d+:\d\d)?$/.test(p.label))).toBe(true);
    // A past session the bundled history fulfilled, and a rest day.
    const statuses = visuals.weeks[0]?.days.flatMap((d) => d.sessions.map((s) => s.status));
    expect(statuses).toContain('completed');
    const rest = week4?.days.find((d) => d.isRest);
    expect(rest?.sessions.every((s) => s.status === null && s.key === null)).toBe(true);
  });

  it('places the caps bullets on one shared scale per week (0..1)', async () => {
    const { visuals } = await demoPlanView(NOW);
    for (const w of visuals.weeks) {
      const e = w.caps.zones.find((z) => z.zone === 'E');
      expect(e).toMatchObject({ sessionPos: null, capPos: null });
      const pos = w.caps.zones.flatMap((z) => [z.sessionPos, z.capPos]).filter((p) => p !== null);
      expect(Math.max(...(pos as number[]))).toBe(1);
      for (const p of pos as number[]) expect(p).toBeGreaterThanOrEqual(0);
      if (w.caps.long) expect(Math.max(w.caps.long.pos, w.caps.long.capPos)).toBe(1);
    }
  });

  it('links "why this pace?" and the caps to existing methods-page anchors', () => {
    expect(PLAN_DOCS_LINKS.paces).toMatch(/daniels\.md#paces$/);
    expect(PLAN_DOCS_LINKS.caps).toMatch(/daniels\.md#caps$/);
    expect(PLAN_DOCS_LINKS.season).toMatch(/daniels\.md#season$/);
  });

  it('renders a legacy plan (no steps, no Daniels phase) without glyphs or steps text', () => {
    const plan: TrainingPlan = buildPlanSkeleton({
      profile: DEMO_PROFILE,
      goal: demoGoal(NOW),
      weeks: 4,
      startDate: '2026-07-06',
      planId: 'legacy',
      createdAt: NOW,
    });
    for (const w of plan.weeks) {
      delete w.danielsPhase;
      for (const d of w.days) for (const s of d.sessions) delete s.steps;
    }
    const v = planView(plan, undefined, NOW);
    expect(v.legacy).toBe(true);
    expect(v.strip.bands).toEqual([]);
    expect(v.weeks.every((w) => w.danielsPhase === null)).toBe(true);
    const sessions = v.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions));
    expect(sessions.every((s) => s.glyph === null && s.stepsText === null)).toBe(true);
    const runs = sessions.filter((s) => s.distanceKm !== null && s.type !== 'race');
    expect(runs.some((s) => s.paces.length === 1)).toBe(true);
    expect(v.summary).toMatch(/^Week 1 of 4 starts \d{4}-\d\d-\d\d, \d+ km planned/);
  });

  it('ignores progress for another plan', async () => {
    const { plan } = await demoPlanView(NOW);
    const other: PlanProgress = {
      planId: 'someone-else',
      updatedAt: NOW,
      entries: [
        {
          key: '2026-06-16.0',
          date: '2026-06-16',
          index: 0,
          status: 'completed',
          actualDistanceM: 9000,
          source: 'matcher',
        },
      ],
      overrides: [],
    };
    const v = planView(plan, other, NOW);
    expect(v.strip).toEqual(seasonStrip(plan, undefined, NOW));
  });
});

describe('sessionPaces', () => {
  const steady = (secPerKm: number): WorkoutSuggestion => ({
    type: 'easy',
    title: 'Easy',
    description: '',
    rationale: '',
    targetPaceSecPerKm: secPerKm,
  });

  it('converts to per-mile in imperial units', () => {
    expect(sessionPaces(steady(300), 'metric')).toEqual([
      { zone: 'E', zoneIndex: 0, label: '5:00' },
    ]);
    expect(sessionPaces(steady(300), 'imperial')).toEqual([
      { zone: 'E', zoneIndex: 0, label: '8:03' },
    ]);
  });

  it('takes the widest band per zone from the steps', () => {
    const s: WorkoutSuggestion = {
      ...steady(300),
      type: 'interval',
      steps: [
        {
          kind: 'warmup',
          intensity: 'E',
          durationSec: 600,
          paceRange: { fastSecPerKm: 300, slowSecPerKm: 340 },
        },
        {
          repeat: 3,
          steps: [
            {
              kind: 'work',
              intensity: 'I',
              distanceM: 1000,
              paceRange: { fastSecPerKm: 230, slowSecPerKm: 232 },
            },
            { kind: 'recovery', intensity: 'jog', durationSec: 180 },
          ],
        },
        {
          kind: 'cooldown',
          intensity: 'E',
          durationSec: 600,
          paceRange: { fastSecPerKm: 310, slowSecPerKm: 350 },
        },
      ],
    };
    expect(sessionPaces(s, 'metric')).toEqual([
      { zone: 'E', zoneIndex: 0, label: '5:50–5:00' },
      { zone: 'I', zoneIndex: 3, label: '3:52–3:50' },
    ]);
  });

  it('gives rest and races no pace', () => {
    expect(sessionPaces({ ...steady(300), type: 'rest' }, 'metric')).toEqual([]);
    expect(sessionPaces({ ...steady(300), type: 'race' }, 'metric')).toEqual([]);
  });
});

describe('weekdayOf', () => {
  it('names the weekday from the date, so mid-week plan starts label their lanes right', () => {
    expect(weekdayOf('2026-07-09')).toBe('Thu');
    expect(weekdayOf('2026-07-13T08:00:00Z')).toBe('Mon');
    expect(weekdayOf('2026-07-12')).toBe('Sun');
  });
});
