import { describe, expect, it } from 'vitest';
import {
  gpsDistanceM,
  type LatLng,
  ROUTE_TRIM_DEFAULT_M,
  ROUTE_TRIM_OPTIONS,
  ROUTE_TRIM_SETTING_LABEL,
  routeFromPolyline,
  routeTrimSetting,
  trimmedRoute,
  trimRoute,
} from '../src/science/polyline';

/** A straight line due north from the equator, one point every `stepM` metres. */
function northLine(count: number, stepM: number): LatLng[] {
  const degPerM = 180 / (Math.PI * 6_371_008.8);
  return Array.from({ length: count }, (_, i) => [Math.round(i * stepM * degPerM * 1e5) / 1e5, 0]);
}

function lengthM(points: readonly LatLng[]): number {
  let d = 0;
  for (let i = 1; i < points.length; i++) d += gpsDistanceM(points[i - 1], points[i]);
  return d;
}

describe('trimRoute (MAP-003)', () => {
  const line = northLine(31, 100); // ~3 km

  it('Off returns the points unchanged (a copy)', () => {
    const out = trimRoute(line, 0);
    expect(out).toEqual(line);
    expect(out).not.toBe(line);
    expect(trimRoute(line, -5)).toEqual(line);
    expect(trimRoute(line, Number.NaN)).toEqual(line);
  });

  it('removes the first and last N metres along the line', () => {
    const out = trimRoute(line, 500);
    const start = out[0];
    const finish = out[out.length - 1];
    // The new ends sit 500 m from the old ones, within a 5-decimal rounding (~1.1 m).
    expect(Math.abs(gpsDistanceM(line[0], start) - 500)).toBeLessThan(1.2);
    expect(Math.abs(gpsDistanceM(line[line.length - 1], finish) - 500)).toBeLessThan(1.2);
    expect(Math.abs(lengthM(out) - (lengthM(line) - 1000))).toBeLessThan(2.4);
    // Every kept interior point is an original point, in order.
    for (const p of out.slice(1, -1)) expect(line).toContainEqual(p);
  });

  it('measures along the line, not as the crow flies (an out-and-back)', () => {
    const out = [...northLine(11, 100), ...northLine(10, 100).reverse()];
    // ~1 km out and ~1 km back: start and finish are the same place.
    const trimmed = trimRoute(out, 200);
    expect(Math.abs(lengthM(trimmed) - (lengthM(out) - 400))).toBeLessThan(2.4);
    expect(trimmed.length).toBeGreaterThan(10);
  });

  it('cuts mid-segment by interpolation, rounded to 5 decimals', () => {
    const two: LatLng[] = [
      [0, 0],
      [0, 0.01],
    ]; // ~1113 m east
    const out = trimRoute(two, 200);
    expect(out).toHaveLength(2);
    for (const p of out) {
      expect(p[0]).toBe(0);
      expect(Number(p[1].toFixed(5))).toBe(p[1]);
    }
    expect(out[0][1]).toBeCloseTo(0.0018, 4);
    expect(out[1][1]).toBeCloseTo(0.0082, 4);
  });

  it('a route no longer than twice the trim leaves nothing (no map)', () => {
    const short = northLine(10, 100); // 900 m
    expect(trimRoute(short, 500)).toEqual([]);
    expect(trimRoute(northLine(11, 100), 500)).toEqual([]); // exactly 1000 m
    expect(trimRoute([[1, 1]], 200)).toEqual([]);
    expect(trimRoute([], 200)).toEqual([]);
  });

  it('skips zero-length segments (repeated fixes)', () => {
    const pts: LatLng[] = [[0, 0], [0, 0], ...northLine(20, 100).slice(1), [0.01709, 0]];
    const out = trimRoute(pts, 200);
    expect(out.length).toBeGreaterThan(2);
    expect(out.every(([lat, lng]) => Number.isFinite(lat) && Number.isFinite(lng))).toBe(true);
  });
});

describe('trimmedRoute (MAP-003)', () => {
  const route = routeFromPolyline('_p~iF~ps|U_ulLnnqC_mqNvxq`@');
  if (!route) throw new Error('fixture');

  it('Off returns the same route', () => {
    expect(trimmedRoute(route, 0)).toBe(route);
  });

  it('returns fresh bounds and ends that are the trimmed points', () => {
    const out = trimmedRoute(route, 1000);
    expect(out).not.toBeNull();
    if (!out) return;
    expect(out.start).toEqual(out.points[0]);
    expect(out.finish).toEqual(out.points[out.points.length - 1]);
    expect(out.start).not.toEqual(route.start);
    expect(out.bounds.south).toBe(out.start[0]);
  });

  it('is null when the trim eats the whole route', () => {
    const tiny = routeFromPolyline('??_@?'); // two fixes ~1.8 m apart
    expect(tiny).not.toBeNull();
    if (tiny) expect(trimmedRoute(tiny, 200)).toBeNull();
  });
});

describe('the privacy trim setting (MAP-003)', () => {
  it('offers Off, 200 m, 500 m and 1 km, defaulting to Off', () => {
    expect(ROUTE_TRIM_SETTING_LABEL).toBe('Hide start and finish');
    expect(ROUTE_TRIM_OPTIONS).toEqual([
      { metres: 0, label: 'Off' },
      { metres: 200, label: '200 m' },
      { metres: 500, label: '500 m' },
      { metres: 1000, label: '1 km' },
    ]);
    expect(ROUTE_TRIM_DEFAULT_M).toBe(0);
  });

  it('reads a stored value, falling back to Off', () => {
    expect(routeTrimSetting(500)).toBe(500);
    expect(routeTrimSetting('1000')).toBe(1000);
    expect(routeTrimSetting(300)).toBe(0);
    expect(routeTrimSetting('')).toBe(0);
    expect(routeTrimSetting(null)).toBe(0);
    expect(routeTrimSetting('abc')).toBe(0);
  });
});
