/**
 * A run's streams as one clean cumulative track (RVP execution lane): the shared base of execution scoring
 * (`coach/execution.ts`), long-run durability (`durability.ts`) and the run page's splits.
 *
 * - Pauses are found (the `moving` stream, else a speed below {@link MIN_MOVING_MPS}) and shortened to `keepPauseSec`
 *   on the track's own clock, so a traffic light never counts as slow running.
 * - GPS jumps faster than {@link MAX_RUN_MPS} are replaced by the device's smoothed speed, or the last good one.
 * - Grade is read over {@link GRADE_WINDOW_M} of distance, not per sample: altitude noise over a metre or two would
 *   otherwise turn into steep "hills" and, because climbing costs more than descending saves, into false speed.
 *
 * Every threshold here is an engineering default with no published source.
 */
import type { Activity } from '@stride/schemas';
import { clamp, gradeAdjustFactor, METERS_PER_KM } from './util';

/** Below this a sample counts as standing still (m/s). Engineering default. */
export const MIN_MOVING_MPS = 0.5;
/** Faster than this is a GPS jump, not running (m/s, about 2:05 min/km). Engineering default. */
export const MAX_RUN_MPS = 8;
/** Distance over which grade is measured, m. Engineering default. */
export const GRADE_WINDOW_M = 100;
/**
 * Climb per km from which a long run counts as hilly. Engineering default: over an hour or more the ups and downs of
 * gentler routes even out once pace is grade-adjusted.
 */
export const HILLY_GAIN_M_PER_KM = 20;

/** A hole in the recording shorter than this hides nothing worth a word, s. Engineering default. */
export const RECORDING_GAP_MIN_SEC = 60;
/** A hole is also at least this many times the usual time between samples. Engineering default. */
export const RECORDING_GAP_SAMPLES = 4;
/** Covering at least this speed (m/s) on average across the hole means running on, not standing. Engineering default. */
export const RECORDING_GAP_MIN_MPS = 1.5;

/** Cumulative arrays, one value per kept sample, all starting at 0. */
export interface RunTrack {
  /** The track's clock, s: moving time plus each pause cut to `keepPauseSec`. */
  clock: number[];
  distanceM: number[];
  /** Grade-adjusted distance: what the same effort covers on the flat. */
  flatDistanceM: number[];
  movingSec: number[];
  /** Heart beats per minute x moving seconds, over the seconds that have a heart rate. */
  hrSec: number[];
  /** Moving seconds that have a heart rate. */
  hrCoveredSec: number[];
  pausedSec: number;
  longestPauseSec: number;
  /** Climb in metres from the smoothed altitude; undefined without altitude or grade. */
  gainM?: number;
}

/** Whether the distance of `activity` can be trusted for pace: false on a treadmill and for manual entries. */
export function paceTrusted(activity: Activity): boolean {
  return !activity.trainer && !activity.manual && activity.sportType !== 'treadmill_run';
}

/** The value of `ys` at `x` on the non-decreasing `xs` (linear, clamped at the ends). */
export function valueAt(xs: readonly number[], ys: readonly number[], x: number): number {
  const last = xs.length - 1;
  if (last < 0) return 0;
  if (x <= xs[0]) return ys[0];
  if (x >= xs[last]) return ys[last];
  let lo = 0;
  let hi = last;
  while (hi - lo > 1) {
    const mid = Math.floor((lo + hi) / 2);
    if (xs[mid] <= x) lo = mid;
    else hi = mid;
  }
  const span = xs[hi] - xs[lo];
  return span > 0 ? ys[lo] + ((x - xs[lo]) / span) * (ys[hi] - ys[lo]) : ys[hi];
}

/** Grade (fraction) of the interval ending at each sample; undefined without altitude or grade. */
function smoothedGrades(activity: Activity, distance: readonly number[]): number[] | undefined {
  const s = activity.streams;
  const n = distance.length;
  const altitude = s?.altitude;
  if (altitude && altitude.length === n) {
    const total = distance[n - 1];
    return distance.map((d) => {
      const from = Math.max(0, d - GRADE_WINDOW_M / 2);
      const to = Math.min(total, d + GRADE_WINDOW_M / 2);
      if (to - from < GRADE_WINDOW_M / 4) return 0;
      const rise = valueAt(distance, altitude, to) - valueAt(distance, altitude, from);
      return clamp(rise / (to - from), -0.45, 0.45);
    });
  }
  if (s?.gradeSmooth && s.gradeSmooth.length === n) return s.gradeSmooth.map((g) => g / 100);
  return undefined;
}

/**
 * The track of `activity`, or null without a time stream plus distance or speed. Pauses longer than `keepPauseSec`
 * are cut to it on the clock (0 leaves moving time only).
 */
