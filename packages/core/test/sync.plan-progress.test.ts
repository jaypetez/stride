import os from 'node:os';
import path from 'node:path';
import { AthleteProfile, TrainingPlan, type WorkoutSuggestion } from '@stride/schemas';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { makeSession } from '../src/coach/planner';
import { DEFAULT_MODELS, type StrideConfig } from '../src/config';
import { markPlanSession } from '../src/plan-progress-view';
import { LocalStore } from '../src/store/index';
import { type SyncParams, syncStrava } from '../src/sync';

// Deterministic, but each test syncs a real on-disk store: well under a second
// alone, yet past Vitest's 5 s default on a loaded machine. Slow is not flaky
// (docs/testing/flaky-tests.md), so the file gets an explicit budget.
vi.setConfig({ testTimeout: 30_000 });

// PLAN-030: plan progress is matched and stored at sync, survives the 7-day raw
// prune, and user overrides always win, also across re-syncs.

const DAY = 86_400_000;
const T0 = Date.parse('2026-07-10T00:00:00Z');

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
}

function rawRun(id: number, local: string, km: number): RawRun {
  const distance = km * 1000;
  const moving = km * 330;
  return {
    id,
    name: 'Easy Run',
    sport_type: 'Run',
    start_date: `${local}Z`,
    start_date_local: local,
    distance,
    moving_time: moving,
    elapsed_time: moving,
    total_elevation_gain: 10,
    average_speed: distance / moving,
    average_heartrate: 140,
    has_heartrate: true,
  };
}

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
      if (Number(u.searchParams.get('page') ?? '1') > 1) return json([]);
      return json([...raw].sort((a, b) => b.start_date.localeCompare(a.start_date)));
    }
    return json({});
  };
}

function easy8(date: string): WorkoutSuggestion {
  return {
    ...makeSession('easy', 44, 3.33, { date }),
    targetDistanceM: 8000,
    targetDurationSec: 2640,
  };
}

/** Mon 2026-07-06 .. Sun 07-12: easy 8 km on Tue, Thu and Sat. */
function testPlan(id = 'plan-sync'): TrainingPlan {
  const days = Array.from({ length: 7 }, (_, i) => {
    const date = `2026-07-${String(6 + i).padStart(2, '0')}`;
    const sessions = [2, 4, 6].includes(i + 1)
      ? [easy8(date)]
      : [makeSession('rest', 0, 3.33, { date })];
    return { day: i + 1, date, sessions };
  });
  return TrainingPlan.parse({
    id,
    createdAt: '2026-07-01T00:00:00Z',
    goal: { distance: '10k' },
    startDate: '2026-07-06',
    weeks: [{ weekNumber: 1, phase: 'base', focus: 'test', days }],
  });
}

