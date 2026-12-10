import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { buildPlanSkeleton, DEMO_PROFILE } from '@stride/core';
import { RaceGoal } from '@stride/schemas';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { planCommand } from '../src/commands/plan';
import { printPlan } from '../src/ui';

// PLAN-046: the rich `stride plan` output. A throwaway data dir and a pinned
// clock, so the demo output is deterministic; ANSI colour is stripped so the
// snapshot reads the same with or without a colour terminal.
const tmpDirs: string[] = [];
let logSpy: ReturnType<typeof vi.spyOn>;
let dir: string;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-plan-print-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
  );
  tmpDirs.push(dir);
  process.env.STRIDE_DATA_DIR = dir;
  process.env.STRIDE_NOW = '2026-07-09T00:00:00Z';
  delete process.env.ANTHROPIC_API_KEY;
  logSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
  vi.spyOn(console, 'error').mockImplementation(() => {});
});

afterEach(() => {
  process.exitCode = undefined;
  vi.restoreAllMocks();
});

afterAll(() => {
  for (const d of tmpDirs) fs.rmSync(d, { recursive: true, force: true });
});

// biome-ignore lint/suspicious/noControlCharactersInRegex: strips ANSI colour codes
const ANSI = /\u001b\[[0-9;]*m/g;
const output = () =>
  logSpy.mock.calls
    .map((c: unknown[]) => String(c[0] ?? ''))
    .join('\n')
    .replace(ANSI, '');

describe('stride plan output (PLAN-046)', () => {
  it('prints the header plate, season strip, pace ladder and per-day rows', async () => {
    await planCommand({ demo: true, weeks: '8' });
    const out = output();
    expect(out).toMatchSnapshot();
    expect(out).toContain('10k │ 8 weeks · 2026-07-09 → 2026-09-02 │ No goal time │ VDOT 48.4');
    expect(out).toMatch(/Week 1 of 8, phase I, \d+ km planned/);
    expect(out).toMatch(/^ {2}Planned {2}[▁▂▃▄▅▆▇█]/m);
    expect(out).toMatch(/^ {2}Paces at VDOT 48\.4: E \d:\d{2}–\d:\d{2} · M /m);
    // A structured session: glyph, letter, title + totals, step text, paces.
    expect(out).toMatch(/[▁▂▄▆▇█]{12} {2}T {2}20 min steady T · \d+\.\d km · \d+ min/);
    expect(out).toMatch(/^ +10 min E \+ 4 × 20 s R w\/40 s jg \+ 20 min T \+ 10 min E$/m);
    expect(out).toMatch(/^ +E \d:\d{2}–\d:\d{2}\/km · T \d:\d{2}\/km/m);
    expect(out).toContain('Week 8 [Phase IV (final quality)]');
  });

  it('is byte-identical across runs with STRIDE_NOW pinned', async () => {
    await planCommand({ demo: true, weeks: '8' });
    const a = output();
    logSpy.mockClear();
    await planCommand({ demo: true, weeks: '8' });
    expect(output()).toBe(a);
  });

  it('--week shows one week; --miles switches distances and paces', async () => {
    await planCommand({ demo: true, weeks: '8', week: '4', miles: true });
    const out = output();
    expect(out).toContain('Week 4 [Phase II (early quality)]');
    expect(out).not.toContain('Week 3 [');
    expect(out).not.toContain('Week 5 [');
    expect(out).toMatch(/Paces at VDOT 48\.4: .* \/mi$/m);
    expect(out).toMatch(/· \d+\.\d mi · \d+ min/);
    expect(out).not.toMatch(/\/km/);
    expect(out).toMatchSnapshot();
  });

  it('rejects a --week outside the plan', async () => {
    await planCommand({ demo: true, weeks: '4', week: '9' });
    expect(process.exitCode).toBe(1);
    process.exitCode = undefined;
    await planCommand({ demo: true, weeks: '4', week: 'x' });
    expect(process.exitCode).toBe(1);
  });

  it('--json stays the plan object (no rendered text)', async () => {
    await planCommand({ demo: true, json: true, weeks: '4', week: '2', miles: true });
    const parsed = JSON.parse(String(logSpy.mock.calls.at(-1)?.[0]));
    expect(Object.keys(parsed)).toEqual([
      'plan',
      'validation',
      'disclaimer',
      'flags',
      'seed',
      'goalAssessment',
    ]);
    expect(parsed.plan.weeks).toHaveLength(4);
  });

  it('--ics writes the calendar with step lines, byte-identical across runs', async () => {
    const file = path.join(os.tmpdir(), `stride-plan-print-${process.pid}-${Date.now()}.ics`);
    tmpDirs.push(file);
    await planCommand({ demo: true, weeks: '8', ics: file });
    const a = fs.readFileSync(file, 'utf8');
    await planCommand({ demo: true, weeks: '8', ics: file });
    expect(fs.readFileSync(file, 'utf8')).toBe(a);
    expect(a.replace(/\r\n /g, '')).toMatch(/Steps:\\nWarm-up: 10 min E @ /);
  });

  it('a legacy plan (no steps, no VDOT) still prints', () => {
    const plan = buildPlanSkeleton({
      profile: DEMO_PROFILE,
      goal: RaceGoal.parse({ distance: '10k', name: '10k' }),
      weeks: 2,
      startDate: '2026-03-02',
      planId: 'legacy',
      createdAt: '2026-03-01T00:00:00Z',
    });
    printPlan(plan, { valid: true, violations: [], repaired: false });
    const out = output();
    expect(out).toContain('10k │ 2 weeks · 2026-03-02 → 2026-03-15 │ No goal time');
    expect(out).not.toMatch(/^ {2}Phase/m);
    expect(out).not.toContain('Paces at VDOT');
    expect(out).toMatch(/Mon 03-02/);
    expect(out).toMatch(/\d:\d{2}\/km/);
  });
});
