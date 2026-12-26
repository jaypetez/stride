import os from 'node:os';
import path from 'node:path';
import { type Activity, AthleteProfile, Shoe } from '@stride/schemas';
import { afterEach, describe, expect, it } from 'vitest';
import { DEFAULT_MODELS, type StrideConfig } from '../src/config';
import {
  accumulateShoeDistance,
  applyStravaShoes,
  changeDefaultShoe,
  countShoeRuns,
  deleteDefaultShoe,
  demoShoes,
  forgetShoe,
  parseStravaShoes,
  removeActivitiesFromShoes,
  type ShoeDefault,
  ShoeError,
  type ShoeRun,
  setShoeRetireLimit,
  shoeMileage,
  shoeStatus,
  shoesReport,
} from '../src/shoes/index';
import { LocalStore } from '../src/store/index';
import { type SyncParams, syncStrava } from '../src/sync';

const DAY = 86_400_000;

function run(id: string, km: number, gearId?: string, sportType = 'run'): Activity {
  return {
    id,
    source: 'strava',
    name: 'Run',
    sportType: sportType as Activity['sportType'],
    startDate: '2026-07-01T06:00:00Z',
    distance: km * 1000,
    movingTime: 3000,
    elapsedTime: 3000,
    totalElevationGain: 0,
    hasHeartrate: false,
    ...(gearId ? { gearId } : {}),
  } as Activity;
}

const shoe = (id: string, extra: Partial<Shoe> = {}): Shoe =>
  Shoe.parse({ id, name: `Shoe ${id}`, ...extra });

describe('accumulateShoeDistance (idempotent by activity id)', () => {
  it('counts each run into its shoe', () => {
    const out = accumulateShoeDistance(
      [shoe('g1'), shoe('g2')],
      [run('a1', 10, 'g1'), run('a2', 5.5, 'g1'), run('a3', 8, 'g2')],
    );
    expect(shoeMileage(out[0]).ledgerKm).toBe(15.5);
    expect(shoeMileage(out[0]).activityCount).toBe(2);
    expect(shoeMileage(out[1]).ledgerKm).toBe(8);
  });

  it('never double-counts a re-synced activity', () => {
    const acts = [run('a1', 10, 'g1'), run('a2', 6, 'g1')];
    let shoes = [shoe('g1')];
    for (let i = 0; i < 5; i++) shoes = accumulateShoeDistance(shoes, acts);
    expect(shoeMileage(shoes[0]).ledgerKm).toBe(16);
    expect(shoeMileage(shoes[0]).activityCount).toBe(2);
  });

  it('keeps runs whose raw activity was pruned (the ledger is durable)', () => {
    const first = accumulateShoeDistance([shoe('g1')], [run('a1', 10, 'g1')]);
    // A later sync no longer has a1 (pruned at 7 days) but has a new run.
    const second = accumulateShoeDistance(first, [run('a2', 7, 'g1')]);
    expect(Object.keys(second[0].ledger).sort()).toEqual(['a1', 'a2']);
    expect(shoeMileage(second[0]).ledgerKm).toBe(17);
  });

  it('an edited distance overwrites, and a gear change moves the run', () => {
    let shoes = accumulateShoeDistance([shoe('g1'), shoe('g2')], [run('a1', 10, 'g1')]);
    shoes = accumulateShoeDistance(shoes, [run('a1', 12, 'g1')]);
    expect(shoeMileage(shoes[0]).ledgerKm).toBe(12);
    shoes = accumulateShoeDistance(shoes, [run('a1', 12, 'g2')]);
    expect(shoeMileage(shoes[0]).ledgerKm).toBe(0);
    expect(shoeMileage(shoes[1]).ledgerKm).toBe(12);
    // Gear removed on Strava: the run is un-counted.
    shoes = accumulateShoeDistance(shoes, [run('a1', 12)]);
    expect(shoeMileage(shoes[1]).ledgerKm).toBe(0);
  });

  it('ignores unknown gear (a bike) and non-shoe sports', () => {
    const out = accumulateShoeDistance(
      [shoe('g1')],
      [run('a1', 40, 'b9', 'ride'), run('a2', 30, 'g1', 'ride'), run('a3', 1, 'g1', 'swim')],
    );
    expect(shoeMileage(out[0]).ledgerKm).toBe(0);
  });

  it('does not mutate its input', () => {
    const input = [shoe('g1')];
    accumulateShoeDistance(input, [run('a1', 10, 'g1')]);
    expect(input[0].ledger).toEqual({});
  });

  it('removeActivitiesFromShoes un-counts deleted activities', () => {
    const shoes = accumulateShoeDistance([shoe('g1')], [run('a1', 10, 'g1'), run('a2', 4, 'g1')]);
    const out = removeActivitiesFromShoes(shoes, ['a1']);
    expect(shoeMileage(out[0]).ledgerKm).toBe(4);
  });
});

