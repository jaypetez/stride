import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { LocalStore, stravaShoeUrl } from '@stride/core';
import { Shoe } from '@stride/schemas';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { analyzeCommand } from '../src/commands/analyze';
import { doctorCommand } from '../src/commands/doctor';
import { nextCommand } from '../src/commands/next';
import { planCommand } from '../src/commands/plan';
import { disconnectCommand, profileCommand } from '../src/commands/profile';
import { prsCommand } from '../src/commands/prs';
import { parseSetLimit, shoesCommand } from '../src/commands/shoes';
import { wellnessAddCommand } from '../src/commands/wellness';

// Every command calls loadApp() -> loadConfig(process.env). We point the data
// dir at a throwaway tmp path and pin the clock via STRIDE_NOW so demo output is
// deterministic, and clear ANTHROPIC_API_KEY so the coach uses the offline
// deterministic fallback (no network, no secrets).
const tmpDirs: string[] = [];
let logSpy: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  const dir = path.join(
    os.tmpdir(),
    `stride-cli-test-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
  );
  tmpDirs.push(dir);
  process.env.STRIDE_DATA_DIR = dir;
  process.env.STRIDE_NOW = '2026-07-09T00:00:00Z';
  delete process.env.ANTHROPIC_API_KEY;
  logSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
});

afterEach(() => {
  // errorMsg() marks failures via process.exitCode; don't leak that into the runner.
  process.exitCode = undefined;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

afterAll(() => {
  for (const dir of tmpDirs) {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

/** The JSON commands print exactly one JSON blob via console.log; find it. */
function lastJson(): any {
  const { calls } = logSpy.mock;
  for (let i = calls.length - 1; i >= 0; i--) {
    const first = calls[i][0];
    if (typeof first === 'string') {
      const s = first.trim();
      if (s.startsWith('{') || s.startsWith('[')) {
        try {
          return JSON.parse(s);
        } catch {
          // keep looking
        }
      }
    }
  }
  throw new Error('no JSON console.log output captured');
}

/** All console.log output flattened to a single string. */
function output(): string {
  return logSpy.mock.calls.map((c: unknown[]) => c.map(String).join(' ')).join('\n');
}

describe('analyzeCommand', () => {
  it('prints JSON metrics with a positive training load in demo mode', async () => {
    await analyzeCommand({ demo: true, json: true });
    const out = lastJson();
    expect(out.metrics.tss).toBeGreaterThan(0);
    expect(out.analysis.headline).toContain('TSS');
  });

  it('surfaces a STOP flag and the disclaimer for a --note red flag', async () => {
    await analyzeCommand({ demo: true, json: true, note: 'sharp chest pain and dizziness' });
    const out = lastJson();
    expect(out.analysis.flags.some((f: string) => /stop exercising/i.test(f))).toBe(true);
    expect(typeof out.analysis.disclaimer).toBe('string');
    expect(out.analysis.disclaimer.length).toBeGreaterThan(0);
  });
});

describe('nextCommand', () => {
  it('prints JSON with a workout type in demo mode', async () => {
    await nextCommand({ demo: true, json: true });
    const out = lastJson();
    expect(out.workout.type).toBeDefined();
    expect(out.fitness).toBeDefined();
  });

  it('PLAN-033: low readiness shows the deferred plan session with its reason', async () => {
    await nextCommand({ demo: true, json: true });
    expect(lastJson().planToday.deferred).toBeNull();
    await nextCommand({ demo: true, json: true, rhr: '70' });
    const out = lastJson().planToday;
    expect(out.planned[0].type).not.toBe('easy');
    expect(out.today[0].type).toBe('easy');
    expect(out.deferred).toMatchObject({ from: '2026-07-09', to: '2026-07-10', count: 1 });
    expect(out.reasons.some((r: string) => /Low readiness on 2026-07-09/.test(r))).toBe(true);
    expect(out.plan).toBeUndefined();
  });

  it('PLAN-033: prints the deferred session in text mode', async () => {
    await nextCommand({ demo: true, rhr: '70' });
    const text = logSpy.mock.calls.map((c: unknown[]) => String(c[0])).join('\n');
    expect(text).toMatch(/Today's plan/);
    expect(text).toMatch(/Deferred: .* moves to 2026-07-10/);
  });

  it('surfaces a STOP flag and the disclaimer for a --note red flag', async () => {
    await nextCommand({ demo: true, json: true, note: 'chest pain during my run' });
    const out = lastJson();
    expect(out.workout.flags.some((f: string) => /stop exercising/i.test(f))).toBe(true);
    expect(typeof out.workout.disclaimer).toBe('string');
    expect(out.workout.disclaimer.length).toBeGreaterThan(0);
    // A STOP halts to rest — the model is never called.
    expect(out.workout.type).toBe('rest');
  });

  it('#1194: an illness in --note limits the suggested run as it limits the plan', async () => {
    await nextCommand({ demo: true, json: true, note: 'feverish since last night' });
    const systemic = lastJson();
    expect(systemic.workout.type).toBe('rest');
    expect(systemic.planToday).toMatchObject({ illness: 'systemic', today: [{ type: 'rest' }] });
    await nextCommand({ demo: true, json: true, note: 'I have a cold' });
    const cold = lastJson();
    expect(cold.workout.type).toBe('easy');
    expect(cold.workout.targetDurationSec).toBeLessThanOrEqual(45 * 60);
    expect(cold.planToday).toMatchObject({ illness: 'above_neck', today: [{ type: 'easy' }] });
  });

  it('includes readiness, and an elevated --rhr downgrades the demo workout without saving', async () => {
    await nextCommand({ demo: true, json: true });
    expect(lastJson().readiness).toMatchObject({ insufficientData: false });
    await nextCommand({ demo: true, json: true, rhr: '66' });
    const out = lastJson();
    expect(out.readiness.level).toBe('low');
    expect(['easy', 'recovery']).toContain(out.workout.type);
    expect(await new LocalStore(process.env.STRIDE_DATA_DIR as string).loadWellness()).toEqual([]);
  });

  it('live --rhr saves today as a check-in', async () => {
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    await store.saveDailyLoads([
      {
        date: '2026-07-08',
        tss: 50,
        durationSec: 3000,
        distanceM: 9000,
        method: 'rtss',
        activityIds: [],
      },
    ]);
    await nextCommand({ json: true, rhr: '51' });
    expect(lastJson().readiness).toMatchObject({ level: 'unknown', insufficientData: true });
    expect(await store.loadWellness()).toEqual([{ date: '2026-07-09', restingHr: 51 }]);
  });

  it('rejects an invalid --rhr', async () => {
    const err = vi.spyOn(console, 'error').mockImplementation(() => {});
    await nextCommand({ demo: true, json: true, rhr: 'fast' });
    expect(process.exitCode).toBe(1);
    expect(err.mock.calls.flat().join(' ')).toMatch(/--rhr must be a whole number/);
  });

  it('--temp/--dewpoint heat-adjusts the target pace and reports the % applied (RACE-022)', async () => {
    await nextCommand({ demo: true, json: true });
    const cool = lastJson();
    expect(cool.heat).toBeNull();
    await nextCommand({ demo: true, json: true, temp: '30', dewpoint: '20' });
    const warm = lastJson();
    expect(warm.heat).toMatchObject({ sumF: 154, pct: 5.1, notRecommended: false });
    expect(warm.workout.heat).toMatchObject({
      pct: 5.1,
      basePaceSecPerKm: cool.workout.targetPaceSecPerKm,
    });
    expect(warm.workout.targetPaceSecPerKm).toBe(
      Math.round(cool.workout.targetPaceSecPerKm * 1.051),
    );
    // Human output shows the adjusted pace with the percentage.
    await nextCommand({ demo: true, temp: '30', dewpoint: '20' });
    expect(output()).toMatch(/heat-adjusted \+5\.1%/);
  });

  it('extreme heat drops the pace target and raises the heat warning', async () => {
    await nextCommand({ demo: true, json: true, temp: '40', dewpoint: '30' });
    const out = lastJson();
    expect(out.heat).toMatchObject({ notRecommended: true, pct: null });
    expect(out.workout.targetPaceSecPerKm).toBeUndefined();
    expect(out.workout.flags.join(' ')).toMatch(/Heat warning/);
  });

  it('rejects a lone --temp and a dew point above the temperature', async () => {
    const err = vi.spyOn(console, 'error').mockImplementation(() => {});
    await nextCommand({ demo: true, json: true, temp: '25' });
    expect(process.exitCode).toBe(1);
    process.exitCode = undefined;
    await nextCommand({ demo: true, json: true, temp: '20', dewpoint: '24' });
    expect(process.exitCode).toBe(1);
    process.exitCode = undefined;
    await nextCommand({ demo: true, json: true, temp: 'hot', dewpoint: '10' });
    expect(process.exitCode).toBe(1);
    const msgs = err.mock.calls.flat().join(' ');
    expect(msgs).toMatch(/must be given together/);
    expect(msgs).toMatch(/Dew point cannot be higher/);
    expect(msgs).toMatch(/Temperature must be/);
  });
});

describe('wellnessAddCommand', () => {
  it('saves a check-in, replaces the same day, and prints trend + readiness JSON', async () => {
    await wellnessAddCommand({ rhr: '52', sleep: '7.5', json: true });
    expect(lastJson()).toMatchObject({
      saved: true,
      day: { date: '2026-07-09', restingHr: 52, sleepHours: 7.5 },
      trend: { flag: 'insufficient_data' },
      readiness: { score: 50, level: 'unknown' },
    });
    await wellnessAddCommand({ rhr: '54', hrv: '61', json: true });
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    expect(await store.loadWellness()).toEqual([{ date: '2026-07-09', restingHr: 54, hrv: 61 }]);
  });

  it('judges the trend once a baseline exists (human output)', async () => {
    // Seed the baseline in one write (13 sequential CLI calls are slow on Windows CI).
    await new LocalStore(process.env.STRIDE_DATA_DIR as string).saveWellness(
      Array.from({ length: 13 }, (_, k) => ({
        date: new Date(Date.UTC(2026, 6, 9 - (k + 7))).toISOString().slice(0, 10),
        restingHr: 50,
      })),
    );
    await wellnessAddCommand({ rhr: '60' });
    expect(output()).toMatch(/Saved resting HR 60 bpm for 2026-07-09/);
    expect(output()).toMatch(/Readiness/);
    expect(output()).toMatch(/above your 30-day baseline of 50 bpm/);
  });

  it('rejects bad input without saving', async () => {
    const err = vi.spyOn(console, 'error').mockImplementation(() => {});
    await wellnessAddCommand({ rhr: '300' });
    expect(process.exitCode).toBe(1);
    process.exitCode = undefined;
    await wellnessAddCommand({ rhr: '50', date: '2026-02-31' });
    expect(process.exitCode).toBe(1);
    process.exitCode = undefined;
    await wellnessAddCommand({ rhr: '50', sleep: 'lots' });
    expect(process.exitCode).toBe(1);
    process.exitCode = undefined;
    // #1055: a day that has not happened yet, as `time-trial add` refuses it.
    await wellnessAddCommand({ rhr: '50', date: '2026-07-10' });
    expect(process.exitCode).toBe(1);
    expect(err.mock.calls.flat().join('\n')).toContain('cannot be dated after today (2026-07-09)');
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    expect(await store.loadWellness()).toEqual([]);
  });
});

describe('shoesCommand', () => {
  it('demo: two shoes, one near retirement (--json)', async () => {
    await shoesCommand({ demo: true, json: true });
    const out = lastJson();
    expect(out.shoes).toHaveLength(2);
    expect(out.shoes[0]).toMatchObject({ name: 'Daily trainer', status: 'warn', percent: 93 });
  });

  it('demo: human output with bars, attribution, and a read-only --set-limit', async () => {
    await shoesCommand({ demo: true, setLimit: ['g10001', '1000'] });
    expect(output()).toContain('Demo (not saved): Daily trainer now retires at 1000 km');
    expect(output()).toContain('652.4 / 1000 km (65%)');
    expect(output()).toContain('View on Strava: https://www.strava.com/shoes/10001');
    expect(output()).toMatch(/Powered by Strava/);
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    expect(await store.loadShoes()).toEqual([]);
  });

  it('live: --set-limit writes the store; an empty store says how to get shoes', async () => {
    await shoesCommand({});
    expect(output()).toMatch(/No shoes yet/);
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    await store.saveShoes([Shoe.parse({ id: 'g7', name: 'Pegasus', stravaDistanceKm: 640 })]);
    await shoesCommand({ setLimit: ['g7', '650'], json: true });
    expect(lastJson()).toMatchObject({ updated: 'g7', saved: true, shoes: [{ status: 'warn' }] });
    expect((await store.loadShoes())[0].retireLimitKm).toBe(650);
  });

  it('rejects a bad --set-limit or an unknown shoe without saving', async () => {
    const err = vi.spyOn(console, 'error').mockImplementation(() => {});
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    await store.saveShoes([Shoe.parse({ id: 'g7', name: 'Pegasus' })]);
    for (const bad of [['g7'], ['g7', 'abc'], ['g7', '0'], ['g7', '9000'], ['nope', '500']]) {
      process.exitCode = undefined;
      await shoesCommand({ setLimit: bad });
      expect(process.exitCode).toBe(1);
    }
    expect(err).toHaveBeenCalled();
    expect((await store.loadShoes())[0].retireLimitKm).toBe(700);
  });

  it('parses --set-limit and builds Strava shoe links', () => {
    expect(parseSetLimit(['g1', '750.5'])).toEqual({ id: 'g1', km: 750.5 });
    expect(stravaShoeUrl('g123')).toBe('https://www.strava.com/shoes/123');
    expect(stravaShoeUrl('manual-1')).toBeUndefined();
  });
});

describe('planCommand', () => {
  it('builds a no-race fitness plan with --build --weeks (demo, --json)', async () => {
    await planCommand({ demo: true, build: true, weeks: '8', json: true });
    const out = lastJson();
    expect(out.plan.kind).toBe('build');
    expect(out.plan.weeks).toHaveLength(8);
    expect(out.validation.valid).toBe(true);
    expect(out.seed).toBeDefined();
    const phases = out.plan.weeks.map((w: { phase: string }) => w.phase);
    expect(phases).not.toContain('taper');
  });

  it('prints the seed summary line for a human --build plan', async () => {
    await planCommand({ demo: true, build: true, weeks: '6' });
    const text = output();
    expect(text).toMatch(/Based on your last 4 weeks: \d+\.\d h\/week, longest run \d+ min/);
    expect(text).toContain('6-week fitness build');
  });

  it('rejects --build with out-of-range weeks or a race', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    await planCommand({ demo: true, build: true, weeks: '20', json: true });
    expect(process.exitCode).toBe(1);
    process.exitCode = undefined;
    await planCommand({ demo: true, build: true, race: '10k', json: true });
    expect(process.exitCode).toBe(1);
  });

  it('prints a valid 6-week plan in demo mode', async () => {
    await planCommand({ demo: true, race: '10k', weeks: '6', json: true });
    const out = lastJson();
    expect(out.plan.weeks).toHaveLength(6);
    expect(out.validation.valid).toBe(true);
  });

  it('includes flags and disclaimer in --json output (parity with analyze/next)', async () => {
    await planCommand({ demo: true, race: '10k', weeks: '6', json: true });
    const out = lastJson();
    expect(Array.isArray(out.flags)).toBe(true);
    expect(typeof out.disclaimer).toBe('string');
    expect(out.disclaimer.length).toBeGreaterThan(0);
  });

  it('surfaces a STOP flag and a safe all-rest plan for a red-flag --note', async () => {
    await planCommand({
      demo: true,
      race: '10k',
      weeks: '6',
      json: true,
      note: 'chest pain and dizziness during my run',
    });
    const out = lastJson();
    expect(out.flags.some((f: string) => /stop exercising|medical professional/i.test(f))).toBe(
      true,
    );
    // Halt returns a single all-rest week, not a 6-week training block.
    expect(out.plan.weeks).toHaveLength(1);
    const sessions = out.plan.weeks[0].days.flatMap((d: any) => d.sessions);
    expect(sessions.every((s: any) => s.type === 'rest')).toBe(true);
  });

  it('writes a byte-identical .ics calendar with --ics (RACE-025)', async () => {
    const dir = process.env.STRIDE_DATA_DIR as string;
    fs.mkdirSync(dir, { recursive: true });
    const a = path.join(dir, 'a.ics');
    const b = path.join(dir, 'b.ics');
    await planCommand({ demo: true, race: '10k', weeks: '6', ics: a });
    expect(output()).toContain('Wrote calendar to');
    await planCommand({ demo: true, race: '10k', weeks: '6', json: true, ics: b });
    const ics = fs.readFileSync(a, 'utf8');
    expect(fs.readFileSync(b, 'utf8')).toBe(ics);
    expect(ics.startsWith('BEGIN:VCALENDAR\r\n')).toBe(true);
    expect(ics.endsWith('END:VCALENDAR\r\n')).toBe(true);
    expect(ics).toContain('DTSTAMP:20260709T000000Z');
    expect(ics).toMatch(/UID:plan-2026-07-09-6w-\d{8}-1@stride/);
    // --json stays a single parseable JSON document.
    expect(lastJson().plan.weeks).toHaveLength(6);
  });

  it('rejects a non-numeric --weeks instead of producing a NaN-week plan', async () => {
    const errSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    await planCommand({ demo: true, weeks: 'abc', json: true });
    // No plan JSON was emitted (the command bailed cleanly before generating).
    expect(() => lastJson()).toThrow();
    expect(errSpy.mock.calls.flat().join(' ')).toMatch(/--weeks/);
  });
});

describe('doctorCommand', () => {
  it('reports the environment and completes without throwing', async () => {
    await expect(doctorCommand()).resolves.toBeUndefined();
    expect(output()).toContain('Environment');
  });

  it('reports the loopback bind address and token status by default', async () => {
    delete process.env.STRIDE_API_HOST;
    delete process.env.STRIDE_API_TOKEN;
    await doctorCommand();
    const out = output();
    expect(out).toContain('127.0.0.1:');
    expect(out).toContain('loopback only');
    expect(out).toMatch(/Bearer token:\s+not set/);
    expect(out).not.toContain('WITHOUT a token');
  });

  it('warns when bound to a non-loopback address without a token', async () => {
    process.env.STRIDE_API_HOST = '0.0.0.0';
    delete process.env.STRIDE_API_TOKEN;
    try {
      await doctorCommand();
      expect(output()).toContain('WITHOUT a token');
    } finally {
      delete process.env.STRIDE_API_HOST;
    }
  });

  it('does not warn on a non-loopback bind when a token is set', async () => {
    process.env.STRIDE_API_HOST = '0.0.0.0';
    process.env.STRIDE_API_TOKEN = 'tok';
    try {
      await doctorCommand();
      const out = output();
      expect(out).toMatch(/Bearer token:\s+set/);
      expect(out).not.toContain('WITHOUT a token');
    } finally {
      delete process.env.STRIDE_API_HOST;
      delete process.env.STRIDE_API_TOKEN;
    }
  });
});

describe('profileCommand', () => {
  it('prints the athlete profile without throwing', async () => {
    await expect(profileCommand()).resolves.toBeUndefined();
    expect(output()).toContain('Athlete profile');
  });
});

describe('disconnectCommand', () => {
  it('attempts to revoke on Strava, then still deletes local tokens when the revoke fails offline', async () => {
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    await store.saveTokens({ accessToken: 'tok-xyz', refreshToken: 'r', expiresAt: 123 });

    // Simulate an offline environment: the deauthorize call cannot reach Strava.
    const fetchMock = vi.fn(async (_url: string) => {
      throw new Error('getaddrinfo ENOTFOUND www.strava.com');
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(disconnectCommand({})).resolves.toBeUndefined();

    // The revoke was attempted (best-effort) against the OAuth endpoint...
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(String(fetchMock.mock.calls[0][0])).toBe('https://www.strava.com/oauth/deauthorize');
    // ...and local tokens were still removed despite the failure.
    expect(await store.loadTokens()).toBeNull();
    expect(output()).toContain('Could not revoke access on Strava');
  });

  it('does not attempt a revoke when there is no local token', async () => {
    const fetchMock = vi.fn(async () => new Response(null, { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(disconnectCommand({})).resolves.toBeUndefined();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});

describe('prsCommand (RACE-013)', () => {
  it('--demo --json prints the deterministic demo PR table', async () => {
    await prsCommand({ demo: true, json: true });
    const t = lastJson();
    expect(t.asOf).toBe('2026-07-09');
    expect(t.records.map((r: { distance: string }) => r.distance)).toEqual([
      '400m',
      '1k',
      '1mi',
      '5k',
      'half',
    ]);
    expect(t.missing).toEqual(['10k', 'marathon']);
  });

  it('--demo prints a table with NEW PR highlights and the missing distances', async () => {
    await prsCommand({ demo: true });
    const out = output();
    expect(out).toContain('Personal records');
    expect(out).toContain('20:35');
    expect(out).toContain('1:36:05');
    expect(out).toContain('NEW PR');
    expect(out).toContain('No effort yet: 10k, marathon');
  });

  it('live reads the durable ledger, showing history; empty store says so', async () => {
    await prsCommand({});
    expect(output()).toContain('No personal records yet');
    const store = new LocalStore(process.env.STRIDE_DATA_DIR as string);
    const e = {
      distance: '1k' as const,
      meters: 1000,
      method: 'segment' as const,
      activityName: 'Run',
      startOffsetSec: 0,
    };
    await store.upsertBestEfforts([
      {
        ...e,
        activityId: 'a',
        timeSec: 250,
        date: '2026-06-01',
        startDate: '2026-06-01T07:00:00Z',
      },
      {
        ...e,
        activityId: 'b',
        timeSec: 240,
        date: '2026-06-20',
        startDate: '2026-06-20T07:00:00Z',
      },
    ]);
    await prsCommand({});
    expect(output()).toContain('history: 4:10 (2026-06-01)');
    expect(output()).toContain('(-0:10)');
    await prsCommand({ json: true });
    expect(lastJson().records[0].history).toHaveLength(2);
  });
});
