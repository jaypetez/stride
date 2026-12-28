/**
 * Longer long runs for a marathon (#1219): an option, off by default, for long
 * runs of 28 to 32 km. It loosens two limits of the long run, its minutes and
 * its share of the week, in the few weeks the builder marks
 * (`PlanWeek.extraLongRun`). The single-run rule, rest days, spacing and every
 * hold stay as they are.
 *
 * Fokkema et al. 2020 (441 marathon runners, observational) found slower
 * finishes with a longest run under 25 km than with 30-35 km. No study we found
 * tests a time limit or a share of the week, so every number here is an
 * engineering default, on the careful side of what coaches use.
 */
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { type RecentRun, SINGLE_RUN_SPIKE_WINDOW_DAYS } from './guardrail-daniels';

/** Engineering default: the longest a marked long run may take (coaches: 2:30 to 3 hours). */
export const EXTRA_LONG_RUN_MAX_SEC = 180 * 60;
/** Engineering default: the share of the week a marked long run may be. */
export const EXTRA_LONG_RUN_FRACTION = 0.4;
/** Engineering default: the option is for runs from this distance; a plan that cannot reach it does not get it. */
export const EXTRA_LONG_RUN_MIN_M = 28_000;
/** Engineering default: a marked long run is never longer. */
export const EXTRA_LONG_RUN_MAX_M = 32_000;
/** Engineering default: weeks to race day of the long runs that may reach 28 km: at most 3, three weeks apart. */
export const EXTRA_LONG_RUN_WEEKS_OUT: readonly number[] = [10, 7, 4];
/** Engineering default: weeks to race day whose long run builds up to them; it stays under 28 km. */
export const EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT: readonly number[] = [16, 13];
/**
 * Engineering default: the fewest days from a marked long run to race day. A
 * Sunday run for a Saturday race is 20 days, about three weeks. A new plan keeps
 * at least 21; this holds a plan whose race moves nearer.
 */
export const EXTRA_LONG_RUN_MIN_DAYS_OUT = 20;
/** Engineering default: the most a build-up long run may be. */
export const EXTRA_LONG_RUN_BUILDUP_MAX_M = 27_900;
/** Engineering default: weeks before a marked run whose real running counts. */
export const EXTRA_LONG_RUN_HISTORY_WEEKS = 4;
/** Engineering default: a plan gets the option only when this many of those weeks reached the least weekly distance. */
export const EXTRA_LONG_RUN_MIN_FULL_WEEKS = 3;
/**
 * Engineering default: a single run more than this many times every other run of
 * the 30 days around it (a ride saved as a run, a GPS error, a race) does not
 * count for the option.
 */
export const EXTRA_LONG_RUN_FAR_ABOVE = 1.5;
/**
 * Engineering default: before a marked run, the real last 4 weeks are at least
 * this share of the least weekly distance, for an easier week and small shortfalls.
 */
export const EXTRA_LONG_RUN_REAL_SHARE = 0.9;
/** Engineering default: the real weeks are checked from this many days before a marked run. */
export const EXTRA_LONG_RUN_CHECK_DAYS = 7;
/** Engineering default: days before a marked run from which it is held to 40% of the real mean week. */
export const EXTRA_LONG_RUN_SHARE_DAYS = 1;
/** Engineering default: days after a marked run in which it may still arrive from the watch before anything is concluded from it. */
export const EXTRA_LONG_RUN_SYNC_DAYS = 2;
/**
 * Engineering default: no longer long run within this many days after the last
 * day a break, an illness, an injury or pain stopped or eased.
 */
export const EXTRA_LONG_RUN_WAIT_DAYS = 14;
/** A new plan has no longer long run up to this many days after one of the plan it replaces: a week, and the day more that another long-run day can bring. */
export const EXTRA_LONG_RUN_APART_DAYS = 8;
/**
 * Engineering default: for the option a break counts from
 * this many missed planned runs in a row, or from {@link EXTRA_LONG_RUN_BREAK_DAYS}
 * days without a run, whichever comes first.
 */
export const EXTRA_LONG_RUN_BREAK_RUNS = 2;
/** See {@link EXTRA_LONG_RUN_BREAK_RUNS}. */
export const EXTRA_LONG_RUN_BREAK_DAYS = 5;
/** Engineering default: a marked long run counts as really missed under this share of its planned distance. */
export const EXTRA_LONG_RUN_MISSED_SHARE = 0.9;
/**
 * Engineering default: a plan that has longer long runs keeps them while one
 * still ahead is at least this long (95% of 28 km) after it was shortened to
 * the +10% limit.
 */
