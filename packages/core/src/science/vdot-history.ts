import { detrainingFactor } from './daniels-adjust';
import { addDays, daysBetween, toDateKey } from './dates';
import { ageSd, FUSION_COVERAGE, FUSION_SD_FLOOR, FUSION_Z } from './marathon';
import { predictRaceTimeSec, vdotFromEffort } from './vdot';
import {
  type ResolveVdotInput,
  resolveCurrentVdot,
  VDOT_BREAK_MIN_DAYS,
  type VdotResolution,
  type VdotSource,
} from './vdot-resolver';

/**
 * PLAN-045: the VDOT progression series and a prediction band to race day.
 *
 * **History** is a step series: VDOT changes only on evidence. The evidence
 * is every race (`isRace`) and time trial, every recorded checkpoint, and
 * every training break of at least {@link VDOT_BREAK_MIN_DAYS} days (from the
 * daily-load series) inside the window. At each evidence day the value is
 * `resolveCurrentVdot` as of that day (PLAN-003), so the history follows the
 * same rules as "current VDOT": a slower race never lowers it, a time trial
 * never lowers an in-window race, and a break applies the DRF4 Table 9.1
 * factor. Between evidence days the value is held, even when a source ages
 * out of the resolver's window (that change shows at the next evidence).
 * The series opens with a `start` step: the VDOT carried into the window.
 *
 * A **checkpoint** (PLAN-032, a plan's recorded VDOT change) sets VDOT to its
 * `to` value on its day and holds until the next race, time trial or break,
 * which re-resolve with the checkpoint as the dated profile value.
 *
 * **Band** (`estimate: true`): from the fused goal-distance prediction
 * (PLAN-005, median and 80% interval) forward to race day. The median is held
 * (no assumed training gain); the log-time SD widens by the PLAN-005 age
 * inflation (`ageSd`, 0.5% per month) with days ahead, so the band widens
 * monotonically toward race day. Times map to VDOT with `vdotFromEffort`, the
 * inverse of `predictRaceTimeSec`, so one y-scale serves both: the right axis
 * labels each VDOT tick with its goal-distance finish time.
 *
 * Pure and deterministic. VDOT is 1 dp, times whole seconds.
 */

/** Default history window, weeks (the ENGINE-008 cloud trend is 12 weeks too). */
export const VDOT_HISTORY_DEFAULT_WEEKS = 12;
/** Longest history window, weeks. Engineering default (two years). */
export const VDOT_HISTORY_MAX_WEEKS = 104;
/** Days between band points (plus race day itself). */
export const VDOT_BAND_STEP_DAYS = 7;

/** A recorded VDOT change on the plan (PLAN-032 `checkpoints[]`); only `date` and `to` are read. */
export interface VdotCheckpoint {
  /** YYYY-MM-DD. */
  date: string;
  /** VDOT before the change (informational). */
  from?: number;
  /** VDOT after the change. */
  to: number;
  reason?: string;
}

export interface VdotHistoryGoalInput {
  /** Goal race distance, metres. */
  distanceM: number;
  /** Race day, YYYY-MM-DD; no band without one. */
  date?: string | null;
  goalTimeSec?: number | null;
  name?: string | null;
}

/** The fused prediction at the goal distance (PLAN-005), whole seconds. */
export interface VdotHistoryPrediction {
  medianSec: number;
  lowSec: number;
  highSec: number;
}

export interface VdotHistoryInput extends ResolveVdotInput {
  /** History window in weeks before `asOf` (default 12, 1-104). */
  weeks?: number;
  checkpoints?: VdotCheckpoint[];
  goal?: VdotHistoryGoalInput | null;
  prediction?: VdotHistoryPrediction | null;
}

export type VdotEvidenceKind = 'start' | 'race' | 'time_trial' | 'checkpoint' | 'break';

/** The note of a `start` that is a profile value dated inside the window, not one carried into it. */
export const PROFILE_SET_NOTE = 'Set in the profile.';

