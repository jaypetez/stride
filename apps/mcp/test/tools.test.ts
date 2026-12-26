import os from 'node:os';
import path from 'node:path';
import {
  COACH_TOOLS,
  demoPersonalRecords,
  LocalStore,
  loadConfig,
  runCoachTool,
} from '@stride/core';
import { describe, expect, it } from 'vitest';
import type { McpState } from '../src/state';
import {
  buildProvider,
  factTool,
  toolAnalyze,
  toolNext,
  toolPersonalRecords,
  toolPlan,
} from '../src/tools';

function makeState(): McpState {
  const dir = path.join(os.tmpdir(), `stride-mcp-test-${process.pid}-${Date.now()}`);
  // Pin the clock so the demo provider is byte-reproducible across calls.
  return {
    config: loadConfig({ STRIDE_NOW: '2026-07-09T00:00:00Z' }),
    store: new LocalStore(dir),
    llm: null,
  };
}

describe('MCP fact tools (demo, via the shared core toolset)', () => {
  const state = makeState();

  it('get_training_load returns fitness metrics', async () => {
    const r = await factTool(state, 'get_training_load', { demo: true });
    expect(r.text).toContain('CTL');
    expect((r.data as any).fitness).not.toBeNull();
  });

  it('get_recent_activities returns summaries', async () => {
    const r = await factTool(state, 'get_recent_activities', { demo: true, limit: 5 });
    expect((r.data as any[]).length).toBeGreaterThan(0);
  });

  it('get_pace_zones returns HR + pace zones', async () => {
    const r = await factTool(state, 'get_pace_zones', { demo: true });
    expect((r.data as any).hr.length).toBe(5);
    expect((r.data as any).pace.length).toBe(5);
  });

  it('get_next_workout_inputs exposes the decision inputs', async () => {
    const r = await factTool(state, 'get_next_workout_inputs', { demo: true });
    expect((r.data as any).tsb).not.toBeUndefined();
    // RACE-023: computed readiness (score + reasons) only, never the raw series.
    expect(Object.keys((r.data as any).readiness).sort()).toEqual([
      'insufficientData',
      'level',
      'reasons',
      'score',
    ]);
  });

  it('get_plan_context exposes the plan-building context', async () => {
    const r = await factTool(state, 'get_plan_context', { demo: true });
    expect((r.data as any).experienceLevel).toBeDefined();
  });

  it('get_training_paces returns the resolved VDOT, provenance and Daniels paces (PLAN-027)', async () => {
    const r = await factTool(state, 'get_training_paces', { demo: true });
    const data = r.data as any;
    expect(data.vdot).toBeGreaterThan(0);
    expect(data.provenance.vdot).toBe(data.vdot);
    expect(Object.keys(data.danielsPaces)).toEqual(
      expect.arrayContaining(['easy', 'marathon', 'threshold', 'interval', 'repetition']),
    );
    expect(r.text).toMatch(/Paces: E .*, M .*, T .*, I .*, R /);
  });

  it('get_plan_week returns a week of the demo Daniels plan with steps and caps (PLAN-027)', async () => {
    const now = await factTool(state, 'get_plan_week', { demo: true });
    expect((now.data as any).weekNumber).toBe(1);
    const r = await factTool(state, 'get_plan_week', { demo: true, week: 4 });
    const data = r.data as any;
    expect(data.methodology).toBe('daniels');
    expect(data.danielsPhase).toBe('II');
    expect(data.caps.weekNumber).toBe(4);
    const q = data.days.flatMap((d: any) => d.sessions).filter((s: any) => s.libraryId);
    expect(q.length).toBeGreaterThan(0);
    expect(q.every((s: any) => s.steps && s.stepsText.length > 0)).toBe(true);
  });

  it('the PLAN-027 tools are byte-identical across two runs with the clock pinned', async () => {
    for (const name of ['get_training_paces', 'get_plan_week']) {
      const a = await factTool(makeState(), name, { demo: true });
      const b = await factTool(makeState(), name, { demo: true });
      expect(JSON.stringify(a)).toBe(JSON.stringify(b));
    }
  });

  it('get_plan_week reports no saved plan on an empty live store', async () => {
    const r = await factTool(makeState(), 'get_plan_week', {});
    expect(r.data).toBeNull();
    expect(r.text).toMatch(/No saved plan/);
  });

  it('MCP fact tools return the same values as the core toolset', async () => {
    const provider = await buildProvider(state, true);
    for (const tool of COACH_TOOLS) {
      const core = await runCoachTool(provider, tool.name);
      const mcp = await factTool(state, tool.name, { demo: true });
      expect(mcp.data).toEqual(core.data);
    }
  });
});

describe('MCP action tools (demo) carry the disclaimer', () => {
  const state = makeState();

  it('analyze_workout returns metrics + analysis + disclaimer', async () => {
    const r = await toolAnalyze(state, true);
    expect((r.data as any).metrics.tss).toBeGreaterThan(0);
    expect((r.data as any).analysis.disclaimer).toContain('informational');
    expect((r.data as any).disclaimer).toContain('informational');
  });

  it('suggest_next_workout returns a workout with a disclaimer', async () => {
    const r = await toolNext(state, true);
    expect((r.data as any).type).toBeDefined();
    expect((r.data as any).disclaimer).toContain('informational');
  });

  it('generate_plan returns a valid 6-week plan with a disclaimer', async () => {
    const r = await toolPlan(state, { demo: true, race: '10k', weeks: 6 });
    expect((r.data as any).plan.weeks).toHaveLength(6);
    expect((r.data as any).validation.valid).toBe(true);
    expect((r.data as any).disclaimer).toContain('informational');
  });
});

