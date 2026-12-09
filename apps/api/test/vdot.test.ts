import { mkdtemp, readdir, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { demoVdotHistoryView, LocalStore, loadConfig, type VdotHistory } from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** PLAN-045: GET /vdot (read-only in demo and live). */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function tempStore(): Promise<{ store: LocalStore; dir: string }> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-vdot-'));
  dirs.push(dir);
  return { store: new LocalStore(dir), dir };
}

const NOW = '2026-07-09T00:00:00Z';
const config = loadConfig({ STRIDE_NOW: NOW });

describe('GET /vdot', () => {
  it('demo: the core view (steps with evidence, a band to race day), nothing written', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/vdot?demo=true');
    expect(res.status).toBe(200);
    const body = (await res.json()) as VdotHistory;
    expect(body).toEqual(JSON.parse(JSON.stringify(demoVdotHistoryView(NOW))));
    expect(body.estimate).toBe(true);
    expect(body.steps.length).toBeGreaterThan(1);
    expect(body.steps.every((s) => s.evidence.length > 0)).toBe(true);
    expect(body.band?.estimate).toBe(true);
    expect(await readdir(dir)).toEqual([]);
  });

  it('weeks narrows the window', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const body = (await (await app.request('/vdot?demo=true&weeks=4')).json()) as VdotHistory;
    expect(body.weeks).toBe(4);
    expect(body.from).toBe('2026-06-11');
  });

  it('rejects an out-of-range weeks with the error envelope', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    for (const q of ['weeks=0', 'weeks=105', 'weeks=abc']) {
      const res = await app.request(`/vdot?demo=true&${q}`);
      expect(res.status).toBe(400);
      const body = (await res.json()) as { error: string; requestId: string };
      expect(typeof body.requestId).toBe('string');
    }
  });

  it('live with an empty store: no steps and a reason, read-only', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const body = (await (await app.request('/vdot')).json()) as VdotHistory;
    expect(body.steps).toEqual([]);
    expect(body.reason).toMatch(/time trial/);
    expect(body.band).toBeNull();
    expect(await readdir(dir)).toEqual([]);
  });
});