export const EXTRA_LONG_RUN_KEEP_MIN_M = 26_600;
/** Engineering default: the week after a marked week is at most this share of it. */
export const EXTRA_LONG_RUN_NEXT_WEEK_FRACTION = 0.9;
/** Engineering default: how far the checked limit of that week is above it, for rounding. New plans stay within it. */
export const EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE = 0.005;
/** Engineering default: the least km a week over the last 4 weeks. */
export const EXTRA_LONG_RUN_MIN_WEEKLY_KM = 55;
/** Engineering default: the fewest run days a week. */
export const EXTRA_LONG_RUN_MIN_RUN_DAYS = 4;
/**
 * Engineering default: the longest run of the last 30 days a new plan needs, km, by how many marked
 * weeks are left (1 to 5): from there, +10% every third week reaches 28 km.
 */
export const EXTRA_LONG_RUN_MIN_LONGEST_KM: readonly number[] = [26, 24, 22, 20, 18];

/** Why a plan has no longer long runs although the runner asked for them. */
export type ExtraLongRunRefusal =
  | 'not_marathon'
  | 'race_too_close'
  | 'run_days'
  | 'weekly_km'
  | 'over_time'
  | 'over_share'
  | 'longest_run'
  | 'cannot_reach'
  | 'not_needed'
  | 'paused';

/** What became of the option in a built plan. Absent when the runner did not ask for it. */
export interface ExtraLongRuns {
  on: boolean;
  /** Set when `on` is false: the plan is then the same as without the option. */
  refusal?: ExtraLongRunRefusal;
  /** The reason in plain words, in the plan's units. */
  reason?: string;
}

/** The most the long run may be `weeksToRace` weeks out with the option on, metres; undefined in other weeks. */
export function extraLongRunMaxM(weeksToRace: number): number | undefined {
  if (EXTRA_LONG_RUN_WEEKS_OUT.includes(weeksToRace)) return EXTRA_LONG_RUN_MAX_M;
  if (EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT.includes(weeksToRace)) return EXTRA_LONG_RUN_BUILDUP_MAX_M;
  return undefined;
}

/** How many marked weeks a plan of `weeks` weeks can have. */
export function extraLongRunWeekCount(weeks: number): number {
  return [...EXTRA_LONG_RUN_WEEKS_OUT, ...EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT].filter(
    (w) => w <= weeks,
  ).length;
}

/** The preferences without the runner's wish for longer long runs. */
export function withoutExtraLongRuns<P extends { extraLongRuns?: boolean }>(
  preferences: P,
): Omit<P, 'extraLongRuns'> {
  const { extraLongRuns: _off, ...rest } = preferences;
  return rest;
}

/** What {@link extraLongRunRefusal} looks at before a plan is built. */
export interface ExtraLongRunCheck {
  marathon: boolean;
  weeks: number;
  runDays: number;
  recentWeeklyKm: number;
  /** How many of the last 4 weeks reached the least weekly distance; absent when the runs are not known. */
  fullWeeks?: number;
  /** A plan that has the option already: whether the runner really runs enough of it. */
  enough?: boolean;
  /** The plan's biggest week, km. */
  peakKm: number;
  /** Seconds 28 km take at the long runs' planned pace close to the race. */
  minRunSec: number;
  /** Longest run of the last 30 days, metres; 0 when none is known. */
  longestRecentM: number;
  /**
   * The rest of a plan under way: the longest run is then measured only by
   * whether the plan still reaches 28 km, not by a new plan's first step.
   */
  underWay: boolean;
  imperial: boolean;
}

const METERS_PER_MILE = 1609.344;

/** Text of a distance: whole km for a rule, one decimal where `exact`. */
function distanceText(m: number, imperial: boolean, exact = false): string {
  const n = m / (imperial ? METERS_PER_MILE : 1000);
  return `${Number(n.toFixed(exact || imperial ? 1 : 0))} ${imperial ? 'miles' : 'km'}`;
}

/**
 * Said with every marked long run, in the app, the calendar and the CLI. A watch
 * cannot show it: such a run has no steps, so there is no Garmin workout file of
 * it, and the Apple Watch ends it by its planned time, 3 hours at most.
 */
export const EXTRA_LONG_RUN_STOP = 'Stop after 3 hours, even if you have not reached the distance.';

