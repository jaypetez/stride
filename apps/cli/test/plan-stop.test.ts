import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { planCommand } from '../src/commands/plan';
import { planReplanCommand } from '../src/commands/plan-replan';

/** #1060: a safety stop shows a week of rest and leaves everything stored as it was. */
let dir: string;
beforeEach(() => {
  dir = fs.mkdtempSync(path.join(os.tmpdir(), 'stride-cli-stop-'));
  vi.stubEnv('STRIDE_DATA_DIR', dir);
  vi.stubEnv('STRIDE_NOW', '2026-07-09T08:00:00Z');
  vi.stubEnv('ANTHROPIC_API_KEY', '');
  vi.spyOn(console, 'log').mockImplementation(() => {});
  vi.spyOn(console, 'error').mockImplementation(() => {});
  vi.spyOn(console, 'warn').mockImplementation(() => {});
});
afterEach(() => {
  process.exitCode = undefined;
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
  fs.rmSync(dir, { recursive: true, force: true });
});

const files = () =>
  Object.fromEntries(
    fs
      .readdirSync(dir)
      .filter((f) => fs.statSync(path.join(dir, f)).isFile())
      .sort()
      .map((f) => [f, fs.readFileSync(path.join(dir, f), 'utf8')]),
  );
const printed = () =>
  [console.log, console.error, console.warn]
    .flatMap((fn) => vi.mocked(fn).mock.calls.flat())
    .join('\n');
const STOP = { race: '5k', note: 'chest pain on the hills' };

describe('stride plan with a STOP note (#1060)', () => {
  it('keeps the plan, goal, progress, undo copy and exports byte for byte', async () => {
    const ics = path.join(dir, 'plan.ics');
    await planCommand({ race: '10k', weeks: '8', ics });
    await planReplanCommand({ reason: 'missed a week' });
    const before = files();
    expect(Object.keys(before)).toEqual(
      expect.arrayContaining([
        'goal.json',
        'plan-progress.json',
        'plan.ics',
        'plan.json',
        'plan.prev.json',
      ]),
    );
    vi.mocked(console.log).mockClear();

    await planCommand({ ...STOP, ics, fitWorkouts: path.join(dir, 'fit') });
    // Only the stop itself is kept (#1279).
    const { 'check-in.json': kept, ...rest } = files();
    expect(rest).toEqual(before);
    expect(kept).not.toMatch(/pain|hills/);
    expect(fs.existsSync(path.join(dir, 'fit'))).toBe(false);
    expect(printed()).toMatch(/STOP — .*Stop exercising/);
    expect(printed()).toContain('Nothing was saved');
    expect(vi.mocked(console.log).mock.calls.flat().join('\n')).not.toMatch(/Saved plan|Wrote/);
  });

  it('saves no plan in an empty store, and --json says so', async () => {
    await planCommand({ ...STOP, json: true });
    expect(Object.keys(files())).toEqual(['check-in.json']);
    const out = JSON.parse(String(vi.mocked(console.log).mock.calls.at(-1)?.[0]));
    expect(out).toMatchObject({ saved: false, halted: true });
    expect(out.plan.weeks).toHaveLength(1);
  });

  it('still saves a plan when the note only raises a warning', async () => {
    await planCommand({ race: '10k', weeks: '8', note: 'calf a bit sore', json: true });
    expect(Object.keys(files())).toEqual(expect.arrayContaining(['goal.json', 'plan.json']));
    const out = JSON.parse(String(vi.mocked(console.log).mock.calls.at(-1)?.[0]));
    expect(out.halted).toBeUndefined();
  });
});
