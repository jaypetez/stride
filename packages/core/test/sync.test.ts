import { readFile, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { AthleteProfile } from '@stride/schemas';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DEFAULT_MODELS, type StrideConfig } from '../src/config';
import { buildPmcSeries, toDailyLoads } from '../src/science/pmc';
import { LocalStore } from '../src/store/index';
import { mapActivity } from '../src/strava/index';
import { type SyncParams, syncStrava } from '../src/sync';

// Deterministic, but each test syncs a real on-disk store: well under a second
// alone, yet past Vitest's 5 s default on a loaded machine. Slow is not flaky
// (docs/testing/flaky-tests.md), so the file gets an explicit budget.
vi.setConfig({ testTimeout: 30_000 });

// Each case runs in ~60 ms locally, but the shared windows-latest runner has hit
// the 5 s default since #570 grew the sync path (race detection at sync time).
vi.setConfig({ testTimeout: 30_000 });

// --- test scaffolding -------------------------------------------------------

const DAY = 86_400_000;

const dirs: string[] = [];
function tmpStore(): LocalStore {
  const dir = path.join(
    os.tmpdir(),
    `stride-sync-${process.pid}-${Math.random().toString(36).slice(2)}`,
  );
  dirs.push(dir);
  return new LocalStore(dir);
}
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

const PROFILE = AthleteProfile.parse({
  thresholdSpeedMps: 3.0,
  lthr: 160,
  maxHr: 190,
  restingHr: 50,
});

const RL_HEADERS = {
  'x-ratelimit-limit': '200,2000',
  'x-ratelimit-usage': '5,10',
  'x-readratelimit-limit': '100,1000',
  'x-readratelimit-usage': '5,10',
};

function jsonResponse(data: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'content-type': 'application/json', ...headers },
  });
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
  manual?: boolean;
}

function rawRun(id: number, startMs: number, speed = 2.8): RawRun {
  const iso = new Date(startMs).toISOString();
  const km = 8;
  const distance = km * 1000;
  const movingTime = Math.round(distance / speed);
  return {
    id,
    name: 'Run',
    sport_type: 'Run',
    start_date: iso,
    start_date_local: iso.replace('Z', ''),
    distance,
    moving_time: movingTime,
    elapsed_time: movingTime,
    total_elevation_gain: 20,
    average_speed: speed,
    average_heartrate: 150,
    has_heartrate: true,
  };
}

/** A run every `stepDays` days, `count` of them, ending `endMs`. */
function history(endMs: number, count: number, stepDays = 2): RawRun[] {
  return Array.from({ length: count }, (_, i) =>
    rawRun(1000 + i, endMs - (count - 1 - i) * stepDays * DAY),
  );
}

interface MockOptions {
  raw: RawRun[];
  /** Return 429 for activity pages with page number greater than this. */
  failPageAfter?: number;
  retryAfter?: string;
  /** Answer the stream call of this activity id with this HTTP status. */
  streamStatus?: Record<number, number>;
  /** List oldest first when `after` is given (Strava does not document the order). */
  afterOldestFirst?: boolean;
}

function mockStrava(opts: MockOptions) {
  const calls = { activityQueries: [] as URLSearchParams[], streams: 0, streamIds: [] as string[] };
  const fetchImpl = async (url: string): Promise<Response> => {
    const u = new URL(url);
    if (u.pathname.endsWith('/athlete/activities')) {
      const q = u.searchParams;
      calls.activityQueries.push(q);
      const page = Number(q.get('page') ?? '1');
      const perPage = Number(q.get('per_page') ?? '200');
      const before = q.get('before') ? Number(q.get('before')) : undefined;
      const after = q.get('after') ? Number(q.get('after')) : undefined;
      if (opts.failPageAfter !== undefined && page > opts.failPageAfter) {
        return jsonResponse(
          { message: 'Rate Limit Exceeded' },
          429,
          opts.retryAfter ? { 'retry-after': opts.retryAfter } : {},
        );
      }
      const filtered = opts.raw
        .filter((a) => {
          const t = Math.floor(Date.parse(a.start_date) / 1000);
          if (before !== undefined && !(t < before)) return false;
          if (after !== undefined && !(t > after)) return false;
          return true;
        })
        .sort((a, b) => b.start_date.localeCompare(a.start_date)); // newest first
      if (after !== undefined && opts.afterOldestFirst) filtered.reverse();
      const slice = filtered.slice((page - 1) * perPage, (page - 1) * perPage + perPage);
      return jsonResponse(slice, 200, RL_HEADERS);
    }
    if (u.pathname.includes('/streams')) {
      calls.streams++;
      calls.streamIds.push(u.pathname.split('/').at(-2) ?? '');
      const status = opts.streamStatus?.[Number(u.pathname.split('/').at(-2))];
      if (status) return jsonResponse({ message: 'Record Not Found' }, status, RL_HEADERS);
      return jsonResponse({}, 200, RL_HEADERS);
    }
    if (u.pathname.endsWith('/athlete')) return jsonResponse({ id: 42 }, 200, RL_HEADERS);
    return jsonResponse({}, 200, RL_HEADERS);
  };
  return { fetchImpl, calls };
}

