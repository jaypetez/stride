/**
 * Distance-specific progressive taper and Daniels race week (PLAN-022).
 *
 * Evidence:
 * - Bosquet et al. 2007 (Med Sci Sports Exerc 39:1358-65): a ~2-week taper
 *   that cuts volume 41–60% and keeps intensity and frequency.
 * - Wang et al. 2023 (PLoS One 18:e0282838, endurance only): 8–14 days best,
 *   −41–60% volume best, progressive beats step, keep intensity and frequency.
 * - Smyth & Lawlor 2021 (158,117 marathoners): a strict 3-week taper was
 *   ≈ 5.5 min faster.
 * - Houmard 1994: a 7-day taper improved 5 km.
 * - J. Daniels, *Daniels' Running Formula*, 4th ed. (DRF4) ch. 8, 10, 13, 15,
 *   16 for the race week.
 *
 * Volume is distance-first (the sum of the sessions' `targetDistanceM`, race
 * excluded). Every number is computed here; nothing reads the clock.
 */
import type {
  PlanDay,
  PlanWeek,
  RaceDistance,
  SimpleStep,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';
import { danielsPaces } from '../science/daniels';
import { easyDaysBeforeRace } from '../science/daniels-adjust';
import { addDays } from '../science/dates';
import {
  predictRaceTimeSec,
  thresholdSpeedFromVdot,
  vdotFromThresholdSpeed,
} from '../science/vdot';
import {
  CAP_TOLERANCE_M,
  danielsVolumeCaps,
  STRIDE_MAX_SEC,
  trimSessionToCaps,
} from './guardrail-daniels';
import {
  carryPaceAnchors,
  makeSession,
  QUALITY_TYPES,
  rescaleSession,
  resolveRaceDistanceM,
  thresholdFromSession,
  weekDistanceM,
} from './planner';
import { describeSteps, sessionTotals, withSteps } from './steps';

const METERS_PER_MILE = 1609.344;

/** The four taper classes. A custom distance is classed by {@link taperDistanceClass}. */
export type TaperDistance = '5k' | '10k' | 'half' | 'marathon';

/** A goal ("A") race gets 3 easy days before it, an ordinary race 2 (DRF4 ch. 11, 13, 16). */
export type RaceImportance = 'goal' | 'ordinary';

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

/**
 * Taper length in days for 5k, 10k and half. Engineering defaults (weak
 * evidence for these distances): Houmard 1994 (7 days improved 5 km) for the
 * 5k; 10k 10 days within 7–10; half 14 days within 10–14 (Bosquet 2007, Wang
 * 2023: 8–14 days best).
 */
export const TAPER_LENGTH_DAYS: Readonly<Record<Exclude<TaperDistance, 'marathon'>, number>> = {
  '5k': 7,
  '10k': 10,
  half: 14,
};
/** Marathon taper after a block of >= {@link MARATHON_LONG_BLOCK_MIN_WEEKS} weeks (Smyth & Lawlor 2021). */
export const MARATHON_TAPER_DAYS_LONG_BLOCK = 21;
/** Marathon taper after a shorter block (Bosquet 2007: ~2 weeks). */
export const MARATHON_TAPER_DAYS_SHORT_BLOCK = 14;
/**
 * Engineering default: a block this long earns the 3-week marathon taper
 * (Smyth & Lawlor 2021 studied full marathon builds; a shorter block has
 * less fatigue to shed).
 */
export const MARATHON_LONG_BLOCK_MIN_WEEKS = 12;
/** A taper is never longer than this (Smyth & Lawlor 2021: 3 weeks; Wang 2023). */
export const TAPER_MAX_DAYS = 21;

/**
 * Per-week volume cuts vs the reference, by taper weeks, the last entry being
 * race week (race excluded). Engineering defaults that put the mean inside
 * Bosquet's −41–60% and keep the taper progressive (Wang 2023: progressive >
 * step): 3 weeks −25/−45/−60%, 2 weeks −40/−60%, 1 week −50%.
 */
export const TAPER_WEEKLY_CUTS: Readonly<Record<1 | 2 | 3, readonly number[]>> = {
  1: [0.5],
  2: [0.4, 0.6],
  3: [0.25, 0.45, 0.6],
};
/** Bosquet 2007: the mean taper volume is 41–60% below the reference. */
export const TAPER_MEAN_CUT_MIN = 0.41;
export const TAPER_MEAN_CUT_MAX = 0.6;
/** Quality sessions keep their paces and lose 40–60% of their work (Bosquet 2007; Wang 2023). */
export const TAPER_QUALITY_CUT_MIN = 0.4;
export const TAPER_QUALITY_CUT_MAX = 0.6;
/** Keep at least this share of the normal runs per week (Bosquet 2007: frequency kept; engineering default 80%). */
export const TAPER_MIN_RUN_FREQUENCY = 0.8;
/** Engineering default: the reference volume is the mean of this many last non-deload weeks. */
export const TAPER_REFERENCE_WEEKS = 2;
/**
 * Engineering default: each taper week is at least this much below the week
 * before it, so the taper never rebounds (e.g. after a deload week).
 */
export const TAPER_MIN_STEP_CUT = 0.05;
/**
 * Engineering default: in a taper week the long run is at most this share of
 * the week's minutes, inside the plan guardrail's 45% (`LONG_RUN_MAX_FRACTION`).
 */
export const TAPER_LONG_SHARE_MAX = 0.4;
/** Engineering default: a shortened taper run never drops below this many minutes. */
export const TAPER_MIN_RUN_MIN = 10;
/** 5k/10k: the long run is at most 90 min in any of the last 4 weeks before an important race (DRF4 ch. 13). */
export const SHORT_RACE_LONG_RUN_CAP_MIN = 90;
/** ...for this many weeks before the race (DRF4 ch. 13). */
export const SHORT_RACE_LONG_RUN_CAP_WEEKS = 4;
/** Half/15K–30K race week: day −6 is two-thirds of the normal long run (DRF4 ch. 15). */
export const HALF_RACE_WEEK_LONG_FRACTION = 2 / 3;
/** Engineering default: the race-week Q is at most this share of the race week's volume (reps drop first). */
export const RACE_WEEK_Q_MAX_SHARE = 0.5;
/** Engineering default: then the Q's warm-up and cool-down shrink, to no less than this share. */
export const RACE_WEEK_Q_MIN_EASY_FRACTION = 0.25;
/**
 * Engineering default: race week keeps at least this many runs besides the
 * race, because the plan guardrail's long-run share (45% of the week) cannot
 * hold with fewer. A runner who normally runs less gets short E runs.
 */
export const RACE_WEEK_MIN_RUNS = 3;
/**
 * Engineering default: around days the athlete cannot run, race week shrinks
 * rather than lengthening its easy runs ({@link applyTaper}), but not below
 * this cut (just inside the guardrail's 70%). The marathon can go below it:
 * there Daniels' printed minutes win ({@link RaceWeek.eMinutesAreMaxima}), and
 * its one free rest day, 2 days out, takes only a short run (ch. 16: 0–20 min).
 */
export const RACE_WEEK_MAX_CUT = 0.68;
/** Even then, no easy run the day before the race grows past this (DRF4 ch. 16: 20–30 min). */
export const RACE_EVE_RUN_MAX_MIN = 30;
/** An easy run the day before the race where the full race week has none (DRF4 ch. 16: 20–30 min, midpoint). */
export const RACE_EVE_RUN_MIN = 25;
/** Steps of 10% by which that floor may lift the size of the easy runs. */
const RACE_WEEK_LIFT_STEPS = 40;
/** Rounds of {@link shrinkFactors}, which converge by a fifth or more each. */
const SHRINK_PASSES = 60;
/**
 * Race-week Q warm-up and cool-down in miles of E: DRF4 ch. 16's marathon Q2
 * ("2 E + 5 × 800 T w/2 min + 1 E"); for the other distances an engineering
 * default borrowed from it.
 */
export const RACE_WEEK_Q_WARMUP_MI = 2;
export const RACE_WEEK_Q_COOLDOWN_MI = 1;
/**
 * Engineering default: custom distances are classed by these upper bounds
 * (metres): up to 7.5 km a 5k, below 15 km a 10k, up to 30 km a half (DRF4
 * ch. 15 groups 15K–30K with the half), longer a marathon.
 */
export const TAPER_CLASS_MAX_M = { '5k': 7500, '10k': 15_000, half: 30_000 } as const;

// ---------------------------------------------------------------------------
// Length and cuts
// ---------------------------------------------------------------------------

/** The taper class of a race distance, or of a distance in metres ({@link TAPER_CLASS_MAX_M}). */
export function taperDistanceClass(distance: RaceDistance | number): TaperDistance {
  if (typeof distance === 'string' && distance !== 'custom') return distance;
  const m = typeof distance === 'number' ? distance : resolveRaceDistanceM({ distance: 'custom' });
  if (!Number.isFinite(m) || m <= 0) {
    throw new RangeError(`taperDistanceClass: distance must be positive metres, got ${m}`);
  }
  if (m <= TAPER_CLASS_MAX_M['5k']) return '5k';
  if (m < TAPER_CLASS_MAX_M['10k']) return '10k';
  if (m <= TAPER_CLASS_MAX_M.half) return 'half';
  return 'marathon';
}

function checkBlockWeeks(blockWeeks: number): void {
  if (!Number.isInteger(blockWeeks) || blockWeeks < 1) {
    throw new RangeError(`blockWeeks must be a positive integer, got ${blockWeeks}`);
  }
}

/**
 * Taper length in days: 5k 7, 10k 10, half 14, marathon 21 when the block is
 * >= 12 weeks else 14; never above {@link TAPER_MAX_DAYS}, nor longer than the
 * block itself.
 */
export function taperLengthDays(distance: RaceDistance | number, blockWeeks: number): number {
  checkBlockWeeks(blockWeeks);
  const cls = taperDistanceClass(distance);
  const days =
    cls === 'marathon'
      ? blockWeeks >= MARATHON_LONG_BLOCK_MIN_WEEKS
        ? MARATHON_TAPER_DAYS_LONG_BLOCK
        : MARATHON_TAPER_DAYS_SHORT_BLOCK
      : TAPER_LENGTH_DAYS[cls];
  return Math.min(days, TAPER_MAX_DAYS, blockWeeks * 7);
}

/** Plan weeks a taper of `lengthDays` touches: `ceil(lengthDays / 7)`, 1–3. */
export function taperWeekCount(lengthDays: number): 1 | 2 | 3 {
  return Math.min(3, Math.max(1, Math.ceil(lengthDays / 7))) as 1 | 2 | 3;
}

/** One taper week's share of the taper. */
export interface TaperWeekCut {
  /** 1-based index within the taper; the last is race week. */
  index: number;
  /** Days of this week inside the taper window (the first week may be partial). */
  taperDays: number;
  /** The table cut ({@link TAPER_WEEKLY_CUTS}) for the taper days. */
  cut: number;
  /**
   * The cut applied to the whole week: `cut * taperDays / 7`. A partial week
   * spreads its cut over all 7 days so no single day jumps.
   */
  weekCut: number;
}

/**
 * The per-week cuts of a taper of `lengthDays`. The window-weighted mean of
 * `cut` (by `taperDays`) is the taper's mean cut.
 */
export function taperWeekCuts(lengthDays: number): TaperWeekCut[] {
  if (!Number.isInteger(lengthDays) || lengthDays < 1 || lengthDays > TAPER_MAX_DAYS) {
    throw new RangeError(`lengthDays must be an integer in [1, ${TAPER_MAX_DAYS}]`);
  }
  const n = taperWeekCount(lengthDays);
  const cuts = TAPER_WEEKLY_CUTS[n];
  return cuts.map((cut, i) => {
    const taperDays = i === 0 ? lengthDays - 7 * (n - 1) : 7;
    return { index: i + 1, taperDays, cut, weekCut: (cut * taperDays) / 7 };
  });
}

// ---------------------------------------------------------------------------
// Race week (DRF4 ch. 8, 10, 13, 15, 16)
// ---------------------------------------------------------------------------

/** The race-week quality session: reps at T with a jog, plus E warm-up and cool-down. */
export interface RaceWeekWorkout {
  reps: number;
  repDistanceM: number;
  recoverySec: number;
  warmupM: number;
  cooldownM: number;
  title: string;
}

/** One day of a race week, counted back from the race (0 = race day). */
export interface RaceWeekDay {
  daysOut: number;
  kind: 'E' | 'L' | 'Q' | 'rest' | 'race';
  /** E days: the day's minutes (see {@link RaceWeek.eMinutesAreMaxima}). */
  minutes?: number;
  /** L days: the share of the athlete's normal long run. */
  longFraction?: number;
  /** Q days: the session. */
  workout?: RaceWeekWorkout;
  source: string;
}

export interface RaceWeek {
  distance: TaperDistance;
  importance: RaceImportance;
  /** Days, furthest from the race first; the last is the race. */
  days: RaceWeekDay[];
  /** Days between the last quality session and the race. */
  lastQDaysOut: number;
  /** Non-quality days between the last Q and the race. */
  easyDaysBeforeRace: number;
  /**
   * True when E minutes are Daniels' printed minutes and so a ceiling
   * (marathon, DRF4 ch. 16); false when they are engineering-default weights
   * that scale to the week's volume.
   */
  eMinutesAreMaxima: boolean;
  /** E runs kept on days the athlete cannot run, see {@link raceWeekAround}. */
  runsOnDaysOff?: number;
}

const mileT = (reps: number, src: string): RaceWeekWorkout => ({
  reps,
  repDistanceM: METERS_PER_MILE,
  recoverySec: 120,
  warmupM: RACE_WEEK_Q_WARMUP_MI * METERS_PER_MILE,
  cooldownM: RACE_WEEK_Q_COOLDOWN_MI * METERS_PER_MILE,
  title: `${src}: ${reps} × 1 mile T w/2 min`,
});

/** DRF4 ch. 16, marathon race week (2Q programme). */
const MARATHON_RACE_WEEK: RaceWeekDay[] = [
  { daysOut: 7, kind: 'E', minutes: 90, source: 'DRF4 ch. 16' },
  { daysOut: 6, kind: 'E', minutes: 60, source: 'DRF4 ch. 16' },
  {
    daysOut: 5,
    kind: 'Q',
    workout: {
      reps: 5,
      repDistanceM: 800,
      recoverySec: 120,
      warmupM: RACE_WEEK_Q_WARMUP_MI * METERS_PER_MILE,
      cooldownM: RACE_WEEK_Q_COOLDOWN_MI * METERS_PER_MILE,
      title: 'Race-week Q2: 2 mi E + 5 × 800 m T w/2 min + 1 mi E',
    },
    source: 'DRF4 ch. 16',
  },
  { daysOut: 4, kind: 'E', minutes: 50, source: 'DRF4 ch. 16' },
  // DRF4 ch. 16: 30–40 min -> the midpoint.
  { daysOut: 3, kind: 'E', minutes: 35, source: 'DRF4 ch. 16 (30–40 min, midpoint)' },
  // DRF4 ch. 16: 0–20 min -> 0, which keeps the weekly rest day the guardrail requires.
  { daysOut: 2, kind: 'rest', source: 'DRF4 ch. 16 (0–20 min, lower bound)' },
  // DRF4 ch. 16: 20–30 min -> the midpoint.
  { daysOut: 1, kind: 'E', minutes: 25, source: 'DRF4 ch. 16 (20–30 min, midpoint)' },
];

const ENG = 'engineering default';

/**
 * Engineering default: relative minutes of the half's race-week E days,
 * furthest from the race first (DRF4 ch. 15 sets only −6 and −3). They scale
 * to the race week's volume.
 */
export const HALF_RACE_WEEK_E_MINUTES: readonly number[] = [40, 30, 20];
/**
 * Engineering default: relative minutes of the 5k/10k race-week E days,
 * furthest from the race first (DRF4 ch. 13 sets only the last Q). They scale
 * to the race week's volume.
 */
export const SHORT_RACE_WEEK_E_MINUTES: readonly number[] = [50, 40, 30, 20];

/** DRF4 ch. 15: −6 two-thirds of normal L, −3 3 × 1 mile T w/2 min; the other days are engineering defaults. */
function halfRaceWeek(qDaysOut: number): RaceWeekDay[] {
  const eDays = [4, 3, 2, 1].filter((d) => d !== qDaysOut);
  const eMinutes = HALF_RACE_WEEK_E_MINUTES;
  const days: RaceWeekDay[] = [
    {
      daysOut: 6,
      kind: 'L',
      longFraction: HALF_RACE_WEEK_LONG_FRACTION,
      source: 'DRF4 ch. 15',
    },
    { daysOut: 5, kind: 'rest', source: ENG },
    ...eDays.map(
      (daysOut, i): RaceWeekDay => ({ daysOut, kind: 'E', minutes: eMinutes[i], source: ENG }),
    ),
    { daysOut: qDaysOut, kind: 'Q', workout: mileT(3, 'Race-week Q'), source: 'DRF4 ch. 15' },
  ];
  return days.sort((a, b) => b.daysOut - a.daysOut);
}

/** DRF4 ch. 13: the last Q 3–5 days out (3 × 1 mile T w/2 min); the E days are engineering defaults. */
function shortRaceWeek(qDaysOut: number): RaceWeekDay[] {
  // The rest day sits just before the Q.
  const restDay = qDaysOut + 1;
  const eDays = [6, 5, 4, 3, 2, 1].filter((d) => d !== qDaysOut && d !== restDay);
  const eMinutes = SHORT_RACE_WEEK_E_MINUTES;
  const days: RaceWeekDay[] = [
    ...eDays.map(
      (daysOut, i): RaceWeekDay => ({ daysOut, kind: 'E', minutes: eMinutes[i], source: ENG }),
    ),
    { daysOut: restDay, kind: 'rest', source: ENG },
    { daysOut: qDaysOut, kind: 'Q', workout: mileT(3, 'Race-week Q'), source: 'DRF4 ch. 13' },
  ];
  return days.sort((a, b) => b.daysOut - a.daysOut);
}

/** Daniels' last Q for the half and 5k/10k: 3 days out (DRF4 ch. 13, 15). */
export const RACE_WEEK_LAST_Q_DAYS_OUT = 3;

/**
 * The race week for a distance (DRF4 ch. 8, 10, 13, 15, 16), as days counted
 * back from the race:
 *
 * - marathon (2Q): −7 90 min E, −6 60 E, −5 Q2 (2 mi E + 5 × 800 m T w/2 min +
 *   1 mi E), −4 50 E, −3 35 E (30–40), −2 rest (0–20), −1 25 E (20–30);
 * - half / 15K–30K: −6 two-thirds of the normal long run, −3 3 × 1 mile T w/2 min;
 * - 5k/10k: 3 × 1 mile T w/2 min 3 days out.
 *
 * The last Q moves earlier when the race needs more easy days before it
 * (`easyDaysBeforeRace`: 2 ordinary, 3 goal), so a goal half or 5k/10k has
 * its Q 4 days out. Every week has one rest day.
 */
export function raceWeek(
  distance: RaceDistance | number,
  importance: RaceImportance = 'goal',
): RaceWeek {
  const cls = taperDistanceClass(distance);
  const needEasy = easyDaysBeforeRace({ important: importance === 'goal' });
  let days: RaceWeekDay[];
  if (cls === 'marathon') {
    days = MARATHON_RACE_WEEK.map((d) => ({ ...d }));
  } else {
    const qDaysOut = Math.max(RACE_WEEK_LAST_Q_DAYS_OUT, needEasy + 1);
    days = cls === 'half' ? halfRaceWeek(qDaysOut) : shortRaceWeek(qDaysOut);
  }
  days.push({ daysOut: 0, kind: 'race', source: 'goal race' });
  const lastQDaysOut = Math.min(...days.filter((d) => d.kind === 'Q').map((d) => d.daysOut));
  return {
    distance: cls,
    importance,
    days,
    lastQDaysOut,
    easyDaysBeforeRace: lastQDaysOut - 1,
    eMinutesAreMaxima: cls === 'marathon',
  };
}

/** The `source` of a race week's rest day the athlete cannot run on. */
const DAY_OFF = 'unavailable day';

/** Daniels' window for the last Q before a race, in days out (DRF4 ch. 13: 3–5). */
export const RACE_WEEK_Q_DAYS_OUT = { min: 3, max: 5 } as const;

/**
 * The race week around the days the athlete cannot run (#1163): those days are
 * off. A Q on one of them moves to the nearest free day
 * {@link RACE_WEEK_Q_DAYS_OUT} days out (the earlier one on a tie, so the
 * race keeps its easy days), in place of that day's E run, but never to the
 * day after the race-week long run; without such a day the week has no Q. The
 * week keeps {@link RACE_WEEK_MIN_RUNS} runs (`minRuns`): a free rest day
 * takes a short E run first, and only then does an E run stay on an
 * unavailable day (`runsOnDaysOff`), which the week's focus says.
 */
export function raceWeekAround(
  rw: RaceWeek,
  unavailablePlanDays: readonly number[],
  minRuns = RACE_WEEK_MIN_RUNS,
): RaceWeek {
  const off = new Set(unavailablePlanDays.map((day) => 7 - day).filter((out) => out > 0));
  if (off.size === 0) return rw;
  const q = rw.days.find((d) => d.kind === 'Q');
  let qDaysOut = q?.daysOut;
  if (q && off.has(q.daysOut)) {
    const { min, max } = RACE_WEEK_Q_DAYS_OUT;
    const afterLong = (out: number) =>
      !off.has(out + 1) && rw.days.some((d) => d.daysOut === out + 1 && d.kind === 'L');
    qDaysOut = rw.days
      .map((d) => d.daysOut)
      .filter((out) => out >= min && out <= max && !off.has(out) && !afterLong(out))
      .sort((a, b) => Math.abs(a - q.daysOut) - Math.abs(b - q.daysOut) || b - a)[0];
  }
  const days = rw.days.map((d): RaceWeekDay => {
    if (q && d.daysOut === qDaysOut) return { ...q, daysOut: d.daysOut };
    if (off.has(d.daysOut) || d.kind === 'Q') {
      return { daysOut: d.daysOut, kind: 'rest', source: DAY_OFF };
    }
    return d;
  });
  const minutes = Math.min(...rw.days.flatMap((d) => (d.kind === 'E' ? [d.minutes ?? 0] : [])));
  let runsOnDaysOff = 0;
  // Furthest from the race first; only the race week itself (day -6 on) counts.
  for (const onDayOff of [false, true]) {
    days.forEach((d, i) => {
      const runs = days.filter((x) => x.daysOut <= 6 && x.kind !== 'rest' && x.kind !== 'race');
      if (runs.length >= minRuns) return;
      if (d.kind !== 'rest' || d.daysOut > 6 || off.has(d.daysOut) !== onDayOff) return;
      days[i] = { daysOut: d.daysOut, kind: 'E', minutes, source: ENG };
      if (onDayOff) runsOnDaysOff++;
    });
  }
  const lastQDaysOut = qDaysOut ?? rw.lastQDaysOut;
  return {
    ...rw,
    days,
    lastQDaysOut,
    easyDaysBeforeRace: lastQDaysOut - 1,
    ...(runsOnDaysOff > 0 ? { runsOnDaysOff } : {}),
  };
}

// ---------------------------------------------------------------------------
// Sessions
// ---------------------------------------------------------------------------

const isRun = (s: WorkoutSuggestion) => s.type !== 'rest' && s.type !== 'cross_training';
const isQuality = (s: WorkoutSuggestion) => QUALITY_TYPES.has(s.type) && s.type !== 'race';
const isRepeat = (s: WorkoutStep): s is Extract<WorkoutStep, { repeat: number }> => 'repeat' in s;
const dist = (s: WorkoutSuggestion) => s.targetDistanceM ?? 0;
const dur = (s: WorkoutSuggestion) => s.targetDurationSec ?? 0;

/**
 * A week's training volume in km: every session's distance, the race excluded.
 * This is not the week total (`targetDistanceKm`, which counts the race by
 * {@link weekDistanceM}): it measures the taper's cut ("% below normal"), its
 * step-down and its minimum cut, where a 42 km race must not read as volume
 * the taper failed to remove (PLAN-029).
 */
export function weekVolumeKm(week: PlanWeek): number {
  return (
    week.days.reduce(
      (sum, d) => sum + d.sessions.reduce((a, s) => (s.type === 'race' ? a : a + dist(s)), 0),
      0,
    ) / 1000
  );
}

/** Days of the week with a run (the race counts). */
export function weekRuns(week: PlanWeek): number {
  return week.days.filter((d) => d.sessions.some(isRun)).length;
}

/** VDOT whose Daniels threshold speed is `speedMps` (`vdotFromThresholdSpeed`), to 0.1. */
const vdotAt = (speedMps: number) => Math.round(vdotFromThresholdSpeed(speedMps) * 10) / 10;

function scaleLeaf(step: SimpleStep, f: number): SimpleStep {
  return {
    ...step,
    ...(step.durationSec !== undefined
      ? { durationSec: Math.max(1, Math.round(step.durationSec * f)) }
      : {}),
    ...(step.distanceM !== undefined
      ? { distanceM: Math.max(1, Math.round(step.distanceM * f)) }
      : {}),
  };
}

/** A repeat block of strides (warm-up strides): every work step is a short timed R rep. */
function isStrideBlock(step: WorkoutStep): boolean {
  if (!isRepeat(step)) return false;
  const work = step.steps.filter((l) => l.kind === 'work');
  return (
    work.length > 0 &&
    work.every(
      (l) =>
        l.intensity === 'R' &&
        l.distanceM === undefined &&
        (l.durationSec ?? Number.POSITIVE_INFINITY) <= STRIDE_MAX_SEC,
    )
  );
}

/**
 * Work seconds of a session's steps: M, T, I and R, without strides
 * ({@link STRIDE_MAX_SEC}); E, jog, walk and rest excluded.
 */
export function workSec(steps: readonly WorkoutStep[]): number {
  const t = sessionTotals(steps.filter((s) => !isStrideBlock(s))).byIntensity;
  return t.M.durationSec + t.T.durationSec + t.I.durationSec + t.R.durationSec;
}

/**
 * Engineering default: dropping whole reps may miss the asked cut by this much
 * (and must stay within 40–60% in a full taper week); otherwise reps are also
 * shortened to hit the cut exactly.
 */
export const TAPER_REP_CUT_TOLERANCE = 0.1;

/**
 * Cut a quality session's work by `q`, keeping its paces. With steps, a
 * repeat block keeps `round(repeat * (1 - q))` reps (at least 1) when that
 * lands within {@link TAPER_REP_CUT_TOLERANCE} of `q` (and inside 40–60% when
 * `q` is); otherwise it keeps `ceil(repeat * (1 - q))` reps and shortens each
 * work step so the block loses exactly `q` (reps never get longer). A lone
 * work step is shortened by `q`. Warm-up (strides included) and cool-down
 * stay. Without steps the whole session is shortened by `q`.
 */
export function cutQualitySession(s: WorkoutSuggestion, q: number): WorkoutSuggestion {
  const keep = 1 - q;
  if (!s.steps) {
    const cut = rescaleSession(s, (dur(s) / 60) * keep);
    return { ...cut, title: `${cut.title} (taper)` };
  }
  const steps: WorkoutStep[] = s.steps.map((step) => {
    if (isStrideBlock(step)) return step;
    if (isRepeat(step)) {
      const rounded = Math.max(1, Math.round(step.repeat * keep));
      const achieved = 1 - rounded / step.repeat;
      const inBand = q >= TAPER_QUALITY_CUT_MIN - 1e-9;
      const lo = Math.max(q - TAPER_REP_CUT_TOLERANCE, inBand ? TAPER_QUALITY_CUT_MIN : 0);
      const hi = Math.min(q + TAPER_REP_CUT_TOLERANCE, inBand ? TAPER_QUALITY_CUT_MAX : 1);
      if (achieved >= lo - 1e-9 && achieved <= hi + 1e-9) return { ...step, repeat: rounded };
      const n = Math.max(1, Math.ceil(step.repeat * keep - 1e-9));
      const f = (step.repeat * keep) / n;
      return {
        repeat: n,
        steps: step.steps.map((l) => (l.kind === 'work' ? scaleLeaf(l, f) : l)),
      };
    }
    return step.kind === 'work' ? scaleLeaf(step, keep) : step;
  });
  const out = withSteps(s, steps);
  const pct = Math.round(q * 100);
  const ratio = dur(s) > 0 ? dur(out) / dur(s) : 1;
  return {
    ...out,
    title: `${s.title} (taper: ${pct}% less work)`,
    description: describeSteps(steps),
    ...(s.targetTss !== undefined ? { targetTss: Math.round(s.targetTss * ratio) } : {}),
  };
}

/** Shorten (or lengthen) a non-quality session's distance by `f`, keeping its pace. */
function scaleFlexible(s: WorkoutSuggestion, f: number): WorkoutSuggestion {
  if (Math.abs(f - 1) < 1e-9) return s;
  if (!s.steps) return rescaleSession(s, (dur(s) / 60) * f);
  const steps = s.steps.map((st) => (isRepeat(st) ? st : scaleLeaf(st, f)));
  const out = withSteps(s, steps);
  const ratio = dur(s) > 0 ? dur(out) / dur(s) : 1;
  return {
    ...out,
    description: describeSteps(steps),
    ...(s.targetTss !== undefined ? { targetTss: Math.round(s.targetTss * ratio) } : {}),
  };
}

/** A session the volume solver may stretch or shrink. */
interface Flex {
  distM: number;
  durSec: number;
  /** Largest factor allowed. */
  maxFactor: number;
  /** Smallest factor allowed ({@link TAPER_MIN_RUN_MIN}). */
  minFactor: number;
}

/**
 * Factors for the flexible sessions so their distance totals `budgetM`, one
 * common factor where no bound binds. Every flexible run is held to
 * {@link TAPER_LONG_SHARE_MAX} of the week's minutes (`fixedSec` is the
 * minutes of the other sessions), so the plan guardrail's long-run share
 * holds. Deterministic and bounded.
 */
function solveFactors(
  budgetM: number,
  flex: readonly Flex[],
  fixedSec: number,
  shared = true,
): number[] {
  const n = flex.length;
  const locked: Array<number | undefined> = new Array(n).fill(undefined);
  let factors: number[] = new Array(n).fill(0);
  for (let iter = 0; iter < 4 * n + 8; iter++) {
    let lockedDist = 0;
    let freeDist = 0;
    for (let i = 0; i < n; i++) {
      const lk = locked[i];
      if (lk !== undefined) lockedDist += flex[i].distM * lk;
      else freeDist += flex[i].distM;
    }
    const s = freeDist > 0 ? Math.max(0, (budgetM - lockedDist) / freeDist) : 0;
    let changed = false;
    for (let i = 0; i < n; i++) {
      if (locked[i] !== undefined) continue;
      if (s > flex[i].maxFactor) {
        locked[i] = flex[i].maxFactor;
        changed = true;
      } else if (s < flex[i].minFactor) {
        locked[i] = flex[i].minFactor;
        changed = true;
      }
    }
    if (changed) continue;
    factors = flex.map((_, i) => locked[i] ?? s);
    if (!shared) break;
    const totalSec = fixedSec + flex.reduce((a, x, i) => a + x.durSec * (factors[i] as number), 0);
    for (let i = 0; i < n; i++) {
      const x = flex[i];
      const f = factors[i] as number;
      if (x.durSec <= 0) continue;
      const mine = x.durSec * f;
      const others = totalSec - mine;
      const capSec = (TAPER_LONG_SHARE_MAX / (1 - TAPER_LONG_SHARE_MAX)) * others;
      if (mine > capSec + 1e-6) {
        locked[i] = capSec / x.durSec;
        changed = true;
      }
    }
    if (!changed) break;
  }
  return factors;
}

/**
 * {@link solveFactors} for runs that may not grow: the largest runs within
 * their caps and {@link TAPER_LONG_SHARE_MAX}. What one run cannot take is
 * left out of the week, not moved to another.
 */
function shrinkFactors(budgetM: number, flex: readonly Flex[], fixedSec: number): number[] {
  let factors = solveFactors(budgetM, flex, fixedSec, false);
  for (let iter = 0; iter < SHRINK_PASSES; iter++) {
    const totalSec = flex.reduce((a, x, i) => a + x.durSec * (factors[i] as number), fixedSec);
    factors = factors.map((f, i) => {
      const sec = (flex[i] as Flex).durSec;
      return sec > 0 ? Math.min(f, (TAPER_LONG_SHARE_MAX * totalSec) / sec) : f;
    });
  }
  return factors;
}

/**
 * Engineering default: bound the cap pass ({@link capToDaniels}); each round
 * shrinks the week, so the caps re-derive and converge within a few rounds.
 */
export const TAPER_CAP_PASSES = 12;
/** Engineering default: the long run is capped this many metres under its limit (as `repairPlan` does). */
export const TAPER_LONG_CAP_MARGIN_M = 5;

/** A week's distance as Daniels' caps count it: every run, the race included. */
function capWeekM(week: PlanWeek): number {
  return week.days.reduce(
    (a, d) => a + d.sessions.reduce((b, x) => (isRun(x) ? b + dist(x) : b), 0),
    0,
  );
}

/**
 * Hold a taper week to Daniels' caps (PLAN-012, guardrail-daniels.ts): every
 * structured session goes through `trimSessionToCaps` (fewer or shorter reps,
 * same paces), and the long run is held to the week's long-run cap (30% of
 * the week under 64 km, else 25%; never over 150 min) by shortening it. The
 * week shrinks as sessions are trimmed, so the caps are re-derived until
 * nothing moves ({@link TAPER_CAP_PASSES}). A taper only cuts, so trimmed
 * volume is not moved to other days.
 */
function capToDaniels(week: PlanWeek): PlanWeek {
  let cur = week;
  for (let pass = 0; pass < TAPER_CAP_PASSES; pass++) {
    const weeklyM = capWeekM(cur);
    const caps = danielsVolumeCaps(weeklyM);
    let changed = false;
    const days = cur.days.map((d) => ({
      ...d,
      sessions: d.sessions.map((x) => {
        if (!isRun(x) || x.type === 'race') return x;
        let out = x;
        if (out.steps) out = trimSessionToCaps(out, weeklyM).session;
        if (isLongRun(out) && dist(out) > 0 && dur(out) > 0) {
          const speed = dist(out) / dur(out);
          const limitM = Math.min(caps.longM, speed * caps.longSec) - TAPER_LONG_CAP_MARGIN_M;
          if (dist(out) > limitM + CAP_TOLERANCE_M) out = scaleFlexible(out, limitM / dist(out));
        }
        if (out !== x) changed = true;
        return out;
      }),
    }));
    if (!changed) break;
    cur = withTotals({ ...cur, days });
  }
  return cur;
}

/**
 * Engineering default: no quality session may be more than this share of a
 * taper week's minutes, just inside the plan guardrail's 45%
 * (`LONG_RUN_MAX_FRACTION`), which counts any session as the "long run".
 */
export const TAPER_FIXED_SHARE_MAX = 0.44;

/**
 * When the longest fixed session (`maxFixedSec`, a quality session) is more
 * than {@link TAPER_FIXED_SHARE_MAX} of the week's minutes (`fixedSec` is all
 * fixed minutes), raise the flexible runs until it is not: the shortest first
 * ("water-filling"), each to at most `maxFixedSec`, so no run passes the
 * share either. The week then cuts a little less. Mutates `factors`.
 */
function balanceAroundFixed(
  factors: number[],
  flex: readonly Flex[],
  fixedSec: number,
  maxFixedSec: number,
): void {
  const x = flex.map((f, i) => f.durSec * (factors[i] as number));
  const total = x.reduce((a, v) => a + v, 0);
  const need = maxFixedSec / TAPER_FIXED_SHARE_MAX - fixedSec;
  if (maxFixedSec <= 0 || flex.length === 0 || total >= need) return;
  const cap = maxFixedSec;
  const fill = (level: number) => x.reduce((a, v) => a + Math.min(cap, Math.max(v, level)), 0);
  let lo = 0;
  let hi = cap;
  for (let iter = 0; iter < 60; iter++) {
    const mid = (lo + hi) / 2;
    if (fill(mid) < need) lo = mid;
    else hi = mid;
  }
  flex.forEach((f, i) => {
    if (f.durSec > 0) factors[i] = Math.min(cap, Math.max(x[i] as number, hi)) / f.durSec;
  });
}

/** Recompute a week's cached totals from its sessions; distance by {@link weekDistanceM} (the race counts). */
function withTotals(week: PlanWeek): PlanWeek {
  let tss = 0;
  for (const d of week.days) for (const s of d.sessions) tss += s.targetTss ?? 0;
  return {
    ...week,
    targetTss: Number(tss.toFixed(0)),
    targetDistanceKm: Number((weekDistanceM(week.days) / 1000).toFixed(1)),
  };
}

const isLongRun = (s: WorkoutSuggestion) => s.type === 'long';

/** The factor that brings a run down to {@link TAPER_MIN_RUN_MIN} (1 when it is already that short). */
const minFactorOf = (s: WorkoutSuggestion) =>
  dur(s) > 0 ? Math.min(1, (TAPER_MIN_RUN_MIN * 60) / dur(s)) : 0;

/** Cap every long run of a week at `capMin` (5k/10k, DRF4 ch. 13). */
function capLongRuns(week: PlanWeek, capMin: number): PlanWeek {
  let changed = false;
  const days = week.days.map((d) => ({
    ...d,
    sessions: d.sessions.map((s) => {
      if (!isLongRun(s) || dur(s) <= capMin * 60) return s;
      changed = true;
      return scaleFlexible(s, (capMin * 60) / dur(s));
    }),
  }));
  // A shorter week tightens Daniels' caps on its other sessions.
  return changed ? capToDaniels(withTotals({ ...week, days })) : week;
}

/**
 * Scale one non-race taper week to `targetKm`: quality sessions lose `q` of
 * their work at the same paces (a partial week spreads it: `q * taperDays /
 * 7`); every other run is shortened by one common factor (never lengthened,
 * never below {@link TAPER_MIN_RUN_MIN}), the long run held to `longCapMin`
 * and {@link TAPER_LONG_SHARE_MAX} of the week. No run is removed.
 */
function taperWeek(
  week: PlanWeek,
  targetKm: number,
  q: number,
  taperDays: number,
  longCapMin: number | undefined,
): PlanWeek {
  const qWeek = (q * taperDays) / 7;
  const days = week.days.map((d) => ({
    ...d,
    sessions: d.sessions.map((s) => (isQuality(s) ? cutQualitySession(s, qWeek) : s)),
  }));
  const refs: Array<[number, number]> = [];
  const flex: Flex[] = [];
  let fixedM = 0;
  let fixedSec = 0;
  let maxFixedSec = 0;
  days.forEach((d, di) => {
    d.sessions.forEach((s, si) => {
      if (!isRun(s)) return;
      if (isQuality(s) || s.type === 'race') {
        if (s.type !== 'race') {
          fixedM += dist(s);
          fixedSec += dur(s);
          maxFixedSec = Math.max(maxFixedSec, dur(s));
        }
        return;
      }
      let cap = isLongRun(s) && longCapMin !== undefined ? (longCapMin * 60) / dur(s) : 1;
      if (isLongRun(s) && dist(s) > 0 && dur(s) > 0) {
        // Daniels' long-run cap for the target week, so the solver hands the
        // excess to the other runs and the week stays on target.
        const caps = danielsVolumeCaps(targetKm * 1000);
        const limitM =
          Math.min(caps.longM, (dist(s) / dur(s)) * caps.longSec) - TAPER_LONG_CAP_MARGIN_M;
        cap = Math.min(cap, limitM / dist(s));
      }
      const minFactor = minFactorOf(s);
      refs.push([di, si]);
      flex.push({
        distM: dist(s),
        durSec: dur(s),
        maxFactor: Math.max(minFactor, Math.min(1, cap)),
        minFactor,
      });
    });
  });
  const factors = solveFactors(targetKm * 1000 - fixedM, flex, fixedSec);
  balanceAroundFixed(factors, flex, fixedSec, maxFixedSec);
  refs.forEach(([di, si], i) => {
    const day = days[di] as PlanDay;
    day.sessions[si] = scaleFlexible(day.sessions[si] as WorkoutSuggestion, factors[i] as number);
  });
  return withTotals({ ...week, days });
}

/** Whole-second Daniels paces used for race-week steps. */
function stepPaceRanges(vdot: number) {
  const p = danielsPaces(vdot);
  const e = {
    fastSecPerKm: Math.round(p.easy.fast.secPerKm),
    slowSecPerKm: Math.round(p.easy.slow.secPerKm),
  };
  const t = Math.round(p.threshold.secPerKm);
  return { vdot: p.vdot, e, t: { fastSecPerKm: t, slowSecPerKm: t } };
}

/** The race-week Q as a structured session at `vdot`, with `reps` reps. */
function raceWeekQ(
  w: RaceWeekWorkout,
  reps: number,
  vdot: number,
  date: string | undefined,
  source: string,
  easyFactor = 1,
): WorkoutSuggestion {
  const p = stepPaceRanges(vdot);
  const steps: WorkoutStep[] = [
    {
      kind: 'warmup',
      intensity: 'E',
      distanceM: Math.round(w.warmupM * easyFactor),
      paceRange: { ...p.e },
    },
    {
      repeat: reps,
      steps: [
        {
          kind: 'work',
          intensity: 'T',
          distanceM: Math.round(w.repDistanceM),
          paceRange: { ...p.t },
        },
        { kind: 'recovery', intensity: 'jog', durationSec: w.recoverySec, paceRange: { ...p.e } },
      ],
    },
    {
      kind: 'cooldown',
      intensity: 'E',
      distanceM: Math.round(w.cooldownM * easyFactor),
      paceRange: { ...p.e },
    },
  ];
  const base: WorkoutSuggestion = {
    type: 'threshold',
    label: 'T',
    title:
      reps === w.reps && easyFactor === 1
        ? w.title
        : `${w.title.split(':')[0]}: ${describeSteps(steps)}`,
    description: describeSteps(steps),
    ...(date ? { date } : {}),
    targetPaceSecPerKm: p.t.fastSecPerKm,
    targetHrZone: 4,
    rationale:
      'Last quality session before the race: a short dose of threshold keeps you sharp without adding fatigue.',
    vdot: p.vdot,
    thresholdSpeedMps: thresholdSpeedFromVdot(p.vdot),
    source,
  };
  const out = withSteps(base, steps);
  // TSS like makeSession's threshold intensity factor (0.88) over the session's time.
  return {
    ...out,
    targetTss: Math.round(0.88 * 0.88 * ((out.targetDurationSec ?? 0) / 3600) * 100),
  };
}

/** Inputs for {@link goalRaceSession}. */
export interface GoalRaceOptions {
  distanceM: number;
  /** The goal finish time; without it the VDOT prediction sets the pace. */
  goalTimeSec?: number;
  vdot: number;
  date?: string;
  name?: string;
  marathon?: boolean;
}

/**
 * Race day: the goal race at goal pace (`goalTimeSec`) or, without a goal, at
 * the pace `predictRaceTimeSec(vdot, distanceM)` predicts. Replaces the legacy
 * "race at T speed" session for Daniels plans.
 */
export function goalRaceSession(o: GoalRaceOptions): WorkoutSuggestion {
  const timeSec =
    o.goalTimeSec !== undefined && o.goalTimeSec > 0
      ? o.goalTimeSec
      : predictRaceTimeSec(o.vdot, o.distanceM);
  const speed = o.distanceM / timeSec;
  const byGoal = o.goalTimeSec !== undefined && o.goalTimeSec > 0;
  const { label: _label, ...s } = makeSession('race', timeSec / 60, speed, {
    ...(o.date ? { date: o.date } : {}),
    description: `Race day: ${o.name ?? 'goal race'}. Warm up well, start controlled and run ${byGoal ? 'your goal pace' : 'your predicted pace'}.`,
    rationale: byGoal
      ? 'Race day: the taper has you fresh, so run the goal pace you trained for.'
      : 'Race day: the taper has you fresh; the pace is the one your current VDOT predicts.',
  });
  return {
    ...s,
    targetDistanceM: Math.round(o.distanceM),
    ...(o.marathon ? { label: 'M' as const } : {}),
    vdot: Math.min(85, Math.max(20, o.vdot)),
    thresholdSpeedMps: thresholdSpeedFromVdot(o.vdot),
  };
}

// ---------------------------------------------------------------------------
// Taper summary (shared with the guardrail)
// ---------------------------------------------------------------------------

export interface TaperSummaryWeek {
  weekNumber: number;
  taperDays: number;
  volumeKm: number;
  /** 1 - volumeKm / referenceKm. */
  cut: number;
  runs: number;
}

export interface TaperSummary {
  distance: TaperDistance;
  lengthDays: number;
  referenceKm: number;
  /** Volume of the week just before the taper, when there is one. */
  preTaperKm?: number;
  /** Most runs in a reference week: the "normal" frequency. */
  normalRuns: number;
  weeks: TaperSummaryWeek[];
  /** Window-weighted mean cut: sum(reference - volume) / (reference * lengthDays / 7). */
  meanCut: number;
}

const isDeload = (w: PlanWeek) => w.phase === 'recovery' || w.phase === 'taper';

/** The reference weeks: the last {@link TAPER_REFERENCE_WEEKS} non-deload weeks before index `end`. */
function referenceWeeks(sorted: readonly PlanWeek[], end: number): PlanWeek[] {
  const out: PlanWeek[] = [];
  for (let i = end - 1; i >= 0 && out.length < TAPER_REFERENCE_WEEKS; i--) {
    const w = sorted[i] as PlanWeek;
    if (!isDeload(w)) out.push(w);
  }
  return out;
}

export interface TaperSummaryOptions {
  distance: RaceDistance | number;
  blockWeeks: number;
  /** Override the reference volume (when the pre-taper weeks are not in `weeks`). */
  referenceKm?: number;
  normalRuns?: number;
}

/**
 * Measure a plan's taper: the trailing `taper` weeks, their volumes and cuts
 * against the mean of the last {@link TAPER_REFERENCE_WEEKS} non-deload weeks
 * before them. The length is {@link taperLengthDays} when the plan has the
 * expected number of taper weeks, else 7 days per taper week.
 */
export function taperSummaryOf(weeks: readonly PlanWeek[], o: TaperSummaryOptions): TaperSummary {
  const sorted = [...weeks].sort((a, b) => a.weekNumber - b.weekNumber);
  let start = sorted.length;
  while (start > 0 && (sorted[start - 1] as PlanWeek).phase === 'taper') start--;
  const taper = sorted.slice(start);
  const expected = taperLengthDays(o.distance, o.blockWeeks);
  const lengthDays =
    taper.length === taperWeekCount(expected) ? expected : Math.max(0, taper.length * 7);
  const refs = referenceWeeks(sorted, start);
  const pre = start > 0 ? (sorted[start - 1] as PlanWeek) : undefined;
  const referenceKm =
    o.referenceKm ??
    (refs.length > 0
      ? refs.reduce((a, w) => a + weekVolumeKm(w), 0) / refs.length
      : pre
        ? weekVolumeKm(pre)
        : taper[0]
          ? weekVolumeKm(taper[0])
          : 0);
  const normalRuns =
    o.normalRuns ?? (refs.length > 0 ? Math.max(...refs.map(weekRuns)) : pre ? weekRuns(pre) : 0);
  const out: TaperSummaryWeek[] = taper.map((w, i) => {
    const volumeKm = weekVolumeKm(w);
    return {
      weekNumber: w.weekNumber,
      taperDays: i === 0 ? lengthDays - 7 * (taper.length - 1) : 7,
      volumeKm,
      cut: referenceKm > 0 ? 1 - volumeKm / referenceKm : 0,
      runs: weekRuns(w),
    };
  });
  const removed = out.reduce((a, w) => a + (referenceKm - w.volumeKm), 0);
  const meanCut =
    referenceKm > 0 && lengthDays > 0 ? removed / ((referenceKm * lengthDays) / 7) : 0;
  return {
    distance: taperDistanceClass(o.distance),
    lengthDays,
    referenceKm,
    ...(pre ? { preTaperKm: weekVolumeKm(pre) } : {}),
    normalRuns,
    weeks: out,
    meanCut,
  };
}

// ---------------------------------------------------------------------------
// applyTaper
// ---------------------------------------------------------------------------

export interface ApplyTaperOptions {
  distance: RaceDistance | number;
  /** Weeks in the training block (sets the marathon taper length). */
  blockWeeks: number;
  /** Required for a custom `distance` given as a `RaceDistance`; else the standard distance. */
  distanceM?: number;
  /** Default `goal`. */
  importance?: RaceImportance;
  /** Paces the race-week Q and the race; default: from the sessions' anchors. */
  vdot?: number;
  goalTimeSec?: number;
  raceName?: string;
  /** Plan days (1 ... 7) the athlete cannot run; race day (7) is always the race. */
  unavailableDays?: readonly number[];
}

export interface TaperResult {
  weeks: PlanWeek[];
  summary: TaperSummary;
  raceWeek: RaceWeek;
}

/** The VDOT the plan was paced from: an explicit `vdot`, else the first session anchor or pace. */
function planVdot(weeks: readonly PlanWeek[]): number {
  for (const w of weeks) {
    for (const d of w.days) {
      for (const s of d.sessions) if (s.vdot !== undefined && s.vdot > 0) return s.vdot;
    }
  }
  for (const w of weeks) {
    for (const d of w.days) {
      for (const s of d.sessions) {
        if (isRun(s) && (s.targetPaceSecPerKm !== undefined || s.thresholdSpeedMps !== undefined)) {
          return vdotAt(thresholdFromSession(s));
        }
      }
    }
  }
  return vdotAt(thresholdFromSession({} as WorkoutSuggestion));
}

function dateOf(week: PlanWeek, day: number): string | undefined {
  const own = week.days.find((d) => d.day === day)?.date;
  if (own) return own;
  const any = week.days.find((d) => d.date);
  return any?.date ? addDays(any.date, day - any.day) : undefined;
}

/** The longest long run among `weeks` (by distance). */
function normalLong(weeks: readonly PlanWeek[]): WorkoutSuggestion | undefined {
  let best: WorkoutSuggestion | undefined;
  for (const w of weeks) {
    for (const d of w.days) {
      for (const s of d.sessions) if (isLongRun(s) && dist(s) > (best ? dist(best) : 0)) best = s;
    }
  }
  return best;
}

/**
 * Build race week to `targetKm` from {@link raceWeek}. E days share the
 * budget left after the Q (reps dropped until the Q is at most
 * {@link RACE_WEEK_Q_MAX_SHARE} of the target), in proportion to their minutes
 * (marathon: never above Daniels' minutes; never below
 * {@link TAPER_MIN_RUN_MIN}); a half's L is two-thirds of the normal long run
 * unless the week's long-run share binds. Besides the race, race week runs
 * no more days than a normal week: extra E days are dropped, shortest first,
 * down to {@link RACE_WEEK_MIN_RUNS}. When the Q is still over
 * {@link TAPER_FIXED_SHARE_MAX} of the minutes, the other runs are raised, so
 * race week can cut a little less than its target. With `easyMaxSec` no easy
 * run passes its cap: the week stays smaller, and the Q is cut to fit it.
 */
function buildRaceWeek(
  week: PlanWeek,
  rw: RaceWeek,
  targetKm: number,
  ctx: {
    vdot: number;
    threshold: number;
    normalRuns: number;
    normalLong?: WorkoutSuggestion;
    race: WorkoutSuggestion;
    /** Longest easy run (s) by days out; the Q then shrinks with the week. */
    easyMaxSec?: (daysOut: number) => number;
  },
): PlanWeek {
  const entries = rw.days.filter((d) => d.daysOut <= 6);
  // Frequency: besides the race, never more runs than a normal week.
  const runEntries = entries.filter((e) => e.kind !== 'rest' && e.kind !== 'race');
  const allowed = Math.max(RACE_WEEK_MIN_RUNS, ctx.normalRuns);
  const dropped = new Set<number>();
  const byWeight = runEntries
    .filter((e) => e.kind === 'E')
    .sort((a, b) => (a.minutes ?? 0) - (b.minutes ?? 0) || a.daysOut - b.daysOut);
  const dropOrder = [
    ...byWeight,
    ...runEntries.filter((e) => e.kind === 'L'),
    ...runEntries.filter((e) => e.kind === 'Q'),
  ];
  for (const e of dropOrder) {
    if (runEntries.length - dropped.size <= allowed) break;
    dropped.add(e.daysOut);
  }

  const targetM = targetKm * 1000;
  const sessions = new Map<number, WorkoutSuggestion>();
  let fixedM = 0;
  let fixedSec = 0;
  const qEntry = entries.find((e) => e.kind === 'Q' && !dropped.has(e.daysOut));
  let reps = qEntry?.workout?.reps ?? 0;
  let qEasy = 1;
  if (qEntry?.workout) {
    const date = dateOf(week, 7 - qEntry.daysOut);
    let q = raceWeekQ(qEntry.workout, reps, ctx.vdot, date, qEntry.source);
    const cap = RACE_WEEK_Q_MAX_SHARE * targetM;
    while (reps > 1 && dist(q) > cap) {
      reps--;
      q = raceWeekQ(qEntry.workout, reps, ctx.vdot, date, qEntry.source);
    }
    const easyM = qEntry.workout.warmupM + qEntry.workout.cooldownM;
    if (dist(q) > cap && easyM > 0) {
      // Still too big at one rep: shorten the warm-up and cool-down.
      qEasy = Math.max(RACE_WEEK_Q_MIN_EASY_FRACTION, (cap - (dist(q) - easyM)) / easyM);
      q = raceWeekQ(qEntry.workout, reps, ctx.vdot, date, qEntry.source, qEasy);
    }
    sessions.set(qEntry.daysOut, q);
    fixedM += dist(q);
    fixedSec += dur(q);
  }

  const flexDays: number[] = [];
  const flex: Flex[] = [];
  const flexSessions: WorkoutSuggestion[] = [];
  for (const e of entries) {
    if (dropped.has(e.daysOut)) continue;
    const date = dateOf(week, 7 - e.daysOut);
    let s: WorkoutSuggestion | undefined;
    let maxFactor = Number.POSITIVE_INFINITY;
    let minFactor: number | undefined;
    if (e.kind === 'E') {
      s = makeSession('easy', e.minutes ?? 0, ctx.threshold, {
        ...(date ? { date } : {}),
        vdot: ctx.vdot,
        rationale: `Race week (${e.source}): easy running keeps you loose while the taper does its work.`,
      });
      if (rw.eMinutesAreMaxima) maxFactor = 1;
      if (ctx.easyMaxSec && dur(s) > 0) {
        maxFactor = Math.min(maxFactor, ctx.easyMaxSec(e.daysOut) / dur(s));
      }
    } else if (e.kind === 'L' && ctx.normalLong && dur(ctx.normalLong) > 0) {
      const min = (dur(ctx.normalLong) / 60) * (e.longFraction ?? 1);
      s = carryPaceAnchors(
        ctx.normalLong,
        makeSession('long', min, thresholdFromSession(ctx.normalLong), {
          ...(date ? { date } : {}),
          ...(ctx.normalLong.vdot !== undefined ? { vdot: ctx.normalLong.vdot } : {}),
          rationale: `Race week (${e.source}): two-thirds of your normal long run keeps endurance without fatigue.`,
        }),
      );
      // Held at two-thirds of the normal long run unless the week's share cap binds.
      maxFactor = 1;
      minFactor = 1;
    }
    if (!s) continue;
    flexDays.push(e.daysOut);
    flexSessions.push(s);
    flex.push({
      distM: dist(s),
      durSec: dur(s),
      maxFactor,
      minFactor: minFactor ?? minFactorOf(s),
    });
  }
  const solve = ctx.easyMaxSec ? shrinkFactors : solveFactors;
  let factors = solve(targetM - fixedM, flex, fixedSec);
  if (ctx.easyMaxSec && qEntry?.workout) {
    // The runs cannot grow around the Q, so the Q shrinks to its share of them.
    const total = (f: (x: Flex) => number) =>
      flex.reduce((a, x, i) => a + f(x) * (factors[i] as number), 0);
    const fits = () =>
      fixedM <= RACE_WEEK_Q_MAX_SHARE * (fixedM + total((x) => x.distM)) &&
      fixedSec <= TAPER_FIXED_SHARE_MAX * (fixedSec + total((x) => x.durSec));
    while (!fits() && (reps > 1 || qEasy > RACE_WEEK_Q_MIN_EASY_FRACTION)) {
      if (reps > 1) reps--;
      else qEasy = Math.max(RACE_WEEK_Q_MIN_EASY_FRACTION, qEasy - 0.05);
      const date = dateOf(week, 7 - qEntry.daysOut);
      const q = raceWeekQ(qEntry.workout, reps, ctx.vdot, date, qEntry.source, qEasy);
      sessions.set(qEntry.daysOut, q);
      fixedM = dist(q);
      fixedSec = dur(q);
      factors = solve(targetM - fixedM, flex, fixedSec);
    }
  } else {
    // The Q must not be the week's "long run" either.
    balanceAroundFixed(factors, flex, fixedSec, fixedSec);
  }
  flexDays.forEach((daysOut, i) => {
    sessions.set(
      daysOut,
      scaleFlexible(flexSessions[i] as WorkoutSuggestion, factors[i] as number),
    );
  });

  const days: PlanDay[] = [];
  for (let day = 1; day <= 7; day++) {
    const daysOut = 7 - day;
    const date = dateOf(week, day);
    const s =
      daysOut === 0
        ? { ...ctx.race, ...(date ? { date } : {}) }
        : (sessions.get(daysOut) ??
          makeSession('rest', 0, ctx.threshold, {
            ...(date ? { date } : {}),
            rationale: 'Race week: a day off so you arrive fresh.',
          }));
    days.push({ day, ...(date ? { date } : {}), sessions: [s] });
  }
  return withTotals({ ...week, days });
}

const rests = (rw: RaceWeek) => rw.days.filter((d) => d.daysOut <= 6 && d.kind === 'rest').length;

function raceWeekDaysOffText(rw: RaceWeek): string {
  if (!rw.runsOnDaysOff) return '';
  return rw.runsOnDaysOff === 1
    ? ' Your available days hold too few runs, so an easy run is on a day you marked unavailable; skip it if you cannot run.'
    : ` Your available days hold too few runs, so ${rw.runsOnDaysOff} easy runs are on days you marked unavailable; skip them if you cannot run.`;
}

/** Each easy run (s) of a built race week, by days out. */
function easyRunSecs(week: PlanWeek): Map<number, number> {
  return new Map(
    week.days.flatMap((d) =>
      d.sessions.filter((s) => s.type === 'easy').map((s) => [7 - d.day, dur(s)] as const),
    ),
  );
}

/**
 * The race week `rw`, changed around the days the athlete cannot run: no easy
 * run is longer than on its day in the `full` race week (the shortest one's
 * size on a day without one there, {@link RACE_EVE_RUN_MIN} min on race eve),
 * so the week shrinks. Only when it would fall below `minKm` do the free rest
 * days take a run too (the days off are its rest), and then do the runs grow,
 * those before race eve twice as fast.
 */
function buildShrunkRaceWeek(
  week: PlanWeek,
  full: RaceWeek,
  rw: RaceWeek,
  targetKm: number,
  minKm: number,
  ctx: Parameters<typeof buildRaceWeek>[3],
): PlanWeek {
  const secs = easyRunSecs(buildRaceWeek(week, full, targetKm, ctx));
  const least = Math.min(...secs.values());
  const minutes = Math.min(...full.days.flatMap((d) => (d.kind === 'E' ? [d.minutes ?? 0] : [])));
  const filled: RaceWeek = {
    ...rw,
    days: rw.days.map((d) =>
      d.kind === 'rest' && d.source !== DAY_OFF
        ? { daysOut: d.daysOut, kind: 'E', minutes, source: ENG }
        : d,
    ),
  };
  const build = (step: number) =>
    capToDaniels(
      buildRaceWeek(week, step > 0 && rests(filled) > 0 ? filled : rw, targetKm, {
        ...ctx,
        easyMaxSec: (daysOut) => {
          const eve = daysOut === 1;
          const lift = Math.max(0, step - 1);
          const sec = secs.get(daysOut) ?? (eve ? Math.min(least, RACE_EVE_RUN_MIN * 60) : least);
          return eve
            ? Math.max(sec, Math.min(RACE_EVE_RUN_MAX_MIN * 60, sec * (1 + lift / 20)))
            : sec * (1 + lift / 10);
        },
      }),
    );
  // Step 0 is the week as it is, step 1 adds the runs, the others lift them all.
  let out = build(0);
  for (let step = 1; step <= RACE_WEEK_LIFT_STEPS && weekVolumeKm(out) < minKm; step++) {
    out = build(step);
  }
  return out;
}

/**
 * Apply the taper to the end of a training block. `weeks` is the whole block
 * as built (loading weeks, last week = race week); the result keeps the
 * earlier weeks, except that before an important 5k/10k the long run of the
 * last {@link SHORT_RACE_LONG_RUN_CAP_WEEKS} weeks is capped at
 * {@link SHORT_RACE_LONG_RUN_CAP_MIN} min (DRF4 ch. 13).
 *
 * - Length: {@link taperLengthDays}; the weeks it touches get
 *   {@link TAPER_WEEKLY_CUTS} vs the reference volume (the mean of the last
 *   {@link TAPER_REFERENCE_WEEKS} non-deload weeks before the taper), a
 *   partial first week spreading its cut over the whole week.
 * - Progressive: each taper week is at least {@link TAPER_MIN_STEP_CUT} below
 *   the week before it.
 * - Intensity kept: quality sessions keep their paces and lose 40–60% of their
 *   work; other runs are shortened, never removed.
 * - Race week: {@link raceWeek}, with the goal race on day 7 at goal pace (or
 *   the VDOT-predicted pace). The marathon's −7 day (90 min E) caps the
 *   previous taper week's day 7. Around days the athlete cannot run
 *   ({@link raceWeekAround}) the week shrinks: no easy run gets longer.
 */
export function applyTaper(weeks: readonly PlanWeek[], o: ApplyTaperOptions): TaperResult {
  checkBlockWeeks(o.blockWeeks);
  if (weeks.length === 0) throw new RangeError('applyTaper: no weeks');
  const importance = o.importance ?? 'goal';
  const cls = taperDistanceClass(
    o.distance === 'custom' && o.distanceM !== undefined ? o.distanceM : o.distance,
  );
  const distanceM =
    typeof o.distance === 'number'
      ? o.distance
      : (o.distanceM ?? resolveRaceDistanceM({ distance: o.distance }));
  let sorted = [...weeks].sort((a, b) => a.weekNumber - b.weekNumber);
  const vdot = o.vdot ?? planVdot(sorted);
  const threshold = thresholdSpeedFromVdot(Math.min(85, Math.max(20, vdot)));

  // 5k/10k before an important race: cap L at 90 min in the last 4 weeks (DRF4 ch. 13).
  const shortRace = cls === '5k' || cls === '10k';
  const longCap = shortRace && importance === 'goal' ? SHORT_RACE_LONG_RUN_CAP_MIN : undefined;
  if (longCap !== undefined) {
    sorted = sorted.map((w, i) =>
      i >= sorted.length - SHORT_RACE_LONG_RUN_CAP_WEEKS ? capLongRuns(w, longCap) : w,
    );
  }

  const fullLength = taperLengthDays(cls, o.blockWeeks);
  const cuts = taperWeekCuts(fullLength);
  const n = Math.min(cuts.length, sorted.length);
  const used = cuts.slice(cuts.length - n);
  const start = sorted.length - n;
  if (n < cuts.length) {
    // Fewer weeks than the taper needs: the first used week is whole.
    used[0] = {
      ...(used[0] as TaperWeekCut),
      taperDays: 7,
      weekCut: (used[0] as TaperWeekCut).cut,
    };
  }

  const refs = referenceWeeks(sorted, start);
  const pre = start > 0 ? (sorted[start - 1] as PlanWeek) : undefined;
  const referenceKm =
    refs.length > 0
      ? refs.reduce((a, w) => a + weekVolumeKm(w), 0) / refs.length
      : pre
        ? weekVolumeKm(pre)
        : weekVolumeKm(sorted[start] as PlanWeek);
  const refRuns = refs.length > 0 ? refs : pre ? [pre] : [sorted[start] as PlanWeek];
  const normalRuns = Math.max(...refRuns.map(weekRuns));
  const longRef = normalLong(refs.length > 0 ? refs : sorted.slice(0, start + 1));

  const fullRw = raceWeek(cls, importance);
  let rw = raceWeekAround(fullRw, o.unavailableDays ?? []);
  const changed = rw.days.some((d, i) => d.kind !== fullRw.days[i]?.kind);
  const race = goalRaceSession({
    distanceM,
    goalTimeSec: o.goalTimeSec,
    vdot,
    name: o.raceName,
    marathon: cls === 'marathon',
  });

  const out = sorted.slice(0, start);
  let prevKm = pre ? weekVolumeKm(pre) : Number.POSITIVE_INFINITY;
  const minus7 = rw.days.find((d) => d.daysOut === 7);
  for (let k = 0; k < n; k++) {
    let week = sorted[start + k] as PlanWeek;
    const c = used[k] as TaperWeekCut;
    const isRaceWeek = k === n - 1;
    const targetKm = Math.min(referenceKm * (1 - c.weekCut), prevKm * (1 - TAPER_MIN_STEP_CUT));
    let built: PlanWeek;
    if (isRaceWeek) {
      const ctx = { vdot, threshold, normalRuns, normalLong: longRef, race };
      // The least that keeps the whole taper's mean cut inside the guardrail.
      const cutBefore = out.slice(start).reduce((a, w) => a + (referenceKm - weekVolumeKm(w)), 0);
      const taperDays = used.reduce((a, u) => a + u.taperDays, 0);
      const leastKm = referenceKm * (1 - (RACE_WEEK_MAX_CUT * taperDays) / 7) + cutBefore;
      const minKm = Math.min(targetKm, Math.max(leastKm, referenceKm * (1 - RACE_WEEK_MAX_CUT)));
      const shrunk = (days: RaceWeek, runs: number) =>
        buildShrunkRaceWeek(week, fullRw, days, targetKm, minKm, { ...ctx, normalRuns: runs });
      built = changed
        ? shrunk(rw, normalRuns)
        : capToDaniels(buildRaceWeek(week, rw, targetKm, ctx));
      if (changed && weekVolumeKm(built) < Math.min(targetKm, leastKm)) {
        // Three runs, a short one the day before the race among them, cannot hold it: one more.
        const runs = RACE_WEEK_MIN_RUNS + 1;
        rw = raceWeekAround(fullRw, o.unavailableDays ?? [], runs);
        built = shrunk(rw, Math.max(normalRuns, runs));
      }
      const lastQ = rw.days.some((d) => d.kind === 'Q')
        ? `last quality ${rw.lastQDaysOut} days out, then ${rw.easyDaysBeforeRace} easy days`
        : 'no quality session fits your available days';
      built = {
        ...built,
        phase: 'taper',
        focus: `Race week: ${lastQ}; volume ${Math.round((1 - weekVolumeKm(built) / referenceKm) * 100)}% below normal (race excluded).${raceWeekDaysOffText(rw)}`,
      };
    } else {
      if (k === n - 2 && minus7?.minutes !== undefined) {
        // Marathon −7: an easy run of at most Daniels' 90 min (DRF4 ch. 16).
        const cap = minus7.minutes;
        week = {
          ...week,
          days: week.days.map((d) =>
            d.day !== 7
              ? d
              : {
                  ...d,
                  sessions: d.sessions.map((s) =>
                    isRun(s)
                      ? carryPaceAnchors(
                          s,
                          makeSession('easy', Math.min(dur(s) / 60, cap), thresholdFromSession(s), {
                            ...(s.date ? { date: s.date } : {}),
                            ...(s.vdot !== undefined ? { vdot: s.vdot } : {}),
                            rationale: `Race week −7 (${minus7.source}): easy running, at most ${cap} min.`,
                          }),
                        )
                      : s,
                  ),
                },
          ),
        };
      }
      const q = Math.min(TAPER_QUALITY_CUT_MAX, Math.max(TAPER_QUALITY_CUT_MIN, c.cut));
      built = capToDaniels(taperWeek(week, targetKm, q, c.taperDays, longCap));
      built = {
        ...built,
        phase: 'taper',
        focus: `Taper week ${k + 1} of ${n}: volume ${Math.round((1 - weekVolumeKm(built) / referenceKm) * 100)}% below normal, same paces, quality work cut ${Math.round(q * 100)}%.`,
      };
    }
    out.push(built);
    prevKm = weekVolumeKm(built);
  }

  const summary = taperSummaryOf(out, {
    distance: cls,
    blockWeeks: o.blockWeeks,
    referenceKm,
    normalRuns,
  });
  return { weeks: out, summary, raceWeek: rw };
}
