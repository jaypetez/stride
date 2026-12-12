/**
 * Route geometry (RACE-006): Google encoded polylines, route bounds and a
 * plain projection for the offline route drawing. Strava ships each
 * activity's route as `map.summary_polyline` (RACE-010 stores it as
 * `Activity.summaryPolyline`); the web map and the no-tiles fallback both draw
 * from the route computed here, so the UI never decodes or measures anything.
 *
 * Encoding reference:
 * https://developers.google.com/maps/documentation/utilities/polylinealgorithm
 */

/** A `[latitude, longitude]` pair in decimal degrees. */
export type LatLng = [lat: number, lng: number];

/** Axis-aligned bounds of a route, in decimal degrees. */
export interface RouteBounds {
  south: number;
  west: number;
  north: number;
  east: number;
}

/** A decoded route, ready to draw: its points, bounds and both ends. */
export interface Route {
  points: LatLng[];
  bounds: RouteBounds;
  start: LatLng;
  finish: LatLng;
}

/** Decimal places Strava and Google use for encoded polylines. */
export const POLYLINE_PRECISION = 5;

function round(n: number, places: number): number {
  const f = 10 ** places;
  return Math.round(n * f) / f;
}

/**
 * Decode a Google encoded polyline into `[lat, lng]` points. Throws on a
 * malformed string (a character outside the alphabet, or a truncated value).
 */
export function decodePolyline(encoded: string, precision = POLYLINE_PRECISION): LatLng[] {
  const factor = 10 ** precision;
  const points: LatLng[] = [];
  let index = 0;
  let lat = 0;
  let lng = 0;

  const next = (): number => {
    let result = 0;
    let shift = 0;
    let byte: number;
    do {
      if (index >= encoded.length) throw new Error('Malformed polyline: truncated value');
      byte = encoded.charCodeAt(index++) - 63;
      if (byte < 0 || byte > 63) throw new Error('Malformed polyline: invalid character');
      result += (byte & 0x1f) * 2 ** shift;
      shift += 5;
    } while (byte >= 0x20);
    // Zig-zag decode without 32-bit bitwise ops (safe for any precision).
    return result % 2 === 1 ? -(result + 1) / 2 : result / 2;
  };

  while (index < encoded.length) {
    lat += next();
    lng += next();
    points.push([round(lat / factor, precision), round(lng / factor, precision)]);
  }
  return points;
}

function encodeValue(delta: number): string {
  let v = delta < 0 ? -delta * 2 - 1 : delta * 2;
  let out = '';
  while (v >= 0x20) {
    out += String.fromCharCode((0x20 | (v % 32)) + 63);
    v = Math.floor(v / 32);
  }
  return out + String.fromCharCode(v + 63);
}

/** Encode `[lat, lng]` points as a Google encoded polyline (inverse of {@link decodePolyline}). */
export function encodePolyline(points: readonly LatLng[], precision = POLYLINE_PRECISION): string {
  const factor = 10 ** precision;
  let prevLat = 0;
  let prevLng = 0;
  let out = '';
  for (const [lat, lng] of points) {
    const iLat = Math.round(lat * factor);
    const iLng = Math.round(lng * factor);
    out += encodeValue(iLat - prevLat) + encodeValue(iLng - prevLng);
    prevLat = iLat;
    prevLng = iLng;
  }
  return out;
}

/** Bounds of a set of points, or `null` when there are none. */
export function routeBounds(points: readonly LatLng[]): RouteBounds | null {
  if (points.length === 0) return null;
  let south = Number.POSITIVE_INFINITY;
  let west = Number.POSITIVE_INFINITY;
  let north = Number.NEGATIVE_INFINITY;
  let east = Number.NEGATIVE_INFINITY;
  for (const [lat, lng] of points) {
    if (lat < south) south = lat;
    if (lat > north) north = lat;
    if (lng < west) west = lng;
    if (lng > east) east = lng;
  }
  return { south, west, north, east };
}