/** One piece of evidence behind a step. */
export interface VdotEvidence {
  kind: VdotEvidenceKind;
  /** Activity id, time-trial id, `checkpoint`, `break`, or the carried source's ref. */
  ref: string;
  date: string;
  /** The evidence's own normalised VDOT, 1 dp (null for a break). */
  vdot: number | null;
  /** True when this evidence set (or adjusted) the step's value. */
  used: boolean;
  distanceM?: number;
  timeSec?: number;
  /** Break length, days (break only). */
  gapDays?: number;
  /** Table 9.1 factor for this break (break only). */
  factor?: number;
  note: string;
}

export interface VdotHistoryStep {
  date: string;
  /** VDOT from this day until the next step, 1 dp. */
  vdot: number;
  source: VdotSource | 'checkpoint';
  sourceRef: string;
  /** Goal-distance time at this VDOT (`predictRaceTimeSec`), whole seconds; null without a goal. */
  goalTimeSec: number | null;
  evidence: VdotEvidence[];
}

export interface VdotBandPoint {
  date: string;
  daysAhead: number;
  /** Times, whole seconds (low = fast end). */
  lowSec: number;
  medianSec: number;
  highSec: number;
  /** VDOT equivalents, 1 dp (lowVdot from highSec). */
  lowVdot: number;
  medianVdot: number;
  highVdot: number;
}

export interface VdotBand {
  estimate: true;
  coverage: number;
  distanceM: number;
  raceDate: string;
  points: VdotBandPoint[];
}

export interface VdotAxisTick {
  vdot: number;
  /** Goal-distance finish time at this VDOT, whole seconds; null without a goal. */
  goalTimeSec: number | null;
}

export interface VdotHistory {
  estimate: true;
  asOf: string;
  /** First day of the window. */
  from: string;
  weeks: number;
  /** The last step's VDOT, 1 dp; null with no steps. */
  current: number | null;
  steps: VdotHistoryStep[];
  goal: {
    distanceM: number;
    date: string | null;
    name: string | null;
    goalTimeSec: number | null;
    /** VDOT the goal time needs, 1 dp. */
    vdot: number | null;
  } | null;
  /** The fused prediction today (the hero numeral) and its VDOT equivalent. */
  prediction: (VdotHistoryPrediction & { vdot: number }) | null;
  band: VdotBand | null;
  /** Why there is no band (only when `band` is null). */
  bandReason?: string;
  /** Shared y-scale: VDOT ticks with their goal-distance times (right axis). */
  axis: { min: number; max: number; ticks: VdotAxisTick[] } | null;
  /** Why there are no steps (only when `steps` is empty). */
  reason?: string;
}

const r1 = (x: number) => Number(x.toFixed(1));

/** Clamp a requested window to 1-104 whole weeks (default 12). */
export function vdotHistoryWeeks(weeks: number | undefined): number {
  if (weeks === undefined || !Number.isFinite(weeks)) return VDOT_HISTORY_DEFAULT_WEEKS;
  return Math.min(VDOT_HISTORY_MAX_WEEKS, Math.max(1, Math.round(weeks)));
}

/** Breaks of at least {@link VDOT_BREAK_MIN_DAYS} with no logged training that end in (from, asOf]. */
export function trainingBreaks(
  dailyLoads: ResolveVdotInput['dailyLoads'],
  fromKey: string,
  asOfKey: string,
): Array<{ date: string; gapDays: number; ongoing: boolean }> {
  const active = [
    ...new Set((dailyLoads ?? []).filter((d) => d.durationSec > 0).map((d) => toDateKey(d.date))),
  ]
    .filter((k) => k <= asOfKey)
    .sort();
  const out: Array<{ date: string; gapDays: number; ongoing: boolean }> = [];
  for (let i = 1; i < active.length; i++) {
    const prev = active[i - 1] as string;
    const next = active[i] as string;
    const gapDays = daysBetween(prev, next) - 1;
    if (gapDays >= VDOT_BREAK_MIN_DAYS && next > fromKey) {
      out.push({ date: next, gapDays, ongoing: false });
    }
  }
  const last = active[active.length - 1];
  if (last !== undefined) {
    // Today is not over, so it is not a day off yet (as longestTrainingGapDays).
    const gapDays = daysBetween(last, asOfKey) - 1;
    if (gapDays >= VDOT_BREAK_MIN_DAYS) out.push({ date: asOfKey, gapDays, ongoing: true });
  }
  return out;
}

