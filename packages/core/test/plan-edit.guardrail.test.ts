/**
 * Guardrail tests for editing a plan (AGENTS.md rule 2): every plan an edit, a
 * tune-up race or a pain check-in can produce keeps its history, passes the
 * guardrails, and (apart from a rebuild, which `replan` guards) never carries
 * more than the plan it replaces.
 */
import type { PlanDay, TrainingPlan } from '@stride/schemas';
import { PlanPreferences, TrainingPlan as TrainingPlanSchema } from '@stride/schemas';
import { describe, expect, it, vi } from 'vitest';
import { findingKey, planEditKit } from '../src/coach/disruptions';
import {
  acceptedFindings,
  adaptForGap,
  applyCheckpoint,
  applyReadinessToPlan,
  asksMore,
  buildAthletePlan,
  type CheckpointEvaluation,
  danielsPlanInputs,
  detectGap,
  editPlan,
  FEW_RUNS_MAX_MIN,
  FEW_RUNS_PER_WEEK,
  type HeldDays,
  hasHardWork,
  illnessHeld,
  isQualitySession,
  neverAddsLoad,
  newRaceMinDays,
  type PainSeverity,
  type PlanEditRequest,
  type PlanEditResult,
  painCheckIn,
  painLevel,
  planDayDate,
  RACE_CORRECTION_MAX_DAYS,
  ReplanError,
  type ReplanGap,
  replan,
  resolveRaceDistanceM,
  TUNE_UP_FINAL_DAYS,
  validatePlan,
  weekDistanceM,
} from '../src/coach/index';
import { addDays, daysBetween, easyDaysAfterRace, isoWeekday } from '../src/science/index';
import {
  buildPlan,
  GOALS,
  history,
  type Lived,
  live,
  onlyShare,
  PROFILE,
  prng,
  START,
} from './disruptions.fixtures';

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
  // Close to the race days only lose running, so what is left can be a big share of its week.
  const closeToRace =
    after.kind !== 'build' &&
    daysBetween(s.asOf, after.goal.date as string) <
      newRaceMinDays(resolveRaceDistanceM(after.goal));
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
      !(closeToRace && onlyShare(s.plan, after, s.asOf, v)) &&
      !onHistory(v.rule, v.message, v.weekNumber),
  );
  expect(left.map((v) => v.message)).toEqual([]);
}

/** A store that re-checks the plan on read can keep it, and accepts nothing about the days ahead. */
function checkStorable(
  s: Scene,
  after: TrainingPlan,
  before?: TrainingPlan,
  rebuiltFrom?: TrainingPlan,
) {
  const ctx = {
    recentRuns: s.lived.runs
      .filter((r) => r.date < s.asOf)
      .map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) })),
  };
  const accepted = acceptedFindings(after, s.lived.progress, s.asOf, ctx, before, rebuiltFrom);
  expect(accepted).not.toBeNull();
  expect(validatePlan(after, { ...ctx, accepted: accepted ?? [] }).valid).toBe(true);
}

