/**
 * Long-run durability (RVP execution lane): how much pace fades and heart rate drifts between the early and the late
 * part of a long steady run, and whether that changes over a training block.
 *
 * Evidence: Smyth et al. 2022 (Sports Med, doi 10.1007/s40279-022-01680-5) found that runners whose heart rate and
 * pace came apart less, and later, in a marathon ran faster marathons. That was measured IN RACES. Reading the same
 * sign from training runs is an extrapolation: training long runs are slower, shorter and differently fuelled. So the
 * result is a description of the run, never a fitness number: nothing here feeds VDOT, load, paces or the plan, and
 * surfaces show {@link DURABILITY_CAVEAT}.
 *
 * Every threshold is an engineering default unless it says otherwise.
 */
import type { Activity } from '@stride/schemas';
import { heatAdjustmentPct } from './heat';
import { buildRunTrack, isHilly, paceTrusted, type RunTrack, sliceTrack } from './run-track';
import { mean, SECONDS_PER_HOUR } from './util';

/** Shortest moving time compared, s (75 min). Engineering default. */
export const DURABILITY_MIN_SEC = 1.25 * SECONDS_PER_HOUR;
/** The first minutes are left out: heart rate is still rising to the effort. Engineering default. */
export const DURABILITY_SETTLE_SEC = 600;
/** Heat slowdown (%) from which a run is not comparable. Engineering default. */
export const DURABILITY_HOT_PCT = 2;
/** Share of the elapsed time spent standing from which a run is stop-start. Engineering default. */
export const DURABILITY_STOPPED_SHARE = 0.1;
/** One stop this long lets heart rate recover, s. Engineering default. */
export const DURABILITY_LONG_STOP_SEC = 300;
/** Minute-to-minute variation of pace from which a run is a workout. Engineering default. */
export const DURABILITY_SPEED_CV = 0.1;
/** Below 5% is "held", above 10% "faded": the common coaching bands `aerobicDecoupling` already uses. */
export const DURABILITY_HELD_PCT = 5;
export const DURABILITY_FADED_PCT = 10;
/** Comparable runs a trend needs, and the change (percentage points) that counts as one. Engineering defaults. */
export const DURABILITY_TREND_MIN_RUNS = 4;
export const DURABILITY_TREND_POINTS = 1.5;

export const DURABILITY_CAVEAT =
  'The research behind this measured races. Reading it from training runs is an estimate, so use it as a hint, not a score.';

/** Why a run is not compared. */
export type DurabilityReason =
  | 'not_a_run'
  | 'no_streams'
  | 'treadmill'
  | 'too_short'
  | 'race'
  | 'workout'
  | 'stop_start'
  | 'hot'
  | 'hilly';

export const DURABILITY_REASON_TEXT: Readonly<Record<DurabilityReason, string>> = {
  not_a_run: 'Not comparable: this is not a run.',
  no_streams: 'Not comparable: this run has no second-by-second data.',
  treadmill: 'Not comparable: treadmill pace is an estimate.',
  too_short: 'Not comparable: only steady runs of 75 minutes or more are compared.',
  race: 'Not comparable: a race is a different effort from a training run.',
  workout: 'Not comparable: the pace changed on purpose during this run.',
  stop_start: 'Not comparable: long stops let the heart rate recover.',
  hot: 'Not comparable: heat raises the heart rate on its own.',
  hilly: 'Not comparable: hills change pace and heart rate too much.',
};

export type DurabilityWord = 'held' | 'some_fade' | 'faded';

export const DURABILITY_WORD_TEXT: Readonly<Record<DurabilityWord, string>> = {
  held: 'Held steady to the end',
  some_fade: 'Faded a little late on',
  faded: 'Faded late on',
};

/** Air temperature and dew point during the run, °C. */
export interface RunConditions {
  tempC: number;
  dewPointC: number;
}

export interface DurabilityOptions {
  /** The planned session had faster parts, so the pace changed on purpose. */
  workout?: boolean;
  conditions?: RunConditions;
}

/** One part (early or late) of the run. */
export interface DurabilityPart {
  /** Grade-adjusted when `gradeAdjusted`. */
  paceSecPerKm: number;
  averageHr?: number;
}

