/**
 * Guardrail test (#1323, AGENTS.md rule 2): a rebuilt plan without findings that is much heavier than what was run lately
 * is cut in its first days, or gives way to a lighter one.
 */
import type { PlanProgress, TrainingPlan } from '@stride/schemas';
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
  REPLAN_HEAVY_OVER,
  TRIMMED_NOTE,
  validateDanielsTaper,
} from '../src/coach/index';
import { addDays } from '../src/science/index';
import { history, PROFILE, START } from './disruptions.fixtures';

interface Case {
  km: number;
  weeks: number;
  vdot: number;
  distance: '10k' | 'half' | 'marathon';
  runDays: number;
  longDay: number;
  asOf: string;
  /** The days the race moves. */
  by: number;
  /** One run in this many was done. */
  oneIn: number;
  /** The last long run was done a day late. */
  longLate?: true;
  /** Half of every run was done. */
  half?: true;
  /** Time off planned before the move: days from asOf to its first day, and its length. */
  off?: [number, number];
  /** A check-in holds this many days from asOf. */
  held?: number;
  /** A 10 km tune-up race planned before the move, this many days after asOf. It moves by `by`, not the goal. */
  tuneUp?: number;
}

/** Every second run missed: the clean rebuild held 1.44 times the most run in 7 days. */
const MISSED: Case = {
  km: 60,
  weeks: 14,
  vdot: 55,
  distance: 'half',
  runDays: 5,
  longDay: 7,
  asOf: '2026-04-17',
  by: 2,
  oneIn: 2,
};
/** All runs done: the clean rebuild held 1.29 times as much, and the lighter one 0.75. */
const DONE: Case = {
  km: 65,
  weeks: 14,
  vdot: 55,
  distance: 'marathon',
  runDays: 4,
  longDay: 3,
  asOf: '2026-04-27',
  by: 3,
  oneIn: 1,
};
/** The rest of this week as saved with the rebuilt week right behind it: four runs in 7 days, 1.27 times as much. */
const THREE_DAYS: Case = {
  km: 45,
  weeks: 18,
  vdot: 48,
  distance: 'half',
  runDays: 3,
  longDay: 7,
  asOf: '2026-05-08',
  by: 3,
  oneIn: 1,
};
/** With these first days cut, the taper would no longer step down from them: the lighter rebuild is taken. */
const BEFORE_TAPER: Case = {
  km: 45,
  weeks: 14,
  vdot: 48,
  distance: 'half',
  runDays: 5,
  longDay: 7,
  asOf: '2026-05-11',
  by: -3,
  oneIn: 2,
};

type Runner = [
  km: number,
  weeks: number,
  runDays: number,
  longDay: number,
  vdot: number,
  distance: Case['distance'],
];
const at = (runner: Runner, asOf: string, by: number, more: Partial<Case> = {}): Case => {
  const [km, weeks, runDays, longDay, vdot, distance] = runner;
  return { km, weeks, runDays, longDay, vdot, distance, asOf, by, oneIn: 1, ...more };
};

/** The plan as it will be saved is over the limit only because of what comes after the rebuild, or no longer over it. */
const AS_SAVED: { why: string; c: Case; cut: boolean }[] = [
  {
    why: 'time off, still too much',
    c: at([45, 18, 4, 3, 55, 'half'], '2026-04-24', 3, { off: [4, 3] }),
    cut: true,
  },
  {
    why: 'time off that makes it light enough',
    c: at([105, 18, 5, 3, 55, '10k'], '2026-06-11', -1, { oneIn: 2, off: [7, 5] }),
    cut: false,
  },
  {
    why: 'held days, still too much',
    c: at([105, 18, 4, 7, 55, '10k'], '2026-06-20', 3, { oneIn: 2, held: 5 }),
    cut: true,
  },
  {
    why: 'held days that make it light enough',
    c: at([90, 16, 4, 3, 40, '10k'], '2026-05-26', -2, { held: 7, longLate: true }),
    cut: false,
  },
  {
    why: 'a run put back on a day close to the race',
    c: at([60, 16, 3, 7, 48, 'half'], '2026-06-09', 1, { half: true }),
    cut: true,
  },
  {
    why: 'a run put back on a day',
    c: at([65, 14, 6, 6, 48, 'half'], '2026-04-30', 3, { oneIn: 2 }),
    cut: true,
  },
];

/** Easy running ahead was left longer than a long run that the cut had shortened. */
const LONG_RUN: Case[] = [
  at([105, 16, 4, 7, 55, '10k'], '2026-05-02', -1, { oneIn: 2 }),
  at([45, 18, 4, 7, 40, 'half'], '2026-05-30', 5, { oneIn: 2 }),
  at([65, 14, 4, 7, 48, 'marathon'], '2026-04-17', -3),
];

/**
 * The cut was refused, so nothing held these days back (1.46 and 1.31 times): a limit had no room for the long run as
 * the longest of its week, or left a run just under 30 minutes.
 */