async function seededStore(): Promise<LocalStore> {
  const store = tmpStore();
  await store.saveTokens({
    accessToken: 'a',
    refreshToken: 'r',
    expiresAt: 9_999_999_999,
    athleteId: 42,
  });
  await store.saveProfile(PROFILE);
  return store;
}

function baseParams(store: LocalStore, fetchImpl: SyncParams['fetchImpl']): SyncParams {
  return { store, config: cfg(), fetchImpl, sleep: async () => {} };
}

// --- tests ------------------------------------------------------------------

describe('syncStrava — prune-but-PMC-survives (headline invariant)', () => {
  it('prunes raw at 7 days but keeps the durable PMC intact', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    // Backfill: 15 runs over ~40 days, all fetched now (fetchedAt = T0).
    const raw = history(Date.parse('2026-07-01T06:00:00Z'), 15, 3);
    const { fetchImpl } = mockStrava({ raw });

    const r1 = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    expect(r1.mode).toBe('backfill');
    expect(r1.fetched).toBe(15);

    const dailyBefore = await store.loadDailyLoads();
    expect(dailyBefore.length).toBeGreaterThan(0);
    const pmcBefore = buildPmcSeries(dailyBefore);
    expect((await store.loadActivities()).length).toBe(15);

    // 8 days later, nothing new. Raw expires; the durable series must not.
    const T1 = T0 + 8 * DAY;
    const r2 = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T1 });
    expect(r2.mode).toBe('incremental');

    expect(await store.loadActivities()).toHaveLength(0); // raw pruned
    const dailyAfter = await store.loadDailyLoads();
    // The daily-load aggregate (tss per date) is unchanged, so the recomputed
    // PMC is byte-for-byte the pre-prune series. This is the compliance +
    // correctness proof: §4 raw cache expires, §7 derived series persists.
    expect(buildPmcSeries(dailyAfter)).toEqual(pmcBefore);
    expect(pmcBefore.length).toBeGreaterThan(30);
  });
});

describe('syncStrava — backfill paging', () => {
  it('pages through 450 activities (200/page) and marks backfill complete', async () => {
    const store = await seededStore();
    const raw = history(Date.parse('2026-07-01T06:00:00Z'), 450, 1);
    const { fetchImpl, calls } = mockStrava({ raw });
    const T0 = Date.parse('2026-07-02T00:00:00Z');

    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    expect(r.mode).toBe('backfill');
    expect(r.fetched).toBe(450);
    expect(calls.activityQueries.length).toBe(3); // 200 + 200 + 50 (short page)

    const state = await store.loadSyncState();
    expect(state?.backfillComplete).toBe(true);
    expect(state?.backfillCursor).toBeUndefined();
    expect(state?.athleteId).toBe(42);
  });
});

describe('syncStrava — incremental watermark', () => {
  it('sends `after` and fetches only new activities after backfill', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    // History ends 2 days before T0, so nothing is inside the 24h overlap.
    const raw = history(Date.parse('2026-07-06T06:00:00Z'), 6, 2);
    const { fetchImpl, calls } = mockStrava({ raw });

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 }); // backfill
    calls.activityQueries.length = 0;

    // A brand-new run lands at T0; incremental should fetch just that one.
    raw.push(rawRun(9999, T0));
    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 + 3_600_000 });

    expect(r.mode).toBe('incremental');
    expect(calls.activityQueries.some((q) => q.has('after'))).toBe(true);
    expect(r.fetched).toBe(1);
  });
});

