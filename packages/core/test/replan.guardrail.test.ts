/**
 * Guardrail test for PLAN-031 (AGENTS.md rule 2): every plan `replan` can
 * produce passes `validatePlan` against the athlete's real runs, and the
 * history it was given survives byte for byte.
 *
 * A property grid: distance (5k, 10k, half, marathon, custom 50k, a build
 * block) x weeks x weekly km x VDOT x a random `asOf` inside the plan x how
 * the past went (all done, every third day missed, the last 10 days missed,
 * everything 20% longer, everything partial, nothing run, user "done" marks
 * without an activity) x with or without the CTL seed. Every case asserts:
 *
 * 1. every day before `asOf`, and every later day with a run, is unchanged;
 * 2. the progress entries of those days are unchanged, and none points at a
 *    regenerated day;
 * 3. the plan keeps its weeks, dates, goal and (race plans) the race on race day;
 * 4. the result reports `valid`, and `validatePlan` against the real runs
 *    finds no error on anything the re-plan made (a kept session's cap
 *    against a current week rebuilt lighter is history, reported as a warning);
 * 5. no regenerated run is a single-run spike over the real history: past
 *    days count as what was actually run (missed sessions are not history).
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
  adaptForGap,
  buildAthletePlan,
  danielsPlanInputs,
  detectGap,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
  ReplanError,
  replan,
  singleRunSpikes,
  validatePlan,
} from '../src/coach/index';
import { isoWeekday } from '../src/science/dates';
import { addDays } from '../src/science/index';
import { START as LIVED_FROM, live, history as livedHistory } from './disruptions.fixtures';

const START = '2026-03-02';
const PROFILE = AthleteProfile.parse({});

/** mulberry32: a seeded PRNG, so the sample is the same on every run. */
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

type Past = 'done' | 'third-missed' | 'last10-missed' | 'longer' | 'partial' | 'nothing' | 'marked';
const PASTS: Past[] = [
  'done',
  'third-missed',
  'last10-missed',
  'longer',
  'partial',
  'nothing',
  'marked',
];

/** How much of a past session was run (0 = missed), and whether it was only marked done. */
function outcome(
  past: Past,
  date: string,
  asOf: string,
  n: number,
): { f: number; marked?: boolean } {
  const ago = Math.round((Date.parse(asOf) - Date.parse(date)) / 86_400_000);
  switch (past) {
    case 'done':
      return { f: 1 };
    case 'third-missed':
      return { f: n % 3 === 0 ? 0 : 1 };
    case 'last10-missed':
      return { f: ago <= 10 ? 0 : 1 };
    case 'longer':
      return { f: 1.2 };
    case 'partial':
      return { f: 0.6 };
    case 'nothing':
      return { f: 0 };
    case 'marked':
      return n % 2 === 0 ? { f: 1, marked: true } : { f: 1 };
  }
}

const GOALS: Array<RaceGoal | 'build'> = [
  { distance: '5k', name: '5k' },
  { distance: '10k', name: '10k' },
  { distance: 'half', name: 'half' },
  { distance: 'marathon', name: 'marathon' },
  { distance: 'custom', name: '50k', customDistanceM: 50_000 },
  'build',
];

interface Case {
  goal: RaceGoal | 'build';
  weeks: number;
  km: number;
  vdot: number;
  asOfDay: number;
  past: Past;
  seeded: boolean;
  todayDone: boolean;
}

function cases(): Case[] {
  const rnd = prng(604);
  const out: Case[] = [];
  for (const goal of GOALS) {
    for (const past of PASTS) {
      for (let k = 0; k < 6; k++) {
        const weeks =
          goal === 'build'
            ? 4 + Math.floor(rnd() * 13)
            : 2 + Math.floor(rnd() * (goal.distance === 'marathon' ? 19 : 17));
        out.push({
          goal,
          weeks,
          km: [20, 35, 55, 77, 100][Math.floor(rnd() * 5)] as number,
          vdot: 32 + Math.floor(rnd() * 36),
          asOfDay: Math.floor(rnd() * weeks * 7),
          past,
          seeded: rnd() < 0.5,
          todayDone: rnd() < 0.3,
        });
      }
    }
  }
  return out;
}

const dayMap = (p: TrainingPlan) =>
  new Map<string, PlanDay>(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d])));

