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
/** Report `text` as the web app does, once. */
const report = async (app: ReturnType<typeof buildApp>, text: string) =>
  (await (await app.request('/check-in', send('POST', { note: text }))).json()) as any;

describe('an illness told in a note', () => {
  it('still eases the next day, without a note, and no response names it', async () => {
    const { on, dir } = await setup();
    const { app, json: now } = on('2026-07-09');
    expect(await report(app, 'feverish since last night')).toMatchObject({
      saved: true,
      training: 'rest',
    });
    expect((await now('/next')).workout.type).toBe('rest');
    expect(await now('/check-in')).toEqual({
      training: 'rest',
      until: '2026-07-12',
      unreadable: false,
    });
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
    await report(app, 'I have a cold');
    expect(await kept()).toBe(true);
    const gone = await app.request('/check-in', send('DELETE'));
    expect(await gone.json()).toEqual({ deleted: true });
    expect(await kept()).toBe(false);

    expect(await report(app, 'chest pain on the hills')).toMatchObject({
      saved: true,
      training: 'stopped',
    });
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
    expect(await answered.json()).toMatchObject({ saved: true, training: null });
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

  it('a GET screens its note as before and keeps nothing, however often it is loaded', async () => {
    const { on, kept, store } = await setup();
    const { app, json } = on('2026-07-09');
    for (let i = 0; i < 2; i++) {
      const next = await json(`/next?${note('chest pain')}`);
      expect(next.workout.type).toBe('rest');
      expect(next.planToday.halted).toBe(true);
      expect((await json(`/analyze/last?${note('chest pain')}`)).flags.join(' ')).toMatch(/Stop/);
    }
    expect(await kept()).toBe(false);

    // An open tab does not renew a fever, or bring back a stop that was cleared.
    await report(app, 'feverish');
    const later = on('2026-07-11');
    await later.json(`/next?${note('feverish')}`);
    expect(await store.loadCheckIn()).toMatchObject({ answeredOn: '2026-07-09' });
    await report(app, 'chest pain');
    await app.request('/check-in/cleared', send('POST', { confirm: CLEARED_CONFIRM }));
    await later.json(`/next?${note('chest pain')}`);
    expect((await later.json('/check-in')).training).toBeNull();
  });

  it('a note without an illness saves nothing and ends nothing', async () => {
    const { on, kept } = await setup();
    const { app } = on('2026-07-09');
    expect(await report(app, 'legs feel fine')).toMatchObject({ saved: false, training: null });
    expect(await kept()).toBe(false);
    await report(app, 'feverish');
    expect(await report(app, 'legs feel fine')).toMatchObject({ saved: false, training: 'rest' });
    for (const body of [{}, { note: 'x', answer: 'none' }]) {
      expect((await app.request('/check-in', send('POST', body))).status).toBe(400);
    }
    // The CSRF guard: a page elsewhere can only send this without a preflight.
    const simple = { method: 'POST', body: '{"note":"chest pain"}' };
    expect((await app.request('/check-in', simple)).status).toBe(415);
  });
});
