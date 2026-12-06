import type {
  Activity,
  AthleteProfile,
  RaceOverride,
  RaceResult,
  ResolvedRaceResult,
} from '@stride/schemas';
import { resolveLthr, resolveThresholdSpeed } from './anchors';
import { addDays, daysBetween, toDateKey } from './dates';
import { interpolate } from './util';
import { thresholdSpeedFromVdot, vdotFromEffort, vo2FromVelocity } from './vdot';

/**
 * Race detection (RACE-011): a pure, deterministic scorer that predicts which
 * past runs were races. Every signal that fires adds its weight to the score
 * and contributes one human-readable reason. The score is the clamped sum.
 *
 * | Signal              | Weight | Fires when                                                        |
 * |---------------------|--------|-------------------------------------------------------------------|
 * | `flag`              | 0.60   | Strava `workout_type === 1` or Garmin `eventType = race`          |
 * | `name` (strong)     | 0.25   | name has race, parkrun, marathon, half, HM, PB/PR, bib, XC, ...   |
 * | `name` (weak)       | 0.10   | name only has a distance token (5k, 10k, 10 mile, ...)            |
 * | `distance`          | 0.20   | distance within ±2% of 1 mi, 5k, 10k, 15k, 10 mi, half, marathon  |
 * | `vdot` (near best)  | 0.20   | effort VDOT ≥ 97% of the rolling 56-day best                      |
 * | `vdot` (close)      | 0.10   | effort VDOT ≥ 94% of the rolling 56-day best                      |
 * | `intensity`         | 0.15   | avg HR / LTHR (or pace / threshold) at race level for the duration |
 * | `gap`               | 0.05   | elapsed − moving ≤ 2% of moving time (barely stopped)             |
 * | `weekend`           | 0.10   | local start Sat/Sun between 05:00 and 11:00                       |
 *
 * An activity is auto-labelled a race when `score >= RACE_SCORE_THRESHOLD`
 * (0.5). The flag weight alone clears the threshold, so a source race flag
 * always yields `isRace`. Without a flag, a run needs a name or distance clue
 * PLUS effort/context evidence: a hard weekday tempo (VDOT + intensity + gap =
 * 0.40) stays below the threshold. Treadmill and manual activities have
 * untrusted distance/pace, so the distance, VDOT and pace-intensity signals
 * are skipped for them. Non-run activities always score 0.
 */

/** Signal weights. See the table in the module doc. */
export const RACE_SIGNAL_WEIGHTS = {
  flag: 0.6,
  nameStrong: 0.25,
  nameWeak: 0.1,
  distance: 0.2,
  vdotNearBest: 0.2,
  vdotClose: 0.1,
  intensity: 0.15,
  gap: 0.05,
  weekend: 0.1,
} as const;

/** Auto-label as a race at or above this score. */
export const RACE_SCORE_THRESHOLD = 0.5;

/**
 * Persist a {@link RaceResult} at sync when the score reaches this (or the run
 * is a race, or the user has overridden it): near-misses stay available for
 * the user to confirm after the raw activity is pruned.
 */
export const RACE_CANDIDATE_SCORE = 0.3;

/** Rolling window for the "best recent effort" VDOT comparison. */
export const RACE_VDOT_WINDOW_DAYS = 56;

/** Only races this recent can recalibrate the anchors. */
export const RACE_RECALIBRATION_WINDOW_DAYS = 56;

/** Standard race distances (meters) and the tolerance for a match. */
export const STANDARD_RACE_DISTANCES: ReadonlyArray<{ label: string; meters: number }> = [
  { label: '1 mile', meters: 1609.344 },
  { label: '5k', meters: 5000 },
  { label: '10k', meters: 10000 },
  { label: '15k', meters: 15000 },
  { label: '10 mile', meters: 16093.44 },
  { label: 'half marathon', meters: 21097.5 },
  { label: 'marathon', meters: 42195 },
];
export const STANDARD_DISTANCE_TOLERANCE = 0.02;

/**
 * Minimum fraction of LTHR an all-out effort holds for a given duration
 * (minutes). 5k ≈ 103%, 10k ≈ 101%, half ≈ 96%, marathon ≈ 90%.
 */
const HR_RACE_FLOOR: ReadonlyArray<readonly [number, number]> = [
  [15, 1.03],
  [30, 1.01],
  [60, 0.98],
  [120, 0.94],
  [240, 0.88],
];

/** Same for average speed / threshold speed, used when there is no HR. */
const PACE_RACE_FLOOR: ReadonlyArray<readonly [number, number]> = [
  [15, 1.06],
  [30, 1.02],
  [60, 0.98],
  [120, 0.93],
  [240, 0.86],
];

