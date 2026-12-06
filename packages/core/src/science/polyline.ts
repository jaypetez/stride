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

/**
 * A deterministic demo route (RACE-006): a ~10 km rolling loop near Nairobi
 * (the demo run's timezone) so demo mode can show a map without Strava data.
 * Kept off `demoActivity()` so the demo's loads and science goldens don't move.
 */
export function demoRoutePolyline(): string {
  const points: LatLng[] = [];
  const steps = 120;
  const [cLat, cLng] = [-1.2345, 36.8355];
  for (let i = 0; i <= steps; i++) {
    const t = (i / steps) * 2 * Math.PI;
    // A lopsided loop with a wiggle, so it doesn't read as a perfect circle.
    const r = 0.011 + 0.0025 * Math.sin(3 * t) + 0.001 * Math.cos(7 * t);
    points.push([round(cLat + r * Math.sin(t), 5), round(cLng + 1.25 * r * Math.cos(t), 5)]);
  }
  return encodePolyline(points);
}