function checkEdit(s: Scene, r: PlanEditResult, rebuilt: boolean, regrouped = false) {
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
  checkStorable(s, plan, rebuilt ? undefined : s.plan, rebuilt ? s.plan : undefined);
  // Weeks that end on another weekday hold other past days: the caller compares what is ahead.
  if (!rebuilt && !regrouped)
    expect(neverAddsLoad(s.plan, plan, s.lived.progress, s.asOf)).toBe(true);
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
      // Four rebuilds, each with every fallback at worst.
    }, 20_000);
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
      // The past, and every day with a run, is as it was before the race came and went.
      checkEdit({ ...s, plan: r.plan }, off, true);
      if (off.plan) {
        checkHistory(s, off.plan);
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

describe('moving a tune-up race', () => {
  let moved = 0;
  let held = 0;
  const secOf = (d: PlanDay | undefined) =>
    (d?.sessions ?? []).reduce((t, x) => t + (x.targetDurationSec ?? 0), 0);
  const mOf = (d: PlanDay | undefined) =>
    (d?.sessions ?? []).reduce((t, x) => t + (x.targetDistanceM ?? 0), 0);
  for (const [n, s] of scenes(60, 131).entries()) {
    it(s.name, () => {
      const left = daysBetween(s.asOf, s.plan.goal.date as string);
      const spot = () => pick(s, addDays(s.asOf, 1), left);
      const distanceM = [5000, 10000, 15000][Math.floor(s.rnd() * 3)] as number;
      // Every second scene has days an illness holds, every third days off in the plan.
      const ill = {
        from: s.asOf,
        to: addDays(s.asOf, 2 + Math.floor(s.rnd() * 8)),
        stop: false,
      };
      const opts = { ...optsOf(s), ...(n % 2 === 0 ? { held: [ill] } : {}) };
      const go = (plan: TrainingPlan, q: PlanEditRequest) => {
        const r = editPlan(plan, s.lived.progress, q, opts);
        return r.nearest ? editPlan(plan, s.lived.progress, r.nearest, opts) : r;
      };
      let before = go(s.plan, { kind: 'add_tune_up', date: spot(), distanceM, name: 'Park' }).plan;
      if (!before) return;
      if (n % 3 === 0) {
        const off = addDays(s.asOf, 1 + Math.floor(s.rnd() * 10));
        before =
          editPlan(
            before,
            s.lived.progress,
            { kind: 'time_off', from: off, to: addDays(off, 3) },
            opts,
          ).plan ?? before;
      }
      const from = before.tuneUps?.[0]?.date;
      if (!from) return;
      const scene = { ...s, plan: before };
      for (let k = 0; k < 4; k++) {
        const r = go(before, { kind: 'move_tune_up', from, to: spot() });
        // One revision on, past days as they were, every limit kept.
        checkEdit(scene, r, true);
        if (!r.plan) continue;
        moved++;
        const race = r.plan.tuneUps?.[0] as { date: string; distanceM: number; name?: string };
        expect(r.plan.tuneUps).toEqual([{ ...before.tuneUps?.[0], date: race.date }]);
        const days = dayMap(r.plan);
        const old = dayMap(before);
        // A held day never gets the race, nor more or harder running than it had.
        const holds = [...(opts.held ?? []), ...(before.holds ?? [])];
        for (const [date, d] of days) {
          // The goal race stays on its day, held or not.
          if (date === s.plan.goal.date) continue;
          if (date < s.asOf || !holds.some((h) => date >= h.from && date <= h.to)) continue;
          held++;
          expect(
            d.sessions.some((x) => x.type === 'race'),
            date,
          ).toBe(false);
          expect(secOf(d), date).toBeLessThanOrEqual(secOf(old.get(date)) + 1);
          expect(mOf(d), date).toBeLessThanOrEqual(mOf(old.get(date)) + 1);
          if (!old.get(date)?.sessions.some(isQualitySession)) {
            expect(d.sessions.some(isQualitySession), date).toBe(false);
          }
        }
        // The week it goes to is no bigger than without the race.
        const without = editPlan(
          before,
          s.lived.progress,
          { kind: 'remove_tune_up', date: from },
          opts,
        ).plan as TrainingPlan;
        checkTuneUp(without, r.plan, race.date, s.asOf);
        for (const w of r.plan.weeks) {
          const free = without.weeks.find((x) => x.weekNumber === w.weekNumber);
          expect(weekDistanceM(w.days), `week ${w.weekNumber}`).toBeLessThanOrEqual(
            weekDistanceM(free?.days ?? []) + 1,
          );
        }
      }
    });
  }
  it('moves many races, over held days too', () => {
    expect(moved).toBeGreaterThan(60);
    expect(held).toBeGreaterThan(60);
  });
});

describe('a new race date that is too close', () => {
  for (const s of scenes(24, 211)) {
    it(s.name, () => {
      const race = s.plan.goal.date as string;
      const min = newRaceMinDays(resolveRaceDistanceM(s.plan.goal));
      for (const days of [1, 5, min - 1, min]) {
        const date = addDays(s.asOf, days);
        if (date >= race) continue;
        const r = editPlan(s.plan, s.lived.progress, { kind: 'goal', date }, optsOf(s));
        checkEdit(s, r, true);
        const near = r.nearest;
        if (near?.kind === 'goal') {
          expect(daysBetween(near.date as string, race), 'never after the race').toBeGreaterThan(0);
          expect(editPlan(s.plan, s.lived.progress, near, optsOf(s)).status).not.toBe('refused');
        }
        const inside = daysBetween(s.asOf, race) < min + RACE_CORRECTION_MAX_DAYS;
        const back = daysBetween(date, race);
        if (days >= min || (inside && back <= RACE_CORRECTION_MAX_DAYS)) {
          expect(r.reason ?? '').not.toMatch(/too close:/);
          continue;
        }
        expect(r.status).toBe('refused');
        expect(r.reason).toMatch(/^That is too close: leave at least \d+ days from today/);
        if (near?.kind !== 'goal') continue;
        if (inside) {
          const offered = daysBetween(near.date as string, race);
          expect(offered).toBeLessThanOrEqual(RACE_CORRECTION_MAX_DAYS);
        } else {
          expect(daysBetween(s.asOf, near.date as string)).toBeGreaterThanOrEqual(min);
        }
      }
    });
  }
});

/** What a day asks of the legs: distance, time, load and hard sessions, the race apart. */
const work = (d: PlanDay | undefined) => {
  const runs = (d?.sessions ?? []).filter((x) => x.type !== 'race' && x.type !== 'rest');
  return [
    runs.reduce((t, x) => t + (x.targetDistanceM ?? 0), 0),
    runs.reduce((t, x) => t + (x.targetDurationSec ?? 0), 0),
    runs.reduce((t, x) => t + (x.targetTss ?? 0), 0),
    runs.filter(isQualitySession).length,
  ];
};

describe('a re-plan close to the race', () => {
  const daysFor = (
    goal: (typeof GOALS)[number],
    weeks: number,
    km: number,
    seen: { n: number },
  ) => {
    const plan = buildPlan(goal, weeks, km, 48);
    if (!plan) return;
    const race = plan.goal.date as string;
    const old = dayMap(plan);
    const min = newRaceMinDays(resolveRaceDistanceM(plan.goal));
    for (let left = 1; left < min; left++) {
      const asOf = addDays(race, -left);
      for (const missed of [0, 4]) {
        const lived = live(plan, km, asOf, missed);
        const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
        const slower = Math.round(resolveRaceDistanceM(plan.goal) * 0.3);
        // Later, but still too close for a new taper.
        const later = addDays(race, Math.min(2, min - 1 - left));
        const tries: [string, TrainingPlan | null][] = [
          ...[48, 49.4, 46].map((v): [string, TrainingPlan] => [
            `re-plan at ${v}`,
            replan(plan, lived.progress, optsOf(s, v)).plan,
          ]),
          ...(
            [
              { kind: 'goal', goalTimeSec: slower },
              { kind: 'days', runDaysPerWeek: 4 },
              { kind: 'days', runDaysPerWeek: 7 },
              { kind: 'goal', date: later },
            ] as PlanEditRequest[]
          ).map((q): [string, TrainingPlan | null] => [
            JSON.stringify(q),
            editPlan(plan, lived.progress, q, optsOf(s)).plan,
          ]),
        ];
        for (const [words, next] of tries) {
          if (!next) continue;
          const label = `${goal.distance} ${weeks} weeks ${km} km, ${left} left, ${missed} missed, ${words}`;
          checkHistory(s, next);
          checkValid(s, next);
          checkStorable(s, next, undefined, plan);
          for (const [date, day] of dayMap(next)) {
            if (date < asOf || date >= (next.goal.date as string)) continue;
            const now = work(day);
            if (date >= race) {
              // The old race day and the days after it had no training to compare with.
              expect(now[3], `${label}: ${date}`).toBe(0);
              continue;
            }
            const was = work(old.get(date));
            now.forEach((x, i) => {
              expect(x, `${label}: ${date} [${i}]`).toBeLessThanOrEqual((was[i] as number) + 1e-6);
            });
            seen.n++;
          }
        }
      }
    }
  };
  for (const goal of GOALS) {
    it(`${goal.distance}: no day before the race gets more or harder`, { timeout: 60_000 }, () => {
      const seen = { n: 0 };
      for (const [weeks, km] of [
        [6, 25],
        [12, 40],
        [16, 60],
        [9, 85],
      ] as const) {
        daysFor(goal, weeks, km, seen);
      }
      expect(seen.n).toBeGreaterThan(300);
    });
  }

  /** The running of the days from `asOf` to the race: metres, and the days that have some. */
  const ahead = (p: TrainingPlan, asOf: string) => {
    const days = [...dayMap(p)]
      .filter(([date]) => date >= asOf && date < (p.goal.date as string))
      .map(([date, d]) => ({ date, m: work(d)[0] as number }))
      .filter(({ m }) => m > 0);
    return { m: days.reduce((t, d) => t + d.m, 0), days: days.map((d) => d.date) };
  };

  for (const goal of GOALS) {
    it(`${goal.distance}: a healthy runner keeps running until the race`, {
      timeout: 60_000,
    }, () => {
      let n = 0;
      for (const [weeks, km, runDaysPerWeek] of [
        [6, 25, 3],
        [8, 40, 4],
        [12, 60, 3],
        [16, 80, 6],
      ] as const) {
        const plan = buildPlan({ ...goal, preferences: prefs(runDaysPerWeek) }, weeks, km, 48);
        if (!plan) continue;
        const race = plan.goal.date as string;
        const min = newRaceMinDays(resolveRaceDistanceM(plan.goal));
        for (let left = 4; left < min; left++) {
          const asOf = addDays(race, -left);
          const s: Scene = {
            name: '',
            plan,
            asOf,
            lived: live(plan, km, asOf, 0),
            rnd: Math.random,
          };
          const tries: [PlanEditRequest, number][] = [
            // Later, but still too close for a new taper.
            ...[1, 2, 3, 4]
              .filter((d) => left + d < min)
              .map((d): [PlanEditRequest, number] => [
                { kind: 'goal', date: addDays(race, d) },
                48,
              ]),
            ...[1, 2, 3, 4, 5].flatMap((d) =>
              [48, 50].map((v): [PlanEditRequest, number] => [
                { kind: 'days', unavailableDays: [d] },
                v,
              ]),
            ),
          ];
          for (const [q, vdot] of tries) {
            const next = editPlan(plan, s.lived.progress, q, optsOf(s, vdot)).plan;
            if (!next) continue;
            const off = q.kind === 'days' ? (q.unavailableDays ?? []) : [];
            const own = ahead(plan, asOf).days.filter((d) => !off.includes(isoWeekday(d)));
            if (own.length === 0) continue;
            n++;
            const label = `${goal.distance} ${weeks} weeks ${km} km, ${left} left, ${JSON.stringify(q)} at ${vdot}`;
            expect(ahead(next, asOf).m, label).toBeGreaterThan(0);
            expect(asksNoMore(plan, next, asOf), label).toEqual([]);
            checkStorable(s, next, undefined, plan);
          }
        }
      }
      expect(n).toBeGreaterThan(50);
    });
  }

  const prefs = (runDaysPerWeek: number) => PlanPreferences.parse({ runDaysPerWeek });

  /** The days from `asOf` to the old race with more distance, time or load, or harder, than `plan` had. */
  const asksNoMore = (plan: TrainingPlan, next: TrainingPlan, asOf: string) => {
    const old = dayMap(plan);
    const race = plan.goal.date as string;
    return [...dayMap(next)].flatMap(([date, d]) => {
      if (date < asOf || date >= race || d.sessions.some((x) => x.type === 'race')) return [];
      const was = work(old.get(date));
      return work(d).some((x, i) => x > (was[i] as number) + 1e-6) ? [date] : [];
    });
  };

  const REFILLED = 'Easy running on a day you already had';
  const refilled = (p: TrainingPlan | null) =>
    (p?.weeks ?? []).filter((w) =>
      w.days.some((d) => d.sessions.some((x) => x.rationale.includes(REFILLED))),
    );

  it('keeps most of the running a healthy runner had, all of the added part easy (#1214)', {
    timeout: 60_000,
  }, () => {
    let n = 0;
    let light = 0;
    let given = 0;
    for (const goal of GOALS) {
      for (const [weeks, km, days] of [
        [8, 25, 5],
        [12, 40, 4],
        [16, 60, 5],
      ] as const) {
        const plan = buildPlan({ ...goal, preferences: prefs(days) }, weeks, km, 48);
        if (!plan) continue;
        for (let left = 5; left < 14; left++) {
          const asOf = addDays(plan.goal.date as string, -left);
          if (left >= newRaceMinDays(resolveRaceDistanceM(plan.goal))) continue;
          const s: Scene = {
            name: '',
            plan,
            asOf,
            lived: live(plan, km, asOf, 0),
            rnd: Math.random,
          };
          for (const q of [
            null,
            { kind: 'days', longRunDay: 6 },
            { kind: 'days', runDaysPerWeek: days + 1 },
            { kind: 'days', qualityDays: [2, 5] },
          ] as (PlanEditRequest | null)[]) {
            const make = () =>
              q
                ? editPlan(plan, s.lived.progress, q, optsOf(s, 48)).plan
                : replan(plan, s.lived.progress, optsOf(s, 48)).plan;
            const next = make();
            if (!next) continue;
            const label = `${goal.distance} ${weeks} weeks ${km} km, ${left} left, ${JSON.stringify(q)}`;
            n++;
            if (ahead(next, asOf).m < 0.75 * ahead(plan, asOf).m) light++;
            expect(asksNoMore(plan, next, asOf), label).toEqual([]);
            const off = vi.spyOn(planEditKit, 'keepSavedDays').mockReturnValue(null);
            const without = make() as TrainingPlan;
            off.mockRestore();
            if (ahead(next, asOf).m > ahead(without, asOf).m) {
              given++;
              // A day of low readiness is never harder and never longer than the runner's own plan had it.
              const race = plan.goal.date as string;
              for (let d = asOf; d < race; d = addDays(d, 1)) {
                const shown = applyReadinessToPlan(next, s.lived.progress, {
                  asOf: d,
                  runs: s.lived.runs,
                  readiness: { [d]: { level: 'low', score: 20 } },
                }).plan;
                const is = work(dayMap(shown as TrainingPlan).get(d));
                const was = work(dayMap(plan).get(d));
                is.forEach((x, i) => {
                  expect(x, `${label}, low on ${d}`).toBeLessThanOrEqual((was[i] as number) + 1e-6);
                });
              }
            }
            // What goes back is never the reason for a finding, not even a warning.
            const ctx = { recentRuns: s.lived.runs.filter((r) => r.date < asOf) };
            const found = (p: TrainingPlan) =>
              validatePlan(p, ctx).violations.map((v) => `${v.severity} ${findingKey(v)}`);
            const had = found(without);
            expect(
              found(next).filter((k) => !had.includes(k)),
              label,
            ).toEqual([]);
            for (const w of refilled(next)) {
              for (const d of w.days) {
                if (!d.sessions.some((x) => x.rationale.includes(REFILLED))) continue;
                expect(
                  d.sessions.some((x) => hasHardWork(x)),
                  label,
                ).toBe(false);
              }
            }
            checkStorable(s, next, undefined, plan);
          }
        }
      }
    }
    expect(n).toBeGreaterThan(200);
    expect(given).toBeGreaterThan(20);
    expect(light / n).toBeLessThan(0.1);
  });

  it('adds no finding when a weekday off rests a day of the finished plan (#1214)', () => {
    const goal = GOALS.find((g) => g.distance === 'marathon') as (typeof GOALS)[number];
    const preferences = PlanPreferences.parse({ runDaysPerWeek: 4, longRunDay: 7, units: 'km' });
    const plan = buildPlan({ ...goal, preferences }, 16, 40, 48) as TrainingPlan;
    for (let left = 5; left < 14; left++) {
      const asOf = addDays(plan.goal.date as string, -left);
      const lived = live(plan, 40, asOf, 0);
      const from = addDays(asOf, -28);
      // A runner who ran a third of the plan lately.
      const runs = lived.runs.map((r) =>
        r.date < from ? r : { ...r, distanceM: r.distanceM * 0.3 },
      );
      const progress = {
        ...lived.progress,
        entries: lived.progress.entries.map((e) =>
          e.date < from || e.actualDistanceM === undefined
            ? e
            : { ...e, status: 'partial' as const, actualDistanceM: e.actualDistanceM * 0.3 },
        ),
      };
      const o = {
        asOf,
        profile: PROFILE,
        runs,
        currentVdot: { vdot: 48, source: 'race' as const },
      };
      const ctx = { recentRuns: runs.filter((r) => r.date < asOf) };
      for (const day of [1, 2, 3, 4, 5, 6]) {
        const q: PlanEditRequest = { kind: 'days', unavailableDays: [day] };
        const next = editPlan(plan, progress, q, o).plan;
        const off = vi.spyOn(planEditKit, 'keepSavedDays').mockReturnValue(null);
        const without = editPlan(plan, progress, q, o).plan;
        off.mockRestore();
        if (!next || !without) continue;
        expect(planEditKit.addsFindings(without, next, ctx), `${left} left, day ${day}`).toBe(
          false,
        );
      }
    }
  });

  it('gives nothing back on the return from a break nobody told it about (#1214)', {
    timeout: 60_000,
  }, () => {
    const rule = vi.spyOn(planEditKit, 'keepSavedDays');
    let back = 0;
    let healthy = 0;
    for (const goal of GOALS) {
      const km = 60;
      const plan = buildPlan({ ...goal, preferences: prefs(5) }, 12, km, 48);
      if (!plan) continue;
      for (const [off, since] of [
        [9, 0],
        [9, 4],
        [6, 0],
        [5, 3],
        [4, 0],
        [0, 0],
      ] as const) {
        for (let left = 5; left < 14; left++) {
          const asOf = addDays(plan.goal.date as string, -left);
          if (left >= newRaceMinDays(resolveRaceDistanceM(plan.goal))) continue;
          const lived = live(plan, km, asOf, 0);
          const end = addDays(asOf, -since);
          const inBreak = (d: string) => d >= addDays(end, -off) && d < end;
          const runs = lived.runs.filter((r) => !inBreak(r.date));
          const { entries } = lived.progress;
          // Marked as missed, not marked at all, and no progress or no runs at all.
          const missed = entries.map((e) =>
            inBreak(e.date)
              ? {
                  key: e.key,
                  date: e.date,
                  index: e.index,
                  status: 'missed' as const,
                  source: e.source,
                }
              : e,
          );
          const cases = [
            { progress: { ...lived.progress, entries: missed }, runs },
            {
              progress: { ...lived.progress, entries: entries.filter((e) => !inBreak(e.date)) },
              runs,
            },
            ...(off > 0
              ? [
                  { progress: null, runs },
                  { progress: lived.progress, runs: [] },
                ]
              : []),
          ];
          for (const c of cases) {
            for (const q of [
              null,
              { kind: 'days', longRunDay: 6 },
              { kind: 'days', qualityDays: [2, 5] },
            ] as (PlanEditRequest | null)[]) {
              rule.mockClear();
              const o = {
                asOf,
                profile: PROFILE,
                runs: c.runs,
                currentVdot: { vdot: 48, source: 'race' as const },
              };
              try {
                if (q) editPlan(plan, c.progress, q, o);
                else replan(plan, c.progress, o);
              } catch (e) {
                if (!(e instanceof ReplanError)) throw e;
              }
              const label = `${goal.distance}, ${off} days off until ${since} days ago, ${left} left, ${JSON.stringify(q)}`;
              if (off > 0) expect(rule, label).not.toHaveBeenCalled();
              if (off > 0) back++;
              else if (rule.mock.calls.length > 0) healthy++;
            }
          }
        }
      }
    }
    rule.mockRestore();
    expect(back).toBeGreaterThan(200);
    // Without days off the same changes do reach the rule.
    expect(healthy).toBeGreaterThan(5);
  });

  it('fills no more days close to the race than the runner asks for', { timeout: 60_000 }, () => {
    let n = 0;
    for (const goal of GOALS) {
      for (const [weeks, km] of [
        [8, 25],
        [12, 40],
      ] as const) {
        const plan = buildPlan({ ...goal, preferences: prefs(6) }, weeks, km, 46) as TrainingPlan;
        for (let left = 3; left < 14; left++) {
          const asOf = addDays(plan.goal.date as string, -left);
          const s: Scene = {
            name: '',
            plan,
            asOf,
            lived: live(plan, km, asOf, 0),
            rnd: Math.random,
          };
          for (const runDaysPerWeek of [3, 4, 5]) {
            const q: PlanEditRequest = { kind: 'days', runDaysPerWeek };
            for (const w of refilled(editPlan(plan, s.lived.progress, q, optsOf(s, 46)).plan)) {
              n++;
              const running = w.days.filter((d) => (work(d)[0] as number) > 0).length;
              const label = `${goal.distance} ${weeks} weeks, ${left} left, ${runDaysPerWeek} days`;
              expect(running, label).toBeLessThanOrEqual(runDaysPerWeek);
            }
          }
        }
      }
    }
    expect(n).toBeGreaterThan(0);
  });

  /** Runners the check-in holds today: the days it holds, and whether they may not run at all for now. */
  type Hold = { from: string; to: string };
  const checkIns: Record<
    string,
    { stopped: boolean; pain?: PainSeverity; ill?: number[]; unsaid?: true }
  > = {
    'mild pain': { stopped: false, pain: 'mild' },
    'moderate pain': { stopped: false, pain: 'moderate' },
    'severe pain': { stopped: true, pain: 'severe' },
    'fever today': { stopped: true, ill: [0, 0] },
    'the easy days after a fever': { stopped: false, ill: [3, 2] },
    // From JSON: nothing says whether the runner may run.
    'held days that do not say it': { stopped: true, ill: [3, 2], unsaid: true },
  };

  for (const [name, { stopped, pain, ill, unsaid }] of Object.entries(checkIns)) {
    const words = stopped ? 'puts no run back with' : 'puts back only a few short easy runs with';
    it(`${words} ${name}`, { timeout: 60_000 }, () => {
      let healthy = 0;
      let back = 0;
      for (const goal of GOALS) {
        for (const [weeks, km] of [
          [8, 25],
          [12, 60],
        ] as const) {
          const saved = buildPlan({ ...goal, preferences: prefs(5) }, weeks, km, 48);
          const race = saved?.goal.date as string;
          for (let left = 5; saved && left < 14; left++) {
            const asOf = addDays(race, -left);
            const lived = live(saved, km, asOf, 0);
            const s: Scene = { name: '', plan: saved, asOf, lived, rnd: Math.random };
            const report = {
              area: 'knee',
              severity: pain ?? 'mild',
              changesStride: false,
            } as const;
            const sore = pain && painCheckIn(saved, lived.progress, report, optsOf(s, 48)).plan;
            if (pain && !sore) continue;
            const plan = sore || saved;
            const [sick, free] = (ill ?? [0, 0]).map((d) => addDays(asOf, -d));
            const illness = {
              asOf,
              note: 'I have a fever',
              sickSince: sick,
              symptomFreeSince: free,
            };
            const held = ill ? [illnessHeld(illness) as HeldDays] : [];
            if (unsaid) for (const h of held as Partial<HeldDays>[]) delete h.stop;
            const holds: Hold[] = [...held, ...(plan.holds ?? [])];
            for (const q of [
              { kind: 'goal', date: addDays(race, 2) },
              { kind: 'goal', date: addDays(race, -1) },
              { kind: 'days', runDaysPerWeek: 4 },
              { kind: 'days', unavailableDays: [3] },
            ] as PlanEditRequest[]) {
              // With time for a new taper the plan is built again for the race.
              const to = q.kind === 'goal' ? (q.date as string) : race;
              const min = newRaceMinDays(resolveRaceDistanceM(saved.goal));
              if (daysBetween(asOf, to) >= min) continue;
              healthy += refilled(editPlan(saved, lived.progress, q, optsOf(s, 48)).plan).length;
              const next = editPlan(plan, lived.progress, q, { ...optsOf(s, 48), held }).plan;
              if (!next) continue;
              const label = `${goal.distance} ${weeks} weeks, ${left} left, ${JSON.stringify(q)}`;
              expect(asksNoMore(plan, next, asOf), label).toEqual([]);
              checkStorable({ ...s, plan }, next, undefined, plan);
              for (const w of refilled(next)) {
                const days = w.days.filter((d) => (work(d)[0] as number) > 0);
                for (const d of days) {
                  if (!d.sessions.some((x) => x.rationale.includes(REFILLED))) continue;
                  const date = planDayDate(next, w, d);
                  back++;
                  expect(date < race, `${label}: ${date} is a day of the saved plan`).toBe(true);
                  expect(
                    holds.some((h) => date >= h.from && date <= h.to),
                    label,
                  ).toBe(false);
                  expect(work(dayMap(plan).get(date))[0], label).toBeGreaterThan(0);
                  expect(
                    d.sessions.every((x) => !hasHardWork(x)),
                    label,
                  ).toBe(true);
                  expect(work(d)[1], label).toBeLessThanOrEqual(FEW_RUNS_MAX_MIN * 60 + 1);
                  expect(days.length, label).toBeLessThanOrEqual(FEW_RUNS_PER_WEEK);
                }
              }
            }
          }
        }
      }
      expect(healthy).toBeGreaterThan(0);
      if (stopped) expect(back).toBe(0);
      else expect(back).toBeGreaterThan(0);
    });
  }

  it('rests a weekday the runner takes off from this week on', () => {
    const goal = { distance: '5k', name: '5k' } as const;
    const plan = buildPlan({ ...goal, preferences: prefs(6) }, 12, 60, 48) as TrainingPlan;
    // A Friday: the run of the next day stayed when only the weeks after this one could be rebuilt.
    const asOf = '2026-05-15';
    const s: Scene = { name: '', plan, asOf, lived: live(plan, 60, asOf, 0), rnd: Math.random };
    const q: PlanEditRequest = { kind: 'days', unavailableDays: [6] };
    const next = editPlan(plan, s.lived.progress, q, optsOf(s, 48)).plan as TrainingPlan;
    expect(work(dayMap(plan).get('2026-05-16'))[0]).toBeGreaterThan(0);
    expect(work(dayMap(next).get('2026-05-16'))[0]).toBe(0);
    // The weekday stays off after this week too.
    const later = [...dayMap(next)].filter(([d]) => d > asOf && isoWeekday(d) === 6);
    expect(later.map(([, d]) => work(d)[0])).toEqual(later.map(() => 0));
    checkStorable(s, next, undefined, plan);
  });

  /** `goal` over `weeks` weeks and `extra` days, for a runner on `km` a week. */
  const planOf = (
    goal: (typeof GOALS)[number],
    weeks: number,
    extra: number,
    km: number,
    vdot: number,
    preferences: PlanPreferences,
  ) =>
    buildAthletePlan(
      danielsPlanInputs({
        profile: PROFILE,
        runs: history(km),
        asOf: addDays(START, -1),
        currentVdot: { vdot, source: 'race' },
      }),
      {
        goal: { ...goal, date: addDays(START, weeks * 7 - 1 + extra), preferences },
        startDate: START,
        weeks,
        asOf: START,
        planId: 'p',
      },
    ).result.plan;

  /** `lived` without the runs of the `off` days that ended `back` days before `asOf`. */
  const without = (lived: Lived, asOf: string, off: number, back: number): Lived => {
    const lost = (d: string) => d >= addDays(asOf, -back - off) && d < addDays(asOf, -back);
    const entries = lived.progress.entries.map((e) =>
      lost(e.date)
        ? ({
            key: e.key,
            date: e.date,
            index: e.index,
            status: 'missed',
            source: 'matcher',
          } as const)
        : e,
    );
    return {
      ...lived,
      runs: lived.runs.filter((r) => !lost(r.date)),
      progress: { ...lived.progress, entries },
    };
  };

  it('holds the days of a real return from a break to less, unlike a raise weeks after one', () => {
    let less = 0;
    const asOf = '2026-05-11';
    const race = '2026-05-24';
    const close = GOALS.filter(
      (g) => daysBetween(asOf, race) < newRaceMinDays(resolveRaceDistanceM(g)),
    );
    for (const goal of close) {
      const plan = planOf(goal, 12, 0, 15, 50, week(6, 6));
      const lived = without(live(plan, 15, asOf, 0), asOf, 7, 21);
      const currentVdot = { vdot: 51.5, source: 'race' as const };
      const at = (gap: ReplanGap) =>
        replan(plan, lived.progress, { asOf, profile: PROFILE, runs: lived.runs, currentVdot, gap })
          .plan;
      const back = at({ days: 8, vdotFactor: 1 });
      const raise = at({ days: 8, vdotFactor: 1, raise: true });
      const ahead = (p: TrainingPlan) => [...dayMap(p)].filter(([d]) => d >= asOf && d < race);
      const total = (p: TrainingPlan) => ahead(p).reduce((n, [d]) => n + runM(p, d), 0);
      const runs = (p: TrainingPlan) => ahead(p).filter(([d]) => runM(p, d) > 0).length;
      expect(asksMore(plan, back, asOf)).toBe(false);
      expect(total(raise)).toBeLessThanOrEqual(total(plan) + 1);
      expect(total(back)).toBeLessThanOrEqual(total(raise));
      // A lost run finds no other day.
      if (runs(back) < runs(raise)) less++;
    }
    expect(less).toBeGreaterThan(0);
  });

  it('puts no run lost to the return from a break on another day', () => {
    const asOf = '2026-05-11';
    const plan = planOf(HALF, 12, 0, 15, 41, week(6, 7));
    const lived = without(live(plan, 15, asOf, 0), asOf, 7, 21);
    const back = replan(plan, lived.progress, {
      asOf,
      profile: PROFILE,
      runs: lived.runs,
      currentVdot: { vdot: 41.8, source: 'race' },
      gap: { days: 7, vdotFactor: 1 },
    }).plan;
    const days = [...dayMap(back).keys()].filter((d) => d >= asOf && runM(back, d) > 0);
    expect(days).toEqual(['2026-05-12', '2026-05-13', '2026-05-17']);
  });

  it('gives a day that ends as rest no reason of an easy run (#1216)', () => {
    const asOf = '2026-05-11';
    let rests = 0;
    for (const goal of GOALS) {
      const plan = planOf(goal, 12, 0, 15, 50, week(6, 6));
      const lived = without(live(plan, 15, asOf, 0), asOf, 7, 21);
      const next = replan(plan, lived.progress, {
        asOf,
        profile: PROFILE,
        runs: lived.runs,
        currentVdot: { vdot: 51.5, source: 'race' },
        gap: { days: 8, vdotFactor: 1 },
      }).plan;
      for (const s of next.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions))) {
        if (s.type !== 'rest') continue;
        expect(s.rationale).not.toContain('Easy running on a day you already had');
        if (s.rationale === 'Rest: no run fits on this day so close to the race.') rests++;
      }
    }
    expect(rests).toBeGreaterThan(0);
  });

  it('answers every re-plan and edit after a break with a plan or a refusal', {
    timeout: 60_000,
  }, () => {
    let n = 0;
    for (const goal of GOALS) {
      for (const [weeks, km, days, vdot] of [
        [16, 25, 3, 41],
        [8, 40, 5, 48],
      ] as const) {
        const plan = planOf(goal, weeks, 1, km, vdot, prefs(days));
        const date = plan.goal.date as string;
        for (const left of [1, 2, 4, 6, 8]) {
          for (const [off, back] of [
            [14, 4],
            [28, 1],
          ] as const) {
            const asOf = addDays(date, -left);
            const lived = without(live(plan, km, asOf, 0), asOf, off, back);
            const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
            for (const later of [0, 1, 3]) {
              const q: PlanEditRequest = { kind: 'goal', date: addDays(date, later) };
              expect(() => editPlan(plan, lived.progress, q, optsOf(s, vdot))).not.toThrow();
              n++;
            }
            try {
              replan(plan, lived.progress, optsOf(s, vdot));
            } catch (e) {
              expect(e).toBeInstanceOf(ReplanError);
            }
          }
        }
      }
    }
    expect(n).toBeGreaterThan(200);
  });

  const HALF = GOALS.find((g) => g.distance === 'half') as (typeof GOALS)[number];
  const TEN = GOALS.find((g) => g.distance === '10k') as (typeof GOALS)[number];
  const week = (runDaysPerWeek: number, longRunDay: number) =>
    PlanPreferences.parse({ runDaysPerWeek, longRunDay });
  const runM = (plan: TrainingPlan, date: string) =>
    (dayMap(plan).get(date)?.sessions ?? [])
      .filter((s) => s.type !== 'race')
      .reduce((a, s) => a + (s.targetDistanceM ?? 0), 0);

  // A long rest here means the day limits took the rebuilt runs, or a run after the old race day its share of the week.
  it.each([
    ['3 days a week', 18, 0, 25, week(3, 7), 3, 51],
    ['6 days a week', 12, 0, 10, week(6, 6), 8, 50],
    ['a first run kept today', 10, 4, 15, week(6, 7), 4, 51],
  ])(
    'leaves no week without a run when a healthy runner moves the race: %s',
    (_, weeks, extra, km, preferences, left, vdot) => {
      const plan = planOf(HALF, weeks, extra, km, 50, preferences);
      const race = plan.goal.date as string;
      const asOf = addDays(race, -left);
      const lived = live(plan, km, asOf, 0);
      const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
      const to = addDays(race, 4);
      const q: PlanEditRequest = { kind: 'goal', date: to };
      const next = editPlan(plan, lived.progress, q, optsOf(s, vdot)).plan as TrainingPlan;
      let row = 0;
      for (let date = asOf; date < to; date = addDays(date, 1)) {
        row = runM(next, date) > 0 ? 0 : row + 1;
        expect(row, date).toBeLessThan(7);
      }
      const ctx = { recentRuns: lived.runs.filter((r) => r.date < asOf) };
      expect(acceptedFindings(next, lived.progress, asOf, ctx, undefined, plan)).not.toBeNull();
    },
  );

  it('holds the days it keeps to what was run after a break', () => {
    const plan = planOf(HALF, 18, 6, 70, 45, week(5, 7));
    const race = plan.goal.date as string;
    const asOf = addDays(race, -4);
    const lived = without(live(plan, 70, asOf, 0), asOf, 28, 1);
    const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
    const q: PlanEditRequest = { kind: 'goal', date: addDays(race, 1) };
    const next = editPlan(plan, lived.progress, q, optsOf(s, 46)).plan as TrainingPlan;
    const ahead = (p: TrainingPlan) =>
      [0, 1, 2, 3, 4].reduce((a, k) => a + runM(p, addDays(asOf, k)), 0);
    expect(ahead(plan)).toBeGreaterThan(20_000);
    expect(ahead(next)).toBeGreaterThan(0);
    expect(ahead(next)).toBeLessThanOrEqual(20_100);
  });

  it('keeps runs when a weekday is taken off after the race moved forward', () => {
    const plan = planOf(HALF, 10, 4, 70, 36, { ...week(3, 7), unavailableDays: [1] });
    const asOf = '2026-04-28';
    const lived = live(plan, 70, asOf, 0);
    const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
    const o = optsOf(s, 37);
    const forward: PlanEditRequest = { kind: 'goal', date: '2026-05-11' };
    const saved = editPlan(plan, lived.progress, forward, o).plan as TrainingPlan;
    const off: PlanEditRequest = { kind: 'days', unavailableDays: [5] };
    const next = editPlan(saved, lived.progress, off, o).plan as TrainingPlan;
    const dates = Array.from({ length: 13 }, (_, k) => addDays(asOf, k));
    expect(dates.filter((d) => runM(saved, d) > 0).length).toBeGreaterThanOrEqual(5);
    expect(dates.filter((d) => runM(next, d) > 0).length).toBeGreaterThanOrEqual(3);
    expect(asksNoMore(saved, next, asOf)).toEqual([]);
  });

  it("holds a runner's own days to what was run after a break when the race moves back", () => {
    const plan = planOf(HALF, 12, 6, 25, 41, week(6, 6));
    const race = plan.goal.date as string;
    const asOf = '2026-05-21';
    const lived = without(live(plan, 25, asOf, 0), asOf, 14, 4);
    const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
    let now = plan;
    for (const date of ['2026-05-28', '2026-05-31']) {
      now = editPlan(now, lived.progress, { kind: 'goal', date }, optsOf(s, 41)).plan ?? now;
    }
    expect(race).toBe('2026-05-30');
    expect(now.goal.date).toBe('2026-05-31');
    const ran = (d: string) =>
      lived.runs.filter((r) => r.date === d).reduce((a, r) => a + r.distanceM, 0);
    const on = (d: string) => (d < asOf ? ran(d) : runM(now, d));
    for (let k = 0; k < 10; k++) {
      const seven = Array.from({ length: 7 }, (_, b) => on(addDays(asOf, k - b)));
      expect(seven.reduce((a, m) => a + m, 0)).toBeLessThanOrEqual(20_100);
    }
  });

  it('keeps short easy runs after a break close to the race, no longer than they were', () => {
    const plan = planOf(TEN, 8, 4, 20, 45, week(4, 6));
    const asOf = '2026-04-22';
    const lived = without(live(plan, 20, asOf, 0), asOf, 10, 1);
    const loads = lived.runs.map((r) => ({
      date: r.date,
      tss: 50,
      durationSec: 3600,
      distanceM: r.distanceM,
      method: 'rtss' as const,
      activityIds: [],
    }));
    const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
    const gap = detectGap(lived.progress, loads, asOf);
    const next = adaptForGap(plan, lived.progress, gap, optsOf(s, 45)).plan as TrainingPlan;
    const runs = Array.from({ length: 8 }, (_, k) => addDays(asOf, k)).filter(
      (d) => runM(next, d) > 0,
    );
    expect(runs.length).toBeGreaterThanOrEqual(3);
    for (const d of runs) expect(runM(next, d), d).toBeLessThanOrEqual(runM(plan, d) + 1);
  });

  it('keeps the threshold session as it was when nothing about the runner changed', () => {
    const plan = buildPlan({ distance: '10k', name: '10k' }, 12, 40, 48) as TrainingPlan;
    const asOf = '2026-05-19';
    const lived = live(plan, 40, asOf, 0);
    const s: Scene = { name: '', plan, asOf, lived, rnd: Math.random };
    const hard = (p: TrainingPlan) => dayMap(p).get('2026-05-20')?.sessions;
    expect(work({ day: 3, sessions: hard(plan) ?? [] })[3]).toBe(1);
    const next = replan(plan, lived.progress, optsOf(s)).plan;
    expect(hard(next)).toEqual(hard(plan));
  });
});

