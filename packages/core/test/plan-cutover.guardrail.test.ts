/**
 * Guardrail test for PLAN-026 (AGENTS.md rule 2): every plan the cut-over
 * surfaces can produce (CLI `plan`, `POST /plan`, MCP `generate_plan`, all
 * through `generatePlan`) is a Daniels plan that passes `validatePlan` and
 * `validateDanielsPlan` with zero errors, and is exactly what
 * `buildDanielsPlan` builds from `danielsPlanInputs`.
 *
 * A property grid over what the surfaces accept: distance (5k, 10k, half,
 * marathon, custom) x weeks 1–52 (build 4–16) x run days 3–7 x long-run day x
 * unavailable days x history (none, a few short runs, 30 and 80 km/week, a
 * spike) x VDOT 30–70 or the profile's, with and without a goal date or goal
 * time. Every corner plus a seeded sample of the interior.
 */
import {
  Activity,
  AthleteProfile,
  type PlanKind,
  type PlanPreferencesInput,
  type RaceGoal,
  type TrainingPlan,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildAthletePlan,
  buildCoachContext,
  danielsPlanInputs,
  generatePlan,
  planHistoryRuns,
  validateDanielsPlan,
  validatePlan,
} from '../src/coach/index';
import { addDays } from '../src/science/index';

const ASOF = '2026-03-02T07:00:00Z';
const START = '2026-03-02';

type History = 'none' | 'sparse' | 'moderate' | 'high' | 'spike';

interface Case {
  goal: RaceGoal;
  kind: PlanKind;
  weeks: number;
  prefs: PlanPreferencesInput;
  history: History;
  vdot: number | null;
}

