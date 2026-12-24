import { mkdtemp, readdir, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  DEMO_PROFILE,
  demoMetricDetail,
  demoMetricHub,
  LocalStore,
  loadConfig,
  METRIC_IDS,
} from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** NAV-011: GET /metrics and GET /metrics/:id (read-only in demo and live). */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function tempStore(): Promise<{ store: LocalStore; dir: string }> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-metrics-'));
  dirs.push(dir);
  return { store: new LocalStore(dir), dir };
}

const NOW = '2026-07-09T00:00:00Z';
const config = loadConfig({ STRIDE_NOW: NOW });
const json = (x: unknown) => JSON.parse(JSON.stringify(x));

interface Hub {
  units: string;
  groups: {
    group: string;
    tiles: { id: string; valueText: string | null; emptyText: string | null }[];
  }[];
}

describe('GET /metrics', () => {
  it('demo: the core hub view, every tile, nothing written', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/metrics?demo=true');
    expect(res.status).toBe(200);
    const body = (await res.json()) as Hub;
    expect(body).toEqual(json(demoMetricHub(NOW)));
    expect(body.groups.flatMap((g) => g.tiles.map((t) => t.id))).toEqual([...METRIC_IDS]);
    expect(await readdir(dir)).toEqual([]);
  });

  it('demo output is byte-identical across two requests with a pinned clock', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const a = await (await app.request('/metrics?demo=true')).text();
    const b = await (await app.request('/metrics?demo=true')).text();
    expect(a).toBe(b);
  });

  it('units=mi switches the units', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const mi = (await (await app.request('/metrics?demo=true&units=mi')).json()) as Hub;
    expect(mi.units).toBe('imperial');
    const km = (await (await app.request('/metrics?demo=true&units=km')).json()) as Hub;
    expect(km.units).toBe('metric');
    const bad = await app.request('/metrics?demo=true&units=furlongs');
    expect(bad.status).toBe(400);
    for (const [u, want] of [
      ['mi', 'imperial'],
      ['km', 'metric'],
    ] as const) {
      const detail = (await (
        await app.request(`/metrics/weeklyVolume?demo=true&units=${u}`)
      ).json()) as { units: string };
      expect(detail.units).toBe(want);
    }
  });

  it('live with an empty store: every tile empty with its reason, read-only', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/metrics');
    expect(res.status).toBe(200);
    const body = (await res.json()) as Hub;
    const tiles = body.groups.flatMap((g) => g.tiles);
    expect(tiles).toHaveLength(METRIC_IDS.length);
    for (const t of tiles) {
      expect(t.valueText, t.id).toBeNull();
      expect(t.emptyText, t.id).toBeTruthy();
    }
    expect(await readdir(dir)).toEqual([]);
  });

  it("live: uses the profile's units", async () => {
    const { store } = await tempStore();
    await store.saveProfile({ ...DEMO_PROFILE, units: 'imperial' });
    const app = buildApp({ config, store, llm: null });
    const body = (await (await app.request('/metrics')).json()) as Hub;
    expect(body.units).toBe('imperial');
  });
});

describe('GET /metrics/:id', () => {
  it('demo: the core detail view, default range 3m', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/metrics/form?demo=true');
    expect(res.status).toBe(200);
    const body = await res.json();
    expect(body).toEqual(json(demoMetricDetail('form', '3m', NOW)));
    expect(body).toMatchObject({ id: 'form', range: '3m' });
    expect(await readdir(dir)).toEqual([]);
  });

  it('every metric over every range answers', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    for (const id of METRIC_IDS) {
      for (const range of ['4w', '3m', '1y', 'all']) {
        const res = await app.request(`/metrics/${id}?demo=true&range=${range}`);
        expect(res.status, `${id} ${range}`).toBe(200);
      }
    }
    // Every metric × 4 ranges: about 4.5 s under coverage in CI, too close to the 5 s default.
  }, 30_000);

  it('rejects an unknown metric (404) and a bad range (400)', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const missing = await app.request('/metrics/nope?demo=true');
    expect(missing.status).toBe(404);
    expect(await missing.json()).toMatchObject({ error: 'Metric "nope" not found' });
    expect((await app.request('/metrics/form?demo=true&range=2w')).status).toBe(400);
  });

  it('live with an empty store: the empty reason, no series, read-only', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/metrics/hrv?range=4w');
    expect(res.status).toBe(200);
    const body = (await res.json()) as {
      series: unknown[];
      headline: { emptyText: string | null };
      explanation: string | null;
    };
    expect(body.series).toEqual([]);
    expect(body.headline.emptyText).toMatch(/No readings yet/);
    expect(body.explanation).toBeNull();
    expect(await readdir(dir)).toEqual([]);
  });

  it('only GET: no write route', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    for (const method of ['POST', 'PUT', 'PATCH', 'DELETE']) {
      const res = await app.request('/metrics/form?demo=true', { method });
      expect(res.status, method).toBeGreaterThanOrEqual(400);
      expect(res.status, method).toBeLessThan(500);
    }
    expect(await readdir(dir)).toEqual([]);
  });
});
