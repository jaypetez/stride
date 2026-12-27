/**
 * Daniels' 2Q marathon programme (PLAN-024, DRF4 ch. 16, Table 16.3): the
 * marathon-only rules {@link buildDanielsPlan} uses. Pure and deterministic;
 * every number is computed here, in code.
 *
 * - **2Q weeks.** Two quality sessions a week. Q1 sits in the long-run slot
 *   (Sunday or the race day-of-week) and rotates M run -> T-L-T -> steady long
 *   E on a 3-week cycle; Q2 sits mid-week and rotates T -> I+R -> T. The 18
 *   template weeks count down to race day; a shorter plan takes the last N of
 *   them after a phase-I-style base when the runner lacks 6 weeks of running.
 * - **Weekly distance.** A fraction of the peak P, 0.8–1.0 P (DRF4 ch. 16).
 * - **Long run** (Fokkema et al. 2020, Scand J Med Sci Sports 30:1692-704: a
 *   longest run under 25 km cost 13.4 min against 30–35 km; over 35 km gave
 *   no measurable gain; DRF4 ch. 4: never over 150 min): aim for 32 km, never
 *   over 35 km or 150 min, with the PLAN-012 share cap and the PLAN-013 spike
 *   rule still binding. The latest few long-E weeks may reach 30 km; the last
 *   is 3–4 weeks before race day.
 * - **Training VDOT** (DRF4 ch. 16): the first third of the 18 weeks trains at
 *   min(current, goal − 2), each later third +1, never above the current VDOT
 *   (a race proves more; PLAN-032 handles mid-plan races).
 */
import type { DanielsAllocationOptions } from './season';
import { MARATHON_WEEK_MAX_FRACTION, MARATHON_WEEK_MIN_FRACTION } from './season';

/** Weeks of Daniels' 2Q template, counted down to race day (DRF4 ch. 16, Table 16.3). */
export const MARATHON_2Q_WEEKS = 18;
/** Weeks of regular running the 2Q programme assumes (DRF4 ch. 16: "at least 6 weeks"). */
export const MARATHON_2Q_MIN_RUNNING_WEEKS = 6;
/**
 * Engineering default: phase-I-style base weeks before the 2Q weeks when the
 * runner lacks {@link MARATHON_2Q_MIN_RUNNING_WEEKS} weeks of running (the
 * PLAN-024 backlog default; DRF4 ch. 10 gives phase I 3 weeks in its shortest
 * seasons).
 */
export const MARATHON_MIN_BASE_WEEKS = 3;
/** Base weeks after a break of 4+ weeks (DRF4 ch. 10: phase I lasts 4–6 weeks after a break). */
export const MARATHON_BASE_WEEKS_AFTER_BREAK = 4;

/** What Q1 (the long-run slot) holds: an M run, a T-L-T session, or a steady long E run. */
export type MarathonQ1 = 'M' | 'TLT' | 'long';
/** What Q2 (mid-week) holds: a T session or an I+R combination. */
export type MarathonQ2 = 'T' | 'IR';

/** Q1's 3-week rotation, from 18 weeks to go (DRF4 ch. 16, Table 16.3: weeks 18, 17, 16). */
export const MARATHON_Q1_ROTATION: readonly MarathonQ1[] = ['M', 'TLT', 'long'];
/** Q2's 3-week rotation, from 18 weeks to go (DRF4 ch. 16, Table 16.3: weeks 18, 17, 16). */
export const MARATHON_Q2_ROTATION: readonly MarathonQ2[] = ['T', 'IR', 'T'];

/**
 * Engineering default: each 2Q week's distance as a fraction of the peak, by
 * Q1 (within Daniels' 0.8–1.0 P, DRF4 ch. 16, which prints a fraction per week
 * that Stride does not reproduce). The T-L-T week is the lighter week, so every
 * 3-week cycle has a deload of at least 15% (the PLAN-013 deload cadence); the
 * M-run and long-run weeks are full weeks, so the long run has the most room
 * under its 25–30% share of the week.
 */
export const MARATHON_2Q_WEEK_FRACTION: Readonly<Record<MarathonQ1, number>> = {
  M: MARATHON_WEEK_MAX_FRACTION,
  TLT: MARATHON_WEEK_MIN_FRACTION,
  long: MARATHON_WEEK_MAX_FRACTION,
};

