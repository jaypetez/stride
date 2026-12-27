/**
 * Execution scoring (RVP execution lane): a finished run lined up with the steps of the planned session it was matched
 * to, and what each step asked for against what was run.
 *
 * It only describes. It never changes the matching (`matching.ts` still decides completed / partial), VDOT, load or
 * the plan, and nothing in the result is an input to them (`execution.guardrail.test.ts`).
 *
 * How the steps are found, best source first:
 * 1. `laps`: the watch recorded one lap per step (a workout followed on the watch).
 * 2. `streams`: the step boundaries are the ones that fit best, by dynamic programming over 5-second pieces: a step
 *    costs more the further its pace and its length are from the plan, a step can be left out at a price, and extra
 *    running before the first or after the last step is allowed. So a missing or longer warm-up moves the reps, it
 *    does not spoil them.
 * 3. `summary`: no usable data, so only the totals are known, and the report says "could not compare".
 *
 * Steps that a hole in the recording hides (lost GPS) are not judged either. When that is half of the faster parts or
 * more, the whole session is "could not compare": a gap in the data is never a failed session.
 *
 * Fairness: pauses are left out; steps on hills are judged on grade-adjusted pace; heat widens the slow side of the range
 * and never the fast side; a treadmill or a manual entry is judged on time only; easy steps and recoveries can never be
 * "too slow".
 *
 * Every threshold is an engineering default with no published source.
 */
