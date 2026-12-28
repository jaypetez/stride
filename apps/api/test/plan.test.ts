import { readFile, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { addDays, confirmCleared, LocalStore, loadConfig } from '@stride/core';
import { PlanProgress, RaceGoal } from '@stride/schemas';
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
  return { dir, store, post };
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
      gapSec: 129,
      requiredVdot: 50.5,
      suggestedGoalSec: 2589,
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

  it('live: a new plan drops the marks of the old one with the same ID (#1167)', async () => {
    const { store, post } = setup();
    await post({ weeks: 4, race: '10k' });
    const old = await store.loadPlan();
    const date = old?.weeks[0]?.days.find((d) => d.sessions[0]?.type !== 'rest')?.date;
    await store.savePlanProgress(
      PlanProgress.parse({
        planId: old?.id,
        updatedAt: '2026-07-09T00:00:00Z',
        entries: [],
        overrides: [{ key: `${date}.0`, action: 'skipped', setAt: '2026-07-09T00:00:00Z' }],
      }),
    );
    await post({ weeks: 4, race: 'half' });
    expect((await store.loadPlan())?.id).toBe(old?.id);
    expect((await store.loadPlanProgress())?.overrides ?? []).toEqual([]);
  });

  it('live: a race date in the past is refused (#1165)', async () => {
    const { store, post } = setup();
    const res = await post({ weeks: 4, race: '10k', date: '2026-07-08' });
    expect(res.status).toBe(400);
    expect(((await res.json()) as any).error).toMatch(/in the past/);
    expect(await store.loadPlan()).toBeNull();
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

describe('POST /plan: the Daniels builder and availability (PLAN-026)', () => {
  it('demo: a Daniels plan with phases, steps and per-session VDOT', async () => {
    const { post } = setup();
    const res = await post({ demo: true, race: '10k', weeks: 8 });
    expect(res.status).toBe(200);
    const { plan, validation } = (await res.json()) as any;
    expect(validation.valid).toBe(true);
    expect(plan.methodology).toBe('daniels');
    expect(plan.weeks.map((w: any) => w.danielsPhase)).toContain('I');
    const runs = plan.weeks.flatMap((w: any) =>
      w.days.flatMap((d: any) => d.sessions).filter((s: any) => s.type !== 'rest'),
    );
    expect(runs.every((s: any) => s.vdot > 0 && s.thresholdSpeedMps > 0)).toBe(true);
    expect(runs.some((s: any) => s.libraryId && s.steps?.length > 0)).toBe(true);
  });

  it('demo build: no taper and no race', async () => {
    const { post } = setup();
    const res = await post({ demo: true, kind: 'build', weeks: 6 });
    const { plan } = (await res.json()) as any;
    expect(plan.methodology).toBe('daniels');
    expect(JSON.stringify(plan).toLowerCase()).not.toContain('taper');
  });

  it('live: preferences shape the plan and are saved with the goal', async () => {
    const { store, post } = setup();
    const res = await post({ weeks: 8, preferences: { runDaysPerWeek: 4, longRunDay: 6 } });
    expect(res.status).toBe(200);
    const { plan } = (await res.json()) as any;
    expect(plan.goal.preferences).toMatchObject({ runDaysPerWeek: 4, longRunDay: 6 });
    // 6 is Saturday, whatever weekday the plan starts on (#1162).
    const saturday = plan.weeks[0].days.find((d: any) => new Date(d.date).getUTCDay() === 6);
    expect(saturday?.sessions[0]?.type).toBe('long');
    expect((await store.loadGoal())?.preferences).toMatchObject({ runDaysPerWeek: 4 });
    // A later request without preferences keeps them.
    const again = (await (await post({ weeks: 8 })).json()) as any;
    expect(again.plan.goal.preferences).toMatchObject({ runDaysPerWeek: 4, longRunDay: 6 });
  });

  it('demo: says why there are no longer long runs, and only when asked (#1219)', async () => {
    const { post } = setup();
    const body = { demo: true, race: 'marathon', weeks: 18 };
    expect((await (await post(body)).json()) as any).not.toHaveProperty('extraLongRuns');
    const asked = (await (
      await post({ ...body, preferences: { extraLongRuns: true } })
    ).json()) as any;
    expect(asked.extraLongRuns).toMatchObject({ on: false, reason: expect.any(String) });
  });

  it('live: a new plan keeps the wait for longer long runs of the one it replaces (#1219)', async () => {
    const { store, post } = setup();
    const body = { race: 'marathon', weeks: 18, preferences: { extraLongRuns: true } };
    const { plan } = (await (await post(body)).json()) as any;
    await store.savePlan({ ...plan, longRunsNotUntil: plan.endDate });
    const next = (await (await post(body)).json()) as any;
    expect(next.plan.longRunsNotUntil).toBe(plan.endDate);
  });

  it('live: a new plan has no longer long run beside one of the plan it replaces (#1219)', async () => {
    const { store, post } = setup();
    const body = { race: 'marathon', weeks: 18, preferences: { extraLongRuns: true } };
    const { plan } = (await (await post(body)).json()) as any;
    plan.weeks[3].extraLongRun = true;
    await store.savePlan(plan);
    const { date } = plan.weeks[3].days.find((d: any) => d.sessions[0]?.type === 'long');
    const next = (await (await post({ ...body, start: addDays(date, 1) })).json()) as any;
    expect(next.plan.longRunsNotUntil).toBe(addDays(date, 8));
  });

  it('live: a saved plan that cannot be read never blocks a new one, or a stop (#1219)', async () => {
    const { dir, store, post } = setup();
    const file = path.join(dir, 'plan.json');
    const body = { race: 'marathon', weeks: 18, preferences: { extraLongRuns: true } };
    await post(body);
    await writeFile(file, '{');
    // The stop comes first, with the option on (saved with the goal), and saves nothing.
    const stop = await post({ ...body, note: 'chest pain on the hills' });
    expect(stop.status).toBe(200);
    expect((await stop.json()) as any).toMatchObject({ halted: true, saved: false });
    expect(await readFile(file, 'utf8')).toBe('{');
    // The stop is kept (#1279), and so is the next plan's halt, until a clinician cleared the runner.
    expect((await (await post(body)).json()) as any).toMatchObject({ halted: true, saved: false });
    expect(await confirmCleared(store, '2026-07-09T00:00:00Z')).toBe('removed');
    // Nobody knows what the old plan stopped for, so the new one waits 14 days.
    const asked = await post(body);
    expect(asked.status).toBe(200);
    expect(((await asked.json()) as any).plan.longRunsNotUntil).toBe('2026-07-23');
    expect((await store.loadPlan())?.longRunsNotUntil).toBe('2026-07-23');
    await writeFile(file, '{');
    const normal = await post({ ...body, preferences: { extraLongRuns: false } });
    expect(normal.status).toBe(200);
    expect(((await normal.json()) as any).saved).toBe(true);
    expect((await store.loadPlan())?.longRunsNotUntil).toBeUndefined();
  });

  it.each([true, false])(
    'live: a broken progress file does not block a new plan (longer long runs: %s)',
    async (extraLongRuns) => {
      const { dir, store, post } = setup();
      const body = { race: 'marathon', weeks: 18, preferences: { extraLongRuns } };
      await post(body);
      await writeFile(path.join(dir, 'plan-progress.json'), '{');
      const res = await post(body);
      expect(res.status).toBe(200);
      expect(((await res.json()) as any).saved).toBe(true);
      // The file could have held a break.
      const wait = (await store.loadPlan())?.longRunsNotUntil;
      expect(wait).toBe(extraLongRuns ? '2026-07-23' : undefined);
    },
  );

  it.each([
    [{ preferences: { runDaysPerWeek: 2 } }, /runDaysPerWeek/],
    [{ preferences: { longRunDay: 0 } }, /longRunDay/],
    [{ preferences: { bogus: true } }, /preferences/],
    [{ preferences: { unavailableDays: [1, 2, 3, 4, 5] } }, /at least 3/],
  ])('400 on bad preferences %o', async (body, message) => {
    const { store, post } = setup();
    const res = await post({ ...body, weeks: 4 });
    expect(res.status).toBe(400);
    expect(((await res.json()) as any).error).toMatch(message);
    expect(await store.loadPlan()).toBeNull();
  });
});
