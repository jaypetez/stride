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

function mockStrava(
  raw: RawRun[],
  streamsById: Record<string, { time: number[]; distance: number[] }> = {},
): SyncParams['fetchImpl'] {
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
    const m = u.pathname.match(/\/activities\/(\d+)\/streams/);
    if (m) {
      const s = streamsById[m[1]];
      return json(s ? { time: { data: s.time }, distance: { data: s.distance } } : {});
    }
    return json({});
  };
}

// RACE-013: per-activity segment efforts are stored durably at sync (they
// outlive the 7-day raw prune), whole-race times count, rejected races don't,
// and a PR is replaced only by a strictly faster effort.

async function seededStore(): Promise<LocalStore> {
  const dir = path.join(
    os.tmpdir(),
    `stride-prs-${process.pid}-${Math.random().toString(36).slice(2)}`,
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
      thresholdSpeedMps: 3.0,
      lthr: 165,
      maxHr: 190,
      restingHr: 50,
      vdot: 55,
    }),
  );
  return store;
}

/** 1 Hz streams at a constant speed (m/s) for `meters`. */
function steady(speed: number, meters: number): { time: number[]; distance: number[] } {
  const time: number[] = [];
  const distance: number[] = [];
  for (let t = 0; t * speed <= meters; t++) {
    time.push(t);
    distance.push(t * speed);
  }
  return { time, distance };
}

function sync(
  store: LocalStore,
  raw: RawRun[],
  nowMs: number,
  streams: Record<string, { time: number[]; distance: number[] }> = {},
  extra: Partial<SyncParams> = {},
) {
  return syncStrava({
    store,
    config: cfg(),
    fetchImpl: mockStrava(raw, streams),
    sleep: async () => {},
    nowMs,
    ...extra,
  });
}

describe('sync — personal records', () => {
  it('stores segment efforts and race times durably and they survive the raw prune', async () => {
    const store = await seededStore();
    const r1 = await sync(store, [PARKRUN, EASY_A, EASY_B], T0, {
      '11': steady(2.8, 8000),
      '12': steady(3.2, 8000),
    });
    // 400 m..5k from the easy runs' streams; the parkrun's 5k race time beats them.
    expect(r1.newPrs).toEqual(['400m', '1k', '1mi', '5k']);
    const efforts = await store.loadBestEfforts();
    expect(new Set(efforts.map((e) => e.activityId))).toEqual(new Set(['11', '12']));

    let prs = await store.loadPersonalRecords('2026-07-08');
    const by = Object.fromEntries(prs.records.map((r) => [r.distance, r]));
    expect(by['5k'].best).toMatchObject({ method: 'race', activityId: '10', timeSec: 1230 });
    expect(by['1k'].best).toMatchObject({ method: 'segment', activityId: '12', timeSec: 312.5 });
    // The slower run 11 came first, so the 1k history is 11 -> 12.
    expect(by['1k'].history.map((e) => e.activityId)).toEqual(['11', '12']);
    expect(by['1k'].isNew).toBe(true);

    // 30 days later every raw activity is pruned; the PR ledger is not.
    const r2 = await sync(store, [], T0 + 30 * DAY);
    expect(r2.newPrs).toEqual([]);
    expect(await store.loadActivities()).toHaveLength(0);
    prs = await store.loadPersonalRecords('2026-08-07');
    expect(prs.records.map((r) => r.distance)).toEqual(['400m', '1k', '1mi', '5k']);
    expect(prs.records.every((r) => !r.isNew)).toBe(true);
  });

  it('replaces a PR only with a strictly faster effort', async () => {
    const store = await seededStore();
    await sync(store, [EASY_A], T0, { '11': steady(3, 2000) });
    const tie = rawRun(13, '2026-07-08T07:00:00');
    const r = await sync(store, [EASY_A, tie], T0 + DAY, {
      '11': steady(3, 2000),
      '13': steady(3, 2000),
    });
    expect(r.newPrs).toEqual([]);
    const prs = await store.loadPersonalRecords('2026-07-09');
    expect(prs.records[0].best.activityId).toBe('11');
    expect(prs.records[0].history).toHaveLength(1);

    const faster = rawRun(14, '2026-07-08T18:00:00');
    const r2 = await sync(store, [EASY_A, tie, faster], T0 + 2 * DAY, {
      '11': steady(3, 2000),
      '13': steady(3, 2000),
      '14': steady(3.1, 2000),
    });
    expect(r2.newPrs).toEqual(['400m', '1k', '1mi']);
    const after = await store.loadPersonalRecords('2026-07-10');
    expect(after.records[0].history.map((e) => e.activityId)).toEqual(['11', '14']);
  });

  it('a rejected race stops counting immediately; a deleted activity loses its efforts', async () => {
    const store = await seededStore();
    const mid = rawRun(15, '2026-07-05T07:00:00');
    await sync(store, [EASY_A, PARKRUN, mid, EASY_B], T0, { '15': steady(2.8, 8000) });
    expect(
      (await store.loadPersonalRecords('2026-07-08')).records.find((r) => r.distance === '5k')?.best
        .activityId,
    ).toBe('10');

    await store.setRaceOverride('10', 'rejected', '2026-07-08T01:00:00Z');
    const prs = await store.loadPersonalRecords('2026-07-08');
    expect(prs.records.find((r) => r.distance === '5k')?.best).toMatchObject({
      activityId: '15',
      method: 'segment',
    });

    // Reconciliation (backfill re-lists the window) removes the deleted run's efforts.
    const r = await sync(store, [EASY_A, PARKRUN, EASY_B], T0 + 3_600_000, {}, { backfill: true });
    expect(r.deleted).toBe(1);
    expect(await store.loadBestEfforts()).toEqual([]);
  });

  it('drops the records and race result of a run changed to a ride (#1152)', async () => {
    const store = await seededStore();
    // The watch was left on Run: a 5 km "race" at bike speed.
    const bike = rawRun(20, '2026-07-05T09:00:00', {
      name: 'Sunday 5k race',
      km: 5,
      sec: 900,
      hr: 170,
      workoutType: 1,
    });
    const streams = { '20': steady(5000 / 900, 5000), '11': steady(2.8, 8000) };
    await sync(store, [EASY_A, bike], T0, streams);
    expect((await store.loadBestEfforts()).some((e) => e.activityId === '20')).toBe(true);
    expect((await store.loadRaceResults()).map((r) => r.activityId)).toContain('20');

    const ride = { ...bike, sport_type: 'Ride' };
    await sync(store, [EASY_A, ride], T0 + 3_600_000, streams, { backfill: true });
    const efforts = await store.loadBestEfforts();
    expect(efforts.some((e) => e.activityId === '20')).toBe(false);
    // The real run keeps its own.
    expect(efforts.some((e) => e.activityId === '11')).toBe(true);
    expect((await store.loadRaceResults()).map((r) => r.activityId)).not.toContain('20');
  });
});
