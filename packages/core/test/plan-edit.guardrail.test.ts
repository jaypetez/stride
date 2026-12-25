/**
 * Guardrail tests for editing a plan (AGENTS.md rule 2): every plan an edit, a
 * tune-up race or a pain check-in can produce keeps its history, passes the
 * guardrails, and (apart from a rebuild, which `replan` guards) never carries
 * more than the plan it replaces.
 */
import type { PlanDay, TrainingPlan } from '@stride/schemas';
import { TrainingPlan as TrainingPlanSchema } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  acceptedFindings,
  editPlan,
  isQualitySession,
  neverAddsLoad,
  type PainSeverity,
  type PlanEditRequest,
  type PlanEditResult,
  painCheckIn,
  painLevel,
  planDayDate,
  replan,
  TUNE_UP_FINAL_DAYS,
  validatePlan,
  weekDistanceM,
} from '../src/coach/index';
import { addDays, daysBetween, easyDaysAfterRace } from '../src/science/index';
import { buildPlan, GOALS, type Lived, live, PROFILE, prng, START } from './disruptions.fixtures';

interface Scene {
  name: string;
  plan: TrainingPlan;
  asOf: string;
  lived: Lived;
  rnd: () => number;
}

function scenes(n: number, seed: number): Scene[] {
  const rnd = prng(seed);
  const out: Scene[] = [];
  while (out.length < n) {
    const goal = Math.floor(rnd() * GOALS.length);
    const weeks = 6 + Math.floor(rnd() * 11);
    const km = [25, 40, 60, 85][Math.floor(rnd() * 4)] as number;
    const vdot = 35 + Math.floor(rnd() * 30);
    const asOf = addDays(START, 1 + Math.floor(rnd() * (weeks * 7 - 8)));
    const plan = buildPlan(GOALS[goal] as (typeof GOALS)[number], weeks, km, vdot);
    if (!plan) continue;
    out.push({
      name: `${GOALS[goal]?.distance} ${weeks} weeks ${km} km vdot ${vdot} as of ${asOf}`,
      plan,
      asOf,
      lived: live(plan, km, asOf, 0),
      rnd,
    });
  }
  return out;
}

const optsOf = (s: Scene, vdot?: number) => ({
  asOf: s.asOf,
  profile: PROFILE,
  runs: s.lived.runs,
  currentVdot: { vdot: vdot ?? planVdot(s.plan), source: 'race' as const },
});
const planVdot = (p: TrainingPlan) =>
  p.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions)).find((x) => x.vdot)?.vdot ?? 45;

const dayMap = (p: TrainingPlan) =>
  new Map<string, PlanDay>(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d])));

const errors = (p: TrainingPlan, s: Scene) =>
  validatePlan(p, {
    recentRuns: s.lived.runs
      .filter((r) => r.date < s.asOf)
      .map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) })),
  }).violations.filter((v) => v.severity === 'error');

function checkHistory(s: Scene, after: TrainingPlan) {
  const now = dayMap(after);
  for (const [date, d] of dayMap(s.plan)) {
    if (date >= s.asOf) continue;
    expect(now.get(date)?.date).toBe(d.date);
    expect(JSON.stringify(now.get(date)?.sessions)).toBe(JSON.stringify(d.sessions));
  }
}

const longestSec = (d: PlanDay) =>
  Math.max(0, ...d.sessions.map((x) => (x.type === 'race' ? 0 : (x.targetDurationSec ?? 0))));

function checkValid(s: Scene, after: TrainingPlan) {
  const pastWeek = (n?: number) => {
    const w = after.weeks.find((x) => x.weekNumber === n);
    return w?.days.every((d) => planDayDate(after, w, d) < s.asOf) ?? false;
  };
  // A run already done can be a big share of a week that got lighter: no edit can change it.
  const onHistory = (rule: string, message: string, n?: number) => {
    const w = after.weeks.find((x) => x.weekNumber === n);
    const day = /^Week \d+ day (\d)\b/.exec(message)?.[1];
    const at = w?.days.find((d) => d.day === Number(day));
    if (w && at) return planDayDate(after, w, at) < s.asOf;
    if (rule !== 'long_run_cap') return false;
    const longest = [...(w?.days ?? [])].sort((a, b) => longestSec(b) - longestSec(a))[0];
    return w && longest ? planDayDate(after, w, longest) < s.asOf : false;
  };
  const before = new Set(errors(s.plan, s).map((v) => `${v.rule}|${v.weekNumber}`));
  const left = errors(after, s).filter(
    (v) =>
      !before.has(`${v.rule}|${v.weekNumber}`) &&
      !pastWeek(v.weekNumber) &&
      !onHistory(v.rule, v.message, v.weekNumber),
  );
  expect(left.map((v) => v.message)).toEqual([]);
}