/**
 * The drawable route of an encoded polyline, or `null` when there is nothing
 * to draw: no polyline, an empty or malformed one, or fewer than two points
 * (a treadmill run or a privacy-hidden route). "No route" means "no map".
 */
export function routeFromPolyline(encoded: string | null | undefined): Route | null {
  if (!encoded) return null;
  let points: LatLng[];
  try {
    points = decodePolyline(encoded);
  } catch {
    return null;
  }
  const valid = points.every(
    ([lat, lng]) => Math.abs(lat) <= 90 && Math.abs(lng) <= 180 && Number.isFinite(lat + lng),
  );
  if (!valid || points.length < 2) return null;
  const bounds = routeBounds(points) as RouteBounds;
  return { points, bounds, start: points[0], finish: points[points.length - 1] };
}

// ---------------------------------------------------------------------------
// GPS route simplification (MAP-001)
// ---------------------------------------------------------------------------

/** Mean Earth radius in metres (IUGG), for the local equirectangular projection. */
export const EARTH_RADIUS_M = 6_371_008.8;
/** Default simplification tolerance: points within this many metres of the line are dropped. */
export const ROUTE_TOLERANCE_M = 5;
/** Default upper bound on the points a simplified route keeps. */
export const ROUTE_MAX_POINTS = 500;
/** A jump between two GPS fixes faster than this (m/s) is a bad fix, not running. */
export const GPS_MAX_SPEED_MPS = 15;

/** Options for {@link simplifyRoute} and {@link routeFromPoints}. */
export interface SimplifyRouteOptions {
  /** Ramer–Douglas–Peucker tolerance in metres (default {@link ROUTE_TOLERANCE_M}). */
  toleranceM?: number;
  /** At most this many points are kept, ends included (default {@link ROUTE_MAX_POINTS}, minimum 2). */
  maxPoints?: number;
  /**
   * Elapsed seconds of each fix, parallel to the points (a FIT record's or Strava
   * stream's `time`). With times, a fix implying a jump faster than
   * {@link GPS_MAX_SPEED_MPS} from the last kept fix is dropped; without them
   * only out-of-range and null-island fixes are.
   */
  timesSec?: readonly (number | null)[];
}

const DEG = Math.PI / 180;

/** Local equirectangular distance in metres between two fixes. */
function fixDistanceM(a: LatLng, b: LatLng): number {
  const kx = Math.cos(((a[0] + b[0]) / 2) * DEG);
  const dx = (b[1] - a[1]) * kx * DEG * EARTH_RADIUS_M;
  const dy = (b[0] - a[0]) * DEG * EARTH_RADIUS_M;
  return Math.sqrt(dx * dx + dy * dy);
}

/** Local equirectangular distance in metres between two `[lat, lng]` fixes (good at running scale). */
export function gpsDistanceM(a: LatLng, b: LatLng): number {
  return fixDistanceM(a, b);
}

function isUsableFix(p: LatLng): boolean {
  const [lat, lng] = p;
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) return false;
  if (Math.abs(lat) > 90 || Math.abs(lng) > 180) return false;
  // Null island: a receiver with no fix reports (0, 0).
  return !(Math.abs(lat) < 1e-5 && Math.abs(lng) < 1e-5);
}

/**
 * Drop obviously bad GPS fixes and snap the rest to {@link POLYLINE_PRECISION}
 * decimals (so an encoded route round-trips exactly). Bad fixes: non-finite or
 * out of range, null island, or (with `timesSec`) a jump from the last kept fix
 * implying more than {@link GPS_MAX_SPEED_MPS}. A leading fix that is itself
 * the spike (too fast to the next fix while the next two agree) is dropped too.
 */
export function cleanGpsFixes(
  points: readonly LatLng[],
  timesSec?: readonly (number | null)[],
): LatLng[] {
  return cleanFixes(points, timesSec).map((f) => f.p);
}

/** A cleaned fix: its snapped point, its time (if any) and its index in the input. */
interface CleanFix {
  p: LatLng;
  t: number | null;
  i: number;
}