async function seededStore(withPlan = true): Promise<LocalStore> {
  const dir = path.join(
    os.tmpdir(),
    `stride-progress-${process.pid}-${Math.random().toString(36).slice(2)}`,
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
    AthleteProfile.parse({ thresholdSpeedMps: 3.33, lthr: 165, maxHr: 188, vdot: 60 }),
  );
  if (withPlan) await store.savePlan(testPlan());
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

const TUE = rawRun(1, '2026-07-07T07:00:00', 8);
const THU = rawRun(2, '2026-07-09T07:00:00', 5);

describe('sync: plan progress', () => {
  it('matches at sync, stores plan-progress.json and reports the summary', async () => {
    const store = await seededStore();
    const r = await sync(store, [TUE, THU], T0);
    expect(r.planProgress).toMatchObject({ completed: 1, partial: 1, missed: 0, pending: 1 });
    const stored = await store.loadPlanProgress();
    expect(stored?.planId).toBe('plan-sync');
    expect(stored?.entries.map((e) => [e.key, e.status, e.activityId])).toEqual([
      ['2026-07-07.0', 'completed', '1'],
      ['2026-07-09.0', 'partial', '2'],
    ]);
  });

  it("matches as of the athlete's local day, not the UTC one (#864)", async () => {
    const tz = process.env.TZ;
    process.env.TZ = 'America/Los_Angeles';
    try {
      const store = await seededStore();
      // 20:00 PDT on Thursday 9 July is already 03:00 on Friday 10 July in UTC:
      // Thursday's session is still today's, so pending, not missed.
      const r = await sync(store, [TUE], Date.parse('2026-07-10T03:00:00Z'));
      expect(r.planProgress).toMatchObject({ asOf: '2026-07-09', completed: 1, missed: 0 });
      expect(r.planProgress?.pending).toBe(2);
    } finally {
      if (tz === undefined) delete process.env.TZ;
      else process.env.TZ = tz;
    }
  });

  it('evaluates the VDOT checkpoint (PLAN-032); a plan without a VDOT is left as it is', async () => {
    const store = await seededStore();
    const r = await sync(store, [TUE, THU], T0);
    expect(r.planCheckpoint).toMatchObject({ applied: false, checkpoint: { action: 'none' } });
    expect(await store.loadPlan()).toEqual(testPlan());
    const none = await sync(await seededStore(false), [TUE], T0);
    expect(none.planCheckpoint).toBeUndefined();
  });

  it('survives the 7-day prune: the raw runs expire, the matches stay', async () => {
    const store = await seededStore();
    await sync(store, [TUE, THU], T0);
    const before = await store.loadPlanProgress();

    const r = await sync(store, [], T0 + 9 * DAY);
    expect(await store.loadActivities()).toHaveLength(0);
    const after = await store.loadPlanProgress();
    expect(after?.entries.slice(0, 2)).toEqual(before?.entries);
    // Saturday's session has now ended with no run.
    expect(after?.entries[2]).toMatchObject({ key: '2026-07-11.0', status: 'missed' });
    expect(r.planProgress).toMatchObject({ completed: 1, partial: 1, missed: 1, pending: 0 });
  });

  it('re-syncing the same runs does not double-count', async () => {
    const store = await seededStore();
    await sync(store, [TUE, THU], T0);
    const first = await store.loadPlanProgress();
    await sync(store, [TUE, THU], T0 + 3_600_000);
    expect((await store.loadPlanProgress())?.entries).toEqual(first?.entries);
  });

  it('drops a match whose activity was deleted upstream', async () => {
    const store = await seededStore();
    const fri = rawRun(3, '2026-07-10T06:00:00', 8);
    await sync(store, [TUE, THU, fri], T0 + 8 * 3_600_000);
    // A backfill re-lists Tue..Fri without Thursday's run: reconciled away.
    const r = await sync(store, [TUE, fri], T0 + 9 * 3_600_000, { backfill: true });
    expect(r.deleted).toBe(1);
    const entries = (await store.loadPlanProgress())?.entries ?? [];
    expect(entries.some((e) => e.activityId === '2')).toBe(false);
    // Friday's run (±1 day of both) now fulfils Thursday, the earlier session.
    expect(entries.find((e) => e.key === '2026-07-09.0')?.activityId).toBe('3');
  });

  it('a user override wins across re-sync and the prune', async () => {
    const store = await seededStore();
    await sync(store, [TUE, THU], T0);
    const marked = await markPlanSession(store, '2026-07-09.0', 'done', '2026-07-10T01:00:00Z');
    expect('view' in marked && marked.view.sessions[1].status).toBe('completed');

    await sync(store, [TUE, THU], T0 + 3_600_000);
    await sync(store, [], T0 + 9 * DAY);
    const stored = await store.loadPlanProgress();
    expect(stored?.entries.find((e) => e.key === '2026-07-09.0')).toMatchObject({
      status: 'completed',
      source: 'user',
      activityId: '2',
    });
    expect(stored?.overrides).toEqual([
      { key: '2026-07-09.0', action: 'done', setAt: '2026-07-10T01:00:00Z' },
    ]);
  });

  it('a race marked done too early leaves the saved mark as it is (#1280)', async () => {
    for (const action of ['skipped', 'unlink'] as const) {
      const store = await seededStore();
      const plan = testPlan();
      const saturday = plan.weeks[0]?.days[5];
      if (saturday) saturday.sessions = [{ ...easy8('2026-07-11'), type: 'race' }];
      await store.savePlan(plan);
      const key = '2026-07-11.0';
      expect(await markPlanSession(store, key, action, '2026-07-09T08:00:00Z')).toHaveProperty(
        'view',
      );
      const before = await store.loadPlanProgress();
      expect(before?.overrides).toEqual([{ key, action, setAt: '2026-07-09T08:00:00Z' }]);
      expect(await markPlanSession(store, key, 'done', '2026-07-10T08:00:00Z')).toEqual({
        error: 'too_early',
      });
      expect(await store.loadPlanProgress()).toEqual(before);
    }
  });

  it('refuses an override for a session the plan does not have, or with no plan', async () => {
    const store = await seededStore();
    expect(await markPlanSession(store, '2026-07-08.0', 'done', 'x')).toEqual({
      error: 'not_found',
    });
    const empty = await seededStore(false);
    expect(await markPlanSession(empty, '2026-07-07.0', 'done', 'x')).toEqual({
      error: 'no_plan',
    });
    expect(await empty.loadPlanProgress()).toBeNull();
  });

  it('a new plan starts with empty progress; no plan means no progress file', async () => {
    const store = await seededStore(false);
    const r = await sync(store, [TUE], T0);
    expect(r.planProgress).toBeUndefined();
    expect(await store.loadPlanProgress()).toBeNull();

    const withPlan = await seededStore();
    await sync(withPlan, [TUE], T0);
    await markPlanSession(withPlan, '2026-07-07.0', 'skipped', '2026-07-10T01:00:00Z');
    await withPlan.savePlan(testPlan('plan-new'));
    await sync(withPlan, [TUE], T0 + 3_600_000);
    const stored = await withPlan.loadPlanProgress();
    expect(stored?.planId).toBe('plan-new');
    expect(stored?.overrides).toEqual([]);
    expect(stored?.entries[0]).toMatchObject({ status: 'completed', activityId: '1' });
  });
});