import type {
  Activity,
  SimpleStep,
  StepIntensity,
  StepKind,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { danielsPaces } from '../science/daniels';
import type { RunConditions } from '../science/durability';
import { heatAdjustmentPct } from '../science/heat';
import {
  buildRunTrack,
  isHilly,
  paceTrusted,
  type RecordingGap,
  type RunLap,
  type RunTrack,
  recordingGaps,
  sliceTrack,
  valueAt,
} from '../science/run-track';
import { flattenSteps, stepAmount } from './steps';

/** How far outside its range a pace may be and still count as on target (GPS error is about this big). */
export const EXECUTION_PACE_TOLERANCE = 0.02;
/** A faster step slower than its range by more than this was not run as such: "not found". */
export const EXECUTION_NOT_FOUND_SLOWER = 0.15;
/** Share of the planned length from which a step (or a whole run) is not "cut short". */
export const EXECUTION_FULL_LENGTH = 0.9;
/** The same for warm-ups, cool-downs and recoveries, where the exact length matters less. */
export const EXECUTION_FULL_LENGTH_EASY = 0.5;
/** Steps shorter than this are too short for a GPS pace (strides), s. */
export const EXECUTION_MIN_PACE_SEC = 30;
/**
 * A step is judged on its grade-adjusted pace when the hills change it by at least this share. Below it the change is
 * no bigger than what a watch's altitude gets wrong.
 */
export const EXECUTION_GRADE_SHARE = 0.03;
/**
 * The fast end of an easy range as a share of its slow end, for an easy session that names only one pace and no VDOT:
 * about the width of Daniels' easy range (DRF4 Table 5.2).
 */
export const EXECUTION_EASY_BAND = 0.89;
/** A step is not judged when at least this share of it falls in a hole in the recording. */
export const EXECUTION_GAP_SHARE = 0.2;
/** With at least this share of the faster parts not judged, neither is the session. */
export const EXECUTION_UNCOMPARED_SHARE = 0.5;
/** Climb per km from which the steps are searched for on grade-adjusted speed. */
const ALIGN_HILLY_M_PER_KM = 10;
/** A single-step run longer than the plan by more than this share is said to be longer than planned. */
export const EXECUTION_LONGER = 1.2;
/** Pauses shorter than this in total are not mentioned, s. */
const MENTION_PAUSE_SEC = 60;
/** Unplanned running shorter than this is not mentioned, s. */
const MENTION_EXTRA_SEC = 180;

/** Alignment: piece length (s), the most pieces, and the costs per second the dynamic programme adds up. */
const PIECE_SEC = 5;
const MAX_PIECES = 1440;
const COST = {
  /** Squared log pace error stops counting beyond this (about 50% off). */
  paceCap: 0.16,
  easyPaceCap: 0.03,
  recoveryWeight: 0.5,
  length: 0.06,
  /** Higher for repeats, so one rep is never read as two halves. */
  repLength: 0.15,
  easyLength: 0.02,
  /** Below `paceCap`, so a rep that was not run is left out rather than pinned on easy running. */
  skip: 0.06,
  easySkip: 0.015,
  extra: 0.02,
} as const;
/** Shortest and longest length of an aligned step, as a share of the plan. */
const LENGTH_RANGE = { work: [0.15, 1.5], rep: [0.5, 1.5], easy: [0.2, 3] } as const;
/** A recorded lap fits its step within these shares of the planned length. */
const LAP_RANGE = { work: [0.75, 1.3], easy: [0.3, 3] } as const;
const MIN_LAP_SEC = 5;

/** What a step that could be compared is judged as. */
export type JudgedStatus =
  'on_target' | 'a_little_fast' | 'a_little_slow' | 'cut_short' | 'not_found';
/** `could_not_compare`: the data does not show it. It says nothing about how it was run. */
export type StepStatus = JudgedStatus | 'could_not_compare';

export const STEP_STATUS_TEXT: Readonly<Record<StepStatus, string>> = {
  on_target: 'On target',
  a_little_fast: 'A little fast',
  a_little_slow: 'A little slow',
  cut_short: 'Cut short',
  not_found: 'Not found',
  could_not_compare: 'Could not compare',
};

/** One leaf step: what it asked for and what was run. */
export interface StepResult {
  /** Position in the flattened steps, from 0. */
  index: number;
  kind: StepKind;
  intensity: StepIntensity;
  /** Which repeat this is, 1-based, and of how many; absent outside a repeat block. */
  rep?: number;
  reps?: number;
  /** A faster part (M, T, I or R pace) long enough to judge: what the summary counts. */
  key: boolean;
  /** What the plan fixed: the other length is only an estimate. */
  lengthBy: 'distance' | 'duration';
  plannedDistanceM: number;
  plannedDurationSec: number;
  /** The range the pace is judged against, after any heat allowance; absent when the step has none. */
  targetFastSecPerKm?: number;
  targetSlowSecPerKm?: number;
  actualDistanceM?: number;
  actualDurationSec?: number;
  actualPaceSecPerKm?: number;
  /** Only when hills changed the step enough to matter: then this is the pace that is judged. */
  gradeAdjustedPaceSecPerKm?: number;
  averageHr?: number;
  /** Metres into the run where the step starts. */
  startDistanceM?: number;
  /** Whether `status` comes from the pace or only from the length. */
  judgedBy: 'pace' | 'length';
  status: StepStatus;
}

export type ExecutionNoteCode =
  | 'summary_only'
  | 'recording_gap'
  | 'treadmill'
  | 'grade_adjusted'
  | 'heat'
  | 'too_hot'
  | 'paused'
  | 'extra';

export const EXECUTION_NOTE_TEXT: Readonly<Record<ExecutionNoteCode, string>> = {
  summary_only:
    'This run has no data that shows the single steps, so only the totals are compared.',
  recording_gap:
    'Part of this run was not recorded, for example because GPS was lost. The steps run then cannot be compared.',
  treadmill: 'Treadmill and manual distances are estimates, so only the time is compared.',
  grade_adjusted: 'Some of this was on hills, so paces there are adjusted for them.',
  heat: 'It was warm, so slower paces count as on target too.',
  too_hot: 'It was too hot to judge pace fairly, so only the length is compared.',
  paused: 'Stops are left out.',
  extra: 'Extra running before or after the session is left out.',
};

/** The faster parts, counted by status; `could_not_compare` only when there are any. */
export type KeyStepCounts = { total: number; could_not_compare?: number } & Record<
  JudgedStatus,
  number
>;

export interface ExecutionReport {
  basis: 'laps' | 'streams' | 'summary';
  paceBasis: 'pace' | 'grade_adjusted' | 'none';
  /** The heat allowance on the slow side, %; absent without weather. */
  heatPct?: number;
  /** One per leaf step in order; empty for a multi-step session with only totals. */
  steps: StepResult[];
  keySteps: KeyStepCounts;
  plannedDistanceM: number;
  plannedDurationSec: number;
  actualDistanceM: number;
  actualDurationSec: number;
  pausedSec: number;
  /** Running before the first and after the last step, s. */
  extraBeforeSec: number;
  extraAfterSec: number;
  /** The session in one word. */
  status: StepStatus;
  /** The session in one or two plain sentences. */
  summary: string;
  notes: Array<{ code: ExecutionNoteCode; text: string }>;
}

export interface ExecutionOptions {
  laps?: readonly RunLap[];
  conditions?: RunConditions;
  /** A check-in rests today or stops training: the summary says what was run, with no advice for the next runs. */
  resting?: boolean;
}

const RECOVERIES: ReadonlySet<StepIntensity> = new Set<StepIntensity>(['jog', 'walk', 'rest']);
const FASTER: ReadonlySet<StepIntensity> = new Set<StepIntensity>(['M', 'T', 'I', 'R']);

const r1 = (x: number): number => Number(x.toFixed(1));

interface Leaf {
  step: SimpleStep;
  rep?: number;
  reps?: number;
  /** Easy, warm-up, cool-down or recovery: its exact length and pace matter less. */
  loose: boolean;
  byDistance: boolean;
  distanceM: number;
  durationSec: number;
  /** The length the alignment uses: metres when `byDistance`, else seconds. */
  length: number;
}

/** The intensity of a session with neither steps nor a label; every other type is easy. */
const TYPE_INTENSITY: Partial<Record<WorkoutType, StepIntensity>> = {
  race: 'M',
  tempo: 'T',
  threshold: 'T',
  interval: 'I',
  repetition: 'R',
};

/** An easy session names the slow end of its range; the whole easy range counts as easy. */
function wholeRange(session: WorkoutSuggestion, intensity: StepIntensity, pace: number) {
  if (intensity !== 'E') return { fastSecPerKm: pace, slowSecPerKm: pace };
  const fast = session.vdot
    ? danielsPaces(session.vdot).easy.fast.secPerKm
    : pace * EXECUTION_EASY_BAND;
  return { fastSecPerKm: Math.min(pace, Math.round(fast)), slowSecPerKm: pace };
}

/** The session's leaf steps; a session without steps is one step from its targets. Empty when it asks for nothing. */
function sessionLeaves(session: WorkoutSuggestion, byTimeOnly: boolean): Leaf[] {
  const flat: Array<{ step: SimpleStep; rep?: number; reps?: number }> = [];
  for (const step of session.steps ?? []) {
    if ('repeat' in step) {
      for (let r = 0; r < step.repeat; r++) {
        for (const inner of flattenSteps([{ repeat: 1, steps: step.steps }])) {
          flat.push(
            step.repeat > 1 ? { step: inner, rep: r + 1, reps: step.repeat } : { step: inner },
          );
        }
      }
    } else {
      flat.push({ step });
    }
  }
  if (flat.length === 0) {
    const distanceM = session.targetDistanceM || undefined;
    const durationSec = session.targetDurationSec || undefined;
    if (!distanceM && !durationSec) return [];
    const intensity: StepIntensity = session.label ?? TYPE_INTENSITY[session.type] ?? 'E';
    const pace = session.targetPaceSecPerKm;
    flat.push({
      step: {
        kind: 'steady',
        intensity,
        ...(distanceM ? { distanceM } : { durationSec }),
        ...(pace ? { paceRange: wholeRange(session, intensity, pace) } : {}),
      },
    });
  }
  const out: Leaf[] = [];
  for (const { step, rep, reps } of flat) {
    const amount = stepAmount(step);
    const byDistance = step.distanceM !== undefined && !(byTimeOnly && amount.durationSec > 0);
    const length = byDistance ? amount.distanceM : amount.durationSec;
    if (length <= 0) continue;
    out.push({
      step,
      rep,
      reps,
      loose: !FASTER.has(step.intensity),
      byDistance,
      distanceM: amount.distanceM,
      durationSec: amount.durationSec,
      length,
    });
  }
  return out;
}

/** The speed (m/s) the alignment looks for in each step; undefined when the plan gives no idea. */
function expectedSpeeds(leaves: readonly Leaf[]): Array<number | undefined> {
  const mid = (l: Leaf): number | undefined =>
    l.step.paceRange
      ? 2000 / (l.step.paceRange.fastSecPerKm + l.step.paceRange.slowSecPerKm)
      : undefined;
  const known = leaves.map(mid).filter((v): v is number => v !== undefined);
  const slowest = known.length > 0 ? Math.min(...known) : undefined;
  const fastest = known.length > 0 ? Math.max(...known) : undefined;
  // Without an easy step in the session, easy is taken as at most 0.85 of the fastest speed asked for.
  const easy =
    slowest !== undefined && fastest !== undefined ? Math.min(slowest, fastest * 0.85) : undefined;
  return leaves.map((l) => {
    const own = mid(l);
    if (own !== undefined) return own;
    if (l.step.intensity === 'rest') return 0.5;
    if (l.step.intensity === 'walk') return 1.5;
    if (l.step.intensity === 'jog') return easy !== undefined ? easy * 0.85 : undefined;
    return l.loose ? easy : undefined;
  });
}

/** Where each step was run on the track's clock; null for a step that was left out. */
type Bounds = Array<{ from: number; to: number } | null>;

/** The best-fitting step boundaries (see the module comment). */
function alignSteps(track: RunTrack, leaves: readonly Leaf[], hilly: boolean): Bounds {
  const total = track.clock[track.clock.length - 1];
  const piece = PIECE_SEC * Math.max(1, Math.ceil(total / (PIECE_SEC * MAX_PIECES)));
  const n = Math.max(1, Math.round(total / piece));
  const width = total / n;
  const metres: number[] = [];
  const logSpeed: number[] = [];
  const speedMetres = hilly ? track.flatDistanceM : track.distanceM;
  let previous = 0;
  for (let i = 0; i <= n; i++) {
    const at = i * width;
    metres.push(valueAt(track.clock, track.distanceM, at));
    const now = valueAt(track.clock, speedMetres, at);
    if (i > 0) logSpeed.push(Math.log(Math.max(0.5, (now - previous) / width)));
    previous = now;
  }

  const targets = expectedSpeeds(leaves);
  const k = leaves.length;
  // ran[b] / left[b]: the cheapest way to have dealt with the steps so far by piece b, the last one run or left out.
  // A recovery follows the rep it belongs to, so it can only be run when the step before it was.
  let ran = new Array<number>(n + 1).fill(Number.POSITIVE_INFINITY);
  let left = new Array<number>(n + 1);
  for (let b = 0; b <= n; b++) left[b] = b * width * COST.extra;
  const began: number[][] = [];
  const cameFromRan: boolean[][] = [];
  const leftFromRan: boolean[][] = [];
  for (let s = 0; s < k; s++) {
    const leaf = leaves[s];
    const target = targets[s];
    const recovery = RECOVERIES.has(leaf.step.intensity);
    const cap = leaf.loose ? COST.easyPaceCap : COST.paceCap;
    const weight = (recovery ? COST.recoveryWeight : 1) * width;
    const misfit = [0];
    for (let b = 0; b < n; b++) {
      const off = target === undefined ? 0 : logSpeed[b] - Math.log(target);
      misfit.push(misfit[b] + Math.min(cap, off * off) * weight);
    }
    const lengthKind = leaf.loose ? 'easy' : leaf.reps !== undefined ? 'rep' : 'work';
    const lengthRate = { easy: COST.easyLength, rep: COST.repLength, work: COST.length };
    const lengthCost = lengthRate[lengthKind] * leaf.durationSec;
    const [min, max] = LENGTH_RANGE[lengthKind];
    // Slightly cheaper for later reps: when some are missing, the last ones are.
    const skip =
      (leaf.loose ? COST.easySkip : COST.skip) * leaf.durationSec * (1 - 0.002 * (leaf.rep ?? 0));
    const ranFirst = ran.map((c, b) => c <= left[b]);
    const best = ran.map((c, b) => Math.min(c, left[b]));
    const start = recovery && s > 0 ? ran : best;
    const next = new Array<number>(n + 1).fill(Number.POSITIVE_INFINITY);
    const from = new Array<number>(n + 1).fill(-1);
    for (let a = 0; a < n; a++) {
      if (start[a] === Number.POSITIVE_INFINITY) continue;
      for (let b = a + 1; b <= n; b++) {
        const ratio = (leaf.byDistance ? metres[b] - metres[a] : (b - a) * width) / leaf.length;
        if (ratio > max) break;
        if (ratio < min) continue;
        const c = start[a] + misfit[b] - misfit[a] + lengthCost * (ratio - 1) * (ratio - 1);
        if (c < next[b]) {
          next[b] = c;
          from[b] = a;
        }
      }
    }
    began.push(from);
    cameFromRan.push(recovery && s > 0 ? ranFirst.map(() => true) : ranFirst);
    leftFromRan.push(ranFirst);
    ran = next;
    left = best.map((c) => c + skip);
  }
  let end = n;
  const finish = (b: number) => Math.min(ran[b], left[b]) + (n - b) * width * COST.extra;
  for (let b = 0; b <= n; b++) if (finish(b) < finish(end)) end = b;
  let isRan = ran[end] <= left[end];
  const bounds: Bounds = new Array(k).fill(null);
  for (let s = k - 1; s >= 0; s--) {
    if (isRan) {
      const a = began[s][end];
      bounds[s] = { from: a * width, to: end * width };
      isRan = cameFromRan[s][a];
      end = a;
    } else {
      isRan = leftFromRan[s][end];
    }
  }
  return bounds;
}

/** The recorded laps when there is exactly one per step and each fits its step's length; else null. */
function lapsPerStep(laps: readonly RunLap[], leaves: readonly Leaf[]): RunLap[] | null {
  if (leaves.length < 2) return null;
  const usable = laps.filter((l) => l.durationSec >= MIN_LAP_SEC);
  if (usable.length !== leaves.length) return null;
  const fits = leaves.every((leaf, i) => {
    const [min, max] = leaf.loose ? LAP_RANGE.easy : LAP_RANGE.work;
    const ratio = (leaf.byDistance ? usable[i].distanceM : usable[i].durationSec) / leaf.length;
    return ratio >= min && ratio <= max;
  });
  return fits ? usable : null;
}

/** What was run for one step. */
interface Actual {
  distanceM: number;
  durationSec: number;
  paceSecPerKm?: number;
  flatPaceSecPerKm?: number;
  averageHr?: number;
  startDistanceM?: number;
}

const paceOf = (sec: number, metres: number): number | undefined =>
  sec > 0 && metres > 0 ? (sec * 1000) / metres : undefined;

function measure(track: RunTrack, from: number, to: number, faster: boolean): Actual {
  const all = sliceTrack(track, from, to);
  // The pace of a faster step leaves out the first and last piece: speeding up and slowing down is not the rep.
  const trim = faster && to - from >= 12 * PIECE_SEC ? PIECE_SEC : 0;
  const core = trim > 0 ? sliceTrack(track, from + trim, to - trim) : all;
  return {
    distanceM: all.distanceM,
    durationSec: faster ? all.movingSec : to - from,
    paceSecPerKm: paceOf(core.movingSec, core.distanceM),
    flatPaceSecPerKm: paceOf(core.movingSec, core.flatDistanceM),
    averageHr: core.averageHr,
    startDistanceM: valueAt(track.clock, track.distanceM, from),
  };
}

/** How the run is judged: whether pace counts at all, on which pace, and the heat allowance. */
interface Rules {
  pace: boolean;
  heatPct: number;
}

function judge(
  leaf: Leaf,
  index: number,
  actual: Actual | null,
  rules: Rules,
  /** For a one-step session: how much of the plan the whole run covered, by distance or time. */
  wholeShare?: number,
): StepResult {
  const { step } = leaf;
  const range = step.paceRange;
  const key = FASTER.has(step.intensity) && leaf.durationSec >= EXECUTION_MIN_PACE_SEC;
  const result: StepResult = {
    index,
    kind: step.kind,
    intensity: step.intensity,
    ...(leaf.rep !== undefined ? { rep: leaf.rep, reps: leaf.reps } : {}),
    key,
    lengthBy: leaf.byDistance ? 'distance' : 'duration',
    plannedDistanceM: leaf.distanceM,
    plannedDurationSec: leaf.durationSec,
    judgedBy: 'length',
    status: 'not_found',
  };
  const target =
    range && rules.pace
      ? { fast: range.fastSecPerKm, slow: range.slowSecPerKm * (1 + rules.heatPct / 100) }
      : undefined;
  if (target) {
    result.targetFastSecPerKm = Math.round(target.fast);
    result.targetSlowSecPerKm = Math.round(target.slow);
  }
  if (!actual) return result;
  result.actualDistanceM = Math.round(actual.distanceM);
  result.actualDurationSec = Math.round(actual.durationSec);
  if (actual.averageHr !== undefined) result.averageHr = r1(actual.averageHr);
  if (actual.startDistanceM !== undefined) {
    result.startDistanceM = Math.round(actual.startDistanceM);
  }
  if (actual.paceSecPerKm !== undefined) {
    result.actualPaceSecPerKm = Math.round(actual.paceSecPerKm);
  }
  const { paceSecPerKm: raw, flatPaceSecPerKm: flat } = actual;
  const onHills =
    raw !== undefined && flat !== undefined && Math.abs(raw / flat - 1) >= EXECUTION_GRADE_SHARE;
  if (onHills && rules.pace) result.gradeAdjustedPaceSecPerKm = Math.round(flat);

  const pace = onHills ? flat : raw;
  const recovery = RECOVERIES.has(step.intensity);
  const share =
    wholeShare ?? (leaf.byDistance ? actual.distanceM : actual.durationSec) / leaf.length;
  const mainStep = key || step.kind === 'steady';
  const full = mainStep ? EXECUTION_FULL_LENGTH : EXECUTION_FULL_LENGTH_EASY;
  // Seconds per km outside the range as a share: negative is faster, 0 is inside.
  let off: number | undefined;
  if (!recovery && target && pace !== undefined && leaf.durationSec >= EXECUTION_MIN_PACE_SEC) {
    result.judgedBy = 'pace';
    if (pace < target.fast) off = pace / target.fast - 1;
    else off = pace > target.slow ? pace / target.slow - 1 : 0;
  }
  if (off !== undefined && key && off > EXECUTION_NOT_FOUND_SLOWER) {
    result.status = 'not_found';
  } else if (share < full) {
    result.status = 'cut_short';
  } else if (off !== undefined && off < -EXECUTION_PACE_TOLERANCE) {
    result.status = 'a_little_fast';
  } else if (off !== undefined && key && off > EXECUTION_PACE_TOLERANCE) {
    result.status = 'a_little_slow';
  } else {
    result.status = 'on_target';
  }
  return result;
}

/** Seconds of `gap` that fall between two points of the track's clock. */
function hiddenSec(gap: RecordingGap, from: number, to: number): number {
  // A pause can be cut to nothing on the clock: the hole is then a point inside the step.
  if (gap.to <= gap.from) return gap.from > from && gap.from < to ? gap.sec : 0;
  const shared = Math.min(to, gap.to) - Math.max(from, gap.from);
  return shared > 0 ? (gap.sec * shared) / (gap.to - gap.from) : 0;
}

/**
 * Which steps a hole in the recording hides: a step that was found but partly falls in one, and the steps that were
 * not found when the holes are long enough to hold them.
 */
function hiddenSteps(
  gaps: readonly RecordingGap[],
  bounds: Bounds,
  leaves: readonly Leaf[],
): boolean[] {
  const lost = gaps.reduce((sum, g) => sum + g.sec, 0);
  const missing = leaves.reduce((sum, l, i) => sum + (bounds[i] ? 0 : l.durationSec), 0);
  const holdsMissing = lost > 0 && lost >= missing * EXECUTION_GAP_SHARE;
  return leaves.map((leaf, i) => {
    const b = bounds[i];
    if (!b) return holdsMissing;
    const hidden = gaps.reduce((sum, g) => sum + hiddenSec(g, b.from, b.to), 0);
    return hidden > 0 && hidden >= leaf.durationSec * EXECUTION_GAP_SHARE;
  });
}

const STATUSES: readonly JudgedStatus[] = [
  'on_target',
  'a_little_fast',
  'a_little_slow',
  'cut_short',
  'not_found',
];

const COUNT_TEXT: Readonly<Record<JudgedStatus, string>> = {
  on_target: 'on target',
  a_little_fast: 'a little fast',
  a_little_slow: 'a little slow',
  cut_short: 'cut short',
  not_found: 'not found in the data',
};

/** The one word for the session: the most common status of its faster parts, ties to the kinder (earlier) one. */
function overall(counts: Record<JudgedStatus, number>): JudgedStatus {
  let best: JudgedStatus = 'on_target';
  for (const s of STATUSES) if (counts[s] > counts[best]) best = s;
  return best;
}

function keySummary(counts: KeyStepCounts, pace: boolean): string {
  const { total } = counts;
  if (counts.on_target === total) {
    const what = pace ? 'on target' : 'as long as planned';
    return total === 1 ? `The faster part was ${what}.` : `All ${total} faster parts were ${what}.`;
  }
  if (counts.not_found === total) {
    return total === 1
      ? 'The faster part does not show in the data, so this counts as an easier run.'
      : 'The faster parts do not show in the data, so this counts as an easier run.';
  }
  if (total === 1) return `The faster part was ${COUNT_TEXT[overall(counts)]}.`;
  if (counts[overall(counts)] === total) {
    return `All ${total} faster parts were ${COUNT_TEXT[overall(counts)]}.`;
  }
  const rest = STATUSES.slice(1)
    .filter((s) => counts[s] > 0)
    .map((s) => `${counts[s]} ${COUNT_TEXT[s]}`);
  if (counts.could_not_compare) rest.push(`${counts.could_not_compare} could not be compared`);
  return counts.on_target > 0
    ? `${counts.on_target} of ${total} faster parts on target; ${rest.join(', ')}.`
    : `Of ${total} faster parts: ${rest.join(', ')}.`;
}

const GAP_SUMMARY =
  'Part of this run was not recorded, so it could not be compared with the plan. What you ran still counts.';
const TOTALS_SUMMARY = 'You ran the planned length. The single steps cannot be checked.';
const TOTALS_SHORT_SUMMARY =
  'Shorter than planned. What you ran still counts. The single steps cannot be checked.';

const EASY_SUMMARY: Readonly<Record<StepStatus, string>> = {
  on_target: 'You ran this as planned, at an easy effort.',
  a_little_fast: 'A little faster than easy.',
  a_little_slow: 'You ran this as planned, at an easy effort.',
  cut_short: 'Shorter than planned. What you ran still counts.',
  not_found: 'This run could not be lined up with the plan.',
  could_not_compare: GAP_SUMMARY,
};

/** A session that is one faster step, such as a race or a steady tempo. */
const WHOLE_SUMMARY: Readonly<Record<JudgedStatus, string>> = {
  on_target: 'You ran this at the planned pace.',
  a_little_fast: 'A little faster than planned.',
  a_little_slow: 'A little slower than planned.',
  cut_short: 'Shorter than planned. What you ran still counts.',
  not_found: 'Run at an easier pace than planned, so this counts as an easier run.',
};

const LENGTH_SUMMARY = 'You ran the planned length.';
const LONGER_SUMMARY = 'Longer than planned.';

/** Said after the summary, unless the runner is not to run now. */
const LONGER_ADVICE = 'Keep the next easy day easy.';
const FAST_EASY_ADVICE = 'Slower is fine on easy days.';

/**
 * What the session asked for against what was run, step by step; null when there is nothing to compare: not a run, a
 * rest or cross-training day, or a session with no steps and no distance or time.
 */
export function executionReport(
  session: WorkoutSuggestion,
  activity: Activity,
  options: ExecutionOptions = {},
): ExecutionReport | null {
  if (!['run', 'trail_run', 'treadmill_run'].includes(activity.sportType)) return null;
  if (session.type === 'rest' || session.type === 'cross_training') return null;
  const trusted = paceTrusted(activity);
  const leaves = sessionLeaves(session, !trusted);
  if (leaves.length === 0) return null;

  // A session already slowed for the heat (RACE-022) is not slowed twice.
  const heat = options.conditions
    ? heatAdjustmentPct(options.conditions.tempC, options.conditions.dewPointC)
    : undefined;
  const tooHot = heat?.pct === null;
  const heatPct = heat?.pct && !session.heat ? heat.pct : 0;

  const longestRecovery = leaves
    .filter((l) => RECOVERIES.has(l.step.intensity))
    .reduce((m, l) => Math.max(m, l.durationSec), 0);
  const track = buildRunTrack(activity, longestRecovery);
  const rules: Rules = { pace: trusted && !tooHot, heatPct };
  const laps = lapsPerStep(options.laps ?? [], leaves);

  let basis: ExecutionReport['basis'];
  let actuals: Array<Actual | null>;
  let gaps: RecordingGap[] = [];
  let hidden: boolean[] = [];
  let before = 0;
  let after = 0;
  if (laps) {
    basis = 'laps';
    const elapsed = activity.streams?.time;
    let metres = 0;
    actuals = laps.map((lap, i) => {
      const at = (sec: number) =>
        track && elapsed ? valueAt(elapsed, track.clock, elapsed[0] + sec) : 0;
      const slice = track
        ? measure(
            track,
            at(lap.startOffsetSec),
            at(lap.startOffsetSec + lap.durationSec),
            !leaves[i].loose,
          )
        : undefined;
      const start = metres;
      metres += lap.distanceM;
      const paceSecPerKm = paceOf(lap.durationSec, lap.distanceM);
      // The lap's own pace, with the share the hills made of it.
      const hills =
        slice?.paceSecPerKm && slice.flatPaceSecPerKm
          ? slice.flatPaceSecPerKm / slice.paceSecPerKm
          : undefined;
      return {
        distanceM: lap.distanceM,
        durationSec: lap.durationSec,
        paceSecPerKm,
        flatPaceSecPerKm:
          paceSecPerKm !== undefined && hills !== undefined ? paceSecPerKm * hills : undefined,
        averageHr: lap.averageHr,
        startDistanceM: start,
      };
    });
  } else if (leaves.length === 1) {
    // One step: the whole run is the step, wherever the pace changed.
    basis = track ? 'streams' : 'summary';
    actuals = [
      track
        ? {
            ...measure(track, 0, track.clock[track.clock.length - 1], false),
            distanceM: activity.distance,
            durationSec: activity.movingTime,
          }
        : {
            distanceM: activity.distance,
            durationSec: activity.movingTime,
            paceSecPerKm: paceOf(activity.movingTime, activity.distance),
            averageHr: activity.averageHeartrate,
          },
    ];
  } else if (track) {
    basis = 'streams';
    const total = track.clock[track.clock.length - 1];
    const bounds = alignSteps(track, leaves, trusted && isHilly(track, ALIGN_HILLY_M_PER_KM));
    gaps = recordingGaps(activity, track);
    hidden = hiddenSteps(gaps, bounds, leaves);
    // What was measured across a hole is no pace the runner ran, so a hidden step shows none.
    actuals = bounds.map((b, i) =>
      b && !hidden[i] ? measure(track, b.from, b.to, !leaves[i].loose) : null,
    );
    const found = bounds.filter((b) => b !== null);
    before = found.length > 0 ? found[0].from : 0;
    after = found.length > 0 ? total - found[found.length - 1].to : 0;
  } else {
    basis = 'summary';
    actuals = [];
  }

  const plannedDistanceM = leaves.reduce((m, l) => m + l.distanceM, 0);
  const plannedDurationSec = leaves.reduce((m, l) => m + l.durationSec, 0);
  const share = Math.max(
    trusted && plannedDistanceM > 0 ? activity.distance / plannedDistanceM : 0,
    plannedDurationSec > 0 ? activity.movingTime / plannedDurationSec : 0,
  );
  const whole = leaves.length === 1 ? share : undefined;
  const steps = actuals.map((a, i): StepResult => {
    const step = judge(leaves[i], i, a, rules, whole);
    return hidden[i] ? { ...step, status: 'could_not_compare' } : step;
  });
  const keySteps: KeyStepCounts = {
    total: 0,
    on_target: 0,
    a_little_fast: 0,
    a_little_slow: 0,
    cut_short: 0,
    not_found: 0,
  };
  for (const s of steps) {
    if (!s.key) continue;
    keySteps.total++;
    keySteps[s.status] = (keySteps[s.status] ?? 0) + 1;
  }

  let status: StepStatus;
  let summary: string;
  const uncompared = keySteps.could_not_compare ?? 0;
  if (uncompared > 0 && uncompared >= keySteps.total * EXECUTION_UNCOMPARED_SHARE) {
    status = 'could_not_compare';
    summary = GAP_SUMMARY;
  } else if (keySteps.total > 0) {
    const judged = overall(keySteps);
    status = judged;
    summary = leaves.length === 1 ? WHOLE_SUMMARY[judged] : keySummary(keySteps, rules.pace);
    if (leaves.length === 1 && status === 'on_target' && !rules.pace) summary = LENGTH_SUMMARY;
  } else if (steps.length > 0) {
    // The longest step is what an easy or long run is about.
    const main = steps.reduce((m, s) => (s.plannedDurationSec > m.plannedDurationSec ? s : m));
    status = share < EXECUTION_FULL_LENGTH ? 'cut_short' : main.status;
    const longer = status === 'on_target' && share > EXECUTION_LONGER;
    summary = longer
      ? LONGER_SUMMARY
      : status === 'on_target' && main.judgedBy === 'length'
        ? LENGTH_SUMMARY
        : EASY_SUMMARY[status];
    const advice = longer
      ? LONGER_ADVICE
      : status === 'a_little_fast'
        ? FAST_EASY_ADVICE
        : undefined;
    if (advice && !options.resting) summary = `${summary} ${advice}`;
  } else {
    // Several steps and only totals: the length is known, how the steps went is not.
    status = 'could_not_compare';
    summary = share < EXECUTION_FULL_LENGTH ? TOTALS_SHORT_SUMMARY : TOTALS_SUMMARY;
  }

  // Running that was not recorded is not a stop.
  const pausedSec = Math.round(
    (track?.pausedSec ?? 0) - gaps.reduce((sum, g) => sum + g.pausedSec, 0),
  );
  const standing = leaves
    .filter((l) => RECOVERIES.has(l.step.intensity))
    .reduce((m, l) => m + l.durationSec, 0);
  const hilly = steps.some((s) => s.gradeAdjustedPaceSecPerKm !== undefined);
  const codes: ExecutionNoteCode[] = [];
  if (basis === 'summary') codes.push('summary_only');
  if (hidden.includes(true)) codes.push('recording_gap');
  if (!trusted) codes.push('treadmill');
  if (trusted && tooHot) codes.push('too_hot');
  if (hilly) codes.push('grade_adjusted');
  if (rules.pace && heatPct > 0) codes.push('heat');
  if (pausedSec >= MENTION_PAUSE_SEC && pausedSec > standing) codes.push('paused');
  const lostKeySteps = keySteps.total > 0 && keySteps.not_found + uncompared === keySteps.total;
  if (Math.max(before, after) >= MENTION_EXTRA_SEC && !lostKeySteps) codes.push('extra');

  return {
    basis,
    paceBasis: !rules.pace ? 'none' : hilly ? 'grade_adjusted' : 'pace',
    ...(heat && heat.pct !== null ? { heatPct } : {}),
    steps,
    keySteps,
    plannedDistanceM,
    plannedDurationSec,
    actualDistanceM: Math.round(activity.distance),
    actualDurationSec: Math.round(activity.movingTime),
    pausedSec,
    extraBeforeSec: Math.round(before),
    extraAfterSec: Math.round(after),
    status,
    summary,
    notes: codes.map((code) => ({ code, text: EXECUTION_NOTE_TEXT[code] })),
  };
}
