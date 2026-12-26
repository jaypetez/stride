/**
 * Weeks on plan (#1114): how many weeks in a row the runner did what the plan asked.
 *
 * The rule (docs/science/daniels.md#weeks-on-plan): a Monday-to-Sunday week is kept unless
 * {@link WEEK_BREAKING_MISSES} or more sessions the plan asked for did not happen.
 *
 * - Rest days ask for nothing, so they are kept. A session done in part counts as done.
 * - Nothing is asked on a day held for illness or pain, a stopped day, time off, or in race week.
 * - Nor on a day the plan was eased: a session left out then is not a session left out.
 * - The easy days of a comeback ask for nothing either, in a week with a session done: easing for a comeback, once the
 *   runner is back, excuses; being away without a reason does not.
 * - Only misses are counted. A run the plan did not ask for is not in the input at all, and more than asked is
 *   the same as asked, so doing more never helps.
 * - A week that is not over is never judged. A week still waiting for a sync, or one the plan covered for only a few
 *   days, neither counts nor breaks anything. Weeks without a plan do the same.
 *
 * Past days of a plan that was changed, replaced or deleted are passed in as `earlier` records.
 */
import type { PlanProgress, TrainingPlan } from '@stride/schemas';
import { weekStartOf } from '../science/charts';
import { addDays, toDateKey } from '../science/dates';
import { MATCH_WINDOW_DAYS, planSessions } from './matching';
import { RACE_WEEK_DAYS } from './race-week';
import { planDayDate } from './replan';

/**
 * Sessions left out that end a run of weeks: one a week never does. Engineering default, after the "life happens"
 * pass of the coach research; no published source.
 */
export const WEEK_BREAKING_MISSES = 2;

/** Days of a week the plan must cover for the week to be judged at all. Engineering default. */
export const WEEK_MIN_PLAN_DAYS = 4;

/** One past day of a plan: how many sessions it asked for did not happen, or are not known yet. */
export interface PlanDayRecord {
  /** YYYY-MM-DD. */
  date: string;
  missed: number;
  /** Not known yet: no sync since that day. */
  open: number;
}

export interface PlanDaysInput {
  plan: TrainingPlan;
  progress?: PlanProgress | null;
  /** Today, local. Only the days before it are judged. */
  asOf: string;
  /** The day of the last sync: a session the matcher calls missed on or after it may still turn up. */
  syncedOn?: string | null;
  /** Days nothing can be left out on: held for illness or pain, stopped, or eased for any reason. */
  excusedDates?: readonly string[];
  /** The easy days after a break the plan was eased for: excused only in a week with a session of `plan` done. */
  comebackDates?: readonly string[];
  /** Before this day nobody noted which days were eased: a session left out then is unknown, never missed. */
  easingKnownFrom?: string | null;
  /** Days with a run. Only read for the days of `earlier` that were still open. */
  runDates?: readonly string[];
}

export interface WeeksOnPlanInput extends Omit<PlanDaysInput, 'plan'> {
  /** The saved plan; without one there is nothing to say. */
  plan: TrainingPlan | null;
  /** Kept records of plans that were changed, replaced or deleted. */
  earlier?: readonly PlanDayRecord[];
  /**
   * Weeks judged before, whose days are not kept any more: they stay as they were. One that is not over by `asOf` was
   * judged under a wrong clock and is ignored.
   */
  settled?: readonly PlanWeekOutcome[];
}

export type PlanWeekState =
  | 'kept'
  | 'not_kept'
  /** It depends on days that have not been synced yet. */
  | 'waiting'
  /** The plan covered too few of its days, or a plan was replaced before a sync could tell. */
  | 'not_counted';

export interface PlanWeekOutcome {
  /** Monday (YYYY-MM-DD). */
  weekStart: string;
  state: PlanWeekState;
}

export interface WeeksOnPlan {
  asOf: string;
  /** Weeks kept in a row, up to the last week that is over. */
  current: number;
  /** Every week kept so far; it never goes down. */
  total: number;
  /** The plan covers today: this week is under way and not judged. */
  inProgress: boolean;
  /** The last week that is over waits for a sync. */
  waiting: boolean;
  /** Weeks that are over with a plan in them, oldest first. */
  weeks: PlanWeekOutcome[];
}

