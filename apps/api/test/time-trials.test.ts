import { mkdtemp, readdir, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { LocalStore, loadConfig } from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** PLAN-003: POST /time-trials (writes unless demo) and GET /time-trials. */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function tempStore(): Promise<{ store: LocalStore; dir: string }> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-tt-'));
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
}

describe('POST /time-trials', () => {
  it('live: stores the time trial and resolves it as the current VDOT', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request('/time-trials', post({ distanceM: 5000, timeSec: 1200 }));
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body).toMatchObject({
      saved: true,
      timeTrial: { id: 'tt-2026-07-09-5000m-1200s', date: '2026-07-09' },
      vdot: { source: 'time_trial', sourceRef: 'tt-2026-07-09-5000m-1200s', freshness: 'fresh' },
    });
    expect(body.timeTrials).toHaveLength(1);
    expect(await store.loadTimeTrials()).toHaveLength(1);

    const list = (await (await app.request('/time-trials')).json()) as any;
    expect(list.timeTrials).toHaveLength(1);
    expect(list.vdot.source).toBe('time_trial');
  });

  it('records the result and returns the red flags of its note (#1061)', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const trial = { distanceM: 5000, timeSec: 1200 };
    const flagged = await app.request('/time-trials', post({ ...trial, note: 'chest pain' }));
    expect(((await flagged.json()) as any).flags).toEqual([
      expect.stringMatching(/Stop exercising/),
    ]);
    expect(await store.loadTimeTrials()).toHaveLength(1);
    const demo = await app.request('/time-trials', post({ ...trial, demo: true, note: 'fainted' }));
    expect(((await demo.json()) as any).flags).toHaveLength(1);
    const fine = await app.request('/time-trials', post({ ...trial, note: 'windy' }));
    expect(((await fine.json()) as any).flags).toEqual([]);
  });

  it('demo: read-only, nothing is written', async () => {
    const { store, dir } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const res = await app.request(
      '/time-trials',
      post({ demo: true, distanceM: 10_000, timeSec: 2400, altitudeM: 1600, date: '2026-07-01' }),
    );
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.saved).toBe(false);
    expect(body.timeTrials).toHaveLength(1);
    expect(body.vdot.candidates.some((c: any) => c.sourceRef === body.timeTrial.id)).toBe(true);
    expect(await store.loadTimeTrials()).toEqual([]);
    expect(await readdir(dir)).toEqual([]);
  });

  it('bad input is a 400 { error, requestId } and nothing is written', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    await expectEnvelope(
      await app.request('/time-trials', post({ distanceM: 5000 })),
      400,
      /timeSec/,
    );
    await expectEnvelope(
      await app.request('/time-trials', post({ distanceM: 800, timeSec: 130 })),
      400,
      /distanceM/,
    );
    await expectEnvelope(
      await app.request('/time-trials', post({ distanceM: 1600, timeSec: 204 })),
      400,
      /timeSec/,
    );
    await expectEnvelope(
      await app.request(
        '/time-trials',
        post({ distanceM: 5000, timeSec: 1200, date: '2026-07-10' }),
      ),
      400,
      /after today/,
    );
    await expectEnvelope(
      await app.request(
        '/time-trials',
        post({ distanceM: 5000, timeSec: 1200, tempC: 10, dewPointC: 15 }),
      ),
      400,
      /Dew point/,
    );
    await expectEnvelope(
      await app.request(
        '/time-trials',
        post({ distanceM: 5000, timeSec: 1200, date: '2026-02-30' }),
      ),
      400,
    );
    expect(await store.loadTimeTrials()).toEqual([]);
  });
});

describe('GET /time-trials', () => {
  it('demo: no time trials; the VDOT comes from the demo data', async () => {
    const { store } = await tempStore();
    const app = buildApp({ config, store, llm: null });
    const body = (await (await app.request('/time-trials?demo=true')).json()) as any;
    expect(body.timeTrials).toEqual([]);
    expect(body.vdot.source).not.toBe('time_trial');
    expect(body.vdot.vdot).toBeGreaterThan(30);
  });
});
