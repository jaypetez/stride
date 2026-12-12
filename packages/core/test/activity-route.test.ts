import { Activity } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { demoActivity } from '../src/fixtures';
import {
  activityRouteFromStreams,
  activityRoutePolyline,
  decodePolyline,
  demoActivityRoute,
  isIndoorActivity,
  type LatLng,
  resolveActivityRoute,
  simplifyRoute,
  simplifyRouteIndices,
} from '../src/science/index';
import { mapStreams } from '../src/strava/index';
import { trackStreamsResponse } from './fixtures/strava-streams';

const SUMMARY = '_p~iF~ps|U_ulLnnqC_mqNvxq`@';

describe('mapStreams: latlng (MAP-030)', () => {
  it('maps the latlng stream index-aligned with time and distance', () => {
    const s = mapStreams(trackStreamsResponse({ laps: 1 }));
    expect(s.latlng).toBeDefined();
    expect(s.latlng).toHaveLength(s.time?.length ?? -1);
    expect(s.latlng).toHaveLength(s.distance?.length ?? -1);
  });

  it('drops a malformed latlng stream whole rather than misalign it', () => {
    const raw = trackStreamsResponse({ laps: 1 }) as any;
    raw.latlng.data[3] = [1];
    expect(mapStreams(raw).latlng).toBeUndefined();
    expect(mapStreams({ latlng: { data: 'nope' } }).latlng).toBeUndefined();
    expect(mapStreams(trackStreamsResponse({ noLatlng: true })).latlng).toBeUndefined();
  });
});

describe('simplifyRouteIndices', () => {
  it('returns the input indices of exactly the points simplifyRoute keeps', () => {
    const s = mapStreams(trackStreamsResponse({ badFixes: [0, 40, 41] }));
    const pts = s.latlng as LatLng[];
    const idx = simplifyRouteIndices(pts, { timesSec: s.time });
    const kept = simplifyRoute(pts, { timesSec: s.time });
    expect(idx).toHaveLength(kept.length);
    expect(idx).not.toContain(0);
    expect(idx).not.toContain(40);
    idx.forEach((i, k) => {
      expect(pts[i][0]).toBeCloseTo(kept[k][0], 4);
      expect(pts[i][1]).toBeCloseTo(kept[k][1], 4);
    });
    expect([...idx].sort((a, b) => a - b)).toEqual(idx);
  });
});

describe('activityRouteFromStreams (MAP-030)', () => {
  it('stores a simplified line with an index-aligned distance/time track', () => {
    const s = mapStreams(trackStreamsResponse({ laps: 3 }));
    const route = activityRouteFromStreams(s);
    expect(route).not.toBeNull();
    const points = decodePolyline(route?.polyline ?? '');
    // Simplified, but far more than a summary line: three laps of bends survive.
    expect(points.length).toBeGreaterThan(20);
    expect(points.length).toBeLessThan((s.latlng?.length ?? 0) / 2);
    expect(route?.distanceM).toHaveLength(points.length);
    expect(route?.timeSec).toHaveLength(points.length);
    // The track is carried from the streams, not recomputed: ends match exactly.
    expect(route?.distanceM?.[0]).toBe(0);
    expect(route?.timeSec?.[0]).toBe(0);
    expect(route?.distanceM?.at(-1)).toBe(s.distance?.at(-1));
    expect(route?.timeSec?.at(-1)).toBe(s.time?.at(-1));
    for (let i = 1; i < points.length; i++) {
      expect(route?.distanceM?.[i]).toBeGreaterThan(route?.distanceM?.[i - 1] ?? 0);
      expect(route?.timeSec?.[i]).toBeGreaterThan(route?.timeSec?.[i - 1] ?? 0);
    }
  });

  it('keeps the track aligned when bad fixes are dropped', () => {
    const s = mapStreams(trackStreamsResponse({ laps: 1, badFixes: [0, 10] }));
    const route = activityRouteFromStreams(s);
    const points = decodePolyline(route?.polyline ?? '');
    expect(points.every(([lat]) => Math.abs(lat) > 1)).toBe(true); // no null island
    expect(route?.timeSec?.[0]).toBe(1); // fix 0 was bad, so the line starts at fix 1
    expect(route?.distanceM).toHaveLength(points.length);
  });

  it('omits a track stream that does not line up with latlng', () => {
    const s = mapStreams(trackStreamsResponse({ laps: 1 }));
    const route = activityRouteFromStreams({ ...s, distance: s.distance?.slice(1) });
    expect(route?.polyline).toBeTruthy();
    expect(route?.distanceM).toBeUndefined();
    expect(route?.timeSec).toBeDefined();
  });

  it('is null without a usable GPS stream', () => {
    expect(activityRouteFromStreams(undefined)).toBeNull();
    expect(activityRouteFromStreams({ time: [0, 1] })).toBeNull();
    expect(activityRouteFromStreams({ latlng: [[1, 1]] })).toBeNull();
    expect(
      activityRouteFromStreams({
        latlng: [
          [0, 0],
          [0, 0],
          [0, 0],
        ],
      }),
    ).toBeNull();
  });
});

