/**
 * Guardrail test for the longer marathon long runs (#1219) of a real runner,
 * whose runs are never exactly as planned: a run a little short makes the next
 * ones a little shorter, always within +10% of what was really run, and only
 * really missed runs take them away.
 */
import {
  AthleteProfile,
  type PlanProgress,
  type PlanProgressEntry,
  type TrainingPlan,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptForMissedLongRuns,
  buildAthletePlan,
  danielsPlanInputs,
  EXTRA_LONG_RUN_KEEP_MIN_M,
  EXTRA_LONG_RUN_MIN_M,
  EXTRA_LONG_RUN_MISSED_SHARE,
  isExtraLongRunWeek,
  neverAddsLoad,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
  replan,
  singleRunLimitM,
} from '../src/coach/index';
import { addDays, daysBetween } from '../src/science/index';

const START = '2026-03-02';
const DAYS = 18 * 7;
const vdot = { vdot: 50, source: 'race' as const };
const profile = AthleteProfile.parse({});

/** Six weeks of `km` a week before the plan, 30% of it on Sundays. */
const history = (km: number): PlanHistoryRun[] =>
  Array.from({ length: 42 }, (_, k) => k + 1)
    .filter((k) => k % 7 !== 0 && k % 7 !== 3)
    .map((k) => ({
      date: addDays(START, -k),
      distanceM: (k % 7 === 1 ? 0.3 : 0.175) * km * 1000,
      sportType: 'run',
    }));

function build(km: number): TrainingPlan {
  const asOf = addDays(START, -1);
  const inputs = danielsPlanInputs({ profile, runs: history(km), asOf, currentVdot: vdot });
  return buildAthletePlan(inputs, {
    goal: {
      distance: 'marathon',
      name: 'marathon',
      date: addDays(START, DAYS - 1),
      preferences: { runDaysPerWeek: 5, longRunDay: 7, units: 'km', extraLongRuns: true },
    },
    startDate: START,
    weeks: 18,
    asOf: START,
    planId: 'p',
  }).result.plan;
}
const PLANS: Record<number, TrainingPlan> = { 60: build(60), 75: build(75) };

/** The longer long runs of `plan`: the day and the planned metres. */
const marked = (plan: TrainingPlan) =>
  plan.weeks
    .filter((w) => isExtraLongRunWeek(plan, w))
    .flatMap((w) =>
      w.days.flatMap((d) =>
        d.sessions
          .filter((s) => s.type === 'long')
          .map((s) => ({ date: planDayDate(plan, w, d), m: s.targetDistanceM ?? 0 })),
      ),
    );

/** 18 weeks from `km` a week, checked every morning, each run `share()` of its plan. */
function season(km: number, share: (date: string) => number) {
  let plan = PLANS[km] as TrainingPlan;
  const runs = history(km);
  const entries: PlanProgressEntry[] = [];
  const reasons: string[] = [];
  const at = (asOf: string): PlanProgress => ({
    planId: 'p',
    updatedAt: asOf,
    entries: [...entries],
    overrides: [],
  });
  for (let d = 0; d < DAYS - 1; d++) {
    const asOf = addDays(START, d);
    const r = adaptForMissedLongRuns(plan, at(asOf), { asOf, runs: [...runs] });
    if (r.changed && r.plan) {
      expect(r.validation?.valid).toBe(true);
      expect(neverAddsLoad(plan, r.plan, at(asOf), asOf)).toBe(true);
      plan = r.plan;
      reasons.push(...r.reasons);
    }
    for (const s of planSessions(plan)) {
      const planned = s.session.targetDistanceM ?? 0;
      if (s.date !== asOf || planned <= 0) continue;
      const m = planned * share(asOf);
      const base = { key: s.key, date: s.date, index: s.index, source: 'matcher' as const };
      if (m <= 0) {
        entries.push({ ...base, status: 'missed' });
        continue;
      }
      // Strict: every longer long run is within +10% of real running on the day itself.
      const recent = runs.filter((x) => daysBetween(x.date, asOf) <= 30).map((x) => x.distanceM);
      if (marked(plan).some((x) => x.date === asOf)) {
        expect(planned).toBeLessThanOrEqual(singleRunLimitM(Math.max(...recent)) + 2);
      }
      runs.push({ date: asOf, distanceM: m, sportType: 'run' });
      entries.push({
        ...base,
        status: m < planned * 0.8 ? 'partial' : 'completed',
        activityId: s.key,
        actualDistanceM: Math.round(m),
      });
    }
  }
  const ran = Math.max(...runs.map((r) => r.distanceM));
  return { plan, reasons, ran, planned: Math.max(0, ...marked(plan).map((r) => r.m)) };
}

