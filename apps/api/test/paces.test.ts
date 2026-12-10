import { mkdtemp, readdir, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { DEMO_PROFILE, demoPacesView, LocalStore, loadConfig } from '@stride/core';
import { PacesView } from '@stride/schemas';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** PLAN-044: GET /paces (read-only in demo and live). */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function tempStore(): Promise<{ store: LocalStore; dir: string }> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-paces-'));
  dirs.push(dir);
  return { store: new LocalStore(dir), dir };
}

const NOW = '2026-07-09T00:00:00Z';
const config = loadConfig({ STRIDE_NOW: NOW });

describe('GET /paces', () => {
  it('demo: the core view, schema-valid, nothing written', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/paces?demo=true');
    expect(res.status).toBe(200);
    const body = PacesView.parse(await res.json());
    expect(body).toEqual(JSON.parse(JSON.stringify(demoPacesView(NOW))));
    expect(body.ladder?.lanes.map((l) => l.zone)).toEqual(['E', 'M', 'T', 'I', 'R']);
    expect(body.ladder?.lanes.map((l) => l.zoneIndex)).toEqual([0, 1, 2, 3, 4]);
    expect(body.ladder?.lanes[0]?.label).toMatch(/^\d:\d\d–\d:\d\d$/);
    expect(body.provenance?.plate).toEqual(['VDOT 48.4', 'from 5k race', '26 days ago']);
    expect(body.links.paces).toMatch(/daniels\.md#paces$/);
    expect(await readdir(dir)).toEqual([]);
  });

  it('demo output is byte-identical across two requests with a pinned clock', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const a = await (await app.request('/paces?demo=true')).text();
    const b = await (await app.request('/paces?demo=true')).text();
    expect(a).toBe(b);
  });

  it('units=mi gives per-mile paces; units=km per-km', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const mi = PacesView.parse(await (await app.request('/paces?demo=true&units=mi')).json());
    const km = PacesView.parse(await (await app.request('/paces?demo=true&units=km')).json());
    expect(mi.ladder?.unit).toBe('/mi');
    expect(km.ladder?.unit).toBe('/km');
  });

  it('live: the profile VDOT and its imperial units; read-only', async () => {
    const { store, dir } = await tempStore();
    await store.saveProfile({
      ...DEMO_PROFILE,
      units: 'imperial',
      vdot: 50,
      updatedAt: '2026-07-01',
    });
    const before = await readdir(dir);
    const app = buildApp({ config, store, llm: null });
    const body = PacesView.parse(await (await app.request('/paces')).json());
    expect(body.units).toBe('imperial');
    expect(body.provenance?.source).toBe('profile');
    expect(body.vdot).toBe(50);
    expect(await readdir(dir)).toEqual(before);
  });

  it('live with an empty store: no ladder and a reason', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const body = PacesView.parse(await (await app.request('/paces')).json());
    expect(body.ladder).toBeNull();
    expect(body.reason).toMatch(/time trial/);
    expect(await readdir(dir)).toEqual([]);
  });

  it('rejects an unknown units value with the error envelope', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/paces?demo=true&units=leagues');
    expect(res.status).toBe(400);
    const body = (await res.json()) as { error: string; requestId: string };
    expect(typeof body.requestId).toBe('string');
  });
});
