import { mkdtemp, readdir, readFile, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  demoReplanPlan,
  LocalStore,
  loadConfig,
} from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** PLAN-031: POST /plan/replan and POST /plan/replan/undo. */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function tempStore(): Promise<{ store: LocalStore; dir: string }> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-replan-'));
  dirs.push(dir);
  return { store: new LocalStore(dir), dir };
}

const NOW = '2026-07-09T00:00:00Z';
const config = loadConfig({ STRIDE_NOW: NOW });

const post = (body: unknown) => ({
  method: 'POST',
  headers: { 'content-type': 'application/json' },
  body: JSON.stringify(body),
});

async function expectEnvelope(res: Response, status: number, error?: RegExp) {
  expect(res.status).toBe(status);
  const body = (await res.json()) as { error: string; requestId: string };
  if (error) expect(body.error).toMatch(error);
  expect(typeof body.requestId).toBe('string');
  expect(res.headers.get('x-request-id')).toBe(body.requestId);
  return body;
}

describe('POST /plan with a STOP note (#1060)', () => {
  it('returns the week of rest and changes nothing in the store', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const made = (await (
      await app.request('/plan', post({ race: '10k', weeks: 8 }))
    ).json()) as any;
    expect(made.saved).toBe(true);
    expect(made.halted).toBeUndefined();
    await app.request('/plan/replan', post({ reason: 'missed a week' }));
    const snapshot = async () =>
      Promise.all(
        (await readdir(dir))
          .sort()
          .map(async (f) => [f, await readFile(path.join(dir, f), 'utf8')]),
      );
    const before = await snapshot();
    expect(before.map(([f]) => f)).toEqual(
      expect.arrayContaining(['goal.json', 'plan-progress.json', 'plan.json', 'plan.prev.json']),
    );

    const res = await app.request('/plan', post({ race: '5k', note: 'chest pain on the hills' }));
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body).toMatchObject({ saved: false, halted: true });
    expect(body.plan.weeks).toHaveLength(1);
    expect(body.flags[0]).toMatch(/Stop exercising/);
    // Only the stop itself is kept (#1279), without the note.
    const after = await snapshot();
    expect(after.filter(([f]) => f !== 'check-in.json')).toEqual(before);
    expect(after.find(([f]) => f === 'check-in.json')?.[1]).not.toMatch(/pain|hills/);
  });
});

describe('POST /plan/replan', () => {
  it('demo: deterministic, valid and read-only', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const a = await app.request('/plan/replan', post({ demo: true, reason: 'demo' }));
    expect(a.status).toBe(200);
    const text = await a.text();
    const b = await (
      await app.request('/plan/replan', post({ demo: true, reason: 'demo' }))
    ).text();
    expect(b).toBe(text);
    const body = JSON.parse(text);
    expect(body).toMatchObject({
      saved: false,
      demo: true,
      validation: { valid: true },
      plan: { revision: 2, replanReason: 'demo', replannedFrom: '2026-07-09' },
      replan: { replannedFrom: '2026-07-09', revision: 2 },
    });
    expect(await readdir(dir)).toEqual([]);
  });

  it('live: saves the re-plan with the previous revision, and undo restores it', async () => {
    const { store, dir } = await tempStore();
    const plan = demoReplanPlan(NOW);
    await store.saveProfile(DEMO_PROFILE);
    await store.savePlan(plan);
    await store.saveActivities([...demoHistory(), demoActivity()]);
    const app = buildApp({ config, store, llm: null });

    const res = await app.request('/plan/replan', post({ reason: 'missed three days' }));
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.saved).toBe(true);
    const saved = await store.loadPlan();
    expect(saved?.revision).toBe(2);
    expect(saved?.replanReason).toBe('missed three days');
    expect(saved?.weeks.slice(0, 3)).toEqual(plan.weeks.slice(0, 3));
    expect(await readdir(dir)).toContain('plan.prev.json');
    // GET /plan serves the re-planned plan.
    expect(((await (await app.request('/plan')).json()) as any).revision).toBe(2);

    const undo = await app.request('/plan/replan/undo', post({}));
    expect(undo.status).toBe(200);
    expect(await undo.json()).toMatchObject({ restored: true, plan: { id: plan.id } });
    expect(await store.loadPlan()).toEqual(plan);
    await expectEnvelope(await app.request('/plan/replan/undo', post({})), 404, /Nothing to undo/);
  });

  it('a reason with a STOP symptom is refused and changes nothing (#1061)', async () => {
    const { store, dir } = await tempStore();
    await store.savePlan(demoReplanPlan(NOW));
    const app = buildApp({ config, store, llm: null });
    for (const demo of [false, true]) {
      const res = await app.request('/plan/replan', post({ demo, reason: 'chest pain, fainted' }));
      await expectEnvelope(res, 409, /Stop exercising.*The plan was not changed\./);
    }
    expect(await store.loadPlan()).toEqual(demoReplanPlan(NOW));
    // The stop is kept (#1279).
    expect((await readdir(dir)).sort()).toEqual(['check-in.json', 'plan.json']);
  });

  it('404 without a saved plan, 409 for a finished plan, 400 for a bad body', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    await expectEnvelope(await app.request('/plan/replan', post({})), 404, /No saved plan/);
    await store.savePlan(demoReplanPlan('2026-01-01T00:00:00Z'));
    await expectEnvelope(await app.request('/plan/replan', post({})), 409, /over/);
    await expectEnvelope(
      await app.request('/plan/replan', post({ reason: 'x'.repeat(501) })),
      400,
      /reason/,
    );
  });
});
