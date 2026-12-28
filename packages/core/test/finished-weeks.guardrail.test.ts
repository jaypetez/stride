/**
 * Guardrail test (AGENTS.md rule 2). Weeks that are over count as they are: a repair never cuts them first, so they do
 * not pull the weeks ahead down (#1306, #1315). No limit on the real runs gets looser. An easy run takes no more than
 * 150 min from a capped long run (#1319).
 * Twin: FinishedWeeksTest.kt.
 */
import type { PlanDay, PlanProgress, PlanWeek, RaceGoal, TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  acceptedFindings,
  buildAthletePlan,
  danielsPlanInputs,
  editPlan,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
  repairPlan,
} from '../src/coach/index';
import { addDays, daysBetween } from '../src/science/index';
import { history, PROFILE, START } from './disruptions.fixtures';

interface Case {
  km: number;
  runDays: number;
  longDay: number;
  vdot: number;
  /** The day the race moves, by this many days. */
  asOf: string;
  move: number;
  /** A long run done a day late. */
  late?: string;
}

const WEEKS = 16;
const RACE = addDays(START, WEEKS * 7 - 1);

/** The three plans of #1315. The rebuilt 7 weeks held 37, 34 and 41% of the saved ones. */
const LIGHT: Case[] = [
  { km: 35, runDays: 4, longDay: 7, vdot: 50, asOf: '2026-03-17', move: -3, late: '2026-03-15' },
  { km: 35, runDays: 4, longDay: 7, vdot: 50, asOf: '2026-04-07', move: -3 },
  { km: 90, runDays: 5, longDay: 7, vdot: 50, asOf: '2026-03-20', move: 2, late: '2026-03-15' },
];
/** The plan of #1319. */
const LONG_EASY: Case = {
  km: 105,
  runDays: 4,
  longDay: 3,
  vdot: 52,
  asOf: '2026-06-01',
  move: -1,
};

function build({ km, runDays, longDay, vdot }: Case, extraLongRuns = false): TrainingPlan {
  const inputs = danielsPlanInputs({
    profile: PROFILE,
    runs: history(km),
    asOf: addDays(START, -1),
    currentVdot: { vdot, source: 'race' },
  });
  const goal: RaceGoal = {
    distance: 'marathon',
    name: 'marathon',
    date: RACE,
    preferences: {
      units: 'km',
      runDaysPerWeek: runDays,
      longRunDay: longDay,
      ...(extraLongRuns ? { extraLongRuns } : {}),
    },
  };
  const params = { goal, startDate: START, weeks: WEEKS, asOf: START, planId: 'p' };
  return buildAthletePlan(inputs, params).result.plan;
}

/** `plan` with its race moved. Of the last `missed` weeks only the share `f` was run. */
function moved(c: Case, plan: TrainingPlan, missed = 0, f = 1) {
  const from = addDays(c.asOf, -7 * missed);
  const runs: PlanHistoryRun[] = history(c.km);
  const entries: PlanProgress['entries'] = [];
  for (const s of planSessions(plan)) {
    const date = s.date === c.late ? addDays(s.date, 1) : s.date;
    const distanceM = (s.session.targetDistanceM ?? 0) * (date >= from ? f : 1);
    if (s.date >= c.asOf || distanceM <= 0) continue;
    runs.push({ date, distanceM, sportType: 'run' });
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
  const progress: PlanProgress = { planId: 'p', updatedAt: c.asOf, entries, overrides: [] };
  const next = editPlan(
    plan,
    progress,
    { kind: 'goal', date: addDays(RACE, c.move) },
    { asOf: c.asOf, profile: PROFILE, runs, currentVdot: { vdot: c.vdot, source: 'race' } },
  ).plan as TrainingPlan;
  return { next, runs, progress };
}

const byDate = (p: TrainingPlan): Map<string, PlanDay> =>
  new Map(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d] as const)));
const metres = (d: PlanDay | undefined) =>
  (d?.sessions ?? []).reduce((t, s) => t + (s.type === 'race' ? 0 : (s.targetDistanceM ?? 0)), 0);
const nextDays = (asOf: string, n: number) => Array.from({ length: n }, (_, k) => addDays(asOf, k));
const sevenWeeks = (p: TrainingPlan, asOf: string) => {
  const days = byDate(p);
  return nextDays(asOf, 49).reduce((t, d) => t + metres(days.get(d)), 0);
};

/** The 7 days of the first 4 weeks that hold more than the runs really done allow, and the most those allow now. */
function overRealRuns(next: TrainingPlan, runs: readonly PlanHistoryRun[], asOf: string) {
  const ran = new Map<string, number>();
  for (const r of runs) ran.set(r.date, (ran.get(r.date) ?? 0) + r.distanceM);
  const days = byDate(next);
  const seven = (end: string) =>
    Array.from({ length: 7 }, (_, k) => addDays(end, -k)).reduce(
      (t, d) => t + (d < asOf ? (ran.get(d) ?? 0) : metres(days.get(d))),
      0,
    );
  const most = (n: number) =>
    Math.max(...Array.from({ length: n }, (_, k) => seven(addDays(asOf, -k - 1))));
  const before = most(42);
  const recent = most(8);
  // After a break only the last 14 days count, and never more than before it.
  const cap =
    recent < 0.75 * before
      ? Math.min(Math.max(1.3 * recent, 20_000), before)
      : Math.max(1.3 * before, 20_000);
  const limit = (end: string) =>
    cap * 1.3 ** Math.max(0, Math.floor((daysBetween(asOf, end) - 14) / 7) + 1);
  return { cap, over: nextDays(asOf, 28).filter((d) => seven(d) > limit(d) + 100) };
}

