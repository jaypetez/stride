import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { DEMO_PROFILE, demoActivity, demoHistory, demoReplanPlan, LocalStore } from '@stride/core';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { planReplanCommand, planUndoReplanCommand } from '../src/commands/plan-replan';

/** PLAN-031: `stride plan --replan [--reason]` and `stride plan --undo-replan`. */

const NOW = '2026-07-09T00:00:00Z';
const tmpDirs: string[] = [];
let dir: string;
let logSpy: ReturnType<typeof vi.spyOn>;
let errSpy: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-replan-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
  );
  tmpDirs.push(dir);
  process.env.STRIDE_DATA_DIR = dir;
  process.env.STRIDE_NOW = NOW;
  delete process.env.ANTHROPIC_API_KEY;
  logSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
  errSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
});

afterEach(() => {
  process.exitCode = undefined;
  vi.restoreAllMocks();
});

afterAll(() => {
  for (const d of tmpDirs) fs.rmSync(d, { recursive: true, force: true });
});

function lastJson(): any {
  const { calls } = logSpy.mock;
  for (let i = calls.length - 1; i >= 0; i--) {
    const first = calls[i][0];
    if (typeof first === 'string' && first.trim().startsWith('{')) return JSON.parse(first);
  }
  throw new Error('no JSON console.log output captured');
}

function output(): string {
  return logSpy.mock.calls.map((c: unknown[]) => c.map(String).join(' ')).join('\n');
}

function errors(): string {
  return errSpy.mock.calls.map((c: unknown[]) => c.map(String).join(' ')).join('\n');
}

describe('stride plan --replan', () => {
  it('a reason with a STOP symptom shows the stop and changes nothing (#1061)', async () => {
    const store = new LocalStore(dir);
    await store.savePlan(demoReplanPlan(NOW));
    await planReplanCommand({ reason: 'chest pain and fainting', json: true });
    expect(lastJson()).toMatchObject({ saved: false, error: 'safety-stop' });
    expect(errors()).toMatch(/STOP — .*Stop exercising.*The plan was not changed\./);
    expect(process.exitCode).toBe(1);
    // The stop is kept (#1279).
    expect(fs.readdirSync(dir).sort()).toEqual(['check-in.json', 'plan.json']);
    expect(await store.loadPlan()).toEqual(demoReplanPlan(NOW));
  });

  it('--demo --json is deterministic, valid and read-only', async () => {
    await planReplanCommand({ demo: true, json: true, reason: 'demo' });
    const a = lastJson();
    await planReplanCommand({ demo: true, json: true, reason: 'demo' });
    expect(lastJson()).toEqual(a);
    expect(a).toMatchObject({ saved: false, demo: true, validation: { valid: true } });
    expect(a.plan.revision).toBe(2);
    expect(a.plan.replanReason).toBe('demo');
    expect(a.replan.replannedFrom).toBe('2026-07-09');
    expect(fs.existsSync(dir)).toBe(false);
  });

  it('saves the re-plan, keeps the past, and undoes one level', async () => {
    const store = new LocalStore(dir);
    const plan = demoReplanPlan(NOW);
    await store.saveProfile(DEMO_PROFILE);
    await store.savePlan(plan);
    await store.saveActivities([...demoHistory(), demoActivity()]);

    await planReplanCommand({ json: true, reason: 'missed three days' });
    const out = lastJson();
    expect(out.saved).toBe(true);
    const saved = await store.loadPlan();
    expect(saved?.revision).toBe(2);
    expect(saved?.replanReason).toBe('missed three days');
    expect(saved?.weeks.slice(0, 3)).toEqual(plan.weeks.slice(0, 3));
    expect(fs.existsSync(path.join(dir, 'plan.prev.json'))).toBe(true);

    await planUndoReplanCommand({ json: true });
    expect(lastJson()).toMatchObject({ restored: true });
    expect(await store.loadPlan()).toEqual(plan);
    expect(fs.existsSync(path.join(dir, 'plan.prev.json'))).toBe(false);

    await planUndoReplanCommand({});
    expect(errors()).toContain('Nothing to undo');
    expect(process.exitCode).toBe(1);
  });

  it('prints the re-plan for humans', async () => {
    const store = new LocalStore(dir);
    await store.saveProfile(DEMO_PROFILE);
    await store.savePlan(demoReplanPlan(NOW));
    await store.saveActivities([...demoHistory(), demoActivity()]);
    await planReplanCommand({});
    expect(output()).toContain('Re-planned from 2026-07-09 (revision 2); saved.');
    expect(output()).toContain('--undo-replan');
  });

  it('a done long run keeps its name, however short it was (#1223)', async () => {
    const store = new LocalStore(dir);
    const plan = demoReplanPlan(NOW);
    const long = plan.weeks[1]?.days.flatMap((d) => d.sessions).find((s) => s.type === 'long');
    const day = plan.weeks[1]?.days.find((d) => d.sessions.some((s) => s === long));
    if (!long || !day) throw new Error('the demo plan has no long run in week 2');
    const { steps: _steps, ...rest } = long;
    const short = {
      ...rest,
      label: 'E' as const,
      title: 'Long run (21 min)',
      rationale: 'The long run builds endurance.',
      targetDistanceM: 3700,
      targetDurationSec: 1260,
    };
    day.sessions = [short];
    const date = new Date(Date.parse(plan.startDate) + (7 + day.day - 1) * 86_400_000)
      .toISOString()
      .slice(0, 10);
    const run = {
      ...demoActivity(),
      id: 'short-long-run',
      startDate: `${date}T08:00:00Z`,
      startDateLocal: `${date}T08:00:00`,
      distance: 3700,
      movingTime: 1260,
      elapsedTime: 1260,
    };
    const others = demoHistory().filter((a) => !(a.startDateLocal ?? a.startDate).startsWith(date));
    await store.saveProfile(DEMO_PROFILE);
    await store.savePlan(plan);
    await store.saveActivities([...others, run]);
    await planReplanCommand({});
    expect(output()).toContain('Long run (21 min)');
    expect(output()).not.toContain('Easy run (21 min)');
  });

  it('refuses without a saved plan, an over-long reason, and a demo undo', async () => {
    await planReplanCommand({});
    expect(errors()).toContain('No saved plan');
    process.exitCode = undefined;
    await planReplanCommand({ demo: true, reason: 'x'.repeat(501) });
    expect(errors()).toContain('at most 500');
    await planUndoReplanCommand({ demo: true });
    expect(errors()).toContain('nothing to undo');
  });
});