describe('shoes kept by hand (RVP-082)', () => {
  const DAY_SEC = 86_400;
  const T0 = 1_800_000_000;
  const done = (id: string, day: number, km: number, sportType = 'run'): ShoeRun => ({
    id,
    startSec: T0 + day * DAY_SEC,
    sportType: sportType as ShoeRun['sportType'],
    distance: km * 1000,
  });
  const runs = [done('r1', 0, 10), done('r2', 1, 8), done('r3', 2, 21.1)];
  const km = (shoes: Shoe[]) => shoes.map((s) => shoeMileage(s).distanceKm);

  it('counts a run in its pick, else in the default when it started', () => {
    const defaults: ShoeDefault[] = [
      { fromSec: T0, shoeId: 'a' },
      { fromSec: T0 + 2 * DAY_SEC, shoeId: 'b' },
    ];
    const shoes = [shoe('a', { startKm: 100 }), shoe('b')];
    expect(km(countShoeRuns(shoes, runs, [], defaults))).toEqual([118, 21.1]);
    const picked = [
      { activityId: 'r1', shoeId: 'b' },
      { activityId: 'r2', shoeId: null },
    ];
    expect(km(countShoeRuns(shoes, runs, picked, defaults))).toEqual([100, 31.1]);
  });

  it('a walk counts only when it is picked, a ride never', () => {
    const defaults = [{ fromSec: T0, shoeId: 'a' }];
    const other = [done('w1', 1, 5, 'walk'), done('c1', 1, 40, 'other')];
    expect(km(countShoeRuns([shoe('a')], other, [], defaults))).toEqual([0]);
    const picks = other.map((r) => ({ activityId: r.id, shoeId: 'a' }));
    expect(km(countShoeRuns([shoe('a')], other, picks, defaults))).toEqual([5]);
  });

  it('a deleted run leaves the total', () => {
    const defaults = [{ fromSec: T0, shoeId: 'a' }];
    expect(km(countShoeRuns([shoe('a')], runs.slice(1), [], defaults))).toEqual([29.1]);
  });

  it('a new default moves no older run', () => {
    const now = T0 + 1.5 * DAY_SEC;
    const defaults = changeDefaultShoe([{ fromSec: T0, shoeId: 'a' }], 'b', now, T0 + DAY_SEC);
    expect(km(countShoeRuns([shoe('a'), shoe('b')], runs, [], defaults))).toEqual([18, 21.1]);
  });

  it('the first default counts from the start of today, but not from before the last change', () => {
    const now = T0 + 3600;
    expect(changeDefaultShoe([], 'a', now, T0)).toEqual([{ fromSec: T0, shoeId: 'a' }]);
    const ended = changeDefaultShoe([{ fromSec: T0 - DAY_SEC, shoeId: 'a' }], null, now, T0);
    expect(changeDefaultShoe(ended, 'b', now + 60, T0).at(-1)).toEqual({
      fromSec: now,
      shoeId: 'b',
    });
  });

  it('the next default does not take the runs of a deleted one', () => {
    const now = T0 + 2 * DAY_SEC + 3600;
    const left = deleteDefaultShoe([{ fromSec: T0, shoeId: 'a' }], 'a', now);
    expect(left).toEqual([
      { fromSec: T0, shoeId: null },
      { fromSec: now, shoeId: null },
    ]);
    // r3 was done earlier the same day.
    const next = changeDefaultShoe(left, 'b', now + 60, T0 + 2 * DAY_SEC);
    expect(km(countShoeRuns([shoe('b')], runs, [], next))).toEqual([0]);
    // Another shoe than the default: only its own time goes.
    const two = [
      { fromSec: T0, shoeId: 'a' },
      { fromSec: T0 + DAY_SEC, shoeId: 'b' },
    ];
    expect(deleteDefaultShoe(two, 'a', now)).toEqual([{ fromSec: T0, shoeId: null }, two[1]]);
  });

  it('the runs of a deleted shoe go to no other shoe', () => {
    const defaults = forgetShoe(
      [
        { fromSec: T0, shoeId: 'a' },
        { fromSec: T0 + DAY_SEC, shoeId: 'b' },
      ],
      'b',
    );
    const picks = forgetShoe([{ activityId: 'r1', shoeId: 'b' }], 'b');
    expect(km(countShoeRuns([shoe('a')], runs, picks, defaults))).toEqual([0]);
  });
});

