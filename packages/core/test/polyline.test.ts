import { describe, expect, it } from 'vitest';
import {
  cleanGpsFixes,
  decodePolyline,
  demoRoutePolyline,
  EARTH_RADIUS_M,
  encodePolyline,
  type LatLng,
  projectRoute,
  routeBounds,
  routeFromPoints,
  routeFromPolyline,
  simplifyRoute,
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

// ---------------------------------------------------------------------------
// MAP-001: simplifyRoute / routeFromPoints
// ---------------------------------------------------------------------------

function mulberry32(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** A seeded 1 Hz random-walk run: ~3 m steps with a drifting heading. */
function randomWalk(seed: number, n: number, start: LatLng = [47.6, -122.3]): LatLng[] {
  const rnd = mulberry32(seed);
  const pts: LatLng[] = [];
  let [lat, lng] = start;
  let heading = rnd() * 2 * Math.PI;
  for (let i = 0; i < n; i++) {
    pts.push([lat, lng]);
    heading += (rnd() - 0.5) * 0.6;
    const step = 2 + rnd() * 2;
    lat += ((step * Math.cos(heading)) / EARTH_RADIUS_M) * (180 / Math.PI);
    lng +=
      ((step * Math.sin(heading)) / (EARTH_RADIUS_M * Math.cos((lat * Math.PI) / 180))) *
      (180 / Math.PI);
  }
  return pts;
}

/** Max distance (m) of every cleaned fix from the simplified line, in the same projection. */
function maxDeviationM(clean: LatLng[], simplified: LatLng[]): number {
  const meanLat = clean.reduce((a, p) => a + p[0], 0) / clean.length;
  const k = (Math.PI / 180) * EARTH_RADIUS_M;
  const kx = Math.cos((meanLat * Math.PI) / 180) * k;
  const xy = (p: LatLng): [number, number] => [p[1] * kx, p[0] * k];
  let worst = 0;
  let j = 0; // index into clean of simplified[s]
  for (let s = 0; s + 1 < simplified.length; s++) {
    let end = j + 1;
    const next = simplified[s + 1];
    while (clean[end][0] !== next[0] || clean[end][1] !== next[1]) end++;
    const [ax, ay] = xy(clean[j]);
    const [bx, by] = xy(clean[end]);
    const dx = bx - ax;
    const dy = by - ay;
    const len2 = dx * dx + dy * dy;
    for (let i = j + 1; i < end; i++) {
      const [x, y] = xy(clean[i]);
      let px = x - ax;
      let py = y - ay;
      if (len2 > 0) {
        const t = Math.min(1, Math.max(0, (px * dx + py * dy) / len2));
        px -= t * dx;
        py -= t * dy;
      }
      worst = Math.max(worst, Math.hypot(px, py));
    }
    j = end;
  }
  return worst;
}

describe('simplifyRoute', () => {
  it('keeps both ends, never exceeds maxPoints and stays within tolerance (seeded walks)', () => {
    for (let seed = 1; seed <= 25; seed++) {
      const n = 200 + Math.floor(mulberry32(seed * 7)() * 3800);
      const pts = randomWalk(seed, n);
      const clean = cleanGpsFixes(pts);
      for (const [toleranceM, maxPoints] of [
        [2, 5000],
        [5, 500],
        [10, 50],
        [5, 2],
      ] as const) {
        const out = simplifyRoute(pts, { toleranceM, maxPoints });
        expect(out.length).toBeLessThanOrEqual(maxPoints);
        expect(out.length).toBeGreaterThanOrEqual(2);
        expect(out[0]).toEqual(clean[0]);
        expect(out[out.length - 1]).toEqual(clean[clean.length - 1]);
        // Uncapped results are plain RDP: every fix within toleranceM of the line.
        if (out.length < maxPoints) {
          expect(maxDeviationM(clean, out)).toBeLessThanOrEqual(toleranceM + 1e-9);
        }
        // Precision 5: encode -> decode round-trips exactly.
        expect(decodePolyline(encodePolyline(out))).toEqual(out);
      }
    }
  });

  it('bounds an hour of 1 Hz fixes to the default 500 points', () => {
    const pts = randomWalk(42, 3600);
    const out = simplifyRoute(pts);
    expect(out.length).toBeLessThanOrEqual(500);
    expect(out.length).toBeGreaterThan(2);
  });

  it('drops a straight line to its ends and keeps a 2-point route as is', () => {
    const line: LatLng[] = Array.from({ length: 50 }, (_, i) => [10 + i * 0.0001, 20]);
    expect(simplifyRoute(line)).toEqual([line[0], [10.0049, 20]]);
    expect(
      simplifyRoute([
        [1, 2],
        [1.001, 2.001],
      ]),
    ).toEqual([
      [1, 2],
      [1.001, 2.001],
    ]);
    expect(simplifyRoute([])).toEqual([]);
  });

  it('drops null island, out-of-range and spike fixes', () => {
    const pts: LatLng[] = [
      [0, 0],
      [47.6, -122.3],
      [47.60003, -122.3],
      [91, 0],
      [47.7, -122.3], // ~11 km in 1 s
      [47.60006, -122.3],
      [Number.NaN, 1],
      [47.60009, -122.3],
    ];
    const times = [0, 0, 1, 2, 3, 4, 5, 6];
    expect(cleanGpsFixes(pts, times)).toEqual([
      [47.6, -122.3],
      [47.60003, -122.3],
      [47.60006, -122.3],
      [47.60009, -122.3],
    ]);
    // Without times the spike can't be judged and stays.
    expect(cleanGpsFixes(pts)).toHaveLength(5);
  });

  it('drops a spike at the very first fix', () => {
    const pts: LatLng[] = [
      [48, -122.3],
      [47.6, -122.3],
      [47.60003, -122.3],
      [47.60006, -122.3],
    ];
    expect(cleanGpsFixes(pts, [0, 1, 2, 3])).toEqual(pts.slice(1));
  });

  it('accepts a long signal gap at running speed', () => {
    const pts: LatLng[] = [
      [47.6, -122.3],
      [47.601, -122.3], // ~111 m in 60 s
    ];
    expect(cleanGpsFixes(pts, [0, 60])).toEqual(pts);
  });
});

describe('routeFromPoints', () => {
  it('is null with fewer than two usable fixes', () => {
    expect(routeFromPoints([])).toBeNull();
    expect(
      routeFromPoints([
        [0, 0],
        [47.6, -122.3],
      ]),
    ).toBeNull();
  });

  it('builds a bounded, storable route', () => {
    const pts = randomWalk(7, 1800);
    const route = routeFromPoints(pts, { maxPoints: 100 });
    if (!route) throw new Error('expected a route');
    expect(route.points.length).toBeLessThanOrEqual(100);
    expect(route.start).toEqual(route.points[0]);
    expect(route.finish).toEqual(route.points[route.points.length - 1]);
    expect(route.bounds).toEqual(routeBounds(route.points));
    expect(routeFromPolyline(encodePolyline(route.points))?.points).toEqual(route.points);
  });
});