describe('syncStrava — rate-limit degrade', () => {
  it('saves partial results, does not throw, and records a resume cursor', async () => {
    const store = await seededStore();
    const raw = history(Date.parse('2026-07-01T06:00:00Z'), 450, 1);
    // Page 1 succeeds, page 2+ persistently 429s.
    const { fetchImpl } = mockStrava({ raw, failPageAfter: 1, retryAfter: '1' });
    const T0 = Date.parse('2026-07-02T00:00:00Z');
    let rateLimitHits = 0;

    const r = await syncStrava({
      ...baseParams(store, fetchImpl),
      nowMs: T0,
      onRateLimit: () => {
        rateLimitHits++;
      },
    });

    expect(r.mode).toBe('backfill');
    expect(r.fetched).toBe(200); // only page 1 survived
    expect(rateLimitHits).toBeGreaterThan(0);
    expect((await store.loadActivities()).length).toBe(200); // partial saved

    const state = await store.loadSyncState();
    expect(state?.backfillComplete).toBe(false);
    expect(state?.backfillCursor).toBeDefined();
  });
});

describe('syncStrava — resuming a truncated first backfill (#1014)', () => {
  it('fetches the runs done between the truncated sync and the resumed one', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-02T00:00:00Z');
    const raw = history(Date.parse('2026-07-01T06:00:00Z'), 450, 1);
    const mock: MockOptions = { raw, failPageAfter: 1, retryAfter: '1' };
    const { fetchImpl } = mockStrava(mock);

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    // A run a day for 5 days, then the rate limit is over and the backfill resumes.
    mock.failPageAfter = undefined;
    for (let i = 0; i < 5; i++) raw.push(rawRun(9001 + i, T0 + (i + 0.25) * DAY));
    const T1 = T0 + 5 * DAY;
    const resumed = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T1 });
    expect(resumed.mode).toBe('backfill');
    const state = await store.loadSyncState();
    expect(state?.backfillComplete).toBe(true);
    // The resumed pass looked only at older runs, so the watermark must not move.
    expect(state?.lastSyncedAt).toBe(new Date(T0).toISOString());

    const next = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T1 + 3_600_000 });
    expect(next.mode).toBe('incremental');
    const ids = (await store.loadActivities()).map((a) => a.id);
    expect(ids).toEqual(expect.arrayContaining(['9001', '9002', '9003', '9004', '9005']));
    expect(ids).toHaveLength(455);
    expect((await store.loadSyncState())?.lastSyncedAt).toBe(
      new Date(T1 + 3_600_000).toISOString(),
    );
  });
});

describe('syncStrava — late uploads (#1026) and skipped streams (#1027)', () => {
  const T0 = Date.parse('2026-07-08T00:00:00Z');
  const HOUR = 3_600_000;

  it('finds a run uploaded days after it was done, in one list request', async () => {
    const store = await seededStore();
    const raw = [rawRun(1, T0 - 3 * DAY)];
    const { fetchImpl, calls } = mockStrava({ raw });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });

    raw.push(rawRun(2, T0 - 5 * DAY)); // done 5 days ago, uploaded only now
    calls.activityQueries.length = 0;
    calls.streamIds.length = 0;
    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 + HOUR });

    expect(r).toMatchObject({ mode: 'incremental', fetched: 1, enriched: 1, total: 2 });
    expect(calls.activityQueries).toHaveLength(1);
    expect(calls.streamIds).toEqual(['2']); // the cached run costs no extra request
    expect((await store.loadDailyLoads()).map((d) => d.date)).toContain('2026-07-03');
  });

  // Eight syncs: up to 30 s on a busy Windows runner (4 s for this whole file on Linux).
  it('does not keep a cached run past 7 days by listing it again', async () => {
    const store = await seededStore();
    const { fetchImpl } = mockStrava({ raw: [rawRun(1, T0 - 2 * DAY)] });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    const load = await store.loadDailyLoads();
    for (let day = 1; day <= 6; day++) {
      await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 + day * DAY });
      const [run] = await store.loadActivities();
      expect(run?.fetchedAt).toBe(new Date(T0).toISOString());
    }
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 + 7 * DAY + HOUR });
    expect(await store.loadActivities()).toEqual([]);
    expect((await store.loadDailyLoads()).map((d) => d.tss)).toEqual(load.map((d) => d.tss));
  }, 120_000);

  it('--reconcile keeps the cached runs Strava still lists', async () => {
    const store = await seededStore();
    const raw = [4, 3, 2].map((days) => rawRun(days, T0 - days * DAY));
    const { fetchImpl } = mockStrava({ raw });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    raw.splice(1, 1); // run 3 is deleted on Strava
    const r = await syncStrava({
      ...baseParams(store, fetchImpl),
      nowMs: T0 + HOUR,
      reconcile: true,
    });
    expect(r.deleted).toBe(1);
    expect((await store.loadActivities()).map((a) => a.id).sort()).toEqual(['2', '4']);
  });

  it('gets streams the rate limit skipped on a later sync, then stops asking', async () => {
    const store = await seededStore();
    const raw = [rawRun(1, T0 - 3 * DAY), rawRun(2, T0 - 2 * DAY)];
    const mock: MockOptions = { raw, streamStatus: { 1: 429, 2: 429 } };
    const { fetchImpl, calls } = mockStrava(mock);
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    expect((await store.loadActivities()).some((a) => a.streams)).toBe(false);

    mock.streamStatus = undefined;
    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 + HOUR });
    expect(r.enriched).toBe(2);
    expect((await store.loadActivities()).every((a) => a.streams)).toBe(true);

    calls.streams = 0;
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 + 2 * HOUR });
    expect(calls.streams).toBe(0);
  });

  it('never asks for the streams of a manual entry', async () => {
    const store = await seededStore();
    const { fetchImpl, calls } = mockStrava({
      raw: [{ ...rawRun(1, T0 - DAY / 2), manual: true }],
    });
    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    expect(r).toMatchObject({ fetched: 1, enriched: 0, total: 1 });
    expect(calls.streams).toBe(0);
  });
});