describe('thresholds and limits', () => {
  it('ok below 90%, warn at >= 90%, retire at >= 100%', () => {
    expect(shoeStatus(0.899)).toBe('ok');
    expect(shoeStatus(0.9)).toBe('warn');
    expect(shoeStatus(0.999)).toBe('warn');
    expect(shoeStatus(1)).toBe('retire');
    expect(shoeStatus(1.4)).toBe('retire');
  });

  it('defaults the retire limit to 700 km', () => {
    expect(shoe('g1').retireLimitKm).toBe(700);
    const m = shoeMileage(shoe('g1', { stravaDistanceKm: 630 }));
    expect(m).toMatchObject({ percent: 90, status: 'warn', remainingKm: 70, fraction: 0.9 });
  });

  it('a per-shoe limit changes the status', () => {
    const shoes = [shoe('g1', { stravaDistanceKm: 450 })];
    expect(shoeMileage(shoes[0]).status).toBe('ok');
    const lowered = setShoeRetireLimit(shoes, 'g1', 450);
    expect(shoeMileage(lowered[0])).toMatchObject({
      status: 'retire',
      percent: 100,
      remainingKm: 0,
    });
    const raised = setShoeRetireLimit(shoes, 'g1', 1000);
    expect(shoeMileage(raised[0]).status).toBe('ok');
  });

  it('rejects an unknown shoe or an invalid limit', () => {
    const shoes = [shoe('g1')];
    expect(() => setShoeRetireLimit(shoes, 'nope', 500)).toThrow(ShoeError);
    for (const bad of [0, -5, 5001, Number.NaN]) {
      expect(() => setShoeRetireLimit(shoes, 'g1', bad)).toThrow(/retire limit/);
    }
  });

  it("Strava's total wins over the ledger; the ledger is the fallback", () => {
    const withStrava = shoe('g1', { stravaDistanceKm: 300, ledger: { a1: 10 } });
    expect(shoeMileage(withStrava)).toMatchObject({
      distanceKm: 300,
      distanceSource: 'strava',
      ledgerKm: 10,
    });
    const ledgerOnly = shoe('g2', { ledger: { a1: 10, a2: 2.25 } });
    expect(shoeMileage(ledgerOnly)).toMatchObject({
      distanceKm: 12.3,
      distanceSource: 'ledger',
      stravaDistanceKm: null,
    });
  });

  it('orders active before retired, primary first, then most worn', () => {
    const report = shoesReport([
      shoe('g1', { stravaDistanceKm: 100 }),
      shoe('g2', { stravaDistanceKm: 900, retired: true }),
      shoe('g3', { stravaDistanceKm: 50, primary: true }),
      shoe('g4', { stravaDistanceKm: 400 }),
    ]);
    expect(report.shoes.map((s) => s.id)).toEqual(['g3', 'g4', 'g1', 'g2']);
    expect(report.defaultRetireLimitKm).toBe(700);
    expect(report.warnFraction).toBe(0.9);
  });
});

