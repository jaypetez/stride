/**
 * Guardrail test (#1314, AGENTS.md rule 2): when the race moves, the rebuilt weeks lie on other days, and
 * a rest day the plan had in the 7 days after a long run could become a run. It stays a rest day, its
 * running goes nowhere else, and the plan can be saved. Not when the runner chose other days, and not when
 * it would leave a week without a run or cost more than the run of that day.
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

/** `plan` run up to `asOf`, with its long run of `long` done `late` days after its day. */
function lived(plan: TrainingPlan, km: number, asOf: string, long: string, late: number) {
  const runs: PlanHistoryRun[] = history(km);
  const entries: PlanProgressEntry[] = [];
  for (const s of planSessions(plan)) {
    const distanceM = s.session.targetDistanceM ?? 0;
    if (s.date >= asOf || distanceM <= 0) continue;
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

/** The dates on which `next` has less running than `plan`, but for `day`: in its own week and in the others. */
function shorter(plan: TrainingPlan, next: TrainingPlan, day: string) {
  const now = dayMap(next);
  const own: PlanDay[] = [];
  const others: PlanDay[] = [];
  for (const w of plan.weeks) {
    const dates = w.days.map((d) => planDayDate(plan, w, d));
    w.days.forEach((d, i) => {
      const date = dates[i] as string;
      if (date === day || metres(now.get(date)) >= metres(d) - 1) return;
      (dates.includes(day) ? own : others).push(d);
    });
  }
  return { own, others };
}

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
            yield { plan, next, progress, asOf, done, rests, how };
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
  it('stays a rest day when the race moves, and the plan can be saved', () => {
    let all = 0;
    let taken = 0;
    const moves = [-6, -3, 1, 2].map((d) => ({ kind: 'goal' as const, date: addDays(RACE, d) }));
    for (const r of changed(CASES, moves)) {
      const days = dayMap(r.next);
      all += r.rests.length;
      const ctx = {
        recentRuns: r.done.map((x) => ({
          date: x.date,
          distanceM: Math.round(x.distanceM),
        })),
      };
      expect(acceptedFindings(r.next, r.progress, r.asOf, ctx, r.plan), r.how).not.toBeNull();
      // A day keeps its run for two reasons only.
      for (const day of r.rests.filter((d) => runs(days.get(d)))) {
        const rested = restOneDay(r.next, day, r.progress, r.asOf, ctx);
        const at = `${day}: ${r.how}`;
        if (rested?.stays === 'week-without-run') {
          expect(longestRest(rested.plan, r.asOf), at).toBeGreaterThanOrEqual(7);
        } else {
          expect(rested?.stays, at).toBe('other-runs');
          const less = shorter(r.next, rested?.plan as TrainingPlan, day);
          expect(less.others.length + less.own.length, at).toBeGreaterThan(0);
        }
        taken++;
      }
    }
    expect(all).toBeGreaterThan(200);
    expect(taken).toBeLessThan(all / 2);
  });

  it('costs its own run and the shares of its week, never another week or an easy run', () => {
    let rested = 0;
    for (const c of CASES) {
      const plan = build(c);
      for (const [day, d] of dayMap(plan)) {
        const asOf = addDays(day, -2);
        if (asOf < START || daysBetween(day, RACE) < 28 || !runs(d)) continue;
        const { runs: done, progress } = lived(plan, c.km, asOf, '', 0);
        const ctx = { recentRuns: done.map((x) => ({ ...x, distanceM: Math.round(x.distanceM) })) };
        const next = restOneDay(plan, day, progress, asOf, ctx);
        if (!next || next.stays) continue;
        const less = shorter(plan, next.plan, day);
        const at = `${JSON.stringify(c)} ${day}`;
        expect(less.others, at).toEqual([]);
        expect(
          less.own.flatMap((x) => x.sessions).filter((s) => s.type === 'easy'),
          at,
        ).toEqual([]);
        rested++;
      }
    }
    expect(rested).toBeGreaterThan(20);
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
