/**
 * Synthetic demo GPS routes (MAP-004). Demo mode is how reviewers, screenshots
 * and new users see Stride, so its outdoor runs need a map. These routes are
 * **made up**: loops and out-and-backs around an invented park ("Larkfield
 * Park", which does not exist), drawn from a fixed table of path vertices in
 * metres. They are not anyone's real run, and no route starts at a home: every
 * one starts and ends at the park gate.
 *
 * The same function lives in the Kotlin demo season
 * (`android/core/shared` `DemoRoutes`), and `contracts/science-golden/demo-season.json`
 * pins its output for every demo run, so web, Android and iOS draw identical
 * routes for the same `(seq, distanceM)`. To keep both engines bit-identical
 * the geometry uses only `+ - * /`, `sqrt`, `floor` and `%` (no trigonometry),
 * a 32-bit xorshift for the GPS jitter, then MAP-001's `simplifyRoute` and
 * `encodePolyline`.
 */

import type { Activity } from '@stride/schemas';
import { demoActivity, demoHistory } from '../fixtures';
import { encodePolyline, type LatLng, simplifyRoute } from '../science/polyline';

/** The park gate every demo route starts from: invented coordinates, not a real address. */
export const DEMO_PARK_GATE: LatLng = [51.4642, -0.1586];
/** Metres per degree of latitude at the park (a constant, so no trigonometry runs). */
export const DEMO_M_PER_DEG_LAT = 111_257;
/** Metres per degree of longitude at the park's latitude (111 320 x cos 51.46 deg). */
export const DEMO_M_PER_DEG_LNG = 69_365;
/** A fix is sampled about every this many metres along the route before simplification. */
export const DEMO_ROUTE_STEP_M = 20;
/** GPS jitter: each fix moves up to this many metres east and north. */
export const DEMO_ROUTE_JITTER_M = 3;
/** At or above this distance a run takes a long route (the river path or the lake loop). */
export const DEMO_LONG_RUN_M = 15_000;
/** Runs shorter than this get no route. */
export const DEMO_MIN_ROUTE_M = 200;

/** One path in the invented park, as `[east, north]` metres from the gate. */
interface DemoPath {
  name: string;
  /** A loop returns to its first vertex; an out-and-back turns round and retraces. */
  loop: boolean;
  vertices: readonly (readonly [number, number])[];
}

/**
 * The park's paths. Fixed integer vertices (drawn once from smooth curves, then
 * frozen) so both engines walk exactly the same geometry.
 */
// biome-ignore format: a vertex table reads best as rows of points
export const DEMO_PATHS: readonly DemoPath[] = [
  {
    name: 'Park perimeter loop',
    loop: true,
    vertices: [
      [0, 0], [360, 0], [395, 9], [421, 35], [430, 70], [430, 310], [421, 345], [395, 371],
      [360, 380], [-360, 380], [-395, 371], [-421, 345], [-430, 310], [-430, 70], [-421, 35],
      [-395, 9], [-360, 0],
    ],
  },
  {
    name: 'Meadow loop',
    loop: true,
    vertices: [
      [0, 0], [-303, -41], [-183, 92], [-147, 257], [-103, 362], [16, 439], [136, 560],
      [151, 714], [68, 848], [-48, 953], [-183, 1028], [-339, 1038], [-480, 990], [-599, 963],
      [-755, 993], [-956, 993], [-1094, 882], [-1089, 708], [-1008, 560], [-954, 445],
      [-923, 328], [-857, 217], [-755, 127], [-635, 34],
    ],
  },
  {
    name: 'Lake loop',
    loop: true,
    vertices: [
      [0, 0], [120, -10], [240, 10], [330, 40], [426, 183], [377, 276], [354, 372], [372, 467],
      [441, 554], [554, 630], [694, 691], [838, 734], [976, 757], [1108, 758], [1245, 738],
      [1389, 697], [1530, 638], [1648, 564], [1723, 477], [1747, 384], [1727, 288], [1680, 193],
      [1619, 106], [1543, 30], [1444, -31], [1311, -74], [1148, -97], [972, -98], [807, -78],
      [670, -37], [567, 22], [489, 96], [426, 183], [240, 10], [120, -10],
    ],
  },
  {
    name: 'River path out-and-back',
    loop: false,
    vertices: [
      [0, 0], [0, -120], [60, -210], [360, -281], [660, -331], [960, -351], [1260, -341],
      [1560, -317], [1860, -295], [2160, -291], [2460, -307], [2760, -334], [3060, -354],
      [3360, -350], [3660, -313], [3960, -250], [4260, -177], [4560, -115], [4860, -79],
      [5160, -76], [5460, -94], [5760, -118], [6060, -130], [6360, -122], [6660, -97],
      [6960, -70], [7260, -60], [7560, -80], [7860, -132], [8160, -203], [8460, -273],
      [8760, -322], [9060, -341], [9360, -332], [9660, -309], [9960, -291], [10260, -292],
      [10560, -312], [10860, -342], [11160, -363], [11460, -358], [11760, -321], [12060, -257],
    ],
  },
];

/** Index into {@link DEMO_PATHS} of the path the run with this `seq` and distance takes. */
export function demoRoutePathIndex(seq: number, distanceM: number): number {
  const s = Math.abs(Math.trunc(seq));
  if (distanceM >= DEMO_LONG_RUN_M) return s % 2 === 0 ? 3 : 2;
  return s % DEMO_PATHS.length;
}

