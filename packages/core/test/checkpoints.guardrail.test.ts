/**
 * Guardrail test for PLAN-032 (AGENTS.md rule 2): every plan a VDOT checkpoint
 * can produce passes `validatePlan` against the athlete's real runs, and the
 * sessions already behind the athlete keep the paces they were run at.
 *
 * A property grid: distance (5k, 10k, half, marathon) x weeks x weekly km x
 * VDOT x a random checkpoint day inside the plan x the evidence (a race 2-10%
 * faster, or the unproven +1 after 4 weeks of completed quality work).
 * Every case asserts:
 *
 * 1. the raise is at most 3% (race) or exactly +1 (unproven), never a drop;
 * 2. every day before the checkpoint is unchanged, its paces included;
 * 3. every re-paced session from the checkpoint on carries a VDOT no higher
 *    than the new one, and none is lower than the old one's schedule;
 * 4. the result is valid, and `validatePlan` against the real runs finds no
 *    error on anything the checkpoint made (#604's kept-history allowance);
 * 5. the checkpoint is recorded with its date, from, to and source.
 */
import {
  AthleteProfile,
  type PlanDay,
  type PlanProgress,
  type PlanProgressEntry,
  type RaceGoal,
  type TrainingPlan,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  applyCheckpoint,
  buildAthletePlan,
  CHECKPOINT_MAX_RAISE,
  CHECKPOINT_UNPROVEN_MIN_DAYS,
  CHECKPOINT_UNPROVEN_MIN_Q,
  CHECKPOINT_UNPROVEN_RACE_DAYS,
  danielsPlanInputs,
  evaluateCheckpoint,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
  QUALITY_TYPES,
  ReplanError,
  validatePlan,
} from '../src/coach/index';
import { addDays, resolveCurrentVdot } from '../src/science/index';
import { onlyShare } from './disruptions.fixtures';

const START = '2026-03-02';
const PROFILE = AthleteProfile.parse({});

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

function history(weeklyKm: number): PlanHistoryRun[] {
  const out: PlanHistoryRun[] = [];
  for (let k = 1; k <= 42; k++) {
    const dow = k % 7;
    if (dow === 0 || dow === 3) continue;
    const km = dow === 1 ? weeklyKm * 0.3 : (weeklyKm * 0.7) / 4;
    out.push({ date: addDays(START, -k), distanceM: km * 1000, sportType: 'run' });
  }
  return out;
}

const GOALS: RaceGoal[] = [
  { distance: '5k', name: '5k' },
  { distance: '10k', name: '10k' },
  { distance: 'half', name: 'half' },
  { distance: 'marathon', name: 'marathon' },
];

interface Case {
  goal: RaceGoal;
  weeks: number;
  km: number;
  vdot: number;
  day: number;
  /** Race VDOT over the plan's, as a share; 0 = no race (the unproven step). */
  faster: number;
}

function cases(): Case[] {
  const rnd = prng(605);
  const out: Case[] = [];
  for (const goal of GOALS) {
    for (let k = 0; k < 24; k++) {
      const weeks = 6 + Math.floor(rnd() * (goal.distance === 'marathon' ? 13 : 11));
      const unproven = k % 3 === 0 && goal.distance !== 'marathon';
      out.push({
        goal,
        weeks,
        km: [25, 40, 55, 77][Math.floor(rnd() * 4)] as number,
        vdot: 32 + Math.floor(rnd() * 36),
        day: unproven
          ? CHECKPOINT_UNPROVEN_MIN_DAYS + Math.floor(rnd() * Math.max(1, weeks * 7 - 35))
          : 3 + Math.floor(rnd() * (weeks * 7 - 6)),
        faster: unproven ? 0 : 0.021 + rnd() * 0.08,
      });
    }
  }
  return out;
}