const REFUSED: Case[] = [
  at([90, 14, 4, 7, 48, 'marathon'], '2026-04-05', -3, { longLate: true }),
  at([45, 14, 6, 7, 48, 'half'], '2026-05-10', -1, { oneIn: 2 }),
];

/** The first days are cut when the tune-up race moves. */
const TUNE_UP: Case = at([75, 14, 6, 6, 40, 'half'], '2026-05-09', -2, { oneIn: 2, tuneUp: 22 });

function moved(c: Case) {
  const { km, weeks, vdot, distance, runDays, longDay, asOf, by, oneIn, longLate, half } = c;
  const RACE = addDays(START, weeks * 7 - 1);
  const VDOT = { vdot, source: 'race' as const };
  const inputs = danielsPlanInputs({
    profile: PROFILE,
    runs: history(km),
    asOf: addDays(START, -1),
    currentVdot: VDOT,
  });
  const built = buildAthletePlan(inputs, {
    goal: {
      distance,
      name: distance,
      date: RACE,
      preferences: { units: 'km', runDaysPerWeek: runDays, longRunDay: longDay },
    },
    startDate: START,
    weeks,
    asOf: START,
    planId: 'p',
  }).result.plan;
  const runs: PlanHistoryRun[] = history(km);
  const entries: PlanProgress['entries'] = [];
  const planned = planSessions(built).filter(
    (s) => s.date < asOf && (s.session.targetDistanceM ?? 0) > 0,
  );
  const lastLong = planned
    .filter((s) => s.session.type === 'long' && s.date < addDays(asOf, -1))
    .at(-1);
  for (const [i, s] of planned.entries()) {
    const at = { key: s.key, date: s.date, index: s.index, source: 'matcher' as const };
    if (i % oneIn !== 0) {
      entries.push({ ...at, status: 'missed' });
      continue;
    }
    const distanceM = (s.session.targetDistanceM as number) * (half ? 0.5 : 1);
    const date = longLate && s === lastLong ? addDays(s.date, 1) : s.date;
    runs.push({ date, distanceM, sportType: 'run' });
    entries.push({
      ...at,
      status: half ? 'partial' : 'completed',
      activityId: s.key,
      actualDistanceM: Math.round(distanceM),
    });
  }
  const progress: PlanProgress = { planId: 'p', updatedAt: asOf, entries, overrides: [] };
  const opts = { asOf, profile: PROFILE, runs, currentVdot: VDOT };
  const first = (request: PlanEditRequest) =>
    editPlan(built, progress, request, opts).plan as TrainingPlan;
  const tuneUp = addDays(asOf, c.tuneUp ?? 0);
  let plan = built;
  if (c.off) {
    const from = addDays(asOf, c.off[0]);
    plan = first({ kind: 'time_off', from, to: addDays(from, c.off[1] - 1) });
  }
  if (c.tuneUp) plan = first({ kind: 'add_tune_up', date: tuneUp, distanceM: 10_000 });
  const request: PlanEditRequest = c.tuneUp
    ? { kind: 'move_tune_up', from: tuneUp, to: addDays(tuneUp, by) }
    : { kind: 'goal', date: addDays(RACE, by) };
  const held = c.held ? [{ from: asOf, to: addDays(asOf, c.held - 1), stop: false }] : undefined;
  const edit = editPlan(plan, progress, request, { ...opts, ...(held ? { held } : {}) });
  return { plan, next: edit.plan as TrainingPlan, edit, runs, progress };
}

/** The most of any 7 days ending in the 14 days from the move, against the most run in any 7 of the 28 days before. */
function share({ next, runs }: ReturnType<typeof moved>, asOf: string): number {
  const ran = new Map<string, number>();
  for (const r of runs) ran.set(r.date, (ran.get(r.date) ?? 0) + r.distanceM);
  const days = new Map(
    next.weeks.flatMap((w) => w.days.map((d) => [planDayDate(next, w, d), d.sessions] as const)),
  );
  const metres = (date: string) =>
    date < asOf
      ? (ran.get(date) ?? 0)
      : (days.get(date) ?? []).reduce((t, s) => t + (s.targetDistanceM ?? 0), 0);
  const seven = (end: string) =>
    Array.from({ length: 7 }, (_, k) => metres(addDays(end, -k))).reduce((a, b) => a + b, 0);
  const most = (n: number, end: (k: number) => string) =>
    Math.max(...Array.from({ length: n }, (_, k) => seven(end(k))));
  return most(14, (k) => addDays(asOf, k)) / most(28, (k) => addDays(asOf, -k - 1));
}

