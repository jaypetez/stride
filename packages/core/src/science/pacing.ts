import type { HeatAdjustment, PmcPoint, TrainingPlan, Units } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from './dates';
import { heatAdjustmentPct, heatConditionsError } from './heat';
import { buildPmcSeries } from './pmc';
import { clamp, gradeAdjustFactor } from './util';

/**
 * Race-day pacing plan (RACE-015).
 *
 * Turns a target finish time into per-km and per-mile target splits:
 *
 * - **Even** keeps the same effort the whole way. On a flat course that is the
 *   same pace every km.
 * - **Negative** starts a little slower and finishes a little faster. The pace
 *   factor runs linearly from `1 + spread/2` at the start to `1 - spread/2` at
 *   the finish ({@link NEGATIVE_SPLIT_SPREAD}), so every km is quicker than the
 *   last on a flat course and the second half beats the first.
 * - **Course profile** (optional): distance/elevation points, from a GPX file or
 *   typed in. The course is cut into {@link PACING_GRADE_STEP_M} steps; each step's
 *   grade (clamped to ±{@link PACING_MAX_GRADE}) costs `gradeAdjustFactor(grade)`
 *   (Minetti, the same factor GAP uses), so equal effort means uphill steps take
 *   longer and downhill steps less. The clamp keeps the factor monotonic in the
 *   grade (Minetti's cost turns back up below about -18%).
 * - **Heat** (optional, RACE-022): temperature + dew point slow the whole target
 *   by the heat percent. Above the top band there are no splits:
 *   `notRecommended` (run by effort).
 *
 * The time density along the course is `pace factor x grade cost`, scaled so it
 * integrates to the (heat-adjusted) target. Splits are cut from that one curve,
 * and whole seconds come from rounding the CUMULATIVE time at each split, so the
 * km splits and the mile splits each sum to the target exactly.
 */

export type PacingStrategy = 'even' | 'negative';
export const PACING_STRATEGIES: readonly PacingStrategy[] = ['even', 'negative'];

/** Negative split: the first km's pace factor minus the last km's (3%: +1.5% .. -1.5%). */
export const NEGATIVE_SPLIT_SPREAD = 0.03;
/** Course grades are measured over steps of this many metres (smooths GPS noise). */
export const PACING_GRADE_STEP_M = 100;
/** Grades beyond ±15% are clamped; keeps the Minetti factor monotonic. */
export const PACING_MAX_GRADE = 0.15;
/** Accepted race distances, m. */
export const PACING_MIN_DISTANCE_M = 800;
export const PACING_MAX_DISTANCE_M = 100_000;
/** Accepted average target pace, s/km (2:00 .. 20:00 per km). */
export const PACING_MIN_PACE_SEC_PER_KM = 120;
export const PACING_MAX_PACE_SEC_PER_KM = 1200;
/** Accepted elevations, m. */
export const PACING_MIN_ELEVATION_M = -500;
export const PACING_MAX_ELEVATION_M = 9000;
/** Most profile points accepted (a 1 Hz marathon GPX is ~15k points). */
export const PACING_MAX_PROFILE_POINTS = 50_000;
/** One statute mile, m. */
export const METERS_PER_MILE = 1609.344;

/** A race's length in the runner's units, one decimal: "12.0 km", "7.5 mi". */
export function raceLengthText(distanceM: number, units: Units): string {
  return units === 'imperial'
    ? `${(distanceM / METERS_PER_MILE).toFixed(1)} mi`
    : `${(distanceM / 1000).toFixed(1)} km`;
}

/** Race-day TSB window (form) for a well-timed taper: +5 .. +25. */
export const TAPER_TSB_MIN = 5;
export const TAPER_TSB_MAX = 25;

/** A point on the course: distance from the start and elevation, both m. */
export interface ElevationPoint {
  distanceM: number;
  elevationM: number;
}

export interface PacingInput {
  /** Race distance, m. */
  distanceM: number;
  /** Target finish time before any heat adjustment, s. */
  targetSec: number;
  /** Default `even`. */
  strategy?: PacingStrategy;
  /** Course elevation profile; its span is stretched to `distanceM`. */
  profile?: ElevationPoint[];
  /** Race-day temperature and dew point, °C (both or neither). */
  tempC?: number;
  dewPointC?: number;
}

