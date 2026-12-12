import { describe, expect, it } from 'vitest';
import { paceLadder } from '../src/coach/plan-visuals';
import { demoActivityRoute, resolveActivityRoute } from '../src/science/activity-route';
import { danielsPaces } from '../src/science/daniels';
import { EARTH_RADIUS_M, type LatLng, trimRoute } from '../src/science/polyline';
import {
  cleanRouteTrack,
  ROUTE_PACE_BANDS,
  type RouteTrack,
  routeOverlay,
  routePaceBand,
  routePaceBandLimits,
  routePaceLegend,
  routePaceSegments,
  routeSplitMarkers,
  routeTrackOf,
  trimmedRouteSplitMarkers,
  trimRouteTrack,
} from '../src/science/route-track';
import { formatPace } from '../src/science/util';

const DEG = Math.PI / 180;

/** Great-circle distance in metres. */
function haversine(a: LatLng, b: LatLng): number {
  const dLat = (b[0] - a[0]) * DEG;
  const dLng = (b[1] - a[1]) * DEG;
  const h =
    Math.sin(dLat / 2) ** 2 + Math.cos(a[0] * DEG) * Math.cos(b[0] * DEG) * Math.sin(dLng / 2) ** 2;
  return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(h));
}

/** A gently curving line of `n` fixes `stepM` apart (geometry only). */
function curve(n: number, stepM: number, start: LatLng = [51.5, -0.12]): LatLng[] {
  const pts: LatLng[] = [];
  let [lat, lng] = start;
  for (let i = 0; i < n; i++) {
    pts.push([lat, lng]);
    const heading = 0.4 + 0.8 * Math.sin(i / 25);
    lat += (stepM * Math.cos(heading)) / (EARTH_RADIUS_M * DEG);
    lng += (stepM * Math.sin(heading)) / (EARTH_RADIUS_M * DEG * Math.cos(lat * DEG));
  }
  return pts;
}

/** A track over `points` whose distance is the true (haversine) distance, at `pace(distanceM)` s/km. */
function track(points: LatLng[], pace: (distanceM: number) => number): RouteTrack {
  const distanceM = [0];
  const timeSec = [0];
  for (let i = 1; i < points.length; i++) {
    const dd = haversine(points[i - 1], points[i]);
    distanceM.push(distanceM[i - 1] + dd);
    timeSec.push(timeSec[i - 1] + (dd * pace(distanceM[i - 1])) / 1000);
  }
  return { points, distanceM, timeSec };
}

/** Insert a stop after point `at`: `fixes` extra fixes `dtSec` apart, jittering by `jitterM`. */
function withPause(
  t: RouteTrack,
  at: number,
  fixes: number,
  dtSec: number,
  jitterM = 0,
): RouteTrack {
  const points = [...t.points.slice(0, at + 1)];
  const distanceM = [...t.distanceM.slice(0, at + 1)];
  const timeSec = [...t.timeSec.slice(0, at + 1)];
  for (let k = 1; k <= fixes; k++) {
    const [lat, lng] = t.points[at];
    points.push([lat + ((k % 2) * jitterM) / (EARTH_RADIUS_M * DEG), lng]);
    distanceM.push(t.distanceM[at] + k * jitterM * 0.5);
    timeSec.push(t.timeSec[at] + k * dtSec);
  }
  const shiftD = distanceM[distanceM.length - 1] - t.distanceM[at];
  const shiftT = fixes * dtSec;
  for (let i = at + 1; i < t.points.length; i++) {
    points.push(t.points[i]);
    distanceM.push(t.distanceM[i] + shiftD);
    timeSec.push(t.timeSec[i] + shiftT);
  }
  return { points, distanceM, timeSec };
}

