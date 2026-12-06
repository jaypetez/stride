import { describe, expect, it } from 'vitest';
import {
  decodePolyline,
  demoRoutePolyline,
  encodePolyline,
  type LatLng,
  projectRoute,
  routeBounds,
  routeFromPolyline,
} from '../src/science/polyline';

// Google's documented example (polylinealgorithm reference page).
const GOOGLE_ENCODED = '_p~iF~ps|U_ulLnnqC_mqNvxq`@';
const GOOGLE_POINTS: LatLng[] = [
  [38.5, -120.2],
  [40.7, -120.95],
  [43.252, -126.453],
];

describe('decodePolyline', () => {
  it('decodes the reference fixture', () => {
    expect(decodePolyline(GOOGLE_ENCODED)).toEqual(GOOGLE_POINTS);
  });

  it('decodes a single point and an empty string', () => {
    expect(decodePolyline('??')).toEqual([[0, 0]]);
    expect(decodePolyline('')).toEqual([]);
  });

  it('handles negative/positive crossings (southern + eastern hemisphere)', () => {
    const pts: LatLng[] = [
      [-1.23456, 36.81234],
      [-1.23001, 36.82],
      [0.00001, -0.00001],
    ];
    expect(decodePolyline(encodePolyline(pts))).toEqual(pts);
  });

  it('supports precision 6 (polyline6)', () => {
    const pts: LatLng[] = [
      [51.477928, -0.001545],
      [51.478001, -0.0015],
    ];
    expect(decodePolyline(encodePolyline(pts, 6), 6)).toEqual(pts);
  });

  it('throws on malformed input', () => {
    expect(() => decodePolyline('_p~iF~ps|')).toThrow(/truncated/);
    expect(() => decodePolyline('_p~iF ~ps|U')).toThrow(/invalid character/);
  });
});

describe('encodePolyline', () => {
  it('encodes the reference fixture', () => {
    expect(encodePolyline(GOOGLE_POINTS)).toBe(GOOGLE_ENCODED);
  });
});

describe('routeBounds', () => {
  it('computes the bounding box', () => {
    expect(routeBounds(GOOGLE_POINTS)).toEqual({
      south: 38.5,
      west: -126.453,
      north: 43.252,
      east: -120.2,
    });
  });

  it('is null for no points', () => {
    expect(routeBounds([])).toBeNull();
  });
});

describe('routeFromPolyline', () => {
  it('returns points, bounds, start and finish', () => {
    const route = routeFromPolyline(GOOGLE_ENCODED);
    expect(route).toEqual({
      points: GOOGLE_POINTS,
      bounds: { south: 38.5, west: -126.453, north: 43.252, east: -120.2 },
      start: [38.5, -120.2],
      finish: [43.252, -126.453],
    });
  });

  it('is null when there is no drawable route', () => {
    expect(routeFromPolyline(undefined)).toBeNull();
    expect(routeFromPolyline(null)).toBeNull();
    expect(routeFromPolyline('')).toBeNull();
    expect(routeFromPolyline('??')).toBeNull(); // one point
    expect(routeFromPolyline('_p~iF~ps|')).toBeNull(); // malformed
    expect(
      routeFromPolyline(
        encodePolyline([
          [0, 0],
          [95, 0],
        ]),
      ),
    ).toBeNull(); // out of range
  });
});

describe('projectRoute', () => {
  it('fits the route inside the padded box, north up', () => {
    const route = routeFromPolyline(GOOGLE_ENCODED);
    if (!route) throw new Error('expected a route');
    const p = projectRoute(route, 200, 100, 10);
    for (const [x, y] of p.points) {
      expect(x).toBeGreaterThanOrEqual(10 - 1e-9);
      expect(x).toBeLessThanOrEqual(190 + 1e-9);
      expect(y).toBeGreaterThanOrEqual(10 - 1e-9);
      expect(y).toBeLessThanOrEqual(90 + 1e-9);
    }
    // The start is the southernmost point -> the bottom edge; the finish is the
    // westernmost -> the leftmost x.
    expect(p.start[1]).toBe(90);
    expect(p.finish[0]).toBe(Math.min(...p.points.map(([x]) => x)));
    expect(p.start).toEqual(p.points[0]);
    expect(p.finish).toEqual(p.points[2]);
  });

  it('centres a degenerate (single-location) route', () => {
    const p = projectRoute(
      {
        points: [
          [1, 1],
          [1, 1],
        ],
        bounds: { south: 1, west: 1, north: 1, east: 1 },
      },
      100,
      50,
    );
    expect(p.points).toEqual([
      [50, 25],
      [50, 25],
    ]);
  });
});

describe('demoRoutePolyline', () => {
  it('is deterministic and decodes to a closed ~10 km loop', () => {
    const encoded = demoRoutePolyline();
    expect(demoRoutePolyline()).toBe(encoded);
    const route = routeFromPolyline(encoded);
    if (!route) throw new Error('expected a route');
    expect(route.points).toHaveLength(121);
    expect(route.start).toEqual(route.finish);
    // Rough length via an equirectangular approximation.
    let km = 0;
    for (let i = 1; i < route.points.length; i++) {
      const [a, b] = [route.points[i - 1], route.points[i]];
      const dx = (b[1] - a[1]) * Math.cos((a[0] * Math.PI) / 180) * 111.32;
      const dy = (b[0] - a[0]) * 110.57;
      km += Math.hypot(dx, dy);
    }
    expect(km).toBeGreaterThan(7);
    expect(km).toBeLessThan(13);
  });
});
