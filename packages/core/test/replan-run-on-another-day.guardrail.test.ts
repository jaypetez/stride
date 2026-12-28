/**
 * Guardrail test for the days around a re-plan (#1219, AGENTS.md rule 2): a run done a
 * day early or late counts once, on the day it was run. It used to count on its planned
 * day too, which raised the most the next days may hold above 1.3 times what was run.
 * Twin: RunOnAnotherDayTest.kt.
 */
import type { PlanProgress, PlanProgressEntry, TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildAthletePlan,
  danielsPlanInputs,
  editPlan,
  metresRunByDay,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
} from '../src/coach/index';
import { addDays } from '../src/science/index';
import { buildPlan, history, PROFILE, START } from './disruptions.fixtures';

const RAN = { index: 0, status: 'completed', source: 'matcher' } as const;
const progressOf = (entries: PlanProgressEntry[]): PlanProgress => ({
  planId: 'p',
  updatedAt: START,
  entries,
  overrides: [],
});

describe('what was run on each day', () => {
  const plan = buildPlan({ distance: 'marathon', name: 'marathon' }, 16, 65, 48) as TrainingPlan;
  const [first, second] = planSessions(plan).filter((s) => (s.session.targetDistanceM ?? 0) > 0);
  if (!first || !second) throw new Error('no runs');
  const done = (s: typeof first, actualDistanceM?: number): PlanProgressEntry => ({
    ...RAN,
    key: s.key,
    date: s.date,
    ...(actualDistanceM === undefined ? {} : { activityId: s.key, actualDistanceM }),
  });
  const total = (m: Map<string, number>) => [...m.values()].reduce((a, x) => a + x, 0);

  it.each([-1, 0, 1])('a run %i days from its day counts once, on the day it was run', (shift) => {
    const ran = addDays(first.date, shift);
    const r = metresRunByDay(plan, progressOf([done(first, 12_000)]), [
      { date: ran, distanceM: 12_000 },
    ]);
    expect([...r.byDay]).toEqual([[ran, 12_000]]);
    expect([...r.doneElsewhere]).toEqual(shift === 0 ? [] : [[first.key, ran]]);
  });

  it('a session whose run is not known counts as saved, one marked by hand as planned', () => {
    const saved = metresRunByDay(plan, progressOf([done(first, 12_000)]), []);
    expect([...saved.byDay]).toEqual([[first.date, 12_000]]);
    const byHand = metresRunByDay(plan, progressOf([done(first)]), []);
    expect([...byHand.byDay]).toEqual([[first.date, first.session.targetDistanceM]]);
    // A run of another size the day after is another run.
    const other = metresRunByDay(plan, progressOf([done(first, 12_000)]), [
      { date: addDays(first.date, 1), distanceM: 5000 },
    ]);
    expect(total(other.byDay)).toBe(17_000);
  });

  it('one run never stands for two sessions', () => {
    // Its own day comes first: the other session lost its run.
    const near = { ...second, date: addDays(first.date, 1), key: `${addDays(first.date, 1)}.0` };
    const moved: TrainingPlan = {
      ...plan,
      weeks: plan.weeks.map((w) => ({
        ...w,
        days: w.days.map((d) =>
          planDayDate(plan, w, d) === near.date ? { ...d, sessions: [near.session] } : d,
        ),
      })),
    };
    const r = metresRunByDay(moved, progressOf([done(first, 12_000), done(near, 12_000)]), [
      { date: near.date, distanceM: 12_000 },
    ]);
    expect(r.byDay.get(first.date)).toBe(12_000);
    expect(r.byDay.get(near.date)).toBe(12_000);
    expect(r.doneElsewhere.size).toBe(0);
  });
});