describe('replan guardrail: the join of the days run and the rebuilt ones', () => {
  // A plan saved before #1162: its long run is on the race's weekday, and the rebuilt one on Sunday.
  const grid = (['5k', '10k', 'half', 'marathon'] as const).flatMap((distance) =>
    [1, 2, 3, 4, 5, 6].flatMap((extra) =>
      [9, 16, 23, 31, 40].map((day) => [distance, extra, day] as const),
    ),
  );

  it.each(grid)('%s, race %i days after a Sunday, day %i', (distance, extra, day) => {
    const km = 40;
    const date = addDays(LIVED_FROM, 10 * 7 - 1 + extra);
    const vdot = { vdot: 45, source: 'race' as const };
    const inputs = danielsPlanInputs({
      profile: PROFILE,
      runs: livedHistory(km),
      asOf: LIVED_FROM,
      currentVdot: vdot,
    });
    const preferences = { runDaysPerWeek: 5, longRunDay: isoWeekday(date), units: 'km' as const };
    const built = buildAthletePlan(inputs, {
      goal: { distance, date, preferences },
      startDate: LIVED_FROM,
      weeks: 10,
      asOf: LIVED_FROM,
      planId: 'p',
    }).result.plan;
    const saved: TrainingPlan = {
      ...built,
      goal: { ...built.goal, preferences: { ...preferences, longRunDay: 7 } },
    };
    const asOf = addDays(saved.startDate, day);
    const lived = live(saved, km, asOf, 0);
    const { plan, validation } = replan(saved, lived.progress, {
      asOf,
      profile: PROFILE,
      runs: lived.runs,
      currentVdot: vdot,
    });
    expect(validation.valid).toBe(true);
    const days = [...dayMap(plan)].sort(([a], [b]) => a.localeCompare(b));
    const at = days.findIndex(([d]) => d === asOf);
    const long = (i: number) => days[i]?.[1].sessions.some((s) => s.type === 'long') ?? false;
    for (let i = at; i < at + 4; i++) {
      if (!long(i)) continue;
      const before = [1, 2, 3, 4].filter((b) => i - b < at && long(i - b));
      expect(before, `long run on ${days[i]?.[0]}`).toEqual([]);
    }
    const metres = (d: PlanDay) =>
      d.sessions.reduce((t, s) => t + (s.type === 'race' ? 0 : (s.targetDistanceM ?? 0)), 0);
    const week = (i: number) => days.slice(i, i + 7).reduce((t, [, d]) => t + metres(d), 0);
    let most = km * 1000;
    for (let i = 0; i + 7 <= at; i++) most = Math.max(most, week(i));
    for (let i = Math.max(0, at - 6); i < at; i++) {
      expect(week(i), `7 days from ${days[i]?.[0]}`).toBeLessThanOrEqual(most * 1.3);
    }
  });
});

describe('replan guardrail: a join eased close to a race on low volume', () => {
  // The eased week must stay above the taper that follows it; without room the re-plan was refused.
  const grid = (['5k', '10k', 'half', 'marathon'] as const).flatMap((distance) =>
    [1, 2, 3, 4, 5, 6].flatMap((extra) =>
      [15, 20].flatMap((km) =>
        [[], [2]].map((unavailableDays) => [distance, extra, km, unavailableDays] as const),
      ),
    ),
  );

  it.each(grid)('%s, race %i days after a Sunday, %i km, off %j', (distance, extra, km, off) => {
    const vdot = { vdot: 41, source: 'race' as const };
    const date = addDays(LIVED_FROM, 8 * 7 - 1 + extra);
    const preferences = {
      runDaysPerWeek: 5,
      longRunDay: isoWeekday(date),
      unavailableDays: off.map((d) => ((d + isoWeekday(date) - 1) % 7) + 1),
      units: 'km' as const,
    };
    const inputs = danielsPlanInputs({
      profile: PROFILE,
      runs: livedHistory(km),
      asOf: LIVED_FROM,
      currentVdot: vdot,
    });
    const built = buildAthletePlan(inputs, {
      goal: { distance, date, preferences },
      startDate: LIVED_FROM,
      weeks: 8,
      asOf: LIVED_FROM,
      planId: 'p',
    }).result.plan;
    const saved: TrainingPlan = {
      ...built,
      goal: {
        ...built.goal,
        preferences: { ...preferences, longRunDay: 7, unavailableDays: [...off] },
      },
    };
    for (let left = 14; left <= 27; left++) {
      const asOf = addDays(date, -left);
      const lived = live(saved, km, asOf, 0);
      const { plan, validation } = replan(saved, lived.progress, {
        asOf,
        profile: PROFILE,
        runs: lived.runs,
        currentVdot: vdot,
      });
      expect(validation.valid, asOf).toBe(true);
      const days = [...dayMap(plan)].sort(([a], [b]) => a.localeCompare(b));
      const at = days.findIndex(([d]) => d === asOf);
      const long = (i: number) => days[i]?.[1].sessions.some((s) => s.type === 'long') ?? false;
      expect(long(at - 1) && long(at), `long runs in a row at ${asOf}`).toBe(false);
    }
  });
});