describe('weeks that are over in a changed plan (#1306, #1315)', () => {
  it.each(LIGHT)('do not pull the weeks ahead down: $km km, $asOf', (c) => {
    const plan = build(c);
    const { next, runs, progress } = moved(c, plan);
    expect(sevenWeeks(next, c.asOf) / sevenWeeks(plan, c.asOf)).toBeGreaterThan(0.85);
    expect(overRealRuns(next, runs, c.asOf).over).toEqual([]);
    const recentRuns = runs.map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) }));
    expect(acceptedFindings(next, progress, c.asOf, { recentRuns }, plan)).not.toBeNull();
    // What is over stays as it was.
    const [was, now] = [byDate(plan), byDate(next)];
    for (const [date, d] of was) {
      if (date < c.asOf) expect(now.get(date)?.sessions, date).toEqual(d.sessions);
    }
  });

  it('are not changed by a repair, nor counted as less than they are', () => {
    const plan = build(LIGHT[0] as Case);
    const times = (w: PlanWeek, f: number, only: (type: string) => boolean): PlanWeek => {
      const days = w.days.map((d) => ({
        ...d,
        sessions: d.sessions.map((s) =>
          only(s.type)
            ? {
                ...s,
                targetDistanceM: (s.targetDistanceM ?? 0) * f,
                targetDurationSec: (s.targetDurationSec ?? 0) * f,
                targetTss: (s.targetTss ?? 0) * f,
              }
            : s,
        ),
      }));
      const targetTss = days.flatMap((d) => d.sessions).reduce((t, s) => t + (s.targetTss ?? 0), 0);
      return { ...w, days, targetTss };
    };
    // A long run done in week 2 that was far over its share, and a week 3, ahead, that jumps.
    const weeks = plan.weeks.map((w) =>
      w.weekNumber === 2
        ? times(w, 2, (t) => t === 'long')
        : w.weekNumber === 3
          ? times(w, 1.8, () => true)
          : w,
    );
    const bent = { ...plan, weeks };
    const tss = (p: TrainingPlan, n: number) =>
      (p.weeks.find((w) => w.weekNumber === n) as PlanWeek).days
        .flatMap((d) => d.sessions)
        .reduce((t, s) => t + (s.targetTss ?? 0), 0);
    const over = (p: TrainingPlan) => p.weeks.filter((w) => w.weekNumber < 3);
    const most = tss(bent, 2) * 1.35;
    expect(tss(bent, 3)).toBeGreaterThan(most);

    const repaired = repairPlan(bent, {}, (w) => w.weekNumber >= 3).plan;
    expect(over(repaired)).toEqual(over(bent));
    expect(tss(repaired, 3)).toBeLessThanOrEqual(most + 1);
    expect(tss(repaired, 3)).toBeGreaterThan(most * 0.8);
    // Without the days that are over the repair may cut week 2.
    expect(over(repairPlan(bent).plan)).not.toEqual(over(bent));
  });

  it.each([
    [1, 0],
    [2, 0],
    [3, 0.5],
  ])('bring no load back that was not run: of the last %i weeks a share of %d', (missed, f) => {
    for (const c of LIGHT) {
      const plan = build(c);
      const all = moved(c, plan);
      const less = moved(c, plan, missed, f);
      const label = `${c.km} km on ${c.asOf}`;
      const limits = overRealRuns(less.next, less.runs, c.asOf);
      expect(limits.over, label).toEqual([]);
      expect(limits.cap, label).toBeLessThanOrEqual(
        overRealRuns(all.next, all.runs, c.asOf).cap + 1,
      );
      expect(sevenWeeks(less.next, c.asOf), label).toBeLessThan(sevenWeeks(all.next, c.asOf));
    }
  });
});

describe('an easy run beside a capped long run (#1319)', () => {
  const tooLong = (p: TrainingPlan, from: string) =>
    planSessions(p)
      .filter((s) => s.date >= from && !['long', 'race', 'rest'].includes(s.session.type))
      .filter((s) => (s.session.targetDurationSec ?? 0) > 150 * 60)
      .map((s) => `${s.date} ${s.session.type} ${s.session.targetDurationSec} s`);

  it.each([false, true])('stays within 150 min in a rebuilt plan, longer long runs: %s', (more) => {
    const plan = build(LONG_EASY, more);
    expect(tooLong(moved(LONG_EASY, plan).next, LONG_EASY.asOf)).toEqual([]);
  });

  it('stays within 150 min in a new plan', () => {
    // Slow runners with few days had one of 155 min.
    for (const longDay of [3, 7]) {
      const plan = build({ ...LONG_EASY, km: 60, runDays: 3, vdot: 35, longDay });
      expect(tooLong(plan, START), `long run on day ${longDay}`).toEqual([]);
    }
  });
});
