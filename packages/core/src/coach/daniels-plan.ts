/**
 * The Daniels season builder for 5k, 10k and half marathon (PLAN-023).
 *
 * This module wires together what the earlier PLAN issues built; it adds no
 * new science of its own beyond the slot-filling rules below:
 *
 * 1. Phases: {@link allocateDanielsPhases} (PLAN-020, DRF4 ch. 10).
 * 2. Weekly km: {@link progressWeeklyKm} (hold, then step; DRF4 ch. 4, 13)
 *    from the athlete's current level, phase II held to {@link phaseIICapKm}.
 * 3. Day layout: {@link weekTemplate} (PLAN-021).
 * 4. Q slots filled from the workout library (PLAN-011) by phase emphasis
 *    (DRF4 ch. 13 for 5k/10k): phase II R first with some T, every third week
 *    an M run and an H session; phase III I first, alternating L and M weeks;
 *    phase IV T first with R and I now and then. Phase I has no Q.
 * 5. Half marathon: the 2-week "alien" rotation (DRF4 ch. 15, Table 15.1):
 *    odd weeks Q1 L, Q2 T, Q3 R; even weeks Q1 M, Q2 T, Q3 I.
 * 6. Taper and race week: {@link applyTaper} (PLAN-022).
 * 7. Every session carries `vdot` and `thresholdSpeedMps`; the plan is
 *    `methodology: 'daniels'`; every week has `danielsPhase`,
 *    `targetDistanceKm` and a deterministic `focus`.
 * 8. {@link validatePlan} (with the PLAN-012/013 rules) plus
 *    {@link validateDanielsTaper}, then {@link repairPlan} when needed. The
 *    result validates, or the builder throws with the violations.
 *
 * A marathon (PLAN-024, DRF4 ch. 16) runs Daniels' 2Q programme instead of
 * named phases (`marathon-plan.ts`): a phase-I-style base when the runner
 * lacks 6 weeks of running, then the last N weeks of the 18-week template.
 * Q1 sits in the long-run slot and rotates M run -> T-L-T -> long run; Q2 sits
 * mid-week and rotates T -> I+R -> T. Weekly km is 0.8–1.0 of the peak and
 * never above the hold-then-step level. Training VDOT runs goal − 2, +1, +1 by
 * thirds, never above the current VDOT; M pace is the Vickers-aware training
 * pace under 80 km/week (PLAN-005). The long run aims for 32 km, never over
 * 35 km or 150 min, under the same share and spike caps; only the latest
 * long-run weeks (3 by default, the last 3–4 weeks out) may reach 30 km.
 * Taper weeks hold the long run and a T session so the taper can step down.
 *
 * Without a race (`kind: 'build'`, MVP-026) the season runs phases I and II
 * and then repeats a lighter phase III ("III-lite": one I session, no third
 * Q): no taper, no race, and the word never appears in the plan.
 *
 * Distance-first: every run is sized in metres and its minutes are derived.
 * Pure and deterministic: `asOf` only stamps `createdAt`; nothing reads the
 * clock and nothing is random.
 *
 * Engineering defaults (no published source) are marked as such where they
 * are declared. Two DRF4 suggestions are deliberately not used because the
 * PLAN-013 spacing guardrail forbids them outside race week: back-to-back Q
 * days (phase III's "I day followed by T") and a Q the day after a long run
 * over 90 minutes.
 */
