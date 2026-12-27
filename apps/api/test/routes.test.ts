import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  activityRouteFromStreams,
  activitySegmentEfforts,
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  demoPersonalRecords,
  LocalStore,
  loadConfig,
  ShoeError,
  StravaApiError,
  StravaRateLimitError,
  SyncLockError,
  toDailyLoads,
} from '@stride/core';
import { Shoe } from '@stride/schemas';
import { afterAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { buildApp } from '../src/app';

/**
 * AUD-013: every route in `app.ts` has at least one success and one failure
 * test, every `onError` mapping is asserted, and a route-enumeration test fails
 * when a route is added without registering tests for it in `ROUTE_TESTS`.
 */

// `syncStrava` needs Strava credentials + network; stub it per test so /sync's
// success path and every error mapping can be driven offline. A plain function
// (not vi.fn) so a stubbed throw is an ordinary rejection.
const sync = vi.hoisted(() => ({ impl: undefined as undefined | (() => Promise<unknown>) }));
vi.mock('@stride/core', async (importOriginal) => {
  const real = await importOriginal<typeof import('@stride/core')>();
  return {
    ...real,
    syncStrava: (...args: Parameters<typeof real.syncStrava>) =>
      sync.impl ? sync.impl() : real.syncStrava(...args),
  };
});

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});
beforeEach(() => {
  sync.impl = undefined;
});

async function tempStore(): Promise<LocalStore> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-routes-'));
  dirs.push(dir);
  return new LocalStore(dir);
}

const config = loadConfig({ STRIDE_NOW: '2026-07-09T00:00:00Z' });

async function emptyApp() {
  return buildApp({ config, store: await tempStore(), llm: null });
}

/** A live store seeded with the demo athlete (activities WITH streams). */
async function seededApp() {
  const store = await tempStore();
  const activities = [...demoHistory(), demoActivity()];
  await store.saveProfile({ ...DEMO_PROFILE, name: 'Live Runner' });
  await store.saveActivities(activities);
  await store.saveDailyLoads(toDailyLoads(activities, DEMO_PROFILE));
  return { app: buildApp({ config, store, llm: null }), store };
}

/** An app whose store throws `err` from every read, to drive `onError`. */
async function failingApp(err: Error) {
  const store = await tempStore();
  const boom = async () => {
    throw err;
  };
  Object.assign(store, {
    loadProfile: boom,
    loadActivities: boom,
    loadDailyLoads: boom,
    loadGoal: boom,
    loadPlan: boom,
  });
  return buildApp({ config, store, llm: null });
}

const json = (body: unknown) => ({
  method: 'POST',
  headers: { 'content-type': 'application/json' },
  body: typeof body === 'string' ? body : JSON.stringify(body),
});

const patch = (body: unknown) => ({ ...json(body), method: 'PATCH' });

/** Assert the standard `{ error, requestId }` envelope + matching header. */
async function expectEnvelope(res: Response, status: number, error?: RegExp) {
  expect(res.status).toBe(status);
  const body = (await res.json()) as { error: string; requestId: string };
  expect(typeof body.error).toBe('string');
  if (error) expect(body.error).toMatch(error);
  expect(typeof body.requestId).toBe('string');
  expect(res.headers.get('x-request-id')).toBe(body.requestId);
  return body;
}

type Case = () => Promise<void>;

/**
 * The route test registry. Keyed by `METHOD path` exactly as Hono registers it;
 * each route lists its success and failure cases. Adding a route to `app.ts`
 * without an entry here fails the enumeration test below.
 */
const ROUTE_TESTS: Record<
  string,
  { success: Record<string, Case>; failure: Record<string, Case> }