/** Library ids of the 2Q sessions (DRF4 ch. 4 combination workouts, as Table 16.3 uses them). */
export const MARATHON_2Q_SESSIONS = {
  /** Week 18's Q1: 3 E + 4 M + 1 T + 1 M + 2 E (miles). */
  mt: 'COMBO-MT',
  /** Q1 split M, for 114 km/week and up. */
  splitM: 'COMBO-SPLITM',
  /** Week 17's Q1: T-L-T. */
  tlt: 'COMBO-TLT',
  /** Week 17's Q2: I + R. */
  ir: 'COMBO-IR',
} as const;
/** From this weekly volume the M week's combination is the split M run (the library's bracket). */
export const MARATHON_SPLIT_M_FROM_KM = 114;

/** Fokkema et al. 2020: a longest run of 30–35 km beat < 25 km by 13.4 min. */
export const MARATHON_LONG_RUN_MIN_M = 30_000;
/** Fokkema et al. 2020: over 35 km gave no measurable gain, so never longer. */
export const MARATHON_LONG_RUN_MAX_M = 35_000;
/** Engineering default: the long run aims for 32 km, inside Fokkema's 30–35 km. */
export const MARATHON_LONG_RUN_TARGET_M = 32_000;
/**
 * Engineering default (weak evidence): runs of 30 km or more in the last 12
 * weeks, the last one 3–4 weeks before race day. Bounds 2–5 (PLAN-024).
 */
export const MARATHON_LONG_30K_COUNT = 3;
export const MARATHON_LONG_30K_COUNT_MIN = 2;
export const MARATHON_LONG_30K_COUNT_MAX = 5;
/** The 30 km runs fall in the last this-many weeks (PLAN-024). */
export const MARATHON_LONG_30K_WINDOW_WEEKS = 12;
/** The last 30 km run comes at least this many weeks before race day (PLAN-024: 3–4 weeks). */
export const MARATHON_LONG_30K_LAST_MIN_WEEKS_OUT = 3;
/** Fokkema et al. 2020: a longest run under 25 km in the final weeks is a readiness warning. */
export const MARATHON_READINESS_LONG_RUN_M = 25_000;
/** The final weeks the readiness check looks at (PLAN-024: 10 weeks). */
export const MARATHON_READINESS_WINDOW_WEEKS = 10;

/** Training VDOT starts this far below the goal marathon VDOT (DRF4 ch. 16). */
export const MARATHON_GOAL_VDOT_OFFSET = 2;
/** Training VDOT rises this much each third of the 18 weeks (DRF4 ch. 16). */
export const MARATHON_VDOT_STEP = 1;
/** Weeks in each third of the 2Q template (18 / 3). */
export const MARATHON_VDOT_THIRD_WEEKS = 6;

/**
 * Engineering default: from this peak weekly km a marathoner is in the
 * performance tier (PLAN-024 volume advisories; the low-volume line is
 * `FUSION_LOW_VOLUME_KM`, 40 km/week, in science/marathon.ts).
 */
export const MARATHON_PERFORMANCE_TIER_KM = 65;

/** One 2Q week: its Q1, Q2 and share of the peak. */
export interface Marathon2QWeek {
  /** Weeks to race day: 1 is race week. */
  weeksToRace: number;
  q1: MarathonQ1;
  q2: MarathonQ2;
  /** Planned distance as a fraction of the peak ({@link MARATHON_2Q_WEEK_FRACTION}). */
  fraction: number;
}

/**
 * The 2Q week `weeksToRace` weeks out (1 = race week). Week 18 is the first
 * week of the template; the rotations keep their 3-week cycle for any week.
 *
 * With `extraLongRuns` (#1219) the M run week and the lighter T-L-T week swap
 * places, so the week after each long run week is the lighter one.
 */
export function marathon2QWeek(weeksToRace: number, extraLongRuns = false): Marathon2QWeek {
  if (!Number.isInteger(weeksToRace) || weeksToRace < 1) {
    throw new RangeError(`weeksToRace must be a positive integer, got ${weeksToRace}`);
  }
  const turn = (((MARATHON_2Q_WEEKS - weeksToRace) % 3) + 3) % 3;
  const k = extraLongRuns && turn < 2 ? 1 - turn : turn;
  const q1 = MARATHON_Q1_ROTATION[k] as MarathonQ1;
  return {
    weeksToRace,
    q1,
    q2: MARATHON_Q2_ROTATION[k] as MarathonQ2,
    fraction: MARATHON_2Q_WEEK_FRACTION[q1],
  };
}

