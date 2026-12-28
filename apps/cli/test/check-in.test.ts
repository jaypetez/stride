import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  CLEARED_CONFIRM,
  DEMO_PROFILE,
  demoActivity,
  demoGoal,
  demoHistory,
  demoReplanPlan,
  LocalStore,
} from '@stride/core';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { analyzeCommand } from '../src/commands/analyze';
import { checkInCommand } from '../src/commands/check-in';
import { nextCommand } from '../src/commands/next';
import { planCommand } from '../src/commands/plan';

/** #1279: the CLI keeps an illness told in a --note, and `stride check-in` shows and ends it. */
let dir: string;
beforeEach(async () => {
  dir = fs.mkdtempSync(path.join(os.tmpdir(), 'stride-cli-check-in-'));
  vi.stubEnv('STRIDE_DATA_DIR', dir);
  vi.stubEnv('ANTHROPIC_API_KEY', '');
  on('2026-07-09');
  for (const m of ['log', 'error', 'warn'] as const) {
    vi.spyOn(console, m).mockImplementation(() => {});
  }
  const store = new LocalStore(dir);
  await store.saveProfile(DEMO_PROFILE);
  await store.saveActivities([...demoHistory(), demoActivity()]);
  await store.saveGoal(demoGoal('2026-07-09T00:00:00Z'));
  await store.savePlan(demoReplanPlan('2026-07-09T00:00:00Z'));
});
afterEach(() => {
  process.exitCode = undefined;
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
  fs.rmSync(dir, { recursive: true, force: true });
});

const on = (day: string) => vi.stubEnv('STRIDE_NOW', `${day}T08:00:00Z`);
const kept = () => {
  const file = path.join(dir, 'check-in.json');
  return fs.existsSync(file) && !fs.readFileSync(file, 'utf8').includes('lastHeld');
};
/** What was printed since the last call. */
function printed(): string {
  const spies = [console.log, console.error, console.warn].map((fn) => vi.mocked(fn));
  const text = spies.flatMap((s) => s.mock.calls.flat()).join('\n');
  for (const s of spies) s.mockClear();
  return text;
}
async function next(): Promise<any> {
  printed();
  await nextCommand({ json: true });
  return JSON.parse(String(vi.mocked(console.log).mock.calls.at(-1)?.[0]));
}

describe('an illness told in a --note', () => {
  it('eases the days after it until it is over, or deleted', async () => {
    await nextCommand({ note: 'feverish since last night' });
    expect(printed()).toMatch(/on this computer only, without your words.*check-in delete/);
    on('2026-07-10');
    expect((await next()).workout.rationale).toBe('No running for now.');
    on('2026-07-11');
    expect(['easy', 'recovery', 'rest']).toContain((await next()).workout.type);
    printed();
    await checkInCommand(undefined, undefined);
    expect(printed()).toMatch(/Easy runs only until the end of 2026-07-12/);
    await checkInCommand('delete', undefined);
    expect(kept()).toBe(false);
    expect((await next()).workout.rationale).not.toMatch(/for now/);
  });

  it('a stop ends only with the words of the apps', async () => {
    await analyzeCommand({ note: 'chest pain on the hills' });
    on('2026-07-20');
    expect(await next()).toMatchObject({
      workout: { type: 'rest', rationale: 'Training is paused.' },
      planToday: { halted: true, illness: 'none' },
    });
    await nextCommand({});
    expect(printed()).toMatch(/STOP — Training is paused/);
    await planCommand({ race: '10k', weeks: '8' });
    expect(printed()).toContain('Nothing was saved');

    await checkInCommand('delete', undefined);
    await checkInCommand('cleared', undefined);
    await checkInCommand('cleared', undefined, { confirm: 'yes' });
    expect(printed()).toMatch(/Confirm only if a doctor or another clinician knows/);
    expect(kept()).toBe(true);
    await checkInCommand('cleared', undefined, { confirm: CLEARED_CONFIRM });
    expect(kept()).toBe(false);
    expect((await next()).planToday.halted).toBe(false);
  });

  it('is remembered when there is nothing to suggest from', async () => {
    fs.rmSync(path.join(dir, 'activities.json'));
    await nextCommand({ note: 'chest pain on the hills' });
    expect(printed()).toMatch(/Stop exercising/);
    expect(kept()).toBe(true);
  });

  it('an answer replaces a file that cannot be read, a deletion does not', async () => {
    fs.writeFileSync(path.join(dir, 'check-in.json'), '{');
    await checkInCommand('delete', undefined);
    expect(printed()).toMatch(/could not read your last health check-in/);
    expect(kept()).toBe(true);
    await checkInCommand('answer', 'fine');
    expect(printed()).toMatch(/Usage/);
    await checkInCommand('answer', 'none');
    expect(kept()).toBe(false);
    process.exitCode = undefined;
    await checkInCommand('answer', 'cardiac');
    expect(printed()).toMatch(/call your local emergency number/);
    // It was saved: no failure for a script.
    expect(process.exitCode).toBeUndefined();
    await checkInCommand('forget', undefined);
    expect(process.exitCode).toBe(1);
  });

  it('--demo keeps nothing', async () => {
    await nextCommand({ demo: true, note: 'chest pain' });
    await analyzeCommand({ demo: true, note: 'chest pain' });
    await planCommand({ demo: true, race: '10k', weeks: '8', note: 'I have a cold' });
    expect(kept()).toBe(false);
  });
});
