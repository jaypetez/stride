import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  detectRaceResults,
  LocalStore,
} from '@stride/core';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { racesListCommand, racesOverrideCommand } from '../src/commands/races';

/** RACE-012: `stride races [--demo] [--all] [--json]` and `races confirm|reject <id>`. */

const NOW = '2026-07-09T00:00:00Z';
const tmpDirs: string[] = [];
let dir: string;
let logSpy: ReturnType<typeof vi.spyOn>;
let errSpy: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-races-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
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

async function seed(): Promise<LocalStore> {
  const store = new LocalStore(dir);
  await store.saveRaceResults(
    detectRaceResults([...demoHistory(), demoActivity()], { profile: DEMO_PROFILE }, NOW),
  );
  return store;
}

describe('stride races (list)', () => {
  it('--demo --json lists the planted races with score and reasons', async () => {
    await racesListCommand({ demo: true, json: true });
    const out = lastJson();
    expect(out.demo).toBe(true);
    expect(out.races.map((r: any) => r.name)).toEqual(['City Half Marathon', 'Saturday parkrun']);
    for (const r of out.races) {
      expect(r.score).toBeGreaterThanOrEqual(0.5);
      expect(r.reasons.length).toBeGreaterThan(0);
    }
    expect(out.candidates.length).toBeGreaterThan(0);
  });

  it('--demo prints races with reasons and hints at candidates', async () => {
    await racesListCommand({ demo: true });
    const text = output();
    expect(text).toContain('Races (2)');
    expect(text).toContain('Saturday parkrun');
    expect(text).toContain('half marathon');
    expect(text).toContain('VDOT 48.4');
    expect(text).toMatch(/Name suggests a race \(parkrun\)/);
    expect(text).toMatch(/possible race\(s\) not shown/);
    // Demo races are not Strava activities, so there is no Strava link.
    expect(text).not.toContain('View on Strava');
  });

  it('--demo --all also prints the candidates', async () => {
    await racesListCommand({ demo: true, all: true });
    expect(output()).toMatch(/Possible races \(\d+\)/);
    expect(output()).toContain('demo-hist-41');
  });

  it('is deterministic with the clock pinned', async () => {
    await racesListCommand({ demo: true, json: true });
    const a = JSON.stringify(lastJson());
    await racesListCommand({ demo: true, json: true });
    expect(JSON.stringify(lastJson())).toBe(a);
  });

  it('live: an empty store says so', async () => {
    await racesListCommand({});
    expect(output()).toContain('No races detected yet.');
  });

  it('live: Strava races carry a View on Strava link', async () => {
    const store = new LocalStore(dir);
    const [half] = detectRaceResults(
      [...demoHistory(), demoActivity()],
      { profile: DEMO_PROFILE },
      NOW,
    ).filter((r) => r.isRace);
    await store.saveRaceResults([{ ...half, activityId: '12345', source: 'strava' }]);
    await racesListCommand({});
    expect(output()).toContain('View on Strava: https://www.strava.com/activities/12345');
  });
});

describe('stride races confirm|reject', () => {
  it('confirm stores the override and lists the activity as a race', async () => {
    const store = await seed();
    await racesOverrideCommand('confirmed', 'demo-hist-41', { json: true });
    const out = lastJson();
    expect(out.saved).toBe(true);
    expect(out.race).toMatchObject({ isRace: true, decidedBy: 'user', override: 'confirmed' });
    expect(await store.loadRaceOverrides()).toEqual([
      { activityId: 'demo-hist-41', verdict: 'confirmed', setAt: NOW },
    ]);
    await racesListCommand({ json: true });
    expect(lastJson().races.map((r: any) => r.activityId)).toContain('demo-hist-41');
  });

  it('reject removes a detected race from the list', async () => {
    await seed();
    await racesOverrideCommand('rejected', 'demo-race-half', {});
    expect(output()).toMatch(/marked as not a race/);
    await racesListCommand({ json: true });
    expect(lastJson().races.map((r: any) => r.activityId)).toEqual(['demo-race-parkrun']);
  });

  it('--demo applies the verdict in memory and writes nothing', async () => {
    await racesOverrideCommand('rejected', 'demo-race-parkrun', { demo: true, json: true });
    const out = lastJson();
    expect(out.saved).toBe(false);
    expect(out.race).toMatchObject({ isRace: false, override: 'rejected' });
    expect(fs.existsSync(path.join(dir, 'race-overrides.json'))).toBe(false);
  });

  it('an unknown id fails with a non-zero exit and stores nothing', async () => {
    const store = await seed();
    await racesOverrideCommand('confirmed', 'nope', {});
    expect(process.exitCode).toBe(1);
    expect(errSpy.mock.calls.flat().join(' ')).toMatch(/Race "nope" not found/);
    expect(await store.loadRaceOverrides()).toEqual([]);
  });

  it('a missing id prints usage and fails', async () => {
    await racesOverrideCommand('rejected', undefined, {});
    expect(process.exitCode).toBe(1);
    expect(errSpy.mock.calls.flat().join(' ')).toMatch(/stride races reject <id>/);
  });
});