/**
 * Base weeks before the 2Q weeks: the weeks beyond the 18-week template, and
 * at least {@link MARATHON_MIN_BASE_WEEKS} (4 after a break) when the runner
 * lacks 6 weeks of running (`entry` without `skipPhaseI` / `startAtIII`).
 * Never the whole plan: at least one 2Q week (race week) is left.
 */
export function marathonBaseWeeks(weeks: number, entry: DanielsAllocationOptions = {}): number {
  if (!Number.isInteger(weeks) || weeks < 1) {
    throw new RangeError(`weeks must be a positive integer, got ${weeks}`);
  }
  const fromBreak = entry.returningFromBreak === true;
  const trained = !fromBreak && (entry.skipPhaseI === true || entry.startAtIII === true);
  const min = fromBreak ? MARATHON_BASE_WEEKS_AFTER_BREAK : trained ? 0 : MARATHON_MIN_BASE_WEEKS;
  return Math.min(weeks - 1, Math.max(weeks - MARATHON_2Q_WEEKS, min));
}

const round1 = (x: number) => Number(x.toFixed(1));

/**
 * Training VDOT `weeksToRace` weeks out (DRF4 ch. 16): weeks 18–13 (and any
 * week further out) min(current, goal − 2); weeks 12–7 one more; weeks 6–1
 * one more again; never above `currentVdot`. Without a goal VDOT the goal is
 * the current VDOT. Rounded to 0.1.
 */
export function marathonTrainingVdot(
  weeksToRace: number,
  currentVdot: number,
  goalVdot?: number,
): number {
  if (!Number.isInteger(weeksToRace) || weeksToRace < 1) {
    throw new RangeError(`weeksToRace must be a positive integer, got ${weeksToRace}`);
  }
  const goal = goalVdot !== undefined && goalVdot > 0 ? goalVdot : currentVdot;
  const start = Math.min(currentVdot, goal - MARATHON_GOAL_VDOT_OFFSET);
  const thirds =
    weeksToRace > 2 * MARATHON_VDOT_THIRD_WEEKS
      ? 0
      : weeksToRace > MARATHON_VDOT_THIRD_WEEKS
        ? 1
        : 2;
  return round1(Math.min(currentVdot, start + thirds * MARATHON_VDOT_STEP));
}

/** The 30 km run count, clamped to {@link MARATHON_LONG_30K_COUNT_MIN}–{@link MARATHON_LONG_30K_COUNT_MAX}. */
export function marathonLong30kCount(count?: number): number {
  if (count === undefined || !Number.isFinite(count)) return MARATHON_LONG_30K_COUNT;
  return Math.min(
    MARATHON_LONG_30K_COUNT_MAX,
    Math.max(MARATHON_LONG_30K_COUNT_MIN, Math.round(count)),
  );
}

/**
 * The weeks-to-race of the long-E weeks whose long run may reach 30 km: the
 * latest `count` long-E weeks of the rotation at least
 * {@link MARATHON_LONG_30K_LAST_MIN_WEEKS_OUT} + 1 weeks out (so the last one
 * is 3–4 weeks before race day), within the plan's 2Q weeks.
 */
export function marathonLong30kWeeks(twoQWeeks: number, count = MARATHON_LONG_30K_COUNT): number[] {
  const out: number[] = [];
  for (let w = MARATHON_LONG_30K_LAST_MIN_WEEKS_OUT + 1; w <= twoQWeeks; w++) {
    if (out.length >= count) break;
    if (marathon2QWeek(w).q1 === 'long') out.push(w);
  }
  return out;
}

/** The plan's volume tier (PLAN-024 advisories). */
export type MarathonVolumeTier = 'low' | 'standard' | 'performance';

export function marathonVolumeTier(peakKm: number, lowVolumeKm: number): MarathonVolumeTier {
  if (peakKm < lowVolumeKm) return 'low';
  return peakKm >= MARATHON_PERFORMANCE_TIER_KM ? 'performance' : 'standard';
}