describe('syncStrava — a run without streams (#1013)', () => {
  const T0 = Date.parse('2026-07-08T00:00:00Z');

  it('keeps the summary on a 404 and still enriches the other runs', async () => {
    const store = await seededStore();
    const raw = [rawRun(1, T0 - 2 * DAY), rawRun(2, T0 - DAY)];
    const { fetchImpl, calls } = mockStrava({ raw, streamStatus: { 2: 404 } });

    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });

    expect(calls.streams).toBe(2);
    expect(r).toMatchObject({ fetched: 2, enriched: 1, total: 2 });
    const stored = await store.loadActivities();
    expect(stored.find((a) => a.id === '2')).toMatchObject({ distance: 8000 });
    expect(stored.find((a) => a.id === '2')?.streams).toBeUndefined();
    expect(await store.loadDailyLoads()).toHaveLength(2);
    expect((await store.loadSyncState())?.lastSyncedAt).toBe(new Date(T0).toISOString());
  });

  it('still fails on any other upstream error', async () => {
    const store = await seededStore();
    const { fetchImpl } = mockStrava({ raw: [rawRun(1, T0 - DAY)], streamStatus: { 1: 401 } });
    await expect(syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 })).rejects.toThrow(
      /failed \(401\)/,
    );
  });
});

describe('syncStrava — deletion reconciliation', () => {
  it('removes locally stored activities deleted upstream (opt-in --reconcile)', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    // Three recent runs (within the incremental overlap window).
    const a = rawRun(1, T0 - 10 * 3_600_000);
    const b = rawRun(2, T0 - 6 * 3_600_000);
    const c = rawRun(3, T0 - 2 * 3_600_000);
    const raw = [a, b, c];
    const { fetchImpl } = mockStrava({ raw });

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 }); // backfill: 3 stored
    expect((await store.loadActivities()).length).toBe(3);

    // b is deleted on Strava.
    raw.splice(1, 1);
    const r = await syncStrava({
      ...baseParams(store, fetchImpl),
      nowMs: T0 + 3_600_000,
      reconcile: true,
    });

    expect(r.deleted).toBe(1);
    expect((await store.loadActivities()).map((x) => x.id).sort()).toEqual(['1', '3']);
    const state = await store.loadSyncState();
    expect(state?.lastReconcileAt).toBeDefined();
  });
});