/** The past days of a plan, from the day it was made. */
export function planDayRecords(input: PlanDaysInput): PlanDayRecord[] {
  const { plan } = input;
  const asOf = toDateKey(input.asOf);
  const made = toDateKey(plan.createdAt);
  const syncedOn = input.syncedOn ? toDateKey(input.syncedOn) : null;
  const excused = new Set(input.excusedDates);
  const knownFrom = input.easingKnownFrom ? toDateKey(input.easingKnownFrom) : null;
  const race = plan.kind !== 'build' && plan.goal.date ? toDateKey(plan.goal.date) : null;
  const raceWeekStart = race ? addDays(race, -RACE_WEEK_DAYS) : null;
  const statuses = new Map(
    (input.progress?.planId === plan.id ? input.progress.entries : []).map((e) => [
      e.key,
      e.status,
    ]),
  );
  const isDone = (key: string) => {
    const status = statuses.get(key);
    return status === 'completed' || status === 'partial';
  };
  const sessions = planSessions(plan);
  const comeback = new Set(input.comebackDates);
  const weeksBack = new Set(sessions.filter((s) => isDone(s.key)).map((s) => weekStartOf(s.date)));
  const asksNothing = (date: string) =>
    excused.has(date) ||
    (comeback.has(date) && weeksBack.has(weekStartOf(date))) ||
    (plan.holds ?? []).some((h) => date >= h.from && date <= h.to) ||
    (race !== null && raceWeekStart !== null && date >= raceWeekStart && date <= race);

  const days = new Map<string, PlanDayRecord>();
  for (const week of plan.weeks) {
    for (const day of week.days) {
      const date = planDayDate(plan, week, day);
      if (date >= made && date < asOf) days.set(date, { date, missed: 0, open: 0 });
    }
  }
  for (const s of sessions) {
    const day = days.get(s.date);
    // Progress only knows runs, so cross-training cannot be judged.
    if (!day || s.session.type === 'cross_training' || asksNothing(s.date)) continue;
    if (isDone(s.key)) continue;
    const status = statuses.get(s.key);
    const unknown = knownFrom !== null && s.date < knownFrom;
    const synced = syncedOn !== null && s.date < syncedOn;
    if (!unknown && (status === 'skipped' || (status === 'missed' && synced))) {
      day.missed++;
    } else {
      day.open++;
    }
  }
  return [...days.values()].sort((a, b) => a.date.localeCompare(b.date));
}

/**
 * One record per day, oldest first. Two records of one day are two versions of the plan, or a run that arrived late:
 * the one with less left out counts, so changing a plan never turns a kept day into a missed one.
 */
export function mergePlanDays(
  a: readonly PlanDayRecord[],
  b: readonly PlanDayRecord[],
): PlanDayRecord[] {
  const out = new Map<string, PlanDayRecord>();
  for (const day of [...a, ...b]) {
    const known = out.get(day.date);
    const less = known ? day.missed + day.open - (known.missed + known.open) : -1;
    if (less < 0 || (known && less === 0 && day.open < known.open)) out.set(day.date, day);
  }
  return [...out.values()].sort((x, y) => x.date.localeCompare(y.date));
}

function stateOf(days: readonly PlanDayRecord[], syncable: string | null): PlanWeekState {
  if (days.length < WEEK_MIN_PLAN_DAYS) return 'not_counted';
  const missed = days.reduce((sum, d) => sum + d.missed, 0);
  const open = days.reduce((sum, d) => sum + d.open, 0);
  if (missed >= WEEK_BREAKING_MISSES) return 'not_kept';
  if (missed + open < WEEK_BREAKING_MISSES) return 'kept';
  const waits = days.some((d) => d.open > 0 && (syncable === null || d.date >= syncable));
  return waits ? 'waiting' : 'not_counted';
}

/** The weeks that are over by `asOf` with a plan in them, oldest first; also without a plan now. */
export function planWeekOutcomes(input: WeeksOnPlanInput): PlanWeekOutcome[] {
  const { plan } = input;
  const asOf = toDateKey(input.asOf);
  const thisWeek = weekStartOf(asOf);
  const excused = new Set(input.excusedDates);
  const ran = new Set(input.runDates);
  // The matcher will not look at an earlier plan again: a run on a day it left open settles that day.
  const earlier = (input.earlier ?? []).map((d) => (ran.has(d.date) ? { ...d, open: 0 } : d));
  const days = mergePlanDays(earlier, plan ? planDayRecords({ ...input, plan }) : []).map((d) =>
    excused.has(d.date) ? { ...d, missed: 0, open: 0 } : d,
  );
  // An open day from before this is not waiting for a sync any more: nothing will tell.
  const syncable = input.syncedOn ? addDays(toDateKey(input.syncedOn), -MATCH_WINDOW_DAYS) : null;

  const byWeek = new Map<string, PlanDayRecord[]>();
  for (const day of days) {
    const start = weekStartOf(day.date);
    if (start < thisWeek) byWeek.set(start, [...(byWeek.get(start) ?? []), day]);
  }
  const weeks = new Map<string, PlanWeekState>(
    [...byWeek].map(([weekStart, d]) => [weekStart, stateOf(d, syncable)]),
  );
  for (const w of input.settled ?? []) if (w.weekStart < thisWeek) weeks.set(w.weekStart, w.state);
  return [...weeks]
    .map(([weekStart, state]) => ({ weekStart, state }))
    .sort((a, b) => a.weekStart.localeCompare(b.weekStart));
}

/** The weeks on plan as of `asOf`; null without a plan, or before there is anything to say. */
export function weeksOnPlan(input: WeeksOnPlanInput): WeeksOnPlan | null {
  const { plan } = input;
  if (!plan) return null;
  const asOf = toDateKey(input.asOf);
  const weeks = planWeekOutcomes(input);

  let current = 0;
  let total = 0;
  for (const { state } of weeks) {
    if (state === 'kept') {
      current++;
      total++;
    } else if (state === 'not_kept') {
      current = 0;
    }
  }
  const inProgress = plan.weeks.some((w) => w.days.some((d) => planDayDate(plan, w, d) === asOf));
  const waiting = weeks.filter((w) => w.state !== 'not_counted').at(-1)?.state === 'waiting';
  if (!inProgress && !waiting && total === 0) return null;
  return { asOf, current, total, inProgress, waiting, weeks };
}
