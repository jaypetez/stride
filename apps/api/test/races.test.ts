import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  detectRaceResults,
  LocalStore,
  loadConfig,
} from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** RACE-012: GET /races and PATCH /races/:id. */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function tempStore(): Promise<LocalStore> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-races-'));
  dirs.push(dir);
  return new LocalStore(dir);
}

const NOW = '2026-07-09T00:00:00Z';
const config = loadConfig({ STRIDE_NOW: NOW });

/** A live store holding the RACE-011 results for the demo history. */
async function seededStore(): Promise<LocalStore> {
  const store = await tempStore();
  await store.saveRaceResults(
    detectRaceResults([...demoHistory(), demoActivity()], { profile: DEMO_PROFILE }, NOW),
  );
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

describe('GET /races', () => {
  it('demo: lists the planted demo races newest first, deterministically', async () => {
    const app = buildApp({ config, store: await tempStore(), llm: null });
    const res = await app.request('/races?demo=true');
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.demo).toBe(true);
    expect(body.races.map((r: any) => r.activityId)).toEqual([
      'demo-race-half',
      'demo-race-parkrun',
    ]);
    const half = body.races[0];
    expect(half).toMatchObject({
      name: 'City Half Marathon',
      distanceLabel: 'half marathon',
      isRace: true,
      decidedBy: 'scorer',
      detectedAt: NOW,
    });
    expect(half.vdot).toBeGreaterThan(40);
    expect(half.reasons[0]).toMatch(/Name suggests a race/);
    expect(body.candidates.length).toBeGreaterThan(0);
    expect(body.candidates.every((c: any) => !c.isRace)).toBe(true);
    // Byte-identical across calls with the clock pinned.
    const again = await (await app.request('/races?demo=true')).text();
    expect(again).toBe(JSON.stringify(body));
  });

  it('live: an empty store lists nothing', async () => {
    const app = buildApp({ config, store: await tempStore(), llm: null });
    const body = (await (await app.request('/races')).json()) as any;
    expect(body).toEqual({ races: [], candidates: [], demo: false });
  });

  it('live: reads stored race results with overrides applied', async () => {
    const store = await seededStore();
    await store.setRaceOverride('demo-race-parkrun', 'rejected', NOW);
    const app = buildApp({ config, store, llm: null });
    const body = (await (await app.request('/races')).json()) as any;
    expect(body.races.map((r: any) => r.activityId)).toEqual(['demo-race-half']);
    const parkrun = body.candidates.find((c: any) => c.activityId === 'demo-race-parkrun');
    expect(parkrun).toMatchObject({ isRace: false, decidedBy: 'user', override: 'rejected' });
  });

  it('a store failure is a 500 envelope', async () => {
    const store = await tempStore();
    Object.assign(store, {
      loadRaceResults: async () => {
        throw new Error('disk on fire');
      },
    });
    const app = buildApp({ config, store, llm: null });
    await expectEnvelope(await app.request('/races'), 500, /^Internal Server Error$/);
  });
});

describe('PATCH /races/:id', () => {
  it('live: confirming a candidate stores the override and makes it a race', async () => {
    const store = await seededStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/races/demo-hist-41', patch({ override: 'confirmed' }));
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.saved).toBe(true);
    expect(body.race).toMatchObject({
      activityId: 'demo-hist-41',
      isRace: true,
      detectedIsRace: false,
      decidedBy: 'user',
      override: 'confirmed',
    });
    expect(await store.loadRaceOverrides()).toEqual([
      { activityId: 'demo-hist-41', verdict: 'confirmed', setAt: NOW },
    ]);
    const list = (await (await app.request('/races')).json()) as any;
    expect(list.races.map((r: any) => r.activityId)).toContain('demo-hist-41');
  });

  it('live: rejecting a detected race removes it from the races list', async () => {
    const store = await seededStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/races/demo-race-half', patch({ override: 'rejected' }));
    expect(((await res.json()) as any).race).toMatchObject({ isRace: false, override: 'rejected' });
    const list = (await (await app.request('/races')).json()) as any;
    expect(list.races.map((r: any) => r.activityId)).toEqual(['demo-race-parkrun']);
  });

  it('demo: applies the override in memory and writes nothing', async () => {
    const store = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request(
      '/races/demo-race-parkrun',
      patch({ override: 'rejected', demo: true }),
    );
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.saved).toBe(false);
    expect(body.race).toMatchObject({ isRace: false, decidedBy: 'user', override: 'rejected' });
    expect(await store.loadRaceOverrides()).toEqual([]);
    // The demo list itself is unchanged by the PATCH.
    const list = (await (await app.request('/races?demo=true')).json()) as any;
    expect(list.races.map((r: any) => r.activityId)).toContain('demo-race-parkrun');
  });

  it('an unknown id is a 404 envelope (live and demo) and nothing is stored', async () => {
    const store = await seededStore();
    const app = buildApp({ config, store, llm: null });
    await expectEnvelope(
      await app.request('/races/nope', patch({ override: 'confirmed' })),
      404,
      /Race "nope" not found/,
    );
    await expectEnvelope(
      await app.request('/races/nope', patch({ override: 'confirmed', demo: true })),
      404,
    );
    expect(await store.loadRaceOverrides()).toEqual([]);
  });

  it('an invalid verdict is a 400 envelope', async () => {
    const store = await seededStore();
    const app = buildApp({ config, store, llm: null });
    for (const bad of [{}, { override: 'maybe' }, { override: 'confirmed', demo: 'yes' }]) {
      await expectEnvelope(
        await app.request('/races/demo-race-half', patch(bad)),
        400,
        /Invalid request/,
      );
    }
    expect(await store.loadRaceOverrides()).toEqual([]);
  });

  it('a non-JSON body is refused (CSRF guard)', async () => {
    const app = buildApp({ config, store: await seededStore(), llm: null });
    const res = await app.request('/races/demo-race-half', {
      method: 'PATCH',
      headers: { 'content-type': 'text/plain' },
      body: JSON.stringify({ override: 'confirmed' }),
    });
    expect(res.status).toBe(415);
  });
});