describe('syncStrava — reconciliation keeps the durable series authoritative', () => {
  // Two runs on the SAME day (D1) + one on another day (D2), plus older/newer
  // guard runs so the reconciliation window brackets the deleted activities.
  const T0 = Date.parse('2026-07-02T12:00:00Z');
  const gOld = () => rawRun(10, Date.parse('2026-06-20T06:00:00Z'));
  const a2 = () => rawRun(21, Date.parse('2026-06-25T05:00:00Z')); // D1 (earlier)
  const a1 = () => rawRun(22, Date.parse('2026-06-25T07:00:00Z')); // D1 (later)
  const lone = () => rawRun(30, Date.parse('2026-06-27T06:00:00Z')); // D2 (sole activity)
  const gNew = () => rawRun(40, Date.parse('2026-07-01T06:00:00Z'));
  const D1 = '2026-06-25';
  const D2 = '2026-06-27';

  it('drops a same-day pair to the survivor, and removes a fully-emptied day', async () => {
    const store = await seededStore();
    const raw = [gOld(), a2(), a1(), lone(), gNew()];
    const { fetchImpl } = mockStrava({ raw });

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 }); // backfill: 5 stored
    const before = await store.loadDailyLoads();
    const d1Before = before.find((d) => d.date === D1)?.tss ?? 0;
    const singleLoad = toDailyLoads([mapActivity(a1(), new Date(T0).toISOString())], PROFILE)[0]
      .tss;
    expect(d1Before).toBeCloseTo(singleLoad * 2, 5); // a1 + a2

    // (A) One of the same-day pair is deleted upstream. Reconcile.
    raw.splice(
      raw.findIndex((r) => r.id === 21),
      1,
    );
    const rA = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0, backfill: true });
    expect(rA.deleted).toBe(1);
    const afterA = await store.loadDailyLoads();
    const d1After = afterA.find((d) => d.date === D1)?.tss ?? 0;
    expect(d1After).toBeCloseTo(singleLoad, 5); // dropped to the survivor's load
    expect(d1After).toBeLessThan(d1Before);
    expect(afterA.find((d) => d.date === D2)).toBeDefined(); // untouched day still there

    // (B) The ONLY activity on D2 is deleted upstream. Reconcile.
    raw.splice(
      raw.findIndex((r) => r.id === 30),
      1,
    );
    const rB = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0, backfill: true });
    expect(rB.deleted).toBe(1);
    const afterB = await store.loadDailyLoads();
    // The date is REMOVED (not left as stale phantom load).
    expect(afterB.find((d) => d.date === D2)).toBeUndefined();

    // The durable PMC now matches a PMC recomputed straight from retained raw —
    // i.e. no phantom load lingers anywhere in the series.
    const durablePmc = buildPmcSeries(afterB);
    const rawPmc = buildPmcSeries(toDailyLoads(await store.loadActivities(), PROFILE));
    expect(durablePmc).toEqual(rawPmc);
  });
});

describe('syncStrava — idempotency', () => {
  it('two identical syncs produce a byte-identical daily-loads.json', async () => {
    const store = await seededStore();
    const raw = history(Date.parse('2026-07-01T06:00:00Z'), 12, 2);
    const { fetchImpl } = mockStrava({ raw });
    const T0 = Date.parse('2026-07-02T00:00:00Z');

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    const first = await readFile(path.join(store.dir, 'daily-loads.json'), 'utf8');
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    const second = await readFile(path.join(store.dir, 'daily-loads.json'), 'utf8');

    expect(second).toBe(first);
  });
});

describe('syncStrava — migration seed (existing user upgrade)', () => {
  it('seeds the durable series from existing raw BEFORE the first prune', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-20T00:00:00Z');
    // Existing user: raw activities present but NO durable series yet, and the
    // raw was fetched 10 days ago (so it will be pruned on this sync).
    const staleFetched = new Date(T0 - 10 * DAY).toISOString();
    const existing = history(Date.parse('2026-07-08T06:00:00Z'), 5, 2).map((r) =>
      mapActivity(r, staleFetched),
    );
    await store.saveActivities(existing);
    expect(await store.loadDailyLoads()).toEqual([]);

    // Nothing new to fetch.
    const { fetchImpl } = mockStrava({ raw: [] });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });

    // Raw is pruned (stale), but the durable series was seeded first, so the
    // PMC never collapses to zero on upgrade.
    expect(await store.loadActivities()).toHaveLength(0);
    const daily = await store.loadDailyLoads();
    expect(daily.length).toBe(5);
    expect(buildPmcSeries(daily).length).toBeGreaterThan(0);
  });
});

