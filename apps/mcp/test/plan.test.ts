import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { LocalStore, loadConfig } from '@stride/core';
import { RaceGoal } from '@stride/schemas';
import { afterAll, describe, expect, it } from 'vitest';
import { buildServer } from '../src/server';
import type { McpState } from '../src/state';
import { toolPlan } from '../src/tools';

// PLAN-025: goalTimeSec / customDistanceM on generate_plan, scratch store.
const dirs: string[] = [];
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});

async function state(): Promise<McpState> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-mcp-plan-'));
  dirs.push(dir);
  return {
    config: loadConfig({ STRIDE_NOW: '2026-07-09T00:00:00Z' }),
    store: new LocalStore(dir),
    llm: null,
  };
}

describe('generate_plan goal time (PLAN-025)', () => {
  it('demo: an unrealistic goal gets a goalAssessment with suggestedGoalSec', async () => {
    const s = await state();
    const r = await toolPlan(s, { demo: true, weeks: 4, goalTimeSec: 2460 });
    expect(r.isError).toBeFalsy();
    const data = r.data as any;
    expect(data.goalAssessment).toMatchObject({
      rating: 'unrealistic',
      goalTimeSec: 2460,
      requiredVdot: 50.5,
      suggestedGoalSec: 2600,
    });
    expect(r.text).toContain('Goal time: unrealistic (suggested 43:20).');
    // Read-only.
    expect(await s.store.loadGoal()).toBeNull();
  });

  it('live: uses the stored goal time and custom distance when the args leave them out', async () => {
    const s = await state();
    const stored = RaceGoal.parse({
      distance: 'custom',
      name: 'Bridge run',
      customDistanceM: 15_000,
      goalTimeSec: 4500,
    });
    await s.store.saveGoal(stored);
    const r = await toolPlan(s, { demo: false, weeks: 4 });
    expect(r.isError).toBeFalsy();
    const data = r.data as any;
    expect(data.goalAssessment).toMatchObject({ estimate: true });
    expect(data.plan.goal).toMatchObject({ customDistanceM: 15_000, goalTimeSec: 4500 });
    // MCP is read-only: the stored goal is untouched.
    expect(await s.store.loadGoal()).toEqual(stored);
  });

  it('refuses a custom race without a distance', async () => {
    const r = await toolPlan(await state(), { demo: true, race: 'custom' });
    expect(r.isError).toBe(true);
    expect(r.text).toMatch(/custom race needs a distance/);
  });

  it('accepts the args over MCP and rejects bad ones', async () => {
    const server = buildServer(await state());
    const client = new Client({ name: 'test', version: '1.0.0' });
    const [clientT, serverT] = InMemoryTransport.createLinkedPair();
    await Promise.all([server.connect(serverT), client.connect(clientT)]);
    const { tools } = await client.listTools();
    const props = (tools.find((t) => t.name === 'generate_plan')?.inputSchema as any)?.properties;
    expect(props).toHaveProperty('goalTimeSec');
    expect(props).toHaveProperty('customDistanceM');

    const ok = await client.callTool({
      name: 'generate_plan',
      arguments: {
        demo: true,
        weeks: 4,
        race: 'custom',
        customDistanceM: 15_000,
        goalTimeSec: 4500,
      },
    });
    expect(ok.isError).toBeFalsy();
    expect((ok.content as any[])[0].text).toContain('"goalAssessment"');

    const bad = await client.callTool({
      name: 'generate_plan',
      arguments: { demo: true, goalTimeSec: -5 },
    });
    expect(bad.isError).toBe(true);
    await client.close();
  });
});
