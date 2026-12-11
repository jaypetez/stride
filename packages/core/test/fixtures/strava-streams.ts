/**
 * Offline Strava stream fixtures (MAP-030): a `GET /activities/:id/streams`
 * response with `key_by_type=true`, shaped exactly as Strava returns it. The
 * run is three laps of a 400 m track at 1 Hz: the summary polyline collapses
 * such laps, the stream keeps them.
 */

/** Track centre (a park in Nairobi, the demo athlete's timezone). */
const CENTRE = { lat: -1.2921, lng: 36.8219 };
const M_PER_DEG_LAT = 111_195;

/** `[lat, lng]` of a point `along` metres around a ~400 m oval (two straights, two bends). */
function trackPoint(along: number): [number, number] {
  const straight = 84.39;
  const radius = 36.5;
  const bend = Math.PI * radius;
  const lap = 2 * straight + 2 * bend;
  const d = along % lap;
  let x: number;
  let y: number;
  if (d < straight) {
    x = -straight / 2 + d;
    y = -radius;
  } else if (d < straight + bend) {
    const a = -Math.PI / 2 + (d - straight) / radius;
    x = straight / 2 + radius * Math.cos(a);
    y = radius * Math.sin(a);
  } else if (d < 2 * straight + bend) {
    x = straight / 2 - (d - straight - bend);
    y = radius;
  } else {
    const a = Math.PI / 2 + (d - 2 * straight - bend) / radius;
    x = -straight / 2 + radius * Math.cos(a);
    y = radius * Math.sin(a);
  }
  const kx = M_PER_DEG_LAT * Math.cos((CENTRE.lat * Math.PI) / 180);
  return [CENTRE.lat + y / M_PER_DEG_LAT, CENTRE.lng + x / kx];
}

/** Strava stream fixture options. */
export interface TrackStreamsOptions {
  laps?: number;
  speedMps?: number;
  /** Replace these sample indices with a null-island fix (a receiver with no lock). */
  badFixes?: number[];
  /** Leave out the `latlng` stream (a treadmill or GPS-off run). */
  noLatlng?: boolean;
}

/** A raw Strava streams payload (`key_by_type=true`) for a track run. */
export function trackStreamsResponse(opts: TrackStreamsOptions = {}): Record<string, unknown> {
  const laps = opts.laps ?? 3;
  const speed = opts.speedMps ?? 4;
  const lapM = 2 * 84.39 + 2 * Math.PI * 36.5;
  const n = Math.floor((laps * lapM) / speed) + 1;
  const time: number[] = [];
  const distance: number[] = [];
  const latlng: [number, number][] = [];
  const bad = new Set(opts.badFixes ?? []);
  for (let i = 0; i < n; i++) {
    time.push(i);
    distance.push(Math.round(i * speed * 10) / 10);
    const [lat, lng] = trackPoint(i * speed);
    latlng.push(bad.has(i) ? [0, 0] : [Math.round(lat * 1e6) / 1e6, Math.round(lng * 1e6) / 1e6]);
  }
  const stream = (data: unknown[]) => ({
    data,
    series_type: 'distance',
    original_size: data.length,
    resolution: 'high',
  });
  return {
    time: stream(time),
    distance: stream(distance),
    heartrate: stream(time.map(() => 150)),
    ...(opts.noLatlng ? {} : { latlng: stream(latlng) }),
  };
}