describe('syncStrava — truncated rebuild preserves durable history', () => {
  it('does NOT wholesale-replace the durable series when the rebuild fetch is rate-limited', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-02T00:00:00Z');
    // 210 runs, one per day → 210 durable daily-load days after a full backfill.
    const raw = history(Date.parse('2026-07-01T06:00:00Z'), 210, 1);
    const { fetchImpl } = mockStrava({ raw });

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    const before = await store.loadDailyLoads();
    expect(before.length).toBe(210);
    const oldest = before[0].date;

    // Rebuild, but page 2+ persistently rate-limits: only the newest 200 come
    // back (reachedEnd=false, rateLimited=true) — a truncated rebuild.
    const failing = mockStrava({ raw, failPageAfter: 1, retryAfter: '1' });
    const r = await syncStrava({
      ...baseParams(store, failing.fetchImpl),
      nowMs: T0,
      rebuild: true,
    });
    expect(r.mode).toBe('rebuild');
    expect(r.fetched).toBe(200); // truncated to page 1

    const after = await store.loadDailyLoads();
    // The bug wholesale-replaced with only the 200 fetched days, wiping the 10
    // oldest. The fix falls back to the safe merge, so all 210 days survive.
    expect(after.length).toBe(210);
    expect(after.find((d) => d.date === oldest)).toBeDefined();
  });
});

describe('syncStrava — truncated incremental keeps the watermark', () => {
  it('does NOT advance lastSyncedAt when the incremental fetch is rate-limit-truncated', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    // History ends 2 days before T0 (nothing inside the 24h overlap window).
    const raw = history(Date.parse('2026-07-06T06:00:00Z'), 6, 2);
    const healthy = mockStrava({ raw });

    await syncStrava({ ...baseParams(store, healthy.fetchImpl), nowMs: T0 }); // backfill completes
    const priorWatermark = (await store.loadSyncState())?.lastSyncedAt;
    expect(priorWatermark).toBeDefined();

    // A later incremental sync immediately rate-limits (page 1 429s): 0 fetched,
    // rateLimited=true, reachedEnd=false — a truncated incremental.
    const failing = mockStrava({ raw, failPageAfter: 0, retryAfter: '1' });
    const T1 = T0 + 3_600_000;
    const r = await syncStrava({ ...baseParams(store, failing.fetchImpl), nowMs: T1 });
    expect(r.mode).toBe('incremental');
    expect(r.fetched).toBe(0);

    // The bug advanced the watermark to T1, orphaning any activity that landed
    // in the gap. The fix keeps the prior watermark so the next run re-fetches.
    const after = await store.loadSyncState();
    expect(after?.lastSyncedAt).toBe(priorWatermark);
    expect(after?.lastSyncedAt).not.toBe(new Date(T1).toISOString());
  });
});

describe('syncStrava — incremental stopped by the page budget (AUD-006)', () => {
  it('does NOT advance the watermark past unseen activities when paging stops before the end', async () => {
    const store = await seededStore();
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    const raw = history(Date.parse('2026-07-06T06:00:00Z'), 6, 2);
    const { fetchImpl } = mockStrava({ raw });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 }); // backfill completes
    const priorWatermark = (await store.loadSyncState())?.lastSyncedAt;

    // 250 new activities land: more than one 200-activity page.
    for (let i = 0; i < 250; i++) raw.push(rawRun(20_000 + i, T0 + (i + 1) * 60_000));
    const T1 = T0 + DAY;
    const partial = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T1, pages: 1 });
    expect(partial.mode).toBe('incremental');
    expect(partial.fetched).toBe(200); // a full page: the end was NOT reached
    expect((await store.loadSyncState())?.lastSyncedAt).toBe(priorWatermark);

    // With budget to finish, the next run reaches the end and advances.
    const T2 = T1 + 3_600_000;
    const full = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T2 });
    expect(full.fetched).toBeGreaterThanOrEqual(250);
    expect((await store.loadSyncState())?.lastSyncedAt).toBe(new Date(T2).toISOString());
  });
});

