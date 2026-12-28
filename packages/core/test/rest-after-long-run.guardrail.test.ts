/**
 * Guardrail test (#1314, AGENTS.md rule 2): when the race moves, the rebuilt weeks lie on other days, and
 * a rest day the plan had in the 7 days after a long run could become a run. It stays a rest day, its
 * running goes nowhere else, and the plan can be saved. Not when the runner chose other days.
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
      taken += r.rests.filter((d) => runs(days.get(d))).length;
      const ctx = {
        recentRuns: r.done.map((x) => ({
          date: x.date,
          distanceM: Math.round(x.distanceM),
        })),
      };
      expect(acceptedFindings(r.next, r.progress, r.asOf, ctx, r.plan), r.how).not.toBeNull();
    }
    expect(all).toBeGreaterThan(200);
    // A day keeps its run only where the week without it breaks a limit.
    expect(taken / all).toBeLessThan(0.03);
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
