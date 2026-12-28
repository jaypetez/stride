/**
 * Structured workout steps (PLAN-010): pure helpers over `WorkoutSuggestion.steps`.
 *
 * Every number is computed here, deterministically:
 * - {@link flattenSteps} expands repeat blocks into leaf steps, in order.
 * - {@link sessionTotals} sums distance and time overall and per intensity,
 *   deriving the missing one of distance/time from the pace-range midpoint.
 * - {@link describeSteps} renders Daniels notation, e.g.
 *   "2 km E + 5 × 1 km I w/3 min jg + 2 km E".
 * - {@link danielsPoints} scores a session with the Daniels points table
 *   (Daniels' Running Formula, 4th ed., Figure 4.5).
 */
import type {
  SimpleStep,
  StepIntensity,
  TrainingPlan,
  Units,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';

const METERS_PER_MILE = 1609.344;

/** Every step intensity, in a fixed order (the keys of `byIntensity`). */
export const STEP_INTENSITIES: readonly StepIntensity[] = [
  'E',
  'M',
  'T',
  'I',
  'R',
  'jog',
  'walk',
  'rest',
];

/**
 * Daniels points per minute (DRF4 Figure 4.5): E 0.2, M 0.4, T 0.6, 10K 0.8,
 * I 1.0, R 1.5, FR (fast reps) 2.0. `10K` and `FR` have no step intensity yet
 * and are listed for completeness.
 */
export const DANIELS_POINTS_PER_MIN = {
  E: 0.2,
  M: 0.4,
  T: 0.6,
  '10K': 0.8,
  I: 1.0,
  R: 1.5,
  FR: 2.0,
} as const;

/**
 * Points per minute for each step intensity: the Daniels paces from
 * {@link DANIELS_POINTS_PER_MIN}, jog recoveries 0.2 (scored as E), and walk
 * and rest score nothing.
 */
export const STEP_POINTS_PER_MIN: Record<StepIntensity, number> = {
  E: DANIELS_POINTS_PER_MIN.E,
  M: DANIELS_POINTS_PER_MIN.M,
  T: DANIELS_POINTS_PER_MIN.T,
  I: DANIELS_POINTS_PER_MIN.I,
  R: DANIELS_POINTS_PER_MIN.R,
  jog: 0.2,
  walk: 0,
  rest: 0,
};

function isRepeat(step: WorkoutStep): step is Extract<WorkoutStep, { repeat: number }> {
  return 'repeat' in step;
}

/** Expand repeat blocks into their leaf steps, in order (`repeat` copies each). */
export function flattenSteps(steps: readonly WorkoutStep[]): SimpleStep[] {
  const out: SimpleStep[] = [];
  for (const step of steps) {
    if (isRepeat(step)) {
      for (let r = 0; r < step.repeat; r++) out.push(...step.steps);
    } else {
      out.push(step);
    }
  }
  return out;
}

/** Distance and time of one leaf step, derived and rounded to whole metres/seconds. */
export interface StepAmount {
  distanceM: number;
  durationSec: number;
}

/**
 * The distance and time of one leaf step. A given value is used as-is (rounded);
 * the missing one comes from the pace-range midpoint
 * (`(fastSecPerKm + slowSecPerKm) / 2`). Without a pace range the missing value is 0.
 */
export function stepAmount(step: SimpleStep): StepAmount {
  const mid = step.paceRange
    ? (step.paceRange.fastSecPerKm + step.paceRange.slowSecPerKm) / 2
    : undefined;
  const distanceM =
    step.distanceM ?? (step.durationSec !== undefined && mid ? (step.durationSec * 1000) / mid : 0);
  const durationSec =
    step.durationSec ?? (step.distanceM !== undefined && mid ? (step.distanceM * mid) / 1000 : 0);
  return { distanceM: Math.round(distanceM), durationSec: Math.round(durationSec) };
}

export interface SessionTotals {
  /** Total metres (sum of the rounded per-step distances). */
  distanceM: number;
  /** Total seconds (sum of the rounded per-step durations). */
  durationSec: number;
  /** The same totals split by step intensity; every intensity is present. */
  byIntensity: Record<StepIntensity, StepAmount>;
}

/** Sum a session's steps (see {@link stepAmount} for how each step is derived). */
export function sessionTotals(steps: readonly WorkoutStep[]): SessionTotals {
  const byIntensity = Object.fromEntries(
    STEP_INTENSITIES.map((i) => [i, { distanceM: 0, durationSec: 0 }]),
  ) as Record<StepIntensity, StepAmount>;
  let distanceM = 0;
  let durationSec = 0;
  for (const step of flattenSteps(steps)) {
    const a = stepAmount(step);
    byIntensity[step.intensity].distanceM += a.distanceM;
    byIntensity[step.intensity].durationSec += a.durationSec;
    distanceM += a.distanceM;
    durationSec += a.durationSec;
  }
  return { distanceM, durationSec, byIntensity };
}

/**
 * Daniels points for a session: per-step minutes × {@link STEP_POINTS_PER_MIN},
 * rounded to 1 decimal. A step with only a distance and no pace range has no
 * known time and scores 0.
 */
export function danielsPoints(steps: readonly WorkoutStep[]): number {
  const { byIntensity } = sessionTotals(steps);
  let points = 0;
  for (const i of STEP_INTENSITIES) {
    points += (byIntensity[i].durationSec / 60) * STEP_POINTS_PER_MIN[i];
  }
  return Number(points.toFixed(1));
}

/** Short Daniels label per intensity ("jg" for a jog recovery). */
export const STEP_LABEL: Readonly<Record<StepIntensity, string>> = {
  E: 'E',
  M: 'M',
  T: 'T',
  I: 'I',
  R: 'R',
  jog: 'jg',
  walk: 'walk',
  rest: 'rest',
};

/** A number with at most 2 decimals and no trailing zeros. */
function trim(n: number): string {
  return String(Number(n.toFixed(2)));
}

function formatDistance(m: number, units: Units): string {
  if (units === 'imperial') {
    // Stored distances are whole metres: a mile is 1609 m (#1166).
    return Math.round(m) >= Math.round(METERS_PER_MILE)
      ? `${trim(m / METERS_PER_MILE)} mi`
      : `${Math.round(m)} m`;
  }
  return m >= 1000 ? `${trim(m / 1000)} km` : `${Math.round(m)} m`;
}

function formatDuration(sec: number): string {
  const s = Math.round(sec);
  if (s < 60) return `${s} s`;
  const min = Math.floor(s / 60);
  const rem = s % 60;
  return rem === 0 ? `${min} min` : `${min}:${String(rem).padStart(2, '0')} min`;
}

/** One leaf step: its prescribed amount (distance when given, else time) and label. */
function describeLeaf(step: SimpleStep, units: Units): string {
  const amount =
    step.distanceM !== undefined
      ? formatDistance(step.distanceM, units)
      : formatDuration(step.durationSec ?? 0);
  return `${amount} ${STEP_LABEL[step.intensity]}`;
}

/** Join rendered parts: a recovery step attaches with " w/", anything else with " + ". */
function joinParts(parts: Array<{ text: string; recovery: boolean }>): string {
  return parts
    .map((p, i) => (i === 0 ? p.text : p.recovery ? ` w/${p.text}` : ` + ${p.text}`))
    .join('');
}

/** The plan's display units: miles when the goal's preferences say so (the same rule as `planUnits`, kept here so light modules can use it). */
export function planDisplayUnits(plan: TrainingPlan): Units {
  return plan.goal.preferences?.units === 'mi' ? 'imperial' : 'metric';
}

/**
 * Daniels notation for a session, e.g. "2 km E + 5 × 1 km I w/3 min jg + 2 km E".
 * A leaf shows its distance when given (metric: m below 1 km, else km; imperial:
 * m below 1 mile, else mi; up to 2 decimals), else its time ("30 s", "3 min",
 * "2:30 min"). A `recovery` step attaches to the previous part with " w/"; other
 * steps join with " + ". A repeat block is "N × inner", with the inner part in
 * parentheses unless it is one step, optionally followed by its recovery.
 */
export function describeSteps(steps: readonly WorkoutStep[], units: Units = 'metric'): string {
  const parts = steps.map((step) => {
    if (!isRepeat(step)) {
      return { text: describeLeaf(step, units), recovery: step.kind === 'recovery' };
    }
    const inner = step.steps.map((s) => ({
      text: describeLeaf(s, units),
      recovery: s.kind === 'recovery',
    }));
    const simple = inner.length === 1 || (inner.length === 2 && inner[1].recovery);
    const body = joinParts(inner);
    return { text: `${step.repeat} × ${simple ? body : `(${body})`}`, recovery: false };
  });
  return joinParts(parts);
}

/**
 * Attach structure to a session: sets `steps` and makes `targetDistanceM` /
 * `targetDurationSec` equal {@link sessionTotals}. Other fields are unchanged.
 */
export function withSteps(
  session: WorkoutSuggestion,
  steps: readonly WorkoutStep[],
): WorkoutSuggestion {
  const totals = sessionTotals(steps);
  return {
    ...session,
    steps: [...steps],
    targetDistanceM: totals.distanceM,
    targetDurationSec: totals.durationSec,
  };
}