describe('syncStrava — more activities waiting than two pages (#1053)', () => {
  const T0 = Date.parse('2026-07-08T00:00:00Z');

  it.each([
    ['newest first', false],
    ['oldest first', true],
  ])('catches up on 450 runs listed %s', async (_order, afterOldestFirst) => {
    const store = await seededStore();
    const raw = history(Date.parse('2026-07-06T06:00:00Z'), 6, 2);
    const { fetchImpl } = mockStrava({ raw, afterOldestFirst });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });

    for (let i = 0; i < 450; i++) raw.push(rawRun(20_000 + i, T0 + (i + 1) * (DAY / 2)));
    const T1 = T0 + 226 * DAY;
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T1 });

    const ids = new Set((await store.loadActivities()).map((a) => a.id));
    expect(raw.filter((r) => r.id >= 20_000 && !ids.has(String(r.id)))).toEqual([]);
    expect((await store.loadSyncState())?.lastSyncedAt).toBe(new Date(T1).toISOString());
  });

  it('a normal incremental sync still makes a single list call', async () => {
    const store = await seededStore();
    const raw = history(Date.parse('2026-07-06T06:00:00Z'), 6, 2);
    const { fetchImpl, calls } = mockStrava({ raw });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    raw.push(rawRun(20_000, T0 + 3_600_000));
    calls.activityQueries.length = 0;
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 + DAY });
    expect(calls.activityQueries).toHaveLength(1);
  });
});

describe("syncStrava — a race on the athlete's local day (#1054)", () => {
  const tz = process.env.TZ;
  afterEach(() => {
    if (tz === undefined) delete process.env.TZ;
    else process.env.TZ = tz;
  });

  it.each([
    // [zone, start (UTC), start (local), synced at]: all on Sunday 12 July locally.
    ['Pacific/Auckland', '2026-07-11T21:00:00Z', '2026-07-12T09:00:00', '2026-07-11T23:00:00Z'],
    ['America/Los_Angeles', '2026-07-12T16:00:00Z', '2026-07-12T09:00:00', '2026-07-13T03:00:00Z'],
  ])('reports the record and recalibrates in the same sync (%s)', async (zone, utc, local, now) => {
    process.env.TZ = zone;
    const store = await seededStore();
    const race = {
      ...rawRun(900, Date.parse(utc)),
      start_date_local: local,
      name: 'City 5k',
      workout_type: 1,
      distance: 5000,
      moving_time: 1000,
      elapsed_time: 1000,
    };
    const { fetchImpl } = mockStrava({ raw: [race] });
    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: Date.parse(now) });
    expect(r.races).toBe(1);
    expect(r.newPrs).toContain('5k');
    expect(r.anchorRecalibration).toMatchObject({ kind: 'race', date: '2026-07-12' });
  });
});

describe('syncStrava — rebuild', () => {
  it('re-downloads and replaces the durable series wholesale', async () => {
    const store = await seededStore();
    const raw = history(Date.parse('2026-07-01T06:00:00Z'), 8, 2);
    const { fetchImpl } = mockStrava({ raw });
    const T0 = Date.parse('2026-07-02T00:00:00Z');

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0 });
    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T0, rebuild: true });

    expect(r.mode).toBe('rebuild');
    expect((await store.loadDailyLoads()).length).toBe(8);
    const state = await store.loadSyncState();
    expect(state?.backfillComplete).toBe(true);
  });
});

