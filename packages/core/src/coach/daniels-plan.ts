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
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { thresholdSpeedFromVdot } from '../science/vdot';
import { type PlanGuardrailContext, repairPlan, validatePlan } from './guardrail';
import {
  danielsVolumeCaps,
  HARD_LONG_RUN_MIN_SEC,
  LONG_RUN_MAX_SEC,
  type RecentRun,
  STRIDE_MAX_SEC,
  singleRunLimitM,
  trimSessionToCaps,
} from './guardrail-daniels';
import { validateDanielsTaper } from './guardrail-taper';
import { alignToRace, clampBuildWeeks, makeSession, resolveRaceDistanceM } from './planner';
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
import { applyTaper, type RaceImportance, type TaperDistance, taperDistanceClass } from './taper';
import {
  E_DAY_MIN_MINUTES,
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

/** A quality-session family the builder fills a Q slot with. H = I by time (DRF4 Table 4.3). */
export type DanielsQFamily = 'M' | 'T' | 'I' | 'H' | 'R';

// ---------------------------------------------------------------------------
// Params and result
// ---------------------------------------------------------------------------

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
  /** The peak weekly km; default {@link DANIELS_DEFAULT_PEAK_FACTOR} x current. */
  peakKm?: number;
  /** Where the season starts (DRF4 ch. 10 skip rules, see `danielsEntryOptions`). */
  entry?: DanielsAllocationOptions;
  /** Default `goal`. */
  importance?: RaceImportance;
}

export interface DanielsPlanResult {
  plan: TrainingPlan;
  /** The guardrail context the plan was validated with (pass it to `validatePlan` again). */
  guardrailContext: PlanGuardrailContext;
  /** What `repairPlan` changed (empty when the built plan already validated). */
  repairs: GuardrailViolation[];
  /** The final validation: always valid; warnings are kept. */
  validation: PlanValidation;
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

/** What the long-run (L) slot holds: the long run, or (half, even weeks) an M session. */
type LongRole = 'long' | 'M';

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
}

const prevDay = (d: number) => ((d + 5) % 7) + 1;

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

/** Metres per second of a `type` session at this threshold (as `makeSession` paces it). */
function speedOf(type: WorkoutType, threshold: number): number {
  const probe = makeSession(type, 60, threshold);
  return dist(probe) / dur(probe);
}

