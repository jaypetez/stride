import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { DEFAULT_REQUEST_TIMEOUT_MSEC } from '@modelcontextprotocol/sdk/shared/protocol.js';
import {
  activitySegmentEfforts,
  COACH_TOOLS,
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  LocalStore,
  loadConfig,
  toDailyLoads,
} from '@stride/core';
import { RaceGoal } from '@stride/schemas';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildServer } from '../src/server';
import type { McpState } from '../src/state';
import { factTool, MCP_LLM_BUDGET_MS, toolAnalyze, toolNext, toolPlan } from '../src/tools';

const NOW = '2026-07-09T00:00:00Z';
const dirs: string[] = [];

/** A temp-dir LocalStore fixture seeded with the demo athlete's data (live mode). */
async function liveState(seed = true): Promise<McpState> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-mcp-live-'));
  dirs.push(dir);
  const store = new LocalStore(dir);
  if (seed) {
    const activities = [...demoHistory(), demoActivity()];
    await store.saveProfile({ ...DEMO_PROFILE, name: 'Live Runner' });
    await store.saveActivities(activities);
    await store.saveDailyLoads(toDailyLoads(activities, DEMO_PROFILE));
    await store.saveGoal(
      RaceGoal.parse({ distance: 'half', name: 'City Half', date: '2026-10-04' }),
    );
  }
  return { config: loadConfig({ STRIDE_NOW: NOW }), store, llm: null };
}

/** A store whose every read fails, to prove errors surface (never crash the server). */
function brokenState(): McpState {
  const store = new LocalStore(path.join(os.tmpdir(), 'stride-mcp-broken-unused'));
  const boom = async () => {
    throw new Error('disk on fire');
  };
  Object.assign(store, {
    loadProfile: boom,
    loadActivities: boom,
    loadGoal: boom,
    loadDailyLoads: boom,
  });
  return { config: loadConfig({ STRIDE_NOW: NOW }), store, llm: null };
}

afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

describe('MCP tools in live mode (temp-dir LocalStore)', () => {
  let state: McpState;
  beforeAll(async () => {
    state = await liveState();
  });

  it('fact tools read the stored athlete, goal and daily loads', async () => {
    const load = await factTool(state, 'get_training_load', {});
    expect((load.data as any).fitness).not.toBeNull();
    const plan = await factTool(state, 'get_plan_context', {});
    expect((plan.data as any).goal.name).toBe('City Half');
    expect(plan.text).toContain('City Half');
    const recent = await factTool(state, 'get_recent_activities', { limit: 3 });
    expect(recent.data).toHaveLength(3);
    const zones = await factTool(state, 'get_pace_zones', {});
    expect((zones.data as any).hr).toHaveLength(5);
  });

  it('analyze_workout finds a stored activity by id and by "last"', async () => {
    const byId = await toolAnalyze(state, false, 'demo-hist-0');
    expect((byId.data as any).metrics.activityId).toBe('demo-hist-0');
    const last = await toolAnalyze(state, false, 'last');
    expect((last.data as any).metrics.activityId).toBe('demo-activity');
    const implicit = await toolAnalyze(state, false);
    expect((implicit.data as any).metrics.activityId).toBe('demo-activity');
  });

  it('analyze_workout reports an unknown activity id without throwing', async () => {
    const r = await toolAnalyze(state, false, 'does-not-exist');
    expect(r.text).toBe('Activity "does-not-exist" not found.');
    expect(r.data).toBeNull();
  });

  it('suggest_next_workout and generate_plan use the stored goal', async () => {
    const next = await toolNext(state, false);
    expect((next.data as any).disclaimer).toContain('informational');
    const plan = await toolPlan(state, { demo: false, weeks: 4, start: '2026-07-13' });
    expect(plan.text).toContain('City Half');
    expect((plan.data as any).plan.goal.distance).toBe('half');
    expect((plan.data as any).plan.goal.date).toBe('2026-10-04');
    expect((plan.data as any).validation.valid).toBe(true);
  });

  it('an empty live store falls back to defaults rather than failing', async () => {
    const empty = await liveState(false);
    const load = await factTool(empty, 'get_training_load', {});
    expect(load.text).toMatch(/No training-load data/);
    const missing = await toolAnalyze(empty, false, 'last');
    expect(missing.data).toBeNull();
    const plan = await toolPlan(empty, { demo: false });
    expect((plan.data as any).plan.weeks).toHaveLength(8);
    expect((plan.data as any).plan.startDate).toBe('2026-07-09');
  });
});

