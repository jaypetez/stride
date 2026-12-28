/**
 * Guardrail test (#1314, AGENTS.md rule 2): when the race moves, the rebuilt weeks lie on other days, and
 * a run can land on a rest day the plan had in the 7 days after a long run. When that makes some 7 days
 * more than 1.1 times the most run in any 7 of the last 28 days, the day stays a rest day: its running goes
 * nowhere else and no other week gets shorter. Not when the runner chose other days.
 * Twin: RestAfterLongRunTest.kt.
 */
import type {
  PlanDay,
  PlanProgress,
  PlanProgressEntry,
  RaceGoal,
  TrainingPlan,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  acceptedFindings,
  buildAthletePlan,
  danielsPlanInputs,
  editPlan,
  type PlanEditRequest,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
  REPLAN_REST_AFTER_LONG_DAYS,
  REPLAN_REST_OVER,
  restOneDay,
} from '../src/coach/index';
import { addDays, daysBetween } from '../src/science/index';
import { history, PROFILE, START } from './disruptions.fixtures';

interface Case {
  km: number;
  runDays: number;
  longDay: number;
  longer: boolean;
}

const VDOT = { vdot: 50, source: 'race' as const };
const WEEKS = 16;
const RACE = addDays(START, WEEKS * 7 - 1);

function build({ km, runDays, longDay, longer }: Case): TrainingPlan {
  const inputs = danielsPlanInputs({
    profile: PROFILE,
    runs: history(km),
    asOf: addDays(START, -1),
    currentVdot: VDOT,
  });
  const goal: RaceGoal = {
    distance: 'marathon',
    name: 'marathon',
    date: RACE,
    preferences: {
      units: 'km',
      runDaysPerWeek: runDays,
      longRunDay: longDay,
      ...(longer ? { extraLongRuns: true } : {}),
    },
  };
  return buildAthletePlan(inputs, {
    goal,
    startDate: START,
    weeks: WEEKS,
    asOf: START,
    planId: 'p',
  }).result.plan;
}

/** `plan` run up to `asOf`, a share `f` of it, with its long run of `long` done `late` days after its day. */
function lived(plan: TrainingPlan, km: number, asOf: string, long: string, late: number, f = 1) {
  const runs: PlanHistoryRun[] = history(km);
  const entries: PlanProgressEntry[] = [];
  for (const s of planSessions(plan)) {
    const distanceM = (s.session.targetDistanceM ?? 0) * f;
    // A long run done early is over before its day.
    const early = late < 0 && s.date === long;
    if ((s.date >= asOf && !early) || distanceM <= 0) continue;
    runs.push({
      date: s.date === long ? addDays(long, late) : s.date,
      distanceM,
      sportType: 'run',
    });
    entries.push({
      key: s.key,
      date: s.date,
      index: s.index,
      status: 'completed',
      activityId: s.key,
      actualDistanceM: Math.round(distanceM),
      source: 'matcher',
    });
  }
  const progress: PlanProgress = { planId: 'p', updatedAt: asOf, entries, overrides: [] };
  return { runs, progress };
}

const dayMap = (p: TrainingPlan): Map<string, PlanDay> =>
  new Map(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d] as const)));
const runs = (d: PlanDay | undefined) =>
  (d?.sessions ?? []).some((s) => s.type !== 'rest' && s.type !== 'race');

const metres = (d: PlanDay | undefined) =>
  (d?.sessions ?? []).reduce((t, s) => t + (s.type === 'race' ? 0 : (s.targetDistanceM ?? 0)), 0);

/** The most days in a row without a run from `asOf` to the race of `p`. */
function longestRest(p: TrainingPlan, asOf: string): number {
  let row = 0;
  let most = 0;
  for (const [date, d] of [...dayMap(p)].sort(([a], [b]) => a.localeCompare(b))) {
    if (date < asOf || date >= (p.goal.date as string)) continue;
    row = metres(d) >= 100 ? 0 : row + 1;
    most = Math.max(most, row);
  }
  return most;
}

/** The dates of the weeks without `day` on which `next` has less running than `plan`. */
function shorterElsewhere(plan: TrainingPlan, next: TrainingPlan, day: string): string[] {
  const now = dayMap(next);
  return plan.weeks.flatMap((w) => {
    const days = w.days.map((d) => [planDayDate(plan, w, d), d] as const);
    if (days.some(([date]) => date === day)) return [];
    return days.filter(([date, d]) => metres(now.get(date)) < metres(d) - 1).map(([date]) => date);
  });
}