const RUN_TYPES = new Set(['run', 'trail_run', 'treadmill_run']);
const MS_PER_DAY = 86_400_000;
const WEEKDAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];

const STRONG_KEYWORDS: ReadonlyArray<readonly [string, RegExp]> = [
  ['race', /\brac(e|es|ing)\b/i],
  ['parkrun', /\bparkrun\b/i],
  ['marathon', /marathon\b/i],
  ['half', /\bhalf\b/i],
  ['HM', /\bhm\b/i],
  ['PB', /\b(pb|pr)\b/i],
  ['bib', /\bbib\b|#\d{2,6}\b/i],
  ['XC', /\b(xc|cross[- ]country)\b/i],
  ['championship', /\bchampionships?\b/i],
  ['relay', /\brelay\b/i],
  ['Turkey Trot', /\btrot\b/i],
];
const WEAK_KEYWORDS: ReadonlyArray<readonly [string, RegExp]> = [
  ['5k/10k', /\b\d{1,2}(\.\d)?\s?(k|km)\b/i],
  ['mile', /\b\d{1,2}\s?(mi|mile|miler)s?\b/i],
];

/** One signal that fired. */
export interface RaceSignal {
  signal: 'flag' | 'name' | 'distance' | 'vdot' | 'intensity' | 'gap' | 'weekend';
  weight: number;
  reason: string;
}

export interface RaceDetection {
  /** Clamped sum of the fired signal weights, 0..1 (3 decimals). */
  score: number;
  isRace: boolean;
  /** Reasons, strongest signal first (ties keep the table order). */
  reasons: string[];
  /** The fired signals behind `reasons`, in the same order. */
  signals: RaceSignal[];
  /** VDOT of the effort (1 decimal); 0 when pace isn't trusted. */
  vdot: number;
}

export interface RaceContext {
  /** Athlete anchors: LTHR / threshold speed for the intensity signal. */
  profile: AthleteProfile;
  /** Other activities, for the rolling 56-day best VDOT. Raw data is only ~7 days. */
  history?: Activity[];
  /** Durable race results, which extend the rolling best past the raw prune. */
  raceResults?: RaceResult[];
}

function round(x: number, dp: number): number {
  return Number(x.toFixed(dp));
}

function paceTrusted(a: Activity): boolean {
  return !a.trainer && !a.manual && a.sportType !== 'treadmill_run';
}

/** VDOT of an effort if its pace can be trusted, else 0. */
export function raceEffortVdot(a: Activity): number {
  if (!RUN_TYPES.has(a.sportType) || !paceTrusted(a)) return 0;
  if (a.distance <= 0 || a.movingTime < 180) return 0;
  return vdotFromEffort(a.distance, a.movingTime);
}

/** The best trusted VDOT (≥ 10 min efforts) in the window before `a`'s start. */
function rollingBestVdot(a: Activity, ctx: RaceContext): number {
  const start = Date.parse(a.startDate);
  const from = start - RACE_VDOT_WINDOW_DAYS * MS_PER_DAY;
  const inWindow = (iso: string) => {
    const t = Date.parse(iso);
    return t >= from && t < start;
  };
  let best = 0;
  for (const h of ctx.history ?? []) {
    if (h.id === a.id || !inWindow(h.startDate) || h.movingTime < 600) continue;
    const v = raceEffortVdot(h);
    if (v > best) best = v;
  }
  for (const r of ctx.raceResults ?? []) {
    if (r.activityId === a.id || !inWindow(r.startDate) || r.movingTime < 600) continue;
    if (r.vdot > best) best = r.vdot;
  }
  return best;
}

function nearestStandard(distanceM: number): { label: string; meters: number } | undefined {
  for (const d of STANDARD_RACE_DISTANCES) {
    if (Math.abs(distanceM - d.meters) <= d.meters * STANDARD_DISTANCE_TOLERANCE) return d;
  }
  return undefined;
}

function nameSignal(name: string): RaceSignal | undefined {
  const strong = STRONG_KEYWORDS.filter(([, re]) => re.test(name)).map(([label]) => label);
  if (strong.length > 0) {
    return {
      signal: 'name',
      weight: RACE_SIGNAL_WEIGHTS.nameStrong,
      reason: `Name suggests a race (${strong.join(', ')})`,
    };
  }
  const weak = WEAK_KEYWORDS.filter(([, re]) => re.test(name));
  if (weak.length > 0) {
    return {
      signal: 'name',
      weight: RACE_SIGNAL_WEIGHTS.nameWeak,
      reason: 'Name mentions a race distance',
    };
  }
  return undefined;
}

function intensitySignal(a: Activity, profile: AthleteProfile): RaceSignal | undefined {
  const minutes = a.movingTime / 60;
  if (minutes <= 0) return undefined;
  const durationText = `${Math.round(minutes)}-minute effort`;
  const lthr = resolveLthr(profile);
  if (a.averageHeartrate && lthr) {
    const frac = a.averageHeartrate / lthr;
    if (frac >= interpolate(minutes, HR_RACE_FLOOR)) {
      return {
        signal: 'intensity',
        weight: RACE_SIGNAL_WEIGHTS.intensity,
        reason: `Average HR ${Math.round(a.averageHeartrate)} is ${Math.round(frac * 100)}% of LTHR (${Math.round(lthr)}): race effort for a ${durationText}`,
      };
    }
    return undefined;
  }
  const threshold = resolveThresholdSpeed(profile);
  if (!paceTrusted(a) || !threshold || a.distance <= 0) return undefined;
  const ratio = a.distance / a.movingTime / threshold;
  if (ratio >= interpolate(minutes, PACE_RACE_FLOOR)) {
    return {
      signal: 'intensity',
      weight: RACE_SIGNAL_WEIGHTS.intensity,
      reason: `Pace is ${Math.round(ratio * 100)}% of threshold speed: race effort for a ${durationText}`,
    };
  }
  return undefined;
}

function weekendSignal(a: Activity): RaceSignal | undefined {
  const local = a.startDateLocal;
  if (!local || local.length < 13) return undefined;
  const [y, m, d] = local.slice(0, 10).split('-').map(Number);
  const dow = new Date(Date.UTC(y, m - 1, d)).getUTCDay();
  const hour = Number(local.slice(11, 13));
  if ((dow === 0 || dow === 6) && hour >= 5 && hour < 11) {
    return {
      signal: 'weekend',
      weight: RACE_SIGNAL_WEIGHTS.weekend,
      reason: `Weekend-morning start (${WEEKDAYS[dow]} ${local.slice(11, 16)})`,
    };
  }
  return undefined;
}

/**
 * Score how likely `activity` was a race. Pure and deterministic: the same
 * activity and context always give the same score, verdict and reasons.
 */
export function detectRace(activity: Activity, context: RaceContext): RaceDetection {
  if (!RUN_TYPES.has(activity.sportType)) {
    return { score: 0, isRace: false, reasons: [], signals: [], vdot: 0 };
  }
  const signals: RaceSignal[] = [];
  const trusted = paceTrusted(activity);

  if (activity.isRaceFlagged || activity.stravaWorkoutType === 1) {
    signals.push({
      signal: 'flag',
      weight: RACE_SIGNAL_WEIGHTS.flag,
      reason: 'Marked as a race by the source (Strava/Garmin)',
    });
  }

  const name = nameSignal(activity.name);
  if (name) signals.push(name);

  if (trusted) {
    const std = nearestStandard(activity.distance);
    if (std) {
      signals.push({
        signal: 'distance',
        weight: RACE_SIGNAL_WEIGHTS.distance,
        reason: `Distance ${(activity.distance / 1000).toFixed(2)} km is within 2% of a ${std.label}`,
      });
    }
  }

  const vdot = raceEffortVdot(activity);
  if (vdot > 0) {
    const best = rollingBestVdot(activity, context);
    if (best > 0) {
      const ratio = vdot / best;
      const weight =
        ratio >= 0.97
          ? RACE_SIGNAL_WEIGHTS.vdotNearBest
          : ratio >= 0.94
            ? RACE_SIGNAL_WEIGHTS.vdotClose
            : 0;
      if (weight > 0) {
        signals.push({
          signal: 'vdot',
          weight,
          reason: `Effort VDOT ${vdot.toFixed(1)} is ${Math.round(ratio * 100)}% of the ${RACE_VDOT_WINDOW_DAYS}-day best (${best.toFixed(1)})`,
        });
      }
    }
  }

  const intensity = intensitySignal(activity, context.profile);
  if (intensity) signals.push(intensity);

  if (activity.movingTime > 0 && activity.elapsedTime >= activity.movingTime) {
    if (activity.elapsedTime - activity.movingTime <= activity.movingTime * 0.02) {
      signals.push({
        signal: 'gap',
        weight: RACE_SIGNAL_WEIGHTS.gap,
        reason: 'Barely stopped: elapsed time within 2% of moving time',
      });
    }
  }

  const weekend = weekendSignal(activity);
  if (weekend) signals.push(weekend);

  // Stable sort: strongest first, ties keep the table order above.
  const ordered = signals
    .map((s, i) => ({ s, i }))
    .sort((a, b) => b.s.weight - a.s.weight || a.i - b.i)
    .map(({ s }) => s);
  const score = round(
    Math.min(
      1,
      ordered.reduce((acc, s) => acc + s.weight, 0),
    ),
    3,
  );
  return {
    score,
    isRace: score >= RACE_SCORE_THRESHOLD,
    reasons: ordered.map((s) => s.reason),
    signals: ordered,
    vdot: round(vdot, 1),
  };
}

/** Build the durable record for one scored activity. */
export function toRaceResult(
  activity: Activity,
  detection: RaceDetection,
  detectedAt: string,
): RaceResult {
  return {
    activityId: activity.id,
    date: toDateKey(activity.startDateLocal ?? activity.startDate),
    startDate: activity.startDate,
    name: activity.name,
    source: activity.source,
    sportType: activity.sportType,
    distance: activity.distance,
    movingTime: activity.movingTime,
    elapsedTime: activity.elapsedTime,
    vdot: detection.vdot,
    score: detection.score,
    isRace: detection.isRace,
    reasons: detection.reasons,
    detectedAt,
  };
}

/**
 * Score every run in `activities` and return the records worth persisting:
 * races, near-misses (`score >= RACE_CANDIDATE_SCORE`) and anything the user
 * has overridden. Each run's own list is its rolling-best history.
 */
export function detectRaceResults(
  activities: Activity[],
  context: Omit<RaceContext, 'history'> & { overriddenIds?: Iterable<string> },
  detectedAt: string,
): RaceResult[] {
  const overridden = new Set(context.overriddenIds ?? []);
  const out: RaceResult[] = [];
  for (const a of activities) {
    if (!RUN_TYPES.has(a.sportType)) continue;
    const d = detectRace(a, { ...context, history: activities });
    if (d.isRace || d.score >= RACE_CANDIDATE_SCORE || overridden.has(a.id)) {
      out.push(toRaceResult(a, d, detectedAt));
    }
  }
  return out.sort(
    (x, y) => x.startDate.localeCompare(y.startDate) || x.activityId.localeCompare(y.activityId),
  );
}

/**
 * Apply user overrides to scorer results. An override always wins; results
 * without an override keep the scorer's verdict. Overrides for activities with
 * no stored result are ignored here (there is nothing to show) but stay stored.
 */
export function resolveRaceResults(
  results: RaceResult[],
  overrides: RaceOverride[],
): ResolvedRaceResult[] {
  const byId = new Map(overrides.map((o) => [o.activityId, o.verdict]));
  return results.map((r) => {
    const override = byId.get(r.activityId);
    return {
      ...r,
      isRace: override ? override === 'confirmed' : r.isRace,
      detectedIsRace: r.isRace,
      decidedBy: override ? 'user' : 'scorer',
      ...(override ? { override } : {}),
    };
  });
}

/** The profile's current VDOT anchor, derived from threshold speed when only that is set. */
export function currentAnchorVdot(profile: AthleteProfile): number {
  if (profile.vdot) return profile.vdot;
  if (profile.thresholdSpeedMps) return vo2FromVelocity(profile.thresholdSpeedMps * 60) / 0.88;
  return 0;
}

export interface AnchorRecalibration {
  activityId: string;
  date: string;
  /** The anchor VDOT before recalibration (0 when there was none). */
  fromVdot: number;
  vdot: number;
  thresholdSpeedMps: number;
}

/**
 * Recalibrate the VDOT/threshold anchors from races. The best confirmed race
 * (`isRace` after overrides, trusted pace, so `vdot > 0`) dated within
 * {@link RACE_RECALIBRATION_WINDOW_DAYS} of `asOfDate` replaces the anchor only
 * when its VDOT (1 decimal) BEATS the current anchor: a race is the most
 * reliable fitness test there is, but an old or slower race must not drag the
 * anchor down. Returns `null` when nothing changes.
 */
export function recalibrateAnchorsFromRaces(
  profile: AthleteProfile,
  races: Array<Pick<RaceResult, 'activityId' | 'date' | 'vdot' | 'isRace'>>,
  asOfDate: string,
): AnchorRecalibration | null {
  const from = addDays(toDateKey(asOfDate), -RACE_RECALIBRATION_WINDOW_DAYS);
  let best: (typeof races)[number] | undefined;
  for (const r of races) {
    if (!r.isRace || r.vdot <= 0) continue;
    if (r.date < from || daysBetween(r.date, asOfDate) < 0) continue;
    if (!best || r.vdot > best.vdot) best = r;
  }
  if (!best) return null;
  const current = round(currentAnchorVdot(profile), 1);
  const vdot = round(best.vdot, 1);
  if (vdot <= current) return null;
  return {
    activityId: best.activityId,
    date: best.date,
    fromVdot: current,
    vdot,
    thresholdSpeedMps: round(thresholdSpeedFromVdot(vdot), 3),
  };
}
