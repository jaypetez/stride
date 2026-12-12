/**
 * Split markers and pace-coloured segments along a GPS route (MAP-002).
 *
 * The input is a route's points with their cumulative distance and elapsed
 * time: exactly the stored route of MAP-030 (`Activity.route`, the
 * simplified Strava `latlng` stream with its `distance` / `time` values
 * carried over by index), as `resolveActivityRoute` returns it decoded, or
 * the equivalent FIT-derived track on Android and iOS. {@link routeTrackOf}
 * turns a resolved route into a track. Both functions
 * return plain data: positions, labels and band ids. Each platform maps a band
 * id to a colour from `assets/brand/tokens.json` (`chart.<theme>.routeBands`),
 * so the colours mean the same thing as the pace ladder.
 *
 * Ported to the shared Kotlin engine (`route/RouteTrack.kt`) and pinned by
 * `contracts/science-golden/route-splits.json`.
 */
import type { DanielsPaces } from './daniels';
import { gpsDistanceM, type LatLng, trimRoute } from './polyline';
import { formatPace } from './util';

/** A route with the cumulative distance (m) and elapsed time (s) of each point. */
export interface RouteTrack {
  points: readonly LatLng[];
  /** Cumulative distance in metres at each point (parallel to `points`). */
  distanceM: readonly number[];
  /** Elapsed seconds at each point (parallel to `points`), pauses included. */
  timeSec: readonly number[];
}

/**
 * The track of a decoded route with index-aligned `distanceM` / `timeSec`
 * (`resolveActivityRoute(activity)` for a stream route), or `null` when
 * either array is missing or does not line up with the points (a summary-line
 * route has neither: no markers, no pace colours).
 */
export function routeTrackOf(route: {
  points: readonly LatLng[];
  distanceM?: readonly number[];
  timeSec?: readonly number[];
}): RouteTrack | null {
  const { points, distanceM, timeSec } = route;
  if (!distanceM || !timeSec) return null;
  if (distanceM.length !== points.length || timeSec.length !== points.length) return null;
  return { points, distanceM, timeSec };
}

/** The unit split markers are placed at. */
export type RouteSplitUnit = 'km' | 'mi';

/** Metres in one split unit. */
export const ROUTE_UNIT_M: Readonly<Record<RouteSplitUnit, number>> = { km: 1000, mi: 1609.344 };

/** A whole-unit marker on the line. */
export interface RouteSplitMarker {
  /** 1 for the first km (or mile), 2 for the second, ... */
  n: number;
  /** What the marker shows: the number of whole units, `"1"`, `"2"`, ... */
  label: string;
  unit: RouteSplitUnit;
  /** Distance from the start of the activity, metres (1 decimal). */
  distanceM: number;
  /** Where the marker sits, interpolated between the two fixes around it (6 decimals). */
  position: LatLng;
  /** Elapsed time at the marker, seconds (1 decimal). */
  elapsedSec: number;
  /** Time for this unit (since the previous marker or the start), seconds (1 decimal). */
  splitSec: number;
}

/** Pace bands, slow to fast: slower than easy, then the five Daniels paces. */
export type RoutePaceBand = 'slow' | 'E' | 'M' | 'T' | 'I' | 'R';
export const ROUTE_PACE_BANDS: readonly RoutePaceBand[] = ['slow', 'E', 'M', 'T', 'I', 'R'];

/** The pace range a band covers, in s/km. */
export interface RoutePaceBandLimit {
  band: RoutePaceBand;
  /** Slow edge (exclusive): a pace slower than this is in a slower band; `null` for `slow`. */
  slowSecPerKm: number | null;
  /** Fast edge (inclusive): a pace this fast or faster is in a faster band; `null` for `R`. */
  fastSecPerKm: number | null;
}