> = {
  'GET /health': {
    success: {
      'returns ok + version': async () => {
        const res = await (await emptyApp()).request('/health');
        expect(res.status).toBe(200);
        expect(await res.json()).toMatchObject({ status: 'ok', version: expect.any(String) });
      },
    },
    failure: {
      'an unsupported method is a 404 envelope': async () => {
        const res = await (await emptyApp()).request('/health', {
          method: 'DELETE',
          headers: { 'content-type': 'application/json' },
        });
        await expectEnvelope(res, 404, /No route for DELETE \/health/);
      },
    },
  },

  'GET /profile': {
    success: {
      'returns a default profile for an empty store': async () => {
        const res = await (await emptyApp()).request('/profile');
        expect(res.status).toBe(200);
        expect(await res.json()).toMatchObject({ id: 'me', medicalClearance: false });
      },
      'returns the stored profile': async () => {
        const { app } = await seededApp();
        expect(((await (await app.request('/profile')).json()) as any).name).toBe('Live Runner');
      },
    },
    failure: {
      'a store failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/profile');
        // The envelope carries a fixed message; internal details stay in the log.
        const body = await expectEnvelope(res, 500, /^Internal Server Error$/);
        expect(body.error).not.toMatch(/disk on fire/);
      },
    },
  },

  'POST /profile/screening': {
    success: {
      'all-no answers clear the athlete': async () => {
        const app = await emptyApp();
        const res = await app.request(
          '/profile/screening',
          json({ answers: Array(7).fill(false) }),
        );
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.screening.cleared).toBe(true);
        expect(body.profile.medicalClearance).toBe(true);
        expect(body.profile.updatedAt).toBe('2026-07-09T00:00:00Z');
      },
    },
    failure: {
      'malformed PAR-Q arrays are 400 envelopes': async () => {
        const app = await emptyApp();
        for (const bad of [
          {},
          { answers: 'yes' },
          { answers: [true, 'no'] },
          { answers: [1, 0] },
          { answers: null },
          { answers: [[true]] },
        ]) {
          const res = await app.request('/profile/screening', json(bad));
          await expectEnvelope(res, 400, /Invalid request — answers/);
        }
      },
      'a malformed JSON body is a 400 envelope (not a 500)': async () => {
        const res = await (await emptyApp()).request('/profile/screening', json('{"answers": ['));
        await expectEnvelope(res, 400, /Malformed JSON/);
      },
    },
  },

  'GET /activities': {
    success: {
      'demo: newest first, honours limit and strips streams': async () => {
        const res = await (await emptyApp()).request('/activities?demo=true&limit=3');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any[];
        expect(body).toHaveLength(3);
        expect(body[0].id).toBe('demo-activity');
        const dates = body.map((a) => a.startDate);
        expect([...dates].sort().reverse()).toEqual(dates);
        for (const a of body) expect(a).not.toHaveProperty('streams');
        // MAP-031: every demo outdoor run has its thumbnail line; no route track in the list.
        for (const a of body) {
          expect(typeof a.routePolyline).toBe('string');
          expect(a).not.toHaveProperty('route');
        }
      },
      'live: strips stored streams; bad limits fall back to 50': async () => {
        const { app } = await seededApp();
        const all = [...demoHistory(), demoActivity()].length;
        for (const limit of ['abc', '0', '-5', '']) {
          const body = (await (await app.request(`/activities?limit=${limit}`)).json()) as any[];
          expect(body, `limit=${limit}`).toHaveLength(Math.min(all, 50));
        }
        const top = (await (await app.request('/activities?limit=1')).json()) as any[];
        expect(top).toHaveLength(1);
        expect(top[0].id).toBe('demo-activity');
        expect(top[0]).not.toHaveProperty('streams');
      },
      'live: an empty store returns []': async () => {
        expect(await (await (await emptyApp()).request('/activities')).json()).toEqual([]);
      },
    },
    failure: {
      'a repeated query param is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/activities?limit=1&limit=2');
        await expectEnvelope(res, 400, /limit/);
      },
      'a Strava API error is a 502 envelope': async () => {
        const res = await (await failingApp(new StravaApiError(503, 'Strava down'))).request(
          '/activities',
        );
        await expectEnvelope(res, 502, /^Upstream Strava request failed$/);
      },
    },
  },

  'GET /activities/:id': {
    success: {
      'demo: the demo run with a stream route and its distance/time track': async () => {
        const res = await (await emptyApp()).request('/activities/demo-activity?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.id).toBe('demo-activity');
        expect(body).not.toHaveProperty('streams');
        expect(body.route.source).toBe('stream');
        expect(body.route.points.length).toBeGreaterThan(20);
        expect(body.route.distanceM).toHaveLength(body.route.points.length);
        expect(body.route.timeSec).toHaveLength(body.route.points.length);
        expect(body.route.bounds.south).toBeLessThan(body.route.bounds.north);
        // A demo history run has no GPS: no route, no map.
        const hist = (await (
          await (await emptyApp()).request('/activities/demo-hist-0?demo=true')
        ).json()) as any;
        expect(hist.route).toBeNull();
      },
      'live: stream route, summary fallback, and none indoors': async () => {
        // A Strava-shaped GPS stream: a zigzag at 1 Hz, simplified in core as sync does.
        const latlng: [number, number][] = Array.from({ length: 300 }, (_, i) => [
          -1.29 + i * 0.00003,
          36.82 + (Math.floor(i / 30) % 2 === 0 ? i % 30 : 30 - (i % 30)) * 0.00003,
        ]);
        const time = latlng.map((_, i) => i);
        const distance = latlng.map((_, i) => i * 4);
        const route = activityRouteFromStreams({ latlng, time, distance }) ?? undefined;
        const summaryPolyline = '_p~iF~ps|U_ulLnnqC_mqNvxq`@';
        const base = { ...demoActivity(), source: 'strava' as const };
        const store = await tempStore();
        await store.saveActivities([
          { ...base, id: 's1', route, summaryPolyline },
          { ...base, id: 's2', summaryPolyline },
          { ...base, id: 's3', trainer: true, route, summaryPolyline },
        ]);
        const app = buildApp({ config, store, llm: null });
        const get = async (id: string) =>
          (await (await app.request(`/activities/${id}`)).json()) as any;
        const s1 = await get('s1');
        expect(s1.route.source).toBe('stream');
        expect(s1.route.points.length).toBeGreaterThan(2);
        expect(s1.route.points.length).toBeLessThan(latlng.length);
        expect(s1.route.distanceM[0]).toBe(0);
        expect(s1.route.timeSec.at(-1)).toBe(299);
        expect(s1).not.toHaveProperty('streams');
        const s2 = await get('s2');
        expect(s2.route.source).toBe('summary');
        expect(s2.route.start).toEqual([38.5, -120.2]);
        expect((await get('s3')).route).toBeNull();
        // The analysis view draws the same resolved route.
        const analyzed = (await (await app.request('/analyze/s1')).json()) as any;
        expect(analyzed.route).toEqual(s1.route);
        // The list stays light: no route track there.
        const list = (await (await app.request('/activities')).json()) as any[];
        for (const a of list) expect(a).not.toHaveProperty('route');
      },
    },
    failure: {
      'an unknown id is a 404 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/activities/nope?demo=true'),
          404,
          /Activity "nope" not found/,
        );
      },
      'a store failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/activities/x');
        await expectEnvelope(res, 500);
      },
    },
  },

  'GET /pmc': {
    success: {
      'demo: PMC + ACWR series with latest points': async () => {
        const res = await (await emptyApp()).request('/pmc?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.pmc.length).toBeGreaterThan(0);
        expect(body.acwr.length).toBeGreaterThan(0);
        expect(body.latest).toEqual(body.pmc.at(-1));
        expect(typeof body.rampRatePerWeek).toBe('number');
        // RACE-003 chart inputs: core form bands + up to 12 Monday-start weeks.
        expect(body.formBands.map((b: { key: string }) => b.key)).toEqual([
          'fresh',
          'neutral',
          'optimal',
          'overreaching',
        ]);
        expect(body.weeklyVolume.length).toBeGreaterThan(0);
        expect(body.weeklyVolume.length).toBeLessThanOrEqual(12);
        expect(body.weeklyVolume.some((w: { distanceKm: number }) => w.distanceKm > 0)).toBe(true);
      },
      'live: runs through today after days off, agreeing with /next (#1016)': async () => {
        const store = await tempStore();
        const day = (date: string, tss: number) => ({
          date,
          tss,
          durationSec: 3600,
          distanceM: 10_000,
          method: 'rtss' as const,
          activityIds: [],
        });
        await store.saveDailyLoads([day('2026-06-01', 80), day('2026-06-02', 90)]);
        const app = buildApp({
          config: { ...config, now: '2026-07-09T08:00:00Z' },
          store,
          llm: null,
        });
        const body = (await (await app.request('/pmc')).json()) as any;
        const next = (await (await app.request('/next')).json()) as any;
        expect(body.latest.date).toBe('2026-07-09');
        expect(body.latest).toEqual(next.context.fitness);
        expect(body.latestAcwr).toEqual(next.context.acwr);
        expect(body.weeklyVolume).toHaveLength(6);
        expect(body.weeklyVolume[0]).toMatchObject({ weekStart: '2026-06-01', distanceKm: 20 });
        expect(body.weeklyVolume.at(-1)).toMatchObject({ weekStart: '2026-07-06', distanceKm: 0 });
      },
      'live: reads the durable daily loads (empty => nulls)': async () => {
        const { app } = await seededApp();
        expect(((await (await app.request('/pmc')).json()) as any).latest).not.toBeNull();
        const empty = (await (await (await emptyApp()).request('/pmc')).json()) as any;
        expect(empty).toMatchObject({
          pmc: [],
          acwr: [],
          latest: null,
          latestAcwr: null,
          weeklyVolume: [],
        });
      },
    },
    failure: {
      'a sync-lock error is a 409 envelope': async () => {
        const res = await (await failingApp(new SyncLockError())).request('/pmc');
        await expectEnvelope(res, 409, /already in progress/);
      },
      'a repeated demo param is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/pmc?demo=true&demo=false');
        await expectEnvelope(res, 400, /demo/);
      },
    },
  },

  'GET /calendar': {
    success: {
      'demo: 53-week heatmap through the demo today, quartile levels and streaks': async () => {
        const res = await (await emptyApp()).request('/calendar?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.asOf).toBe('2026-07-09');
        expect(body.heatmap.end).toBe('2026-07-09');
        expect(body.heatmap.weeks).toHaveLength(53);
        expect(body.heatmap.weeks.every((w: any) => w.days.length === 7)).toBe(true);
        expect(body.heatmap.thresholds).toHaveLength(3);
        expect(body.heatmap.activeDays).toBe(32);
        expect(body.streaks).toMatchObject({
          activeToday: false,
          currentDays: 1,
          longestDays: 6,
          currentWeeks: 7,
          longestWeeks: 7,
          totalActiveDays: 32,
        });
      },
      'weeks narrows the grid': async () => {
        const body = (await (
          await (await emptyApp()).request('/calendar?demo=true&weeks=12')
        ).json()) as any;
        expect(body.heatmap.weeks).toHaveLength(12);
      },
      'live: reads the durable daily loads; an empty store is an all-rest grid': async () => {
        const { app } = await seededApp();
        const live = (await (await app.request('/calendar')).json()) as any;
        expect(live.streaks.totalActiveDays).toBe(32);
        const empty = (await (await (await emptyApp()).request('/calendar')).json()) as any;
        expect(empty.heatmap.weeks).toHaveLength(53);
        expect(empty.heatmap.activeDays).toBe(0);
        expect(empty.heatmap.thresholds).toEqual([]);
        expect(empty.streaks).toMatchObject({ currentDays: 0, longestDays: 0, currentWeeks: 0 });
      },
    },
    failure: {
      'weeks out of range is a 400 envelope': async () => {
        for (const w of ['0', '107', 'abc', '-3']) {
          const res = await (await emptyApp()).request(`/calendar?demo=true&weeks=${w}`);
          await expectEnvelope(res, 400, /weeks/);
        }
      },
      'a store read failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/calendar');
        await expectEnvelope(res, 500, /Internal Server Error/);
      },
    },
  },

  'GET /analyze/:id': {
    success: {
      'demo: metrics + analysis': async () => {
        const res = await (await emptyApp()).request('/analyze/demo');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.metrics.tss).toBeGreaterThan(0);
        // RACE-003: HR-zone breakdown with the 80/20 target for the zone chart.
        expect(body.hrZones.zones).toHaveLength(5);
        expect(body.hrZones.targetEasyPct).toBe(80);
        // RACE-006: the demo route, decoded and bounded in core.
        expect(body.route.points.length).toBeGreaterThan(2);
        expect(body.route.bounds.south).toBeLessThan(body.route.bounds.north);
        expect(body.route.start).toEqual(body.route.points[0]);
        expect(body.activity).toEqual({
          id: 'demo-activity',
          name: 'Demo Rolling-Hills Run',
          source: 'manual',
        });
      },
      'live: a route only when the activity has a polyline': async () => {
        const { app } = await seededApp();
        const body = (await (await app.request('/analyze/demo-hist-0')).json()) as any;
        expect(body.route).toBeNull();
        const store = await tempStore();
        const withRoute = { ...demoActivity(), summaryPolyline: '_p~iF~ps|U_ulLnnqC_mqNvxq`@' };
        await store.saveActivities([withRoute]);
        const routed = buildApp({ config, store, llm: null });
        const r = (await (await routed.request('/analyze/last')).json()) as any;
        expect(r.route.start).toEqual([38.5, -120.2]);
        expect(r.route.finish).toEqual([43.252, -126.453]);
        expect(r.route.bounds).toEqual({
          south: 38.5,
          west: -126.453,
          north: 43.252,
          east: -120.2,
        });
      },
      'live: by id and by "last"': async () => {
        const { app } = await seededApp();
        const byId = (await (await app.request('/analyze/demo-hist-0')).json()) as any;
        expect(byId.metrics.activityId).toBe('demo-hist-0');
        const last = (await (await app.request('/analyze/last')).json()) as any;
        expect(last.metrics.activityId).toBe('demo-activity');
      },
    },
    failure: {
      'an unknown id is a 404 envelope': async () => {
        const { app } = await seededApp();
        await expectEnvelope(await app.request('/analyze/nope'), 404, /Activity "nope" not found/);
      },
      '"last" on an empty store is a 404 envelope': async () => {
        await expectEnvelope(await (await emptyApp()).request('/analyze/last'), 404, /not found/);
      },
    },
  },

  'GET /next': {
    success: {
      'demo and live both return a workout with context': async () => {
        const demo = (await (await (await emptyApp()).request('/next?demo=true')).json()) as any;
        expect(demo.workout.type).toBeDefined();
        const { app } = await seededApp();
        const live = (await (await app.request('/next?note=feeling%20good')).json()) as any;
        expect(live.workout.type).toBeDefined();
        expect(live.context.fitness).toBeDefined();
        expect(typeof live.disclaimer).toBe('string');
      },
      'readiness rides along; an elevated rhr downgrades to easy/recovery (RACE-023)': async () => {
        const app = await emptyApp();
        const demo = (await (await app.request('/next?demo=true')).json()) as any;
        expect(demo.context.readiness).toMatchObject({ insufficientData: false });
        const sick = (await (await app.request('/next?demo=true&rhr=66')).json()) as any;
        expect(sick.context.readiness.level).toBe('low');
        expect(['easy', 'recovery']).toContain(sick.workout.type);
        // The live store stays empty: a GET never writes the rhr.
        const { app: live, store } = await seededApp();
        const res = (await (await live.request('/next?rhr=60')).json()) as any;
        expect(res.context.readiness.insufficientData).toBe(true);
        expect(await store.loadWellness()).toEqual([]);
      },
      'temp + dewpoint heat-adjust the target pace (RACE-022)': async () => {
        const app = await emptyApp();
        const cool = (await (await app.request('/next?demo=true')).json()) as any;
        expect(cool.context.heat).toBeNull();
        const warm = (await (
          await app.request('/next?demo=true&temp=30&dewpoint=20')
        ).json()) as any;
        expect(warm.context.heat).toMatchObject({ sumF: 154, pct: 5.1, notRecommended: false });
        expect(warm.workout.heat.basePaceSecPerKm).toBe(cool.workout.targetPaceSecPerKm);
        expect(warm.workout.targetPaceSecPerKm).toBe(
          Math.round(cool.workout.targetPaceSecPerKm * 1.051),
        );
        const hot = (await (
          await app.request('/next?demo=true&temp=40&dewpoint=30')
        ).json()) as any;
        expect(hot.context.heat.notRecommended).toBe(true);
        expect(hot.workout.targetPaceSecPerKm).toBeUndefined();
        expect(hot.flags.join(' ')).toMatch(/Heat warning/);
      },
    },
    failure: {
      'bad heat conditions are a 400 envelope': async () => {
        const app = await emptyApp();
        for (const q of ['temp=30', 'dewpoint=10', 'temp=20&dewpoint=25', 'temp=hot&dewpoint=1']) {
          await expectEnvelope(await app.request(`/next?demo=true&${q}`), 400, /Invalid request/);
        }
      },
      'a Strava rate limit is a 429 envelope': async () => {
        const res = await (await failingApp(new StravaRateLimitError(undefined))).request('/next');
        await expectEnvelope(res, 429, /rate limit/);
      },
      'a bad rhr is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/next?demo=true&rhr=9');
        await expectEnvelope(res, 400, /Invalid request/);
      },
    },
  },

  'POST /plan': {
    success: {
      'demo: returns a valid plan and persists nothing': async () => {
        const app = await emptyApp();
        const res = await app.request('/plan', json({ demo: true, race: '5k', weeks: 4 }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.plan.weeks).toHaveLength(4);
        expect(body.validation.valid).toBe(true);
        expect((await app.request('/plan')).status).toBe(404);
      },
      'live: persists the plan and goal (defaults to 8 weeks from now)': async () => {
        const { app, store } = await seededApp();
        const res = await app.request('/plan', json({ race: 'half', date: '2026-10-04' }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.plan.weeks).toHaveLength(8);
        // The 8 weeks are aligned to end on the goal race (AUD-003).
        expect(body.plan.startDate).toBe('2026-08-10');
        expect(body.plan.endDate).toBe('2026-10-04');
        expect((await store.loadPlan())?.id).toBe(body.plan.id);
        expect(await store.loadGoal()).toMatchObject({ distance: 'half', date: '2026-10-04' });
      },
      'live build: persists the plan but never overwrites the race goal (MVP-026)': async () => {
        const { app, store } = await seededApp();
        await app.request('/plan', json({ race: 'half', date: '2026-10-04' }));
        const res = await app.request('/plan', json({ kind: 'build', weeks: 6 }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.plan.kind).toBe('build');
        expect((await store.loadPlan())?.id).toBe(body.plan.id);
        // The race goal from the earlier race plan is left untouched.
        expect(await store.loadGoal()).toMatchObject({ distance: 'half', date: '2026-10-04' });
      },
      'live with no recent runs: omits the seed and falls back to the template': async () => {
        const app = await emptyApp();
        const res = await app.request('/plan', json({ kind: 'build', weeks: 4 }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.plan.kind).toBe('build');
        expect(body.seed).toBeUndefined();
      },
    },
    failure: {
      'invalid bodies are 400 envelopes': async () => {
        const app = await emptyApp();
        for (const bad of [{ weeks: 'x' }, { weeks: 0 }, { weeks: 53 }, { race: 'ultra' }]) {
          await expectEnvelope(await app.request('/plan', json(bad)), 400, /Invalid request/);
        }
      },
    },
  },

  'GET /plan': {
    success: {
      'returns the saved plan after POST /plan': async () => {
        const { app } = await seededApp();
        const posted = (await (await app.request('/plan', json({ weeks: 3 }))).json()) as any;
        const res = await app.request('/plan');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.id).toBe(posted.plan.id);
        // PLAN-030: an additive progress summary.
        expect(body.progress).toMatchObject({ planId: posted.plan.id, asOf: '2026-07-09' });
        // PLAN-043: an additive plan view, also on the POST response.
        expect(body.visuals).toMatchObject({ planId: posted.plan.id, focusWeek: 1 });
        expect(posted.visuals.planId).toBe(posted.plan.id);
      },
      'demo: the deterministic demo season with its view, read-only': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/plan?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ demo: true, startDate: '2026-06-15' });
        expect(body.visuals.summary).toBe(
          'Week 4 of 12, phase II, 7 of 53 km done, two quality sessions.',
        );
        expect(body.visuals.strip.todayWeek).toBe(4);
        expect(body.visuals.strip.raceWeek).toBe(12);
        const again = await (await app.request('/plan?demo=true')).text();
        expect(again).toBe(JSON.stringify(body));
        expect(await store.loadPlan()).toBeNull();
      },
    },
    failure: {
      'no saved plan is a 404 envelope': async () => {
        await expectEnvelope(await (await emptyApp()).request('/plan'), 404, /No saved plan/);
      },
    },
  },

  'GET /plan/progress': {
    success: {
      'demo: the demo plan matched to the bundled history, read-only': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/plan/progress?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ demo: true, summary: { completed: 16, missed: 1 } });
        expect(await store.loadPlanProgress()).toBeNull();
      },
    },
    failure: {
      'live with no saved plan is a 404 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/plan/progress'),
          404,
          /No saved plan/,
        );
      },
    },
  },

  'PATCH /plan/progress/:key': {
    success: {
      'demo: applied in memory, nothing written': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request(
          '/plan/progress/2026-07-07.0',
          patch({ action: 'skipped', demo: true }),
        );
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ saved: false, session: { status: 'skipped' } });
        expect(await store.loadPlanProgress()).toBeNull();
      },
    },
    failure: {
      'a malformed key is a 400 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/plan/progress/today', patch({ action: 'done' })),
          400,
          /key/,
        );
      },
      'live with no saved plan is a 404 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request(
            '/plan/progress/2026-07-07.0',
            patch({ action: 'done' }),
          ),
          404,
          /No saved plan/,
        );
      },
    },
  },

  'GET /check-in': {
    success: {
      'says what is left of training, and in demo that nothing holds': async () => {
        const app = await emptyApp();
        await app.request('/check-in', json({ answer: 'cardiac' }));
        const live = await app.request('/check-in');
        expect(await live.json()).toEqual({ training: 'stopped', until: null, unreadable: false });
        const demo = await app.request('/check-in?demo=true');
        expect(await demo.json()).toEqual({ training: null, until: null, unreadable: false });
      },
    },
    failure: {
      'an unreadable file is a stop, not an error': async () => {
        const store = await tempStore();
        await store.updateCheckIn(() => ({ lastHeld: '2026-07-01' }));
        await writeFile(path.join(store.dir, 'check-in.json'), '{');
        const res = await buildApp({ config, store, llm: null }).request('/check-in');
        expect(await res.json()).toEqual({ training: 'stopped', until: null, unreadable: true });
      },
    },
  },

  'POST /check-in': {
    success: {
      'keeps the kind and the day, and answers with what is left of training': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/check-in', json({ answer: 'above_neck' }));
        expect(res.status).toBe(200);
        expect(await res.json()).toMatchObject({ saved: true, training: 'easy' });
        expect(await store.loadCheckIn()).toMatchObject({ symptom: 'above_neck' });
      },
    },
    failure: {
      'an unknown answer is a 400 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/check-in', json({ answer: 'tired' })),
          400,
          /answer/,
        );
      },
    },
  },

  'DELETE /check-in': {
    success: {
      'nothing saved: nothing deleted': async () => {
        const app = await emptyApp();
        const res = await app.request('/check-in', { ...json({}), method: 'DELETE' });
        expect(res.status).toBe(200);
        expect(await res.json()).toEqual({ deleted: false });
      },
    },
    failure: {
      'a stop is a 409 envelope': async () => {
        const app = await emptyApp();
        await app.request('/check-in', json({ answer: 'cardiac' }));
        await expectEnvelope(
          await app.request('/check-in', { ...json({}), method: 'DELETE' }),
          409,
          /clinician has cleared you/,
        );
      },
    },
  },

  'POST /check-in/cleared': {
    success: {
      'ends a stop with the words of the apps': async () => {
        const app = await emptyApp();
        await app.request('/check-in', json({ answer: 'cardiac' }));
        const res = await app.request(
          '/check-in/cleared',
          json({ confirm: 'Yes, I am cleared to train' }),
        );
        expect(res.status).toBe(200);
        expect(await res.json()).toEqual({ cleared: true });
      },
    },
    failure: {
      'other words are a 400 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/check-in/cleared', json({ confirm: 'ok' })),
          400,
          /Has a clinician cleared you/,
        );
      },
    },
  },

  'POST /plan/replan': {
    success: {
      'demo: the demo plan re-planned in memory, nothing written': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/plan/replan', json({ demo: true }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ saved: false, validation: { valid: true } });
        expect(await store.loadPlan()).toBeNull();
      },
    },
    failure: {
      'live with no saved plan is a 404 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/plan/replan', json({})),
          404,
          /No saved plan/,
        );
      },
      'a non-string reason is a 400 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/plan/replan', json({ reason: 3 })),
          400,
          /reason/,
        );
      },
    },
  },

  'POST /plan/replan/undo': {
    success: {
      'restores the plan the last re-plan replaced': async () => {
        const { app, store } = await seededApp();
        const res = await app.request(
          '/plan',
          json({ race: '10k', weeks: 8, start: '2026-06-15' }),
        );
        expect(res.status).toBe(200);
        const plan = await store.loadPlan();
        expect((await app.request('/plan/replan', json({}))).status).toBe(200);
        const undo = await app.request('/plan/replan/undo', json({}));
        expect(undo.status).toBe(200);
        expect(await store.loadPlan()).toEqual(plan);
      },
    },
    failure: {
      'nothing to undo is a 404 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/plan/replan/undo', json({})),
          404,
          /Nothing to undo/,
        );
      },
    },
  },

  'GET /plan.ics': {
    success: {
      'demo: a byte-identical text/calendar download that persists nothing': async () => {
        const app = await emptyApp();
        const res = await app.request('/plan.ics?demo=true');
        expect(res.status).toBe(200);
        expect(res.headers.get('content-type')).toBe('text/calendar; charset=utf-8');
        expect(res.headers.get('content-disposition')).toContain('stride-plan.ics');
        const ics = await res.text();
        expect(ics.startsWith('BEGIN:VCALENDAR\r\n')).toBe(true);
        expect(ics.endsWith('END:VCALENDAR\r\n')).toBe(true);
        expect(ics).toContain('DTSTAMP:20260709T000000Z');
        expect(ics).toMatch(/UID:plan-2026-07-09-8w-\d{8}-1@stride/);
        expect(await (await app.request('/plan.ics?demo=true')).text()).toBe(ics);
        expect((await app.request('/plan')).status).toBe(404);
      },
      'live: renders the saved plan': async () => {
        const { app } = await seededApp();
        const posted = (await (await app.request('/plan', json({ weeks: 3 }))).json()) as any;
        const res = await app.request('/plan.ics');
        expect(res.status).toBe(200);
        expect(await res.text()).toContain(`UID:${posted.plan.id}-`);
      },
    },
    failure: {
      'no saved plan is a 404 envelope': async () => {
        await expectEnvelope(await (await emptyApp()).request('/plan.ics'), 404, /No saved plan/);
      },
    },
  },

  'GET /plan/workouts/:file': {
    success: {
      'demo: a session with steps is a FIT workout download that persists nothing': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const plan = (await (await app.request('/plan?demo=true')).json()) as any;
        const days = plan.weeks.flatMap((w: any) => w.days);
        const quality = days.find((d: any) =>
          d.sessions.some((s: any) => (s.steps?.length ?? 0) > 0),
        );
        const res = await app.request(`/plan/workouts/${quality.date}.fit?demo=true`);
        expect(res.status).toBe(200);
        expect(res.headers.get('content-type')).toBe('application/vnd.ant.fit');
        expect(res.headers.get('content-disposition')).toMatch(
          new RegExp(`attachment; filename="${quality.date}-[a-z0-9-]+\\.fit"`),
        );
        const bytes = new Uint8Array(await res.arrayBuffer());
        expect(Buffer.from(bytes.subarray(8, 12)).toString('latin1')).toBe('.FIT');
        const again = new Uint8Array(
          await (await app.request(`/plan/workouts/${quality.date}.fit?demo=true`)).arrayBuffer(),
        );
        expect(again).toEqual(bytes);
        expect(await store.loadPlan()).toBeNull();
      },
      'live: encodes a session of the saved plan': async () => {
        const { app } = await seededApp();
        const posted = (await (await app.request('/plan', json({ weeks: 8 }))).json()) as any;
        const day = posted.plan.weeks
          .flatMap((w: any) => w.days)
          .find((d: any) => d.sessions.some((s: any) => (s.steps?.length ?? 0) > 0));
        const res = await app.request(`/plan/workouts/${day.date}.fit`);
        expect(res.status).toBe(200);
        expect(res.headers.get('content-type')).toBe('application/vnd.ant.fit');
      },
    },
    failure: {
      'demo: a rest day is a 404 envelope': async () => {
        const app = await emptyApp();
        const plan = (await (await app.request('/plan?demo=true')).json()) as any;
        const rest = plan.weeks
          .flatMap((w: any) => w.days)
          .find((d: any) => d.sessions.every((s: any) => s.type === 'rest'));
        await expectEnvelope(
          await app.request(`/plan/workouts/${rest.date}.fit?demo=true`),
          404,
          /No session with steps/,
        );
      },
      'a malformed file name is a 400 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/plan/workouts/2026-02-30.fit?demo=true'),
          400,
          /YYYY-MM-DD\.fit/,
        );
        await expectEnvelope(
          await (await emptyApp()).request('/plan/workouts/latest.fit'),
          400,
          /YYYY-MM-DD\.fit/,
        );
      },
      'no saved plan is a 404 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/plan/workouts/2026-07-10.fit'),
          404,
          /No saved plan/,
        );
      },
    },
  },

  'GET /wellness': {
    success: {
      'demo: the charted window, a normal trend and readiness': async () => {
        const res = await (await emptyApp()).request('/wellness?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.days.length).toBeGreaterThan(20);
        expect(body.trend).toMatchObject({ asOf: '2026-07-09', flag: 'normal' });
        expect(body.readiness).toMatchObject({ insufficientData: false });
        expect(body.readiness.reasons.length).toBeGreaterThan(0);
      },
      'rhr query is applied in memory only (never written)': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/wellness?demo=true&rhr=62');
        const body = (await res.json()) as any;
        expect(body.trend).toMatchObject({ flag: 'elevated', latest: 62 });
        expect(body.readiness.level).toBe('low');
        expect(await store.loadWellness()).toEqual([]);
      },
      'live, empty store: insufficient data and a neutral readiness': async () => {
        const res = await (await emptyApp()).request('/wellness');
        const body = (await res.json()) as any;
        expect(body.days).toEqual([]);
        expect(body.trend.flag).toBe('insufficient_data');
        expect(body.readiness).toMatchObject({ score: 50, level: 'unknown' });
      },
    },
    failure: {
      'a bad rhr query is a 400 envelope': async () => {
        const app = await emptyApp();
        for (const bad of ['abc', '12', '200', '55.5']) {
          await expectEnvelope(await app.request(`/wellness?rhr=${bad}`), 400, /Invalid request/);
        }
      },
    },
  },

  'POST /wellness': {
    success: {
      'live: upserts one check-in per day (date defaults to today)': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/wellness', json({ restingHr: 52, sleepHours: 7.5 }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({
          saved: true,
          day: { date: '2026-07-09', restingHr: 52, sleepHours: 7.5 },
        });
        await app.request('/wellness', json({ restingHr: 54 }));
        expect(await store.loadWellness()).toEqual([{ date: '2026-07-09', restingHr: 54 }]);
        await app.request('/wellness', json({ restingHr: 50, date: '2026-07-01', hrv: 60 }));
        expect((await store.loadWellness()).map((d) => d.date)).toEqual([
          '2026-07-01',
          '2026-07-09',
        ]);
      },
      'demo: read-only — returns the merged trend, writes nothing': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/wellness', json({ demo: true, restingHr: 64 }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.saved).toBe(false);
        expect(body.trend).toMatchObject({ flag: 'elevated', latest: 64 });
        expect(body.readiness.level).toBe('low');
        expect(await store.loadWellness()).toEqual([]);
      },
    },
    failure: {
      'invalid bodies are 400 envelopes and nothing is saved': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        for (const bad of [
          {},
          { restingHr: 10 },
          { restingHr: 'x' },
          { restingHr: 50, date: '2026-13-01' },
          { restingHr: 50, sleepHours: 30 },
        ]) {
          await expectEnvelope(await app.request('/wellness', json(bad)), 400, /Invalid request/);
        }
        // #1055: a day that has not happened yet, as POST /time-trials refuses it.
        for (const demo of [false, true]) {
          await expectEnvelope(
            await app.request('/wellness', json({ demo, restingHr: 50, date: '2026-07-10' })),
            400,
            /cannot be dated after today \(2026-07-09\)/,
          );
        }
        expect(await store.loadWellness()).toEqual([]);
      },
    },
  },

  'GET /time-trials': {
    success: {
      'demo: no time trials; the current VDOT comes from the demo data': async () => {
        const res = await (await emptyApp()).request('/time-trials?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.timeTrials).toEqual([]);
        expect(body.vdot.vdot).toBeGreaterThan(30);
      },
      'live, empty store: no time trials and no VDOT': async () => {
        const res = await (await emptyApp()).request('/time-trials');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ timeTrials: [], vdot: { vdot: null, source: null } });
      },
    },
    failure: {
      'a store failure is a 500 envelope': async () => {
        const store = await tempStore();
        Object.assign(store, {
          loadTimeTrials: async () => {
            throw new Error('disk on fire');
          },
        });
        const app = buildApp({ config, store, llm: null });
        await expectEnvelope(await app.request('/time-trials'), 500, /Internal Server Error/);
      },
    },
  },

  'POST /time-trials': {
    success: {
      'live: upserts the time trial (date defaults to today)': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/time-trials', json({ distanceM: 5000, timeSec: 1200 }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({
          saved: true,
          timeTrial: { date: '2026-07-09', distanceM: 5000, timeSec: 1200 },
          vdot: { source: 'time_trial' },
        });
        expect(await store.loadTimeTrials()).toHaveLength(1);
      },
      'demo: read-only, writes nothing': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request(
          '/time-trials',
          json({ demo: true, distanceM: 5000, timeSec: 1200 }),
        );
        expect(res.status).toBe(200);
        expect(((await res.json()) as any).saved).toBe(false);
        expect(await store.loadTimeTrials()).toEqual([]);
      },
    },
    failure: {
      'invalid bodies are 400 envelopes and nothing is saved': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        for (const bad of [
          {},
          { distanceM: 'x', timeSec: 1200 },
          { distanceM: 800, timeSec: 130 },
          { distanceM: 5000, timeSec: 1200, date: '2026-07-10' },
        ]) {
          await expectEnvelope(await app.request('/time-trials', json(bad)), 400);
        }
        expect(await store.loadTimeTrials()).toEqual([]);
      },
    },
  },

  'GET /prs': {
    success: {
      'demo: the deterministic demo PR table': async () => {
        const res = await (await emptyApp()).request('/prs?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toEqual(
          JSON.parse(JSON.stringify(demoPersonalRecords('2026-07-09T00:00:00Z'))),
        );
        expect(body.records.find((r: any) => r.distance === '5k').best).toMatchObject({
          method: 'race',
          timeSec: 1235,
        });
      },
      'live folds the durable efforts; an empty store is an empty table': async () => {
        const empty = await (await emptyApp()).request('/prs');
        expect(((await empty.json()) as any).records).toEqual([]);
        const { app, store } = await seededApp();
        await store.upsertBestEfforts(activitySegmentEfforts(demoActivity()));
        const body = (await (await app.request('/prs')).json()) as any;
        expect(body.asOf).toBe('2026-07-09');
        expect(body.records.map((r: any) => r.distance)).toEqual(['400m', '1k', '1mi', '5k']);
        expect(body.records[0].isNew).toBe(true);
      },
    },
    failure: {
      'a store read failure is a 500 envelope': async () => {
        const store = await tempStore();
        Object.assign(store, {
          loadBestEfforts: async () => {
            throw new Error('disk on fire');
          },
        });
        await expectEnvelope(await buildApp({ config, store, llm: null }).request('/prs'), 500);
      },
    },
  },

  'GET /shoes': {
    success: {
      'demo: two shoes, one near retirement': async () => {
        const res = await (await emptyApp()).request('/shoes?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.defaultRetireLimitKm).toBe(700);
        expect(body.shoes).toHaveLength(2);
        expect(body.shoes[0]).toMatchObject({ name: 'Daily trainer', status: 'warn', percent: 93 });
        expect(body.shoes[1].status).toBe('ok');
      },
      'live: the stored ledger (empty store: no shoes)': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        expect(((await (await app.request('/shoes')).json()) as any).shoes).toEqual([]);
        await store.saveShoes([
          Shoe.parse({ id: 'g1', name: 'Pegasus', stravaDistanceKm: 710, ledger: { a1: 9 } }),
        ]);
        const body = (await (await app.request('/shoes')).json()) as any;
        expect(body.shoes[0]).toMatchObject({ id: 'g1', status: 'retire', distanceKm: 710 });
      },
    },
    failure: {
      'a store failure is a 500 envelope': async () => {
        const store = await tempStore();
        Object.assign(store, {
          loadShoes: async () => {
            throw new Error('disk on fire');
          },
        });
        const app = buildApp({ config, store, llm: null });
        await expectEnvelope(await app.request('/shoes'), 500, /Internal Server Error/);
      },
    },
  },

  'PATCH /shoes/:id': {
    success: {
      'live: writes the retire limit to the store': async () => {
        const store = await tempStore();
        await store.saveShoes([Shoe.parse({ id: 'g1', name: 'Pegasus', stravaDistanceKm: 450 })]);
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/shoes/g1', patch({ retireLimitKm: 480 }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({
          saved: true,
          shoe: { id: 'g1', retireLimitKm: 480, status: 'warn' },
        });
        expect((await store.loadShoes())[0].retireLimitKm).toBe(480);
      },
      'demo: read-only — applied in memory, nothing written': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/shoes/g10001', patch({ retireLimitKm: 1000, demo: true }));
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ saved: false, shoe: { retireLimitKm: 1000, status: 'ok' } });
        expect(await store.loadShoes()).toEqual([]);
      },
    },
    failure: {
      'an unknown shoe is a 404 envelope': async () => {
        const app = await emptyApp();
        await expectEnvelope(
          await app.request('/shoes/nope', patch({ retireLimitKm: 500 })),
          404,
          /No shoe with id/,
        );
      },
      'an invalid limit is a 400 envelope and nothing is saved': async () => {
        const store = await tempStore();
        await store.saveShoes([Shoe.parse({ id: 'g1', name: 'Pegasus' })]);
        const app = buildApp({ config, store, llm: null });
        for (const bad of [
          {},
          { retireLimitKm: 0 },
          { retireLimitKm: -1 },
          { retireLimitKm: 'x' },
          { retireLimitKm: 9000 },
        ]) {
          await expectEnvelope(await app.request('/shoes/g1', patch(bad)), 400, /Invalid request/);
        }
        expect((await store.loadShoes())[0].retireLimitKm).toBe(700);
      },
    },
  },

  // RACE-012 (thorough cases in races.test.ts).
  'GET /races': {
    success: {
      'demo lists the planted races': async () => {
        const res = await (await emptyApp()).request('/races?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.races.map((r: any) => r.name)).toEqual([
          'City Half Marathon',
          'Saturday parkrun',
        ]);
      },
    },
    failure: {
      'an invalid query is a 400 envelope': async () => {
        await expectEnvelope(
          await (await emptyApp()).request('/races?demo=true&demo=false'),
          400,
          /Invalid request/,
        );
      },
    },
  },

  'PATCH /races/:id': {
    success: {
      'demo applies the verdict without saving': async () => {
        const res = await (await emptyApp()).request('/races/demo-race-half', {
          ...json({ override: 'rejected', demo: true }),
          method: 'PATCH',
        });
        expect(res.status).toBe(200);
        expect(((await res.json()) as any).saved).toBe(false);
      },
    },
    failure: {
      'an unknown race is a 404 envelope': async () => {
        const res = await (await emptyApp()).request('/races/nope', {
          ...json({ override: 'confirmed' }),
          method: 'PATCH',
        });
        await expectEnvelope(res, 404, /not found/);
      },
    },
  },

  'GET /predictions': {
    success: {
      'demo: VDOT + Riegel per distance from the demo half, goal rated stretch': async () => {
        const res = await (await emptyApp()).request('/predictions?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.estimate).toBe(true);
        expect(body.source).toMatchObject({ kind: 'race', activityId: 'demo-race-half' });
        expect(body.predictions).toHaveLength(4);
        for (const p of body.predictions) {
          expect(p.vdotTimeSec).toBeGreaterThan(0);
          expect(p.riegelTimeSec).toBeGreaterThan(0);
          expect(['high', 'medium', 'low']).toContain(p.confidenceLevel);
        }
        expect(body.assessment).toMatchObject({
          rating: 'stretch',
          gapSec: 69,
          requiredVdot: 49.1,
        });
      },
      'live, empty store: an explicit reason instead of numbers': async () => {
        const res = await (await emptyApp()).request('/predictions');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ estimate: true, source: null, predictions: [] });
        expect(body.reason).toMatch(/Not enough data/);
        expect(body.assessment.rating).toBeNull();
      },
      'live: anchors fall back when there is no race; the stored goal is rated': async () => {
        const { app, store } = await seededApp();
        // The demo anchor is VDOT 40.9 (threshold 3.33 m/s), roughly a 49-50 min 10k, so a 52:30 goal rates realistic.
        await store.saveGoal({ distance: '10k', goalTimeSec: 3150 });
        const body = (await (await app.request('/predictions')).json()) as any;
        expect(body.source.kind).toBe('anchor');
        expect(body.assessment.rating).toBe('realistic');
      },
    },
    failure: {
      'a store read failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/predictions');
        await expectEnvelope(res, 500, /Internal Server Error/);
      },
    },
  },

  'GET /vdot': {
    success: {
      'demo: evidence steps and a band to race day': async () => {
        const res = await (await emptyApp()).request('/vdot?demo=true&weeks=12');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ estimate: true, weeks: 12, current: 48.4 });
        expect(body.band.estimate).toBe(true);
      },
      'live: the profile anchor is carried in; the stored goal gets a band': async () => {
        const { app, store } = await seededApp();
        await store.saveGoal({ distance: '10k', goalTimeSec: 2700, date: '2026-09-01' });
        const body = (await (await app.request('/vdot')).json()) as any;
        expect(body.steps[0].source).toBe('profile');
        expect(body.band.raceDate).toBe('2026-09-01');
      },
    },
    failure: {
      'an out-of-range weeks is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/vdot?demo=true&weeks=0');
        await expectEnvelope(res, 400);
      },
      'a store read failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/vdot');
        await expectEnvelope(res, 500, /Internal Server Error/);
      },
    },
  },

  'GET /paces': {
    success: {
      'demo: five lanes, E as a range, provenance from the parkrun': async () => {
        const res = await (await emptyApp()).request('/paces?demo=true&units=mi');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ vdot: 48.4, units: 'imperial' });
        expect(body.ladder.lanes).toHaveLength(5);
        expect(body.ladder.unit).toBe('/mi');
        expect(body.provenance.source).toBe('race');
      },
      'live: the profile anchor and its units': async () => {
        const { app } = await seededApp();
        const body = (await (await app.request('/paces')).json()) as any;
        expect(body.units).toBe('metric');
        expect(body.ladder.lanes[0].zone).toBe('E');
      },
    },
    failure: {
      'an unknown units value is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/paces?demo=true&units=furlongs');
        await expectEnvelope(res, 400);
      },
      'a store read failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/paces');
        await expectEnvelope(res, 500, /Internal Server Error/);
      },
    },
  },

  'GET /metrics': {
    success: {
      'demo: every tile in its group, with a spoken label (NAV-011)': async () => {
        const res = await (await emptyApp()).request('/metrics?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.groups.map((g: any) => g.group)).toEqual([
          'formLoad',
          'body',
          'performance',
          'history',
        ]);
        expect(body.groups.flatMap((g: any) => g.tiles)).toHaveLength(13);
      },
      'live: an empty store gives every tile its empty reason': async () => {
        const body = (await (await (await emptyApp()).request('/metrics')).json()) as any;
        const tiles = body.groups.flatMap((g: any) => g.tiles);
        expect(tiles.every((t: any) => t.valueText === null && t.emptyText)).toBe(true);
      },
    },
    failure: {
      'an unknown units value is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/metrics?demo=true&units=furlongs');
        await expectEnvelope(res, 400);
      },
      'a store read failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/metrics');
        await expectEnvelope(res, 500, /Internal Server Error/);
      },
    },
  },

  'GET /metrics/:id': {
    success: {
      'demo: the detail over the default 3m range': async () => {
        const res = await (await emptyApp()).request('/metrics/form?demo=true');
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body).toMatchObject({ id: 'form', range: '3m' });
        expect(body.headline.name).toBe('Form');
      },
      'live: an empty store has no series yet': async () => {
        const body = (await (
          await (await emptyApp()).request('/metrics/vdot?range=all')
        ).json()) as any;
        expect(body.range).toBe('all');
        expect(body.headline.emptyText).toBeTruthy();
      },
    },
    failure: {
      'an unknown metric is a 404 envelope': async () => {
        const res = await (await emptyApp()).request('/metrics/nope?demo=true');
        await expectEnvelope(res, 404, /Metric "nope" not found/);
      },
      'an unknown range is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/metrics/form?demo=true&range=5y');
        await expectEnvelope(res, 400);
      },
      'a store read failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request('/metrics/form');
        await expectEnvelope(res, 500, /Internal Server Error/);
      },
    },
  },

  'POST /pace-plan': {
    success: {
      'demo: hill-adjusted 10k splits that sum to the goal time, taper in window': async () => {
        const res = await (await emptyApp()).request('/pace-plan', json({ demo: true }));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.target).toEqual({ sec: 2520, source: 'goal' });
        expect(body.course).toEqual({ source: 'demo', points: 6 });
        expect(body.pacing.km).toHaveLength(10);
        expect(body.pacing.km.reduce((s: number, x: any) => s + x.timeSec, 0)).toBe(2520);
        expect(body.pacing.mile.at(-1).cumulativeSec).toBe(2520);
        expect(body.pacing.km[2].timeSec).toBeGreaterThan(body.pacing.km[0].timeSec);
        expect(body.pacing.km[5].timeSec).toBeLessThan(body.pacing.km[0].timeSec);
        expect(body.readiness).toMatchObject({ verdict: 'in-window', raceDate: '2026-09-06' });
      },
      'demo: strategy, target, heat and a flat profile from the request': async () => {
        const res = await (await emptyApp()).request(
          '/pace-plan',
          json({
            demo: true,
            strategy: 'negative',
            targetSec: 2400,
            tempC: 30,
            dewPointC: 20,
            profile: [
              { distanceM: 0, elevationM: 5 },
              { distanceM: 10_000, elevationM: 5 },
            ],
          }),
        );
        const body = (await res.json()) as any;
        expect(body.target).toEqual({ sec: 2400, source: 'input' });
        expect(body.course).toEqual({ source: 'profile', points: 2 });
        expect(body.pacing.strategy).toBe('negative');
        expect(body.pacing.heat.pct).toBe(5.1);
        expect(body.pacing.targetSec).toBe(Math.round(2400 * 1.051));
        expect(body.pacing.secondHalfSec).toBeLessThan(body.pacing.firstHalfSec);
      },
      'live, empty store: a reason, nothing written': async () => {
        const store = await tempStore();
        const app = buildApp({ config, store, llm: null });
        const res = await app.request('/pace-plan', json({}));
        expect(res.status).toBe(200);
        const body = (await res.json()) as any;
        expect(body.pacing).toBeNull();
        expect(body.reason).toMatch(/No goal race/);
        expect(body.readiness.verdict).toBe('unknown');
        expect(await store.loadGoal()).toBeNull();
        expect(await store.loadPlan()).toBeNull();
      },
      'live: the stored goal and a prediction from the anchors': async () => {
        const { app, store } = await seededApp();
        await store.saveGoal({ distance: '5k', date: '2026-08-01' });
        const body = (await (await app.request('/pace-plan', json({}))).json()) as any;
        expect(body.target.source).toBe('prediction');
        expect(body.pacing.km).toHaveLength(5);
        expect(body.readiness.message).toMatch(/No saved training plan/);
      },
    },
    failure: {
      'an unknown strategy is a 400 envelope': async () => {
        const res = await (await emptyApp()).request(
          '/pace-plan',
          json({ demo: true, strategy: 'positive' }),
        );
        await expectEnvelope(res, 400, /strategy/);
      },
      'a bad profile is a 400 envelope': async () => {
        const res = await (await emptyApp()).request(
          '/pace-plan',
          json({ demo: true, profile: [{ distanceM: 0, elevationM: 0 }] }),
        );
        await expectEnvelope(res, 400, /at least 2 points/);
      },
      'temperature without a dew point is a 400 envelope': async () => {
        const res = await (await emptyApp()).request('/pace-plan', json({ demo: true, tempC: 25 }));
        await expectEnvelope(res, 400, /together/);
      },
      'a dew point above the temperature is a 400 envelope': async () => {
        const res = await (await emptyApp()).request(
          '/pace-plan',
          json({ demo: true, tempC: 20, dewPointC: 25 }),
        );
        await expectEnvelope(res, 400, /Dew point/);
      },
      'a store read failure is a 500 envelope': async () => {
        const res = await (await failingApp(new Error('disk on fire'))).request(
          '/pace-plan',
          json({}),
        );
        await expectEnvelope(res, 500, /Internal Server Error/);
      },
    },
  },

  'POST /sync': {
    success: {
      'returns the sync result': async () => {
        sync.impl = async () => ({ fetched: 3, ok: true });
        const res = await (await emptyApp()).request('/sync', json({}));
        expect(res.status).toBe(200);
        expect(await res.json()).toEqual({ fetched: 3, ok: true });
      },
    },
    failure: {
      'offline (no credentials) is a 500 envelope': async () => {
        const res = await (await emptyApp()).request('/sync', json({}));
        await expectEnvelope(res, 500);
      },
    },
  },
};