function cleanFixes(points: readonly LatLng[], timesSec?: readonly (number | null)[]): CleanFix[] {
  const fixes: CleanFix[] = [];
  for (let i = 0; i < points.length; i++) {
    const p = points[i];
    if (!p || !isUsableFix(p)) continue;
    const t = timesSec?.[i];
    fixes.push({
      p: [round(p[0], POLYLINE_PRECISION), round(p[1], POLYLINE_PRECISION)],
      t: typeof t === 'number' && Number.isFinite(t) ? t : null,
      i,
    });
  }
  const tooFast = (a: CleanFix, b: CleanFix) => {
    if (a.t === null || b.t === null) return false;
    const dt = b.t - a.t;
    const d = fixDistanceM(a.p, b.p);
    return dt > 0 ? d / dt > GPS_MAX_SPEED_MPS : d > GPS_MAX_SPEED_MPS;
  };
  let start = 0;
  while (
    start + 2 < fixes.length &&
    tooFast(fixes[start], fixes[start + 1]) &&
    !tooFast(fixes[start + 1], fixes[start + 2])
  ) {
    start++;
  }
  const kept: CleanFix[] = [];
  let last: CleanFix | null = null;
  for (let i = start; i < fixes.length; i++) {
    const f = fixes[i];
    if (last && tooFast(last, f)) continue;
    kept.push(f);
    last = f;
  }
  return kept;
}

/**
 * Ramer–Douglas–Peucker significance of every point: the distance at which the
 * recursion picks it, capped by its parent's so a point never outranks the
 * split that exposed it. Thresholding at `tol` reproduces plain RDP at `tol`;
 * the ends are `Infinity`. `order` is the pick order (parents before children).
 */
function rdpSignificance(xs: Float64Array, ys: Float64Array): { sig: number[]; order: number[] } {
  const n = xs.length;
  const sig = new Array<number>(n).fill(0);
  const order = new Array<number>(n).fill(n);
  sig[0] = Number.POSITIVE_INFINITY;
  sig[n - 1] = Number.POSITIVE_INFINITY;
  order[0] = 0;
  order[n - 1] = 1;
  let seq = 2;
  const stack: [number, number, number][] = [[0, n - 1, Number.POSITIVE_INFINITY]];
  while (stack.length > 0) {
    const [a, b, cap] = stack.pop() as [number, number, number];
    if (b - a < 2) continue;
    const ax = xs[a];
    const ay = ys[a];
    const dx = xs[b] - ax;
    const dy = ys[b] - ay;
    const len2 = dx * dx + dy * dy;
    let best = -1;
    let bestD = -1;
    for (let i = a + 1; i < b; i++) {
      let px = xs[i] - ax;
      let py = ys[i] - ay;
      if (len2 > 0) {
        const t = Math.min(1, Math.max(0, (px * dx + py * dy) / len2));
        px -= t * dx;
        py -= t * dy;
      }
      const d = Math.sqrt(px * px + py * py);
      if (d > bestD) {
        bestD = d;
        best = i;
      }
    }
    const s = Math.min(bestD, cap);
    sig[best] = s;
    order[best] = seq++;
    // Right half pushed first so the left half is picked first (stable order).
    stack.push([best, b, s]);
    stack.push([a, best, s]);
  }
  return { sig, order };
}

/**
 * Simplify a GPS route for storage and drawing (MAP-001): drop bad fixes
 * ({@link cleanGpsFixes}), then Ramer–Douglas–Peucker on an equirectangular
 * projection around the route's mean latitude with `toleranceM`, tightened
 * (the tolerance raised) until at most `maxPoints` remain. The first and last
 * kept fixes always stay. Output points are a subset of the cleaned input,
 * at {@link POLYLINE_PRECISION} decimals, in order.
 */
export function simplifyRoute(
  points: readonly LatLng[],
  options: SimplifyRouteOptions = {},
): LatLng[] {
  return simplifyRouteFixes(points, options).map((f) => f.p);
}