/** A run of consecutive points that share a pace band. */
export interface RoutePaceSegment {
  band: RoutePaceBand;
  /** First and last point index into the (cleaned) track; neighbouring segments share their boundary point. */
  startIndex: number;
  endIndex: number;
  /** The points to draw, `startIndex..endIndex` inclusive. */
  points: LatLng[];
  /** Distance covered, metres (1 decimal). */
  distanceM: number;
  /** Moving time (pauses excluded), seconds (1 decimal). */
  movingSec: number;
  /** Average moving pace, s/km (1 decimal); `null` when the segment never moved. */
  secPerKm: number | null;
}

/** Pace is averaged over this much moving distance centred on each stretch (smooths GPS noise). */
export const ROUTE_PACE_WINDOW_M = 200;
/** Slower than this (m/s, 16:40 /km) between two fixes is standing still, not running. */
export const ROUTE_MIN_MOVING_SPEED_MPS = 1;

const toFixed = (x: number, digits: number) => Number(x.toFixed(digits));

/**
 * The usable part of a track: the first `min(lengths)` entries, dropping any
 * point with a non-finite coordinate, distance or time, with distance and time
 * made non-decreasing (a running maximum), so a GPS glitch can't run backwards.
 */
export function cleanRouteTrack(track: RouteTrack): {
  points: LatLng[];
  distanceM: number[];
  timeSec: number[];
} {
  const n = Math.min(track.points.length, track.distanceM.length, track.timeSec.length);
  const points: LatLng[] = [];
  const distanceM: number[] = [];
  const timeSec: number[] = [];
  for (let i = 0; i < n; i++) {
    const p = track.points[i];
    const d = track.distanceM[i];
    const t = track.timeSec[i];
    if (!p || !Number.isFinite(p[0]) || !Number.isFinite(p[1])) continue;
    if (!Number.isFinite(d) || !Number.isFinite(t)) continue;
    const k = points.length;
    points.push([p[0], p[1]]);
    distanceM.push(k > 0 ? Math.max(distanceM[k - 1], d) : d);
    timeSec.push(k > 0 ? Math.max(timeSec[k - 1], t) : t);
  }
  return { points, distanceM, timeSec };
}