/** Why the longer long runs go after a break, an illness or pain. */
export const EXTRA_LONG_RUNS_PAUSED =
  'After a break, illness or pain your long runs keep to the normal limits. Re-plan once you run normally again to see if longer ones still fit.';

/** Why a longer long run ahead goes back to the normal limits when the race is near. */
export const EXTRA_LONG_RUN_NEAR_RACE = `Back to the normal limits: your race is less than ${EXTRA_LONG_RUN_MIN_DAYS_OUT} days after this run.`;

/** Said with the option when it is on: the plan's distances are no promise. */
export const EXTRA_LONG_RUN_MAY_BE_SHORTER =
  'They may end up a little shorter, depending on what you really run.';

/** The plain-word reason for a refusal. */
export function extraLongRunReason(refusal: ExtraLongRunRefusal, c: ExtraLongRunCheck): string {
  const min = distanceText(EXTRA_LONG_RUN_MIN_M, c.imperial);
  switch (refusal) {
    case 'not_marathon':
      return 'Longer long runs are only for marathon plans.';
    case 'race_too_close':
      return 'The race is too close. The last of these long runs comes 3 weeks before race day.';
    case 'run_days':
      return `Longer long runs need at least ${EXTRA_LONG_RUN_MIN_RUN_DAYS} run days a week.`;
    case 'weekly_km':
      if (c.enough === false) {
        return 'You ran too little in the last 4 weeks for longer long runs.';
      }
      if (c.recentWeeklyKm >= EXTRA_LONG_RUN_MIN_WEEKLY_KM) {
        return `Longer long runs need at least ${distanceText(EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000, c.imperial)} in ${EXTRA_LONG_RUN_MIN_FULL_WEEKS} of the last ${EXTRA_LONG_RUN_HISTORY_WEEKS} weeks. You did that in ${c.fullWeeks ?? 0}.`;
      }
      return `Longer long runs need at least ${distanceText(EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000, c.imperial)} a week. You ran about ${distanceText(c.recentWeeklyKm * 1000, c.imperial, true)} a week lately.`;
    case 'over_time':
      return `${min} would take you more than ${EXTRA_LONG_RUN_MAX_SEC / 3600} hours.`;
    case 'over_share':
      return `${min} would be more than ${EXTRA_LONG_RUN_FRACTION * 100}% of your biggest week.`;
    case 'longest_run': {
      const need = distanceText(longestNeededM(c.weeks), c.imperial);
      const last =
        c.longestRecentM > 0
          ? `Your longest is ${distanceText(c.longestRecentM, c.imperial, true)}.`
          : 'There is none yet.';
      return `With ${c.weeks} weeks to go, you need a run of at least ${need} in the last 30 days. ${last}`;
    }
    case 'cannot_reach':
      return `Your long runs cannot safely grow to ${min} in time.`;
    case 'not_needed':
      return `Your plan already has long runs of ${min} or more.`;
    case 'paused':
      return EXTRA_LONG_RUNS_PAUSED;
  }
}

/** The longest recent run a new plan of `weeks` weeks needs, metres. */
function longestNeededM(weeks: number): number {
  const n = extraLongRunWeekCount(weeks);
  return (EXTRA_LONG_RUN_MIN_LONGEST_KM[n - 1] ?? Number.POSITIVE_INFINITY) * 1000;
}

/** Whether the runner runs enough a week: for a plan that has the option, against what it asked for. */
const runsEnough = (c: ExtraLongRunCheck) =>
  c.enough ??
  (c.recentWeeklyKm >= EXTRA_LONG_RUN_MIN_WEEKLY_KM &&
    (c.fullWeeks ?? EXTRA_LONG_RUN_HISTORY_WEEKS) >= EXTRA_LONG_RUN_MIN_FULL_WEEKS);

/** No decision about the option looks further back. */
const COUNTED_DAYS = 90;

/** The runs a decision about the option is made from. */
export interface ExtraLongRunsHistory {
  /** Every real run, at least of the last 30 days. */
  runs: readonly RecentRun[];
  /** The last day they cover (YYYY-MM-DD). */
  to: string;
}

/**
 * The runs that count for the option (#1219): no race, and no single run more
 * than {@link EXTRA_LONG_RUN_FAR_ABOVE} times every other run of the 30 days
 * before and after it. Only those of the last {@link COUNTED_DAYS} days before `to`.
 */