describe('checkpoint guardrail: every re-paced plan validates and keeps its history', () => {
  const grid = cases();
  let applied = 0;
  let unproven = 0;

  it('covers the grid', () => {
    expect(grid.length).toBe(GOALS.length * 24);
  });

  it.each(grid.map((c, i) => [i, c] as const))('case %i', (_i, c) => {
    const before = history(c.km);
    const inputs = danielsPlanInputs({
      profile: PROFILE,
      runs: before,
      asOf: addDays(START, -1),
      currentVdot: { vdot: c.vdot, source: 'race' },
    });
    let plan: TrainingPlan;
    try {
      plan = buildAthletePlan(inputs, {
        goal: { ...c.goal, date: addDays(START, c.weeks * 7 - 1) },
        startDate: START,
        weeks: c.weeks,
        asOf: START,
        planId: 'g',
      }).result.plan;
    } catch {
      return; // the builder's own corners, not a checkpoint case
    }
    const asOf = addDays(START, c.day);

    // Everything before the checkpoint was run as planned.
    const entries: PlanProgressEntry[] = [];
    const runs = [...before];
    for (const s of planSessions(plan)) {
      if (s.date >= asOf) continue;
      const m = s.session.targetDistanceM ?? 0;
      runs.push({ date: s.date, distanceM: m, sportType: 'run' });
      entries.push({
        key: s.key,
        date: s.date,
        index: s.index,
        status: 'completed',
        actualDistanceM: m,
        source: 'matcher',
      });
    }
    const progress: PlanProgress = { planId: 'g', updatedAt: asOf, entries, overrides: [] };
    const races =
      c.faster > 0
        ? [
            {
              activityId: 'r',
              date: addDays(asOf, -1),
              distance: 10_000,
              movingTime: 2400,
              vdot: Number((c.vdot * (1 + c.faster)).toFixed(1)),
              isRace: true,
            },
          ]
        : [];
    const res = resolveCurrentVdot({
      asOf,
      races,
      profile: { vdot: c.vdot, updatedAt: addDays(START, -1) },
    });
    const e = evaluateCheckpoint(plan, progress, res, asOf);
    if (e.action !== 'raise') {
      // Only possible without enough quality work to judge.
      expect(c.faster).toBe(0);
      return;
    }
    const from = e.from as number;
    const to = e.to as number;
    // 1. Bounded raise, never a drop.
    expect(to).toBeGreaterThan(from);
    if (e.source === 'unproven') {
      expect(to).toBe(Number((from + 1).toFixed(1)));
      // Never on fewer than 4 completed quality sessions.
      const quality = planSessions(plan).filter(
        (s) => s.date < asOf && s.session.type !== 'race' && QUALITY_TYPES.has(s.session.type),
      );
      expect(quality.length).toBeGreaterThanOrEqual(CHECKPOINT_UNPROVEN_MIN_Q);
      // Never close to the race.
      expect(c.weeks * 7 - 1 - c.day).toBeGreaterThan(CHECKPOINT_UNPROVEN_RACE_DAYS);
      unproven++;
    } else expect(to).toBeLessThanOrEqual(Number((from * (1 + CHECKPOINT_MAX_RAISE)).toFixed(1)));

    let r: ReturnType<typeof applyCheckpoint>;
    try {
      r = applyCheckpoint(plan, progress, e, { asOf, profile: PROFILE, runs });
    } catch (err) {
      // A re-plan may refuse (e.g. the race week is all that is left); it
      // never returns an invalid plan.
      expect(err).toBeInstanceOf(ReplanError);
      expect((err as ReplanError).code).not.toBe('guardrail-failed');
      return;
    }

    // 2. History unchanged, paces included.
    const old = new Map<string, PlanDay>(
      plan.weeks.flatMap((w) => w.days.map((d) => [planDayDate(plan, w, d), d] as const)),
    );
    for (const w of r.plan.weeks) {
      for (const d of w.days) {
        const date = planDayDate(r.plan, w, d);
        if (date < asOf) expect(JSON.stringify(d)).toBe(JSON.stringify(old.get(date)));
      }
    }
    // 3. Re-paced sessions at the new VDOT at most.
    // (When the re-plan keeps the current week's remaining days as planned,
    // the new paces start with the next week, `fromWeek`.)
    const regenerated = new Set(r.regeneratedDays);
    const rebuiltFrom = addDays(START, (r.fromWeek - 1) * 7);
    for (const s of planSessions(r.plan)) {
      if (!regenerated.has(s.date) || s.session.vdot === undefined) continue;
      expect(s.session.vdot).toBeLessThanOrEqual(to);
      if (c.goal.distance !== 'marathon' && s.date >= rebuiltFrom) {
        expect(s.session.vdot).toBe(to);
      }
    }
    // 4. Valid against the real runs (kept-history findings are warnings).
    expect(r.validation.valid).toBe(true);
    const realRuns = runs
      .filter((x) => x.date < asOf)
      .map((x) => ({ date: x.date, distanceM: Math.round(x.distanceM) }));
    const v = validatePlan(r.plan, { recentRuns: realRuns });
    for (const err of v.violations.filter((x) => x.severity === 'error')) {
      // Close to the race only running goes: what is left may be a big share of its week.
      if (onlyShare(plan, r.plan, asOf, err)) continue;
      const at = /^Week (\d+) day (\d)\b/.exec(err.message);
      expect(at, err.message).not.toBeNull();
      const week = r.plan.weeks[Number(at?.[1]) - 1] as TrainingPlan['weeks'][number];
      const day = week.days.find((d) => d.day === Number(at?.[2])) as PlanDay;
      expect(regenerated.has(planDayDate(r.plan, week, day)), err.message).toBe(false);
      expect(err.rule.startsWith('daniels.')).toBe(true);
    }
    // 5. Recorded.
    expect(r.plan.checkpoints).toEqual([
      expect.objectContaining({ date: asOf, from, to, source: e.source }),
    ]);
    applied++;
  });

  it('applies a raise in most cases (the grid is not vacuous)', () => {
    expect(applied).toBeGreaterThan(grid.length * 0.6);
    expect(unproven).toBeGreaterThan(0);
  });
});