/** A `type` run of about `m` metres at its own pace, minutes derived. */
function runOfDistance(
  type: 'easy' | 'long',
  m: number,
  a: Anchors,
  opts: { date?: string; rationale?: string; description?: string; title?: string },
): WorkoutSuggestion {
  const min = m / speedOf(type, a.thresholdSpeedMps) / 60;
  const s = makeSession(type, min, a.thresholdSpeedMps, {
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
  uses: Map<DanielsQFamily, number>;
}

/** The longest the week's runs may be: the spike limit over runs every day of the week can see. */
function weekLimitM(history: readonly HistoryRun[], weekStartAbs: number): number {
  // Day 7 sees days -23..6; runs from weekStart - 23 on are in every day's window.
  const prior = history
    .filter((r) => r.abs < weekStartAbs && r.abs >= weekStartAbs - 23)
    .map((r) => r.distanceM);
  const base = prior.length > 0 ? Math.max(...prior) : 0;
  return singleRunLimitM(base) - BUILDER_MARGIN_M;
}

function qualitySession(
  family: DanielsQFamily,
  plannedKm: number,
  maxM: number,
  ctx: WeekContext,
  date: string,
): WorkoutSuggestion | undefined {
  const { anchors, units } = ctx;
  const ids = idsFor(family, plannedKm, anchors.vdot);
  if (ids.length === 0) return undefined;
  const n = ctx.uses.get(family) ?? 0;
  ctx.uses.set(family, n + 1);
  // The rotation's session first; when it cannot fit, the next ones in turn.
  for (let k = 0; k < ids.length; k++) {
    const id = ids[(n + k) % ids.length] as string;
    let s = danielsWorkout(id, { vdot: anchors.vdot, weeklyKm: plannedKm, units });
    s = trimSessionToCaps(s, plannedKm * 1000).session;
    const fit = fitQualityToDistance(s, maxM, units);
    if (!fit) continue;
    const out = { ...fit, date };
    return { ...out, targetTss: tssOf(out, anchors.thresholdSpeedMps) };
  }
  return undefined;
}

const PHASE_NAME: Record<DanielsPhase, string> = {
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
  longRole: 'long' | 'M' = 'long',
  build = false,
): string {
  const name =
    build && phase === 'III'
      ? 'Phase III-lite, transition quality'
      : `Phase ${phase}, ${PHASE_NAME[phase]}`;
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
  const threshold = anchors.thresholdSpeedMps;
  const targetM = plannedKm * 1000;
  const dateOf = (day: number) => addDays(ctx.startDate, (ctx.weekNumber - 1) * 7 + day - 1);
  const sessions = new Map<number, WorkoutSuggestion>();
  const caps = danielsVolumeCaps(targetM);
  const longSpeed = speedOf('long', threshold);
  const easySpeed = speedOf('easy', threshold);

  // Quality, the L slot's M session included.
  const lFill = fills.find((f) => f.kind === 'L');
  let longBudget = Math.min(caps.longM - BUILDER_MARGIN_M, limitM, LONG_RUN_MAX_SEC * longSpeed);
  if (ctx.cls === 'half') {
    longBudget = Math.min(longBudget, HALF_LONG_RUN_MAX_M - BUILDER_MARGIN_M);
  }
  const nextOf = (day: number) =>
    day === 7 ? ctx.nextFills?.find((f) => f.day === 1) : fills.find((f) => f.day === day + 1);
  if (lFill && isHardFill(nextOf(lFill.day))) {
    longBudget = Math.min(longBudget, HARD_LONG_RUN_MIN_SEC * longSpeed);
  }
  for (const f of fills) {
    const isLM = f.kind === 'L' && f.longRole === 'M';
    if (f.kind !== 'Q' && !isLM) continue;
    const family: DanielsQFamily = isLM ? 'M' : (f.family as DanielsQFamily);
    // The half's M run stands in for the long run, so it gets the long run's budget.
    const maxM = isLM ? Math.min(limitM, longBudget) : limitM;
    const s = qualitySession(family, plannedKm, maxM, ctx, dateOf(f.day));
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
    Math.max(longBudget, minEm),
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
        return Math.max(0, Math.min((targetM - qM - l) / k, limitM, eTime, eMaxM));
      };
      const fits = (l: number) => {
        const e = eOf(l);
        const w = qM + l + k * e;
        const capL = danielsVolumeCaps(w).longM - BUILDER_MARGIN_M;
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
      const room = Math.min(limitM, Math.max(eM, longM)) - dist(q);
      if (room <= PAD_MIN_M) continue;
      const out = padCooldown(q, Math.min(room, deficit / sessions.size), ctx.units, anchors);
      sessions.set(day, { ...out, targetTss: tssOf(out, threshold) });
      padded = true;
    }
    if (!padded) break;
  }
  layout();

  if (longFill) {
    sessions.set(
      longFill.day,
      runOfDistance('long', longM, anchors, {
        date: dateOf(longFill.day),
        rationale:
          ctx.cls === 'half'
            ? 'The long run builds the endurance a half marathon needs (DRF4 ch. 15: 18–24 km once volume allows).'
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
  return withTotals({
    weekNumber: ctx.weekNumber,
    phase: danielsToPlanPhase(ctx.phase),
    danielsPhase: ctx.phase,
    focus: '',
    days,
  });
}

function withTotals(week: PlanWeek): PlanWeek {
  let tss = 0;
  let m = 0;
  for (const d of week.days) {
    for (const s of d.sessions) {
      tss += s.targetTss ?? 0;
      if (s.type !== 'rest' && s.type !== 'cross_training' && s.type !== 'race') m += dist(s);
    }
  }
  return {
    ...week,
    targetTss: Number(tss.toFixed(0)),
    targetDistanceKm: Number((m / 1000).toFixed(1)),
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

/**
 * Build a Daniels season for a 5k, 10k or half marathon (or a custom race
 * up to 30 km), or a no-race build block. See the module comment for the
 * assembly. Deterministic for the same params. Throws a `RangeError` for bad
 * params or a marathon-class goal, and an `Error` listing the violations when
 * the plan cannot be made to validate.
 */
export function buildDanielsPlan(params: DanielsPlanParams): DanielsPlanResult {
  checkParams(params);
  const { goal } = params;
  const kind: PlanKind = params.kind ?? 'race';
  const build = kind === 'build';
  const distanceM = resolveRaceDistanceM(goal);
  const cls = taperDistanceClass(goal.distance === 'custom' ? distanceM : goal.distance);
  if (cls === 'marathon' && !build) {
    throw new RangeError(
      'buildDanielsPlan: marathon-length goals need the marathon planner (DRF4 ch. 16)',
    );
  }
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
  const allocation = allocateDanielsPhases(weeks, params.entry ?? {});
  const phases: DanielsPhase[] = allocation.weeks.map((p) =>
    build && (p === 'III' || p === 'IV') ? 'III' : p,
  );
  const tplDistance = cls === 'marathon' ? 'marathon' : goal.distance;

  // Templates and fills for every week first (a long run looks at the next day).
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
      t = weekTemplate(prefs, phase, tplDistance, { phaseWeek });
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
    return fillWeek(t, emphasis, cls);
  });
  const runsPerWeek = Math.max(1, ...[...templates.values()].map((t) => t.runDays));

  // The spike baseline: recent runs plus the 30-day longest run.
  const startKm = params.recentWeeklyKm;
  const recent = params.recentRuns ?? [];
  const inWindow = recent.filter((r) => {
    const d = daysBetween(startDate, toDateKey(r.date));
    return d < 0 && d >= -30 && r.distanceM > 0;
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
  const guardrailContext: PlanGuardrailContext = { recentRuns: ctxRuns };
  const history: HistoryRun[] = ctxRuns.map((r) => ({
    abs: daysBetween(startDate, toDateKey(r.date)),
    distanceM: r.distanceM,
  }));

  const peakKm = Math.max(startKm, params.peakKm ?? round1(startKm * DANIELS_DEFAULT_PEAK_FACTOR));
  const kmHistory: number[] = [];
  const phaseIKm: number[] = [];
  const uses = new Map<DanielsQFamily, number>();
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
    const ctx: WeekContext = {
      weekNumber: i + 1,
      phase,
      phaseWeek: phaseWeeks[i] as number,
      fills: fills[i] as DayFill[],
      nextFills: fills[i + 1],
      startDate,
      anchors,
      units,
      cls,
      limitM: weekLimitM(history, i * 7),
      uses,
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
    prevTss = week.targetTss;
    kmHistory.push(km);
    if (phase === 'I') phaseIKm.push(km);
    for (const d of week.days) {
      for (const s of d.sessions) {
        if (s.type !== 'rest' && dist(s) > 0) {
          history.push({ abs: i * 7 + d.day - 1, distanceM: dist(s) });
        }
      }
    }
    built.push(week);
  }

  // Taper and race week (PLAN-022).
  const planWeeks = build
    ? built
    : applyTaper(built, {
        distance: goal.distance === 'custom' ? distanceM : goal.distance,
        blockWeeks: weeks,
        distanceM,
        importance: params.importance ?? 'goal',
        vdot: anchors.vdot,
        ...(goal.goalTimeSec !== undefined ? { goalTimeSec: goal.goalTimeSec } : {}),
        ...(goal.name !== undefined ? { raceName: goal.name } : {}),
      }).weeks;

  const phaseList = (['I', 'II', 'III', 'IV'] as const).filter((p) => phases.includes(p));
  const summary = build
    ? `A ${weeks}-week Daniels fitness build: phases ${phaseList.join(' → ')}${phases.includes('III') ? ' (III-lite)' : ''}. No race.`
    : `A ${weeks}-week Daniels ${goal.name ?? goal.distance} plan: phases ${phaseList.join(' → ')}, then a progressive taper to race day.`;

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
      weeks: planWeeks.map((w) => withTotals(w)),
    },
    anchors,
  );

  let validation = validateDanielsPlan(plan, guardrailContext);
  let repairs: GuardrailViolation[] = [];
  if (!validation.valid) {
    const repaired = repairPlan(plan, guardrailContext);
    repairs = repaired.fixed;
    plan = stampAnchors(repaired.plan, anchors);
    validation = { ...validateDanielsPlan(plan, guardrailContext), repaired: true };
  }
  if (!validation.valid) {
    const errors = validation.violations
      .filter((v) => v.severity === 'error')
      .map((v) => `${v.rule}: ${v.message}`);
    throw new Error(`buildDanielsPlan: the plan does not validate:\n${errors.join('\n')}`);
  }
  return { plan, guardrailContext, repairs, validation };
}
