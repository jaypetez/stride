/**
 * Activity routes from GPS streams (MAP-030). Strava's `map.summary_polyline`
 * is heavily simplified (corners cut, track laps collapsed); sync fetches the
 * `latlng` stream with the others and stores the MAP-001 simplification of it
 * on the cached activity as an {@link ActivityRoute}. Readers resolve the line
 * to draw with {@link resolveActivityRoute}: the stored stream route, else the
 * summary line, else none (indoor or manual runs never have one).
 */
import type { Activity, ActivityRoute, ActivityStreams } from '@stride/schemas';
import { demoRoutePolyline } from '../demo/routes';
import { demoActivity } from '../fixtures';
import {
  decodePolyline,
  encodePolyline,
  gpsDistanceM,
  type LatLng,
  type Route,
  routeFromPolyline,
  type SimplifyRouteOptions,
  simplifyRouteIndices,
} from './polyline';

/** Where a drawable route came from: the GPS stream or Strava's summary line. */
export type RouteSource = 'stream' | 'summary';

/**
 * A drawable route plus where it came from. `distanceM` / `timeSec` are
 * index-aligned with `points` and only present for stream routes.
 */
export interface ResolvedRoute extends Route {
  source: RouteSource;
  distanceM?: number[];
  timeSec?: number[];
}

function alignedStream(stream: readonly number[] | undefined, n: number): readonly number[] | null {
  return stream && stream.length === n ? stream : null;
}

/**
 * The storable route of an activity's streams, or `null` without a usable
 * `latlng` stream (fewer than two good fixes). The `time` stream, when it lines
 * up with `latlng`, drives the bad-fix filter; `distance` and `time` values are
 * carried onto the kept points by index, never recomputed.
 */
export function activityRouteFromStreams(
  streams: ActivityStreams | undefined,
  options: Omit<SimplifyRouteOptions, 'timesSec'> = {},
): ActivityRoute | null {
  const latlng = streams?.latlng;
  if (!latlng || latlng.length < 2) return null;
  const time = alignedStream(streams.time, latlng.length);
  const distance = alignedStream(streams.distance, latlng.length);
  const idx = simplifyRouteIndices(latlng as LatLng[], { ...options, timesSec: time ?? undefined });
  if (idx.length < 2) return null;
  // Encoding snaps to 5 decimals exactly as the simplifier does.
  const route: ActivityRoute = { polyline: encodePolyline(idx.map((i) => latlng[i] as LatLng)) };
  if (distance) route.distanceM = idx.map((i) => distance[i]);
  if (time) route.timeSec = idx.map((i) => time[i]);
  return route;
}

/** True when the activity cannot have a meaningful GPS route (treadmill or manual entry). */
export function isIndoorActivity(activity: Pick<Activity, 'trainer' | 'manual'>): boolean {
  return activity.trainer === true || activity.manual === true;
}

/**
 * The route to draw for an activity (MAP-030): the stored stream route, else
 * the Strava summary line, else `null`. Indoor and manual runs have none, even
 * if the source attached a line. Track arrays are dropped if they no longer
 * line up with the decoded points (a corrupt or hand-edited store).
 */
export function resolveActivityRoute(
  activity: Pick<Activity, 'trainer' | 'manual' | 'summaryPolyline' | 'route'>,
): ResolvedRoute | null {
  if (isIndoorActivity(activity)) return null;
  const stored = activity.route ? routeFromPolyline(activity.route.polyline) : null;
  if (stored && activity.route) {
    const n = stored.points.length;
    const resolved: ResolvedRoute = { ...stored, source: 'stream' };
    if (activity.route.distanceM?.length === n) resolved.distanceM = activity.route.distanceM;
    if (activity.route.timeSec?.length === n) resolved.timeSec = activity.route.timeSec;
    return resolved;
  }
  const summary = routeFromPolyline(activity.summaryPolyline);
  return summary ? { ...summary, source: 'summary' } : null;
}

/**
 * The encoded line an activity list draws as a thumbnail (MAP-031): the same
 * line {@link resolveActivityRoute} resolves (the stored stream route, else
 * the summary line), still encoded so the list stays light, or `null` for an
 * indoor or manual run or a run without GPS. Clients decode it with
 * `routeFromPolyline` and apply the privacy trim before drawing.
 */
export function activityRoutePolyline(
  activity: Pick<Activity, 'trainer' | 'manual' | 'summaryPolyline' | 'route'>,
): string | null {
  if (isIndoorActivity(activity)) return null;
  if (activity.route && routeFromPolyline(activity.route.polyline)) return activity.route.polyline;
  return routeFromPolyline(activity.summaryPolyline) ? (activity.summaryPolyline as string) : null;
}

/** Demo pace along the demo route, m/s (an easy ~6:04/km, like the demo run). */
const DEMO_SPEED_MPS = 2.75;

/**
 * A deterministic stream-shaped route for demo mode: the RACE-006 demo loop
 * run at an easy pace, with its distance/time track, through the same
 * {@link activityRouteFromStreams} path a synced run takes. Kept off
 * `demoActivity()` so the demo's loads and science goldens don't move.
 */
export function demoActivityRoute(): ActivityRoute {
  const latlng = decodePolyline(demoRoutePolyline());
  const distance: number[] = [0];
  for (let i = 1; i < latlng.length; i++) {
    distance.push(distance[i - 1] + gpsDistanceM(latlng[i - 1], latlng[i]));
  }
  // The drawn line cuts corners, so stretch its track to the run's real distance:
  // km markers and pace bands then cover the whole demo run.
  const scale = demoActivity().distance / distance[distance.length - 1];
  for (let i = 0; i < distance.length; i++) distance[i] *= scale;
  const round1 = (n: number) => Math.round(n * 10) / 10;
  const route = activityRouteFromStreams({
    latlng,
    distance: distance.map(round1),
    time: distance.map((d) => Math.round(d / DEMO_SPEED_MPS)),
  });
  // The demo loop always has well over two good fixes.
  return route as ActivityRoute;
}