/**
 * The indices into `points` of the fixes {@link simplifyRoute} keeps, in order
 * (MAP-030). Use them to carry per-fix data (a Strava `distance` or `time`
 * stream) onto the simplified line without re-deriving anything.
 */
export function simplifyRouteIndices(
  points: readonly LatLng[],
  options: SimplifyRouteOptions = {},
): number[] {
  return simplifyRouteFixes(points, options).map((f) => f.i);
}

function simplifyRouteFixes(points: readonly LatLng[], options: SimplifyRouteOptions): CleanFix[] {
  const toleranceM = Math.max(0, options.toleranceM ?? ROUTE_TOLERANCE_M);
  const maxPoints = Math.max(2, Math.floor(options.maxPoints ?? ROUTE_MAX_POINTS));
  const fixes = cleanFixes(points, options.timesSec);
  const n = fixes.length;
  if (n <= 2) return fixes;

  let meanLat = 0;
  for (const f of fixes) meanLat += f.p[0];
  meanLat /= n;
  const kx = Math.cos(meanLat * DEG) * DEG * EARTH_RADIUS_M;
  const ky = DEG * EARTH_RADIUS_M;
  const xs = new Float64Array(n);
  const ys = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    xs[i] = fixes[i].p[1] * kx;
    ys[i] = fixes[i].p[0] * ky;
  }

  const { sig, order } = rdpSignificance(xs, ys);
  let keep: number[] = [];
  for (let i = 0; i < n; i++) if (sig[i] > toleranceM) keep.push(i);
  if (keep.length > maxPoints) {
    keep.sort((i, j) => (sig[j] === sig[i] ? order[i] - order[j] : sig[j] > sig[i] ? 1 : -1));
    keep = keep.slice(0, maxPoints).sort((i, j) => i - j);
  }
  return keep.map((i) => fixes[i]);
}

/**
 * The drawable, storable route of raw GPS fixes (a FIT file's records or a
 * Strava `latlng` stream): {@link simplifyRoute}, then `null` when fewer than
 * two points survive. Encode `route.points` with {@link encodePolyline} to
 * store one line per run.
 */
export function routeFromPoints(
  points: readonly LatLng[],
  options: SimplifyRouteOptions = {},
): Route | null {
  const simplified = simplifyRoute(points, options);
  if (simplified.length < 2) return null;
  const bounds = routeBounds(simplified) as RouteBounds;
  return {
    points: simplified,
    bounds,
    start: simplified[0],
    finish: simplified[simplified.length - 1],
  };
}

/** A route projected into a `width` x `height` box: SVG-ready `[x, y]` points. */
export interface ProjectedRoute {
  points: [x: number, y: number][];
  start: [x: number, y: number];
  finish: [x: number, y: number];
}

/**
 * Project a route into a box for the offline (no-tiles) drawing. Equirectangular
 * with the longitude scaled by cos(mid-latitude), so a route keeps its shape at
 * running scale; the route is centred and fitted inside `padding`. North is up.
 */
export function projectRoute(
  route: Pick<Route, 'points' | 'bounds'>,
  width: number,
  height: number,
  padding = 0,
): ProjectedRoute {
  const { south, west, north, east } = route.bounds;
  const kx = Math.cos((((south + north) / 2) * Math.PI) / 180);
  const spanX = (east - west) * kx;
  const spanY = north - south;
  const innerW = Math.max(width - 2 * padding, 0);
  const innerH = Math.max(height - 2 * padding, 0);
  const scale =
    spanX === 0 && spanY === 0
      ? 0
      : Math.min(
          spanX > 0 ? innerW / spanX : Number.POSITIVE_INFINITY,
          spanY > 0 ? innerH / spanY : Number.POSITIVE_INFINITY,
        );
  const offX = (width - spanX * scale) / 2;
  const offY = (height - spanY * scale) / 2;
  const points = route.points.map(([lat, lng]): [number, number] => [
    round(offX + (lng - west) * kx * scale, 2),
    round(offY + (north - lat) * scale, 2),
  ]);
  return { points, start: points[0], finish: points[points.length - 1] };
}

