import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { LocalStore } from '@stride/core';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { timeTrialAddCommand } from '../src/commands/time-trial';

/** PLAN-003: `stride time-trial add --distance <m> --time <m:ss> [...]` (scratch STRIDE_DATA_DIR). */

const NOW = '2026-07-09T00:00:00Z';
const tmpDirs: string[] = [];
let dir: string;
let logSpy: ReturnType<typeof vi.spyOn>;
let errSpy: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-tt-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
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

describe('timeTrialAddCommand', () => {
  it('records the result and shows the red flags of its note (#1061)', async () => {
    await timeTrialAddCommand({ distance: '5000', time: '20:00', note: 'chest pain at the end' });
    expect(errSpy.mock.calls.flat().join('\n')).toMatch(/STOP — .*Stop exercising/);
    expect(output()).toContain('Saved time trial');
    expect(await new LocalStore(dir).loadTimeTrials()).toHaveLength(1);
    await timeTrialAddCommand({ distance: '3000', time: '11:00', note: 'windy', json: true });
    expect(lastJson().flags).toEqual([]);
  });

  it('saves a time trial and resolves it as the current VDOT (--json)', async () => {
    await timeTrialAddCommand({ distance: '5000', time: '20:00', json: true });
    const out = lastJson();
    expect(out).toMatchObject({
      saved: true,
      timeTrial: {
        id: 'tt-2026-07-09-5000m-1200s',
        date: '2026-07-09',
        distanceM: 5000,
        timeSec: 1200,
      },
      vdot: { source: 'time_trial', sourceRef: 'tt-2026-07-09-5000m-1200s', freshness: 'fresh' },
    });
    expect(out.vdot.vdot).toBeCloseTo(49.8, 0);
    const stored = await new LocalStore(dir).loadTimeTrials();
    expect(stored).toHaveLength(1);
    // The same effort again is stored once.
    await timeTrialAddCommand({ distance: '5000', time: '20:00', note: 'again', json: true });
    expect(await new LocalStore(dir).loadTimeTrials()).toEqual([
      expect.objectContaining({ note: 'again' }),
    ]);
  });

  it('keeps conditions and a past date (human output)', async () => {
    await timeTrialAddCommand({
      distance: '3000',
      time: '11:30',
      date: '2026-07-01',
      altitude: '1800',
      temp: '25',
      dewpoint: '15',
    });
    expect(output()).toMatch(/Saved time trial: 3000 m in 11:30 on 2026-07-01/);
    expect(output()).toMatch(/Current VDOT [\d.]+ from time_trial \(fresh, 8 days old\)/);
    expect(await new LocalStore(dir).loadTimeTrials()).toEqual([
      expect.objectContaining({ altitudeM: 1800, tempC: 25, dewPointC: 15 }),
    ]);
  });

  it('rejects bad input without saving', async () => {
    const bad: Array<Parameters<typeof timeTrialAddCommand>[0]> = [
      { distance: '5000', time: 'twenty' },
      { distance: 'far', time: '20:00' },
      { distance: '800', time: '2:10' },
      { distance: '1600', time: '3:24' },
      { distance: '5000', time: '20:00', date: '2026-07-10' },
      { distance: '5000', time: '20:00', dewpoint: '10' },
      { distance: '5000', time: '20:00', temp: '10', dewpoint: '15' },
    ];
    for (const opts of bad) {
      await timeTrialAddCommand(opts);
      expect(process.exitCode, JSON.stringify(opts)).toBe(1);
      process.exitCode = undefined;
    }
    expect(errSpy).toHaveBeenCalled();
    expect(await new LocalStore(dir).loadTimeTrials()).toEqual([]);
  });
});

describe('timeTrialAddCommand: live clock (#864)', () => {
  const tz = process.env.TZ;
  afterEach(() => {
    vi.useRealTimers();
    if (tz === undefined) delete process.env.TZ;
    else process.env.TZ = tz;
  });

  it("accepts a trial dated the athlete's local today east of UTC, and defaults to it", async () => {
    delete process.env.STRIDE_NOW;
    process.env.TZ = 'Pacific/Auckland';
    vi.useFakeTimers({ toFake: ['Date'] });
    // 08:00 NZST on 9 July is still 20:00 on 8 July in UTC.
    vi.setSystemTime(new Date('2026-07-08T20:00:00Z'));
    await timeTrialAddCommand({ distance: '5000', time: '20:00', date: '2026-07-09', json: true });
    expect(process.exitCode).toBeUndefined();
    expect(lastJson()).toMatchObject({ saved: true, timeTrial: { date: '2026-07-09' } });
    await timeTrialAddCommand({ distance: '3000', time: '11:00', json: true });
    expect(lastJson()).toMatchObject({
      timeTrial: { date: '2026-07-09' },
      vdot: { source: 'time_trial' },
    });
  });
});