export function buildRunTrack(activity: Activity, keepPauseSec = 0): RunTrack | null {
  const s = activity.streams;
  const time = s?.time;
  if (!s || !time || time.length < 2) return null;
  const n = time.length;
  const distance = s.distance && s.distance.length === n ? s.distance : undefined;
  const velocity = s.velocitySmooth && s.velocitySmooth.length === n ? s.velocitySmooth : undefined;
  if (!distance && !velocity) return null;
  const moving = s.moving && s.moving.length === n ? s.moving : undefined;
  const hr = s.heartrate && s.heartrate.length === n ? s.heartrate : undefined;

  const dt = new Array<number>(n).fill(0);
  const metres = new Array<number>(n).fill(0);
  const isMoving = new Array<boolean>(n).fill(false);
  const cleanDistance = new Array<number>(n).fill(0);
  let lastGood = 0;
  for (let i = 1; i < n; i++) {
    dt[i] = Math.max(0, time[i] - time[i - 1]);
    let speed = 0;
    if (dt[i] > 0) {
      speed = distance
        ? Math.max(0, distance[i] - distance[i - 1]) / dt[i]
        : Math.max(0, velocity?.[i] ?? 0);
      if (speed > MAX_RUN_MPS) {
        const device = velocity?.[i] ?? lastGood;
        speed = device <= MAX_RUN_MPS ? device : lastGood;
      }
      lastGood = speed;
    }
    isMoving[i] = dt[i] > 0 && speed >= MIN_MOVING_MPS && (moving ? moving[i] : true);
    metres[i] = isMoving[i] ? speed * dt[i] : 0;
    cleanDistance[i] = cleanDistance[i - 1] + metres[i];
  }
  const grades = smoothedGrades(activity, cleanDistance);

  const track: RunTrack = {
    clock: [0],
    distanceM: cleanDistance,
    flatDistanceM: [0],
    movingSec: [0],
    hrSec: [0],
    hrCoveredSec: [0],
    pausedSec: 0,
    longestPauseSec: 0,
  };
  let gain = 0;
  let i = 1;
  while (i < n) {
    // A pause is a whole run of standing samples: it is shortened as one.
    let end = i;
    let scale = 1;
    if (!isMoving[i]) {
      let pause = 0;
      while (end < n && !isMoving[end]) {
        pause += dt[end];
        end++;
      }
      if (pause > keepPauseSec) scale = pause > 0 ? keepPauseSec / pause : 0;
      track.pausedSec += pause;
      track.longestPauseSec = Math.max(track.longestPauseSec, pause);
    } else {
      end = i + 1;
    }
    for (; i < end; i++) {
      const grade = grades?.[i] ?? 0;
      const moved = isMoving[i] ? dt[i] : 0;
      const beat = hr && hr[i] > 0 ? moved : 0;
      track.clock.push(track.clock[i - 1] + dt[i] * scale);
      track.flatDistanceM.push(track.flatDistanceM[i - 1] + metres[i] * gradeAdjustFactor(grade));
      track.movingSec.push(track.movingSec[i - 1] + moved);
      track.hrSec.push(track.hrSec[i - 1] + (beat > 0 && hr ? hr[i] * beat : 0));
      track.hrCoveredSec.push(track.hrCoveredSec[i - 1] + beat);
      gain += Math.max(0, metres[i] * grade);
    }
  }
  if (grades) track.gainM = gain;
  return track.movingSec[n - 1] > 0 ? track : null;
}

/** A stretch that was run but not recorded, such as a lost GPS signal: `from`..`to` on the track's clock. */
export interface RecordingGap {
  from: number;
  to: number;
  /** How long it really took, s; the clock may show less. */
  sec: number;
  /** The part of it that the track took for a stop, s. */
  pausedSec: number;
}

/**
 * The holes in the distance of `activity`: no samples, or a distance that stands still, and then further on by as much
 * as running takes. A stop is not a hole: the distance is where it was.
 */
export function recordingGaps(activity: Activity, track: RunTrack): RecordingGap[] {
  const { time, distance } = activity.streams ?? {};
  if (!time || !distance || distance.length !== time.length) return [];
  const last = time.length - 1;
  const minSec = Math.max(
    RECORDING_GAP_MIN_SEC,
    (RECORDING_GAP_SAMPLES * (time[last] - time[0])) / last,
  );
  const gaps: RecordingGap[] = [];
  let seen = 0;
  for (let i = 1; i <= last; i++) {
    if (distance[i] <= distance[seen]) continue;
    const sec = time[i] - time[seen];
    const speed = sec > 0 ? (distance[i] - distance[seen]) / sec : 0;
    if (sec >= minSec && speed >= RECORDING_GAP_MIN_MPS && speed <= MAX_RUN_MPS) {
      const pausedSec = Math.max(0, sec - (track.movingSec[i] - track.movingSec[seen]));
      gaps.push({ from: track.clock[seen], to: track.clock[i], sec, pausedSec });
    }
    seen = i;
  }
  return gaps;
}