/** xorshift32 over 32-bit integers, so TypeScript and Kotlin draw the same sequence. */
function jitterSource(seq: number): () => number {
  let state = (Math.imul(Math.trunc(seq), 0x9e3779b1) + 0x6d2b79f5) | 0;
  if (state === 0) state = 1;
  return () => {
    state ^= state << 13;
    state ^= state >>> 17;
    state ^= state << 5;
    return (state >>> 0) / 4_294_967_296;
  };
}

/** `[east, north]` metres at `along` metres down an open polyline (clamped to its ends). */
function pointAlong(
  vertices: readonly (readonly [number, number])[],
  cumulative: readonly number[],
  along: number,
): [number, number] {
  const last = vertices.length - 1;
  if (along <= 0) return [vertices[0][0], vertices[0][1]];
  if (along >= cumulative[last]) return [vertices[last][0], vertices[last][1]];
  let i = 1;
  while (cumulative[i] < along) i++;
  const seg = cumulative[i] - cumulative[i - 1];
  const f = seg > 0 ? (along - cumulative[i - 1]) / seg : 0;
  const [ax, ay] = vertices[i - 1];
  const [bx, by] = vertices[i];
  return [ax + (bx - ax) * f, ay + (by - ay) * f];
}

/**
 * The raw (unsimplified) synthetic GPS fixes of a demo run: its path from
 * {@link demoRoutePathIndex}, scaled so the route measures `distanceM`, sampled
 * about every {@link DEMO_ROUTE_STEP_M} metres with a few metres of jitter.
 * A loop is run in whole laps (scaled to fit); an out-and-back turns at half the
 * distance. Empty below {@link DEMO_MIN_ROUTE_M}.
 */
export function demoRoutePoints(seq: number, distanceM: number): LatLng[] {
  if (!Number.isFinite(distanceM) || distanceM < DEMO_MIN_ROUTE_M) return [];
  const path = DEMO_PATHS[demoRoutePathIndex(seq, distanceM)];
  const vertices = path.loop ? [...path.vertices, path.vertices[0]] : [...path.vertices];
  const cumulative = [0];
  for (let i = 1; i < vertices.length; i++) {
    const dx = vertices[i][0] - vertices[i - 1][0];
    const dy = vertices[i][1] - vertices[i - 1][1];
    cumulative.push(cumulative[i - 1] + Math.sqrt(dx * dx + dy * dy));
  }
  const length = cumulative[cumulative.length - 1];

  let scale: number;
  let at: (s: number) => number;
  if (path.loop) {
    const laps = Math.max(1, Math.floor(distanceM / length + 0.5));
    scale = distanceM / (laps * length);
    const lap = length * scale;
    at = (s) => (s >= distanceM ? lap : s % lap) / scale;
  } else {
    const half = distanceM / 2;
    scale = half > length ? half / length : 1;
    at = (s) => (s <= half ? s : distanceM - s) / scale;
  }

  const steps = Math.max(2, Math.floor(distanceM / DEMO_ROUTE_STEP_M));
  const random = jitterSource(seq);
  const points: LatLng[] = [];
  for (let k = 0; k <= steps; k++) {
    const s = (k * distanceM) / steps;
    const [x, y] = pointAlong(vertices, cumulative, at(s));
    const jx = (random() - 0.5) * 2 * DEMO_ROUTE_JITTER_M;
    const jy = (random() - 0.5) * 2 * DEMO_ROUTE_JITTER_M;
    points.push([
      DEMO_PARK_GATE[0] + (y * scale + jy) / DEMO_M_PER_DEG_LAT,
      DEMO_PARK_GATE[1] + (x * scale + jx) / DEMO_M_PER_DEG_LNG,
    ]);
  }
  return points;
}

/**
 * The encoded polyline of a demo run's route (MAP-004): {@link demoRoutePoints}
 * simplified with MAP-001's defaults, or `null` when the run is too short for
 * one. Deterministic in `(seq, distanceM)` and identical to the Kotlin
 * `DemoRoutes.polyline`.
 */
export function demoRoute(seq: number, distanceM: number): string | null {
  const simplified = simplifyRoute(demoRoutePoints(seq, distanceM));
  return simplified.length < 2 ? null : encodePolyline(simplified);
}

/** True for a demo activity that was run outdoors (so it has GPS): no treadmill, trainer or manual entry. */
export function isOutdoorRun(
  activity: Pick<Activity, 'sportType' | 'trainer' | 'manual'>,
): boolean {
  return (
    (activity.sportType === 'run' || activity.sportType === 'trail_run') &&
    !activity.trainer &&
    !activity.manual
  );
}

/**
 * The demo activities with their synthetic routes as `summaryPolyline`: every
 * outdoor run gets {@link demoRoute} with `seq` = its position in the list,
 * indoor runs and other sports get none. Kept off `demoHistory()` and
 * `demoActivity()` themselves so the science goldens built from them don't move.
 */
export function withDemoRoutes(activities: readonly Activity[]): Activity[] {
  return activities.map((activity, seq) => {
    const route = isOutdoorRun(activity) ? demoRoute(seq, activity.distance) : null;
    return { ...activity, summaryPolyline: route ?? undefined };
  });
}

/**
 * The demo activity's route (RACE-006, MAP-004): what `withDemoRoutes` gives
 * `demoActivity()` as the last run of `[...demoHistory(), demoActivity()]`.
 * Lets the API draw the demo run's map without touching the activity itself.
 */
export function demoRoutePolyline(): string {
  const route = demoRoute(demoHistory().length, demoActivity().distance);
  if (!route) throw new Error('The demo activity is long enough to have a route');
  return route;
}