describe('replan guardrail: the first four weeks after missed training', () => {
  // How each runner lived the plan: the days without a run, as days before asOf and as the n-th past day.
  const runners = {
    'back after three weeks off': (ago: number) => ago <= 21,
    'back for three days after two weeks off': (ago: number) => ago > 3 && ago <= 17,
    'one session in three run': (_ago: number, n: number) => n % 3 !== 0,
    'not run since the plan began': () => true,
  };
  const grid = Object.keys(runners).flatMap((runner) =>
    (['5k', '10k', 'half', 'marathon'] as const).map(
      (distance) => [runner as keyof typeof runners, distance] as const,
    ),
  );

  // The plan the athlete ends up with, whether the re-plan was refused or not.
  it.each(grid)('%s, %s', { timeout: 30_000 }, (runner, distance) => {
    const vdot = { vdot: 45, source: 'race' as const };
    let breaks = 0;
    for (const km of [15, 35, 70]) {
      for (const extra of [0, 1, 4]) {
        const date = addDays(LIVED_FROM, 10 * 7 - 1 + extra);
        const preferences = {
          runDaysPerWeek: 4,
          longRunDay: isoWeekday(date),
          units: 'km' as const,
        };
        const inputs = danielsPlanInputs({
          profile: PROFILE,
          runs: livedHistory(km),
          asOf: LIVED_FROM,
          currentVdot: vdot,
        });
        const built = buildAthletePlan(inputs, {
          goal: { distance, date, preferences },
          startDate: LIVED_FROM,
          weeks: 10,
          asOf: LIVED_FROM,
          planId: 'p',
        }).result.plan;
        const saved: TrainingPlan = {
          ...built,
          goal: { ...built.goal, preferences: { ...preferences, longRunDay: 7 } },
        };
        for (const left of [16, 20, 22, 25, 28, 31]) {
          const asOf = addDays(date, -left);
          const lived = live(saved, km, asOf, 0);
          const missed = new Set(
            [...new Set(lived.progress.entries.map((e) => e.date))].filter((d, n) =>
              runners[runner](Math.round((Date.parse(asOf) - Date.parse(d)) / 86_400_000), n),
            ),
          );
          const runs = lived.runs.filter((r) => !missed.has(r.date));
          const entries = lived.progress.entries.map(
            (e): PlanProgressEntry =>
              missed.has(e.date)
                ? { key: e.key, date: e.date, index: e.index, status: 'missed', source: 'matcher' }
                : e,
          );
          const kmOn = new Map<string, number>();
          for (const r of runs) kmOn.set(r.date, (kmOn.get(r.date) ?? 0) + r.distanceM / 1000);
          const seven = (end: string) =>
            [0, 1, 2, 3, 4, 5, 6].reduce((t, k) => t + (kmOn.get(addDays(end, -k)) ?? 0), 0);
          const best = (days: number) =>
            Math.max(...Array.from({ length: days }, (_, k) => seven(addDays(asOf, -k - 1))));
          const [before, recent] = [best(42), best(8)];
          const limit =
            recent < before * 0.75
              ? Math.min(before, Math.max(20, recent * 1.3))
              : Math.max(20, before * 1.3);
          const progress = { ...lived.progress, entries };
          const opts = { asOf, profile: PROFILE, runs, currentVdot: vdot };
          const loads = runs.map((r) => ({ date: r.date, durationSec: 3600 }));
          const gap = detectGap(progress, loads, asOf);
          const results: Array<[string, TrainingPlan]> = [];
          try {
            results.push(['replan', replan(saved, progress, opts).plan]);
          } catch (e) {
            expect(e).toBeInstanceOf(ReplanError);
            results.push(['refused', saved]);
          }
          if (gap.days >= 7 && !gap.ongoing) {
            const back = adaptForGap(saved, progress, gap, opts);
            expect(back.validation?.valid).toBe(true);
            results.push(['break', back.plan ?? saved]);
            breaks++;
          }
          for (const [how, plan] of results) {
            const planned = new Map(kmOn);
            for (const [day, d] of dayMap(plan)) {
              if (day < asOf) continue;
              const metres = d.sessions.map((s) =>
                s.type === 'race' ? 0 : (s.targetDistanceM ?? 0),
              );
              planned.set(day, metres.reduce((a, b) => a + b, 0) / 1000);
            }
            for (let k = 0; k < 28; k++) {
              const end = addDays(asOf, k);
              const sum = [0, 1, 2, 3, 4, 5, 6].reduce(
                (t, b) => t + (planned.get(addDays(end, -b)) ?? 0),
                0,
              );
              // Two weeks at the limit, then up to 1.3 times more every week.
              const most = limit * 1.3 ** Math.max(0, Math.floor(k / 7) - 1);
              if (sum <= most + 0.2) continue;
              // A runner on very little: no run gets shorter than 11 minutes, and only such easy runs are left.
              const left = [0, 1, 2, 3, 4, 5, 6]
                .map((b) => addDays(end, -b))
                .filter((d) => d >= asOf)
                .flatMap((d) => dayMap(plan).get(d)?.sessions ?? [])
                .filter((s) => s.type !== 'rest' && s.type !== 'race');
              const at = `${how}, ${km} km, asOf ${asOf}, 7 days to ${end}: ${sum} of ${most} km`;
              expect(Math.max(...left.map((s) => s.targetDurationSec ?? 0)), at).toBeLessThan(700);
            }
          }
        }
      }
    }
    if (runner.startsWith('back for')) expect(breaks).toBeGreaterThan(20);
  });
});

