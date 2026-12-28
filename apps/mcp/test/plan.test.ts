import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { addDays, LocalStore, loadConfig } from '@stride/core';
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
      suggestedGoalSec: 2589,
    });
    expect(r.text).toContain('Goal time: unrealistic (suggested 43:09).');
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

describe('generate_plan: the Daniels builder and availability (PLAN-026)', () => {
  it('demo: a Daniels plan with per-session VDOT', async () => {
    const r = await toolPlan(await state(), { demo: true, weeks: 8 });
    expect(r.isError).toBeFalsy();
    const plan = (r.data as any).plan;
    expect(plan.methodology).toBe('daniels');
    const runs = plan.weeks.flatMap((w: any) =>
      w.days.flatMap((d: any) => d.sessions).filter((s: any) => s.type !== 'rest'),
    );
    expect(runs.every((s: any) => s.vdot > 0)).toBe(true);
  });

  it('live: preferences shape the plan but are never saved (read-only)', async () => {
    const s = await state();
    const r = await toolPlan(s, {
      demo: false,
      weeks: 8,
      preferences: { runDaysPerWeek: 4, longRunDay: 6 },
    });
    expect(r.isError).toBeFalsy();
    const plan = (r.data as any).plan;
    expect(plan.goal.preferences).toMatchObject({ runDaysPerWeek: 4, longRunDay: 6 });
    // 6 is Saturday, whatever weekday the plan starts on (#1162).
    const saturday = plan.weeks[0].days.find((d: any) => new Date(d.date).getUTCDay() === 6);
    expect(saturday?.sessions[0]?.type).toBe('long');
    expect(await s.store.loadGoal()).toBeNull();
  });

  it('says why there are no longer long runs (#1219)', async () => {
    const r = await toolPlan(await state(), {
      demo: true,
      race: 'marathon',
      weeks: 18,
      preferences: { extraLongRuns: true },
    });
    expect(r.text).toContain('No longer long runs: ');
    expect((r.data as any).extraLongRuns).toMatchObject({ on: false });
  });

  it('live: a new plan keeps the wait for longer long runs of the saved one (#1219)', async () => {
    const s = await state();
    const args = {
      demo: false,
      race: 'marathon' as const,
      weeks: 18,
      preferences: { extraLongRuns: true },
    };
    const { plan } = (await toolPlan(s, args)).data as any;
    await s.store.savePlan({ ...plan, longRunsNotUntil: plan.endDate });
    const next = (await toolPlan(s, args)).data as any;
    expect(next.plan.longRunsNotUntil).toBe(plan.endDate);
  });

  it('live: a new plan has no longer long run beside one of the saved plan (#1219)', async () => {
    const s = await state();
    const args = {
      demo: false,
      race: 'marathon' as const,
      weeks: 18,
      preferences: { extraLongRuns: true },
    };
    const { plan } = (await toolPlan(s, args)).data as any;
    plan.weeks[3].extraLongRun = true;
    await s.store.savePlan(plan);
    const { date } = plan.weeks[3].days.find((d: any) => d.sessions[0]?.type === 'long');
    const next = (await toolPlan(s, { ...args, start: addDays(date, 1) })).data as any;
    expect(next.plan.longRunsNotUntil).toBe(addDays(date, 8));
  });

  it('live: a saved plan that cannot be read never blocks a new one, or a stop (#1219)', async () => {
    const s = await state();
    await writeFile(path.join(dirs.at(-1) as string, 'plan.json'), '{');
    const args = { demo: false, race: 'marathon' as const, weeks: 18 };
    const asks = { ...args, preferences: { extraLongRuns: true } };
    const stop = await toolPlan(s, { ...asks, note: 'chest pain on the hills' });
    expect(stop.data).toMatchObject({ halted: true });
    const asked = (await toolPlan(s, asks)).data as any;
    expect(asked.plan.longRunsNotUntil).toBe('2026-07-23');
    const normal = await toolPlan(s, args);
    expect(normal.isError).toBeFalsy();
    expect((normal.data as any).plan.longRunsNotUntil).toBeUndefined();
  });

  it('accepts preferences over MCP and rejects bad ones', async () => {
    const server = buildServer(await state());
    const client = new Client({ name: 'test', version: '1.0.0' });
    const [clientT, serverT] = InMemoryTransport.createLinkedPair();
    await Promise.all([server.connect(serverT), client.connect(clientT)]);
    const { tools } = await client.listTools();
    const props = (tools.find((t) => t.name === 'generate_plan')?.inputSchema as any)?.properties;
    expect(props).toHaveProperty('preferences');
    const ok = await client.callTool({
      name: 'generate_plan',
      arguments: { demo: true, weeks: 6, preferences: { runDaysPerWeek: 6 } },
    });
    expect(ok.isError).toBeFalsy();
    for (const preferences of [{ runDaysPerWeek: 2 }, { unavailableDays: [1, 2, 3, 4, 5] }]) {
      const bad = await client.callTool({
        name: 'generate_plan',
        arguments: { demo: true, preferences },
      });
      expect(bad.isError).toBe(true);
    }
    await client.close();
  });
});
