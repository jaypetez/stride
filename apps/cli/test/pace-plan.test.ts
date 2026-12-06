import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { LocalStore } from '@stride/core';
import { AthleteProfile, RaceGoal } from '@stride/schemas';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { pacePlanCommand } from '../src/commands/pace-plan';

// Same isolation as predict.test.ts: a throwaway data dir and a pinned clock.
const tmpDirs: string[] = [];
let logSpy: ReturnType<typeof vi.spyOn>;
let errSpy: ReturnType<typeof vi.spyOn>;
let dir: string;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-pace-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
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

/** A straight GPX north: a 30 m climb over the 2nd km of 3. */
function writeGpx(): string {
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, 'course.gpx');
  const pts = [
    [37, 10],
    [37.009, 10],
    [37.018, 40],
    [37.027, 40],
    [37.0899, 40],
  ]
    .map(([lat, ele]) => `<trkpt lat="${lat}" lon="-122"><ele>${ele}</ele></trkpt>`)
    .join('');
  fs.writeFileSync(file, `<gpx><trk><trkseg>${pts}</trkseg></trk></gpx>`);
  return file;
}

describe('pacePlanCommand (RACE-015)', () => {
  it('demo JSON: 10k splits summing to the goal time and the taper check', async () => {
    await pacePlanCommand({ demo: true, json: true });
    const view = lastJson();
    expect(view.target).toEqual({ sec: 2520, source: 'goal' });
    expect(view.pacing.km).toHaveLength(10);
    expect(view.pacing.km.reduce((s: number, x: { timeSec: number }) => s + x.timeSec, 0)).toBe(
      2520,
    );
    expect(view.readiness.verdict).toBe('in-window');
  });

  it('demo table: km splits with grades, then the taper check', async () => {
    await pacePlanCommand({ demo: true });
    const out = output();
    expect(out).toContain('Race-day pacing: 10k on 2026-09-06');
    expect(out).toContain('demo course (rolling)');
    expect(out).toContain('4:55/km');
    expect(out).toContain('+3%');
    expect(out).toContain('42:00');
    expect(out).toContain('Projected TSB');
    expect(out).toContain('taper window');
  });

  it('negative split in miles with heat and a target', async () => {
    await pacePlanCommand({
      demo: true,
      strategy: 'negative',
      miles: true,
      target: '40:00',
      temp: '28',
      dewpoint: '20',
    });
    const out = output();
    expect(out).toContain('negative split');
    expect(out).toContain('40:00 (your target)');
    expect(out).toContain('+4.6%');
    expect(out).toMatch(/\/mi/);
    expect(out).toContain('* partial: last 344 m');
  });

  it('too hot: no splits, run by effort', async () => {
    await pacePlanCommand({ demo: true, temp: '40', dewpoint: '30' });
    expect(output()).toContain('too hot to race hard');
    expect(output()).not.toContain('Average');
  });

  it('--gpx replaces the demo course', async () => {
    await pacePlanCommand({ demo: true, gpx: writeGpx(), json: true });
    const view = lastJson();
    expect(view.course).toEqual({ source: 'profile', points: 5 });
    expect(view.pacing.km[1].gradePct).toBeGreaterThan(0);
  });

  it.each([
    [{ strategy: 'positive' }, /Unknown strategy/],
    [{ target: 'soon' }, /Invalid --target/],
    [{ temp: '25' }, /together/],
    [{ gpx: 'no-such-file.gpx' }, /Cannot read GPX/],
  ])('rejects %j with exit code 1', async (opts, message) => {
    await pacePlanCommand({ demo: true, ...opts });
    expect(errors()).toMatch(message);
    expect(process.exitCode).toBe(1);
  });

  it('rejects a GPX without elevation', async () => {
    fs.mkdirSync(dir, { recursive: true });
    const file = path.join(dir, 'flat.gpx');
    fs.writeFileSync(
      file,
      '<gpx><trk><trkseg><trkpt lat="1" lon="1"></trkpt></trkseg></trk></gpx>',
    );
    await pacePlanCommand({ demo: true, gpx: file });
    expect(errors()).toMatch(/at least 2 points with elevation/);
    expect(process.exitCode).toBe(1);
  });

  it('live with no goal: the reason and an unknown taper check', async () => {
    await pacePlanCommand({});
    const out = output();
    expect(out).toContain('No goal race set');
    expect(out).toContain('No saved training plan');
  });

  it('live with a goal and anchors: predicted target', async () => {
    const store = new LocalStore(dir);
    await store.saveProfile(AthleteProfile.parse({ vdot: 50 }));
    await store.saveGoal(RaceGoal.parse({ distance: 'half', name: 'Fall Half' }));
    await pacePlanCommand({});
    const out = output();
    expect(out).toContain('Race-day pacing: Fall Half');
    expect(out).toContain('predicted (estimate)');
    expect(out).toContain('* partial: last 98 m');
  });
});