describe('routeSplitMarkers', () => {
  const pts = curve(180, 37.3); // ~6.68 km

  it.each([
    ['km', 1000, 6],
    ['mi', 1609.344, 4],
  ] as const)('puts a %s marker on the line within 1 m of the true point', (unit, unitM, count) => {
    const t = track(pts, () => 300);
    const markers = routeSplitMarkers(t, unit);
    expect(markers.map((m) => m.n)).toEqual(Array.from({ length: count }, (_, i) => i + 1));
    for (const m of markers) {
      const x = m.n * unitM;
      expect(m.distanceM).toBeCloseTo(x, 1);
      expect(m.label).toBe(String(m.n));
      expect(m.unit).toBe(unit);
      // The fix before the marker, then the remaining distance along that segment.
      const j = t.distanceM.findIndex((d) => d >= x);
      const before = t.points[j - 1];
      const after = t.points[j];
      const along = t.distanceM[j - 1] + haversine(before, m.position);
      expect(Math.abs(along - x)).toBeLessThan(1);
      // On the segment: the two legs add up to the segment length.
      const legs = haversine(before, m.position) + haversine(m.position, after);
      expect(Math.abs(legs - haversine(before, after))).toBeLessThan(0.1);
    }
  });

  it('gives each unit its split time (constant pace = the pace)', () => {
    const km = routeSplitMarkers(
      track(pts, () => 300),
      'km',
    );
    for (const m of km) {
      expect(m.splitSec).toBeCloseTo(300, 0);
      expect(m.elapsedSec).toBeCloseTo(300 * m.n, 0);
    }
    const mi = routeSplitMarkers(
      track(pts, () => 300),
      'mi',
    );
    for (const m of mi) expect(m.splitSec).toBeCloseTo(482.8, 0);
  });

  it('counts a pause inside a split as split time', () => {
    const t = withPause(
      track(pts, () => 300),
      40,
      6,
      10,
    );
    const km = routeSplitMarkers(t, 'km');
    // Point 40 is at ~1.49 km: the 60 s stop lands in the second km.
    expect(km[0].splitSec).toBeCloseTo(300, 0);
    expect(km[1].splitSec).toBeCloseTo(360, 0);
    expect(km[2].splitSec).toBeCloseTo(300, 0);
  });

  it('marks the finish only when it is a whole unit, and needs two usable points', () => {
    const exact: RouteTrack = {
      points: [
        [0.5, 0.5],
        [0.509, 0.5],
      ],
      distanceM: [0, 1000],
      timeSec: [0, 250],
    };
    expect(routeSplitMarkers(exact, 'km')).toEqual([
      {
        n: 1,
        label: '1',
        unit: 'km',
        distanceM: 1000,
        position: [0.509, 0.5],
        elapsedSec: 250,
        splitSec: 250,
      },
    ]);
    expect(routeSplitMarkers({ ...exact, distanceM: [0, 999.9] }, 'km')).toEqual([]);
    expect(routeSplitMarkers({ points: [[1, 1]], distanceM: [0], timeSec: [0] }, 'km')).toEqual([]);
    expect(routeSplitMarkers({ points: [], distanceM: [], timeSec: [] }, 'mi')).toEqual([]);
  });

  it('ignores unusable points and distance that runs backwards', () => {
    const dirty: RouteTrack = {
      points: [
        [10, 10],
        [Number.NaN, 10],
        [10.0045, 10],
        [10.009, 10],
        [10.0135, 10],
      ],
      distanceM: [0, 100, 500, 450, 1500],
      timeSec: [0, 30, 150, 200, 450],
    };
    expect(cleanRouteTrack(dirty)).toEqual({
      points: [
        [10, 10],
        [10.0045, 10],
        [10.009, 10],
        [10.0135, 10],
      ],
      distanceM: [0, 500, 500, 1500],
      timeSec: [0, 150, 200, 450],
    });
    const [m] = routeSplitMarkers(dirty, 'km');
    expect(m.position).toEqual([10.01125, 10]);
    expect(m.elapsedSec).toBe(325);
  });
});

