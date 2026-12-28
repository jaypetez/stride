import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { addDays, CLEARED_CONFIRM, LocalStore } from '@stride/core';
import { RaceGoal } from '@stride/schemas';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { checkInCommand } from '../src/commands/check-in';
import { goalAssessmentLine, parseWeekday, planCommand } from '../src/commands/plan';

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
      predictedTimeSec: 2589,
      gapSec: 129,
      requiredVdot: 50.5,
      suggestedGoalSec: 2589,
    });
    expect(process.exitCode).toBeUndefined();
    // Demo is read-only.
    expect(await new LocalStore(dir).loadGoal()).toBeNull();
  });

  it('demo: the goal rating is printed as a warning line', async () => {
    await planCommand({ demo: true, weeks: '4', goalTime: '41:00' });
    expect(output()).toContain(
      'Goal 41:00: unrealistic (prediction 43:09, needs VDOT 50.5, now 47.5). Consider 43:09 instead.',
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

describe('stride plan: the Daniels builder and availability (PLAN-026)', () => {
  it('demo --json: a Daniels plan with steps and per-session VDOT', async () => {
    await planCommand({ demo: true, json: true, weeks: '8' });
    const { plan, validation } = lastJson();
    expect(validation.valid).toBe(true);
    expect(plan.methodology).toBe('daniels');
    expect(plan.weeks[0].danielsPhase).toBe('I');
    const runs = plan.weeks.flatMap((w: any) =>
      w.days.flatMap((d: any) => d.sessions).filter((s: any) => s.type !== 'rest'),
    );
    expect(runs.every((s: any) => s.vdot > 0)).toBe(true);
    expect(runs.some((s: any) => s.libraryId && s.steps?.length > 0)).toBe(true);
  });

  it('--run-days / --long-run-day shape the week and are saved with the goal', async () => {
    await planCommand({ json: true, weeks: '8', runDays: '4', longRunDay: 'sat' });
    const { plan } = lastJson();
    expect(plan.goal.preferences).toMatchObject({ runDaysPerWeek: 4, longRunDay: 6 });
    for (const w of plan.weeks.slice(0, -1)) {
      const runDays = w.days.filter((d: any) => d.sessions.some((s: any) => s.type !== 'rest'));
      expect(runDays.length).toBeLessThanOrEqual(4);
      // Saturday, whatever weekday the plan starts on (#1162).
      const saturday = w.days.find((d: any) => new Date(d.date).getUTCDay() === 6);
      expect(saturday?.sessions[0]?.type).toBe('long');
    }
    const goal = await new LocalStore(dir).loadGoal();
    expect(goal?.preferences).toMatchObject({ runDaysPerWeek: 4, longRunDay: 6 });
  });

  it('--extra-long-runs: the reason when the training is not enough, and saved with the goal', async () => {
    const opts = { json: true, race: 'marathon', weeks: '18' };
    await planCommand(opts);
    const normal = lastJson().plan;
    await planCommand({ ...opts, extraLongRuns: true });
    const asked = lastJson();
    expect(asked.extraLongRuns).toMatchObject({ on: false, refusal: 'weekly_km' });
    expect(asked.plan.weeks).toEqual(normal.weeks);
    expect(asked.plan.goal.preferences?.extraLongRuns).toBeUndefined();
    const store = new LocalStore(dir);
    expect((await store.loadGoal())?.preferences?.extraLongRuns).toBe(true);
    // A new plan keeps the wait of the one it replaces.
    await store.savePlan({ ...asked.plan, longRunsNotUntil: asked.plan.endDate });
    await planCommand({ ...opts, extraLongRuns: true });
    expect(lastJson().plan.longRunsNotUntil).toBe(asked.plan.endDate);
    await planCommand({ race: 'marathon', weeks: '18' });
    expect(output()).toContain('No longer long runs: Longer long runs need at least 55 km a week.');
    await planCommand({ ...opts, extraLongRuns: false });
    expect(lastJson().extraLongRuns).toBeUndefined();
    expect((await store.loadGoal())?.preferences?.extraLongRuns).toBeUndefined();
  });

  it('a new plan has no longer long run beside one of the plan it replaces (#1219)', async () => {
    const opts = { json: true, race: 'marathon', weeks: '18', extraLongRuns: true };
    await planCommand(opts);
    const { plan } = lastJson();
    plan.weeks[3].extraLongRun = true;
    await new LocalStore(dir).savePlan(plan);
    const { date } = plan.weeks[3].days.find((d: any) => d.sessions[0]?.type === 'long');
    await planCommand({ ...opts, start: addDays(date, 1) });
    expect(lastJson().plan.longRunsNotUntil).toBe(addDays(date, 8));
  });

  it('a saved plan that cannot be read never blocks a new one, or a stop (#1219)', async () => {
    const opts = { json: true, race: 'marathon', weeks: '18' };
    const file = path.join(dir, 'plan.json');
    await planCommand({ ...opts, extraLongRuns: true });
    fs.writeFileSync(file, '{');
    await planCommand({ ...opts, extraLongRuns: true, note: 'chest pain on the hills' });
    expect(lastJson().halted).toBe(true);
    expect(fs.readFileSync(file, 'utf8')).toBe('{');
    // The stop is kept (#1279) until a clinician has cleared the runner.
    await checkInCommand('cleared', undefined, { confirm: CLEARED_CONFIRM });
    await planCommand({ ...opts, extraLongRuns: true });
    expect(lastJson().plan.longRunsNotUntil).toBe('2026-07-23');
    fs.writeFileSync(file, '{');
    await planCommand({ ...opts, extraLongRuns: false });
    expect(lastJson().plan.longRunsNotUntil).toBeUndefined();
    expect((await new LocalStore(dir).loadPlan())?.weeks).toHaveLength(18);
    expect(process.exitCode).toBeUndefined();
  });

  it.each([
    [{ runDays: '9' }, /--run-days/],
    [{ runDays: '2.5' }, /--run-days/],
    [{ longRunDay: 'someday' }, /--long-run-day/],
  ])('refuses %o before planning', async (flags, message) => {
    await planCommand({ demo: true, ...flags });
    expect(process.exitCode).toBe(1);
    expect(errors()).toMatch(message);
  });

  it('parseWeekday reads mon..sun, full names and 1-7', () => {
    expect(parseWeekday('mon')).toBe(1);
    expect(parseWeekday('Sunday')).toBe(7);
    expect(parseWeekday('6')).toBe(6);
    expect(parseWeekday('8')).toBeNull();
    expect(parseWeekday('mo')).toBeNull();
    expect(parseWeekday('monk')).toBeNull();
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

describe('stride plan --fit-workouts (PLAN-068)', () => {
  it('demo --week 1 (Phase I: easy and long runs without steps) writes no file', async () => {
    const out = path.join(dir, 'week1');
    await planCommand({ demo: true, json: true, week: '1', fitWorkouts: out });
    expect(lastJson().fitWorkouts).toEqual([]);
    expect(fs.readdirSync(out)).toEqual([]);
  });

  it('demo --week 4 writes one FIT file per session with steps and none for rest days', async () => {
    const out = path.join(dir, 'watch');
    await planCommand({ demo: true, json: true, week: '4', fitWorkouts: out });
    const { plan, fitWorkouts } = lastJson() as {
      plan: {
        weeks: Array<{
          weekNumber: number;
          days: Array<{ date: string; sessions: Array<{ type: string; steps?: unknown[] }> }>;
        }>;
      };
      fitWorkouts: string[];
    };
    const week4 = plan.weeks.find((w) => w.weekNumber === 4);
    const withSteps = (week4?.days ?? []).filter((d) =>
      d.sessions.some(
        (s) => s.type === 'race' || (s.type !== 'rest' && (s.steps?.length ?? 0) > 0),
      ),
    );
    const restDays = (week4?.days ?? []).filter((d) => d.sessions.every((s) => s.type === 'rest'));
    expect(withSteps.length).toBeGreaterThan(0);
    expect(restDays.length).toBeGreaterThan(0);
    const files = fs.readdirSync(out).sort();
    expect(files).toHaveLength(withSteps.length);
    expect(fitWorkouts.map((f) => path.basename(f)).sort()).toEqual(files);
    for (const f of files) {
      expect(f).toMatch(/^\d{4}-\d{2}-\d{2}-[a-z0-9-]+\.fit$/);
      const bytes = fs.readFileSync(path.join(out, f));
      expect(bytes.subarray(8, 12).toString('latin1')).toBe('.FIT');
    }
    const dates = new Set(files.map((f) => f.slice(0, 10)));
    for (const d of restDays) expect(dates.has(d.date)).toBe(false);
    // Demo is read-only: no plan saved.
    expect(await new LocalStore(dir).loadPlan()).toBeNull();
  });

  it('demo files are byte-identical across runs with STRIDE_NOW pinned, and the copy steps are printed', async () => {
    const a = path.join(dir, 'a');
    const b = path.join(dir, 'b');
    await planCommand({ demo: true, week: '7', fitWorkouts: a });
    await planCommand({ demo: true, week: '7', fitWorkouts: b });
    const files = fs.readdirSync(a).sort();
    expect(files.length).toBeGreaterThan(0);
    expect(fs.readdirSync(b).sort()).toEqual(files);
    for (const f of files) {
      expect(fs.readFileSync(path.join(b, f)).equals(fs.readFileSync(path.join(a, f)))).toBe(true);
    }
    expect(output()).toContain('Garmin workout file');
    expect(output()).toContain('GARMIN/NewFiles');
  });
});