describe('Strava shoe list', () => {
  it('parses shoes[] from /athlete and skips malformed entries', () => {
    const parsed = parseStravaShoes({
      id: 42,
      shoes: [
        { id: 'g1', name: 'Pegasus', distance: 123456.7, primary: true, retired: false },
        { id: 'g2', nickname: 'Flats', distance: 1000, primary: false, retired: true },
        { name: 'no id' },
        null,
      ],
    });
    expect(parsed).toEqual([
      { id: 'g1', name: 'Pegasus', distanceM: 123456.7, primary: true, retired: false },
      { id: 'g2', name: 'Flats', distanceM: 1000, primary: false, retired: true },
    ]);
    expect(parseStravaShoes({ id: 42 })).toBeUndefined();
  });

  it('refreshes names and totals, keeps limits and ledgers, drops shoes gone from Strava', () => {
    const stored = [
      shoe('g1', { name: 'Old name', retireLimitKm: 500, ledger: { a1: 10 } }),
      shoe('g9', { name: 'Deleted on Strava', ledger: { a2: 5 } }),
    ];
    const out = applyStravaShoes(
      stored,
      [
        { id: 'g1', name: 'Pegasus', distanceM: 250_000, primary: true, retired: false },
        { id: 'g2', name: 'New shoe', distanceM: 0, primary: false, retired: false },
      ],
      '2026-07-08T00:00:00.000Z',
    );
    expect(out.map((s) => s.id)).toEqual(['g1', 'g2']);
    expect(out[0]).toMatchObject({
      name: 'Pegasus',
      retireLimitKm: 500,
      ledger: { a1: 10 },
      stravaDistanceKm: 250,
      primary: true,
      stravaSyncedAt: '2026-07-08T00:00:00.000Z',
    });
    expect(out[1].retireLimitKm).toBe(700);
  });
});

describe('demo shoes', () => {
  it('has two shoes, one near retirement', () => {
    const report = shoesReport(demoShoes());
    expect(report.shoes).toHaveLength(2);
    expect(report.shoes.filter((s) => s.status === 'warn')).toHaveLength(1);
    expect(report.shoes[0]).toMatchObject({ name: 'Daily trainer', status: 'warn', percent: 93 });
    expect(report.shoes[1]).toMatchObject({ status: 'ok', distanceSource: 'ledger' });
  });
});

// --- store + sync integration ----------------------------------------------

const dirs: string[] = [];
function tmpStore(): LocalStore {
  const dir = path.join(
    os.tmpdir(),
    `stride-shoes-${process.pid}-${Math.random().toString(36).slice(2)}`,
  );
  dirs.push(dir);
  return new LocalStore(dir);
}
afterEach(async () => {
  for (const d of dirs.splice(0)) await new LocalStore(d).clear();
});