describe('routePaceBandLimits', () => {
  it('orders six bands slow to fast with shared edges', () => {
    const limits = routePaceBandLimits(danielsPaces(50));
    expect(limits.map((l) => l.band)).toEqual([...ROUTE_PACE_BANDS]);
    expect(limits[0].slowSecPerKm).toBeNull();
    expect(limits[5].fastSecPerKm).toBeNull();
    for (let k = 1; k < limits.length; k++) {
      expect(limits[k].slowSecPerKm).toBe(limits[k - 1].fastSecPerKm);
      expect(limits[k].slowSecPerKm as number).toBeLessThanOrEqual(
        limits[k - 1].slowSecPerKm ?? Number.POSITIVE_INFINITY,
      );
    }
  });

  it.each([25, 30, 38, 45, 50, 57, 66, 75, 85])(
    'puts every pace-ladder pace in its own zone at VDOT %s',
    (vdot) => {
      const limits = routePaceBandLimits(danielsPaces(vdot));
      const ladder = paceLadder(vdot, 'metric');
      for (const lane of ladder.lanes) {
        expect(routePaceBand(lane.slowSec, limits), `${lane.zone} slow`).toBe(lane.zone);
        expect(routePaceBand(lane.fastSec, limits), `${lane.zone} fast`).toBe(lane.zone);
      }
      const easy = ladder.lanes[0];
      expect(routePaceBand(easy.slowSec + 1, limits)).toBe('slow');
      expect(routePaceBand(easy.slowSec, limits)).toBe('E');
    },
  );
});

describe('routePaceSegments', () => {
  const vdot = 50;
  const paces = danielsPaces(vdot);
  const ladder = paceLadder(vdot, 'metric');
  const lane = (z: string) => ladder.lanes.find((l) => l.zone === z) as (typeof ladder.lanes)[0];
  const pts = curve(120, 25); // ~3 km

  it.each(['E', 'M', 'T', 'I', 'R'])('a steady run at the ladder %s pace is one %s band', (z) => {
    const segs = routePaceSegments(
      track(pts, () => lane(z).fastSec),
      paces,
    );
    expect(segs).toHaveLength(1);
    expect(segs[0].band).toBe(z);
    expect(segs[0].startIndex).toBe(0);
    expect(segs[0].endIndex).toBe(pts.length - 1);
    expect(segs[0].points).toHaveLength(pts.length);
    expect(segs[0].secPerKm).toBeCloseTo(lane(z).fastSec, 1);
  });

  it('a shuffle slower than easy is the slow band', () => {
    const [seg] = routePaceSegments(
      track(pts, () => lane('E').slowSec + 60),
      paces,
    );
    expect(seg.band).toBe('slow');
  });

  it('cuts an E / I / E session into three bands at the right places', () => {
    const t = track(pts, (d) => (d >= 1000 && d < 2000 ? lane('I').fastSec : lane('E').fastSec));
    const segs = routePaceSegments(t, paces);
    expect(segs.map((s) => s.band)).toEqual(['E', 'I', 'E']);
    // Neighbours share their boundary point, so the drawn line is continuous.
    expect(segs[1].startIndex).toBe(segs[0].endIndex);
    expect(segs[2].startIndex).toBe(segs[1].endIndex);
    expect(segs[2].endIndex).toBe(pts.length - 1);
    // The median flips where the change is, give or take a fix.
    const at = (i: number) => t.distanceM[i];
    expect(Math.abs(at(segs[1].startIndex) - 1000)).toBeLessThanOrEqual(25);
    expect(Math.abs(at(segs[1].endIndex) - 2000)).toBeLessThanOrEqual(25);
    const total = segs.reduce((s, x) => s + x.distanceM, 0);
    expect(total).toBeCloseTo(t.distanceM[pts.length - 1], 0);
  });

  it('a pause (no movement, or GPS jitter while standing) creates no band', () => {
    const steady = track(pts, () => lane('T').fastSec);
    const stopped = withPause(steady, 50, 12, 5); // 60 s, no distance
    const jitter = withPause(steady, 50, 30, 2, 1.2); // 60 s creeping 0.3 m/s
    const leading = withPause(steady, 0, 10, 3);
    const trailing = withPause(steady, pts.length - 1, 10, 3);
    for (const t of [stopped, jitter, leading, trailing]) {
      const segs = routePaceSegments(t, paces);
      expect(segs.map((s) => s.band)).toEqual(['T']);
      expect(segs[0].endIndex).toBe(t.points.length - 1);
      expect(segs[0].secPerKm).toBeCloseTo(lane('T').fastSec, 0);
    }
  });

  it('a pause between two bands stays with the band before it', () => {
    const t = withPause(
      track(pts, (d) => (d < 1500 ? lane('E').fastSec : lane('T').fastSec)),
      59,
      10,
      6,
    );
    const segs = routePaceSegments(t, paces);
    expect(segs.map((s) => s.band)).toEqual(['E', 'T']);
  });

  it('returns nothing without movement or points', () => {
    const still: RouteTrack = {
      points: [
        [1, 1],
        [1, 1],
        [1, 1],
      ],
      distanceM: [0, 0, 0],
      timeSec: [0, 10, 20],
    };
    expect(routePaceSegments(still, paces)).toEqual([]);
    expect(routePaceSegments({ points: [], distanceM: [], timeSec: [] }, paces)).toEqual([]);
  });

  it('uses the whole run when it is shorter than the window', () => {
    const short: RouteTrack = {
      points: [
        [1, 1],
        [1.0003, 1],
        [1.0006, 1],
        [1.0009, 1],
      ],
      distanceM: [0, 30, 60, 90],
      timeSec: [0, 6, 18, 27],
    };
    const segs = routePaceSegments(short, paces);
    expect(segs).toHaveLength(1);
    expect(segs[0].secPerKm).toBe(300);
    expect(segs[0].distanceM).toBe(90);
    expect(segs[0].movingSec).toBe(27);
  });
});

