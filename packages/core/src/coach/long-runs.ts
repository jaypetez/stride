import type { PlanProgress, TrainingPlan } from '@stride/schemas';
import { addDays, toDateKey } from '../science/dates';
import { MARATHON_LONG_RUN_MIN_M } from './marathon-plan';
import { planSessions } from './matching';
import type { PlanHistoryRun } from './plan-inputs';
import { RECENT_LONG_RUN_MIN_KM, resolveRaceDistanceM } from './planner';
import { sessionTotals } from './steps';
import { taperDistanceClass } from './taper';

/**
 * Long-run progress toward a goal race (RVP race cockpit): what was really run,
 * and what the plan still holds. It only reports: nothing here changes a plan.
 */

/** Engineering default: long runs are counted over the last 12 weeks. */
export const LONG_RUN_WINDOW_WEEKS = 12;

/**
 * Engineering default: a run counts from this share of the threshold, so a
 * planned 30 km run that the watch measured as 29.8 km still counts.
 */
export const LONG_RUN_TOLERANCE = 0.99;

const RUN_TYPES = new Set(['run', 'trail_run', 'treadmill_run']);

export interface LongRunProgressInput {
  plan: TrainingPlan;
  /** The runs on record (`planHistoryRuns`). */
  runs: PlanHistoryRun[];
  /** The plan's matched progress; without it no planned session counts as done. */
  progress?: PlanProgress | null;
  asOf: string;
}

export interface LongRunProgress {
  asOf: string;
  /** First day of the {@link LONG_RUN_WINDOW_WEEKS}-week window ending `asOf`. */
  windowStart: string;
  /** What counts as a long run: 30 km for a marathon, else 14 km. */
  thresholdM: number;
  /** The longest run in the window, whole metres; null without a run. */
  longestM: number | null;
  longestDate: string | null;
  /** Runs in the window at or over the threshold. */
  count: number;
  /** Planned sessions at or over the threshold still to come (the race excluded). */
  plannedCount: number;
  /** The longest planned session still to come, whole metres; null when none is left. */
  plannedLongestM: number | null;
  /** Planned marathon-pace seconds of the sessions completed so far. */
  marathonPaceDoneSec: number;
  /** Planned marathon-pace seconds of the whole plan (the race excluded). */
  marathonPacePlannedSec: number;
}

/** What counts as a long run for a race of `distanceM`: the marathon plan's 30 km, else the planner's 14 km. */
export function longRunThresholdM(distanceM: number): number {
  return taperDistanceClass(distanceM) === 'marathon'
    ? MARATHON_LONG_RUN_MIN_M
    : RECENT_LONG_RUN_MIN_KM * 1000;
}

/** Long runs done and still planned, and time at marathon pace, as of `input.asOf`. */
export function longRunProgress(input: LongRunProgressInput): LongRunProgress {
  const asOf = toDateKey(input.asOf);
  const windowStart = addDays(asOf, -(LONG_RUN_WINDOW_WEEKS * 7 - 1));
  const thresholdM = longRunThresholdM(resolveRaceDistanceM(input.plan.goal));
  const counts = (m: number) => m >= thresholdM * LONG_RUN_TOLERANCE;

  let longestM: number | null = null;
  let longestDate: string | null = null;
  let count = 0;
  for (const r of input.runs) {
    const date = toDateKey(r.date);
    if (!RUN_TYPES.has(r.sportType) || date < windowStart || date > asOf) continue;
    if (!(r.distanceM > 0)) continue;
    if (counts(r.distanceM)) count++;
    const m = Math.round(r.distanceM);
    if (longestM === null || m > longestM || (m === longestM && date > (longestDate ?? ''))) {
      longestM = m;
      longestDate = date;
    }
  }

  const entries =
    input.progress && input.progress.planId === input.plan.id ? input.progress.entries : [];
  const statusByKey = new Map(entries.map((e) => [`${e.date}.${e.index}`, e.status]));
  let plannedCount = 0;
  let plannedLongestM: number | null = null;
  let marathonPaceDoneSec = 0;
  let marathonPacePlannedSec = 0;
  for (const { key, date, session } of planSessions(input.plan)) {
    if (session.type === 'race' || session.type === 'cross_training') continue;
    const status = statusByKey.get(key);
    const mSec = session.steps ? sessionTotals(session.steps).byIntensity.M.durationSec : 0;
    marathonPacePlannedSec += mSec;
    if (status === 'completed') marathonPaceDoneSec += mSec;
    if (date < asOf || status !== undefined) continue;
    const m = Math.round(session.targetDistanceM ?? 0);
    if (m <= 0) continue;
    if (counts(m)) plannedCount++;
    if (plannedLongestM === null || m > plannedLongestM) plannedLongestM = m;
  }
  return {
    asOf,
    windowStart,
    thresholdM,
    longestM,
    longestDate,
    count,
    plannedCount,
    plannedLongestM,
    marathonPaceDoneSec,
    marathonPacePlannedSec,
  };
}