// Several routes build, re-plan or match a whole season in one test. They are deterministic but slow on a busy
// runner: "restores the plan the last re-plan replaced" took 1.0 s on Windows/Node 24 and passed 5 s, vitest's
// default, on Windows/Node 22 (run 51149794021). So the registry gives each test an explicit limit.
const ROUTE_TEST_TIMEOUT_MS = 30_000;

describe('API routes (registry)', () => {
  for (const [route, { success, failure }] of Object.entries(ROUTE_TESTS)) {
    describe(route, () => {
      for (const [name, run] of Object.entries(success))
        it(`success: ${name}`, run, ROUTE_TEST_TIMEOUT_MS);
      for (const [name, run] of Object.entries(failure))
        it(`failure: ${name}`, run, ROUTE_TEST_TIMEOUT_MS);
    });
  }

  it('every registered route has success AND failure tests (and no stale entries)', async () => {
    const app = await emptyApp();
    const registered = [
      ...new Set(app.routes.filter((r) => r.method !== 'ALL').map((r) => `${r.method} ${r.path}`)),
    ].sort();
    expect(registered.length).toBeGreaterThan(0);
    expect(Object.keys(ROUTE_TESTS).sort()).toEqual(registered);
    for (const [route, cases] of Object.entries(ROUTE_TESTS)) {
      expect(Object.keys(cases.success).length, `${route} success`).toBeGreaterThan(0);
      expect(Object.keys(cases.failure).length, `${route} failure`).toBeGreaterThan(0);
    }
  });
});