interface Event {
  kind: Exclude<VdotEvidenceKind, 'start'>;
  date: string;
  ref: string;
  distanceM?: number;
  timeSec?: number;
  gapDays?: number;
  factor?: number;
  checkpoint?: VdotCheckpoint;
}

const KIND_ORDER: Record<VdotEvidenceKind, number> = {
  start: 0,
  race: 1,
  time_trial: 2,
  checkpoint: 3,
  break: 4,
};

/** The newest checkpoint on or before `dateKey`. */
function checkpointAsOf(cps: VdotCheckpoint[], dateKey: string): VdotCheckpoint | undefined {
  let best: VdotCheckpoint | undefined;
  for (const cp of cps) {
    const d = toDateKey(cp.date);
    if (d <= dateKey && (!best || d >= toDateKey(best.date))) best = cp;
  }
  return best;
}

function resolveAt(input: VdotHistoryInput, dateKey: string, cps: VdotCheckpoint[]) {
  const cp = checkpointAsOf(cps, dateKey);
  return resolveCurrentVdot({
    ...input,
    asOf: dateKey,
    ...(cp && cp.to > 0 ? { profile: { vdot: cp.to, updatedAt: toDateKey(cp.date) } } : {}),
  });
}

function evidenceFor(e: Event, res: VdotResolution): VdotEvidence {
  const base = { kind: e.kind, ref: e.ref, date: e.date } as const;
  if (e.kind === 'break') {
    const applied = res.adjustments.some((a) => a.kind === 'detraining' && a.applied);
    return {
      ...base,
      vdot: null,
      used: applied,
      gapDays: e.gapDays,
      factor: e.factor,
      note: `${e.gapDays} days without training: Table 9.1 factor ${e.factor} (DRF4 ch. 9).`,
    };
  }
  if (e.kind === 'checkpoint') {
    const cp = e.checkpoint as VdotCheckpoint;
    return {
      ...base,
      vdot: r1(cp.to),
      used: true,
      note: cp.reason ?? `Checkpoint: VDOT set to ${r1(cp.to)}.`,
    };
  }
  const cand = res.candidates.find((c) => c.sourceRef === e.ref && c.source === e.kind);
  return {
    ...base,
    // Untrusted evidence has no VDOT to draw: 0 is not a value (#1156).
    vdot: cand && cand.normalized > 0 ? cand.normalized : null,
    used: cand?.used ?? false,
    distanceM: e.distanceM,
    timeSec: e.timeSec,
    note: cand?.reason ?? '',
  };
}

function goalTime(vdot: number, distanceM: number | undefined): number | null {
  return distanceM && distanceM > 0 && vdot > 0
    ? Math.round(predictRaceTimeSec(vdot, distanceM))
    : null;
}

/** Tick step for the shared axis: the smallest of 1, 2, 5, 10 giving at most 6 intervals. */
function tickStep(span: number): number {
  for (const s of [1, 2, 5, 10]) if (span / s <= 6) return s;
  return 20;
}

/**
 * The forward band: weekly points from `asOf` to `raceDate` (and race day).
 * log-time SD σ(d) = σ0 + ageSd(d), σ0 = ln(high/low) / (2·1.28) floored at
 * {@link FUSION_SD_FLOOR}; median held at the prediction's.
 */