export interface PacingSplit {
  /** 1-based split number. */
  index: number;
  startM: number;
  endM: number;
  /** Split length, m (the last split may be partial). */
  distanceM: number;
  /** Whole seconds; the splits of a table sum to the plan's `targetSec`. */
  timeSec: number;
  /** Whole seconds at the end of this split. */
  cumulativeSec: number;
  /** Target pace over this split, whole s/km and s/mile. */
  paceSecPerKm: number;
  paceSecPerMile: number;
  /** Net grade over the split, % (1 dp); 0 without a profile. */
  gradePct: number;
  /** Climb and descent over the split, m (1 dp). */
  gainM: number;
  lossM: number;
}

export interface PacingPlan {
  distanceM: number;
  strategy: PacingStrategy;
  /** The requested target, s. */
  baseTargetSec: number;
  /** The target the splits sum to: `round(base * (1 + heat.pct / 100))`, or the base. */
  targetSec: number;
  avgPaceSecPerKm: number;
  avgPaceSecPerMile: number;
  /** The heat adjustment, when conditions were given. */
  heat: HeatAdjustment | null;
  /** Too hot to race hard: no splits, run by effort. */
  notRecommended: boolean;
  hasProfile: boolean;
  /** Whole-course climb and descent, m (1 dp). */
  totalGainM: number;
  totalLossM: number;
  /** Cumulative time at halfway (whole s) and the rest. */
  firstHalfSec: number;
  secondHalfSec: number;
  km: PacingSplit[];
  mile: PacingSplit[];
}

const r1 = (x: number): number => Number(x.toFixed(1));

/**
 * Why `input` can't be paced, or `null` when it can. Surfaces show the message
 * as-is.
 */
export function pacingInputError(input: PacingInput): string | null {
  const { distanceM, targetSec } = input;
  if (
    !Number.isFinite(distanceM) ||
    distanceM < PACING_MIN_DISTANCE_M ||
    distanceM > PACING_MAX_DISTANCE_M
  ) {
    return `Race distance must be between ${PACING_MIN_DISTANCE_M} m and ${PACING_MAX_DISTANCE_M / 1000} km.`;
  }
  if (!Number.isFinite(targetSec) || targetSec <= 0) {
    return 'Target time must be a positive number of seconds.';
  }
  const pace = targetSec / (distanceM / 1000);
  if (pace < PACING_MIN_PACE_SEC_PER_KM || pace > PACING_MAX_PACE_SEC_PER_KM) {
    return 'Target time gives a pace outside 2:00-20:00 per km.';
  }
  if (input.strategy !== undefined && !PACING_STRATEGIES.includes(input.strategy)) {
    return `Strategy must be one of: ${PACING_STRATEGIES.join(', ')}.`;
  }
  if ((input.tempC === undefined) !== (input.dewPointC === undefined)) {
    return 'Temperature and dew point must be given together.';
  }
  if (input.tempC !== undefined && input.dewPointC !== undefined) {
    const heat = heatConditionsError(input.tempC, input.dewPointC);
    if (heat) return heat;
  }
  if (input.profile !== undefined) return profileError(input.profile);
  return null;
}

/** Why a course profile is unusable, or `null`. */
export function profileError(profile: ElevationPoint[]): string | null {
  if (profile.length < 2) return 'A course profile needs at least 2 points.';
  if (profile.length > PACING_MAX_PROFILE_POINTS) {
    return `A course profile can have at most ${PACING_MAX_PROFILE_POINTS} points.`;
  }
  for (let i = 0; i < profile.length; i++) {
    const { distanceM, elevationM } = profile[i];
    if (!Number.isFinite(distanceM) || distanceM < 0) {
      return 'Course profile distances must be non-negative numbers.';
    }
    if (
      !Number.isFinite(elevationM) ||
      elevationM < PACING_MIN_ELEVATION_M ||
      elevationM > PACING_MAX_ELEVATION_M
    ) {
      return `Course profile elevations must be between ${PACING_MIN_ELEVATION_M} and ${PACING_MAX_ELEVATION_M} m.`;
    }
    if (i > 0 && distanceM < profile[i - 1].distanceM) {
      return 'Course profile distances must not decrease.';
    }
  }
  if (profile[profile.length - 1].distanceM - profile[0].distanceM <= 0) {
    return 'A course profile must cover some distance.';
  }
  return null;
}