export function countedRuns(runs: readonly RecentRun[], to: string): RecentRun[] {
  const real = runs
    .filter((r) => !r.race)
    .map((run) => ({ run, ago: daysBetween(run.date, to) }))
    .filter((r) => r.ago <= COUNTED_DAYS);
  return real
    .filter((r) => {
      const others = real.filter(
        (o) => o !== r && Math.abs(o.ago - r.ago) <= SINGLE_RUN_SPIKE_WINDOW_DAYS,
      );
      const longest = Math.max(0, ...others.map((o) => o.run.distanceM));
      return r.run.distanceM <= longest * EXTRA_LONG_RUN_FAR_ABOVE;
    })
    .map((r) => r.run);
}

/**
 * The last day of the last {@link EXTRA_LONG_RUN_BREAK_DAYS} or more days in a
 * row without a run, in the 4 weeks up to `to`; undefined when there were none,
 * or no run at all is known. Days before the first known run count as days
 * without one: unknown means wait.
 */
export function lastDaysOff(
  runs: readonly Pick<RecentRun, 'date'>[],
  to: string,
): string | undefined {
  if (runs.length === 0) return undefined;
  const before = addDays(to, -EXTRA_LONG_RUN_HISTORY_WEEKS * 7);
  const days = runs.map((r) => toDateKey(r.date)).filter((d) => d > before && d <= to);
  let last: string | undefined;
  let previous = before;
  for (const day of [...days.sort(), addDays(to, 1)]) {
    if (daysBetween(previous, day) > EXTRA_LONG_RUN_BREAK_DAYS) last = addDays(day, -1);
    previous = day;
  }
  return last;
}

/** The last day without a longer long run after the days off in `h` ({@link lastDaysOff}), when there were any. */
export function waitAfterDaysOff(h: ExtraLongRunsHistory): string | undefined {
  const last = lastDaysOff(h.runs, h.to);
  return last && addDays(last, EXTRA_LONG_RUN_WAIT_DAYS);
}

/** What the last 4 weeks of `h` say about the option. */
export function extraLongRunEvidence(h: ExtraLongRunsHistory): {
  counted: RecentRun[];
  /** The mean week of the runs that count, km. */
  weeklyKm: number;
  fullWeeks: number;
  /** The share of the running that counts, 0-1. */
  share: number;
} {
  const counted = countedRuns(h.runs, h.to);
  // A day without a run yet is not over.
  const to = h.runs.some((r) => r.date === h.to) ? h.to : addDays(h.to, -1);
  const metres = (runs: readonly RecentRun[], from: number, until: number) =>
    runs.reduce((t, r) => {
      const ago = daysBetween(r.date, to);
      return ago >= from && ago < until ? t + r.distanceM : t;
    }, 0);
  const days = EXTRA_LONG_RUN_HISTORY_WEEKS * 7;
  const all = metres(h.runs, 0, days);
  const real = metres(counted, 0, days);
  const weeks = Array.from({ length: EXTRA_LONG_RUN_HISTORY_WEEKS }, (_, i) =>
    metres(counted, i * 7, i * 7 + 7),
  );
  return {
    counted,
    weeklyKm: Number((real / 1000 / EXTRA_LONG_RUN_HISTORY_WEEKS).toFixed(1)),
    fullWeeks: weeks.filter((m) => m >= EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000).length,
    share: all > 0 ? real / all : 1,
  };
}

/**
 * Why this runner cannot have longer long runs, before a plan is built, or
 * undefined. Passing is not enough: the built plan must also reach 28 km.
 */
export function extraLongRunRefusal(c: ExtraLongRunCheck): ExtraLongRunRefusal | undefined {
  if (!c.marathon) return 'not_marathon';
  if (extraLongRunWeekCount(c.weeks) === 0) return 'race_too_close';
  if (c.runDays < EXTRA_LONG_RUN_MIN_RUN_DAYS) return 'run_days';
  if (!runsEnough(c)) return 'weekly_km';
  if (c.minRunSec > EXTRA_LONG_RUN_MAX_SEC) return 'over_time';
  // A plan that has the option keeps it from a shorter run on, which its own weeks decide.
  if (c.enough === undefined && c.peakKm * 1000 * EXTRA_LONG_RUN_FRACTION < EXTRA_LONG_RUN_MIN_M) {
    return 'over_share';
  }
  if (c.longestRecentM < (c.underWay ? 1 : longestNeededM(c.weeks))) return 'longest_run';
  return undefined;
}