export interface RunDurability {
  comparable: boolean;
  reason?: DurabilityReason;
  reasonText?: string;
  early?: DurabilityPart;
  late?: DurabilityPart;
  /** How much slower the late part was, % of the early speed; negative means faster. */
  paceFadePct?: number;
  /** How much higher the heart rate was late on, %. */
  hrDriftPct?: number;
  /** Speed per heartbeat lost from early to late, %: pace fade and heart-rate drift in one number. */
  efficiencyLossPct?: number;
  word?: DurabilityWord;
  /** The paces take the hills out (altitude was recorded). */
  gradeAdjusted?: boolean;
  /** False when no weather was given, so a hot day could not be ruled out. */
  heatChecked?: boolean;
}

const r1 = (x: number): number => Number(x.toFixed(1));

function notComparable(reason: DurabilityReason): RunDurability {
  return { comparable: false, reason, reasonText: DURABILITY_REASON_TEXT[reason] };
}

function variation(speeds: readonly number[]): number {
  const avg = mean([...speeds]);
  return avg > 0 ? Math.sqrt(mean(speeds.map((v) => (v - avg) ** 2))) / avg : 0;
}

/**
 * Coefficient of variation of the minute-by-minute speed, after the settling time. The steadier of real and
 * grade-adjusted speed counts: on hills one of them always varies, in a workout both do.
 */
function speedVariation(track: RunTrack, total: number): number {
  const real: number[] = [];
  const flat: number[] = [];
  for (let t = DURABILITY_SETTLE_SEC; t + 60 <= total; t += 60) {
    const minute = sliceTrack(track, t, t + 60);
    real.push(minute.distanceM / 60);
    flat.push(minute.flatDistanceM / 60);
  }
  return Math.min(variation(real), variation(flat));
}

function wordOf(lossPct: number): DurabilityWord {
  if (lossPct < DURABILITY_HELD_PCT) return 'held';
  return lossPct <= DURABILITY_FADED_PCT ? 'some_fade' : 'faded';
}

/**
 * Early against late in one run: after the first {@link DURABILITY_SETTLE_SEC}, the first third of the moving time
 * against the last third. Not comparable (with the reason) unless the run is long, steady, outdoors, not hilly, not
 * hot and without long stops. Without heart rate only the pace fade is given.
 */
export function runDurability(activity: Activity, options: DurabilityOptions = {}): RunDurability {
  if (!['run', 'trail_run', 'treadmill_run'].includes(activity.sportType)) {
    return notComparable('not_a_run');
  }
  if (!paceTrusted(activity)) return notComparable('treadmill');
  if (activity.movingTime < DURABILITY_MIN_SEC) return notComparable('too_short');
  const track = buildRunTrack(activity);
  if (!track) return notComparable('no_streams');
  const total = track.clock[track.clock.length - 1];
  if (total < DURABILITY_MIN_SEC) return notComparable('too_short');
  if (activity.isRaceFlagged) return notComparable('race');
  if (options.workout) return notComparable('workout');
  if (options.conditions) {
    const heat = heatAdjustmentPct(options.conditions.tempC, options.conditions.dewPointC);
    if (heat.pct === null || heat.pct >= DURABILITY_HOT_PCT) return notComparable('hot');
  }
  if (isHilly(track)) return notComparable('hilly');
  if (
    track.pausedSec / (total + track.pausedSec) >= DURABILITY_STOPPED_SHARE ||
    track.longestPauseSec >= DURABILITY_LONG_STOP_SEC
  ) {
    return notComparable('stop_start');
  }
  if (speedVariation(track, total) >= DURABILITY_SPEED_CV) return notComparable('workout');

  const third = (total - DURABILITY_SETTLE_SEC) / 3;
  const early = sliceTrack(track, DURABILITY_SETTLE_SEC, DURABILITY_SETTLE_SEC + third);
  const late = sliceTrack(track, total - third, total);
  const v1 = early.flatDistanceM / early.movingSec;
  const v2 = late.flatDistanceM / late.movingSec;
  const out: RunDurability = {
    comparable: true,
    early: { paceSecPerKm: Math.round(1000 / v1) },
    late: { paceSecPerKm: Math.round(1000 / v2) },
    paceFadePct: r1(((v1 - v2) / v1) * 100),
    gradeAdjusted: track.gainM !== undefined,
    heatChecked: options.conditions !== undefined,
  };
  let loss = ((v1 - v2) / v1) * 100;
  if (early.averageHr !== undefined && late.averageHr !== undefined && out.early && out.late) {
    out.early.averageHr = r1(early.averageHr);
    out.late.averageHr = r1(late.averageHr);
    out.hrDriftPct = r1(((late.averageHr - early.averageHr) / early.averageHr) * 100);
    loss = (1 - v2 / late.averageHr / (v1 / early.averageHr)) * 100;
    out.efficiencyLossPct = r1(loss);
  }
  out.word = wordOf(loss);
  return out;
}

