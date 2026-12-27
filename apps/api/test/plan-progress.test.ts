import { mkdtemp, readdir, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  demoProgressPlan,
  LocalStore,
  loadConfig,
  makeSession,
} from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** PLAN-030: GET /plan/progress, PATCH /plan/progress/:key and GET /plan's progress summary. */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function tempStore(): Promise<LocalStore> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-progress-'));
  dirs.push(dir);
  return new LocalStore(dir);
}

const NOW = '2026-07-09T00:00:00Z';
const config = loadConfig({ STRIDE_NOW: NOW });

/** A live store holding the demo progress plan, the demo runs and profile. */
async function seededStore(): Promise<LocalStore> {
  const store = await tempStore();
  await store.saveProfile(DEMO_PROFILE);
  await store.savePlan(demoProgressPlan(NOW));
  await store.saveActivities([...demoHistory(), demoActivity()]);
  return store;
}

const patch = (body: unknown) => ({
  method: 'PATCH',
  headers: { 'content-type': 'application/json' },
  body: JSON.stringify(body),
});

async function expectEnvelope(res: Response, status: number, error?: RegExp) {
  expect(res.status).toBe(status);
  const body = (await res.json()) as { error: string; requestId: string };
  if (error) expect(body.error).toMatch(error);
  expect(typeof body.requestId).toBe('string');
  expect(res.headers.get('x-request-id')).toBe(body.requestId);
}

describe('GET /plan/progress', () => {
  it('demo: deterministic progress for the demo plan, nothing written', async () => {
    const store = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const a = await app.request('/plan/progress?demo=true');
    expect(a.status).toBe(200);
    const body = (await a.json()) as any;
    expect(body.demo).toBe(true);
    expect(body.planId).toBe('demo-progress-2026-06-15');
    expect(body.summary).toMatchObject({ asOf: '2026-07-09', completed: 16, missed: 1 });
    expect(body.sessions[0]).toMatchObject({
      key: '2026-06-16.0',
      status: 'completed',
      activityId: 'demo-hist-21',
    });
    const b = await app.request('/plan/progress?demo=true');
    expect(JSON.stringify(await b.json())).toBe(JSON.stringify(body));
    expect(await readdir(store.dir)).toEqual([]); // nothing written
  });

  it('live: recomputed in memory from the saved plan (read-only)', async () => {
    const store = await seededStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/plan/progress');
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.demo).toBe(false);
    expect(body.summary.completed).toBe(16);
    expect(await store.loadPlanProgress()).toBeNull();
  });

  it('live with no saved plan is a 404 envelope', async () => {
    const app = buildApp({ config, store: await tempStore(), llm: null });
    await expectEnvelope(await app.request('/plan/progress'), 404, /No saved plan/);
  });
});

describe('PATCH /plan/progress/:key', () => {
  it('demo: applies the override in memory and saves nothing', async () => {
    const store = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request(
      '/plan/progress/2026-07-07.0',
      patch({ action: 'done', demo: true }),
    );
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.saved).toBe(false);
    expect(body.session).toMatchObject({
      key: '2026-07-07.0',
      status: 'completed',
      source: 'user',
    });
    expect(body.summary.missed).toBe(0);
    expect(await readdir(store.dir)).toEqual([]);
  });

  it('live: writes the override, which wins over the matcher', async () => {
    const store = await seededStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/plan/progress/2026-06-16.0', patch({ action: 'skipped' }));
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.saved).toBe(true);
    expect(body.session).toMatchObject({ status: 'skipped', source: 'user' });
    const stored = await store.loadPlanProgress();
    expect(stored?.overrides).toEqual([{ key: '2026-06-16.0', action: 'skipped', setAt: NOW }]);

    const plan = (await (await app.request('/plan')).json()) as any;
    expect(plan.progress).toMatchObject({ skipped: 1, planId: plan.id });
  });

  it('rejects a bad key or action (400) and an unknown session (404)', async () => {
    const app = buildApp({ config, store: await seededStore(), llm: null });
    await expectEnvelope(
      await app.request('/plan/progress/yesterday', patch({ action: 'done' })),
      400,
      /key/,
    );
    await expectEnvelope(
      await app.request('/plan/progress/2026-06-16.0', patch({ action: 'maybe' })),
      400,
    );
    await expectEnvelope(
      await app.request('/plan/progress/2026-06-15.0', patch({ action: 'done' })),
      404,
      /not found/,
    );
    await expectEnvelope(
      await app.request('/plan/progress/2026-06-15.0', patch({ action: 'done', demo: true })),
      404,
      /not found/,
    );
  });

  it('refuses a race marked done before its day (409), and takes it on the day', async () => {
    const store = await seededStore();
    const plan = demoProgressPlan(NOW);
    const day = plan.weeks.flatMap((w) => w.days).find((d) => (d.date ?? '') > '2026-07-12');
    const race = { ...makeSession('race', 25, 3.33), date: day?.date, targetDistanceM: 5000 };
    if (day) day.sessions = [race];
    await store.savePlan(plan);
    const url = `/plan/progress/${day?.date}.0`;
    const at = (now: string) =>
      buildApp({ config: loadConfig({ STRIDE_NOW: now }), store, llm: null });
    await expectEnvelope(await at(NOW).request(url, patch({ action: 'done' })), 409, /own day/);
    expect((await store.loadPlanProgress())?.overrides).toEqual([]);
    const res = await at(`${day?.date}T10:00:00Z`).request(url, patch({ action: 'done' }));
    expect(res.status).toBe(200);
    expect(((await res.json()) as any).session.status).toBe('completed');
  });

  it('live with no saved plan is a 404', async () => {
    const app = buildApp({ config, store: await tempStore(), llm: null });
    await expectEnvelope(
      await app.request('/plan/progress/2026-06-16.0', patch({ action: 'done' })),
      404,
      /No saved plan/,
    );
  });
});

describe('GET /plan', () => {
  it('gains an additive progress summary; the plan fields are unchanged', async () => {
    const store = await seededStore();
    const app = buildApp({ config, store, llm: null });
    const body = (await (await app.request('/plan')).json()) as any;
    const saved = await store.loadPlan();
    const { progress, visuals, disclaimer, ...plan } = body;
    expect(disclaimer).toMatch(/medical/i);
    expect(plan).toEqual(JSON.parse(JSON.stringify(saved)));
    expect(progress).toMatchObject({
      planId: saved?.id,
      asOf: '2026-07-09',
      completed: 16,
      missed: 1,
    });
    // PLAN-043: the additive plan view, from the same progress snapshot.
    expect(visuals).toMatchObject({ planId: saved?.id, asOf: '2026-07-09' });
    expect(visuals.weeks).toHaveLength(saved?.weeks.length ?? 0);
    expect(visuals.summary).toMatch(/^(Week \d+ of \d+|Plan complete)/);
  });
});