describe('routeTrackOf (the MAP-030 stored route)', () => {
  it('feeds a resolved stream route straight in', () => {
    const resolved = resolveActivityRoute({
      trainer: false,
      manual: false,
      route: demoActivityRoute(),
    });
    expect(resolved?.source).toBe('stream');
    const t = routeTrackOf(resolved as NonNullable<typeof resolved>);
    expect(t).not.toBeNull();
    const track = t as RouteTrack;
    expect(track.points).toBe(resolved?.points);
    const km = routeSplitMarkers(track, 'km');
    const total = track.distanceM[track.distanceM.length - 1];
    expect(km).toHaveLength(Math.floor(total / 1000));
    // The demo loop is an even ~6:04/km.
    for (const m of km) expect(m.splitSec).toBeGreaterThan(355);
    for (const m of km) expect(m.splitSec).toBeLessThan(375);
    const segs = routePaceSegments(track, danielsPaces(40));
    expect(segs.length).toBeGreaterThan(0);
    expect(segs[segs.length - 1].endIndex).toBe(track.points.length - 1);
  });

  it('is null for a summary-line route or misaligned arrays', () => {
    const points: LatLng[] = [
      [1, 1],
      [1.001, 1],
    ];
    expect(routeTrackOf({ points })).toBeNull();
    expect(routeTrackOf({ points, distanceM: [0, 111] })).toBeNull();
    expect(routeTrackOf({ points, distanceM: [0], timeSec: [0, 30] })).toBeNull();
    expect(routeTrackOf({ points, distanceM: [0, 111], timeSec: [0, 30] })).toEqual({
      points,
      distanceM: [0, 111],
      timeSec: [0, 30],
    });
  });
});

describe('trimRouteTrack / trimmedRouteSplitMarkers (MAP-012)', () => {
  const run = track(curve(400, 15), () => 300); // ~6 km at 5:00 /km

  it('Off returns the track as it is', () => {
    expect(trimRouteTrack(run, 0)).toBe(run);
    expect(trimRouteTrack(run, Number.NaN)).toBe(run);
    expect(trimmedRouteSplitMarkers(run, 'km', 0)).toEqual(routeSplitMarkers(run, 'km'));
  });

  it('keeps exactly the points trimRoute keeps, with distance and time at the new ends', () => {
    const kept = trimRouteTrack(run, 500);
    expect(kept).not.toBeNull();
    if (!kept) return;
    expect(kept.points).toEqual(trimRoute(run.points, 500));
    expect(kept.distanceM).toHaveLength(kept.points.length);
    expect(kept.timeSec).toHaveLength(kept.points.length);
    // Distances stay those of the activity: the cut sits ~500 m in and ~500 m before the end.
    expect(kept.distanceM[0]).toBeCloseTo(500, 0);
    const last = run.distanceM[run.distanceM.length - 1];
    expect(kept.distanceM[kept.distanceM.length - 1]).toBeCloseTo(last - 500, 0);
    // At 5:00 /km, 500 m in is 150 s in.
    expect(kept.timeSec[0]).toBeCloseTo(150, 0);
    for (let i = 1; i < kept.distanceM.length; i++) {
      expect(kept.distanceM[i]).toBeGreaterThanOrEqual(kept.distanceM[i - 1]);
      expect(kept.timeSec[i]).toBeGreaterThanOrEqual(kept.timeSec[i - 1]);
    }
  });

  it('is null when the trim leaves nothing (no map)', () => {
    const short = track(curve(40, 15), () => 300); // ~600 m
    expect(trimRouteTrack(short, 500)).toBeNull();
    expect(trimmedRouteSplitMarkers(short, 'km', 500)).toEqual([]);
  });

  it('keeps only the whole-run markers on the trimmed line, numbers and splits unchanged', () => {
    const all = routeSplitMarkers(run, 'km');
    const kept = trimmedRouteSplitMarkers(run, 'km', 1000);
    const total = run.distanceM[run.distanceM.length - 1];
    expect(kept.length).toBeGreaterThan(0);
    expect(kept.length).toBeLessThan(all.length);
    for (const m of kept) {
      expect(all).toContainEqual(m);
      expect(m.distanceM).toBeGreaterThanOrEqual(999);
      expect(m.distanceM).toBeLessThanOrEqual(total - 999);
    }
    // Nothing within 1 km of the finish, and km 2 onwards survives.
    expect(kept[0].n).toBeLessThanOrEqual(2);
  });
});