/** Elevation at race distance `x`, interpolated on the profile stretched to `raceM`. */
function elevationAt(profile: ElevationPoint[], raceM: number): (x: number) => number {
  const first = profile[0].distanceM;
  const span = profile[profile.length - 1].distanceM - first;
  let j = 0;
  // Callers ask for ascending x, so the cursor only moves forward.
  return (x: number) => {
    const d = first + (x / raceM) * span;
    while (j < profile.length - 2 && profile[j + 1].distanceM < d) j++;
    const a = profile[j];
    const b = profile[j + 1];
    const run = b.distanceM - a.distanceM;
    if (run <= 0) return b.elevationM;
    const t = clamp((d - a.distanceM) / run, 0, 1);
    return a.elevationM + t * (b.elevationM - a.elevationM);
  };
}

/** Sorted, de-duplicated cut points in [0, end]. */
function cutPoints(end: number, steps: number[]): number[] {
  const set = new Set<number>([0, end, end / 2]);
  for (const step of steps) {
    for (let k = 1; k * step < end; k++) set.add(Number((k * step).toFixed(6)));
  }
  return [...set].sort((a, b) => a - b);
}

interface Piece {
  startM: number;
  endM: number;
  /** Unscaled time weight. */
  weight: number;
  elevStart: number;
  elevEnd: number;
}

function splitsOf(
  pieces: Piece[],
  times: number[],
  unitM: number,
  distanceM: number,
  targetSec: number,
): PacingSplit[] {
  const out: PacingSplit[] = [];
  let cum = 0;
  let prevCumSec = 0;
  let i = 0;
  for (let index = 1; (index - 1) * unitM < distanceM - 1e-6; index++) {
    const startM = (index - 1) * unitM;
    const endM = Math.min(index * unitM, distanceM);
    const startCum = cum;
    const elevStart = pieces[i].elevStart;
    let elevEnd = elevStart;
    let gain = 0;
    let loss = 0;
    while (i < pieces.length && pieces[i].endM <= endM + 1e-6) {
      const p = pieces[i];
      cum += times[i];
      elevEnd = p.elevEnd;
      const dz = p.elevEnd - p.elevStart;
      if (dz > 0) gain += dz;
      else loss -= dz;
      i++;
    }
    // Round the cumulative time, not each split, so the table sums exactly.
    const cumulativeSec = endM >= distanceM - 1e-6 ? targetSec : Math.round(cum);
    const len = endM - startM;
    const exact = cum - startCum;
    out.push({
      index,
      startM: Number(startM.toFixed(3)),
      endM: Number(endM.toFixed(3)),
      distanceM: Number(len.toFixed(3)),
      timeSec: cumulativeSec - prevCumSec,
      cumulativeSec,
      paceSecPerKm: Math.round((exact / len) * 1000),
      paceSecPerMile: Math.round((exact / len) * METERS_PER_MILE),
      gradePct: r1(((elevEnd - elevStart) / len) * 100),
      gainM: r1(gain),
      lossM: r1(loss),
    });
    prevCumSec = cumulativeSec;
  }
  return out;
}

/**
 * Per-km and per-mile target splits for a race.
 *
 * @throws RangeError when {@link pacingInputError} rejects the input.
 */