describe('LocalStore shoe ledger', () => {
  it('round-trips, skips corrupt records and serializes updates', async () => {
    const store = tmpStore();
    expect(await store.loadShoes()).toEqual([]);
    await store.saveShoes([shoe('g1'), shoe('g2')]);
    await Promise.all([
      store.updateShoes((s) => setShoeRetireLimit(s, 'g1', 500)),
      store.updateShoes((s) => setShoeRetireLimit(s, 'g2', 600)),
    ]);
    const loaded = await store.loadShoes();
    expect(loaded.map((s) => s.retireLimitKm)).toEqual([500, 600]);
  });

  it('an update that throws writes nothing', async () => {
    const store = tmpStore();
    await store.saveShoes([shoe('g1')]);
    await expect(store.updateShoes((s) => setShoeRetireLimit(s, 'nope', 500))).rejects.toThrow(
      ShoeError,
    );
    expect((await store.loadShoes())[0].retireLimitKm).toBe(700);
  });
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

function rawRun(id: number, startMs: number, km: number, gear?: string) {
  const iso = new Date(startMs).toISOString();
  return {
    id,
    name: 'Run',
    sport_type: 'Run',
    start_date: iso,
    start_date_local: iso.replace('Z', ''),
    distance: km * 1000,
    moving_time: Math.round(km * 330),
    elapsed_time: Math.round(km * 330),
    total_elevation_gain: 10,
    average_speed: 3,
    has_heartrate: false,
    ...(gear ? { gear_id: gear } : {}),
  };
}

const json = (data: unknown, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { 'content-type': 'application/json' } });

function mockStrava(state: {
  raw: ReturnType<typeof rawRun>[];
  shoes?: unknown;
  athleteStatus?: number;
}) {
  const fetchImpl = async (url: string): Promise<Response> => {
    const u = new URL(url);
    if (u.pathname.endsWith('/athlete/activities')) {
      const page = Number(u.searchParams.get('page') ?? '1');
      const after = u.searchParams.get('after');
      const list = state.raw
        .filter((a) => !after || Date.parse(a.start_date) / 1000 > Number(after))
        .sort((a, b) => b.start_date.localeCompare(a.start_date));
      return json(page === 1 ? list : []);
    }
    if (u.pathname.endsWith('/athlete')) {
      if (state.athleteStatus) return json({ message: 'nope' }, state.athleteStatus);
      return json({ id: 42, ...(state.shoes ? { shoes: state.shoes } : {}) });
    }
    return json({});
  };
  return fetchImpl;
}

async function seeded(): Promise<LocalStore> {
  const store = tmpStore();
  await store.saveTokens({
    accessToken: 'a',
    refreshToken: 'r',
    expiresAt: 9_999_999_999,
    athleteId: 42,
  });
  await store.saveProfile(AthleteProfile.parse({ thresholdSpeedMps: 3, lthr: 160, maxHr: 190 }));
  return store;
}

const params = (
  store: LocalStore,
  fetchImpl: SyncParams['fetchImpl'],
  nowMs: number,
): SyncParams => ({
  store,
  config: cfg(),
  fetchImpl,
  sleep: async () => {},
  enrichCount: 0,
  nowMs,
});

// Several full syncs against a temp store per test: slow on Windows CI runners.
describe('syncStrava keeps the shoe ledger', { timeout: 30_000 }, () => {
  it('accumulates idempotently across re-syncs and survives the 7-day prune', async () => {
    const store = await seeded();
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    const state = {
      raw: [
        rawRun(1, T0 - 2 * DAY, 10, 'g1'),
        rawRun(2, T0 - DAY, 5, 'g1'),
        rawRun(3, T0 - DAY, 30),
      ],
      shoes: [{ id: 'g1', name: 'Pegasus', distance: 400_000, primary: true, retired: false }],
    };
    const fetchImpl = mockStrava(state);

    const r1 = await syncStrava(params(store, fetchImpl, T0));
    expect(r1.shoes).toBe(1);
    let [g1] = await store.loadShoes();
    expect(shoeMileage(g1)).toMatchObject({ ledgerKm: 15, activityCount: 2, distanceKm: 400 });

    // Re-sync the same activities (a forced rebuild re-downloads everything).
    await syncStrava({ ...params(store, fetchImpl, T0 + 1000), rebuild: true });
    await syncStrava(params(store, fetchImpl, T0 + 2000));
    [g1] = await store.loadShoes();
    expect(shoeMileage(g1).ledgerKm).toBe(15);

    // 9 days later: raw is pruned, a new run arrives; the ledger keeps the old ones.
    state.raw.push(rawRun(4, T0 + 8 * DAY, 8, 'g1'));
    await syncStrava(params(store, fetchImpl, T0 + 9 * DAY));
    expect((await store.loadActivities()).map((a) => a.id)).toEqual(['4']);
    [g1] = await store.loadShoes();
    expect(shoeMileage(g1)).toMatchObject({ ledgerKm: 23, activityCount: 3 });
  });

  it('a failed /athlete call keeps the stored shoe list and never fails the sync', async () => {
    const store = await seeded();
    await store.saveShoes([
      shoe('g1', { name: 'Kept', retireLimitKm: 600, stravaDistanceKm: 100 }),
    ]);
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    const fetchImpl = mockStrava({ raw: [rawRun(1, T0 - DAY, 10, 'g1')], athleteStatus: 500 });
    const r = await syncStrava(params(store, fetchImpl, T0));
    expect(r.shoes).toBe(1);
    const [g1] = await store.loadShoes();
    expect(g1).toMatchObject({ name: 'Kept', retireLimitKm: 600, stravaDistanceKm: 100 });
    expect(shoeMileage(g1).ledgerKm).toBe(10);
  });

  it('reconciliation un-counts a run deleted on Strava', async () => {
    const store = await seeded();
    const T0 = Date.parse('2026-07-08T00:00:00Z');
    const state = {
      raw: [
        rawRun(1, T0 - 3 * DAY, 10, 'g1'),
        rawRun(2, T0 - 2 * DAY, 6, 'g1'),
        rawRun(3, T0 - DAY, 4, 'g1'),
      ],
      shoes: [{ id: 'g1', name: 'Pegasus', distance: 20_000, primary: true, retired: false }],
    };
    const fetchImpl = mockStrava(state);
    await syncStrava(params(store, fetchImpl, T0));
    expect(shoeMileage((await store.loadShoes())[0]).ledgerKm).toBe(20);
    state.raw.splice(1, 1); // run 2 deleted on Strava
    await syncStrava({ ...params(store, fetchImpl, T0 + 1000), backfill: true });
    expect(shoeMileage((await store.loadShoes())[0]).ledgerKm).toBe(14);
  });
});
