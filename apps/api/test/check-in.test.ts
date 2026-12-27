import { mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  CLEARED_CONFIRM,
  DEMO_PROFILE,
  demoActivity,
  demoGoal,
  demoHistory,
  demoReplanPlan,
  LocalStore,
  loadConfig,
} from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app';

/** #1279: the API keeps an illness told in a note, on this machine, and says it nowhere. */

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

const NAMES = /fever|\bill\b|illness|sick|\bcold\b|cardiac|systemic|above_neck|chest/i;
const send = (method: string, body: unknown = {}, headers = {}) => ({
  method,
  headers: { 'content-type': 'application/json', ...headers },
  body: JSON.stringify(body),
});

async function setup() {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-check-in-'));
  dirs.push(dir);
  const store = new LocalStore(dir);
  await store.saveProfile(DEMO_PROFILE);
  await store.saveActivities([...demoHistory(), demoActivity()]);
  await store.saveGoal(demoGoal('2026-07-09T00:00:00Z'));
  await store.savePlan(demoReplanPlan('2026-07-09T00:00:00Z'));
  /** The API on another day, with the same store. */
  const on = (day: string) => {
    const config = loadConfig({ STRIDE_NOW: `${day}T08:00:00Z` });
    const app = buildApp({ config, store, llm: null });
    const get = async (url: string, headers = {}) => app.request(url, { headers });
    const json = async (url: string, headers = {}) =>
      (await (await get(url, headers)).json()) as any;
    return { app, get, json };
  };
  const kept = async () => (await readdir(dir)).includes('check-in.json');
  return { dir, store, on, kept };
}
const note = (text: string) => `note=${encodeURIComponent(text)}`;

describe('an illness told in a note', () => {
  it('still eases the next day, without a note, and no response names it', async () => {
    const { on, dir } = await setup();
    const first = await on('2026-07-09').json(`/next?${note('feverish since last night')}`);
    expect(first.workout.type).toBe('rest');
    const raw = JSON.parse(await readFile(path.join(dir, 'check-in.json'), 'utf8'));
    expect(raw).toEqual({ symptom: 'systemic', answeredOn: '2026-07-09', since: '2026-07-09' });

    const { json, get } = on('2026-07-10');
    const next = await json('/next');
    expect(next.workout).toMatchObject({ type: 'rest', rationale: 'No running for now.' });
    expect(next.planToday.today.every((s: any) => s.type === 'rest')).toBe(true);
    const plan = await json('/plan');
    const progress = await json('/plan/progress');
    const said = JSON.stringify([next, plan, progress]).replaceAll('"illness":"none"', '');
    expect(said).not.toMatch(NAMES);
    expect(await (await get('/plan.ics')).text()).not.toMatch(NAMES);
    expect((await on('2026-07-13').json('/next')).workout.rationale).not.toMatch(/for now/);
  });

  it('is deleted on request, and a stop is not', async () => {
    const { on, kept } = await setup();
    const { app, get, json } = on('2026-07-09');
    await get(`/next?${note('I have a cold')}`);
    expect(await kept()).toBe(true);
    const gone = await app.request('/check-in', send('DELETE'));
    expect(await gone.json()).toEqual({ deleted: true });
    expect(await kept()).toBe(false);

    await get(`/analyze/last?${note('chest pain on the hills')}`);
    const refused = await app.request('/check-in', send('DELETE'));
    expect(refused.status).toBe(409);
    const next = await on('2026-08-20').json(`/next?${note('all good')}`);
    expect(next.workout).toMatchObject({ type: 'rest', rationale: 'Training is paused.' });
    expect(next.flags.join(' ')).toMatch(/when you confirm that a clinician has cleared you/);
    expect(next.planToday.halted).toBe(true);
    for (const url of ['/plan.ics', '/plan/workouts/2026-07-14.fit']) {
      expect((await get(url)).status).toBe(409);
    }
    expect((await app.request('/plan/replan', send('POST'))).status).toBe(409);
    const plan = (await (await app.request('/plan', send('POST', { race: '10k' }))).json()) as any;
    expect(plan).toMatchObject({ halted: true, saved: false });

    // Only the words of the apps' button end it.
    for (const body of [{}, { confirm: 'yes' }]) {
      const res = await app.request('/check-in/cleared', send('POST', body));
      expect(res.status).toBe(400);
      expect(((await res.json()) as any).error).toMatch(/Has a clinician cleared you\?/);
    }
    expect(await kept()).toBe(true);
    const cleared = await app.request(
      '/check-in/cleared',
      send('POST', { confirm: CLEARED_CONFIRM }),
    );
    expect(await cleared.json()).toEqual({ cleared: true });
    expect((await json('/next')).workout.rationale).not.toBe('Training is paused.');
  });

  it('a file that cannot be read stops training until the check-in is answered', async () => {
    const { dir, on } = await setup();
    const { app, json } = on('2026-07-09');
    await writeFile(path.join(dir, 'check-in.json'), '{"symptom":"sys');
    const next = await json('/next');
    expect(next.workout.type).toBe('rest');
    expect(next.planToday.reasons.join(' ')).toMatch(/could not read your last health check-in/);
    expect((await app.request('/check-in', send('DELETE'))).status).toBe(409);
    const confirm = send('POST', { confirm: CLEARED_CONFIRM });
    expect((await app.request('/check-in/cleared', confirm)).status).toBe(409);
    const answered = await app.request('/check-in', send('POST', { answer: 'none' }));
    expect(await answered.json()).toEqual({ saved: true, training: null });
    expect((await json('/next')).planToday.halted).toBe(false);
  });

  it('demo reads and writes nothing', async () => {
    const { on, dir, store } = await setup();
    const { app, get, json } = on('2026-07-09');
    const before = await json('/next?demo=true');
    await store.updateCheckIn(() => ({
      symptom: 'cardiac',
      answeredOn: '2026-07-09',
      since: '2026-07-09',
    }));
    const file = await readFile(path.join(dir, 'check-in.json'), 'utf8');
    expect(await json('/next?demo=true')).toEqual(before);
    await get(`/next?demo=true&${note('I have a cold')}`);
    await get(`/analyze/demo?${note('I have a cold')}`);
    await app.request('/plan', send('POST', { demo: true, note: 'chest pain' }));
    await app.request('/plan/replan', send('POST', { demo: true, reason: 'chest pain' }));
    await app.request('/check-in', send('POST', { demo: true, answer: 'none' }));
    await app.request('/check-in?demo=true', send('DELETE'));
    await app.request('/check-in/cleared', send('POST', { demo: true, confirm: CLEARED_CONFIRM }));
    expect(await readFile(path.join(dir, 'check-in.json'), 'utf8')).toBe(file);
  });

  it('a request another site makes the browser send is screened and not kept', async () => {
    const { on, kept } = await setup();
    const { json } = on('2026-07-09');
    const url = `/next?${note('chest pain')}`;
    const foreign = await json(url, { 'sec-fetch-site': 'cross-site' });
    expect(foreign.workout.type).toBe('rest');
    expect(await kept()).toBe(false);
    await json(url, { 'sec-fetch-site': 'same-origin' });
    expect(await kept()).toBe(true);
  });
});
