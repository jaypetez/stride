import os from 'node:os';
import path from 'node:path';
import { AthleteProfile } from '@stride/schemas';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DEFAULT_MODELS, type StrideConfig } from '../src/config';
import { LocalStore } from '../src/store/index';
import { type SyncParams, syncStrava } from '../src/sync';

// Deterministic, but each test syncs a real on-disk store: well under a second
// alone, yet past Vitest's 5 s default on a loaded machine. Slow is not flaky
// (docs/testing/flaky-tests.md), so the file gets an explicit budget.
vi.setConfig({ testTimeout: 30_000 });

// RACE-011: race results are persisted at sync, survive the 7-day raw prune,
// and user overrides always win — also across re-syncs.

const DAY = 86_400_000;
const T0 = Date.parse('2026-07-08T00:00:00Z');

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
      scopes: 'read',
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

interface RawRun {
  id: number;
  name: string;
  sport_type: string;
  start_date: string;
  start_date_local: string;
  distance: number;
  moving_time: number;
  elapsed_time: number;
  total_elevation_gain: number;
  average_speed: number;
  average_heartrate: number;
  has_heartrate: boolean;
  workout_type?: number;
}

/** A run at local time `local` (the mock's local == UTC). */
function rawRun(
  id: number,
  local: string,
  o: { name?: string; km?: number; sec?: number; hr?: number; workoutType?: number } = {},
): RawRun {
  const distance = (o.km ?? 8) * 1000;
  const moving = o.sec ?? Math.round(distance / 2.8);
  return {
    id,
    name: o.name ?? 'Run',
    sport_type: 'Run',
    start_date: `${local}Z`,
    start_date_local: local,
    distance,
    moving_time: moving,
    elapsed_time: moving,
    total_elevation_gain: 20,
    average_speed: distance / moving,
    average_heartrate: o.hr ?? 145,
    has_heartrate: true,
    ...(o.workoutType !== undefined ? { workout_type: o.workoutType } : {}),
  };
}

// Sat 2026-07-04 parkrun (VDOT ~48.4) between two easy runs.
const PARKRUN = rawRun(10, '2026-07-04T09:00:00', {
  name: 'Saturday parkrun',
  km: 5,
  sec: 1230,
  hr: 176,
});
const EASY_A = rawRun(11, '2026-07-03T07:00:00');
const EASY_B = rawRun(12, '2026-07-07T18:00:00', { name: 'Easy Run' });

function json(data: unknown): Response {
  return new Response(JSON.stringify(data), {
    status: 200,
    headers: {
      'content-type': 'application/json',
      'x-ratelimit-limit': '200,2000',
      'x-ratelimit-usage': '5,10',
      'x-readratelimit-limit': '100,1000',
      'x-readratelimit-usage': '5,10',
    },
  });
}

function mockStrava(raw: RawRun[]): SyncParams['fetchImpl'] {
  return async (url: string) => {
    const u = new URL(url);
    if (u.pathname.endsWith('/athlete/activities')) {
      const q = u.searchParams;
      if (Number(q.get('page') ?? '1') > 1) return json([]);
      const before = q.get('before') ? Number(q.get('before')) : undefined;
      const after = q.get('after') ? Number(q.get('after')) : undefined;
      return json(
        raw
          .filter((a) => {
            const t = Math.floor(Date.parse(a.start_date) / 1000);
            return (before === undefined || t < before) && (after === undefined || t > after);
          })
          .sort((a, b) => b.start_date.localeCompare(a.start_date)),
      );
    }
    return json({});
  };
}

async function seededStore(profile: Record<string, unknown> = {}): Promise<LocalStore> {
  const dir = path.join(
    os.tmpdir(),
    `stride-races-${process.pid}-${Math.random().toString(36).slice(2)}`,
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
    AthleteProfile.parse({
      // A test that sets its own VDOT anchor gets no threshold pace: under
      // PLAN-004 a stored threshold pace wins over the VDOT.
      ...('vdot' in profile ? {} : { thresholdSpeedMps: 3.0 }),
      lthr: 165,
      maxHr: 190,
      restingHr: 50,
      vdot: 55, // high: these tests don't want recalibration unless they say so
      ...profile,
    }),
  );
  return store;
}