export function vdotPredictionBand(
  prediction: VdotHistoryPrediction,
  distanceM: number,
  asOfKey: string,
  raceDate: string,
): VdotBand {
  const mu = Math.log(prediction.medianSec);
  const s0 =
    prediction.highSec > prediction.lowSec && prediction.lowSec > 0
      ? Math.log(prediction.highSec / prediction.lowSec) / (2 * FUSION_Z)
      : FUSION_SD_FLOOR;
  const total = daysBetween(asOfKey, raceDate);
  const days: number[] = [];
  for (let d = 0; d < total; d += VDOT_BAND_STEP_DAYS) days.push(d);
  days.push(total);
  const points = days.map((d): VdotBandPoint => {
    const sigma = s0 + ageSd(d);
    const lowSec = Math.round(Math.exp(mu - FUSION_Z * sigma));
    const medianSec = Math.round(Math.exp(mu));
    const highSec = Math.round(Math.exp(mu + FUSION_Z * sigma));
    return {
      date: addDays(asOfKey, d),
      daysAhead: d,
      lowSec,
      medianSec,
      highSec,
      lowVdot: r1(vdotFromEffort(distanceM, highSec)),
      medianVdot: r1(vdotFromEffort(distanceM, medianSec)),
      highVdot: r1(vdotFromEffort(distanceM, lowSec)),
    };
  });
  return { estimate: true, coverage: FUSION_COVERAGE, distanceM, raceDate, points };
}