export function pacingPlan(input: PacingInput): PacingPlan {
  const error = pacingInputError(input);
  if (error) throw new RangeError(error);
  const { distanceM, profile } = input;
  const strategy = input.strategy ?? 'even';
  const baseTargetSec = input.targetSec;
  const heat =
    input.tempC !== undefined && input.dewPointC !== undefined
      ? heatAdjustmentPct(input.tempC, input.dewPointC)
      : null;
  const hasProfile = profile !== undefined;

  const plan: Omit<PacingPlan, 'targetSec' | 'avgPaceSecPerKm' | 'avgPaceSecPerMile'> = {
    distanceM,
    strategy,
    baseTargetSec,
    heat,
    notRecommended: heat?.notRecommended ?? false,
    hasProfile,
    totalGainM: 0,
    totalLossM: 0,
    firstHalfSec: 0,
    secondHalfSec: 0,
    km: [],
    mile: [],
  };
  const targetSec =
    heat && heat.pct !== null
      ? Math.round(baseTargetSec * (1 + heat.pct / 100))
      : Math.round(baseTargetSec);
  const avg = {
    targetSec,
    avgPaceSecPerKm: Math.round((targetSec / distanceM) * 1000),
    avgPaceSecPerMile: Math.round((targetSec / distanceM) * METERS_PER_MILE),
  };
  if (plan.notRecommended) return { ...plan, ...avg };

  const elev = profile ? elevationAt(profile, distanceM) : () => 0;
  const cuts = cutPoints(distanceM, [PACING_GRADE_STEP_M, 1000, METERS_PER_MILE]);
  // Grade per fixed step, so a mile cut inside a step doesn't change the grade.
  const stepCount = Math.ceil(distanceM / PACING_GRADE_STEP_M - 1e-9);
  const stepCost: number[] = [];
  if (profile) {
    const stepElev = elevationAt(profile, distanceM);
    let prev = stepElev(0);
    for (let s = 0; s < stepCount; s++) {
      const a = s * PACING_GRADE_STEP_M;
      const b = Math.min((s + 1) * PACING_GRADE_STEP_M, distanceM);
      const next = stepElev(b);
      const grade = clamp((next - prev) / (b - a), -PACING_MAX_GRADE, PACING_MAX_GRADE);
      stepCost.push(gradeAdjustFactor(grade));
      prev = next;
    }
  }

  const pieces: Piece[] = [];
  let prevElev = elev(0);
  for (let k = 1; k < cuts.length; k++) {
    const a = cuts[k - 1];
    const b = cuts[k];
    const mid = (a + b) / 2;
    const step = Math.min(stepCount - 1, Math.floor(a / PACING_GRADE_STEP_M + 1e-9));
    const pace = strategy === 'negative' ? 1 + NEGATIVE_SPLIT_SPREAD * (0.5 - mid / distanceM) : 1;
    const cost = profile ? stepCost[step] : 1;
    const elevEnd = elev(b);
    pieces.push({
      startM: a,
      endM: b,
      weight: (b - a) * pace * cost,
      elevStart: prevElev,
      elevEnd,
    });
    prevElev = elevEnd;
  }
  const totalWeight = pieces.reduce((s, p) => s + p.weight, 0);
  const times = pieces.map((p) => (p.weight / totalWeight) * targetSec);

  let gain = 0;
  let loss = 0;
  let half = 0;
  for (let i = 0; i < pieces.length; i++) {
    const dz = pieces[i].elevEnd - pieces[i].elevStart;
    if (dz > 0) gain += dz;
    else loss -= dz;
    if (pieces[i].endM <= distanceM / 2 + 1e-6) half += times[i];
  }
  const firstHalfSec = Math.round(half);

  return {
    ...plan,
    ...avg,
    totalGainM: r1(gain),
    totalLossM: r1(loss),
    firstHalfSec,
    secondHalfSec: targetSec - firstHalfSec,
    km: splitsOf(pieces, times, 1000, distanceM, targetSec),
    mile: splitsOf(pieces, times, METERS_PER_MILE, distanceM, targetSec),
  };
}

/**
 * Parse a finish time typed by the athlete: `M:SS`, `MM:SS` or `H:MM:SS`
 * (minutes and seconds below 60 after the first field). Returns whole seconds,
 * or `null` when the text is not a time.
 */
export function parseRaceTime(text: string): number | null {
  const m = /^(\d{1,3})(?::([0-5]\d))(?::([0-5]\d))?$/.exec(text.trim());
  if (!m) return null;
  const [a, b, c] = [Number(m[1]), Number(m[2]), m[3] === undefined ? undefined : Number(m[3])];
  return c === undefined ? a * 60 + b : a * 3600 + b * 60 + c;
}

// ---------------------------------------------------------------------------
// Course profiles
// ---------------------------------------------------------------------------

const EARTH_RADIUS_M = 6_371_008.8;

/** Great-circle distance between two lat/lon points (degrees), m. */
export function haversineM(lat1: number, lon1: number, lat2: number, lon2: number): number {
  const rad = Math.PI / 180;
  const dLat = (lat2 - lat1) * rad;
  const dLon = (lon2 - lon1) * rad;
  const h =
    Math.sin(dLat / 2) ** 2 + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLon / 2) ** 2;
  return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(h)));
}