/** Marathon plans whose race moves days after a long run done a day late, all found over the limit by a simulation. */
const CASES = [
  {
    km: 65,
    weeks: 16,
    shift: 0,
    runDays: 5,
    longDay: 6,
    vdot: 48,
    share: 1,
    asOf: '2026-04-23',
    race: '2026-06-15',
  },
  {
    km: 75,
    weeks: 20,
    shift: 6,
    runDays: 4,
    longDay: 6,
    vdot: 58,
    share: 0.95,
    asOf: '2026-06-16',
    race: '2026-07-15',
  },
  {
    km: 75,
    weeks: 18,
    shift: 6,
    runDays: 4,
    longDay: 3,
    vdot: 48,
    share: 0.85,
    asOf: '2026-03-29',
    race: '2026-07-12',
  },
];

describe('a race moved after a long run done a day late', () => {
  it.each(CASES)('$km km a week, $asOf: no 7 days pass 1.3 times what was run', (c) => {
    const start = addDays(START, c.shift);
    const before = history(c.km).map((r) => ({ ...r, date: addDays(r.date, c.shift) }));
    const currentVdot = { vdot: c.vdot, source: 'race' as const };
    const inputs = danielsPlanInputs({
      profile: PROFILE,
      runs: before,
      asOf: addDays(start, -1),
      currentVdot,
    });
    const plan = buildAthletePlan(inputs, {
      goal: {
        distance: 'marathon',
        name: 'm',
        date: addDays(start, c.weeks * 7 - 1),
        preferences: {
          units: 'km',
          runDaysPerWeek: c.runDays,
          longRunDay: c.longDay,
          extraLongRuns: true,
        },
      },
      startDate: start,
      weeks: c.weeks,
      asOf: start,
      planId: 'p',
    }).result.plan;

    const runs: PlanHistoryRun[] = [...before];
    const entries: PlanProgressEntry[] = [];
    let late = 0;
    for (const s of planSessions(plan)) {
      const planned = s.session.targetDistanceM ?? 0;
      if (s.date >= c.asOf || planned <= 0) continue;
      const long = s.session.type === 'long';
      const distanceM = planned * (long ? Math.max(c.share, 0.97) : c.share);
      const off = long && planned > 24_000 && addDays(s.date, 1) < c.asOf ? 1 : 0;
      late += off;
      runs.push({ date: addDays(s.date, off), distanceM, sportType: 'run' });
      entries.push({
        ...RAN,
        key: s.key,
        date: s.date,
        index: s.index,
        activityId: s.key,
        actualDistanceM: Math.round(distanceM),
      });
    }
    expect(late).toBeGreaterThan(0);
    const next = editPlan(
      plan,
      progressOf(entries),
      { kind: 'goal', date: c.race },
      { asOf: c.asOf, profile: PROFILE, runs, currentVdot },
    ).plan;
    if (!next) throw new Error('no plan');

    // Counted here from the runs alone.
    const planned = (p: TrainingPlan) =>
      new Map(
        p.weeks.flatMap((w) =>
          w.days.map((d) => [
            planDayDate(p, w, d),
            d.sessions.reduce((a, s) => a + (s.type === 'race' ? 0 : (s.targetDistanceM ?? 0)), 0),
          ]),
        ),
      );
    const seven = (days: Map<string, number>, end: string) =>
      [0, 1, 2, 3, 4, 5, 6].reduce((a, k) => {
        const date = addDays(end, -k);
        const ran = runs.reduce((t, r) => t + (r.date === date ? r.distanceM : 0), 0);
        return a + (date < c.asOf ? ran : (days.get(date) ?? 0));
      }, 0);
    const most = (days: number) =>
      Math.max(
        ...Array.from({ length: days }, (_, k) => seven(new Map(), addDays(c.asOf, -k - 1))),
      );
    const lately = most(8);
    // After a break, no more than was run before it.
    const limit = lately < 0.75 * most(42) ? Math.min(1.3 * lately, most(42)) : 1.3 * most(42);
    const [now, saved] = [planned(next), planned(plan)];
    for (let k = 0; k < 14; k++) {
      const end = addDays(c.asOf, k);
      expect(seven(now, end), end).toBeLessThanOrEqual(Math.max(limit, seven(saved, end)) + 200);
    }
  });
});