describe('routePaceLegend (MAP-031)', () => {
  it('names every band slow to fast with its pace range from the band limits', () => {
    const paces = danielsPaces(50);
    const legend = routePaceLegend(paces);
    const limits = routePaceBandLimits(paces);
    expect(legend.map((e) => e.band)).toEqual([...ROUTE_PACE_BANDS]);
    expect(legend.map((e) => e.label)).toEqual([
      'Slower than easy',
      'Easy',
      'Marathon',
      'Threshold',
      'Interval',
      'Repetition',
    ]);
    expect(legend[0].range).toBe(`slower than ${formatPace(limits[0].fastSecPerKm ?? 0)}`);
    expect(legend[5].range).toBe(`faster than ${formatPace(limits[5].slowSecPerKm ?? 0)}`);
    expect(legend[2].range).toMatch(/^\d+:\d\d–\d+:\d\d\/km$/);
  });
});

describe('routeOverlay (MAP-031)', () => {
  const pts = curve(180, 37.3); // ~6.68 km
  // Easy for 3 km, then faster: two bands.
  const t = track(pts, (d) => (d < 3000 ? 330 : 250));
  const paces = danielsPaces(50);

  it("is the whole track's markers and segments with the trim off", () => {
    const o = routeOverlay(t, { unit: 'km', paces });
    expect(o.markers).toEqual(routeSplitMarkers(t, 'km'));
    expect(o.segments).toEqual(routePaceSegments(t, paces));
    expect(routeOverlay(t, { unit: 'km', paces, trimM: 0 })).toEqual(o);
  });

  it('gives no segments without paces (no VDOT yet)', () => {
    const o = routeOverlay(t, { unit: 'mi', paces: null });
    expect(o.segments).toEqual([]);
    expect(o.markers.map((m) => m.unit)).toEqual(['mi', 'mi', 'mi', 'mi']);
  });

  it('composes the MAP-012 trim functions, so its segments join into the trimmed line', () => {
    const trimM = 1200;
    const o = routeOverlay(t, { unit: 'km', paces, trimM });
    expect(o.markers).toEqual(trimmedRouteSplitMarkers(t, 'km', trimM));
    const kept = trimRouteTrack(t, trimM);
    expect(o.segments).toEqual(routePaceSegments(kept as RouteTrack, paces));
    const joined: LatLng[] = [];
    for (const [i, s] of o.segments.entries()) {
      joined.push(...(i === 0 ? s.points : s.points.slice(1)));
    }
    expect(joined).toEqual(trimRoute(pts, trimM));
  });

  it('shows nothing when the track is no longer than twice the trim', () => {
    const short = track(curve(20, 40), () => 300); // ~760 m
    expect(routeOverlay(short, { unit: 'km', paces, trimM: 500 })).toEqual({
      markers: [],
      segments: [],
    });
  });
});