const POINT_RE = /<(?:\w+:)?(?:trkpt|rtept)\b([^>]*)>([\s\S]*?)<\/(?:\w+:)?(?:trkpt|rtept)>/g;
const ATTR_RE = (name: string) => new RegExp(`\\b${name}\\s*=\\s*["']([^"']+)["']`);
const ELE_RE = /<(?:\w+:)?ele>\s*([^<\s]+)\s*<\/(?:\w+:)?ele>/;

/**
 * The elevation profile of a GPX track (or route): cumulative great-circle
 * distance and `<ele>` per point. Points without an elevation still add
 * distance. Track points only when the file has any, else route points.
 *
 * @throws RangeError when the file has fewer than 2 points with an elevation
 * or no distance.
 */
export function parseGpxProfile(xml: string): ElevationPoint[] {
  const points: Array<{ lat: number; lon: number; ele: number | null; trk: boolean }> = [];
  for (const m of xml.matchAll(POINT_RE)) {
    const lat = Number(ATTR_RE('lat').exec(m[1])?.[1]);
    const lon = Number(ATTR_RE('lon').exec(m[1])?.[1]);
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) continue;
    const eleText = ELE_RE.exec(m[2])?.[1];
    const ele = eleText === undefined ? null : Number(eleText);
    points.push({
      lat,
      lon,
      ele: ele !== null && Number.isFinite(ele) ? ele : null,
      trk: /^<(?:\w+:)?trkpt/.test(m[0]),
    });
  }
  const useTrk = points.some((p) => p.trk);
  const course = points.filter((p) => p.trk === useTrk);
  const out: ElevationPoint[] = [];
  let dist = 0;
  for (let i = 0; i < course.length; i++) {
    const p = course[i];
    if (i > 0) dist += haversineM(course[i - 1].lat, course[i - 1].lon, p.lat, p.lon);
    if (p.ele !== null) out.push({ distanceM: dist, elevationM: p.ele });
  }
  if (out.length < 2) throw new RangeError('The GPX file needs at least 2 points with elevation.');
  if (out[out.length - 1].distanceM - out[0].distanceM <= 0) {
    throw new RangeError('The GPX track covers no distance.');
  }
  return out;
}

/**
 * A profile resampled every `stepM` metres of its own distance (plus its end),
 * elevations to 2 dp. Pacing reads grades over {@link PACING_GRADE_STEP_M}
 * steps, so resampling at that step keeps what matters and makes a GPX small
 * enough to send to the API.
 */
export function resampleProfile(
  profile: ElevationPoint[],
  stepM: number = PACING_GRADE_STEP_M,
): ElevationPoint[] {
  const error = profileError(profile);
  if (error) throw new RangeError(error);
  const first = profile[0].distanceM;
  const span = profile[profile.length - 1].distanceM - first;
  const at = elevationAt(profile, span);
  const out: ElevationPoint[] = [];
  for (let x = 0; x < span - 1e-6; x += stepM) {
    out.push({ distanceM: Number(x.toFixed(2)), elevationM: Number(at(x).toFixed(2)) });
  }
  out.push({ distanceM: Number(span.toFixed(2)), elevationM: Number(at(span).toFixed(2)) });
  return out;
}

// ---------------------------------------------------------------------------
// Race-day readiness (taper check)
// ---------------------------------------------------------------------------

export type RaceDayVerdict = 'in-window' | 'too-fatigued' | 'too-fresh' | 'unknown';

export interface RaceDayReadiness {
  /** Race day (YYYY-MM-DD), when the plan has one. */
  raceDate: string | null;
  /** The last day of the PMC the projection starts from. */
  asOfDate: string | null;
  daysToRace: number | null;
  /** Projected form on race morning (yesterday's CTL - ATL), 1 dp. */
  projectedTsb: number | null;
  projectedCtl: number | null;
  projectedAtl: number | null;
  window: { min: number; max: number };
  verdict: RaceDayVerdict;
  inWindow: boolean;
  message: string;
}

function dayTss(day: TrainingPlan['weeks'][number]['days'][number]): number {
  return day.sessions.reduce((s, x) => s + (x.targetTss ?? 0), 0);
}