// ---------------------------------------------------------------------------
// Privacy trim (MAP-003)
// ---------------------------------------------------------------------------

/** One choice of the "Hide start and finish" setting: metres trimmed from each end, and its label. */
export interface RouteTrimOption {
  metres: number;
  label: string;
}

/** The setting's title, the same on web, Android and iOS. */
export const ROUTE_TRIM_SETTING_LABEL = 'Hide start and finish';

/**
 * The choices of the privacy trim setting, in order, with the wording every app
 * shows. The default is Off ({@link ROUTE_TRIM_DEFAULT_M}) while route data
 * never leaves the device.
 */
export const ROUTE_TRIM_OPTIONS: readonly RouteTrimOption[] = [
  { metres: 0, label: 'Off' },
  { metres: 200, label: '200 m' },
  { metres: 500, label: '500 m' },
  { metres: 1000, label: '1 km' },
];

/** The default privacy trim: Off. */
export const ROUTE_TRIM_DEFAULT_M = 0;

/** The setting's value for a stored number: one of {@link ROUTE_TRIM_OPTIONS}, else Off. */
export function routeTrimSetting(value: unknown): number {
  const n = typeof value === 'string' && value.trim() !== '' ? Number(value) : value;
  return ROUTE_TRIM_OPTIONS.some((o) => o.metres === n) ? (n as number) : ROUTE_TRIM_DEFAULT_M;
}

function lerpFix(a: LatLng, b: LatLng, f: number): LatLng {
  return [
    round(a[0] + (b[0] - a[0]) * f, POLYLINE_PRECISION),
    round(a[1] + (b[1] - a[1]) * f, POLYLINE_PRECISION),
  ];
}

/**
 * Hide the start and finish of a route (MAP-003): remove everything within
 * `metres` of either end, measured along the line ({@link gpsDistanceM}
 * between consecutive points). The new ends are interpolated on the line at
 * exactly `metres` from each end, at {@link POLYLINE_PRECISION} decimals, so
 * the start and finish markers sit on the trimmed ends.
 *
 * `metres` <= 0 (or not finite) is Off and returns the points unchanged. A
 * route no longer than twice the trim, or with fewer than two points, has
 * nothing left to show: `[]` (no map). Display only: stored routes and
 * distance totals never change.
 */
export function trimRoute(points: readonly LatLng[], metres: number): LatLng[] {
  if (!(metres > 0) || !Number.isFinite(metres)) return points.slice();
  const n = points.length;
  if (n < 2) return [];
  const cum = new Array<number>(n);
  cum[0] = 0;
  for (let i = 1; i < n; i++) cum[i] = cum[i - 1] + gpsDistanceM(points[i - 1], points[i]);
  const total = cum[n - 1];
  if (!(total > 2 * metres)) return [];

  const at = (d: number): LatLng => {
    let j = 1;
    while (j < n - 1 && cum[j] < d) j++;
    const span = cum[j] - cum[j - 1];
    return lerpFix(points[j - 1], points[j], span > 0 ? (d - cum[j - 1]) / span : 0);
  };
  const lo = metres;
  const hi = total - metres;
  const out: LatLng[] = [at(lo)];
  for (let i = 0; i < n; i++) if (cum[i] > lo && cum[i] < hi) out.push(points[i]);
  out.push(at(hi));
  return out;
}

/**
 * The route to draw with the privacy trim applied (MAP-003): {@link trimRoute}
 * on its points, with fresh bounds and ends; `null` when nothing is left (no
 * map). Off (`metres` <= 0) returns the route as it is.
 */
export function trimmedRoute(route: Route, metres: number): Route | null {
  if (!(metres > 0) || !Number.isFinite(metres)) return route;
  const points = trimRoute(route.points, metres);
  if (points.length < 2) return null;
  const bounds = routeBounds(points) as RouteBounds;
  return { points, bounds, start: points[0], finish: points[points.length - 1] };
}