describe('syncStrava — a day whose activities expire on different syncs (#863)', () => {
  // Two runs on day D. A is backfilled at T1; B (uploaded late, but inside the
  // incremental overlap) is fetched one sync later at T2. A starts before that
  // overlap, so the T2 sync does not re-fetch it: their `fetchedAt` differ and
  // the 7-day prune removes A one sync before B.
  const D = '2026-07-10';
  const runA = () => rawRun(501, Date.parse('2026-07-10T00:30:00Z'));
  const runB = () => rawRun(502, Date.parse('2026-07-10T23:00:00Z'));
  const T1 = Date.parse('2026-07-11T01:00:00Z');
  const T2 = Date.parse('2026-07-11T02:00:00Z');
  // A fetched at T1 expires; B (fetched at T2 or later) is still cached.
  const T3 = Date.parse('2026-07-18T01:30:00Z');
  const single = () =>
    toDailyLoads([mapActivity(runA(), new Date(T1).toISOString())], PROFILE)[0].tss;
  const dayTss = async (store: LocalStore) =>
    (await store.loadDailyLoads()).find((d) => d.date === D)?.tss ?? 0;

  async function prunedOneOfTwo() {
    const store = await seededStore();
    const raw = [runA()];
    const { fetchImpl } = mockStrava({ raw });
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T1 }); // backfill: A
    raw.push(runB());
    const r2 = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T2 });
    expect(r2.mode).toBe('incremental');
    expect(r2.fetched).toBe(1); // B only
    expect(await dayTss(store)).toBeCloseTo(single() * 2, 5);

    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T3 });
    expect((await store.loadActivities()).map((a) => a.id)).toEqual(['502']); // A pruned
    return { store, raw, fetchImpl };
  }

  it("keeps the pruned run's load in its day while the other run is still cached", async () => {
    const { store, fetchImpl } = await prunedOneOfTwo();
    expect(await dayTss(store)).toBeCloseTo(single() * 2, 5);

    // A second sync over the same state does not count A twice.
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T3 + 60_000 });
    expect(await dayTss(store)).toBeCloseTo(single() * 2, 5);

    // Once B expires too the day freezes with both runs and no activity ids.
    const T4 = Date.parse('2026-07-26T00:00:00Z');
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T4 });
    expect(await store.loadActivities()).toHaveLength(0);
    const frozen = (await store.loadDailyLoads()).find((d) => d.date === D);
    expect(frozen?.tss).toBeCloseTo(single() * 2, 5);
    expect(frozen?.activityIds).toEqual([]);
    expect(frozen?.prunedLoads).toBeUndefined();
  });

  it('remembers what was not run, before and after the raw is gone (#1182)', async () => {
    const store = await seededStore();
    const raw = [{ ...runA(), sport_type: 'Ride' }, runB()];
    const { fetchImpl } = mockStrava({ raw });
    const day = async () => {
      const d = (await store.loadDailyLoads()).find((x) => x.date === D);
      return { distanceM: d?.distanceM, otherDistanceM: d?.otherDistanceM };
    };
    const expected = { distanceM: 16_000, otherDistanceM: 8000 };
    raw.pop();
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T1 });
    raw.push(runB());
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T2 });
    expect(await day()).toEqual(expected);
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T3 });
    expect((await store.loadActivities()).map((a) => a.id)).toEqual(['502']); // the ride expired
    expect(await day()).toEqual(expected);
    await syncStrava({
      ...baseParams(store, fetchImpl),
      nowMs: Date.parse('2026-07-26T00:00:00Z'),
    });
    expect(await store.loadActivities()).toHaveLength(0);
    expect(await day()).toEqual(expected);
  });

  it('counts a pruned run once when a backfill fetches it again', async () => {
    const { store, fetchImpl } = await prunedOneOfTwo();
    await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T3, backfill: true });
    expect((await store.loadActivities()).map((a) => a.id).sort()).toEqual(['501', '502']);
    const day = (await store.loadDailyLoads()).find((d) => d.date === D);
    expect(day?.tss).toBeCloseTo(single() * 2, 5);
    expect(day?.prunedLoads).toBeUndefined(); // A is cached again: counted from raw
  });

  it('still removes the load of a run deleted upstream', async () => {
    const { store, raw, fetchImpl } = await prunedOneOfTwo();
    // B is deleted on Strava; a reconciling backfill re-fetches A and drops B.
    raw.splice(
      raw.findIndex((r) => r.id === 502),
      1,
    );
    // A later run so the reconciliation window brackets B's start.
    raw.push(rawRun(503, Date.parse('2026-07-15T06:00:00Z')));
    const r = await syncStrava({ ...baseParams(store, fetchImpl), nowMs: T3, backfill: true });
    expect(r.deleted).toBe(1);
    expect(await dayTss(store)).toBeCloseTo(single(), 5);
  });
});

describe('syncStrava — a daily-loads.json written before #863', () => {
  it('parses and syncs on top of it', async () => {
    const store = await seededStore();
    const fixture = await readFile(
      fileURLToPath(new URL('./fixtures/daily-loads-main.json', import.meta.url)),
      'utf8',
    );
    await writeFile(path.join(store.dir, 'daily-loads.json'), fixture);
    const loaded = await store.loadDailyLoads();
    expect(loaded.map((d) => [d.date, d.tss])).toEqual([
      ['2026-06-01', 52.4],
      ['2026-06-03', 61.25],
      ['2026-07-09', 48],
    ]);
    expect(loaded.every((d) => d.prunedLoads === undefined)).toBe(true);

    const { fetchImpl } = mockStrava({ raw: [] });
    await syncStrava({
      ...baseParams(store, fetchImpl),
      nowMs: Date.parse('2026-07-20T00:00:00Z'),
    });
    expect((await store.loadDailyLoads()).map((d) => [d.date, d.tss])).toEqual([
      ['2026-06-01', 52.4],
      ['2026-06-03', 61.25],
      ['2026-07-09', 48],
    ]);
  });
});
