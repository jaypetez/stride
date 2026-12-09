import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { LocalStore } from '@stride/core';
import { AthleteProfile, RaceGoal } from '@stride/schemas';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { predictCommand } from '../src/commands/predict';

// Same isolation as commands.test.ts: a throwaway data dir and a pinned clock.
const tmpDirs: string[] = [];
let logSpy: ReturnType<typeof vi.spyOn>;
let dir: string;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-predict-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
  );
  tmpDirs.push(dir);
  process.env.STRIDE_DATA_DIR = dir;
  process.env.STRIDE_NOW = '2026-07-09T00:00:00Z';
  delete process.env.ANTHROPIC_API_KEY;
  logSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
});

afterEach(() => {
  process.exitCode = undefined;
  vi.restoreAllMocks();
});

afterAll(() => {
  for (const d of tmpDirs) fs.rmSync(d, { recursive: true, force: true });
});

const output = () => logSpy.mock.calls.map((c: unknown[]) => String(c[0])).join('\n');

describe('predictCommand (RACE-014)', () => {
  it('prints the demo predictions and goal rating as JSON', async () => {
    await predictCommand({ demo: true, json: true });
    const view = JSON.parse(String(logSpy.mock.calls.at(-1)?.[0]));
    expect(view.estimate).toBe(true);
    expect(view.source).toMatchObject({ kind: 'race', activityId: 'demo-race-half' });
    expect(view.predictions.map((p: { distance: string }) => p.distance)).toEqual([
      '5k',
      '10k',
      'half',
      'marathon',
    ]);
    expect(view.assessment).toMatchObject({ rating: 'stretch', goalTimeSec: 2520, gapSec: 69 });
  });

  it('prints a human table with both estimates and the goal rating', async () => {
    await predictCommand({ demo: true });
    const out = output();
    expect(out).toContain('Race predictions (estimates)');
    expect(out).toContain('43:20');
    expect(out).toContain('Riegel 42:59');
    // PLAN-005: the fused median and its 80% band.
    expect(out).toContain('80% 40:18-46:13');
    expect(out).toContain('stretch');
    expect(out).toContain('needs VDOT 49.1');
  });

  it('live with no data: an explicit reason instead of numbers', async () => {
    await predictCommand({ json: true });
    const view = JSON.parse(String(logSpy.mock.calls.at(-1)?.[0]));
    expect(view.predictions).toEqual([]);
    expect(view.reason).toMatch(/Not enough data/);
    expect(view.assessment.rating).toBeNull();

    await predictCommand({});
    expect(output()).toMatch(/Not enough data to predict race times/);
  });

  it('live with anchors and a goal time rates the goal', async () => {
    const store = new LocalStore(dir);
    await store.saveProfile(AthleteProfile.parse({ vdot: 50 }));
    await store.saveGoal(
      RaceGoal.parse({ distance: '10k', goalTimeSec: 2400, name: 'Spring 10k' }),
    );
    await predictCommand({});
    const out = output();
    expect(out).toContain('Profile anchor VDOT 50');
    expect(out).toMatch(/Goal Spring 10k in 40:00: .*stretch/);
  });
});
