import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { LocalStore } from '@stride/core';
import { RaceGoal } from '@stride/schemas';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { goalAssessmentLine, planCommand } from '../src/commands/plan';

// PLAN-025: goal time and custom distance on `stride plan`. Same isolation as
// commands.test.ts: a throwaway data dir and a pinned clock.
const tmpDirs: string[] = [];
let logSpy: ReturnType<typeof vi.spyOn>;
let errSpy: ReturnType<typeof vi.spyOn>;
let dir: string;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-plan-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
  );
  tmpDirs.push(dir);
  process.env.STRIDE_DATA_DIR = dir;
  process.env.STRIDE_NOW = '2026-07-09T00:00:00Z';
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

const output = () => logSpy.mock.calls.map((c: unknown[]) => String(c[0])).join('\n');
const errors = () => errSpy.mock.calls.map((c: unknown[]) => String(c[0])).join('\n');
const lastJson = () => JSON.parse(String(logSpy.mock.calls.at(-1)?.[0]));

describe('stride plan --goal-time / --distance-m (PLAN-025)', () => {
  it('demo --json: an unrealistic goal gets a goalAssessment with suggestedGoalSec', async () => {
    await planCommand({ demo: true, json: true, weeks: '4', goalTime: '41:00' });
    const out = lastJson();
    expect(out.plan.weeks).toHaveLength(4);
    expect(out.goalAssessment).toMatchObject({
      rating: 'unrealistic',
      goalTimeSec: 2460,
      predictedTimeSec: 2600,
      gapSec: 140,
      requiredVdot: 50.5,
      suggestedGoalSec: 2600,
    });
    expect(process.exitCode).toBeUndefined();
    // Demo is read-only.
    expect(await new LocalStore(dir).loadGoal()).toBeNull();
  });

  it('demo: the goal rating is printed as a warning line', async () => {
    await planCommand({ demo: true, weeks: '4', goalTime: '41:00' });
    expect(output()).toContain(
      'Goal 41:00: unrealistic (prediction 43:20, needs VDOT 50.5, now 47.3). Consider 43:20 instead.',
    );
  });

  it('demo --json is byte-identical across runs with STRIDE_NOW pinned', async () => {
    await planCommand({ demo: true, json: true, weeks: '4', goalTime: '41:00' });
    const a = String(logSpy.mock.calls.at(-1)?.[0]);
    await planCommand({ demo: true, json: true, weeks: '4', goalTime: '41:00' });
    expect(String(logSpy.mock.calls.at(-1)?.[0])).toBe(a);
  });

  it('without a goal time the assessment says why there is no rating', async () => {
    await planCommand({ demo: true, json: true, weeks: '4' });
    expect(lastJson().goalAssessment).toMatchObject({ rating: null, reason: expect.any(String) });
  });

  it('live: stores goalTimeSec/customDistanceM and keeps them on a re-run without the flags', async () => {
    await planCommand({
      json: true,
      weeks: '4',
      race: 'custom',
      distanceM: '15000',
      goalTime: '1:15:00',
    });
    expect(process.exitCode).toBeUndefined();
    const store = new LocalStore(dir);
    expect(await store.loadGoal()).toMatchObject({
      distance: 'custom',
      customDistanceM: 15_000,
      goalTimeSec: 4500,
    });
    // Regression (the drop bug): re-running without the flags keeps them.
    await planCommand({ json: true, weeks: '4' });
    expect(process.exitCode).toBeUndefined();
    expect(await store.loadGoal()).toMatchObject({
      distance: 'custom',
      customDistanceM: 15_000,
      goalTimeSec: 4500,
    });
    expect(lastJson().goalAssessment).toHaveProperty('estimate', true);
  });

  it('live: a stored 10k goal time is kept across a plain re-run', async () => {
    const store = new LocalStore(dir);
    await store.saveGoal(RaceGoal.parse({ distance: '10k', name: 'City 10k', goalTimeSec: 2460 }));
    await planCommand({ json: true, weeks: '4', date: '2026-09-01' });
    expect(await store.loadGoal()).toEqual({
      distance: '10k',
      name: 'City 10k',
      goalTimeSec: 2460,
      date: '2026-09-01',
    });
  });

  it.each([
    [{ race: 'custom' }, /needs --distance-m/],
    [{ race: '10k', distanceM: '15000' }, /--distance-m needs --race custom/],
    [{ race: 'custom', distanceM: 'far' }, /Invalid --distance-m/],
    [{ goalTime: 'fast' }, /Invalid --goal-time/],
    [{ goalTime: '0:00' }, /Invalid --goal-time/],
    [{ build: true, goalTime: '41:00' }, /--build plan has no race/],
    [{ race: '15k' }, /Unknown race/],
  ])('rejects bad input %o', async (opts, message) => {
    await planCommand({ ...opts, weeks: '4' });
    expect(process.exitCode).toBe(1);
    expect(errors()).toMatch(message);
    const store = new LocalStore(dir);
    expect(await store.loadGoal()).toBeNull();
    expect(await store.loadPlan()).toBeNull();
  });
});

describe('goalAssessmentLine', () => {
  it('is null when there is no rating', () => {
    expect(goalAssessmentLine({ estimate: true, rating: null, reason: 'x' })).toBeNull();
  });

  it('has no suggestion for a realistic goal', () => {
    expect(
      goalAssessmentLine({
        estimate: true,
        rating: 'realistic',
        goalTimeSec: 3600,
        predictedTimeSec: 2600,
        requiredVdot: 32.3,
        currentVdot: 47.3,
      }),
    ).toBe('Goal 1:00:00: realistic (prediction 43:20, needs VDOT 32.3, now 47.3).');
  });
});