/** mulberry32: the same runners in every test run. */
function noise(seed: number): () => number {
  let a = seed;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

describe('longer long runs of a runner who is never exactly on plan (#1219)', () => {
  it.each([
    { km: 60, share: 1.02, longest: 29_000 },
    { km: 60, share: 1.01, longest: 28_700 },
    { km: 60, share: 0.999, longest: 28_400 },
    { km: 60, share: 0.995, longest: 28_200 },
    { km: 60, share: 0.99, longest: 27_700 },
    { km: 75, share: 1.02, longest: 32_000 },
    { km: 75, share: 0.999, longest: 32_000 },
    { km: 75, share: 0.995, longest: 32_000 },
    { km: 75, share: 0.99, longest: 32_000 },
    { km: 75, share: 0.95, longest: 29_000 },
  ])('$km km a week, always $share of plan: keeps a run of $longest m or so', (c) => {
    const r = season(c.km, () => c.share);
    expect(r.planned).toBeGreaterThanOrEqual(c.longest - 100);
    // At 60 km a week the last one is also held to 40% of the real weeks.
    if (c.share >= 1 && c.km > 60) expect(r.reasons).toEqual([]);
  });

  it.each([60, 75])('%i km a week, always 85% of plan: they go', (km) => {
    const r = season(km, () => 0.85);
    expect(r.planned).toBeLessThan(EXTRA_LONG_RUN_KEEP_MIN_M);
    expect(r.ran).toBeLessThan(EXTRA_LONG_RUN_KEEP_MIN_M);
  });

  it('only a long run under 90% of its plan counts as missed', () => {
    const first = marked(PLANS[75] as TrainingPlan)[0]?.date;
    const one = (f: number) => season(75, (date) => (date === first ? f : 1));
    expect(marked(one(EXTRA_LONG_RUN_MISSED_SHARE + 0.02).plan)).toHaveLength(5);
    expect(marked(one(EXTRA_LONG_RUN_MISSED_SHARE - 0.02).plan)).toHaveLength(1);
  });

  it.each([
    { km: 60, atLeast28: 45 },
    { km: 75, atLeast28: 100 },
  ])('100 runners within 3% of plan at $km km a week', { timeout: 60_000 }, (c) => {
    const all = Array.from({ length: 100 }, (_, i) => {
      const next = noise(1000 + i);
      return season(c.km, () => 0.97 + 0.06 * next());
    });
    expect(all.filter((r) => r.ran >= EXTRA_LONG_RUN_MIN_M).length).toBeGreaterThanOrEqual(
      c.atLeast28,
    );
    // Nearly everyone keeps a longest run of 26.6 km or more.
    const kept = all.filter((r) => r.planned >= EXTRA_LONG_RUN_KEEP_MIN_M).length;
    expect(kept).toBeGreaterThanOrEqual(98);
  });

  it('a re-plan of a plan that has them keeps them from 26.6 km', () => {
    const plan = PLANS[60] as TrainingPlan;
    const asOf = addDays(START, 65);
    const runs = history(60);
    const entries: PlanProgressEntry[] = [];
    for (const s of planSessions(plan)) {
      const m = (s.session.targetDistanceM ?? 0) * 0.98;
      if (s.date >= asOf || m <= 0) continue;
      runs.push({ date: s.date, distanceM: m, sportType: 'run' });
      entries.push({
        key: s.key,
        date: s.date,
        index: s.index,
        source: 'matcher',
        status: 'completed',
        activityId: s.key,
        actualDistanceM: Math.round(m),
      });
    }
    const progress: PlanProgress = { planId: 'p', updatedAt: asOf, entries, overrides: [] };
    const r = replan(plan, progress, { asOf, profile, runs, currentVdot: vdot });
    expect(r.extraLongRuns).toEqual({ on: true });
    const [first, last] = marked(r.plan).filter((x) => x.date >= asOf);
    expect(last?.m).toBeGreaterThanOrEqual(EXTRA_LONG_RUN_KEEP_MIN_M);
    expect(last?.m).toBeLessThan(EXTRA_LONG_RUN_MIN_M);
    const longest = Math.max(
      ...runs.filter((x) => x.date >= addDays(asOf, -30)).map((x) => x.distanceM),
    );
    expect(first?.m).toBeLessThanOrEqual(singleRunLimitM(longest) + 1);
  });
});