/** The biggest 7 days up to one of `lasts`, against the biggest of the last 28 days: run before `asOf`, planned after. */
function load(p: TrainingPlan, done: readonly PlanHistoryRun[], asOf: string, lasts: string[]) {
  const days = dayMap(p);
  const ran = new Map<string, number>();
  for (const r of done) ran.set(r.date, (ran.get(r.date) ?? 0) + r.distanceM);
  const seven = (last: string) =>
    Array.from({ length: 7 }, (_, k) => addDays(last, -k)).reduce(
      (t, d) => t + (d < asOf ? (ran.get(d) ?? 0) : metres(days.get(d))),
      0,
    );
  const past = Array.from({ length: 28 }, (_, k) => seven(addDays(asOf, -k - 1)));
  return Math.max(...lasts.map(seven)) / Math.max(...past);
}

const next7 = (from: string) => Array.from({ length: 7 }, (_, k) => addDays(from, k));

/** Every plan of `cases` with a long run just done, changed by each of `requests`. */
function* changed(cases: readonly Case[], requests: readonly PlanEditRequest[]) {
  for (const c of cases) {
    const plan = build(c);
    const saved = dayMap(plan);
    const longs = [...saved].filter(([, d]) => d.sessions.some((s) => s.type === 'long'));
    for (const [long] of longs.filter((_, i) => i % 3 === 1)) {
      for (const late of [0, 1]) {
        const ran = addDays(long, late);
        for (const k of [1, 2, 4]) {
          const asOf = addDays(ran, k);
          if (daysBetween(asOf, RACE) < 28) continue;
          const { runs: done, progress } = lived(plan, c.km, asOf, long, late);
          const opts = { asOf, profile: PROFILE, runs: done, currentVdot: VDOT };
          /** The rest days the plan had after the long run. */
          const rests = Array.from({ length: REPLAN_REST_AFTER_LONG_DAYS }, (_, i) =>
            addDays(ran, i + 1),
          ).filter((d) => d >= asOf && saved.has(d) && !runs(saved.get(d)));
          for (const request of requests) {
            const next = editPlan(plan, progress, request, opts).plan;
            if (!next) continue;
            const how = `${JSON.stringify(c)} long ${long} + ${late}, on ${asOf}, ${JSON.stringify(request)}`;
            yield { plan, next, progress, asOf, done, late, rests, how };
          }
        }
      }
    }
  }
}

const CASES: Case[] = [
  { km: 45, runDays: 4, longDay: 7, longer: false },
  { km: 65, runDays: 5, longDay: 7, longer: false },
  { km: 65, runDays: 5, longDay: 6, longer: true },
  { km: 90, runDays: 4, longDay: 3, longer: true },
];

