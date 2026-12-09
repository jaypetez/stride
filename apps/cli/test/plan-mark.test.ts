import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  demoProgressPlan,
  LocalStore,
} from '@stride/core';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { planMarkCommand, planProgressCommand } from '../src/commands/plan-progress';

/** PLAN-030: `stride plan progress` and `stride plan mark <date> done|skipped|unlink`. */

const NOW = '2026-07-09T00:00:00Z';
const tmpDirs: string[] = [];
let dir: string;
let logSpy: ReturnType<typeof vi.spyOn>;
let errSpy: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-progress-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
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

async function seed(): Promise<LocalStore> {
  const store = new LocalStore(dir);
  await store.saveProfile(DEMO_PROFILE);
  await store.savePlan(demoProgressPlan(NOW));
  await store.saveActivities([...demoHistory(), demoActivity()]);
  return store;
}

describe('stride plan progress', () => {
  it('--demo --json is deterministic and read-only', async () => {
    await planProgressCommand({ demo: true, json: true });
    const a = lastJson();
    await planProgressCommand({ demo: true, json: true });
    expect(lastJson()).toEqual(a);
    expect(a.demo).toBe(true);
    expect(a.summary).toMatchObject({ completed: 16, missed: 1, asOf: '2026-07-09' });
    expect(fs.existsSync(dir)).toBe(false);
  });

  it('prints the summary and matched sessions', async () => {
    await planProgressCommand({ demo: true });
    const text = output();
    expect(text).toMatch(/16 completed/);
    expect(text).toMatch(/2026-06-16\.0/);
    expect(text).toMatch(/demo-hist-21/);
  });

  it('live with no plan is an error', async () => {
    await planProgressCommand({});
    expect(errors()).toMatch(/No saved plan/);
    expect(process.exitCode).toBe(1);
  });
});

describe('stride plan mark', () => {
  it('--demo applies the override in memory only', async () => {
    await planMarkCommand('2026-07-07', 'done', { demo: true, json: true });
    const out = lastJson();
    expect(out.saved).toBe(false);
    expect(out.session).toMatchObject({ key: '2026-07-07.0', status: 'completed', source: 'user' });
    expect(fs.existsSync(dir)).toBe(false);
  });

  it('live: saves the override, which wins over the matcher on the next read', async () => {
    const store = await seed();
    await planMarkCommand('2026-06-16', 'skipped', {});
    expect(output()).toMatch(/2026-06-16\.0 marked skipped/);
    const stored = await store.loadPlanProgress();
    expect(stored?.overrides).toEqual([{ key: '2026-06-16.0', action: 'skipped', setAt: NOW }]);
    expect(stored?.entries[0]).toMatchObject({ key: '2026-06-16.0', status: 'skipped' });

    await planProgressCommand({ json: true });
    expect(lastJson().sessions[0]).toMatchObject({ status: 'skipped', source: 'user' });

    // unlink replaces the earlier override for the same session.
    await planMarkCommand('2026-06-16.0', 'unlink', { json: true });
    expect(lastJson().session).toMatchObject({ status: 'missed' });
    expect((await store.loadPlanProgress())?.overrides).toHaveLength(1);
  });

  it('--index picks the session of the day', async () => {
    await seed();
    await planMarkCommand('2026-06-16', 'done', { index: '0', json: true });
    expect(lastJson().session.key).toBe('2026-06-16.0');
    await planMarkCommand('2026-06-16', 'done', { index: '3' });
    expect(errors()).toMatch(/No planned session on 2026-06-16 at index 3/);
  });

  it('rejects bad input', async () => {
    await seed();
    await planMarkCommand(undefined, 'done', {});
    expect(errors()).toMatch(/Usage: stride plan mark/);
    await planMarkCommand('2026-06-16', 'maybe', {});
    await planMarkCommand('yesterday', 'done', {});
    expect(errors()).toMatch(/Invalid date "yesterday"/);
    await planMarkCommand('2026-06-16', 'done', { index: 'x' });
    expect(errors()).toMatch(/Invalid --index/);
    await planMarkCommand('2026-06-15', 'done', {});
    expect(errors()).toMatch(/No planned session on 2026-06-15/);
    expect(process.exitCode).toBe(1);
  });

  it('live with no plan is an error', async () => {
    await planMarkCommand('2026-06-16', 'done', {});
    expect(errors()).toMatch(/No saved plan/);
  });
});
