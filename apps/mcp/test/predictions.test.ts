import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { LocalStore, loadConfig } from '@stride/core';
import { AthleteProfile, RaceGoal } from '@stride/schemas';
import { afterAll, describe, expect, it } from 'vitest';
import { toolRacePredictions } from '../src/predictions';
import { buildServer } from '../src/server';
import type { McpState } from '../src/state';

const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function state(): Promise<McpState> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-mcp-predict-'));
  dirs.push(dir);
  return {
    config: loadConfig({ STRIDE_NOW: '2026-07-09T00:00:00Z' }),
    store: new LocalStore(dir),
    llm: null,
  };
}

describe('get_race_predictions (RACE-014)', () => {
  it('demo: estimates from the demo half and a stretch goal', async () => {
    const r = await toolRacePredictions(await state(), true);
    const data = r.data as any;
    expect(data.estimate).toBe(true);
    expect(data.source.activityId).toBe('demo-race-half');
    expect(data.predictions).toHaveLength(4);
    expect(data.assessment.rating).toBe('stretch');
    expect(r.text).toContain('10k 43:09 (80% 40:18-46:13)');
    expect(r.text).toContain('stretch (needs VDOT 49.1, now 47.5)');
  });

  it('live, empty store: the reason instead of numbers', async () => {
    const r = await toolRacePredictions(await state(), false);
    expect(r.text).toMatch(/Not enough data/);
    expect((r.data as any).predictions).toEqual([]);
  });

  it('live with anchors but no goal time: predictions, goal not rated', async () => {
    const s = await state();
    await s.store.saveProfile(AthleteProfile.parse({ vdot: 45 }));
    await s.store.saveGoal(RaceGoal.parse({ distance: 'half' }));
    const r = await toolRacePredictions(s, false);
    expect((r.data as any).source.kind).toBe('anchor');
    expect(r.text).toContain('Goal: The goal race has no goal time to rate.');
  });

  it('is registered on the server and callable over MCP', async () => {
    const server = buildServer(await state());
    const client = new Client({ name: 'test', version: '1.0.0' });
    const [clientT, serverT] = InMemoryTransport.createLinkedPair();
    await Promise.all([server.connect(serverT), client.connect(clientT)]);
    const { tools } = await client.listTools();
    // RACE-014 position; PLAN-027 appends two tools after it.
    expect(tools[10]?.name).toBe('get_race_predictions');
    const r = await client.callTool({ name: 'get_race_predictions', arguments: { demo: true } });
    expect(r.isError).toBeFalsy();
    expect((r.content as any[])[0].text).toContain('"estimate": true');
    // No `demo` argument: live mode (empty store) answers with the reason.
    const live = await client.callTool({ name: 'get_race_predictions', arguments: {} });
    expect((live.content as any[])[0].text).toMatch(/^Not enough data/);
    await client.close();
  });
});