/** Whether the track climbs at least `gainPerKm` metres per km; false when the climb is not known. */
export function isHilly(track: RunTrack, gainPerKm: number = HILLY_GAIN_M_PER_KM): boolean {
  const km = track.distanceM[track.distanceM.length - 1] / METERS_PER_KM;
  return track.gainM !== undefined && km > 0 && track.gainM / km >= gainPerKm;
}

/** What was run between two points of the track's clock. */
export interface TrackSlice {
  distanceM: number;
  flatDistanceM: number;
  movingSec: number;
  averageHr?: number;
}

export function sliceTrack(track: RunTrack, from: number, to: number): TrackSlice {
  const diff = (ys: readonly number[]) =>
    valueAt(track.clock, ys, to) - valueAt(track.clock, ys, from);
  const covered = diff(track.hrCoveredSec);
  const slice: TrackSlice = {
    distanceM: diff(track.distanceM),
    flatDistanceM: diff(track.flatDistanceM),
    movingSec: diff(track.movingSec),
  };
  if (covered > 0) slice.averageHr = diff(track.hrSec) / covered;
  return slice;
}

/** A recorded lap, as far as the engine reads it. */
export interface RunLap {
  startOffsetSec: number;
  durationSec: number;
  distanceM: number;
  averageHr?: number;
}

/** One km (or mile) of a run and its bar. */
export interface RunSplit {
  /** 1-based. */
  n: number;
  distanceM: number;
  durationSec: number;
  paceSecPerKm: number;
  averageHr?: number;
  /** 0..1, longer is faster: 1 is the fastest full split, {@link SPLIT_BAR_MIN} is {@link SPLIT_BAR_SPAN} slower or more. */
  fraction: number;
  /** The last, shorter piece. */
  partial: boolean;
}

/** How much slower than the fastest split (as a share of its pace) reaches the shortest bar. Engineering default. */
export const SPLIT_BAR_SPAN = 0.5;
export const SPLIT_BAR_MIN = 0.15;
/** A last piece shorter than this share of the unit is dropped. Engineering default. */
const SPLIT_MIN_PART = 0.05;
/** Recorded laps count as splits when each full lap is within this share of the unit. Engineering default. */
const SPLIT_LAP_TOLERANCE = 0.02;

const r1 = (x: number): number => Number(x.toFixed(1));
const r3 = (x: number): number => Number(x.toFixed(3));

/**
 * The run cut into `unitM` splits (1000 or 1609.344) in moving time, with bar lengths. Without streams the recorded
 * laps are used when they are unit laps; otherwise there are no splits.
 */
export function runSplits(
  activity: Activity,
  laps: readonly RunLap[],
  unitM: number = METERS_PER_KM,
): RunSplit[] {
  const pieces: Array<{ distanceM: number; durationSec: number; averageHr?: number }> = [];
  const track = buildRunTrack(activity);
  if (track) {
    const total = track.distanceM[track.distanceM.length - 1];
    for (let from = 0; from < total; from += unitM) {
      const to = Math.min(total, from + unitM);
      if (to - from < unitM * SPLIT_MIN_PART) break;
      const a = valueAt(track.distanceM, track.clock, from);
      const slice = sliceTrack(track, a, valueAt(track.distanceM, track.clock, to));
      pieces.push({
        distanceM: to - from,
        durationSec: slice.movingSec,
        averageHr: slice.averageHr,
      });
    }
  } else {
    const usable = laps.filter((l) => l.distanceM >= unitM * SPLIT_MIN_PART && l.durationSec > 0);
    const unitLaps = usable
      .slice(0, -1)
      .every((l) => Math.abs(l.distanceM - unitM) <= unitM * SPLIT_LAP_TOLERANCE);
    if (usable.length < 2 || !unitLaps) return [];
    for (const l of usable) {
      pieces.push({
        distanceM: l.distanceM,
        durationSec: l.durationSec,
        averageHr: l.averageHr,
      });
    }
  }
  const isPartial = (d: number) => d < unitM * (1 - SPLIT_LAP_TOLERANCE);
  const paces = pieces.map((p) => (p.durationSec * METERS_PER_KM) / p.distanceM);
  const full = paces.filter((_, i) => !isPartial(pieces[i].distanceM));
  const fastest = Math.min(...(full.length > 0 ? full : paces));
  return pieces.map((p, i) => ({
    n: i + 1,
    distanceM: Math.round(p.distanceM),
    durationSec: Math.round(p.durationSec),
    paceSecPerKm: Math.round(paces[i]),
    ...(p.averageHr !== undefined ? { averageHr: r1(p.averageHr) } : {}),
    fraction: r3(clamp(1 - (paces[i] / fastest - 1) / SPLIT_BAR_SPAN, SPLIT_BAR_MIN, 1)),
    partial: isPartial(p.distanceM),
  }));
}
