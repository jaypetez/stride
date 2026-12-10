/**
 * Guardrail test for PLAN-033 (AGENTS.md rule 2): every plan a disruption can
 * produce passes `validatePlan`, keeps its history, and never carries more
 * load than the plan it replaces.
 *
 * A property grid: race distance x weeks x weekly km x VDOT x a random `asOf`
 * inside the plan x a break of 0-40 days before it, then each disruption
 * (the break, an illness of each kind, a readiness pattern) on top. Every case
 * asserts:
 *
 * 1. every day before `asOf`, and every day with a run, is unchanged;
 * 2. no week holds more distance, TSS or quality sessions than the plan it
 *    replaces planned for it, past days counted as run (`neverAddsLoad`);
 * 3. the race stays on race day;
 * 4. the result reports `valid`, and `validatePlan` against the real runs
 *    finds no error the disruption made (history findings are warnings).
 */
import type { PlanDay, PlanProgress, Readiness, TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptForGap,
  adaptForIllness,
  applyReadinessToPlan,
  type DisruptionResult,
  detectGap,
  type IllnessKind,
  neverAddsLoad,
  planDayDate,
  validatePlan,
} from '../src/coach/index';
import { addDays } from '../src/science/index';
import { buildPlan, GOALS, live, PROFILE, prng, START } from './disruptions.fixtures';
import { eRangeViolations } from './e-range';

interface Case {
  goal: number;
  weeks: number;
  km: number;
  vdot: number;
  asOfDay: number;
  missed: number;
  illness: IllnessKind;
  lowPattern: number;
}

const ILLNESS: IllnessKind[] = ['none', 'above_neck', 'systemic'];

function cases(): Case[] {
  const rnd = prng(606);
  const out: Case[] = [];
  for (let goal = 0; goal < GOALS.length; goal++) {
    for (let k = 0; k < 30; k++) {
      const weeks = 3 + Math.floor(rnd() * (goal === 3 ? 18 : 14));
      out.push({
        goal,
        weeks,
        km: [25, 40, 60, 85][Math.floor(rnd() * 4)] as number,
        vdot: 35 + Math.floor(rnd() * 30),
        asOfDay: 1 + Math.floor(rnd() * (weeks * 7 - 2)),
        missed: [0, 1, 2, 4, 6, 9, 13, 18, 27, 35][Math.floor(rnd() * 10)] as number,
        illness: ILLNESS[Math.floor(rnd() * ILLNESS.length)] as IllnessKind,
        lowPattern: Math.floor(rnd() * 4),
      });
    }
  }
  return out;
}

const dayMap = (p: TrainingPlan) =>
  new Map<string, PlanDay>(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d])));

const LOW: Readiness = { score: 40, level: 'low', reasons: [], insufficientData: false };
const HIGH: Readiness = { score: 90, level: 'high', reasons: [], insufficientData: false };

/** Readiness patterns: none low; today low; the last 3 days low; 5 of the last 7 low. */
function readinessFor(pattern: number, asOf: string): Record<string, Readiness> {
  const out: Record<string, Readiness> = {};
  for (let k = 0; k < 7; k++) {
    const d = addDays(asOf, -k);
    const low =
      (pattern === 1 && k === 0) ||
      (pattern === 2 && k < 3) ||
      (pattern === 3 && k !== 1 && k !== 4);
    out[d] = low ? LOW : HIGH;
  }
  return out;
}

function check(
  original: TrainingPlan,
  input: TrainingPlan,
  r: DisruptionResult,
  progress: PlanProgress,
  asOf: string,
  realRuns: Array<{ date: string; distanceM: number }>,
) {
  expect(r.halted).toBe(false);
  if (!r.changed) {
    // Nothing to check: the plan given back is the one given.
    expect(r.plan).toBe(input);
    return;
  }
  const plan = r.plan as TrainingPlan;
  const ran = new Set(
    progress.entries
      .filter((e) => e.status === 'completed' || e.status === 'partial')
      .map((e) => e.date),
  );
  // 1. History unchanged.
  const old = dayMap(original);
  const now = dayMap(plan);
  for (const [date, d] of old) {
    if (date < asOf || ran.has(date)) expect(JSON.stringify(now.get(date))).toBe(JSON.stringify(d));
  }
  // 2. Never more load than the plan it replaces.
  expect(neverAddsLoad(original, plan, progress, asOf)).toBe(true);
  // 3. The race stays on race day.
  const raceDay = original.goal.date as string;
  expect(now.get(raceDay)?.sessions.some((s) => s.type === 'race')).toBe(true);
  // PLAN-028: the easy and recovery runs it makes are paced inside E.
  expect(eRangeViolations(plan)).toEqual([]);
  // 4. Valid; any error left is about history only, reported as a warning.
  expect(r.validation?.valid ?? true).toBe(true);
  const v = validatePlan(plan, { recentRuns: realRuns });
  const baseline = new Set(
    validatePlan(original, { recentRuns: realRuns })
      .violations.filter((x) => x.severity === 'error')
      .map((x) => `${x.rule}|${x.weekNumber}`),
  );
  for (const e of v.violations.filter((x) => x.severity === 'error')) {
    if (baseline.has(`${e.rule}|${e.weekNumber}`)) continue;
    expect(
      r.validation?.violations.some(
        (w) => w.severity === 'warning' && w.message.startsWith(e.message),
      ),
      e.message,
    ).toBe(true);
  }
}

describe('disruptions guardrail: every adapted plan validates, keeps history, adds no load', () => {
  const grid = cases();

  it('covers the grid', () => {
    expect(grid.length).toBe(GOALS.length * 30);
  });

  it.each(grid.map((c, i) => [i, c] as const))('case %i', (_i, c) => {
    const plan = buildPlan(GOALS[c.goal] as (typeof GOALS)[number], c.weeks, c.km, c.vdot);
    if (!plan) return; // the builder's own corners, not a disruption case
    const asOf = addDays(START, c.asOfDay);
    const lived = live(plan, c.km, asOf, c.missed);
    const realRuns = lived.runs
      .filter((r) => r.date < asOf)
      .map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) }));
    const common = { asOf, runs: lived.runs };

    // The break.
    const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
    const g = adaptForGap(plan, lived.progress, gap, {
      ...common,
      profile: PROFILE,
      currentVdot: { vdot: c.vdot, source: 'race' },
    });
    check(plan, plan, g, lived.progress, asOf, realRuns);

    // Illness on top of the break.
    const gp = g.plan as TrainingPlan;
    const ill = adaptForIllness(gp, lived.progress, { ...common, kind: c.illness });
    check(plan, gp, ill, lived.progress, asOf, realRuns);

    // Readiness on top of both.
    const ip = ill.plan as TrainingPlan;
    const r = applyReadinessToPlan(ip, lived.progress, {
      ...common,
      readiness: readinessFor(c.lowPattern, asOf),
    });
    check(plan, ip, r, lived.progress, asOf, realRuns);
    // Readiness alone, on the plan as built.
    const alone = applyReadinessToPlan(plan, lived.progress, {
      ...common,
      readiness: readinessFor(c.lowPattern, asOf),
    });
    check(plan, plan, alone, lived.progress, asOf, realRuns);
  });
});