/** The weeks whose long run ahead has an easy run ahead that is longer. */
function longerThanLong(p: TrainingPlan, { asOf }: Case): number[] {
  return p.weeks.flatMap((w) => {
    const ahead = w.days.filter((d) => planDayDate(p, w, d) >= asOf);
    const secs = (types: string[]) =>
      ahead
        .flatMap((d) => d.sessions)
        .filter((s) => types.includes(s.type))
        .reduce((most, s) => Math.max(most, s.targetDurationSec ?? 0), 0);
    const long = secs(['long']);
    return long > 0 && secs(['easy', 'recovery']) > long + 10 ? [w.weekNumber] : [];
  });
}

describe('a rebuilt plan far over what was run (#1323)', () => {
  it.each([
    [MISSED, 0.7],
    [DONE, 1],
    [THREE_DAYS, 1],
  ])('holds at most 1.2 times as much in its first 14 days: $km km', (c, atLeast) => {
    const m = moved(c);
    const now = share(m, c.asOf);
    expect(now).toBeLessThanOrEqual(REPLAN_HEAVY_OVER + 0.005);
    // Not an almost empty plan either, and it can be saved.
    expect(now).toBeGreaterThan(atLeast);
    const recentRuns = m.runs.map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) }));
    const { next, progress, plan } = m;
    expect(acceptedFindings(next, progress, c.asOf, { recentRuns }, plan)).not.toBeNull();
    // A run is dropped before it gets shorter than 30 minutes (rounded).
    const ahead = planSessions(next).filter(
      (s) =>
        s.date >= c.asOf && s.date < addDays(c.asOf, 14) && (s.session.targetDistanceM ?? 0) > 0,
    );
    for (const s of ahead) expect(s.session.targetDurationSec).toBeGreaterThanOrEqual(1790);
  });

  it('tells the runner which days were held back', () => {
    const { edit } = moved(DONE);
    expect(edit.untrimmed).toBeDefined();
    expect(edit.notes).toContain(TRIMMED_NOTE);
    const held = edit.changes.filter(
      (c) => c.reason === 'Held close to what you have been running.',
    );
    expect(held.length).toBeGreaterThan(0);
    for (const c of held) expect(c.date < addDays(DONE.asOf, 14)).toBe(true);
  });

  it.each(AS_SAVED)('judges the plan as it will be saved: $why', ({ c, cut }) => {
    const m = moved(c);
    expect(share(m, c.asOf)).toBeLessThanOrEqual(REPLAN_HEAVY_OVER + 0.005);
    expect(m.edit.untrimmed !== undefined).toBe(cut);
    expect(m.edit.notes.includes(TRIMMED_NOTE)).toBe(cut);
  });

  it.each(LONG_RUN)('keeps the long run the longest of its week: $km km', (c) => {
    const { edit, next } = moved(c);
    expect(edit.untrimmed).toBeDefined();
    const was = longerThanLong(edit.untrimmed as TrainingPlan, c);
    expect(longerThanLong(next, c).filter((n) => !was.includes(n))).toEqual([]);
  });

  it.each(REFUSED)(
    'holds at most 1.2 times as much where a run cannot keep its place or its 30 minutes: $km km',
    (c) => {
      const m = moved(c);
      expect(m.edit.untrimmed).toBeDefined();
      expect(share(m, c.asOf)).toBeLessThanOrEqual(REPLAN_HEAVY_OVER + 0.005);
    },
  );

  it('tells the runner about the days held back when a tune-up race moves', () => {
    const { edit } = moved(TUNE_UP);
    expect(edit.untrimmed).toBeDefined();
    expect(edit.notes).toContain(TRIMMED_NOTE);
    const why = edit.changes.map((c) => c.reason);
    expect(why).toContain('Held close to what you have been running.');
  });

  it('never leaves a taper that does not step down', () => {
    const m = moved(BEFORE_TAPER);
    expect(validateDanielsTaper(m.next)).toEqual([]);
    expect(m.edit.untrimmed).toBeUndefined();
    expect(share(m, BEFORE_TAPER.asOf)).toBeLessThanOrEqual(REPLAN_HEAVY_OVER);
  });

  it('gives no day more running, load or hard work than the rebuild without the cut', () => {
    // The 60 km runner's plan is the lighter rebuild, which is not cut.
    for (const c of [DONE, THREE_DAYS, ...REFUSED]) {
      const { edit, next } = moved(c);
      expect(edit.untrimmed, `${c.km} km`).toBeDefined();
      const was = new Map(
        planSessions(edit.untrimmed as TrainingPlan).map((s) => [s.key, s.session]),
      );
      for (const { key, date, session } of planSessions(next)) {
        if (date < c.asOf) continue;
        const old = was.get(key);
        const at = `${c.km} km, ${key}`;
        expect(session.targetDistanceM ?? 0, at).toBeLessThanOrEqual(
          (old?.targetDistanceM ?? 0) + 100,
        );
        expect(session.targetTss ?? 0, at).toBeLessThanOrEqual((old?.targetTss ?? 0) + 1);
      }
    }
  });
});