describe('resolveActivityRoute (MAP-030)', () => {
  const base = Activity.parse({
    id: 'a',
    source: 'strava',
    sportType: 'run',
    name: 'Run',
    startDate: '2026-07-01T06:00:00Z',
    distance: 1200,
    movingTime: 300,
    elapsedTime: 300,
  });
  const streamRoute = activityRouteFromStreams(mapStreams(trackStreamsResponse({ laps: 3 })));

  it('prefers the stream route, with its track', () => {
    const r = resolveActivityRoute({
      ...base,
      summaryPolyline: SUMMARY,
      route: streamRoute ?? undefined,
    });
    expect(r?.source).toBe('stream');
    expect(r?.points.length).toBeGreaterThan(20);
    expect(r?.distanceM).toHaveLength(r?.points.length ?? -1);
    expect(r?.timeSec).toHaveLength(r?.points.length ?? -1);
    expect(r?.start).toEqual(r?.points[0]);
  });

  it('falls back to the summary line without a stream route', () => {
    const r = resolveActivityRoute({ ...base, summaryPolyline: SUMMARY });
    expect(r?.source).toBe('summary');
    expect(r?.start).toEqual([38.5, -120.2]);
    expect(r?.distanceM).toBeUndefined();
  });

  it('falls back to the summary line when the stored route is corrupt', () => {
    const r = resolveActivityRoute({
      ...base,
      summaryPolyline: SUMMARY,
      route: { polyline: '!!' },
    });
    expect(r?.source).toBe('summary');
  });

  it('drops track arrays that no longer line up with the line', () => {
    const r = resolveActivityRoute({
      ...base,
      route: { ...(streamRoute as NonNullable<typeof streamRoute>), timeSec: [0, 1] },
    });
    expect(r?.source).toBe('stream');
    expect(r?.timeSec).toBeUndefined();
    expect(r?.distanceM).toBeDefined();
  });

  it('gives indoor and manual runs no route at all', () => {
    const withLines = { ...base, summaryPolyline: SUMMARY, route: streamRoute ?? undefined };
    expect(resolveActivityRoute({ ...withLines, trainer: true })).toBeNull();
    expect(resolveActivityRoute({ ...withLines, manual: true })).toBeNull();
    expect(resolveActivityRoute(base)).toBeNull();
    expect(isIndoorActivity({ trainer: false, manual: false })).toBe(false);
  });
});

describe('activityRoutePolyline (MAP-031 list thumbnails)', () => {
  const base = Activity.parse({
    id: 'a',
    source: 'strava',
    sportType: 'run',
    name: 'Run',
    startDate: '2026-07-01T06:00:00Z',
    distance: 1200,
    movingTime: 300,
    elapsedTime: 300,
  });
  const streamRoute = activityRouteFromStreams(mapStreams(trackStreamsResponse({ laps: 3 })));
  const stream = streamRoute as NonNullable<typeof streamRoute>;

  it('is the line resolveActivityRoute draws: the stream route, else the summary line', () => {
    expect(activityRoutePolyline({ ...base, summaryPolyline: SUMMARY, route: stream })).toBe(
      stream.polyline,
    );
    expect(activityRoutePolyline({ ...base, summaryPolyline: SUMMARY })).toBe(SUMMARY);
    expect(
      activityRoutePolyline({ ...base, summaryPolyline: SUMMARY, route: { polyline: '!!' } }),
    ).toBe(SUMMARY);
  });

  it('is null indoors, for manual runs and without a usable line', () => {
    const withLines = { ...base, summaryPolyline: SUMMARY, route: stream };
    expect(activityRoutePolyline({ ...withLines, trainer: true })).toBeNull();
    expect(activityRoutePolyline({ ...withLines, manual: true })).toBeNull();
    expect(activityRoutePolyline(base)).toBeNull();
    expect(activityRoutePolyline({ ...base, summaryPolyline: '??' })).toBeNull();
  });
});

describe('demoActivityRoute', () => {
  it('is deterministic, stream-shaped and parses as an ActivityRoute', () => {
    const a = demoActivityRoute();
    expect(demoActivityRoute()).toEqual(a);
    const n = decodePolyline(a.polyline).length;
    expect(n).toBeGreaterThan(20);
    expect(a.distanceM).toHaveLength(n);
    expect(a.timeSec).toHaveLength(n);
    // The track is stretched to the demo run's real distance (MAP-004 route).
    expect(a.distanceM?.at(-1)).toBeCloseTo(demoActivity().distance, 0);
    expect(Activity.shape.route.parse(a)).toEqual(a);
  });
});