/** A store that re-checks the plan on read can keep it, and accepts nothing about the days ahead. */
function checkStorable(s: Scene, after: TrainingPlan, before?: TrainingPlan) {
  const ctx = {
    recentRuns: s.lived.runs
      .filter((r) => r.date < s.asOf)
      .map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) })),
  };
  const accepted = acceptedFindings(after, s.lived.progress, s.asOf, ctx, before);
  expect(accepted).not.toBeNull();
  expect(validatePlan(after, { ...ctx, accepted: accepted ?? [] }).valid).toBe(true);
}

function checkEdit(s: Scene, r: PlanEditResult, rebuilt: boolean) {
  if (r.status === 'refused') {
    expect(r.plan).toBeNull();
    expect(r.reason).toBeTruthy();
    expect(r.reason).not.toMatch(/\d{4}-\d{2}-\d{2}/);
    return;
  }
  const plan = r.plan as TrainingPlan;
  expect(() => TrainingPlanSchema.parse(plan)).not.toThrow();
  expect(plan.revision).toBe((s.plan.revision ?? 1) + 1);
  expect(r.status === 'adjusted').toBe(r.broken.length > 0);
  checkHistory(s, plan);
  checkValid(s, plan);
  checkStorable(s, plan, rebuilt ? undefined : s.plan);
  if (!rebuilt) expect(neverAddsLoad(s.plan, plan, s.lived.progress, s.asOf)).toBe(true);
}

const pick = (s: Scene, from: string, days: number) =>
  addDays(from, Math.floor(s.rnd() * Math.max(1, days)));

describe('every edit keeps the guardrails', () => {
  for (const s of scenes(60, 11)) {
    it(s.name, () => {
      const left = daysBetween(s.asOf, s.plan.goal.date as string);
      const a = pick(s, s.asOf, Math.min(left, 14));
      const b = pick(s, a, 7);
      const requests: PlanEditRequest[] = [
        { kind: 'move', from: a, to: b },
        { kind: 'swap', first: a, second: b },
        { kind: 'shorten', date: a, minutes: 10 + Math.floor(s.rnd() * 60) },
        { kind: 'skip', date: a },
        { kind: 'time_off', from: a, to: addDays(a, Math.floor(s.rnd() * 16)) },
      ];
      for (const q of requests) {
        const r = editPlan(s.plan, s.lived.progress, q, optsOf(s));
        checkEdit(s, r, false);
        if (r.nearest) {
          const near = editPlan(s.plan, s.lived.progress, r.nearest, optsOf(s));
          expect(near.status, `${JSON.stringify(q)} -> ${JSON.stringify(r.nearest)}`).not.toBe(
            'refused',
          );
        }
      }
    });
  }
});

describe('changing the days or the goal rebuilds only the future', () => {
  for (const s of scenes(24, 29)) {
    it(s.name, () => {
      const race = s.plan.goal.date as string;
      const requests: PlanEditRequest[] = [
        { kind: 'days', runDaysPerWeek: 3 + Math.floor(s.rnd() * 5) },
        { kind: 'days', longRunDay: 1 + Math.floor(s.rnd() * 7) },
        { kind: 'goal', date: addDays(race, Math.floor(s.rnd() * 40) - 10) },
        { kind: 'goal', distance: '10k', goalTimeSec: 2700 },
      ];
      for (const q of requests) {
        const r = editPlan(s.plan, s.lived.progress, q, optsOf(s));
        checkEdit(s, r, true);
        if (r.plan && q.kind === 'goal' && q.date) {
          expect(r.plan.endDate).toBe(q.date);
          expect(dayMap(r.plan).get(q.date)?.sessions[0]?.type).toBe('race');
          const races = [...dayMap(r.plan)].filter(
            ([d, x]) => d >= s.asOf && x.sessions.some((y) => y.type === 'race'),
          );
          expect(races).toHaveLength(1);
        }
      }
    });
  }
});

/** Research 03 item 8: what a tune-up race may never do. */
function checkTuneUp(before: TrainingPlan, after: TrainingPlan, date: string, asOf: string) {
  const race = after.tuneUps?.find((t) => t.date === date);
  expect(race).toBeDefined();
  const days = dayMap(after);
  const day = days.get(date) as PlanDay;
  expect(day.sessions).toHaveLength(1);
  expect(day.sessions[0]?.type).toBe('race');
  const recover = easyDaysAfterRace(race?.distanceM as number);
  for (let k = -2; k <= recover; k++) {
    const d = addDays(date, k);
    if (k === 0 || d < asOf) continue;
    expect(days.get(d)?.sessions.some(isQualitySession) ?? false, d).toBe(false);
    expect(days.get(d)?.sessions.some((x) => x.type === 'long') ?? false, d).toBe(false);
  }
  const week = after.weeks.find((w) => w.days.includes(day)) as TrainingPlan['weeks'][number];
  const old = before.weeks.find((w) => w.weekNumber === week.weekNumber);
  // The race counts in the week, and the week is no bigger than planned.
  expect(weekDistanceM(week.days)).toBeLessThanOrEqual(weekDistanceM(old?.days ?? []));
  expect(
    week.days.filter(
      (d) => planDayDate(after, week, d) >= asOf && d.sessions.some(isQualitySession),
    ),
  ).toEqual([]);
}

