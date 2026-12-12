import os from 'node:os';
import path from 'node:path';
import { AthleteProfile } from '@stride/schemas';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DEFAULT_MODELS, type StrideConfig } from '../src/config';
import { decodePolyline, resolveActivityRoute } from '../src/science/index';
import { LocalStore } from '../src/store/index';
import { syncStrava } from '../src/sync';
import { trackStreamsResponse } from './fixtures/strava-streams';

// Deterministic, but each test syncs a real on-disk store: well under a second
// alone, yet past Vitest's 5 s default on a loaded machine. Slow is not flaky
// (docs/testing/flaky-tests.md), so the file gets an explicit budget.
vi.setConfig({ testTimeout: 30_000 });

/**
 * MAP-030: sync fetches the `latlng` stream with the others, stores the core
 * simplification of it on the cached activity, and lets it expire with it.
 * Offline: Strava is a fixture-backed `fetchImpl`.
 */

vi.setConfig({ testTimeout: 30_000 });

const DAY = 86_400_000;
const SUMMARY = '_p~iF~ps|U_ulLnnqC_mqNvxq`@';
const RL = {
  'x-ratelimit-limit': '200,2000',
  'x-ratelimit-usage': '5,10',
  'x-readratelimit-limit': '100,1000',
  'x-readratelimit-usage': '5,10',
};

const dirs: string[] = [];
afterEach(async () => {
  for (const d of dirs.splice(0)) await new LocalStore(d).clear();
});

function cfg(): StrideConfig {
  return {
    strava: {
      clientId: '1',
      clientSecret: 'secret',
      redirectUri: 'http://localhost:8721/callback',
      scopes: 'read,activity:read_all',
      apiBase: 'https://api.test/v3',
    },
    models: DEFAULT_MODELS,
    dataDir: '.unused',
    apiPort: 8720,
    apiHost: '127.0.0.1',
    apiAllowedHosts: [],
    webOrigin: 'http://localhost:5173',
  };
}

async function seededStore(): Promise<LocalStore> {
  const dir = path.join(
    os.tmpdir(),
    `stride-sync-route-${process.pid}-${Math.random().toString(36).slice(2)}`,
  );
  dirs.push(dir);
  const store = new LocalStore(dir);
  await store.saveTokens({
    accessToken: 'a',
    refreshToken: 'r',
    expiresAt: 9_999_999_999,
    athleteId: 42,
  });
  await store.saveProfile(
    AthleteProfile.parse({ thresholdSpeedMps: 3, lthr: 160, maxHr: 190, restingHr: 50 }),
  );
  return store;
}

function rawRun(id: number, startIso: string, extra: Record<string, unknown> = {}) {
  return {
    id,
    name: `Run ${id}`,
    sport_type: 'Run',
    start_date: startIso,
    start_date_local: startIso.replace('Z', ''),
    distance: 1200,
    moving_time: 300,
    elapsed_time: 300,
    total_elevation_gain: 0,
    average_speed: 4,
    has_heartrate: false,
    map: { id: `a${id}`, summary_polyline: SUMMARY },
    ...extra,
  };
}

function json(data: unknown): Response {
  return new Response(JSON.stringify(data), {
    status: 200,
    headers: { 'content-type': 'application/json', ...RL },
  });
}

describe('syncStrava: GPS-stream routes (MAP-030)', () => {
  it('stores a detailed route for GPS runs, falls back for the rest, and expires with the cache', async () => {
    const store = await seededStore();
    const raw = [
      rawRun(1, '2026-07-06T06:00:00Z'), // GPS: has a latlng stream
      rawRun(2, '2026-07-05T06:00:00Z'), // no latlng stream: summary fallback
      rawRun(3, '2026-07-04T06:00:00Z', { trainer: true, map: { summary_polyline: '' } }), // treadmill
    ];
    const streamUrls: URL[] = [];
    const fetchImpl = async (url: string): Promise<Response> => {
      const u = new URL(url);
      if (u.pathname.endsWith('/athlete/activities')) {
        if (Number(u.searchParams.get('page') ?? '1') > 1) return json([]);
        const after = Number(u.searchParams.get('after') ?? '0');
        return json(raw.filter((a) => Date.parse(a.start_date) / 1000 > after));
      }
      if (u.pathname.endsWith('/streams')) {
        streamUrls.push(u);
        const id = u.pathname.split('/').at(-2);
        return json(trackStreamsResponse({ laps: 3, noLatlng: id !== '1' }));
      }
      if (u.pathname.endsWith('/athlete')) return json({ id: 42 });
      return json({});
    };

    const T0 = Date.parse('2026-07-07T00:00:00Z');
    await syncStrava({ store, config: cfg(), fetchImpl, sleep: async () => {}, nowMs: T0 });

    // Same read-only streams endpoint, now with latlng among the keys.
    expect(streamUrls.length).toBe(3);
    for (const u of streamUrls) {
      expect(u.pathname).toMatch(/^\/v3\/activities\/\d+\/streams$/);
      expect(u.searchParams.get('keys')?.split(',')).toContain('latlng');
    }

    const stored = await store.loadActivities();
    const byId = new Map(stored.map((a) => [a.id, a]));
    const gps = byId.get('1');
    expect(gps?.route?.polyline).toBeTruthy();
    // Raw fixes are never persisted; the simplified route replaces them.
    expect(gps?.streams?.latlng).toBeUndefined();
    expect(gps?.streams?.time?.length).toBeGreaterThan(100);
    const n = decodePolyline(gps?.route?.polyline ?? '').length;
    expect(n).toBeGreaterThan(20);
    expect(gps?.route?.distanceM).toHaveLength(n);
    expect(gps?.route?.timeSec).toHaveLength(n);
    expect(resolveActivityRoute(gps as NonNullable<typeof gps>)?.source).toBe('stream');

    const noStream = byId.get('2');
    expect(noStream?.route).toBeUndefined();
    expect(resolveActivityRoute(noStream as NonNullable<typeof noStream>)?.source).toBe('summary');

    const indoor = byId.get('3');
    expect(indoor?.route).toBeUndefined();
    expect(resolveActivityRoute(indoor as NonNullable<typeof indoor>)).toBeNull();

    // An incremental sync that fetches nothing new keeps the stored route.
    const T1 = T0 + DAY;
    await syncStrava({ store, config: cfg(), fetchImpl, sleep: async () => {}, nowMs: T1 });
    expect((await store.loadActivities()).find((a) => a.id === '1')?.route?.polyline).toBe(
      gps?.route?.polyline,
    );

    // Past the 7-day cache limit the activity, and so its route, is gone.
    const T2 = T1 + 8 * DAY;
    await syncStrava({ store, config: cfg(), fetchImpl, sleep: async () => {}, nowMs: T2 });
    const after = await store.loadActivities();
    expect(after.find((a) => a.id === '1')).toBeUndefined();
    expect(after.some((a) => a.route)).toBe(false);
  });
});