/**
 * Projected race-morning TSB: the athlete's PMC (last point = today) carried
 * forward through the plan's remaining days (`targetTss` per day, 0 for days
 * without a session), then checked against the {@link TAPER_TSB_MIN}..{@link TAPER_TSB_MAX}
 * window. Race day is `plan.goal.date`, else the plan's end for a race plan;
 * build plans have no race.
 */
export function raceDayReadiness(plan: TrainingPlan, pmc: PmcPoint[]): RaceDayReadiness {
  const window = { min: TAPER_TSB_MIN, max: TAPER_TSB_MAX };
  const unknown = (message: string, raceDate: string | null = null): RaceDayReadiness => ({
    raceDate,
    asOfDate: pmc.length ? pmc[pmc.length - 1].date : null,
    daysToRace: null,
    projectedTsb: null,
    projectedCtl: null,
    projectedAtl: null,
    window,
    verdict: 'unknown',
    inWindow: false,
    message,
  });
  const raceIso = plan.kind === 'build' ? undefined : (plan.goal.date ?? plan.endDate);
  if (!raceIso) return unknown('This plan has no race day to taper for.');
  const raceDate = toDateKey(raceIso);
  if (pmc.length === 0) {
    return unknown('No training history yet, so race-day form cannot be projected.', raceDate);
  }
  const last = pmc[pmc.length - 1];
  const daysToRace = daysBetween(last.date, raceDate);
  if (!(daysToRace >= 0)) return unknown('The race day has already passed.', raceDate);

  const tssByDate = new Map<string, number>();
  for (const week of plan.weeks) {
    for (const day of week.days) {
      const date = toDateKey(
        day.date ?? addDays(plan.startDate, (week.weekNumber - 1) * 7 + (day.day - 1)),
      );
      tssByDate.set(date, (tssByDate.get(date) ?? 0) + dayTss(day));
    }
  }
  const first = addDays(last.date, 1);
  const dailies = [];
  for (let d = first; d <= raceDate; d = addDays(d, 1)) {
    dailies.push({
      date: d,
      tss: d === raceDate ? 0 : (tssByDate.get(d) ?? 0),
      durationSec: 0,
      distanceM: 0,
      method: 'none' as const,
      activityIds: [] as string[],
    });
  }
  const series = buildPmcSeries(dailies, { seedCtl: last.ctl, seedAtl: last.atl });
  // On race day itself today's point already is the form the runner starts with
  // (its TSB comes from yesterday's CTL and ATL), whatever was run today (#1155).
  const raceDay = series.length > 0 ? series[series.length - 1] : last;
  const beforeRace = series.length > 1 ? series[series.length - 2] : last;
  const prev = daysToRace === 0 ? (pmc[pmc.length - 2] ?? last) : beforeRace;
  const projectedTsb = r1(raceDay.tsb);
  const verdict: Exclude<RaceDayVerdict, 'unknown'> =
    projectedTsb < TAPER_TSB_MIN
      ? 'too-fatigued'
      : projectedTsb > TAPER_TSB_MAX
        ? 'too-fresh'
        : 'in-window';
  const today = `Your form today, ${projectedTsb}, is`;
  // On race morning no advice about the taper helps any more.
  const morning = {
    'too-fatigued': `${today} below +${TAPER_TSB_MIN}: you may still be a little tired.`,
    'too-fresh': `${today} above +${TAPER_TSB_MAX}: you are very well rested.`,
    'in-window': `${today} inside the +${TAPER_TSB_MIN} to +${TAPER_TSB_MAX} taper window.`,
  };
  const projected =
    verdict === 'in-window'
      ? `Projected race-day form ${projectedTsb} is inside the +${TAPER_TSB_MIN} to +${TAPER_TSB_MAX} taper window.`
      : verdict === 'too-fatigued'
        ? `Projected race-day form ${projectedTsb} is below +${TAPER_TSB_MIN}: you may still be tired on race day. Consider a longer or deeper taper.`
        : `Projected race-day form ${projectedTsb} is above +${TAPER_TSB_MAX}: the taper may be too long and cost fitness. Consider keeping a little more volume.`;
  const message = daysToRace === 0 ? morning[verdict] : projected;
  return {
    raceDate,
    asOfDate: last.date,
    daysToRace,
    projectedTsb,
    projectedCtl: r1(prev.ctl),
    projectedAtl: r1(prev.atl),
    window,
    verdict,
    inWindow: verdict === 'in-window',
    message,
  };
}