function sync(store: LocalStore, raw: RawRun[], nowMs: number, extra: Partial<SyncParams> = {}) {
  return syncStrava({
    store,
    config: cfg(),
    fetchImpl: mockStrava(raw),
    sleep: async () => {},
    nowMs,
    ...extra,
  });
}

describe('sync — race results survive the 7-day prune', () => {
  it('persists the detected race at sync and keeps it after the raw activity is pruned', async () => {
    const store = await seededStore();
    const raw = [PARKRUN, EASY_A, EASY_B];
    const r1 = await sync(store, raw, T0);
    expect(r1.races).toBe(1);

    const stored = await store.loadRaceResults();
    const parkrun = stored.find((r) => r.activityId === '10');
    expect(parkrun).toMatchObject({
      name: 'Saturday parkrun',
      date: '2026-07-04',
      source: 'strava',
      distance: 5000,
      movingTime: 1230,
      isRace: true,
    });
    expect(parkrun?.vdot).toBeCloseTo(48.4, 1);
    expect(parkrun?.reasons[0]).toMatch(/parkrun/);
    // Plain easy runs are neither races nor near-misses: not persisted.
    expect(stored.find((r) => r.activityId === '12')).toBeUndefined();

    // 8 days later Strava returns nothing new; the raw cache expires.
    const r2 = await sync(store, [], T0 + 8 * DAY);
    expect(await store.loadActivities()).toHaveLength(0);
    expect(r2.races).toBe(1);
    expect(await store.loadRaceResults()).toEqual(stored);
  });

  it('drops the result of an activity deleted upstream (reconciliation)', async () => {
    const store = await seededStore();
    const raw = [PARKRUN, EASY_A, EASY_B];
    await sync(store, raw, T0);
    expect((await store.loadRaceResults()).map((r) => r.activityId)).toContain('10');

    // A backfill pass re-lists the whole window, so the missing parkrun is reconciled away.
    const r = await sync(store, [EASY_A, EASY_B], T0 + 3_600_000, { backfill: true });
    expect(r.deleted).toBe(1);
    expect((await store.loadRaceResults()).map((r) => r.activityId)).not.toContain('10');
  });
});

describe('sync — user overrides always win', () => {
  it('a rejected race stays rejected across re-sync and after the prune', async () => {
    const store = await seededStore();
    const raw = [PARKRUN, EASY_A, EASY_B];
    await sync(store, raw, T0);
    await store.setRaceOverride('10', 'rejected', '2026-07-08T01:00:00Z');

    // Re-sync while the raw activity is live: the scorer re-detects it...
    const r = await sync(store, raw, T0 + 3_600_000);
    expect((await store.loadRaceResults()).find((x) => x.activityId === '10')?.isRace).toBe(true);
    // ...but the override wins in the resolved view and the sync counts.
    expect(r.races).toBe(0);
    const resolved = await store.loadResolvedRaceResults();
    expect(resolved.find((x) => x.activityId === '10')).toMatchObject({
      isRace: false,
      detectedIsRace: true,
      decidedBy: 'user',
      override: 'rejected',
    });

    // Sync never touches the overrides file.
    expect(await store.loadRaceOverrides()).toEqual([
      { activityId: '10', verdict: 'rejected', setAt: '2026-07-08T01:00:00Z' },
    ]);

    // Still rejected once the raw data is gone.
    await sync(store, [], T0 + 8 * DAY);
    expect(await store.loadActivities()).toHaveLength(0);
    const after = await store.loadResolvedRaceResults();
    expect(after.find((x) => x.activityId === '10')?.isRace).toBe(false);
  });

  it('a confirmed low-scoring run is persisted (so it outlives the prune) and counts as a race', async () => {
    const store = await seededStore();
    const raw = [PARKRUN, EASY_A, EASY_B];
    await store.setRaceOverride('12', 'confirmed', '2026-07-07T20:00:00Z');
    const r = await sync(store, raw, T0);
    expect(r.races).toBe(2);
    await sync(store, [], T0 + 8 * DAY);
    expect(await store.loadActivities()).toHaveLength(0);
    const resolved = await store.loadResolvedRaceResults();
    expect(resolved.find((x) => x.activityId === '12')).toMatchObject({
      isRace: true,
      detectedIsRace: false,
      decidedBy: 'user',
    });
  });

  it('clearing an override restores the scorer verdict', async () => {
    const store = await seededStore();
    await sync(store, [PARKRUN], T0);
    await store.setRaceOverride('10', 'rejected');
    expect((await store.loadResolvedRaceResults())[0].isRace).toBe(false);
    expect(await store.clearRaceOverride('10')).toBe(true);
    expect(await store.clearRaceOverride('10')).toBe(false);
    expect((await store.loadResolvedRaceResults())[0].isRace).toBe(true);
  });

  it('setting an override twice keeps one record (the latest)', async () => {
    const store = await seededStore();
    await store.setRaceOverride('10', 'rejected', 'a');
    await store.setRaceOverride('10', 'confirmed', 'b');
    expect(await store.loadRaceOverrides()).toEqual([
      { activityId: '10', verdict: 'confirmed', setAt: 'b' },
    ]);
  });
});