describe('the date of a race that is almost here', () => {
  let corrected = 0;
  let heldRuns = 0;
  for (const goal of GOALS) {
    for (const [weeks, km] of [
      [6, 25],
      [9, 50],
      [14, 85],
    ] as const) {
      const plan = buildPlan(goal, weeks, km, 48);
      if (!plan) continue;
      it(`${goal.distance} ${weeks} weeks ${km} km only gets easier`, () => {
        const race = plan.goal.date as string;
        const min = newRaceMinDays(resolveRaceDistanceM(plan.goal));
        for (let left = 2; left < min + RACE_CORRECTION_MAX_DAYS; left++) {
          const asOf = addDays(race, -left);
          for (const missed of [0, 5]) {
            const s: Scene = {
              name: '',
              plan,
              asOf,
              lived: live(plan, km, asOf, missed),
              rnd: Math.random,
            };
            for (const held of [[], [{ from: asOf, to: addDays(asOf, 2), stop: false }]]) {
              for (let back = 1; back <= RACE_CORRECTION_MAX_DAYS; back++) {
                const date = addDays(race, -back);
                // From the minimum on it is a new date, and the plan is rebuilt.
                if (date <= asOf || left - back >= min) continue;
                const opts = { ...optsOf(s), held };
                const r = editPlan(plan, s.lived.progress, { kind: 'goal', date }, opts);
                if (held.some((h) => date <= h.to)) {
                  expect(r.reason).toContain('is a rest day or an easy day for now');
                  continue;
                }
                expect(r.status, `${left} days left, ${back} earlier: ${r.reason}`).not.toBe(
                  'refused',
                );
                checkEdit(s, r, false, true);
                const after = r.plan as TrainingPlan;
                const old = dayMap(plan);
                // Counted back from the race, a week with running ahead holds no more than it did.
                const ran = new Map(s.lived.progress.entries.map((e) => [e.date, e]));
                for (const w of after.weeks) {
                  const was = plan.weeks.find((x) => x.weekNumber === w.weekNumber);
                  const m = (d: PlanDay) => work(d)[0] as number;
                  let done = 0;
                  let ahead = 0;
                  for (const d of w.days) {
                    const on = planDayDate(after, w, d);
                    if (on >= asOf) ahead += m(d);
                    else done += ran.get(on)?.actualDistanceM ?? 0;
                  }
                  const planned = (was?.days ?? []).reduce((t, d) => t + m(d), 0);
                  if (ahead > 0) expect(done + ahead).toBeLessThanOrEqual(planned + 10);
                }
                for (const [d, day] of dayMap(after)) {
                  if (d < asOf || d === date) continue;
                  const was = work(old.get(d));
                  work(day).forEach((x, i) => {
                    expect(x, `${d} [${i}]`).toBeLessThanOrEqual((was[i] as number) + 1e-6);
                  });
                  if (held.some((h) => d <= h.to)) heldRuns++;
                  if (daysBetween(d, date) <= 3) {
                    expect(day.sessions.some(isQualitySession), d).toBe(false);
                  }
                }
                for (const w of r.weeks) {
                  expect(w.afterKm, `week ${w.weekNumber}`).toBeLessThanOrEqual(
                    w.beforeKm as number,
                  );
                }
                expect(
                  dayMap(after)
                    .get(date)
                    ?.sessions.map((x) => x.type),
                ).toEqual(['race']);
                expect(after.endDate).toBe(date);
                corrected++;
              }
            }
          }
        }
      }, 120_000); // many plans edited and checked: slow under coverage instrumentation
    }
  }
  const raceOf = (p: TrainingPlan) => {
    const s = dayMap(p).get(p.goal.date as string)?.sessions[0];
    return [s?.type, s?.targetDistanceM, s?.targetDurationSec, s?.title, s?.description];
  };
  it('a second correction leaves the race as it was', () => {
    // The replay of the review: a half marathon that came out as a 4 km race of 18 minutes.
    const plan = buildPlan(GOALS[2] as (typeof GOALS)[number], 12, 50, 48) as TrainingPlan;
    let now = plan;
    for (const [asOf, date] of [
      ['2026-05-12', '2026-05-22'],
      ['2026-05-13', '2026-05-21'],
    ] as const) {
      const lived = live(now, 50, asOf, 0);
      const s: Scene = { name: '', plan: now, asOf, lived, rnd: Math.random };
      const r = editPlan(now, lived.progress, { kind: 'goal', date }, optsOf(s));
      expect(r.status).toBe('ready');
      checkEdit(s, r, false, true);
      now = r.plan as TrainingPlan;
      expect(raceOf(now)).toEqual(raceOf(plan));
      // The last weeks stay the taper, whatever weekday they start on.
      const last = (p: TrainingPlan) => p.weeks.slice(-3).map((w) => w.phase);
      expect(last(now)).toEqual(last(plan));
    }
  });

  it('two corrections never add up to more than the limit, nor touch the race', () => {
    let pairs = 0;
    for (const goal of GOALS) {
      for (const [weeks, km] of [
        [6, 25],
        [12, 50],
        [16, 85],
      ] as const) {
        const plan = buildPlan(goal, weeks, km, 48);
        if (!plan) continue;
        const race = plan.goal.date as string;
        const min = newRaceMinDays(resolveRaceDistanceM(plan.goal));
        const correct = (p: TrainingPlan, asOf: string, date: string) => {
          const lived = live(p, km, asOf, 0);
          const s: Scene = { name: '', plan: p, asOf, lived, rnd: Math.random };
          return { s, r: editPlan(p, lived.progress, { kind: 'goal', date }, optsOf(s)) };
        };
        for (let left = 4; left < min + RACE_CORRECTION_MAX_DAYS; left += 2) {
          for (let one = 1; one <= RACE_CORRECTION_MAX_DAYS; one++) {
            if (left - one >= min) continue;
            const asOf = addDays(race, -left);
            const { r: first } = correct(plan, asOf, addDays(race, -one));
            if (!first.plan) continue;
            expect(first.plan.raceBuiltFor).toBe(race);
            for (const later of [0, 1, 3]) {
              for (let two = one + 1; two <= RACE_CORRECTION_MAX_DAYS + 2; two++) {
                const at = addDays(asOf, later);
                const date = addDays(race, -two);
                if (date <= at) continue;
                pairs++;
                const { s, r } = correct(first.plan, at, date);
                const label = `${goal.distance} ${weeks} weeks, ${left} left, ${one} then ${two}, ${later} days on`;
                if (two > RACE_CORRECTION_MAX_DAYS) {
                  expect(r.status, label).toBe('refused');
                  const near = r.nearest?.kind === 'goal' ? r.nearest.date : undefined;
                  if (near) {
                    expect(daysBetween(near, race), label).toBeLessThanOrEqual(
                      RACE_CORRECTION_MAX_DAYS,
                    );
                  }
                  continue;
                }
                expect(r.status, `${label}: ${r.reason}`).not.toBe('refused');
                checkEdit(s, r, false, true);
                expect(raceOf(r.plan as TrainingPlan), label).toEqual(raceOf(plan));
                expect(r.plan?.raceBuiltFor, label).toBe(race);
              }
            }
          }
        }
      }
    }
    expect(pairs).toBeGreaterThan(500);
  }, 120_000);

  type Step = (p: TrainingPlan, asOf: string, lived: ReturnType<typeof live>) => TrainingPlan;
  const optsAt = (p: TrainingPlan, asOf: string, lived: ReturnType<typeof live>) =>
    optsOf({ name: '', plan: p, asOf, lived, rnd: Math.random });
  const asked =
    (q: (p: TrainingPlan) => PlanEditRequest): Step =>
    (p, asOf, lived) => {
      const r = editPlan(p, lived.progress, q(p), optsAt(p, asOf, lived));
      expect(r.plan, `${JSON.stringify(q(p))}: ${r.reason}`).not.toBeNull();
      return r.plan as TrainingPlan;
    };
  const raise = {
    action: 'raise',
    from: 48,
    to: 49,
    source: 'race',
    reason: 'A faster race.',
  } as unknown as CheckpointEvaluation;
  const BETWEEN: [string, Step][] = [
    ['a rename', asked(() => ({ kind: 'goal', name: 'City race' }))],
    [
      'a goal time',
      asked((p) => ({
        kind: 'goal',
        goalTimeSec: Math.round(resolveRaceDistanceM(p.goal) * 0.27),
      })),
    ],
    ['running days', asked(() => ({ kind: 'days', runDaysPerWeek: 4 }))],
    ['a day later', asked((p) => ({ kind: 'goal', date: addDays(p.goal.date as string, 1) }))],
    ['re-plan now', (p, asOf, lived) => replan(p, lived.progress, optsAt(p, asOf, lived)).plan],
    [
      'an automatic re-plan after a faster race',
      (p, asOf, lived) => applyCheckpoint(p, lived.progress, raise, optsAt(p, asOf, lived)).plan,
    ],
  ];
  for (const [words, step] of BETWEEN) {
    it(`${words} between two corrections neither resets the limit nor adds training`, () => {
      let tried = 0;
      for (const goal of GOALS) {
        const plan = buildPlan(goal, 12, 50, 48);
        if (!plan) continue;
        const race = plan.goal.date as string;
        const min = newRaceMinDays(resolveRaceDistanceM(plan.goal));
        for (let left = 6; left < min; left += 1) {
          const asOf = addDays(race, -left);
          const lived = live(plan, 50, asOf, 0);
          const label = `${goal.distance}, ${left} days left`;
          const to = (n: number) => asked(() => ({ kind: 'goal', date: addDays(race, -n) }));
          const first = to(3)(plan, asOf, lived);
          const next = step(first, asOf, lived);
          tried++;
          expect(next.raceBuiltFor, label).toBe(race);
          const over = editPlan(
            next,
            lived.progress,
            { kind: 'goal', date: addDays(race, -4) },
            optsAt(next, asOf, lived),
          );
          expect(over.status, label).toBe('refused');
          // Every day has at most what the corrected plan had, and nothing hard is new.
          const old = dayMap(first);
          for (const [date, day] of dayMap(next)) {
            if (date < asOf || date >= (next.goal.date as string)) continue;
            const was = old.get(date) as PlanDay;
            const on = `${label}: ${date}`;
            const [m, sec, , hard] = work(day) as [number, number, number, number];
            const [mostM, mostSec, , mostHard] = work(was) as [number, number, number, number];
            expect(hard, on).toBeLessThanOrEqual(mostHard);
            // The old race day may get an easy run when the race moves a day later.
            if (date === first.goal.date) continue;
            expect(m, on).toBeLessThanOrEqual(mostM);
            expect(sec, on).toBeLessThanOrEqual(mostSec);
          }
        }
      }
      expect(tried).toBeGreaterThan(15);
    });
  }

  it('a race is still there after every change of a corrected plan, on every plan', () => {
    let tried = 0;
    for (const goal of GOALS) {
      for (const km of [40, 60]) {
        const plan = buildPlan(goal, 12, km, 48);
        if (!plan) continue;
        const race = plan.goal.date as string;
        const distanceM = resolveRaceDistanceM(plan.goal);
        for (let left = 5; left < newRaceMinDays(distanceM); left++) {
          const asOf = addDays(race, -left);
          const lived = live(plan, km, asOf, 0);
          const has = (p: TrainingPlan, label: string) => {
            const s = dayMap(p).get(p.goal.date as string)?.sessions ?? [];
            const found = s.map((x) => [x.type, x.targetDistanceM]);
            expect(found, label).toEqual([['race', Math.round(distanceM)]]);
            tried++;
          };
          for (let one = 1; one <= RACE_CORRECTION_MAX_DAYS; one++) {
            const label = `${goal.distance} ${km} km, ${left} left, ${one} earlier`;
            const first = asked(() => ({ kind: 'goal', date: addDays(race, -one) }))(
              plan,
              asOf,
              lived,
            );
            has(first, label);
            // Throws when it cannot, which with nothing changed it never may.
            has(
              replan(first, lived.progress, optsAt(first, asOf, lived)).plan,
              `${label}, re-plan`,
            );
            for (const later of [1, 2, 5]) {
              const date = addDays(first.goal.date as string, later);
              // Back to a later day always works: a race brought forward is no trap.
              has(asked(() => ({ kind: 'goal', date }))(first, asOf, lived), `${label}, +${later}`);
            }
          }
        }
      }
    }
    expect(tried).toBeGreaterThan(500);
  }, 120_000);

  it('a new distance with no week left to rebuild puts that race into the plan', () => {
    const plan = buildPlan(GOALS[1] as (typeof GOALS)[number], 12, 50, 48) as TrainingPlan;
    for (const left of [2, 4, 6]) {
      const asOf = addDays(plan.goal.date as string, -left);
      const lived = live(plan, 50, asOf, 0);
      const next = asked(() => ({ kind: 'goal', distance: '5k' }))(plan, asOf, lived);
      expect(raceOf(next).slice(0, 2)).toEqual(['race', 5000]);
    }
  });

  it('"re-plan now" of a corrected plan with nothing changed keeps its days', () => {
    let tried = 0;
    for (const goal of GOALS) {
      const plan = buildPlan(goal, 12, 50, 48);
      if (!plan) continue;
      const race = plan.goal.date as string;
      for (let left = 5; left < newRaceMinDays(resolveRaceDistanceM(plan.goal)); left++) {
        const asOf = addDays(race, -left);
        const lived = live(plan, 50, asOf, 0);
        const first = asked(() => ({ kind: 'goal', date: addDays(race, -2) }))(plan, asOf, lived);
        const next = replan(first, lived.progress, optsAt(first, asOf, lived)).plan;
        const days = (p: TrainingPlan) =>
          [...dayMap(p)].filter(([d]) => d >= asOf).map(([d, day]) => [d, work(day)]);
        expect(days(next), `${goal.distance}, ${left} left`).toEqual(days(first));
        tried++;
      }
    }
    expect(tried).toBeGreaterThan(15);
  });

  it('no walk of date changes, renames and re-plans gets past the limit or adds training', () => {
    const rnd = prng(1183);
    const pick = (n: number) => Math.floor(rnd() * n);
    const seen = { corrected: 0, held: 0, later: 0, rebuilt: 0 };
    for (let walk = 0; walk < 150; walk++) {
      const goal = GOALS[pick(GOALS.length)] as (typeof GOALS)[number];
      const km = [30, 40, 50, 70][pick(4)] as number;
      const plan = buildPlan(goal, 12, km, 48);
      if (!plan) continue;
      const min = newRaceMinDays(resolveRaceDistanceM(plan.goal));
      let asOf = addDays(plan.goal.date as string, -(3 + pick(min)));
      let now = plan;
      // The race day the training was last really built for, and whether it only eases since.
      let built = plan.goal.date as string;
      let eased = false;
      const steps: string[] = [`${goal.distance} ${km} km from ${asOf}, race ${built}`];
      for (let n = 0; n < 7; n++) {
        if (rnd() < 0.25) asOf = addDays(asOf, 1);
        const old = now.goal.date as string;
        if (asOf >= old) break;
        const lived = live(now, km, asOf, 0);
        const kind = pick(5);
        const date = addDays(old, [-6, -4, -3, -2, -1, 1, 2, 3, 4, 5, 7][pick(11)] as number);
        const q: PlanEditRequest =
          kind === 0 ? { kind: 'goal', name: `Race ${n}` } : { kind: 'goal', date };
        let next: TrainingPlan | null;
        if (kind === 1) next = replan(now, lived.progress, optsAt(now, asOf, lived)).plan;
        else {
          const r = editPlan(now, lived.progress, q, optsAt(now, asOf, lived));
          next = r.plan ?? null;
          const near = r.nearest?.kind === 'goal' ? r.nearest.date : undefined;
          // What is offered instead keeps the limit too, unless there is room for a taper.
          if (near && daysBetween(asOf, near) < min) {
            expect(
              daysBetween(near, built),
              `${steps.join(' | ')} near ${near}`,
            ).toBeLessThanOrEqual(RACE_CORRECTION_MAX_DAYS);
          }
        }
        steps.push(
          `${asOf} ${kind === 1 ? 're-plan' : JSON.stringify(q)}${next ? '' : ' refused'}`,
        );
        if (!next) continue;
        const label = steps.join(' | ');
        const race = next.goal.date as string;
        const room = daysBetween(asOf, race) >= min;
        const renamed = kind === 0;
        if (room && !renamed) {
          built = race;
          eased = false;
          seen.rebuilt++;
        } else if (eased) {
          const before = dayMap(now);
          for (const [d, day] of dayMap(next)) {
            if (d < asOf || d >= race) continue;
            const [m, sec, tss, hard] = work(day) as [number, number, number, number];
            const was = work(before.get(d)) as [number, number, number, number];
            // Past the old race day there was nothing to compare with, but nothing hard goes there.
            expect(hard, `${label}: ${d}`).toBeLessThanOrEqual(d < old ? was[3] : 0);
            if (d >= old) continue;
            expect(m, `${label}: ${d}`).toBeLessThanOrEqual(was[0]);
            expect(sec, `${label}: ${d}`).toBeLessThanOrEqual(was[1]);
            expect(tss, `${label}: ${d}`).toBeLessThanOrEqual(was[2]);
          }
          seen.held++;
        } else if (race < old) {
          eased = true;
          seen.corrected++;
        } else if (race > old) {
          built = race;
          seen.later++;
        }
        expect(daysBetween(race, built), label).toBeLessThanOrEqual(RACE_CORRECTION_MAX_DAYS);
        expect(next.raceBuiltFor !== undefined, label).toBe(eased);
        now = next;
      }
    }
    for (const n of Object.values(seen)) expect(n, JSON.stringify(seen)).toBeGreaterThan(20);
  }, 120_000);

  it('a corrected race can go back to any day up to its first one', { timeout: 120_000 }, () => {
    const rnd = prng(1188);
    const pick = <T>(a: readonly T[]) => a[Math.floor(rnd() * a.length)] as T;
    let moved = 0;
    for (let walk = 0; walk < 250; walk++) {
      const goal = pick(GOALS);
      const km = pick([20, 30, 40, 60, 75]);
      let now = buildPlan(goal, pick([6, 12, 16]), km, 48);
      if (!now) continue;
      const first = now.goal.date as string;
      const min = newRaceMinDays(resolveRaceDistanceM(now.goal));
      const asOf = addDays(first, -(4 + Math.floor(rnd() * (min - 4))));
      const lived = live(now, km, asOf, 0);
      const steps = [`${goal.distance} ${km} km from ${asOf}, race ${first}`];
      const move = (q: PlanEditRequest) => {
        const r = editPlan(now as TrainingPlan, lived.progress, q, {
          ...optsAt(now as TrainingPlan, asOf, lived),
        });
        steps.push(`${JSON.stringify(q)}${r.plan ? '' : ` refused: ${r.reason}`}`);
        now = r.plan ?? now;
        return r.plan !== null;
      };
      if (rnd() < 0.5) move({ kind: 'days', runDaysPerWeek: pick([3, 4, 5]) });
      if (!move({ kind: 'goal', date: addDays(first, -3) })) continue;
      while ((now.goal.date as string) < first) {
        const left = daysBetween(now.goal.date as string, first);
        const date = addDays(now.goal.date as string, 1 + Math.floor(rnd() * left));
        const before = dayMap(now);
        const old = now.goal.date as string;
        expect(move({ kind: 'goal', date }), steps.join(' | ')).toBe(true);
        for (const [d, day] of dayMap(now)) {
          if (d < asOf || d >= date) continue;
          const was = d < old ? work(before.get(d)) : [0, 0, 0, 0];
          const now4 = work(day);
          if (d >= old) expect(now4[3], `${steps.join(' | ')}: ${d}`).toBe(0);
          else
            now4.forEach((x, i) => {
              expect(x, `${steps.join(' | ')}: ${d} [${i}]`).toBeLessThanOrEqual(was[i] as number);
            });
        }
        moved++;
      }
    }
    expect(moved).toBeGreaterThan(150);
  });

  it('a new name changes no training, whenever it is given', () => {
    const plan = buildPlan(GOALS[3] as (typeof GOALS)[number], 14, 50, 48) as TrainingPlan;
    for (const left of [70, 30, 9, 1]) {
      const asOf = addDays(plan.goal.date as string, -left);
      const lived = live(plan, 50, asOf, 0);
      const r = editPlan(
        plan,
        lived.progress,
        { kind: 'goal', name: 'City race' },
        optsAt(plan, asOf, lived),
      );
      expect(r.status).toBe('ready');
      expect([r.changes, r.weeks]).toEqual([[], []]);
      const next = r.plan as TrainingPlan;
      expect(next.goal).toEqual({ ...plan.goal, name: 'City race' });
      expect(next.revision).toBe((plan.revision ?? 1) + 1);
      const words = (p: TrainingPlan) =>
        JSON.stringify(p.weeks).replace(/Race day: [^.]*\./g, 'Race day.');
      expect(words(next)).toBe(words(plan));
      expect(raceOf(next)[4]).toContain('Race day: City race.');
    }
  });

  it('a re-plan with room for a taper drops the first date', () => {
    const plan = buildPlan(GOALS[1] as (typeof GOALS)[number], 12, 50, 48) as TrainingPlan;
    const race = plan.goal.date as string;
    const old = { ...plan, raceBuiltFor: addDays(race, 2) };
    for (const [left, kept] of [
      [10, undefined],
      [9, addDays(race, 2)],
    ] as const) {
      const asOf = addDays(race, -left);
      const lived = live(old, 50, asOf, 0);
      const next = replan(old, lived.progress, optsAt(old, asOf, lived)).plan;
      expect(next.raceBuiltFor, `${left}`).toBe(kept);
    }
  });

  it('a chain stops at the limit', () => {
    const plan = buildPlan(GOALS[3] as (typeof GOALS)[number], 14, 50, 48) as TrainingPlan;
    const race = plan.goal.date as string;
    let asOf = addDays(race, -13);
    let now = plan;
    const step = (p: TrainingPlan) => {
      const lived = live(p, 50, asOf, 0);
      const s: Scene = { name: '', plan: p, asOf, lived, rnd: Math.random };
      const date = addDays(p.goal.date as string, -1);
      return { s, r: editPlan(p, lived.progress, { kind: 'goal', date }, optsOf(s)) };
    };
    for (let n = 1; n <= RACE_CORRECTION_MAX_DAYS; n++) {
      const { r } = step(now);
      expect(r.status, `step ${n}`).not.toBe('refused');
      now = r.plan as TrainingPlan;
      asOf = addDays(asOf, 1);
    }
    expect(daysBetween(now.goal.date as string, race)).toBe(RACE_CORRECTION_MAX_DAYS);
    const { r: over } = step(now);
    expect(over.reason).toMatch(/^That is too close: leave at least 14 days/);
    expect(over.nearest).toBeNull();
    // A plan saved before the field existed counts from the date it has.
    const { raceBuiltFor: _, ...older } = now;
    expect(step(older).r.status).not.toBe('refused');
  });

  it('was tried on many plans, held days too', () => {
    expect(corrected).toBeGreaterThan(500);
    expect(heldRuns).toBeGreaterThan(500);
  });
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