/** One long run of the block. */
export interface DurabilityRun {
  activityId: string;
  /** YYYY-MM-DD, local. */
  date: string;
  result: RunDurability;
}

export type DurabilityDirection = 'improving' | 'steady' | 'slipping' | 'not_enough';

export interface DurabilityTrend {
  /** The comparable runs of the block, oldest first; `lossPct` is the efficiency loss. */
  points: Array<{ activityId: string; date: string; lossPct: number }>;
  /** Long runs left out, with the reason. */
  leftOut: Array<{ activityId: string; date: string; reason: DurabilityReason }>;
  direction: DurabilityDirection;
  /** Later half's median minus the earlier half's, percentage points; negative is better. */
  changePoints?: number;
  text: string;
  caveat: string;
}

function median(values: number[]): number {
  const s = [...values].sort((a, b) => a - b);
  const mid = Math.floor(s.length / 2);
  return s.length % 2 === 1 ? s[mid] : (s[mid - 1] + s[mid]) / 2;
}

const TREND_TEXT: Readonly<Record<DurabilityDirection, string>> = {
  improving: 'You are holding pace better late in your long runs.',
  steady: 'Late in your long runs you are holding pace about as well as before.',
  slipping:
    'You are fading a little more late in your long runs. Tiredness, heat and fuelling all do this.',
  not_enough: `A trend needs ${DURABILITY_TREND_MIN_RUNS} steady long runs that can be compared.`,
};

/** How many more comparable long runs a trend needs, given the `compared` ones there are; 0 when there are enough. */
export function durabilityRunsMissing(compared: number): number {
  return Math.max(0, DURABILITY_TREND_MIN_RUNS - compared);
}

/**
 * The trend over a training block, `from`..`to` (YYYY-MM-DD, inclusive): the median loss of the later half of the
 * comparable runs against the earlier half (a middle run belongs to neither). Only runs with a heart rate count, so
 * every point measures the same thing. Runs that are simply too short are not long runs and are not listed.
 */
export function durabilityTrend(
  runs: readonly DurabilityRun[],
  from: string,
  to: string,
): DurabilityTrend {
  const inBlock = runs
    .filter((r) => r.date >= from && r.date <= to)
    .sort((a, b) =>
      a.date !== b.date
        ? a.date < b.date
          ? -1
          : 1
        : a.activityId < b.activityId
          ? -1
          : a.activityId > b.activityId
            ? 1
            : 0,
    );
  const points: DurabilityTrend['points'] = [];
  const leftOut: DurabilityTrend['leftOut'] = [];
  for (const { activityId, date, result } of inBlock) {
    if (result.comparable && result.efficiencyLossPct !== undefined) {
      points.push({ activityId, date, lossPct: result.efficiencyLossPct });
    } else if (result.reason && result.reason !== 'too_short' && result.reason !== 'not_a_run') {
      leftOut.push({ activityId, date, reason: result.reason });
    }
  }
  const base = { points, leftOut, caveat: DURABILITY_CAVEAT };
  if (points.length < DURABILITY_TREND_MIN_RUNS) {
    return { ...base, direction: 'not_enough', text: TREND_TEXT.not_enough };
  }
  const half = Math.floor(points.length / 2);
  const losses = points.map((p) => p.lossPct);
  const change = r1(median(losses.slice(-half)) - median(losses.slice(0, half)));
  const direction =
    change <= -DURABILITY_TREND_POINTS
      ? 'improving'
      : change >= DURABILITY_TREND_POINTS
        ? 'slipping'
        : 'steady';
  return { ...base, direction, changePoints: change, text: TREND_TEXT[direction] };
}