describe('sync — races recalibrate anchors', () => {
  it('a race VDOT that beats the anchor raises vdot and threshold speed', async () => {
    const store = await seededStore({ vdot: 44 });
    const r = await sync(store, [PARKRUN, EASY_A], T0);
    expect(r.anchorRecalibration).toMatchObject({ activityId: '10', fromVdot: 44 });
    const profile = await store.loadProfile();
    expect(profile?.vdot).toBeCloseTo(48.4, 1);
    expect(profile?.thresholdSpeedMps).toBe(r.anchorRecalibration?.thresholdSpeedMps);
    expect(profile?.thresholdSpeedMps).toBeGreaterThan(3.0);
    expect(profile?.anchorsUpdatedAt).toBe(new Date(T0).toISOString());

    // Idempotent: the same race does not recalibrate again.
    const again = await sync(store, [PARKRUN, EASY_A], T0 + 3_600_000);
    expect(again.anchorRecalibration).toBeUndefined();
  });

  // #1015: the sync read the profile at its start; what is saved meanwhile must survive.
  it.each([
    ['recalibrates', { vdot: 44 }],
    [
      'fills in missing anchors',
      { thresholdSpeedMps: undefined, lthr: undefined, vdot: undefined },
    ],
  ])('keeps a health screening saved while a sync that %s is running', async (_, anchors) => {
    const store = await seededStore(anchors);
    const strava = mockStrava([PARKRUN, EASY_A]) as NonNullable<SyncParams['fetchImpl']>;
    let screened = false;
    await sync(store, [], T0, {
      fetchImpl: async (url, init) => {
        if (!screened) {
          screened = true;
          const current = await store.loadProfile();
          await store.saveProfile(
            AthleteProfile.parse({ ...current, healthFlags: ['chest pain'], units: 'imperial' }),
          );
        }
        return strava(url, init);
      },
    });
    const profile = await store.loadProfile();
    expect(profile?.anchorsUpdatedAt).toBe(new Date(T0).toISOString());
    expect(profile?.vdot).toBeGreaterThan(44);
    expect(profile).toMatchObject({ healthFlags: ['chest pain'], units: 'imperial' });
  });

  it('a slower race does not lower the anchor', async () => {
    const store = await seededStore({ vdot: 55 });
    const r = await sync(store, [PARKRUN], T0);
    expect(r.anchorRecalibration).toBeUndefined();
    expect((await store.loadProfile())?.vdot).toBe(55);
  });

  it('a rejected race does not recalibrate', async () => {
    const store = await seededStore({ vdot: 44 });
    await store.setRaceOverride('10', 'rejected');
    const r = await sync(store, [PARKRUN], T0);
    expect(r.anchorRecalibration).toBeUndefined();
    expect((await store.loadProfile())?.vdot).toBe(44);
  });

  it('a source race flag alone is enough to persist a race', async () => {
    const store = await seededStore();
    const flagged = rawRun(20, '2026-07-07T18:00:00', { km: 7.3, workoutType: 1 });
    const r = await sync(store, [flagged], T0);
    expect(r.races).toBe(1);
    expect((await store.loadRaceResults())[0].reasons[0]).toMatch(/Marked as a race/);
  });
});
