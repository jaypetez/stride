/**
 * Shared fixtures for the PLAN-033 disruption tests: a Daniels plan built from
 * a steady history, and its progress when the last `missedDays` days before
 * `asOf` were not run (everything before that was run as planned).
 */
import {
  AthleteProfile,
  type DailyLoad,
  type PlanDay,
  type PlanPhase,
  type PlanProgress,
  type PlanProgressEntry,
  type RaceGoal,
  type TrainingPlan,
  type WorkoutSuggestion,
} from '@stride/schemas';
import {
  buildAthletePlan,
  danielsPlanInputs,
  danielsWeekTotals,
  makeSession,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
} from '../src/coach/index';
import { addDays } from '../src/science/index';

export const START = '2026-03-02';
export const PROFILE = AthleteProfile.parse({});

/** mulberry32: a seeded PRNG, so the sample is the same on every run. */
export function prng(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Six weeks of steady running before {@link START} (5 runs a week). */
export function history(weeklyKm: number): PlanHistoryRun[] {
  const out: PlanHistoryRun[] = [];
  for (let k = 1; k <= 42; k++) {
    const dow = k % 7;
    if (dow === 0 || dow === 3) continue;
    const km = dow === 1 ? weeklyKm * 0.3 : (weeklyKm * 0.7) / 4;
    out.push({ date: addDays(START, -k), distanceM: km * 1000, sportType: 'run' });
  }
  return out;
}

export const GOALS: RaceGoal[] = [
  { distance: '5k', name: '5k' },
  { distance: '10k', name: '10k', goalTimeSec: 40 * 60 },
  { distance: 'half', name: 'half', goalTimeSec: 95 * 60 },
  { distance: 'marathon', name: 'marathon', goalTimeSec: 3 * 3600 },
];

/** A Daniels race plan from {@link START}, or null where the builder refuses. */
export function buildPlan(
  goal: RaceGoal,
  weeks: number,
  km: number,
  vdot: number,
): TrainingPlan | null {
  const inputs = danielsPlanInputs({
    profile: PROFILE,
    runs: history(km),
    asOf: addDays(START, -1),
    currentVdot: { vdot, source: 'race' },
  });
  try {
    return buildAthletePlan(inputs, {
      goal: { ...goal, date: addDays(START, weeks * 7 - 1) },
      startDate: START,
      weeks,
      asOf: START,
      planId: 'p',
    }).result.plan;
  } catch {
    return null;
  }
}

export interface Lived {
  progress: PlanProgress;
  runs: PlanHistoryRun[];
  dailyLoads: DailyLoad[];
}

/**
 * True when finding `v` of `after` is only that a run ahead is a big share of its
 * week, and that run is no longer than `before` had it on that day: other days
 * became rest, no running was added.
 */
export function onlyShare(
  before: TrainingPlan,
  after: TrainingPlan,
  asOf: string,
  v: { rule: string; weekNumber?: number },
): boolean {
  if (v.rule !== 'long_run_cap' && v.rule !== 'daniels.long_cap') return false;
  const longest = (d: PlanDay | undefined) =>
    Math.max(
      0,
      ...(d?.sessions ?? []).map((s) => (s.type === 'race' ? 0 : (s.targetDurationSec ?? 0))),
    );
  const saved = new Map(
    before.weeks.flatMap((w) => w.days.map((d) => [planDayDate(before, w, d), d] as const)),
  );
  const week = after.weeks.find((w) => w.weekNumber === v.weekNumber);
  const ahead = (week?.days ?? [])
    .filter((d) => week && planDayDate(after, week, d) >= asOf)
    .sort((a, b) => longest(b) - longest(a))[0];
  if (!week || !ahead) return false;
  return longest(ahead) <= longest(saved.get(planDayDate(after, week, ahead))) + 0.01;
}

/**
 * The plan as lived up to `asOf`: every session before `asOf - missedDays`
 * run as planned, the rest before `asOf` missed. Today is not run.
 */
export function live(plan: TrainingPlan, km: number, asOf: string, missedDays: number): Lived {
  const entries: PlanProgressEntry[] = [];
  const runs = history(km);
  const cut = addDays(asOf, -missedDays);
  for (const s of planSessions(plan)) {
    if (s.date >= asOf) continue;
    const base = { key: s.key, date: s.date, index: s.index };
    const planned = s.session.targetDistanceM ?? 0;
    if (s.date >= cut || planned <= 0) {
      entries.push({ ...base, status: 'missed', source: 'matcher' });
      continue;
    }
    runs.push({ date: s.date, distanceM: planned, sportType: 'run' });
    entries.push({
      ...base,
      status: 'completed',
      activityId: `a-${s.key}`,
      actualDistanceM: planned,
      source: 'matcher',
    });
  }
  const dailyLoads: DailyLoad[] = runs.map((r) => ({
    date: r.date,
    tss: 50,
    durationSec: 3600,
    distanceM: r.distanceM,
    method: 'rtss',
    activityIds: [],
  }));
  return {
    progress: { planId: plan.id, updatedAt: asOf, entries, overrides: [] },
    runs,
    dailyLoads,
  };
}

/** The threshold speed of the hand-made plans (m/s). */
export const HAND_THRESHOLD = 3.8;

const HAND: Record<string, () => WorkoutSuggestion> = {
  R: () => makeSession('rest', 0, HAND_THRESHOLD),
  E: () => makeSession('easy', 45, HAND_THRESHOLD),
  Q: () => makeSession('threshold', 50, HAND_THRESHOLD),
  L: () => makeSession('long', 90, HAND_THRESHOLD),
  X: () => makeSession('race', 40, HAND_THRESHOLD),
};

/**
 * A hand-made plan from {@link START}: one 7-letter string per week, Monday
 * first (R rest, E easy 45 min, Q threshold 50 min, L long 90 min, X race).
 * The goal date is the plan's last day.
 */
export function handPlan(weeks: string[], phases: PlanPhase[] = []): TrainingPlan {
  const end = addDays(START, weeks.length * 7 - 1);
  return {
    id: 'hand',
    createdAt: `${START}T00:00:00Z`,
    goal: { distance: '10k', name: '10k', date: end },
    startDate: START,
    endDate: end,
    weeks: weeks.map((w, wi) =>
      danielsWeekTotals({
        weekNumber: wi + 1,
        phase: phases[wi] ?? 'build',
        focus: 'test',
        days: [...w].map((c, di) => {
          const date = addDays(START, wi * 7 + di);
          const make = HAND[c] as () => WorkoutSuggestion;
          return { day: di + 1, date, sessions: [{ ...make(), date }] };
        }),
      }),
    ),
  };
}