describe('a rest day after a long run (#1314)', () => {
  it('stays a rest day when its run makes 7 days too heavy, and the plan can be saved', () => {
    const stays: Record<string, number> = {};
    let all = 0;
    let plans = 0;
    const tooHeavy: string[] = [];
    const moves = [-6, -3, 1, 2].map((d) => ({ kind: 'goal' as const, date: addDays(RACE, d) }));
    for (const r of changed(CASES, moves)) {
      const days = dayMap(r.next);
      all += r.rests.length;
      if (r.late) plans++;
      const ctx = {
        recentRuns: r.done.map((x) => ({ date: x.date, distanceM: Math.round(x.distanceM) })),
      };
      expect(acceptedFindings(r.next, r.progress, r.asOf, ctx, r.plan), r.how).not.toBeNull();
      const kept: string[] = [];
      // Every run that stays has one of the named reasons, and the reason is true.
      for (const day of r.rests.filter((d) => runs(days.get(d)))) {
        const rested = restOneDay(r.next, day, r.progress, r.asOf, ctx);
        const at = `${day}: ${r.how}`;
        const why = rested?.stays ?? 'none';
        stays[why] = (stays[why] ?? 0) + 1;
        kept.push(why);
        if (why === 'not-heavy') {
          expect(load(r.next, r.done, r.asOf, next7(day)), at).toBeLessThan(
            REPLAN_REST_OVER + 1e-4,
          );
        } else if (why === 'long-run') {
          expect(
            days.get(day)?.sessions.some((s) => s.type === 'long'),
            at,
          ).toBe(true);
        } else if (why === 'week-without-run') {
          expect(longestRest(rested?.plan as TrainingPlan, r.asOf), at).toBeGreaterThanOrEqual(7);
        } else {
          expect(why, at).toBe('other-week');
          expect(shorterElsewhere(r.next, rested?.plan as TrainingPlan, day), at).not.toEqual([]);
        }
      }
      // As much as the plan had already is not the change's.
      const saved = load(r.plan, r.done, r.asOf, next7(r.asOf));
      const now = load(r.next, r.done, r.asOf, next7(r.asOf));
      if (!r.late || now <= 1.2 || now <= saved + 0.02) continue;
      tooHeavy.push(r.how);
      // Only where a day has to keep its run, or where the runs lie after the 7 days.
      const has = kept.includes('other-week') || kept.includes('week-without-run');
      expect(has || kept.length === 0, `${now.toFixed(2)}: ${r.how}`).toBe(true);
    }
    expect(all).toBeGreaterThan(200);
    expect(stays['not-heavy']).toBeGreaterThan(20);
    expect(plans).toBeGreaterThan(100);
    // 45 without the rule.
    expect(tooHeavy.length, tooHeavy.join('\n')).toBeLessThanOrEqual(11);
  }, 120_000); // many plans changed and checked: about 25 s under coverage instrumentation

  it('takes nothing from another week, no long run and nothing close to the race', () => {
    const seen: Record<string, number> = {};
    for (const c of CASES) {
      const plan = build(c);
      for (const [day, d] of dayMap(plan)) {
        const asOf = addDays(day, -2);
        if (asOf < addDays(START, 28) || !runs(d)) continue;
        // Half of the plan was run, so the days ahead are heavy.
        const { runs: done, progress } = lived(plan, c.km / 2, asOf, '', 0, 0.5);
        const ctx = {
          recentRuns: done.map((x) => ({ date: x.date, distanceM: Math.round(x.distanceM) })),
        };
        const next = restOneDay(plan, day, progress, asOf, ctx);
        const at = `${JSON.stringify(c)} ${day}`;
        const why = next?.stays ?? 'rested';
        seen[why] = (seen[why] ?? 0) + 1;
        if (daysBetween(day, RACE) <= 7) expect(why, at).toBe('race-week');
        else if (d.sessions.some((s) => s.type === 'long')) expect(why, at).toBe('long-run');
        if (why !== 'rested') continue;
        expect(load(plan, done, asOf, next7(day)), at).toBeGreaterThan(REPLAN_REST_OVER);
        expect(shorterElsewhere(plan, next?.plan as TrainingPlan, day), at).toEqual([]);
      }
    }
    expect(seen.rested, JSON.stringify(seen)).toBeGreaterThan(20);
  });

  it('counts a long run done a day early once, on the day it was planned for', () => {
    let twice = 0;
    for (const c of CASES) {
      const plan = build(c);
      const saved = dayMap(plan);
      const longs = [...saved].filter(([, d]) => d.sessions.some((s) => s.type === 'long'));
      for (const [long] of longs) {
        if (long < addDays(START, 28) || daysBetween(long, RACE) < 28) continue;
        const { runs: done, progress } = lived(plan, c.km, long, long, -1);
        const ctx = {
          recentRuns: done.map((x) => ({ date: x.date, distanceM: Math.round(x.distanceM) })),
        };
        // The plan as it is still ahead: the long run of today is done.
        const ahead: TrainingPlan = {
          ...plan,
          weeks: plan.weeks.map((w) => ({
            ...w,
            days: w.days.map((d) =>
              planDayDate(plan, w, d) === long ? { ...d, sessions: [] } : d,
            ),
          })),
        };
        for (const day of next7(addDays(long, 1))) {
          const d = saved.get(day);
          if (!runs(d) || d?.sessions.some((s) => s.type === 'long')) continue;
          const once = load(ahead, done, long, next7(day));
          if (once > REPLAN_REST_OVER - 1e-3) continue;
          const next = restOneDay(plan, day, progress, long, ctx);
          expect(next?.stays, `${JSON.stringify(c)} long ${long}, ${day}`).toBe('not-heavy');
          if (load(plan, done, long, next7(day)) > REPLAN_REST_OVER) twice++;
        }
      }
    }
    // Days that are too heavy only when the long run counts on both days.
    expect(twice).toBeGreaterThan(5);
  });

  it('may become a run when the runner chose other days', () => {
    let taken = 0;
    const requests: PlanEditRequest[] = [
      { kind: 'days', runDaysPerWeek: 6 },
      { kind: 'days', longRunDay: 1 },
    ];
    for (const r of changed(CASES.slice(0, 2), requests)) {
      const days = dayMap(r.next);
      taken += r.rests.filter((d) => runs(days.get(d))).length;
    }
    expect(taken).toBeGreaterThan(20);
  });
});