/** First index whose value is >= x (values non-decreasing), or `values.length`. */
function lowerBound(values: readonly number[], x: number): number {
  let lo = 0;
  let hi = values.length;
  while (lo < hi) {
    const mid = (lo + hi) >>> 1;
    if (values[mid] < x) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}

/**
 * A marker at each whole km (or mile) of the track's distance, placed on the
 * line by linear interpolation between the two fixes around it, with the
 * elapsed time there and the time for that unit. A track needs at least two
 * usable points; the finish gets a marker only when it is a whole unit.
 */
export function routeSplitMarkers(track: RouteTrack, unit: RouteSplitUnit): RouteSplitMarker[] {
  const { points, distanceM: d, timeSec: t } = cleanRouteTrack(track);
  if (points.length < 2) return [];
  const unitM = ROUTE_UNIT_M[unit];
  const total = d[d.length - 1];
  const at = (x: number): { position: LatLng; time: number } => {
    const j = lowerBound(d, x);
    if (j === 0) return { position: points[0], time: t[0] };
    const f = (x - d[j - 1]) / (d[j] - d[j - 1]);
    const [aLat, aLng] = points[j - 1];
    const [bLat, bLng] = points[j];
    return {
      position: [aLat + (bLat - aLat) * f, aLng + (bLng - aLng) * f],
      time: t[j - 1] + (t[j] - t[j - 1]) * f,
    };
  };
  const markers: RouteSplitMarker[] = [];
  let prevTime = at(0).time;
  for (let n = 1; n * unitM <= total; n++) {
    const x = n * unitM;
    const { position, time } = at(x);
    markers.push({
      n,
      label: String(n),
      unit,
      distanceM: toFixed(x, 1),
      position: [toFixed(position[0], 6), toFixed(position[1], 6)],
      elapsedSec: toFixed(time, 1),
      splitSec: toFixed(time - prevTime, 1),
    });
    prevTime = time;
  }
  return markers;
}

/**
 * The pace range of each band for a set of Daniels paces, in whole s/km as
 * the pace ladder shows them (PLAN-040, `Math.round(secPerKm)`). Slower than
 * the slow end of easy is `slow`. Between two paces the boundary is their
 * midpoint (E's fast end against M, M against T, T against I, I against R), so
 * every pace lands in the nearest Daniels zone.
 */
export function routePaceBandLimits(paces: DanielsPaces): RoutePaceBandLimit[] {
  const eSlow = Math.round(paces.easy.slow.secPerKm);
  const eFast = Math.round(paces.easy.fast.secPerKm);
  const m = Math.round(paces.marathon.secPerKm);
  const tp = Math.round(paces.threshold.secPerKm);
  const i = Math.round(paces.interval.secPerKm);
  const r = Math.round(paces.repetition.secPerKm);
  const edges = [eSlow, (eFast + m) / 2, (m + tp) / 2, (tp + i) / 2, (i + r) / 2];
  // Keep the edges ordered slow to fast even if two paces ever cross.
  for (let k = 1; k < edges.length; k++) edges[k] = Math.min(edges[k], edges[k - 1]);
  return ROUTE_PACE_BANDS.map((band, k) => ({
    band,
    slowSecPerKm: k === 0 ? null : edges[k - 1],
    fastSecPerKm: k === edges.length ? null : edges[k],
  }));
}

/** The band of a pace (s/km) under {@link routePaceBandLimits}. */
export function routePaceBand(
  secPerKm: number,
  limits: readonly RoutePaceBandLimit[],
): RoutePaceBand {
  for (const l of limits) {
    if (l.fastSecPerKm === null || secPerKm > l.fastSecPerKm) return l.band;
  }
  return limits[limits.length - 1].band;
}

/**
 * The line cut into runs of points that share a pace band (Daniels E/M/T/I/R
 * for the athlete's VDOT, plus `slow`, see {@link routePaceBandLimits}).
 *
 * A stretch between two fixes is moving when time passes and it covers
 * distance at {@link ROUTE_MIN_MOVING_SPEED_MPS} or more. Each moving
 * stretch's pace is the distance-weighted median of the moving stretches'
 * paces over {@link ROUTE_PACE_WINDOW_M} of moving distance centred on it
 * (shifted to fit inside the run; the whole run when shorter), rounded to
 * 0.1 s/km. The median smooths GPS noise without inventing a band in between
 * at a change of pace (an E-to-I change does not pass through M and T). A
 * stretch that is not moving (a pause, GPS jitter while standing) takes the
 * band of the moving stretch before it (the first moving one at the start),
 * so a pause never creates a band. No moving stretch at all: no segments.
 */
export function routePaceSegments(track: RouteTrack, paces: DanielsPaces): RoutePaceSegment[] {
  const { points, distanceM: d, timeSec: t } = cleanRouteTrack(track);
  const n = points.length;
  if (n < 2) return [];

  // Per stretch: moving or not, its raw pace; cumulative moving distance and time at each point.
  const moving: boolean[] = [];
  const rawPace: number[] = [];
  const md: number[] = [0];
  const mt: number[] = [0];
  for (let s = 0; s < n - 1; s++) {
    const dd = d[s + 1] - d[s];
    const dt = t[s + 1] - t[s];
    const isMoving = dt > 0 && dd / dt >= ROUTE_MIN_MOVING_SPEED_MPS;
    moving.push(isMoving);
    rawPace.push(isMoving ? (dt / dd) * 1000 : 0);
    md.push(md[s] + (isMoving ? dd : 0));
    mt.push(mt[s] + (isMoving ? dt : 0));
  }
  const total = md[n - 1];
  if (total <= 0) return [];

  /** Distance-weighted median of the moving paces overlapping [lo, hi]. */
  const medianPace = (s: number, lo: number, hi: number): number => {
    const parts: { pace: number; w: number; s: number }[] = [];
    const add = (j: number) => {
      const w = Math.min(hi, md[j + 1]) - Math.max(lo, md[j]);
      if (moving[j] && w > 0) parts.push({ pace: rawPace[j], w, s: j });
    };
    for (let j = s; j >= 0 && md[j + 1] > lo; j--) add(j);
    for (let j = s + 1; j < n - 1 && md[j] < hi; j++) add(j);
    parts.sort((a, b) => (a.pace === b.pace ? a.s - b.s : a.pace - b.pace));
    let weight = 0;
    for (const p of parts) weight += p.w;
    let acc = 0;
    for (const p of parts) {
      acc += p.w;
      if (acc >= weight / 2) return p.pace;
    }
    return parts[parts.length - 1].pace;
  };

  const limits = routePaceBandLimits(paces);
  const width = Math.min(ROUTE_PACE_WINDOW_M, total);
  const bands: (RoutePaceBand | null)[] = [];
  for (let s = 0; s < n - 1; s++) {
    if (!moving[s]) {
      bands.push(null);
      continue;
    }
    const centre = (md[s] + md[s + 1]) / 2;
    const lo = Math.min(Math.max(centre - width / 2, 0), total - width);
    bands.push(routePaceBand(toFixed(medianPace(s, lo, lo + width), 1), limits));
  }
  let carry = bands.find((b) => b !== null) as RoutePaceBand;
  const filled = bands.map((b) => {
    if (b !== null) carry = b;
    return carry;
  });

  const segments: RoutePaceSegment[] = [];
  let start = 0;
  for (let s = 0; s < n - 1; s++) {
    if (s < n - 2 && filled[s + 1] === filled[s]) continue;
    const end = s + 1;
    const dist = md[end] - md[start];
    const sec = mt[end] - mt[start];
    segments.push({
      band: filled[s],
      startIndex: start,
      endIndex: end,
      points: points.slice(start, end + 1),
      distanceM: toFixed(d[end] - d[start], 1),
      movingSec: toFixed(sec, 1),
      secPerKm: dist > 0 ? toFixed((sec / dist) * 1000, 1) : null,
    });
    start = end;
  }
  return segments;
}

// ---------------------------------------------------------------------------
// Privacy trim on a track (MAP-012)
// ---------------------------------------------------------------------------

/**
 * The part of a track the privacy trim (MAP-003) keeps, for pace colours on a
 * trimmed map: the track is cleaned ({@link cleanRouteTrack}), its points are
 * exactly `trimRoute(points, metres)` and the distance and time of the two new
 * ends are interpolated by the same along-line fraction (1 decimal). Interior
 * points keep their own distance and time, so distances stay those of the
 * activity (they do not restart at 0).
 *
 * `metres` <= 0 (or not finite) is Off: the track as it is. `null` when the
 * trim leaves nothing to draw (fewer than two usable points, or a route no
 * longer than twice the trim). Display only.
 */
export function trimRouteTrack(track: RouteTrack, metres: number): RouteTrack | null {
  if (!(metres > 0) || !Number.isFinite(metres)) return track;
  const { points, distanceM: d, timeSec: t } = cleanRouteTrack(track);
  const kept = trimRoute(points, metres);
  if (kept.length < 2) return null;
  const n = points.length;
  const cum = new Array<number>(n);
  cum[0] = 0;
  for (let i = 1; i < n; i++) cum[i] = cum[i - 1] + gpsDistanceM(points[i - 1], points[i]);
  const total = cum[n - 1];
  const at = (x: number): [distance: number, time: number] => {
    let j = 1;
    while (j < n - 1 && cum[j] < x) j++;
    const span = cum[j] - cum[j - 1];
    const f = span > 0 ? (x - cum[j - 1]) / span : 0;
    return [
      toFixed(d[j - 1] + (d[j] - d[j - 1]) * f, 1),
      toFixed(t[j - 1] + (t[j] - t[j - 1]) * f, 1),
    ];
  };
  const lo = metres;
  const hi = total - metres;
  const [d0, t0] = at(lo);
  const [d1, t1] = at(hi);
  const distanceM = [d0];
  const timeSec = [t0];
  for (let i = 0; i < n; i++) {
    if (cum[i] > lo && cum[i] < hi) {
      distanceM.push(d[i]);
      timeSec.push(t[i]);
    }
  }
  distanceM.push(d1);
  timeSec.push(t1);
  return { points: kept, distanceM, timeSec };
}

/**
 * The split markers to show on a trimmed map: {@link routeSplitMarkers} of the
 * whole track (so numbers and split times are those of the run), keeping only
 * the markers on the part {@link trimRouteTrack} keeps (distance within its
 * first and last distance, inclusive). Off: every marker; nothing left: `[]`.
 */
export function trimmedRouteSplitMarkers(
  track: RouteTrack,
  unit: RouteSplitUnit,
  metres: number,
): RouteSplitMarker[] {
  const markers = routeSplitMarkers(track, unit);
  if (!(metres > 0) || !Number.isFinite(metres)) return markers;
  const kept = trimRouteTrack(track, metres);
  if (!kept) return [];
  const from = kept.distanceM[0];
  const to = kept.distanceM[kept.distanceM.length - 1];
  return markers.filter((m) => m.distanceM >= from && m.distanceM <= to);
}

// ---------------------------------------------------------------------------
// Map overlay (MAP-031): legend wording and the trimmed markers and colours together
// ---------------------------------------------------------------------------

/** What each pace band is called in a map legend, the same words as the pace ladder. */
export const ROUTE_PACE_BAND_LABEL: Readonly<Record<RoutePaceBand, string>> = {
  slow: 'Slower than easy',
  E: 'Easy',
  M: 'Marathon',
  T: 'Threshold',
  I: 'Interval',
  R: 'Repetition',
};

/** One row of a pace-colour legend. */
export interface RoutePaceLegendEntry {
  band: RoutePaceBand;
  label: string;
  /** The band's pace range, e.g. `"5:31–4:58/km"`, `"slower than 6:40/km"`, `"faster than 4:02/km"`. */
  range: string;
}

/**
 * The legend of the pace-coloured line, slow to fast: each band's name and
 * pace range under {@link routePaceBandLimits}, formatted by `formatPace`.
 */
export function routePaceLegend(paces: DanielsPaces): RoutePaceLegendEntry[] {
  return routePaceBandLimits(paces).map(({ band, slowSecPerKm, fastSecPerKm }) => {
    let range: string;
    if (slowSecPerKm === null) range = `slower than ${formatPace(fastSecPerKm ?? undefined)}`;
    else if (fastSecPerKm === null) range = `faster than ${formatPace(slowSecPerKm)}`;
    else range = `${formatPace(slowSecPerKm).replace('/km', '')}–${formatPace(fastSecPerKm)}`;
    return { band, label: ROUTE_PACE_BAND_LABEL[band], range };
  });
}

/** What a full-screen map draws over the line: split markers and pace-coloured segments. */
export interface RouteOverlay {
  markers: RouteSplitMarker[];
  segments: RoutePaceSegment[];
}

/**
 * The split markers and pace-coloured segments of a full-screen map with the
 * privacy trim (MAP-003) applied, composed exactly as Android's route map
 * (MAP-012) does: {@link trimmedRouteSplitMarkers} (whole-run markers on the
 * kept part) and {@link routePaceSegments} of {@link trimRouteTrack} (the
 * timed track the trim keeps, so the segments join into the trimmed line).
 * `paces: null` (no VDOT yet) gives no segments; nothing left gives neither.
 */
export function routeOverlay(
  track: RouteTrack,
  options: { unit: RouteSplitUnit; paces: DanielsPaces | null; trimM?: number },
): RouteOverlay {
  const trimM = options.trimM ?? 0;
  const markers = trimmedRouteSplitMarkers(track, options.unit, trimM);
  const kept = options.paces ? trimRouteTrack(track, trimM) : null;
  const segments = kept && options.paces ? routePaceSegments(kept, options.paces) : [];
  return { markers, segments };
}