describe('tune-up races', () => {
  let added = 0;
  for (const s of scenes(50, 47)) {
    it(s.name, () => {
      const left = daysBetween(s.asOf, s.plan.goal.date as string);
      const date = pick(s, addDays(s.asOf, 1), left);
      const distanceM = [5000, 10000, 15000, 21097.5][Math.floor(s.rnd() * 4)] as number;
      const q: PlanEditRequest = { kind: 'add_tune_up', date, distanceM };
      let r = editPlan(s.plan, s.lived.progress, q, optsOf(s));
      if (r.nearest) r = editPlan(s.plan, s.lived.progress, r.nearest, optsOf(s));
      checkEdit(s, r, false);
      if (!r.plan) return;
      added++;
      const at = r.plan.tuneUps?.[0]?.date as string;
      checkTuneUp(s.plan, r.plan, at, s.asOf);
      // A second race in the last three weeks is refused.
      if (daysBetween(at, s.plan.goal.date as string) <= TUNE_UP_FINAL_DAYS) {
        const again = editPlan(
          r.plan,
          s.lived.progress,
          { kind: 'add_tune_up', date: addDays(at, 4), distanceM: 3000 },
          optsOf(s),
        );
        expect(again.status).toBe('refused');
      }
      // Any later re-plan keeps the race and its easy days.
      const later = replan(r.plan, s.lived.progress, { ...optsOf(s), reason: 'later' }).plan;
      if (later.tuneUps?.length) {
        expect(dayMap(later).get(at)?.sessions[0]?.type).toBe('race');
        checkValid(s, later);
      }
      checkHistory(s, later);
      // Taking it out again leaves no trace of it.
      const off = editPlan(
        r.plan,
        s.lived.progress,
        { kind: 'remove_tune_up', date: at },
        optsOf(s),
      );
      if (off.plan) {
        expect(off.plan.tuneUps ?? []).toEqual([]);
        expect(
          dayMap(off.plan)
            .get(at)
            ?.sessions.some((x) => x.type === 'race'),
        ).toBe(false);
      }
    });
  }
  it('adds a race in most plans', () => expect(added).toBeGreaterThan(25));
});

describe('a pain check-in only ever reduces load', () => {
  const severities: PainSeverity[] = ['none', 'mild', 'moderate', 'severe'];
  for (const s of scenes(40, 83)) {
    it(s.name, () => {
      for (const severity of severities) {
        for (const changesStride of [false, true]) {
          const since = addDays(s.asOf, -Math.floor(s.rnd() * 20));
          const r = painCheckIn(
            s.plan,
            s.lived.progress,
            { area: 'knee', severity, changesStride, since },
            optsOf(s),
          );
          if (severity === 'severe' || changesStride) {
            expect(r.level).toBe('stop');
            expect(r.referral).toBe('now');
            expect(r.runToday).toBe(false);
          }
          if (!r.plan) continue;
          expect(neverAddsLoad(s.plan, r.plan, s.lived.progress, s.asOf)).toBe(true);
          checkHistory(s, r.plan);
          checkStorable(s, r.plan, s.plan);
          const days = dayMap(r.plan);
          for (const h of r.plan.holds ?? []) {
            for (let d = h.from; d <= h.to; d = addDays(d, 1)) {
              for (const x of days.get(d)?.sessions ?? []) {
                if (x.type === 'race') continue;
                if (h.kind === 'rest') expect(x.type, d).toBe('rest');
                expect(isQualitySession(x), d).toBe(false);
              }
            }
          }
          // A re-plan during the return keeps it.
          const again = replan(r.plan, s.lived.progress, { ...optsOf(s), reason: 'x' }).plan;
          const rest = r.plan.holds?.[0];
          if (rest?.kind === 'rest') {
            for (let d = rest.from; d <= rest.to; d = addDays(d, 1)) {
              const kept = dayMap(again).get(d);
              if (kept) {
                expect(kept.sessions.every((x) => x.type === 'rest' || x.type === 'race')).toBe(
                  true,
                );
              }
            }
          }
        }
      }
    });
  }

  it('is never softer for worse pain', () => {
    const order = ['clear', 'ease', 'defer', 'stop', 'halt'];
    const at = (severity: PainSeverity, days: number) =>
      order.indexOf(
        painLevel(
          { area: 'shin', severity, changesStride: false, since: addDays(START, -days) },
          START,
        ).level,
      );
    for (const days of [0, 6, 7, 13, 14, 60]) {
      for (let i = 1; i < severities.length; i++) {
        expect(at(severities[i] as PainSeverity, days)).toBeGreaterThanOrEqual(
          at(severities[i - 1] as PainSeverity, days),
        );
      }
    }
  });
});
