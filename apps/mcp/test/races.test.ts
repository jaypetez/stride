import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import {
  COACH_TOOLS,
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  detectRaceResults,
  LocalStore,
  loadConfig,
  runCoachTool,
} from '@stride/core';
import { afterAll, describe, expect, it } from 'vitest';
import { buildServer } from '../src/server';
import type { McpState } from '../src/state';
import { buildProvider, factTool } from '../src/tools';

/** RACE-012: the read-only `get_races` MCP tool (shared with the coach toolset). */

const NOW = '2026-07-09T00:00:00Z';
const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function makeState(): Promise<McpState> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-mcp-races-'));
  dirs.push(dir);
  return { config: loadConfig({ STRIDE_NOW: NOW }), store: new LocalStore(dir), llm: null };
}

describe('get_races (demo)', () => {
  it('lists the planted demo races as derived facts only', async () => {
    const r = await factTool(await makeState(), 'get_races', { demo: true });
    const data = r.data as any;
    expect(r.text).toMatch(/^2 race\(s\); best race VDOT 48\.4\./);
    expect(data.races.map((x: any) => x.activityId)).toEqual([
      'demo-race-half',
      'demo-race-parkrun',
    ]);
    expect(data.races[0]).toMatchObject({
      date: '2026-06-28',
      distanceLabel: 'half marathon',
      distanceKm: 21.098,
      decidedBy: 'scorer',
    });
    expect(data.candidateCount).toBeGreaterThan(0);
    // Compute-in-code: no activity name or free text reaches the coach.
    for (const race of data.races) {
      expect(Object.keys(race).sort()).toEqual([
        'activityId',
        'date',
        'decidedBy',
        'distanceKm',
        'distanceLabel',
        'movingTimeSec',
        'score',
        'vdot',
      ]);
    }
  });

  it('is byte-identical to the shared core tool', async () => {
    const state = await makeState();
    const core = await runCoachTool(await buildProvider(state, true), 'get_races');
    expect((await factTool(state, 'get_races', { demo: true })).data).toEqual(core.data);
  });

  it('is appended after the original five in the coach toolset (stable order)', () => {
    expect(COACH_TOOLS.map((t) => t.name)[5]).toBe('get_races');
  });
});

describe('get_races (live store)', () => {
  it('is empty before any sync', async () => {
    const r = await factTool(await makeState(), 'get_races', {});
    expect(r.data).toEqual({ races: [], candidateCount: 0 });
    expect(r.text).toMatch(/No races detected/);
  });

  it('reads stored results with user overrides applied', async () => {
    const state = await makeState();
    await state.store.saveRaceResults(
      detectRaceResults([...demoHistory(), demoActivity()], { profile: DEMO_PROFILE }, NOW),
    );
    await state.store.setRaceOverride('demo-race-half', 'rejected', NOW);
    await state.store.setRaceOverride('demo-hist-41', 'confirmed', NOW);
    const data = (await factTool(state, 'get_races', {})).data as any;
    expect(data.races.map((x: any) => [x.activityId, x.decidedBy])).toEqual([
      ['demo-hist-41', 'user'],
      ['demo-race-parkrun', 'scorer'],
    ]);
  });

  it('never writes to the store', async () => {
    const state = await makeState();
    await factTool(state, 'get_races', { demo: true });
    expect(await state.store.loadRaceResults()).toEqual([]);
    expect(await state.store.loadRaceOverrides()).toEqual([]);
  });
});

describe('get_races over the MCP protocol', () => {
  it('is registered after the original eight tools and callable with demo', async () => {
    const server = buildServer(await makeState());
    const [clientT, serverT] = InMemoryTransport.createLinkedPair();
    const client = new Client({ name: 'test', version: '0.0.0' });
    await Promise.all([server.connect(serverT), client.connect(clientT)]);
    const { tools } = await client.listTools();
    expect(tools.map((t) => t.name)[8]).toBe('get_races');
    expect(tools.map((t) => t.name)[10]).toBe('get_race_predictions');
    expect(tools).toHaveLength(13);
    const r = await client.callTool({ name: 'get_races', arguments: { demo: true } });
    expect(r.isError).toBeFalsy();
    expect((r.content as any[])[0].text).toContain('demo-race-parkrun');
    await client.close();
  });
});
