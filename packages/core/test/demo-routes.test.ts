import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import type { Activity } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  DEMO_LONG_RUN_M,
  DEMO_PARK_GATE,
  DEMO_PATHS,
  demoRoute,
  demoRoutePathIndex,
  demoRoutePoints,
  demoRoutePolyline,
  isOutdoorRun,
  withDemoRoutes,
} from '../src/demo/routes';
import { demoActivity, demoHistory } from '../src/fixtures';
import { ROUTE_MAX_POINTS, routeFromPolyline } from '../src/science/polyline';

/** Route length in metres (equirectangular, fine at park scale). */
function lengthM(points: readonly [number, number][]): number {
  let m = 0;
  for (let i = 1; i < points.length; i++) {
    const [a, b] = [points[i - 1], points[i]];
    const dx = (b[1] - a[1]) * Math.cos((a[0] * Math.PI) / 180) * 111_320;
    const dy = (b[0] - a[0]) * 111_257;
    m += Math.hypot(dx, dy);
  }
  return m;
}

/** Metres between two fixes. */
function gapM(a: [number, number], b: [number, number]): number {
  return lengthM([a, b]);
}

describe('demoRoute (MAP-004)', () => {
  it('is deterministic in (seq, distance)', () => {
    expect(demoRoute(3, 8000)).toBe(demoRoute(3, 8000));
    expect(demoRoute(3, 8000)).not.toBe(demoRoute(4, 8000));
  });

  it('measures about the run distance on every path, laps and out-and-backs alike', () => {
    for (const distanceM of [1500, 5000, 8000, 12_000, 16_000, 21_097.5, 30_000]) {
      for (let seq = 0; seq < DEMO_PATHS.length; seq++) {
        const raw = demoRoutePoints(seq, distanceM);
        // Raw fixes trace the full distance (plus a little jitter).
        expect(lengthM(raw) / distanceM).toBeGreaterThan(0.98);
        expect(lengthM(raw) / distanceM).toBeLessThan(1.25);
        const route = routeFromPolyline(demoRoute(seq, distanceM));
        if (!route) throw new Error(`no route for ${seq}/${distanceM}`);
        expect(route.points.length).toBeLessThanOrEqual(ROUTE_MAX_POINTS);
        // Simplified, it still measures within a few percent of the distance.
        expect(lengthM(route.points) / distanceM).toBeGreaterThan(0.93);
        expect(lengthM(route.points) / distanceM).toBeLessThan(1.1);
      }
    }
  });

  it('starts and finishes at the invented park gate', () => {
    for (let seq = 0; seq < 8; seq++) {
      const route = routeFromPolyline(demoRoute(seq, 9000));
      if (!route) throw new Error('expected a route');
      expect(gapM(route.start, DEMO_PARK_GATE)).toBeLessThan(10);
      expect(gapM(route.finish, DEMO_PARK_GATE)).toBeLessThan(10);
    }
  });

  it('sends long runs to the river path or the lake loop', () => {
    expect(DEMO_PATHS[demoRoutePathIndex(0, DEMO_LONG_RUN_M)].name).toMatch(/River/);
    expect(DEMO_PATHS[demoRoutePathIndex(1, DEMO_LONG_RUN_M)].name).toMatch(/Lake/);
    expect(new Set([0, 1, 2, 3].map((s) => demoRoutePathIndex(s, 8000))).size).toBe(4);
  });

  it('has no route for a run too short to draw', () => {
    expect(demoRoute(0, 50)).toBeNull();
    expect(demoRoute(0, Number.NaN)).toBeNull();
  });
});

describe('withDemoRoutes', () => {
  const treadmill: Activity = {
    ...demoActivity(),
    id: 'demo-treadmill',
    sportType: 'treadmill_run',
    trainer: true,
  };
  const walk: Activity = { ...demoActivity(), id: 'demo-walk', sportType: 'walk' };

  it('gives every outdoor demo run a route and treadmill runs and walks none', () => {
    const all = withDemoRoutes([...demoHistory(), demoActivity(), treadmill, walk]);
    const outdoor = all.filter(isOutdoorRun);
    expect(outdoor.length).toBe(demoHistory().length + 1);
    for (const a of outdoor) expect(routeFromPolyline(a.summaryPolyline)).not.toBeNull();
    expect(all.find((a) => a.id === 'demo-treadmill')?.summaryPolyline).toBeUndefined();
    expect(all.find((a) => a.id === 'demo-walk')?.summaryPolyline).toBeUndefined();
  });

  it('leaves the demo activities themselves (and so the science goldens) untouched', () => {
    expect(demoHistory().every((a) => a.summaryPolyline === undefined)).toBe(true);
    expect(demoActivity().summaryPolyline).toBeUndefined();
  });

  it('gives the demo activity the route demoRoutePolyline() draws', () => {
    const all = withDemoRoutes([...demoHistory(), demoActivity()]);
    expect(all.at(-1)?.summaryPolyline).toBe(demoRoutePolyline());
  });
});

/**
 * Cross-engine parity: `demo-season.json` is written by the Kotlin
 * `SharedGoldenTest` from `DemoDataGenerator` (Android and iOS demo mode). Each
 * activity carries its route and the `(seq, distanceM)` Kotlin built it from;
 * the TypeScript engine must draw the same polyline for every one.
 */
describe('demo-season.json routes match the TypeScript engine', () => {
  const golden = JSON.parse(
    readFileSync(
      fileURLToPath(new URL('../../../contracts/science-golden/demo-season.json', import.meta.url)),
      'utf8',
    ),
  ) as {
    cases: {
      output: {
        activities: {
          id: number;
          sport: string;
          distanceM: number;
          route: { seq: number; distanceM: number; polyline: string } | null;
        }[];
      };
    }[];
  };
  const activities = golden.cases.flatMap((c) => c.output.activities);

  it('pins a route on every outdoor run and none on rides', () => {
    expect(activities.length).toBeGreaterThan(50);
    for (const a of activities) {
      if (a.sport === 'RUN' || a.sport === 'TRAIL_RUN') expect(a.route).not.toBeNull();
      else expect(a.route).toBeNull();
    }
  });

  it('draws the identical polyline for every Kotlin demo run', () => {
    const routed = activities.filter((a) => a.route !== null);
    for (const a of routed) {
      const r = a.route as NonNullable<typeof a.route>;
      expect(r.distanceM).toBe(a.distanceM);
      expect(demoRoute(r.seq, r.distanceM), `activity ${a.id}`).toBe(r.polyline);
    }
  });
});