describe('onError status mapping', () => {
  const cases: Array<[string, () => Error, number, RegExp]> = [
    ['StravaRateLimitError', () => new StravaRateLimitError(undefined), 429, /rate limit/],
    ['StravaApiError', () => new StravaApiError(500, 'upstream exploded'), 502, /^Upstream Strava/],
    ['SyncLockError', () => new SyncLockError('locked'), 409, /locked/],
    ['ShoeError not_found', () => new ShoeError('No shoe', 'not_found'), 404, /No shoe/],
    [
      'ShoeError invalid_limit',
      () => new ShoeError('Bad limit', 'invalid_limit'),
      400,
      /Bad limit/,
    ],
    ['a generic Error', () => new Error('kaboom'), 500, /^Internal Server Error$/],
    ['an Error with no message', () => new Error(''), 500, /Internal Server Error/],
  ];

  for (const [name, make, status, message] of cases) {
    it(`maps ${name} from /sync to ${status}`, async () => {
      sync.impl = async () => {
        throw make();
      };
      const res = await (await emptyApp()).request('/sync', {
        method: 'POST',
        headers: { 'content-type': 'application/json', 'x-request-id': `req-${status}` },
      });
      const body = await expectEnvelope(res, status, message);
      // A caller-supplied request id is propagated end to end.
      expect(body.requestId).toBe(`req-${status}`);
    });
  }

  it('maps a framework 400 (malformed JSON) to 400', async () => {
    const res = await (await emptyApp()).request('/plan', json('not json'));
    await expectEnvelope(res, 400, /Malformed JSON/);
  });

  it('maps an unknown route to a 404 envelope', async () => {
    await expectEnvelope(await (await emptyApp()).request('/nope'), 404, /No route for GET \/nope/);
  });

  it('a validation failure (400) goes through the envelope', async () => {
    await expectEnvelope(
      await (await emptyApp()).request('/profile/screening', json({ answers: 'x' })),
      400,
    );
  });
});