/** mulberry32: a seeded PRNG, so the sample is the same on every run. */
function prng(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function runOn(day: string, km: number, i: number): Activity {
  return Activity.parse({
    id: `h-${day}-${i}`,
    source: 'strava',
    sportType: 'run',
    name: 'Run',
    startDate: `${day}T07:00:00Z`,
    startDateLocal: `${day}T07:00:00Z`,
    distance: km * 1000,
    movingTime: Math.round(km * 330),
    elapsedTime: Math.round(km * 340),
  });
}

/** Six weeks of history before the plan, by profile. */
function history(h: History): Activity[] {
  const out: Activity[] = [];
  for (let k = 1; k <= 42; k++) {
    const day = addDays(START, -k);
    const dow = k % 7;
    if (h === 'sparse' && dow === 2) out.push(runOn(day, 2, k));
    if (h === 'moderate' && [1, 3, 5].includes(dow)) out.push(runOn(day, dow === 1 ? 12 : 9, k));
    if (h === 'high' && dow !== 4) out.push(runOn(day, dow === 1 ? 22 : 11.6, k));
    if (h === 'spike' && [2, 5].includes(dow)) out.push(runOn(day, 5, k));
    if (h === 'spike' && k === 3) out.push(runOn(day, 28, k));
  }
  return out;
}

const GOALS: RaceGoal[] = [
  { distance: '5k', name: '5k' },
  { distance: '10k', name: '10k' },
  { distance: 'half', name: 'half' },
  { distance: 'marathon', name: 'marathon' },
  { distance: 'custom', name: '15k', customDistanceM: 15_000 },
  { distance: 'custom', name: '50k', customDistanceM: 50_000 },
];

function grid(): Case[] {
  const out: Case[] = [];
  for (const goal of GOALS) {
    for (const weeks of [1, 52]) {
      for (const runDaysPerWeek of [3, 7]) {
        for (const history of ['none', 'high'] as const) {
          out.push({ goal, kind: 'race', weeks, prefs: { runDaysPerWeek }, history, vdot: 30 });
          out.push({ goal, kind: 'race', weeks, prefs: { runDaysPerWeek }, history, vdot: 70 });
        }
      }
    }
  }
  for (const weeks of [4, 16]) {
    for (const runDaysPerWeek of [3, 7]) {
      for (const history of ['none', 'sparse', 'high'] as const) {
        out.push({
          goal: { distance: '10k', name: '10k' },
          kind: 'build',
          weeks,
          prefs: { runDaysPerWeek },
          history,
          vdot: null,
        });
      }
    }
  }
  const rnd = prng(601);
  const pick = <T>(xs: readonly T[]): T => xs[Math.floor(rnd() * xs.length)] as T;
  const histories: History[] = ['none', 'sparse', 'moderate', 'high', 'spike'];
  for (let i = 0; i < 120; i++) {
    const kind: PlanKind = rnd() < 0.2 ? 'build' : 'race';
    const base = pick(GOALS);
    const goal: RaceGoal = { ...base };
    if (kind === 'race' && rnd() < 0.4) goal.date = addDays(START, 7 + Math.floor(rnd() * 300));
    if (kind === 'race' && rnd() < 0.4) {
      const perKm = 240 + Math.floor(rnd() * 180);
      const m =
        base.distance === 'custom'
          ? (base.customDistanceM ?? 10_000)
          : { '5k': 5000, '10k': 10_000, half: 21_097.5, marathon: 42_195 }[base.distance];
      goal.goalTimeSec = Math.round((m / 1000) * perKm);
    }
    const runDaysPerWeek = 3 + Math.floor(rnd() * 5);
    const prefs: PlanPreferencesInput = { runDaysPerWeek, longRunDay: 1 + Math.floor(rnd() * 7) };
    if (runDaysPerWeek < 6 && rnd() < 0.3) {
      prefs.unavailableDays = [((prefs.longRunDay ?? 7) % 7) + 1];
    }
    out.push({
      goal,
      kind,
      weeks: kind === 'build' ? 4 + Math.floor(rnd() * 13) : 1 + Math.floor(rnd() * 52),
      prefs,
      history: pick(histories),
      vdot: rnd() < 0.2 ? null : 30 + Math.round(rnd() * 40),
    });
  }
  return out;
}

const label = (c: Case) =>
  `${c.kind} ${c.goal.distance}${c.goal.customDistanceM ?? ''} ${c.weeks}w ` +
  `${JSON.stringify(c.prefs)} ${c.history} vdot=${c.vdot}` +
  `${c.goal.date ? ` date=${c.goal.date}` : ''}${c.goal.goalTimeSec ? ` goal=${c.goal.goalTimeSec}s` : ''}`;

const profile = AthleteProfile.parse({ vdot: 45, experienceLevel: 'intermediate' });

describe('PLAN-026: every plan the surfaces can generate is a valid Daniels plan', () => {
  const cases = grid();

  it(`covers the grid (${cases.length} cases)`, () => {
    expect(cases.length).toBeGreaterThan(150);
  });

  it('generatePlan: methodology daniels, steps and VDOT on every run, zero guardrail errors', async () => {
    const baselines = new Map<string, number>();
    for (const c of cases) {
      const where = label(c);
      const goal: RaceGoal = { ...c.goal, preferences: { ...c.prefs } as RaceGoal['preferences'] };
      const activities = history(c.history);
      const context = buildCoachContext({ activities, profile, goal, asOfDate: ASOF });
      const currentVdot = c.vdot === null ? null : { vdot: c.vdot, source: 'race' as const };
      const result = await generatePlan({
        profile,
        goal,
        weeks: c.weeks,
        kind: c.kind,
        startDate: START,
        context,
        activities,
        currentVdot,
        deps: { nowIso: () => ASOF },
      });
      const plan: TrainingPlan = result.plan;
      expect(result.validation.valid, where).toBe(true);
      expect(plan.methodology, where).toBe('daniels');

      // Exactly the builder's plan from the shared inputs.
      const inputs = danielsPlanInputs({
        profile,
        runs: planHistoryRuns(activities),
        asOf: ASOF,
        currentVdot,
        trainingVdot: context.fitnessSeed?.vdot ?? null,
      });
      const { result: built, baseline } = buildAthletePlan(inputs, {
        goal,
        startDate: START,
        weeks: c.weeks,
        asOf: ASOF,
        planId: plan.id,
        athleteContext: {
          ...(context.fitness
            ? { seedCtl: context.fitness.ctl, seedAtl: context.fitness.atl }
            : {}),
          experienceLevel: profile.experienceLevel,
        },
        ...(c.kind === 'build' ? { kind: c.kind } : {}),
      });
      expect(plan, where).toEqual(built.plan);
      baselines.set(baseline, (baselines.get(baseline) ?? 0) + 1);

      // The builder validated with the CTL ramp context too (seed CTL/ATL).
      const ctx = built.guardrailContext;
      expect(ctx.seedCtl, where).toBe(context.fitness?.ctl);
      expect(ctx.experienceLevel, where).toBe(profile.experienceLevel);
      const errors = (v: ReturnType<typeof validatePlan>) =>
        v.violations.filter((x) => x.severity === 'error');
      expect(errors(validatePlan(plan, ctx)), where).toEqual([]);
      expect(errors(validateDanielsPlan(plan, ctx)), where).toEqual([]);

      const runs = plan.weeks.flatMap((w) =>
        w.days.flatMap((d) => d.sessions).filter((s) => s.type !== 'rest'),
      );
      expect(runs.length, where).toBeGreaterThan(0);
      for (const s of runs) {
        expect(s.vdot, where).toBeGreaterThan(0);
        expect(s.thresholdSpeedMps, where).toBeGreaterThan(0);
      }
      expect(
        runs.filter((s) => s.libraryId).every((s) => (s.steps?.length ?? 0) > 0),
        where,
      ).toBe(true);
      if (c.kind === 'build') {
        expect(JSON.stringify(plan).toLowerCase(), where).not.toContain('taper');
        expect(
          runs.some((s) => s.type === 'race'),
          where,
        ).toBe(false);
      } else {
        expect(
          plan.weeks.at(-1)?.days.some((d) => d.sessions[0]?.type === 'race'),
          where,
        ).toBe(true);
      }
    }
    // The full 30-day spike baseline is the rule; the coarser ones are rare
    // corners (see buildAthletePlan).
    expect(baselines.get('recent-runs') ?? 0).toBeGreaterThan(cases.length * 0.9);
  }, 240_000);
});