describe('replan guardrail: every re-planned plan validates and keeps its history', () => {
  const grid = cases();

  it('covers the grid', () => {
    expect(grid.length).toBe(GOALS.length * PASTS.length * 6);
  });

  it.each(grid.map((c, i) => [i, c] as const))('case %i', (_i, c) => {
    const vdot = { vdot: c.vdot, source: 'race' as const };
    const before = history(c.km);
    const inputs = danielsPlanInputs({
      profile: PROFILE,
      runs: before,
      asOf: addDays(START, -1),
      currentVdot: vdot,
    });
    const build = c.goal === 'build';
    const goal: RaceGoal = build
      ? { distance: '10k', name: '10k' }
      : { ...(c.goal as RaceGoal), date: addDays(START, c.weeks * 7 - 1) };
    let plan: TrainingPlan;
    try {
      plan = buildAthletePlan(inputs, {
        goal,
        startDate: START,
        weeks: c.weeks,
        asOf: START,
        planId: 'g',
        ...(build ? { kind: 'build' as const } : {}),
      }).result.plan;
    } catch {
      return; // PLAN-026's own corners (the builder refuses); not a re-plan case.
    }

    const asOf = addDays(START, c.asOfDay);
    const entries: PlanProgressEntry[] = [];
    const runs = [...before];
    planSessions(plan).forEach((s, n) => {
      const base = { key: s.key, date: s.date, index: s.index };
      const planned = s.session.targetDistanceM ?? 0;
      const today = s.date === asOf && c.todayDone;
      if (s.date > asOf || (s.date === asOf && !today)) return;
      const o = today ? { f: 1 } : outcome(c.past, s.date, asOf, n);
      if (o.f <= 0 || planned <= 0) {
        if (s.date < asOf) entries.push({ ...base, status: 'missed', source: 'matcher' });
        return;
      }
      if (o.marked) {
        entries.push({ ...base, status: 'completed', source: 'user' });
        return;
      }
      runs.push({ date: s.date, distanceM: planned * o.f, sportType: 'run' });
      entries.push({
        ...base,
        status: o.f >= 0.8 ? 'completed' : 'partial',
        activityId: `a-${s.key}`,
        actualDistanceM: Math.round(planned * o.f),
        source: 'matcher',
      });
    });
    const progress: PlanProgress = { planId: 'g', updatedAt: asOf, entries, overrides: [] };
    const ran = new Set(
      entries.filter((e) => e.status === 'completed' || e.status === 'partial').map((e) => e.date),
    );
    const realRuns = runs
      .filter((r) => r.date < asOf)
      .map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) }));

    const r = replan(plan, progress, {
      asOf,
      profile: PROFILE,
      runs,
      currentVdot: vdot,
      ...(c.seeded
        ? {
            athleteContext: { seedCtl: c.km * 0.9, seedAtl: c.km, experienceLevel: 'intermediate' },
          }
        : {}),
    });

    // 1. History is unchanged.
    const old = dayMap(plan);
    const now = dayMap(r.plan);
    for (const [date, d] of old) {
      if (date < asOf || ran.has(date))
        expect(JSON.stringify(now.get(date))).toBe(JSON.stringify(d));
    }
    // 2. Progress of kept days is unchanged; none on a regenerated day.
    const regenerated = new Set(r.regeneratedDays);
    expect(JSON.stringify(r.progress?.entries)).toBe(
      JSON.stringify(entries.filter((e) => !regenerated.has(e.date))),
    );
    expect([...ran].every((d) => !regenerated.has(d))).toBe(true);
    // 3. Same season.
    expect(r.plan.weeks).toHaveLength(plan.weeks.length);
    expect(r.plan.startDate).toBe(plan.startDate);
    expect(r.plan.endDate).toBe(plan.endDate);
    expect(r.plan.goal).toEqual(plan.goal);
    expect(r.plan.kind).toBe(plan.kind);
    if (!build) {
      const last = r.plan.weeks.at(-1)?.days.find((d) => d.date === goal.date);
      expect(last?.sessions.some((s) => s.type === 'race')).toBe(true);
    }
    // 4. Valid against the real runs. The one allowance: a kept session's
    // week-relative cap (DRF4's "x% of the week") in the current week, whose
    // remaining days were rebuilt lighter. That session is history, so no
    // re-plan can change it; the result reports it as a warning. The week-level
    // long-run share counts too when the week's longest session is kept.
    expect(r.validation.valid).toBe(true);
    const v = validatePlan(r.plan, { recentRuns: realRuns });
    for (const e of v.violations.filter((x) => x.severity === 'error')) {
      const at = /^Week (\d+) day (\d)\b/.exec(e.message);
      let week: TrainingPlan['weeks'][number];
      let day: PlanDay;
      if (at) {
        week = r.plan.weeks[Number(at[1]) - 1] as TrainingPlan['weeks'][number];
        day = week.days.find((d) => d.day === Number(at[2])) as PlanDay;
        expect(e.rule.startsWith('daniels.'), e.message).toBe(true);
      } else {
        expect(e.rule, e.message).toBe('long_run_cap');
        week = r.plan.weeks[(e.weekNumber ?? 0) - 1] as TrainingPlan['weeks'][number];
        const sec = (d: PlanDay) =>
          Math.max(
            0,
            ...d.sessions.map((s) => (s.type === 'rest' ? 0 : (s.targetDurationSec ?? 0))),
          );
        day = week.days.reduce((a, d) => (sec(d) > sec(a) ? d : a));
      }
      const date = planDayDate(r.plan, week, day);
      expect(regenerated.has(date), e.message).toBe(false);
      expect(week.days.some((d) => regenerated.has(planDayDate(r.plan, week, d)))).toBe(true);
      expect(
        r.validation.violations.some(
          (w) => w.severity === 'warning' && w.message.startsWith(e.message),
        ),
      ).toBe(true);
    }
    // 5. No regenerated run spikes over the real history (missed sessions are rest).
    const real: TrainingPlan = {
      ...r.plan,
      weeks: r.plan.weeks.map((w) => ({
        ...w,
        days: w.days.map((d) => {
          const date = planDayDate(r.plan, w, d);
          return date < asOf && !ran.has(date) ? { ...d, sessions: [] } : d;
        }),
      })),
    };
    const spikes = singleRunSpikes(real, { recentRuns: realRuns }).filter((s) => {
      const week = r.plan.weeks[s.weekNumber - 1];
      const day = week?.days.find((d) => d.day === s.day);
      return week && day && regenerated.has(planDayDate(r.plan, week, day));
    });
    expect(spikes).toEqual([]);
  });
});