describe('MCP action tools put the safety flags first (#1051)', () => {
  const state = makeState();
  const STOP = /^Symptoms you described .* Stop exercising and seek advice from a medical/;
  const WARNING = /^You mentioned pain, injury, or illness/;

  it('a STOP leads every summary line', async () => {
    const note = 'chest pain on the hills';
    const analysis = await toolAnalyze(state, true, undefined, note);
    expect(analysis.text).toMatch(STOP);
    const next = await toolNext(state, true, note);
    expect(next.text).toMatch(/Stop exercising and seek advice/);
    expect(next.text.match(/Stop exercising/g)).toHaveLength(1);
    for (const kind of ['race', 'build'] as const) {
      const plan = await toolPlan(state, { demo: true, kind, note });
      expect(plan.text, kind).toMatch(STOP);
      expect(plan.text, kind).toContain('No training plan was made');
      expect(plan.text, kind).not.toContain('valid');
    }
  });

  it('a warning leads, followed by the usual summary', async () => {
    const note = 'sharp knee pain';
    const analysis = await toolAnalyze(state, true, undefined, note);
    expect(analysis.text).toMatch(WARNING);
    expect(analysis.text).toContain('Demo Rolling-Hills Run');
    expect((await toolNext(state, true, note)).text).toMatch(WARNING);
    const plan = await toolPlan(state, { demo: true, race: '10k', weeks: 6, note });
    expect(plan.text).toMatch(WARNING);
    expect(plan.text).toContain('6-week 10k plan (valid)');
  });

  it('#1194: an illness note rests or eases the suggested run', async () => {
    expect((await toolNext(state, true, 'feverish since last night')).data).toMatchObject({
      type: 'rest',
    });
    const cold = await toolNext(state, true, 'I have a cold');
    expect(cold.data).toMatchObject({ type: 'easy' });
    expect(cold.text).toContain('Head cold: easy only, at most 45 min.');
  });

  it('an empty store says there is nothing to analyze', async () => {
    const r = await toolAnalyze(makeState(), false);
    expect(r.text).toMatch(/^No activities yet/);
  });
});

describe('MCP get_recent_activities limit (#1052)', () => {
  it('returns up to 50 activities when asked, and 10 by default', async () => {
    const state = makeState();
    const all = await factTool(state, 'get_recent_activities', { demo: true, limit: 50 });
    const items = all.data as Array<{ date: string }>;
    expect(items.length).toBeGreaterThan(10);
    expect(items.map((a) => a.date)).toEqual(
      items
        .map((a) => a.date)
        .sort()
        .reverse(),
    );
    const some = await factTool(state, 'get_recent_activities', { demo: true });
    expect(some.data).toEqual(items.slice(0, 10));
  });
});

describe('MCP generate_plan kind build (MVP-026)', () => {
  it('returns a seeded no-race fitness block', async () => {
    const r = await toolPlan(makeState(), { demo: true, kind: 'build', weeks: 8 });
    const { plan, validation, seed } = r.data as any;
    expect(validation.valid).toBe(true);
    expect(plan.kind).toBe('build');
    expect(plan.weeks).toHaveLength(8);
    expect(seed).toBeDefined();
    expect(r.text).toMatch(/^8-week fitness build \(valid; Based on your last 4 weeks/);
    expect(plan.weeks.map((w: any) => w.phase)).not.toContain('taper');
  });

  it('clamps a build plan to 16 weeks', async () => {
    const r = await toolPlan(makeState(), { demo: true, kind: 'build', weeks: 40 });
    expect((r.data as any).plan.weeks).toHaveLength(16);
  });
});

describe('MCP demo anchoring and plan rejection (AUD-003/AUD-008)', () => {
  it('demo facts use the demo goal and today, not the wall clock', async () => {
    const unpinned: McpState = {
      config: loadConfig({}),
      store: new LocalStore(path.join(os.tmpdir(), `stride-mcp-demo-${process.pid}-${Date.now()}`)),
      llm: null,
    };
    const ctx = await (await buildProvider(unpinned, true)).getContext();
    expect(ctx.goal?.date).toBe('2026-09-06');
    expect(ctx.daysToRace).toBe(59);
    expect(ctx.planPhase).toBe('build');
    expect(ctx.generatedAt).toBe('2026-07-09T00:00:00Z');
  });

  it('generate_plan aligns to a race date and reports the real week count', async () => {
    const r = await toolPlan(makeState(), { demo: true, weeks: 6, date: '2026-08-30' });
    const { plan, validation } = r.data as any;
    expect(validation.valid).toBe(true);
    expect(plan.endDate).toBe('2026-08-30');
    expect(r.text).toMatch(/^6-week/);
    expect(r.isError).toBeUndefined();
  });
});

describe('MCP get_personal_records (RACE-013)', () => {
  it('demo returns the deterministic PR table with a one-line summary', async () => {
    const r = await toolPersonalRecords(makeState(), true);
    expect(r.text).toMatch(
      /^5 personal records: 400 m .*5k 20:35, Half marathon 1:36:05\. New: 400 m, 1 km, 1 mile\.$/,
    );
    expect(r.data).toEqual(demoPersonalRecords('2026-07-09T00:00:00Z'));
  });
});