/** Build the VDOT step history, the band to race day and the shared axis (PLAN-045). */
export function vdotHistory(input: VdotHistoryInput): VdotHistory {
  const asOf = toDateKey(input.asOf);
  const weeks = vdotHistoryWeeks(input.weeks);
  const from = addDays(asOf, -weeks * 7);
  const goalIn = input.goal && input.goal.distanceM > 0 ? input.goal : null;
  const resolverInput: VdotHistoryInput = {
    ...input,
    goalDistanceM: input.goalDistanceM ?? goalIn?.distanceM,
  };
  const cps = (input.checkpoints ?? []).filter((c) => c.to > 0);
  const inWindow = (d: string) => d > from && d <= asOf;

  const events: Event[] = [];
  for (const r of input.races ?? []) {
    const date = toDateKey(r.date);
    if (r.isRace && inWindow(date)) {
      events.push({
        kind: 'race',
        date,
        ref: r.activityId,
        distanceM: r.distance,
        timeSec: r.movingTime,
      });
    }
  }
  for (const t of input.timeTrials ?? []) {
    const date = toDateKey(t.date);
    if (inWindow(date)) {
      events.push({
        kind: 'time_trial',
        date,
        ref: t.id,
        distanceM: t.distanceM,
        timeSec: t.timeSec,
      });
    }
  }
  for (const cp of cps) {
    const date = toDateKey(cp.date);
    if (inWindow(date))
      events.push({ kind: 'checkpoint', date, ref: 'checkpoint', checkpoint: cp });
  }
  for (const b of trainingBreaks(input.dailyLoads, from, asOf)) {
    events.push({
      kind: 'break',
      date: b.date,
      ref: 'break',
      gapDays: b.gapDays,
      factor: detrainingFactor(b.gapDays, { crossTraining: input.crossTraining }),
    });
  }
  events.sort(
    (a, b) =>
      a.date.localeCompare(b.date) ||
      KIND_ORDER[a.kind] - KIND_ORDER[b.kind] ||
      a.ref.localeCompare(b.ref),
  );

  const steps: VdotHistoryStep[] = [];
  const start = resolveAt(resolverInput, from, cps);
  if (start.vdot !== null && start.source !== null) {
    steps.push({
      date: from,
      vdot: start.vdot,
      source: start.source,
      sourceRef: start.sourceRef ?? start.source,
      goalTimeSec: goalTime(start.vdot, goalIn?.distanceM),
      evidence: [
        {
          kind: 'start',
          ref: start.sourceRef ?? start.source,
          date: from,
          vdot: start.vdot,
          used: true,
          note: `Carried into the window from the ${start.source.replace('_', ' ')}.`,
        },
      ],
    });
  }

  // The day the profile VDOT was set (a UTC stamp can be a day ahead of `asOf`) is a
  // step of its own when nothing better decides that day (#1154).
  const setOn = input.profile?.updatedAt ? toDateKey(input.profile.updatedAt) : null;
  const profileDate = setOn !== null && setOn > asOf && setOn <= addDays(asOf, 1) ? asOf : setOn;
  const dates = events.map((e) => e.date);
  if (profileDate !== null && inWindow(profileDate)) dates.push(profileDate);
  for (const date of [...new Set(dates)].sort()) {
    const todays = events.filter((e) => e.date === date);
    const res = resolveAt(resolverInput, date, cps);
    if (todays.length === 0) {
      if (res.source !== 'profile' || res.vdot === null || checkpointAsOf(cps, date)) continue;
      const vdot = res.vdot;
      steps.push({
        date,
        vdot,
        source: 'profile',
        sourceRef: 'profile',
        goalTimeSec: goalTime(vdot, goalIn?.distanceM),
        evidence: [
          { kind: 'start', ref: 'profile', date, vdot, used: true, note: PROFILE_SET_NOTE },
        ],
      });
      continue;
    }
    const cp = todays.find((e) => e.kind === 'checkpoint')?.checkpoint;
    const evidence = todays.map((e) => evidenceFor(e, res));
    if (cp) {
      for (const ev of evidence) if (ev.kind !== 'checkpoint') ev.used = false;
      steps.push({
        date,
        vdot: r1(cp.to),
        source: 'checkpoint',
        sourceRef: 'checkpoint',
        goalTimeSec: goalTime(r1(cp.to), goalIn?.distanceM),
        evidence,
      });
    } else if (res.vdot !== null && res.source !== null) {
      steps.push({
        date,
        vdot: res.vdot,
        source: res.source,
        sourceRef: res.sourceRef ?? res.source,
        goalTimeSec: goalTime(res.vdot, goalIn?.distanceM),
        evidence,
      });
    }
  }

  const goal = goalIn
    ? {
        distanceM: goalIn.distanceM,
        date: goalIn.date ? toDateKey(goalIn.date) : null,
        name: goalIn.name ?? null,
        goalTimeSec: goalIn.goalTimeSec ?? null,
        vdot: goalIn.goalTimeSec ? r1(vdotFromEffort(goalIn.distanceM, goalIn.goalTimeSec)) : null,
      }
    : null;

  const p = input.prediction;
  const validPrediction = goal && p && p.medianSec > 0 && p.lowSec > 0 && p.highSec > 0 ? p : null;
  const prediction =
    goal && validPrediction
      ? { ...validPrediction, vdot: r1(vdotFromEffort(goal.distanceM, validPrediction.medianSec)) }
      : null;

  let band: VdotBand | null = null;
  let bandReason: string | undefined;
  if (!goal) bandReason = 'No goal race: no band to race day.';
  else if (!goal.date) bandReason = 'The goal race has no date: no band to race day.';
  else if (goal.date <= asOf) bandReason = 'The goal race is not in the future.';
  else if (!prediction) bandReason = 'No race prediction at the goal distance.';
  else band = vdotPredictionBand(prediction, goal.distanceM, asOf, goal.date);

  const values: number[] = [];
  for (const s of steps) {
    values.push(s.vdot);
    for (const e of s.evidence) if (e.vdot !== null && e.vdot > 0) values.push(e.vdot);
  }
  for (const b of band?.points ?? []) values.push(b.lowVdot, b.highVdot);
  if (goal?.vdot) values.push(goal.vdot);
  let axis: VdotHistory['axis'] = null;
  if (values.length > 0) {
    const step = tickStep(Math.ceil(Math.max(...values)) - Math.floor(Math.min(...values)) + 2);
    const min = Math.floor((Math.min(...values) - 1) / step) * step;
    const max = Math.ceil((Math.max(...values) + 1) / step) * step;
    const ticks: VdotAxisTick[] = [];
    for (let v = min; v <= max; v += step) {
      ticks.push({ vdot: v, goalTimeSec: goalTime(v, goal?.distanceM) });
    }
    axis = { min, max, ticks };
  }

  const last = steps[steps.length - 1];
  return {
    estimate: true,
    asOf,
    from,
    weeks,
    current: last ? last.vdot : null,
    steps,
    goal,
    prediction,
    band,
    ...(band ? {} : { bandReason }),
    axis,
    ...(steps.length === 0
      ? {
          reason:
            'No race, time trial, profile value or training estimate yet: race or run a time trial to start the VDOT history.',
        }
      : {}),
  };
}