describe('MCP server over an in-memory transport', () => {
  async function connect(state: McpState): Promise<Client> {
    const server = buildServer(state);
    const [clientT, serverT] = InMemoryTransport.createLinkedPair();
    const client = new Client({ name: 'test', version: '0.0.0' });
    await Promise.all([server.connect(serverT), client.connect(clientT)]);
    return client;
  }

  it('lists the 6 fact tools, 3 action tools and get_personal_records in a stable order', async () => {
    const client = await connect(await liveState());
    const { tools } = await client.listTools();
    const names = tools.map((t) => t.name);
    for (const t of COACH_TOOLS) expect(names).toContain(t.name);
    expect(names).toEqual(
      expect.arrayContaining([
        'analyze_workout',
        'suggest_next_workout',
        'generate_plan',
        'get_personal_records',
        'get_race_predictions',
      ]),
    );
    expect(names).toHaveLength(13);
    // RACE-012: get_races is appended; the original eight keep their order.
    // PLAN-027: get_training_paces and get_plan_week are appended last.
    expect(names).toEqual([
      'get_training_load',
      'get_recent_activities',
      'get_pace_zones',
      'get_next_workout_inputs',
      'get_plan_context',
      'analyze_workout',
      'suggest_next_workout',
      'generate_plan',
      'get_races',
      'get_personal_records',
      'get_race_predictions',
      'get_training_paces',
      'get_plan_week',
    ]);
    await client.close();
  });

  it('get_personal_records reads the live ledger (empty, then with stored efforts)', async () => {
    const state = await liveState();
    const client = await connect(state);
    const empty = await client.callTool({ name: 'get_personal_records', arguments: {} });
    expect(empty.isError).toBeFalsy();
    expect((empty.content as any[])[0].text).toMatch(/^No personal records yet/);
    await state.store.upsertBestEfforts(activitySegmentEfforts(demoActivity()));
    const r = await client.callTool({ name: 'get_personal_records', arguments: {} });
    expect((r.content as any[])[0].text).toMatch(/^4 personal records: 400 m /);
    await client.close();
  });

  it('a successful live call is not an error', async () => {
    const client = await connect(await liveState());
    const r = await client.callTool({ name: 'get_plan_context', arguments: {} });
    expect(r.isError).toBeFalsy();
    expect((r.content as any[])[0].text).toContain('City Half');
    await client.close();
  });

  it('an unknown activity id is reported in content, not as a protocol failure', async () => {
    const client = await connect(await liveState());
    const r = await client.callTool({ name: 'analyze_workout', arguments: { id: 'nope' } });
    expect(r.isError).toBeFalsy();
    expect((r.content as any[])[0].text).toContain('Activity "nope" not found.');
    await client.close();
  });

  it('a tool that throws surfaces as isError: true with the message', async () => {
    const client = await connect(brokenState());
    for (const name of ['get_training_load', 'analyze_workout', 'suggest_next_workout']) {
      const r = await client.callTool({ name, arguments: {} });
      expect(r.isError, name).toBe(true);
      expect((r.content as any[])[0].text, name).toContain('disk on fire');
    }
    await client.close();
  });

  it('generate_plan runs live when demo is omitted and on demo data when asked', async () => {
    const client = await connect(await liveState());
    for (const args of [
      { race: '10k', weeks: 4 },
      { demo: true, weeks: 4 },
    ]) {
      const r = await client.callTool({ name: 'generate_plan', arguments: args });
      expect(r.isError, JSON.stringify(args)).toBeFalsy();
      expect((r.content as any[])[0].text, JSON.stringify(args)).toMatch(/4-week .*plan/);
    }
    await client.close();
  });

  it('invalid arguments and unknown tools surface as isError: true', async () => {
    const client = await connect(await liveState());
    const bad = await client.callTool({ name: 'generate_plan', arguments: { weeks: 99 } });
    expect(bad.isError).toBe(true);
    expect((bad.content as any[])[0].text).toMatch(/Input validation error/);
    const unknown = await client.callTool({ name: 'no_such_tool', arguments: {} });
    expect(unknown.isError).toBe(true);
    expect((unknown.content as any[])[0].text).toMatch(/not found/);
    await client.close();
  });
});

describe('Claude time budget', () => {
  it('ends before an MCP client drops the request, and reaches Claude calls', async () => {
    expect(MCP_LLM_BUDGET_MS).toBeLessThan(DEFAULT_REQUEST_TIMEOUT_MSEC);
    const signals: unknown[] = [];
    const llm = {
      complete: async (opts: { signal?: AbortSignal }) => {
        signals.push(opts.signal);
        throw new Error('cut off');
      },
      parse: async () => {
        throw new Error('unused');
      },
    } as unknown as NonNullable<McpState['llm']>;
    const state = await liveState();
    expect(await toolAnalyze({ ...state, llm }, true)).toEqual(await toolAnalyze(state, true));
    expect(signals).toEqual([expect.any(AbortSignal)]);
  });
});

/** #1279: the server keeps to an illness the CLI or the API was told of, and does not mention it. */
describe('a kept check-in', () => {
  const NAMES = /fever|\bill\b|illness|sick|\bcold\b|cardiac|systemic|above_neck|chest|clinician/i;

  it.each([
    ['systemic', '2026-07-08', 'No running for now.'],
    ['cardiac', '2026-06-01', 'Training is paused.'],
  ] as const)('%s: rests today, names nothing and writes nothing', async (symptom, day, why) => {
    const s = await liveState();
    const plan = (await toolPlan(s, { demo: false, race: '10k', weeks: 6 })).data as any;
    await s.store.savePlan(plan.plan);
    const kept = { symptom, answeredOn: day, since: day };
    await s.store.updateCheckIn(() => kept);
    const next = await toolNext(s, false);
    expect(next.data).toMatchObject({ type: 'rest', rationale: why });
    const ends = 'Run `stride check-in` on your computer to see how this ends.';
    expect(next.text).toContain(ends);
    const week = await factTool(s, 'get_plan_week', { demo: false });
    const made = await toolPlan(s, { demo: false, race: '10k', weeks: 6 });
    expect((made.data as any).halted).toBe(symptom === 'cardiac' ? true : undefined);
    expect(JSON.stringify([next, week.data, (made.data as any).plan])).not.toMatch(NAMES);
    expect(made.text).toContain(ends);
    expect((await toolNext(s, true)).text).not.toContain(ends);
    // A note given here is screened, not kept.
    await toolNext(s, false, 'chest pain');
    expect(await s.store.loadCheckIn()).toEqual(kept);
  });
});
