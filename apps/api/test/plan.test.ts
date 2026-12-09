import { rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { LocalStore, loadConfig } from '@stride/core';
import { RaceGoal } from '@stride/schemas';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

// PLAN-025: goalTimeSec / customDistanceM on POST /plan, with a scratch store.
const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

function setup() {
  const dir = path.join(
    os.tmpdir(),
    `stride-api-plan-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
  );
  dirs.push(dir);
  const store = new LocalStore(dir);
  const app = buildApp({
    config: loadConfig({ STRIDE_NOW: '2026-07-09T00:00:00Z' }),
    store,
    llm: null,
  });
  const post = (body: unknown) =>
    app.request('/plan', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    });
  return { store, post };
}

describe('POST /plan goal time and custom distance (PLAN-025)', () => {
  it('demo: returns a goalAssessment with suggestedGoalSec and stays read-only', async () => {
    const { store, post } = setup();
    const res = await post({ demo: true, weeks: 4, goalTimeSec: 2460 });
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.plan.weeks).toHaveLength(4);
    expect(body.goalAssessment).toMatchObject({
      estimate: true,
      rating: 'unrealistic',
      goalTimeSec: 2460,
      gapSec: 140,
      requiredVdot: 50.5,
      suggestedGoalSec: 2600,
    });
    expect(await store.loadGoal()).toBeNull();
    expect(await store.loadPlan()).toBeNull();
  });

  it('demo output is byte-identical across two calls', async () => {
    const { post } = setup();
    const a = await (await post({ demo: true, weeks: 4, goalTimeSec: 2460 })).text();
    const b = await (await post({ demo: true, weeks: 4, goalTimeSec: 2460 })).text();
    expect(b).toBe(a);
  });

  it('live: stores the goal time and custom distance and keeps them on a re-run', async () => {
    const { store, post } = setup();
    const first = await post({
      weeks: 4,
      race: 'custom',
      customDistanceM: 15_000,
      goalTimeSec: 4500,
      date: '2026-10-01',
    });
    expect(first.status).toBe(200);
    expect(((await first.json()) as any).goalAssessment.estimate).toBe(true);
    expect(await store.loadGoal()).toMatchObject({
      distance: 'custom',
      customDistanceM: 15_000,
      goalTimeSec: 4500,
      date: '2026-10-01',
    });

    // Regression (the drop bug): a call without the fields keeps them.
    const again = await post({ weeks: 4 });
    expect(again.status).toBe(200);
    expect(await store.loadGoal()).toMatchObject({
      distance: 'custom',
      customDistanceM: 15_000,
      goalTimeSec: 4500,
      date: '2026-10-01',
    });
  });

  it('live: a build plan leaves the stored goal (and its goal time) alone', async () => {
    const { store, post } = setup();
    const stored = RaceGoal.parse({ distance: '10k', name: '10k', goalTimeSec: 2460 });
    await store.saveGoal(stored);
    const res = await post({ kind: 'build', weeks: 6 });
    expect(res.status).toBe(200);
    expect(((await res.json()) as any).goalAssessment.rating).toBeNull();
    expect(await store.loadGoal()).toEqual(stored);
  });

  it.each([
    [{ race: 'custom' }, /custom race needs a distance/],
    [{ race: '10k', customDistanceM: 15_000 }, /custom distance needs race "custom"/],
    [{ kind: 'build', goalTimeSec: 2460 }, /build plan has no race/],
    [{ goalTimeSec: -1 }, /goalTimeSec/],
    [{ goalTimeSec: 12.5 }, /goalTimeSec/],
    [{ goalTimeSec: '41:00' }, /goalTimeSec/],
    [{ race: 'custom', customDistanceM: 0 }, /customDistanceM/],
  ])('400 with { error, requestId } on %o', async (body, message) => {
    const { store, post } = setup();
    const res = await post({ ...body, weeks: 4 });
    expect(res.status).toBe(400);
    const json = (await res.json()) as any;
    expect(json.error).toMatch(message);
    expect(typeof json.requestId).toBe('string');
    expect(res.headers.get('x-request-id')).toBe(json.requestId);
    expect(await store.loadGoal()).toBeNull();
    expect(await store.loadPlan()).toBeNull();
  });
});