import type {
  GuardrailViolation,
  PlanDay,
  PlanKind,
  PlanPreferencesInput,
  PlanValidation,
  PlanWeek,
  RaceGoal,
  SimpleStep,
  StepIntensity,
  TrainingPlan,
  Units,
  WorkoutStep,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { PlanPreferences } from '@stride/schemas';
import { danielsPaces } from '../science/daniels';
import { easyDaysAfterRace } from '../science/daniels-adjust';
import { addDays, daysBetween, isoWeekday, toDateKey } from '../science/dates';
import {
  FUSION_LOW_VOLUME_KM,
  MARATHON_PACE_VOLUME_KM,
  type MaximalEffort,
  marathonTrainingPaceSecPerKm,
  milesPerWeek,
  vickersModel1,
} from '../science/marathon';
import { thresholdSpeedFromVdot, vdotFromEffort } from '../science/vdot';
import {
  EXTRA_LONG_RUN_APART_DAYS,
  EXTRA_LONG_RUN_FRACTION,
  EXTRA_LONG_RUN_KEEP_MIN_M,
  EXTRA_LONG_RUN_MAX_SEC,
  EXTRA_LONG_RUN_MIN_M,
  EXTRA_LONG_RUN_NEXT_WEEK_FRACTION,
  EXTRA_LONG_RUN_STOP,
  EXTRA_LONG_RUN_WEEKS_OUT,
  type ExtraLongRunCheck,
  type ExtraLongRunRefusal,
  type ExtraLongRuns,
  type ExtraLongRunsHistory,
  extraLongRunEvidence,
  extraLongRunMaxM,
  extraLongRunReason,
  extraLongRunRefusal,
  withoutExtraLongRuns,
} from './extra-long-runs';
import { type PlanGuardrailContext, repairPlan, validatePlan } from './guardrail';
import {
  danielsVolumeCaps,
  HARD_LONG_RUN_MIN_SEC,
  LONG_RUN_MAX_SEC,
  type RecentRun,
  SINGLE_RUN_SPIKE_WINDOW_DAYS,
  STRIDE_MAX_SEC,
  singleRunLimitM,
  trimSessionToCaps,
} from './guardrail-daniels';
import { validateDanielsTaper } from './guardrail-taper';
import {
  MARATHON_2Q_SESSIONS,
  MARATHON_LONG_RUN_MAX_M,
  MARATHON_LONG_RUN_MIN_M,
  MARATHON_LONG_RUN_TARGET_M,
  MARATHON_READINESS_LONG_RUN_M,
  MARATHON_READINESS_WINDOW_WEEKS,
  MARATHON_SPLIT_M_FROM_KM,
  MARATHON_VDOT_THIRD_WEEKS,
  type MarathonQ1,
  type MarathonQ2,
  type MarathonVolumeTier,
  marathon2QWeek,
  marathonBaseWeeks,
  marathonLong30kCount,
  marathonLong30kWeeks,
  marathonTrainingVdot,
  marathonVolumeTier,
} from './marathon-plan';
import {
  alignToRace,
  aWeeks,
  clampBuildWeeks,
  makeSession,
  resolveRaceDistanceM,
  weekDistanceM,
} from './planner';
import {
  allocateDanielsPhases,
  type DanielsAllocationOptions,
  type DanielsPhase,
  danielsToPlanPhase,
  MILEAGE_HOLD_WEEKS,
  phaseIICapKm,
  progressWeeklyKm,
} from './season';
import { describeSteps, sessionTotals, withSteps } from './steps';
import {
  applyTaper,
  type RaceImportance,
  type TaperDistance,
  taperDistanceClass,
  taperLengthDays,
} from './taper';
import {
  E_DAY_MIN_MINUTES,
  planDayOfWeekday,
  STRIDES,
  type WeekTemplate,
  type WeekTemplateDay,
  weekTemplate,
} from './week-template';
import { DANIELS_WORKOUTS, danielsWorkout, workoutsFor } from './workouts';

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

/**
 * Engineering default: without a chosen peak, the season may build to 30%
 * above the athlete's current weekly distance (DRF4 ch. 4 leaves the peak to
 * the runner; the hold-then-step rule sets how fast it is reached).
 */
export const DANIELS_DEFAULT_PEAK_FACTOR = 1.3;
/**
 * Engineering default: without a 30-day longest run (or recent runs), assume
 * it was this share of the current weekly distance (a typical long-run
 * share; DRF4 ch. 4 caps it at 25–30%).
 */
export const DEFAULT_LONGEST_RUN_SHARE = 0.25;
/**
 * Engineering default: the builder keeps each loading week's TSS within this
 * ratio of the previous loading week, under the legacy ramp guard's 1.35
 * (`MAX_WEEKLY_RAMP`), shrinking the week's km when a step or a new phase's
 * quality would jump it.
 */
export const DANIELS_BUILDER_RAMP = 1.3;
/**
 * Half marathon long run: 18–24 km (DRF4 ch. 15; Fokkema 2020), so never
 * over 24 km; it reaches 18–24 km once the week's long-run share allows.
 */
export const HALF_LONG_RUN_MAX_M = 24_000;
/**
 * Engineering default: metres every planned run stays under its limit (the
 * single-run spike and the long-run share), so rounding never tips it over.
 */
export const BUILDER_MARGIN_M = 5;
/**
 * Engineering default: a quality session's E warm-up and cool-down may shrink
 * to this share of their length to fit under the single-run limit.
 */
export const Q_EASY_MIN_FRACTION = 0.4;
/**
 * Engineering default: bound the ramp loop that shrinks a week's km until its
 * TSS is within {@link DANIELS_BUILDER_RAMP}.
 */
const RAMP_ITERS = 6;
/**
 * A week keeps at least this many runs when it can (E days are not dropped
 * below it): with two runs the longer is always over the legacy guardrail's
 * 45% long-run share.
 */
export const MIN_WEEK_RUNS = 3;
/** Engineering default: the longest session stays under this share of the week's minutes (legacy cap 45%). */
export const LONGEST_SESSION_TIME_SHARE = 0.44;

/**
 * Engineering default: quality sessions (warm-up and cool-down included) take
 * at most this share of the week's planned distance; at low volume the later
 * Q days become E days instead.
 */
export const Q_MAX_WEEK_SHARE = 0.5;
/** Engineering default: bound the week-sizing passes (trim to caps, pad cool-downs). */
const SIZE_PASSES = 10;
/** Engineering default: a week this close to its target (metres) needs no padding. */
const PAD_MIN_M = 200;

/** Why a marked long run is this long (#1219). */
const EXTRA_LONG_RUN_RATIONALE = `You asked for longer long runs. This one goes past the normal limits: up to 40% of the week and 3 hours. ${EXTRA_LONG_RUN_STOP} It costs more recovery, so the week after it is easier.`;

/** A quality-session family the builder fills a Q slot with. H = I by time (DRF4 Table 4.3). */
export type DanielsQFamily = 'M' | 'T' | 'I' | 'H' | 'R';

// ---------------------------------------------------------------------------
// Params and result
// ---------------------------------------------------------------------------

/** Longer long runs (#1219) already done, or still ahead in a week that stays, in a plan whose rest is rebuilt. */
export interface ExtraLongRunsDone {
  /** What the normal limits would have given on those days: the other runs are measured by it. */
  normalM: readonly RecentRun[];
  /** The week after the last of them stays easier. `index` counts the rebuilt weeks from 0. */
  easierWeek?: { index: number; maxKm: number };
  /** For a new plan instead of {@link easierWeek}: the ones of the plan it replaces, oldest first. */
  replaced?: readonly ReplacedLongRun[];
}

/** A longer long run (#1219) of a plan that a new one replaces. */
export interface ReplacedLongRun {
  /** The day it was run, or its planned day while it is still ahead. */
  date: string;
  done: boolean;
  /** The most the week after it may hold. */
  nextWeekMaxKm: number;
}

/**
 * What a new plan from `startDate` keeps of the last longer long run (#1219) before it, run or still
 * to come: the easier week, and the last day without another one.
 */
export function afterReplacedLongRun(
  done: ExtraLongRunsDone | undefined,
  startDate: string,
): { easierWeek?: ExtraLongRunsDone['easierWeek']; notUntil?: string } {
  const last = done?.replaced?.filter((r) => r.done || r.date < startDate).at(-1);
  if (!last) return {};
  const index = Math.floor(daysBetween(startDate, addDays(last.date, 7)) / 7);
  return {
    notUntil: addDays(last.date, EXTRA_LONG_RUN_APART_DAYS),
    ...(index >= 0 ? { easierWeek: { index, maxKm: last.nextWeekMaxKm } } : {}),
  };
}

export interface DanielsPlanParams {
  /** The goal race: distance (5k, 10k, half or a custom distance up to 30 km), date, goal time. */
  goal: RaceGoal;
  /** Availability (PLAN-021). Default: `goal.preferences`, else the schema defaults. */
  preferences?: PlanPreferencesInput;
  /** The athlete's current VDOT: `resolveCurrentVdot(...).vdot` (PLAN-003). */
  vdot: number;
  /** Current weekly distance, km: week 1's level (never their peak). */
  recentWeeklyKm: number;
  /** Longest run of the last 30 days, metres (the single-run spike baseline). */
  longestRecentRunM?: number;
  /** Completed runs or `DailyLoad` days before the plan, for the spike baseline. */
  recentRuns?: readonly RecentRun[];
  /** Requested start (YYYY-MM-DD or ISO). A race plan is aligned to end on race day. */
  startDate: string;
  weeks: number;
  /** The reference instant: stamps `createdAt`. */
  asOf: string;
  planId: string;
  /** `race` (default) or `build` (no race, no taper; MVP-026). */
  kind?: PlanKind;
  /**
   * The most km of each week from the first on, for a runner coming back after
   * missed training: the weeks climb to the plan's own level instead of starting
   * at it. A week past the end of the list has no such limit.
   */
  weekMaxKm?: readonly number[];
  /** The peak weekly km; default {@link DANIELS_DEFAULT_PEAK_FACTOR} x current. */
  peakKm?: number;
  /** Where the season starts (DRF4 ch. 10 skip rules, see `danielsEntryOptions`). */
  entry?: DanielsAllocationOptions;
  /** Default `goal`. */
  importance?: RaceImportance;
  /**
   * Marathon (PLAN-024): the long run's aim, metres, clamped to 30–35 km
   * (Fokkema 2020). Default {@link MARATHON_LONG_RUN_TARGET_M}.
   */
  longRunTargetM?: number;
  /** Marathon (PLAN-024): runs of 30 km or more in the last 12 weeks, 2–5. Default 3. */
  longRuns30k?: number;
  /**
   * Marathon (PLAN-024): a recent maximal race, for the volume-aware Vickers
   * marathon time (PLAN-005): under 80 km/week M pace is never faster than it.
   */
  recentRace?: MaximalEffort;
  /**
   * Marathon (#1219): this is the rest of a plan under way, so the option for
   * longer long runs does not ask for a new plan's longest recent run.
   */
  underWay?: boolean;
  /** #1219: the real runs the option is judged by; without them the numbers given above are taken as they are. */
  extraLongRunsHistory?: ExtraLongRunsHistory;
  /** #1219: a plan that has the option: whether the runner really runs enough of it. */
  extraLongRunsEnough?: boolean;
  /** #1219: no longer long run up to this day (YYYY-MM-DD), so soon after a break, an illness or pain. */
  extraLongRunsNotUntil?: string;
  /** #1219: the plan has longer long runs already; it keeps them from {@link EXTRA_LONG_RUN_KEEP_MIN_M} on. */
  extraLongRunsKept?: boolean;
  /** #1219: the runner is coming back from a break, an illness or pain, so no longer long runs now. */
  extraLongRunsPaused?: boolean;
  /** #1219: the longer long runs of this plan, or of the one it replaces, the runner has done already. */
  extraLongRunsDone?: ExtraLongRunsDone;
  /**
   * PLAN-026: the athlete side of the guardrail context (seed CTL/ATL and
   * experience), so the GOAL §7 CTL ramp cap is validated and repaired with
   * the rest. Absent: the cold-start TSS ramp, as before.
   */
  athleteContext?: Pick<PlanGuardrailContext, 'seedCtl' | 'seedAtl' | 'experienceLevel'>;
}

/** What the marathon builder decided and found (PLAN-024). Every number is computed in core. */
export interface MarathonPlanInfo {
  /** The current VDOT the plan was asked for. */
  currentVdot: number;
  /** The goal marathon VDOT: from the goal time, else the current VDOT. */
  goalVdot: number;
  /** Training VDOT of each week, week 1 first (DRF4 ch. 16: goal − 2, +1, +1, capped at current). */
  trainingVdot: number[];
  /** M pace of each week, s/km (Vickers-aware under 80 km/week, PLAN-005). */
  mPaceSecPerKm: number[];
  /** The Vickers model 1 marathon time from `recentRace` at the peak volume, when given. */
  vickersMarathonSec?: number;
  /** Phase-I-style base weeks before the 2Q weeks. */
  baseWeeks: number;
  /** Weeks of the 2Q template the plan uses (its last N weeks). */
  twoQWeeks: number;
  /** The long-run aim, metres (30–35 km). */
  longRunTargetM: number;
  /** Runs of 30 km or more, in order. */
  longRuns30k: Array<{ weekNumber: number; weeksToRace: number; distanceM: number }>;
  /** The longest run in the final 10 weeks, metres (the race excluded). */
  longestFinalWeeksM: number;
  /** Set when that longest run is under 25 km (Fokkema 2020). */
  readinessWarning?: string;
  /** Volume tier of the peak week: under 40 km low, from 65 km performance. */
  volumeTier: MarathonVolumeTier;
  /** Plain-language advisories (volume tier, goal realism, readiness, recovery). */
  advisories: string[];
  /** Easy days after the race (DRF4 ch. 16: 14 after a marathon). */
  postRaceEasyDays: number;
}

export interface DanielsPlanResult {
  plan: TrainingPlan;
  /** The guardrail context the plan was validated with (pass it to `validatePlan` again). */
  guardrailContext: PlanGuardrailContext;
  /** What `repairPlan` changed (empty when the built plan already validated). */
  repairs: GuardrailViolation[];
  /** The plan as built, before `repairPlan` changed it (absent when it did not have to). */
  unrepaired?: TrainingPlan;
  /** The final validation: always valid; warnings are kept. */
  validation: PlanValidation;
  /** Marathon race plans only (PLAN-024). */
  marathon?: MarathonPlanInfo;
  /** #1219: what became of the runner's wish for longer long runs; absent without one. */
  extraLongRuns?: ExtraLongRuns;
}

// ---------------------------------------------------------------------------
// Validation for Daniels plans
// ---------------------------------------------------------------------------

/**
 * `validatePlan` plus, for a race plan, {@link validateDanielsTaper}. The
 * taper check stays outside `validatePlan` (decision recorded in PLAN-023):
 * `repairPlan` has no taper repair, so adding it there would break the
 * "every reported error is repairable" contract and the pinned
 * `daniels-guardrail.json` cases; the builder runs both.
 */
export function validateDanielsPlan(
  plan: TrainingPlan,
  ctx: PlanGuardrailContext = {},
): PlanValidation {
  const base = validatePlan(plan, ctx);
  const taper = plan.kind === 'build' ? [] : validateDanielsTaper(plan);
  const violations = [...base.violations, ...taper];
  return { valid: !violations.some((v) => v.severity === 'error'), violations, repaired: false };
}

// ---------------------------------------------------------------------------
// Slot filling
// ---------------------------------------------------------------------------

/**
 * What the long-run (L) slot holds: the long run, an M session (half, even
 * weeks; the marathon's M-run week) or the marathon's T-L-T session.
 */
type LongRole = 'long' | 'M' | 'TLT';

/** The Q families for a week, Q1 first, and the L slot's role. */
export interface WeekEmphasis {
  q: DanielsQFamily[];
  long: LongRole;
}

/**
 * Phase emphasis for a week (DRF4 ch. 13 for 5k/10k, ch. 15 for the half).
 * `phaseWeek` is 1-based within the phase; `rotationWeek` is 1-based over
 * the season's phase II–IV weeks (the half's 2-week rotation).
 */
export function weekEmphasis(
  cls: TaperDistance,
  phase: DanielsPhase,
  phaseWeek: number,
  rotationWeek: number,
  build = false,
): WeekEmphasis {
  if (phase === 'I') return { q: [], long: 'long' };
  if (cls === 'half') {
    return rotationWeek % 2 === 1 ? { q: ['T', 'R'], long: 'long' } : { q: ['T', 'I'], long: 'M' };
  }
  if (phase === 'II') {
    // R first with some T; every third week an H session and an M run.
    return phaseWeek % 3 === 0
      ? { q: ['H', 'M', 'R'], long: 'long' }
      : { q: ['R', 'T', 'R'], long: 'long' };
  }
  if (phase === 'III') {
    // I primary; L weeks and M weeks alternate. III-lite (build) drops Q3.
    const second: DanielsQFamily = phaseWeek % 2 === 1 ? 'T' : 'M';
    return { q: build ? ['I', second] : ['I', second, 'R'], long: 'long' };
  }
  // IV: T primary, R and I now and then.
  return { q: ['T', phaseWeek % 2 === 1 ? 'R' : 'I', 'T'], long: 'long' };
}

/** One day's plan before sizing. */
interface DayFill {
  day: number;
  kind: 'L' | 'Q' | 'E' | 'E+strides' | 'rest';
  family?: DanielsQFamily;
  longRole?: LongRole;
  /** Marathon: the library ids to try, in order (else the family's ids). */
  ids?: readonly string[];
  /** Marathon: rotate through `ids` by use (default) or always try them in order. */
  rotate?: boolean;
  /** Marathon: the rotation counter's key (default the family). */
  useKey?: string;
}

const prevDay = (d: number) => ((d + 5) % 7) + 1;

/** Cyclic distance in days between two days of the week. */
const cyclicGap = (a: number, b: number) => Math.min((a - b + 7) % 7, (b - a + 7) % 7);

/**
 * Fill a 2Q marathon week (DRF4 ch. 16): Q1 in the long-run slot (an M run,
 * T-L-T or the long run) and Q2 in one of the template's Q slots, the one
 * farthest from the long run that is not the day after it (Q after a long run
 * over 90 min is forbidden outside race week, PLAN-013); the other Q slots
 * become E days, so 2–3 E days sit between the two Q sessions.
 */
function fillMarathonWeek(t: WeekTemplate, q1: MarathonQ1, q2: MarathonQ2): DayFill[] {
  const lDay = t.days.find((d) => d.slot === 'L')?.day;
  const usable = t.days
    .filter((d) => d.slot === 'Q1' || d.slot === 'Q2' || d.slot === 'Q3')
    .filter((d) => !(lDay && prevDay(d.day) === lDay));
  let q2Day: number | undefined;
  for (const d of usable) {
    if (
      q2Day === undefined ||
      (lDay !== undefined && cyclicGap(d.day, lDay) > cyclicGap(q2Day, lDay))
    ) {
      q2Day = d.day;
    }
  }
  return t.days.map((d: WeekTemplateDay): DayFill => {
    if (d.slot === 'L') return { day: d.day, kind: 'L', longRole: q1 };
    if (d.slot === 'rest') return { day: d.day, kind: 'rest' };
    if (d.slot === 'E' || d.slot === 'E+strides') return { day: d.day, kind: d.slot };
    if (d.day !== q2Day) return { day: d.day, kind: 'E' };
    return q2 === 'IR'
      ? { day: d.day, kind: 'Q', family: 'I', ids: [MARATHON_2Q_SESSIONS.ir], rotate: false }
      : { day: d.day, kind: 'Q', family: 'T' };
  });
}

/**
 * Fill a week's template: Q slots get the emphasis' families in calendar
 * order (Q1 first); a Q slot without a family becomes an E day. For the half,
 * a Q slot the day after the L slot becomes E (cyclic), because the L slot is
 * hard there (a long run over 90 min, or an M session).
 */
function fillWeek(t: WeekTemplate, emphasis: WeekEmphasis, cls: TaperDistance): DayFill[] {
  const lDay = t.days.find((d) => d.slot === 'L')?.day;
  const qDays = t.days.filter((d) => d.slot === 'Q1' || d.slot === 'Q2' || d.slot === 'Q3');
  const usable = qDays.filter(
    (d) => !(cls === 'half' && emphasis.q.length > 0 && lDay && prevDay(d.day) === lDay),
  );
  const families = new Map<number, DanielsQFamily>();
  usable.forEach((d, i) => {
    const f = emphasis.q[i];
    if (f) families.set(d.day, f);
  });
  return t.days.map((d: WeekTemplateDay): DayFill => {
    if (d.slot === 'L') return { day: d.day, kind: 'L', longRole: emphasis.long };
    if (d.slot === 'rest') return { day: d.day, kind: 'rest' };
    if (d.slot === 'E' || d.slot === 'E+strides') return { day: d.day, kind: d.slot };
    const f = families.get(d.day);
    return f ? { day: d.day, kind: 'Q', family: f } : { day: d.day, kind: 'E' };
  });
}

const isHardFill = (f: DayFill | undefined) => f?.kind === 'Q';

// ---------------------------------------------------------------------------
// Sessions
// ---------------------------------------------------------------------------

interface Anchors {
  vdot: number;
  thresholdSpeedMps: number;
}

const dist = (s: WorkoutSuggestion) => s.targetDistanceM ?? 0;
const dur = (s: WorkoutSuggestion) => s.targetDurationSec ?? 0;
const isRepeat = (s: WorkoutStep): s is Extract<WorkoutStep, { repeat: number }> => 'repeat' in s;

/** The session with the plan's pace anchors (PLAN-010). */
function anchored(s: WorkoutSuggestion, a: Anchors): WorkoutSuggestion {
  return { ...s, vdot: a.vdot, thresholdSpeedMps: a.thresholdSpeedMps };
}

/** Metres per second of a `type` session at these anchors (as `makeSession` paces it: E runs from the E range, PLAN-028). */
function speedOf(type: WorkoutType, a: Anchors): number {
  const probe = makeSession(type, 60, a.thresholdSpeedMps, { vdot: a.vdot });
  return dist(probe) / dur(probe);
}

/** A `type` run of about `m` metres at its own pace, minutes derived. */
function runOfDistance(
  type: 'easy' | 'long',
  m: number,
  a: Anchors,
  opts: { date?: string; rationale?: string; description?: string; title?: string },
): WorkoutSuggestion {
  const min = m / speedOf(type, a) / 60;
  const s = makeSession(type, min, a.thresholdSpeedMps, {
    vdot: a.vdot,
    ...(opts.date ? { date: opts.date } : {}),
    ...(opts.rationale ? { rationale: opts.rationale } : {}),
    ...(opts.description ? { description: opts.description } : {}),
  });
  return anchored(opts.title ? { ...s, title: opts.title } : s, a);
}

/** The session type whose `makeSession` intensity scores a step intensity's time. */
const STEP_TSS_TYPE: Record<StepIntensity, WorkoutType | undefined> = {
  E: 'easy',
  jog: 'recovery',
  M: 'tempo',
  T: 'threshold',
  I: 'interval',
  R: 'repetition',
  walk: undefined,
  rest: undefined,
};

/**
 * TSS of a structured session: each step intensity's minutes scored like the
 * matching `makeSession` type (E easy, jog recovery, M tempo, T threshold, I
 * interval, R repetition; walk and rest score nothing), so an E warm-up is
 * not scored as quality.
 */
export function structuredSessionTss(steps: readonly WorkoutStep[], threshold: number): number {
  const by = sessionTotals(steps).byIntensity;
  let tss = 0;
  for (const [i, type] of Object.entries(STEP_TSS_TYPE) as Array<[StepIntensity, WorkoutType]>) {
    const sec = by[i].durationSec;
    if (type && sec > 0) tss += ((makeSession(type, 60, threshold).targetTss ?? 0) * sec) / 3600;
  }
  return Math.round(tss);
}

function tssOf(s: WorkoutSuggestion, threshold: number): number {
  return s.steps
    ? structuredSessionTss(s.steps, threshold)
    : (makeSession(s.type, dur(s) / 60, threshold).targetTss ?? 0);
}

function scaleLeaf(step: SimpleStep, f: number): SimpleStep {
  if (step.distanceM !== undefined) {
    return { ...step, distanceM: Math.max(1, Math.round(step.distanceM * f)) };
  }
  return { ...step, durationSec: Math.max(1, Math.round((step.durationSec ?? 0) * f)) };
}

/** A repeat block of strides (short timed R reps), never shortened. */
function isStrideBlock(step: WorkoutStep): boolean {
  return (
    isRepeat(step) &&
    step.steps.every(
      (l) =>
        l.kind !== 'work' ||
        (l.intensity === 'R' &&
          l.distanceM === undefined &&
          (l.durationSec ?? 0) <= STRIDE_MAX_SEC),
    )
  );
}

/**
 * The plan with every metric session text in `units`: the taper and the
 * guardrail repairs write theirs in metric (#1166).
 */
function inUnits(plan: TrainingPlan, units: Units): TrainingPlan {
  if (units === 'metric') return plan;
  const convert = (s: WorkoutSuggestion): WorkoutSuggestion => {
    if (!s.steps?.length) return s;
    const metric = describeSteps(s.steps);
    const own = describeSteps(s.steps, units);
    return {
      ...s,
      ...(s.title?.endsWith(metric) ? { title: s.title.slice(0, -metric.length) + own } : {}),
      ...(s.description === metric ? { description: own } : {}),
    };
  };
  return {
    ...plan,
    weeks: plan.weeks.map((w) => ({
      ...w,
      days: w.days.map((d) => ({ ...d, sessions: d.sessions.map(convert) })),
    })),
  };
}

function restep(s: WorkoutSuggestion, steps: WorkoutStep[], units: Units): WorkoutSuggestion {
  return { ...withSteps(s, steps), description: describeSteps(steps, units) };
}

/**
 * Fit a structured quality session under `maxM` metres (the single-run limit
 * or the long-run budget): shrink its top-level E warm-up and cool-down (to at
 * least {@link Q_EASY_MIN_FRACTION}), then drop reps from the largest repeat
 * block (never below one, never the strides). Paces never change. Returns
 * undefined when it still does not fit.
 */
export function fitQualityToDistance(
  s: WorkoutSuggestion,
  maxM: number,
  units: Units = 'metric',
): WorkoutSuggestion | undefined {
  if (dist(s) <= maxM) return s;
  if (!s.steps) return undefined;
  let steps = [...s.steps];
  const easyIdx = steps
    .map((st, i) => (!isRepeat(st) && st.intensity === 'E' ? i : -1))
    .filter((i) => i >= 0);
  const easyM = easyIdx.reduce((a, i) => a + sessionTotals([steps[i] as WorkoutStep]).distanceM, 0);
  const excess = dist(s) - maxM;
  if (easyM > 0) {
    // Aim a few metres under, so rounding the steps cannot tip it over.
    const f = Math.max(Q_EASY_MIN_FRACTION, 1 - (excess + BUILDER_MARGIN_M * 2) / easyM);
    steps = steps.map((st, i) => (easyIdx.includes(i) ? scaleLeaf(st as SimpleStep, f) : st));
  }
  let out = restep(s, steps, units);
  for (let iter = 0; iter < 50 && dist(out) > maxM; iter++) {
    let idx = -1;
    let most = 1;
    steps.forEach((st, i) => {
      if (isRepeat(st) && !isStrideBlock(st) && st.repeat > most) {
        most = st.repeat;
        idx = i;
      }
    });
    if (idx < 0) break;
    steps = steps.map((st, i) =>
      i === idx && isRepeat(st) ? { ...st, repeat: st.repeat - 1 } : st,
    );
    out = restep(s, steps, units);
  }
  if (dist(out) > maxM) return undefined;
  return {
    ...out,
    rationale: `${s.rationale} Shortened to stay within +10% of your longest recent run.`,
  };
}

/**
 * Add about `m` metres of E running to a structured session's cool-down (a
 * new E cool-down step when it has none). Work and paces are unchanged.
 */
export function padCooldown(
  s: WorkoutSuggestion,
  m: number,
  units: Units,
  anchors: { vdot: number },
): WorkoutSuggestion {
  if (!s.steps || m <= 0) return s;
  const steps = [...s.steps];
  let idx = -1;
  steps.forEach((st, i) => {
    if (!isRepeat(st) && st.intensity === 'E' && st.kind === 'cooldown') idx = i;
  });
  const p = danielsPaces(anchors.vdot);
  const easy = {
    fastSecPerKm: Math.round(p.easy.fast.secPerKm),
    slowSecPerKm: Math.round(p.easy.slow.secPerKm),
  };
  if (idx < 0) {
    const sec = Math.round((m * (easy.fastSecPerKm + easy.slowSecPerKm)) / 2 / 1000);
    steps.push({ kind: 'cooldown', intensity: 'E', durationSec: sec, paceRange: easy });
  } else {
    const leaf = steps[idx] as SimpleStep;
    const range = leaf.paceRange ?? easy;
    const mid = (range.fastSecPerKm + range.slowSecPerKm) / 2;
    steps[idx] =
      leaf.distanceM !== undefined
        ? { ...leaf, distanceM: Math.round(leaf.distanceM + m) }
        : { ...leaf, durationSec: Math.round((leaf.durationSec ?? 0) + (m * mid) / 1000) };
  }
  return restep(s, steps, units);
}

/** Library ids for a family at this volume and VDOT (H: the time-based I sessions). */
function idsFor(family: DanielsQFamily, weeklyKm: number, vdot: number): string[] {
  if (family === 'H') {
    const ids = workoutsFor('I', weeklyKm, { vdot });
    const h = ids.filter((id) => DANIELS_WORKOUTS[id]?.title.includes(' H ') === true);
    return h.length > 0 ? h : ids;
  }
  return workoutsFor(family, weeklyKm, { vdot });
}

// ---------------------------------------------------------------------------
// Week builder
// ---------------------------------------------------------------------------

interface HistoryRun {
  abs: number;
  distanceM: number;
}

interface WeekContext {
  weekNumber: number;
  phase: DanielsPhase;
  phaseWeek: number;
  fills: DayFill[];
  /** The next week's fills (day 1 follows this week's day 7). */
  nextFills?: DayFill[];
  startDate: string;
  anchors: Anchors;
  units: Units;
  cls: TaperDistance;
  /** Longest run the single-run rule allows this week (every day of it). */
  limitM: number;
  /** Per-family rotation counters (shared over the season). */
  uses: Map<string, number>;
  /** Marathon: the M pace (s/km) M steps are slowed to (PLAN-024). */
  mPaceSecPerKm?: number;
  /** Marathon: the longest the long-run slot may be this week, metres (35 km, or under 30 km). */
  marathonLongMaxM?: number;
  /** #1219: the most this week's long run may be with the option for longer ones, metres. */
  extraLongMaxM?: number;
  /** #1219: `limitM` for that run, from the runs that count for the option. */
  extraLimitM?: number;
  /** #1219: the share of the runner's recent running that counts for the option, 0-1. */
  extraShare?: number;
  /** #1219: `limitM` as it would be without the option; it holds for every other run. */
  otherLimitM?: number;
}

/** Day 7 sees days -23..6: runs from this many days before a week on are in every day's window. */
const WEEK_LIMIT_DAYS = 23;

/** The longest the week's runs may be: the spike limit over runs every day of the week can see. */
function weekLimitM(history: readonly HistoryRun[], weekStartAbs: number): number {
  const prior = history
    .filter((r) => r.abs < weekStartAbs && r.abs >= weekStartAbs - WEEK_LIMIT_DAYS)
    .map((r) => r.distanceM);
  const base = prior.length > 0 ? Math.max(...prior) : 0;
  return singleRunLimitM(base) - BUILDER_MARGIN_M;
}

/**
 * Slow a session's M steps to `secPerKm` when that is slower than their
 * Daniels M pace (PLAN-024: the Vickers-aware marathon training pace). Work
 * amounts are unchanged; totals are re-derived from the steps.
 */
export function withMarathonPace(
  s: WorkoutSuggestion,
  secPerKm: number,
  units: Units = 'metric',
): WorkoutSuggestion {
  if (!s.steps) return s;
  const pace = Math.round(secPerKm);
  let changed = false;
  const slow = (leaf: SimpleStep): SimpleStep => {
    if (leaf.intensity !== 'M' || !leaf.paceRange || leaf.paceRange.slowSecPerKm >= pace) {
      return leaf;
    }
    changed = true;
    return { ...leaf, paceRange: { fastSecPerKm: pace, slowSecPerKm: pace } };
  };
  const steps = s.steps.map((st) =>
    isRepeat(st) ? { ...st, steps: st.steps.map(slow) } : slow(st),
  );
  if (!changed) return s;
  const out = restep(s, steps, units);
  return s.label === 'M' ? { ...out, targetPaceSecPerKm: pace } : out;
}

/** What a Q slot is filled from: a family's library ids, or (marathon) explicit ids first. */
interface QualitySpec {
  family: DanielsQFamily;
  ids?: readonly string[];
  rotate?: boolean;
  useKey?: string;
  /** With `rotate: false`: fall back to the family's ids when no explicit id fits (default true). */
  fallback?: boolean;
}

function qualitySession(
  spec: QualitySpec,
  plannedKm: number,
  maxM: number,
  ctx: WeekContext,
  date: string,
): WorkoutSuggestion | undefined {
  const { anchors, units } = ctx;
  const build = (id: string): WorkoutSuggestion | undefined => {
    let s = danielsWorkout(id, { vdot: anchors.vdot, weeklyKm: plannedKm, units });
    if (ctx.mPaceSecPerKm !== undefined) s = withMarathonPace(s, ctx.mPaceSecPerKm, units);
    s = trimSessionToCaps(s, plannedKm * 1000).session;
    const fit = fitQualityToDistance(s, maxM, units);
    if (!fit) return undefined;
    const out = { ...fit, date };
    return { ...out, targetTss: tssOf(out, anchors.thresholdSpeedMps) };
  };
  // Marathon: explicit ids tried in order (no rotation), then the family's.
  if (spec.ids && spec.rotate === false) {
    for (const id of spec.ids) {
      const s = build(id);
      if (s) return s;
    }
    if (spec.fallback === false) return undefined;
  }
  const key = spec.useKey ?? spec.family;
  const ids =
    spec.ids && spec.rotate !== false ? spec.ids : idsFor(spec.family, plannedKm, anchors.vdot);
  if (ids.length === 0) return undefined;
  const n = ctx.uses.get(key) ?? 0;
  ctx.uses.set(key, n + 1);
  // The rotation's session first; when it cannot fit, the next ones in turn.
  for (let k = 0; k < ids.length; k++) {
    const s = build(ids[(n + k) % ids.length] as string);
    if (s) return s;
  }
  return undefined;
}

/** What each Daniels phase is for (DRF4 ch. 10); the coach narrates these (PLAN-027). */
export const DANIELS_PHASE_NAME: Readonly<Record<DanielsPhase, string>> = {
  I: 'foundation and injury prevention',
  II: 'early quality',
  III: 'transition quality',
  IV: 'final quality',
};

const FAMILY_NAME: Record<DanielsQFamily, string> = {
  M: 'marathon pace (M)',
  T: 'threshold (T)',
  I: 'intervals (I)',
  H: 'hard-by-time intervals (H)',
  R: 'repetitions (R)',
};

/**
 * The deterministic focus line of a loading week. `q` is the Q families the
 * week holds, in calendar order (the half's long-run slot is its Q1).
 */
export function danielsWeekFocus(
  cls: TaperDistance,
  phase: DanielsPhase,
  q: readonly DanielsQFamily[],
  longRole: 'long' | 'M' | 'TLT' = 'long',
  build = false,
): string {
  const name =
    build && phase === 'III'
      ? 'Phase III-lite, transition quality'
      : `Phase ${phase}, ${DANIELS_PHASE_NAME[phase]}`;
  if (phase === 'I') return `${name}: easy running and strides build the base; no quality yet.`;
  if (cls === 'half') {
    const q1 = longRole === 'M' ? 'Q1 an M run' : 'Q1 the long run';
    const rest = q.map((f, i) => `Q${i + 2} ${FAMILY_NAME[f]}`);
    return `${name}: half-marathon rotation, ${[q1, ...rest].join(', ')}.`;
  }
  if (q.length === 0) return `${name}: easy running and the long run this week.`;
  return `${name}: ${q.map((f, i) => `Q${i + 1} ${FAMILY_NAME[f]}`).join(', ')}, plus the long run.`;
}

/**
 * Build one loading week to `plannedKm`: quality sessions from the library
 * (trimmed to the caps and fitted under the single-run limit), then the long
 * run (its share cap, the 150 min ceiling, the half's 18–24 km, 90 min when a
 * Q follows the next day, the single-run limit), then E days share what is
 * left. An E day under 30 minutes becomes a rest day instead (DRF4 ch. 10).
 */
function buildLoadingWeek(plannedKm: number, ctx: WeekContext): PlanWeek {
  const { anchors, fills, limitM } = ctx;
  const otherLimitM = ctx.otherLimitM ?? limitM;
  const threshold = anchors.thresholdSpeedMps;
  const targetM = plannedKm * 1000;
  const dateOf = (day: number) => addDays(ctx.startDate, (ctx.weekNumber - 1) * 7 + day - 1);
  const sessions = new Map<number, WorkoutSuggestion>();
  const caps = danielsVolumeCaps(targetM);
  const longSpeed = speedOf('long', anchors);
  const easySpeed = speedOf('easy', anchors);

  // Quality, the L slot's M session included.
  const lFill = fills.find((f) => f.kind === 'L');
  let longBudget = Math.min(caps.longM - BUILDER_MARGIN_M, limitM, LONG_RUN_MAX_SEC * longSpeed);
  if (ctx.cls === 'half') {
    longBudget = Math.min(longBudget, HALF_LONG_RUN_MAX_M - BUILDER_MARGIN_M);
  }
  // Marathon: never over 35 km (Fokkema 2020), or under 30 km outside the 30 km weeks.
  const marathonMax =
    ctx.marathonLongMaxM !== undefined ? ctx.marathonLongMaxM - BUILDER_MARGIN_M : undefined;
  if (marathonMax !== undefined) longBudget = Math.min(longBudget, marathonMax);
  const nextOf = (day: number) =>
    day === 7 ? ctx.nextFills?.find((f) => f.day === 1) : fills.find((f) => f.day === day + 1);
  if (lFill && isHardFill(nextOf(lFill.day))) {
    longBudget = Math.min(longBudget, HARD_LONG_RUN_MIN_SEC * longSpeed);
  }
  // #1219: the option loosens only the long run's own budget. The other runs
  // keep `baseBudget`, the budget without it.
  const baseBudget = Math.min(longBudget, otherLimitM);
  let extra = false;
  if (ctx.extraLongMaxM !== undefined && !(lFill && isHardFill(nextOf(lFill.day)))) {
    const loosened = Math.min(
      targetM * (ctx.extraShare ?? 1) * EXTRA_LONG_RUN_FRACTION - BUILDER_MARGIN_M,
      Math.min(limitM, ctx.extraLimitM ?? limitM),
      EXTRA_LONG_RUN_MAX_SEC * longSpeed - BUILDER_MARGIN_M,
      ctx.extraLongMaxM,
    );
    extra = loosened > longBudget;
    if (extra) longBudget = loosened;
  }
  for (const f of fills) {
    const isLQ = f.kind === 'L' && (f.longRole === 'M' || f.longRole === 'TLT');
    if (f.kind !== 'Q' && !isLQ) continue;
    let spec: QualitySpec = {
      family: f.family as DanielsQFamily,
      ...(f.ids ? { ids: f.ids } : {}),
      ...(f.rotate !== undefined ? { rotate: f.rotate } : {}),
      ...(f.useKey ? { useKey: f.useKey } : {}),
    };
    // The half's M run stands in for the long run, so it gets the long run's budget.
    let maxM = isLQ ? Math.min(otherLimitM, baseBudget) : otherLimitM;
    if (isLQ && f.longRole === 'TLT') {
      // Marathon T-L-T (a long run with T, DRF4 ch. 16): the long run's budget.
      spec = { family: 'T', ids: [MARATHON_2Q_SESSIONS.tlt], rotate: false, fallback: false };
    } else if (isLQ && marathonMax !== undefined) {
      // Marathon M run (not a long run, so not under the long-run share): the
      // week's combination session first, then the Table 4.1 M sessions in turn.
      const combo =
        plannedKm >= MARATHON_SPLIT_M_FROM_KM
          ? MARATHON_2Q_SESSIONS.splitM
          : MARATHON_2Q_SESSIONS.mt;
      spec = {
        family: 'M',
        ids: [combo, ...workoutsFor('M', plannedKm, { vdot: anchors.vdot })],
        useKey: 'marathon-M',
      };
      maxM = Math.min(otherLimitM, marathonMax, LONG_RUN_MAX_SEC * longSpeed);
    } else if (isLQ) {
      spec = { family: 'M' };
    }
    const s = qualitySession(spec, plannedKm, maxM, ctx, dateOf(f.day));
    if (s) sessions.set(f.day, anchored(s, anchors));
  }
  // Low volume: quality days (warm-ups included) beyond their share of the
  // week become E days, the latest first.
  const qDays = fills.filter((f) => f.kind === 'Q' && sessions.has(f.day)).map((f) => f.day);
  const qTotal = () =>
    qDays.reduce(
      (a, d) => a + (sessions.has(d) ? dist(sessions.get(d) as WorkoutSuggestion) : 0),
      0,
    );
  for (let i = qDays.length - 1; i > 0 && qTotal() > Q_MAX_WEEK_SHARE * targetM; i--) {
    const d = qDays[i] as number;
    sessions.delete(d);
  }

  // The long run and the E days: the long run as large as its budget, its
  // share of the week (Daniels' 25/30%) and the legacy 44% of the minutes
  // allow; E days share the rest (never over the single-run limit; with few
  // run days an E day can be longer than the long run, whose share is
  // capped). An E day under 30 min is a rest day instead, down to
  // MIN_WEEK_RUNS runs. A Q day without a session is an E day; an L slot
  // without one (the half's M run did not fit) holds the long run.
  const minEm = E_DAY_MIN_MINUTES * 60 * easySpeed;
  let longFill: DayFill | undefined;
  let eDays: DayFill[] = [];
  let dropOrder: DayFill[] = [];
  let minKept = 0;
  const layout = () => {
    longFill = lFill && !sessions.has(lFill.day) ? lFill : undefined;
    eDays = fills.filter(
      (f) => f.kind === 'E' || f.kind === 'E+strides' || (f.kind === 'Q' && !sessions.has(f.day)),
    );
    dropOrder = [
      ...eDays.filter((f) => f.kind !== 'E+strides').reverse(),
      ...eDays.filter((f) => f.kind === 'E+strides').reverse(),
    ];
    minKept = Math.max(0, MIN_WEEK_RUNS - sessions.size - (longFill ? 1 : 0));
  };
  const timeRatio = LONGEST_SESSION_TIME_SHARE / (1 - LONGEST_SESSION_TIME_SHARE);
  // Engineering default: an E day is never longer than the long run's budget
  // nor Daniels' 150 min long-run ceiling.
  const eMaxM = Math.min(
    Math.max(baseBudget, minEm),
    LONG_RUN_MAX_SEC * easySpeed - BUILDER_MARGIN_M,
  );
  let kept = eDays.length;
  let longM = 0;
  let eM = 0;
  for (let pass = 0; pass < SIZE_PASSES; pass++) {
    layout();
    const qM = [...sessions.values()].reduce((a, x) => a + dist(x), 0);
    const qSec = [...sessions.values()].reduce((a, x) => a + dur(x), 0);
    const size = (k: number) => {
      const eOf = (l: number) => {
        if (k <= 0) return 0;
        // An E day is not over the legacy 44% of the week's minutes either.
        const free = 1 - timeRatio * (k - 1);
        const eTime =
          free > 0
            ? (timeRatio * (qSec + l / longSpeed) * easySpeed) / free - BUILDER_MARGIN_M
            : Number.POSITIVE_INFINITY;
        return Math.max(0, Math.min((targetM - qM - l) / k, otherLimitM, eTime, eMaxM));
      };
      const fits = (l: number) => {
        const e = eOf(l);
        const w = qM + l + k * e;
        const share = extra ? w * EXTRA_LONG_RUN_FRACTION : danielsVolumeCaps(w).longM;
        const capL = share - BUILDER_MARGIN_M;
        const capT = timeRatio * (qSec + (k * e) / easySpeed) * longSpeed - BUILDER_MARGIN_M;
        return l <= capL && l <= capT;
      };
      const hasLong = longFill !== undefined;
      let l = hasLong ? Math.max(0, longBudget) : 0;
      if (hasLong && !fits(l)) {
        // The largest long run that fits: bisection (l = 0 always fits).
        let lo = 0;
        let hi = l;
        for (let iter = 0; iter < 40; iter++) {
          const mid = (lo + hi) / 2;
          if (fits(mid)) lo = mid;
          else hi = mid;
        }
        l = lo;
      }
      return { l, e: eOf(l) };
    };
    kept = eDays.length;
    let sized = size(kept);
    for (const _f of dropOrder) {
      if (kept <= minKept || sized.e >= minEm) break;
      kept--;
      sized = size(kept);
    }
    longM = sized.l;
    eM = sized.e;
    // Quality trimmed to the caps of the week as sized; re-size when it changes.
    const weekM = qM + longM + kept * eM;
    let changed = false;
    for (const [day, q] of sessions) {
      const t = trimSessionToCaps(q, weekM);
      if (t.fixed.length === 0) continue;
      sessions.set(day, { ...t.session, targetTss: tssOf(t.session, threshold) });
      changed = true;
    }
    // No quality session over the legacy 44% of the week's minutes either.
    const totalSec =
      [...sessions.values()].reduce((a, x) => a + dur(x), 0) +
      longM / longSpeed +
      (kept * eM) / easySpeed;
    for (const [day, q] of sessions) {
      const allowed = timeRatio * (totalSec - dur(q));
      if (dur(q) <= allowed || dur(q) <= 0) continue;
      const fit = fitQualityToDistance(
        q,
        (dist(q) * allowed) / dur(q) - BUILDER_MARGIN_M,
        ctx.units,
      );
      if (fit) sessions.set(day, { ...fit, targetTss: tssOf(fit, threshold) });
      else sessions.delete(day);
      changed = true;
    }
    if (changed) continue;
    // Few run days: the shares cap the long run and the E days against the
    // quality sessions, so the quality days carry more E (a longer cool-down).
    const deficit = targetM - weekM;
    if (deficit <= PAD_MIN_M || sessions.size === 0) break;
    let padded = false;
    for (const [day, q] of sessions) {
      // Never longer than the week's longest E or long run.
      const longest = Math.max(eM, extra ? Math.min(longM, baseBudget) : longM);
      const room = Math.min(otherLimitM, longest) - dist(q);
      if (room <= PAD_MIN_M) continue;
      const out = padCooldown(q, Math.min(room, deficit / sessions.size), ctx.units, anchors);
      sessions.set(day, { ...out, targetTss: tssOf(out, threshold) });
      padded = true;
    }
    if (!padded) break;
  }
  layout();

  // Marked only when the long run needs the longer limits.
  const weekM = [...sessions.values()].reduce((a, x) => a + dist(x), 0) + longM + kept * eM;
  const marked =
    extra &&
    longFill !== undefined &&
    (longM > danielsVolumeCaps(weekM).longM - BUILDER_MARGIN_M ||
      longM > LONG_RUN_MAX_SEC * longSpeed);
  if (longFill) {
    sessions.set(
      longFill.day,
      runOfDistance('long', longM, anchors, {
        date: dateOf(longFill.day),
        rationale: marked
          ? EXTRA_LONG_RUN_RATIONALE
          : ctx.cls === 'half'
            ? 'The long run builds the endurance a half marathon needs (DRF4 ch. 15: 18–24 km once volume allows).'
            : ctx.marathonLongMaxM !== undefined
              ? "The long run builds marathon endurance: aiming for 30–35 km once volume allows (Fokkema et al. 2020), never over 35 km or 150 min, and held to Daniels' share of the week (DRF4 ch. 4, 16)."
              : "The long run builds aerobic endurance, held to Daniels' share of the week (DRF4 ch. 4).",
      }),
    );
  }
  const keptDays = new Set(
    eDays.filter((f) => !dropOrder.slice(0, eDays.length - kept).includes(f)).map((f) => f.day),
  );
  for (const f of eDays) {
    if (!keptDays.has(f.day) || eM <= 0) continue;
    const strides = f.kind === 'E+strides';
    const min = Math.round(eM / easySpeed / 60);
    sessions.set(
      f.day,
      runOfDistance('easy', eM, anchors, {
        date: dateOf(f.day),
        ...(strides
          ? {
              title: `Easy run + strides (${min} min)`,
              description: `${min} min at a conversational pace, then ${STRIDES.repsMin}-${STRIDES.repsMax} × ${STRIDES.secMin}-${STRIDES.secMax} s strides w/45-60 s jog.`,
              rationale:
                'Strides keep leg speed and form sharp without adding fatigue (DRF4 ch. 10).',
            }
          : {}),
      }),
    );
  }

  const days: PlanDay[] = [];
  for (let day = 1; day <= 7; day++) {
    const date = dateOf(day);
    const s =
      sessions.get(day) ??
      anchored(
        makeSession('rest', 0, threshold, {
          date,
          rationale: 'Rest lets fitness consolidate and keeps the week safe.',
        }),
        anchors,
      );
    days.push({ day, date, sessions: [s] });
  }
  return danielsWeekTotals({
    weekNumber: ctx.weekNumber,
    phase: danielsToPlanPhase(ctx.phase),
    danielsPhase: ctx.phase,
    ...(marked ? { extraLongRun: true } : {}),
    focus: '',
    days,
  });
}

/**
 * A week with `targetTss` and `targetDistanceKm` re-summed from its sessions;
 * the distance follows {@link weekDistanceM} (the race counts, PLAN-029).
 */
export function danielsWeekTotals(week: PlanWeek): PlanWeek {
  let tss = 0;
  for (const d of week.days) for (const s of d.sessions) tss += s.targetTss ?? 0;
  return {
    ...week,
    targetTss: Number(tss.toFixed(0)),
    targetDistanceKm: Number((weekDistanceM(week.days) / 1000).toFixed(1)),
  };
}

// ---------------------------------------------------------------------------
// buildDanielsPlan
// ---------------------------------------------------------------------------

const round1 = (x: number) => Number(x.toFixed(1));

function stampAnchors(plan: TrainingPlan, a: Anchors): TrainingPlan {
  return {
    ...plan,
    weeks: plan.weeks.map((w) => ({
      ...w,
      days: w.days.map((d) => ({
        ...d,
        sessions: d.sessions.map((s) =>
          s.vdot !== undefined && s.thresholdSpeedMps !== undefined
            ? s
            : {
                ...s,
                vdot: s.vdot ?? a.vdot,
                thresholdSpeedMps: s.thresholdSpeedMps ?? a.thresholdSpeedMps,
              },
        ),
      })),
    })),
  };
}

function checkParams(p: DanielsPlanParams): void {
  if (!Number.isFinite(p.vdot) || p.vdot <= 0) {
    throw new RangeError(`buildDanielsPlan: vdot must be positive, got ${p.vdot}`);
  }
  if (!Number.isFinite(p.recentWeeklyKm) || p.recentWeeklyKm <= 0) {
    throw new RangeError(
      `buildDanielsPlan: recentWeeklyKm must be positive, got ${p.recentWeeklyKm}`,
    );
  }
  if (!Number.isInteger(p.weeks) || p.weeks < 1) {
    throw new RangeError(`buildDanielsPlan: weeks must be a positive integer, got ${p.weeks}`);
  }
  if (p.peakKm !== undefined && (!Number.isFinite(p.peakKm) || p.peakKm <= 0)) {
    throw new RangeError(`buildDanielsPlan: peakKm must be positive, got ${p.peakKm}`);
  }
}

// ---------------------------------------------------------------------------
// Marathon (PLAN-024)
// ---------------------------------------------------------------------------

/** The last third of the 2Q template is the peak (the third with the highest training VDOT). */
export const MARATHON_PEAK_WEEKS = MARATHON_VDOT_THIRD_WEEKS;

/** The deterministic focus line of a 2Q week, from what the week holds. */
export function marathonWeekFocus(
  weeksToRace: number,
  week: PlanWeek,
  vdot: number,
  extraLongRuns = false,
): string {
  const all = week.days.flatMap((d) => d.sessions);
  const ids = new Set(all.map((s) => s.libraryId).filter((id) => id !== undefined));
  const plan2q = marathon2QWeek(weeksToRace, extraLongRuns);
  const hasM = all.some(
    (s) =>
      s.libraryId !== undefined &&
      (s.libraryId.startsWith('M-') ||
        s.libraryId === MARATHON_2Q_SESSIONS.mt ||
        s.libraryId === MARATHON_2Q_SESSIONS.splitM),
  );
  const q1 =
    plan2q.q1 === 'TLT' && ids.has(MARATHON_2Q_SESSIONS.tlt)
      ? 'Q1 T-L-T'
      : plan2q.q1 === 'M' && hasM
        ? 'Q1 an M run'
        : 'Q1 the long run';
  const q2s = all.filter(
    (s) =>
      s.libraryId !== undefined &&
      s.libraryId !== MARATHON_2Q_SESSIONS.tlt &&
      s.libraryId !== MARATHON_2Q_SESSIONS.mt &&
      s.libraryId !== MARATHON_2Q_SESSIONS.splitM &&
      !s.libraryId.startsWith('M-'),
  );
  const q2 = q2s[0]
    ? q2s[0].libraryId === MARATHON_2Q_SESSIONS.ir
      ? ', Q2 intervals and repetitions (I+R)'
      : q2s[0].libraryId?.startsWith('I-')
        ? ', Q2 intervals (I)'
        : ', Q2 threshold (T)'
    : '';
  const togo = weeksToRace === 1 ? '1 week' : `${weeksToRace} weeks`;
  return `2Q marathon, ${togo} to go: ${q1}${q2}; training VDOT ${vdot}.`;
}

const hms = (sec: number) => {
  const s = Math.round(sec);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  return `${h}:${String(m).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
};

function marathonSummary(
  weeks: number,
  baseWeeks: number,
  name: string,
  anchorsOf: (i: number) => Anchors,
  distanceM: number,
  extraLongRuns = false,
): string {
  const vdots: number[] = [];
  for (let i = baseWeeks; i < weeks; i++) {
    const v = anchorsOf(i).vdot;
    if (vdots.at(-1) !== v) vdots.push(v);
  }
  const base = baseWeeks > 0 ? `${baseWeeks} weeks of easy base, then ` : '';
  return (
    `${aWeeks(weeks)} Daniels 2Q ${name} plan (DRF4 ch. 16): ${base}the last ${weeks - baseWeeks} weeks of the 2Q programme ` +
    `(Q1 an M run, T-L-T or the long run; Q2 T or I+R), training VDOT ${vdots.join(' → ')}, then a progressive taper to race day. ` +
    (extraLongRuns ? 'It has the longer long runs you asked for. ' : '') +
    `After the race: ${easyDaysAfterRace(distanceM)} days of easy running.`
  );
}

interface MarathonInfoInput {
  currentVdot: number;
  goalVdot: number;
  trainingVdot: number[];
  mPaceSecPerKm: number[];
  vickersMarathonSec?: number;
  baseWeeks: number;
  twoQWeeks: number;
  longRunTargetM: number;
  peakKm: number;
  goalTimeSec?: number;
  distanceM: number;
}

/** What a built marathon plan holds: 30 km runs, readiness, volume tier and advisories. */
function marathonInfo(plan: TrainingPlan, o: MarathonInfoInput): MarathonPlanInfo {
  const n = plan.weeks.length;
  const runs = (w: PlanWeek) =>
    w.days.flatMap((d) => d.sessions).filter((s) => s.type !== 'race' && s.type !== 'rest');
  const longRuns30k: MarathonPlanInfo['longRuns30k'] = [];
  let longestFinalWeeksM = 0;
  for (const w of plan.weeks) {
    for (const s of runs(w)) {
      if (dist(s) >= MARATHON_LONG_RUN_MIN_M) {
        longRuns30k.push({
          weekNumber: w.weekNumber,
          weeksToRace: n - w.weekNumber + 1,
          distanceM: Math.round(dist(s)),
        });
      }
      if (w.weekNumber > n - MARATHON_READINESS_WINDOW_WEEKS) {
        longestFinalWeeksM = Math.max(longestFinalWeeksM, Math.round(dist(s)));
      }
    }
  }
  const volumeTier = marathonVolumeTier(o.peakKm, FUSION_LOW_VOLUME_KM);
  const km = (m: number) => Number((m / 1000).toFixed(1));
  const advisories: string[] = [];
  const readinessWarning =
    longestFinalWeeksM < MARATHON_READINESS_LONG_RUN_M
      ? `Readiness: the longest run in the final ${MARATHON_READINESS_WINDOW_WEEKS} weeks is ${km(longestFinalWeeksM)} km, under ${km(MARATHON_READINESS_LONG_RUN_M)} km; runners whose longest run was under 25 km finished about 13 min slower than those who reached 30–35 km (Fokkema et al. 2020). More weekly volume lets the long run grow within its share of the week.`
      : undefined;
  if (readinessWarning) advisories.push(readinessWarning);
  if (volumeTier === 'low') {
    advisories.push(
      `Low volume: the peak week is under ${FUSION_LOW_VOLUME_KM} km, so the finish-time range is widened (PLAN-005).`,
    );
  } else if (volumeTier === 'performance') {
    advisories.push('Performance tier: the peak week is 65 km or more.');
  }
  if (o.goalVdot > o.currentVdot) {
    advisories.push(
      `Your goal asks for VDOT ${o.goalVdot}, above your current ${o.currentVdot}: training paces stay at or below ${o.currentVdot} until a race proves more (DRF4 ch. 16).`,
    );
  }
  if (o.vickersMarathonSec !== undefined && o.peakKm < MARATHON_PACE_VOLUME_KM) {
    advisories.push(
      `At ${o.peakKm} km a week the volume-aware estimate is ${hms(o.vickersMarathonSec)} (Vickers & Vertosick 2016); M pace is never faster than it.`,
    );
  }
  if (
    o.goalTimeSec !== undefined &&
    o.vickersMarathonSec !== undefined &&
    o.goalTimeSec < o.vickersMarathonSec
  ) {
    advisories.push(
      `Your goal of ${hms(o.goalTimeSec)} is faster than the volume-aware estimate of ${hms(o.vickersMarathonSec)}.`,
    );
  }
  const postRaceEasyDays = easyDaysAfterRace(o.distanceM);
  advisories.push(`After the race: ${postRaceEasyDays} days of easy running (DRF4 ch. 16).`);
  return {
    currentVdot: o.currentVdot,
    goalVdot: o.goalVdot,
    trainingVdot: o.trainingVdot,
    mPaceSecPerKm: o.mPaceSecPerKm,
    ...(o.vickersMarathonSec !== undefined ? { vickersMarathonSec: o.vickersMarathonSec } : {}),
    baseWeeks: o.baseWeeks,
    twoQWeeks: o.twoQWeeks,
    longRunTargetM: o.longRunTargetM,
    longRuns30k,
    longestFinalWeeksM,
    ...(readinessWarning ? { readinessWarning } : {}),
    volumeTier,
    advisories,
    postRaceEasyDays,
  };
}

/**
 * Build a Daniels season for a 5k, 10k or half marathon (or a custom race
 * up to 30 km), a marathon (or a longer custom race: the 2Q programme,
 * PLAN-024, see `marathon-plan.ts`), or a no-race build block. See the module
 * comment for the assembly. Deterministic for the same params. Throws a
 * `RangeError` for bad params, and an `Error` listing the violations when the
 * plan cannot be made to validate.
 */
export function buildDanielsPlan(params: DanielsPlanParams): DanielsPlanResult {
  const { goal } = params;
  const prefs = params.preferences ?? goal.preferences;
  if (prefs?.extraLongRuns !== true) return buildPlan(params);
  // #1219: today's plan first. The option only counts when its plan really
  // reaches 28 km; else this is the plan, as if the runner had not asked.
  const today = buildPlan({
    ...params,
    ...(params.preferences ? { preferences: withoutExtraLongRuns(params.preferences) } : {}),
    goal: goal.preferences
      ? { ...goal, preferences: withoutExtraLongRuns(goal.preferences) }
      : goal,
  });
  const check = extraLongRunCheck(params, today);
  const refuse = (refusal: ExtraLongRunRefusal): DanielsPlanResult => ({
    ...today,
    extraLongRuns: { on: false, refusal, reason: extraLongRunReason(refusal, check) },
  });
  const refusal = params.extraLongRunsPaused ? 'paused' : extraLongRunRefusal(check);
  if (refusal) return refuse(refusal);
  let longer: DanielsPlanResult;
  try {
    longer = buildPlan(params, today);
  } catch {
    return refuse('cannot_reach');
  }
  const marked = longer.plan.weeks.filter((w) => w.extraLongRun);
  if (marked.length === 0) {
    const already = today.plan.weeks.some((w) => longestRunM(w) >= EXTRA_LONG_RUN_MIN_M);
    return refuse(already ? 'not_needed' : 'cannot_reach');
  }
  const leastM = params.extraLongRunsKept ? EXTRA_LONG_RUN_KEEP_MIN_M : EXTRA_LONG_RUN_MIN_M;
  if (!marked.some((w) => longestRunM(w) >= leastM)) return refuse('cannot_reach');
  return { ...longer, extraLongRuns: { on: true } };
}

/** The week's longest long run, metres. */
function longestRunM(w: PlanWeek): number {
  return Math.max(
    0,
    ...w.days.flatMap((d) => d.sessions.filter((s) => s.type === 'long').map(dist)),
  );
}

/** What {@link extraLongRunRefusal} needs, from the params and the plan without the option. */
function extraLongRunCheck(params: DanielsPlanParams, today: DanielsPlanResult): ExtraLongRunCheck {
  const { plan, marathon } = today;
  const weeks = plan.weeks.length;
  const prefs = PlanPreferences.parse(params.preferences ?? params.goal.preferences ?? {});
  // The long runs' fastest planned pace: the last of them, 4 weeks before the race.
  const vdot = marathon?.trainingVdot.at(-Math.min(...EXTRA_LONG_RUN_WEEKS_OUT)) ?? params.vdot;
  const longSpeed = speedOf('long', { vdot, thresholdSpeedMps: thresholdSpeedFromVdot(vdot) });
  const h = params.extraLongRunsHistory;
  const seen = h && extraLongRunEvidence(h);
  const recent = (seen?.counted ?? params.recentRuns ?? [])
    .filter((r) => {
      const d = daysBetween(plan.startDate, toDateKey(r.date));
      return d < 0 && d >= -SINGLE_RUN_SPIKE_WINDOW_DAYS;
    })
    .map((r) => r.distanceM);
  return {
    marathon: marathon !== undefined,
    weeks,
    runDays: Math.min(prefs.runDaysPerWeek, 7 - new Set(prefs.unavailableDays ?? []).size),
    recentWeeklyKm: seen ? Math.min(seen.weeklyKm, params.recentWeeklyKm) : params.recentWeeklyKm,
    ...(seen ? { fullWeeks: seen.fullWeeks } : {}),
    ...(params.extraLongRunsEnough !== undefined ? { enough: params.extraLongRunsEnough } : {}),
    peakKm: seasonPeakKm(params) * (seen?.share ?? 1),
    minRunSec: EXTRA_LONG_RUN_MIN_M / longSpeed,
    longestRecentM: Math.max(0, ...(seen ? recent : [params.longestRecentRunM ?? 0, ...recent])),
    underWay: params.underWay === true,
    imperial: prefs.units === 'mi',
  };
}

/** The season's biggest week, km: the chosen peak or the default above the current level. */
function seasonPeakKm(params: DanielsPlanParams): number {
  const startKm = params.recentWeeklyKm;
  return Math.max(startKm, params.peakKm ?? round1(startKm * DANIELS_DEFAULT_PEAK_FACTOR));
}

/**
 * One plan. With `today`, the plan without the option, the marathon's long
 * runs may be longer (#1219) and its taper is that plan's own.
 */
function buildPlan(params: DanielsPlanParams, today?: DanielsPlanResult): DanielsPlanResult {
  checkParams(params);
  const extraLongRuns = today !== undefined;
  const { goal } = params;
  const kind: PlanKind = params.kind ?? 'race';
  const build = kind === 'build';
  const distanceM = resolveRaceDistanceM(goal);
  const cls = taperDistanceClass(goal.distance === 'custom' ? distanceM : goal.distance);
  // PLAN-024: a marathon race runs Daniels' 2Q programme (DRF4 ch. 16).
  const marathon = cls === 'marathon' && !build;
  const prefs = PlanPreferences.parse(params.preferences ?? goal.preferences ?? {});
  const units: Units = prefs.units === 'mi' ? 'imperial' : 'metric';
  const paces = danielsPaces(params.vdot);
  const anchors: Anchors = {
    vdot: paces.vdot,
    thresholdSpeedMps: thresholdSpeedFromVdot(paces.vdot),
  };

  const { startDate, weeks } = build
    ? { startDate: toDateKey(params.startDate), weeks: clampBuildWeeks(params.weeks) }
    : alignToRace(params.startDate, params.weeks, goal);

  // Phases: a build block keeps I and II, then III-lite instead of III and IV.
  // A marathon has a phase-I-style base, then the last N weeks of the 2Q
  // template (no named phases; 'IV' below only stands for "strides due").
  const baseWeeks = marathon ? marathonBaseWeeks(weeks, params.entry ?? {}) : 0;
  const twoQ = (i: number) => marathon && i >= baseWeeks;
  const taperWeeks = marathon ? Math.ceil(taperLengthDays('marathon', weeks) / 7) : 0;
  const allocation = allocateDanielsPhases(weeks, params.entry ?? {});
  const phases: DanielsPhase[] = marathon
    ? Array.from({ length: weeks }, (_, i): DanielsPhase => (twoQ(i) ? 'IV' : 'I'))
    : allocation.weeks.map((p) => (build && (p === 'III' || p === 'IV') ? 'III' : p));
  const tplDistance = cls === 'marathon' ? 'marathon' : goal.distance;

  // Templates and fills for every week first (a long run looks at the next day).
  // The preferences name weekdays; a race plan's weeks end on race day (#1162).
  const firstWeekday = isoWeekday(startDate);
  const templates = new Map<string, WeekTemplate>();
  const phaseWeeks: number[] = [];
  const counts: Record<DanielsPhase, number> = { I: 0, II: 0, III: 0, IV: 0 };
  let rotation = 0;
  const emphases: WeekEmphasis[] = [];
  const fills: DayFill[][] = phases.map((phase, i) => {
    counts[phase]++;
    const phaseWeek = counts[phase];
    phaseWeeks.push(phaseWeek);
    if (phase !== 'I') rotation++;
    const key = `${phase}:${phase === 'I' ? Math.min(phaseWeek, 4) : 4}`;
    let t = templates.get(key);
    if (!t) {
      t = weekTemplate(prefs, phase, tplDistance, { phaseWeek, firstWeekday });
      templates.set(key, t);
    }
    // Half: the week before race week holds a long run, not an M session,
    // because race week opens with two-thirds of a long run (DRF4 ch. 15).
    const beforeRaceWeek = !build && i === weeks - 2;
    const emphasis = weekEmphasis(
      cls,
      phase,
      phaseWeek,
      beforeRaceWeek && rotation % 2 === 0 ? rotation + 1 : rotation,
      build,
    );
    emphases.push(emphasis);
    if (twoQ(i)) {
      const w = marathon2QWeek(weeks - i, extraLongRuns);
      // Taper weeks (PLAN-022) hold the long run and a T session: the taper
      // shortens runs and cuts quality work, but not the fixed E of an M run,
      // T-L-T or I+R, which would keep a low-volume taper from stepping down.
      return weeks - i <= taperWeeks
        ? fillMarathonWeek(t, 'long', 'T')
        : fillMarathonWeek(t, w.q1, w.q2);
    }
    return fillWeek(t, emphasis, cls);
  });
  const runsPerWeek = Math.max(1, ...[...templates.values()].map((t) => t.runDays));

  // The spike baseline: recent runs plus the 30-day longest run.
  const startKm = params.recentWeeklyKm;
  const recent = params.recentRuns ?? [];
  const inWindow = recent.filter((r) => {
    const d = daysBetween(startDate, toDateKey(r.date));
    return d < 0 && d >= -WEEK_LIMIT_DAYS && r.distanceM > 0;
  });
  const longest =
    params.longestRecentRunM ??
    (inWindow.length > 0
      ? Math.max(...inWindow.map((r) => r.distanceM))
      : startKm * 1000 * DEFAULT_LONGEST_RUN_SHARE);
  const ctxRuns: RecentRun[] = [...recent];
  if (params.longestRecentRunM !== undefined || inWindow.length === 0) {
    ctxRuns.push({ date: addDays(startDate, -1), distanceM: Math.round(longest) });
  }
  const guardrailContext: PlanGuardrailContext = {
    ...(params.athleteContext ?? {}),
    recentRuns: ctxRuns,
  };
  const history: HistoryRun[] = ctxRuns.map((r) => ({
    abs: daysBetween(startDate, toDateKey(r.date)),
    distanceM: r.distanceM,
  }));

  // #1219: the same with each longer long run counted as the normal limits
  // would have it, so the other runs never grow because of one.
  const asNormal = new Map(params.extraLongRunsDone?.normalM.map((r) => [r.date, r.distanceM]));
  const otherHistory: HistoryRun[] = ctxRuns.map((r, i) => ({
    ...(history[i] as HistoryRun),
    distanceM: Math.min(r.distanceM, asNormal.get(toDateKey(r.date)) ?? Number.POSITIVE_INFINITY),
  }));

  // #1219: the runs a longer long run may grow from, and how much of the week counts.
  const seen =
    extraLongRuns && params.extraLongRunsHistory
      ? extraLongRunEvidence(params.extraLongRunsHistory)
      : undefined;
  const extraHistory: HistoryRun[] | undefined = seen?.counted.map((r) => ({
    abs: daysBetween(startDate, toDateKey(r.date)),
    distanceM: r.distanceM,
  }));

  const peakKm = seasonPeakKm(params);

  // Marathon: training VDOT by thirds, the Vickers-aware M pace, the long-run caps.
  const goalVdot =
    goal.goalTimeSec !== undefined && goal.goalTimeSec > 0
      ? round1(vdotFromEffort(distanceM, goal.goalTimeSec))
      : anchors.vdot;
  const vickersMarathonSec =
    marathon && params.recentRace
      ? Math.round(
          vickersModel1(
            params.recentRace.distanceM,
            params.recentRace.timeSec,
            milesPerWeek(peakKm),
          ),
        ) || undefined
      : undefined;
  const weekAnchors = (i: number): Anchors => {
    if (!marathon) return anchors;
    const v = danielsPaces(marathonTrainingVdot(weeks - i, anchors.vdot, goalVdot)).vdot;
    return { vdot: v, thresholdSpeedMps: thresholdSpeedFromVdot(v) };
  };
  const weekMPace = (i: number): number | undefined =>
    marathon
      ? marathonTrainingPaceSecPerKm(weekAnchors(i).vdot, {
          weeklyKm: peakKm,
          vickersMarathonSec: vickersMarathonSec ?? null,
        })
      : undefined;
  const longTargetM = Math.min(
    MARATHON_LONG_RUN_MAX_M,
    Math.max(MARATHON_LONG_RUN_MIN_M, params.longRunTargetM ?? MARATHON_LONG_RUN_TARGET_M),
  );
  const weeks30k = new Set(
    marathon
      ? marathonLong30kWeeks(weeks - baseWeeks, marathonLong30kCount(params.longRuns30k))
      : [],
  );
  // Outside the 30 km weeks the long-run slot stays under 30 km.
  const weekLongMaxM = (i: number): number | undefined =>
    marathon ? (weeks30k.has(weeks - i) ? longTargetM : MARATHON_LONG_RUN_MIN_M) : undefined;

  const replaced = afterReplacedLongRun(params.extraLongRunsDone, startDate);
  const easierWeek = params.extraLongRunsDone?.easierWeek ?? replaced.easierWeek;
  const noneUntil = [params.extraLongRunsNotUntil ?? '', replaced.notUntil ?? ''].sort()[1] ?? '';

  const kmHistory: number[] = [];
  /** Marathon: the hold-then-step level (the 2Q fraction of the peak only lowers a week). */
  const levelHistory: number[] = [];
  const phaseIKm: number[] = [];
  const uses = new Map<string, number>();
  const built: PlanWeek[] = [];
  let prevTss: number | undefined;

  for (let i = 0; i < weeks; i++) {
    const phase = phases[i] as DanielsPhase;
    let km =
      i === 0
        ? round1(Math.min(peakKm, startKm))
        : progressWeeklyKm(kmHistory, Math.min(runsPerWeek, 14), peakKm, {
            holdWeeks: MILEAGE_HOLD_WEEKS,
          });
    if (phase === 'II') {
      km = Math.min(km, phaseIICapKm(phaseIKm) ?? round1(startKm + 16));
    }
    let level = km;
    if (marathon) {
      level =
        i === 0
          ? round1(Math.min(peakKm, startKm))
          : progressWeeklyKm(levelHistory, Math.min(runsPerWeek, 14), peakKm, {
              holdWeeks: MILEAGE_HOLD_WEEKS,
            });
      km = twoQ(i)
        ? Math.min(level, round1(peakKm * marathon2QWeek(weeks - i, extraLongRuns).fraction))
        : level;
    }
    // A runner coming back: a week held under its level does not lower the level itself.
    const fullKm = km;
    km = Math.min(km, params.weekMaxKm?.[i] ?? Number.POSITIVE_INFINITY);
    const before = built.at(-1);
    if (before?.extraLongRun) {
      const easier = (before.targetDistanceKm ?? 0) * EXTRA_LONG_RUN_NEXT_WEEK_FRACTION;
      km = Math.min(km, round1(easier));
    }
    if (easierWeek?.index === i) km = Math.min(km, easierWeek.maxKm);
    const plannedKm = km;
    const mPace = weekMPace(i);
    const longMax = weekLongMaxM(i);
    // Not in a week held under its level after missed training.
    const heldBack = (params.weekMaxKm?.[i] ?? Number.POSITIVE_INFINITY) < fullKm;
    const longDay = (fills[i] as DayFill[]).find((f) => f.kind === 'L')?.day ?? 7;
    const tooSoon = addDays(startDate, i * 7 + longDay - 1) <= noneUntil;
    // Not beside a longer long run that is done or stays, when the race moved or the plan is new: its week and the easier one after it get no other.
    const beside = easierWeek !== undefined && i <= easierWeek.index;
    const extraMax =
      extraLongRuns && !heldBack && !tooSoon && !beside ? extraLongRunMaxM(weeks - i) : undefined;
    const ctx: WeekContext = {
      weekNumber: i + 1,
      phase,
      phaseWeek: phaseWeeks[i] as number,
      fills: fills[i] as DayFill[],
      nextFills: fills[i + 1],
      startDate,
      anchors: weekAnchors(i),
      units,
      cls,
      limitM: weekLimitM(history, i * 7),
      uses,
      ...(mPace !== undefined ? { mPaceSecPerKm: mPace } : {}),
      ...(longMax !== undefined ? { marathonLongMaxM: longMax } : {}),
      ...(extraMax !== undefined ? { extraLongMaxM: extraMax } : {}),
      ...(extraHistory && seen
        ? { extraLimitM: weekLimitM(extraHistory, i * 7), extraShare: seen.share }
        : {}),
      ...(extraLongRuns || asNormal.size > 0
        ? { otherLimitM: weekLimitM(otherHistory, i * 7) }
        : {}),
    };
    const usesBefore = new Map(uses);
    let week = buildLoadingWeek(km, ctx);
    let usesOfWeek = new Map(uses);
    for (let iter = 0; iter < RAMP_ITERS; iter++) {
      const tss = week.targetTss ?? 0;
      if (prevTss === undefined || prevTss <= 0 || tss <= prevTss * DANIELS_BUILDER_RAMP) break;
      km = round1(km * ((prevTss * DANIELS_BUILDER_RAMP) / tss) * 0.98);
      uses.clear();
      for (const [k, v] of usesBefore) uses.set(k, v);
      const next = buildLoadingWeek(km, ctx);
      // Quality-heavy weeks may not shrink with the km: keep the lighter week.
      if ((next.targetTss ?? 0) >= tss) {
        uses.clear();
        for (const [k, v] of usesOfWeek) uses.set(k, v);
        break;
      }
      week = next;
      usesOfWeek = new Map(uses);
    }
    if (twoQ(i)) {
      // 2Q weeks have no named phase (DRF4 ch. 16): build, then peak in the last third.
      const { danielsPhase: _none, ...rest } = week;
      week = {
        ...rest,
        phase: weeks - i > MARATHON_PEAK_WEEKS ? 'build' : 'peak',
        focus: marathonWeekFocus(weeks - i, week, ctx.anchors.vdot, extraLongRuns),
      };
    } else {
      week = {
        ...week,
        focus: danielsWeekFocus(
          cls,
          phase,
          (fills[i] as DayFill[])
            .filter((f) => f.kind === 'Q' && week.days[f.day - 1]?.sessions[0]?.libraryId)
            .map((f) => f.family as DanielsQFamily),
          (emphases[i] as WeekEmphasis).long,
          build,
        ),
      };
    }
    prevTss = week.targetTss;
    // A week the ramp pass shrank is the level the next step builds on.
    const shrunk = km < plannedKm && !params.weekMaxKm;
    levelHistory.push(shrunk ? km : level);
    kmHistory.push(shrunk ? km : fullKm);
    if (phase === 'I') phaseIKm.push(shrunk ? km : fullKm);
    const normal = danielsVolumeCaps(weekDistanceM(week.days));
    for (const d of week.days) {
      for (const s of d.sessions) {
        if (s.type !== 'rest' && dist(s) > 0) {
          const run = { abs: i * 7 + d.day - 1, distanceM: dist(s) };
          history.push(run);
          if (s.type !== 'race') extraHistory?.push(run);
          otherHistory.push(
            week.extraLongRun && s.type === 'long'
              ? {
                  ...run,
                  distanceM: Math.min(
                    run.distanceM,
                    normal.longM,
                    (LONG_RUN_MAX_SEC * dist(s)) / dur(s),
                    ctx.otherLimitM ?? ctx.limitM,
                  ),
                }
              : run,
          );
        }
      }
    }
    built.push(week);
  }

  // Taper and race week (PLAN-022).
  // With longer long runs the taper is the plan's without them, week for week.
  const planWeeks = build
    ? built
    : today
      ? [...built.slice(0, weeks - taperWeeks), ...today.plan.weeks.slice(weeks - taperWeeks)]
      : applyTaper(built, {
          distance: goal.distance === 'custom' ? distanceM : goal.distance,
          blockWeeks: weeks,
          distanceM,
          importance: params.importance ?? 'goal',
          vdot: weekAnchors(weeks - 1).vdot,
          ...(goal.goalTimeSec !== undefined ? { goalTimeSec: goal.goalTimeSec } : {}),
          ...(goal.name !== undefined ? { raceName: goal.name } : {}),
          unavailableDays: (prefs.unavailableDays ?? []).map((d) =>
            planDayOfWeekday(d, firstWeekday),
          ),
        }).weeks;

  const phaseList = (['I', 'II', 'III', 'IV'] as const).filter((p) => phases.includes(p));
  const summary = build
    ? `${aWeeks(weeks)} Daniels fitness build: phases ${phaseList.join(' → ')}${phases.includes('III') ? ' (III-lite)' : ''}. No race.`
    : marathon
      ? marathonSummary(
          weeks,
          baseWeeks,
          goal.name ?? goal.distance,
          weekAnchors,
          distanceM,
          extraLongRuns,
        )
      : `${aWeeks(weeks)} Daniels ${goal.name ?? goal.distance} plan: phases ${phaseList.join(' → ')}, then a progressive taper to race day.`;
  // Sessions the taper and repairs add are stamped with the race-week anchors.
  const stamp = weekAnchors(weeks - 1);

  let plan: TrainingPlan = stampAnchors(
    {
      id: params.planId,
      createdAt: params.asOf,
      ...(build ? { kind } : {}),
      methodology: 'daniels',
      goal,
      startDate,
      endDate: addDays(startDate, weeks * 7 - 1),
      summary,
      weeks: planWeeks.map((w) => danielsWeekTotals(w)),
    },
    stamp,
  );

  let validation = validateDanielsPlan(plan, guardrailContext);
  let repairs: GuardrailViolation[] = [];
  let unrepaired: TrainingPlan | undefined;
  if (!validation.valid) {
    unrepaired = plan;
    const repaired = repairPlan(plan, guardrailContext);
    repairs = repaired.fixed;
    plan = stampAnchors(repaired.plan, stamp);
    validation = { ...validateDanielsPlan(plan, guardrailContext), repaired: true };
  }
  if (!validation.valid) {
    const errors = validation.violations
      .filter((v) => v.severity === 'error')
      .map((v) => `${v.rule}: ${v.message}`);
    throw new Error(`buildDanielsPlan: the plan does not validate:\n${errors.join('\n')}`);
  }
  plan = inUnits(plan, units);
  const result = {
    plan,
    guardrailContext,
    repairs,
    ...(unrepaired ? { unrepaired: inUnits(unrepaired, units) } : {}),
    validation,
  };
  if (!marathon) return result;
  const info = marathonInfo(plan, {
    currentVdot: anchors.vdot,
    goalVdot,
    trainingVdot: plan.weeks.map((_, i) => weekAnchors(i).vdot),
    mPaceSecPerKm: plan.weeks.map((_, i) => Math.round(weekMPace(i) ?? 0)),
    ...(vickersMarathonSec !== undefined ? { vickersMarathonSec } : {}),
    baseWeeks,
    twoQWeeks: weeks - baseWeeks,
    longRunTargetM: longTargetM,
    peakKm,
    goalTimeSec: goal.goalTimeSec,
    distanceM,
  });
  return { ...result, marathon: info };
}
