import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { DEMO_PROFILE, LocalStore } from '@stride/core';
import { PacesView } from '@stride/schemas';
import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { pacesCommand } from '../src/commands/paces';

// Same isolation as predict.test.ts: a throwaway data dir and a pinned clock.
const tmpDirs: string[] = [];
let logSpy: ReturnType<typeof vi.spyOn>;
let dir: string;

beforeEach(() => {
  dir = path.join(
    os.tmpdir(),
    `stride-cli-paces-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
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

/** SGR colour codes (ESC [ ... m), stripped so the layout can be asserted. */
const ANSI = new RegExp(`${String.fromCharCode(27)}\\[[0-9;]*m`, 'g');
const output = (): string =>
  logSpy.mock.calls.map((c: unknown[]) => String(c[0]).replace(ANSI, '')).join('\n');

describe('pacesCommand (PLAN-044)', () => {
  it('--json prints the schema-valid ladder and provenance', async () => {
    await pacesCommand({ demo: true, json: true });
    const view = PacesView.parse(JSON.parse(String(logSpy.mock.calls.at(-1)?.[0])));
    expect(view.vdot).toBe(48.4);
    expect(view.ladder?.lanes.map((l) => l.zone)).toEqual(['E', 'M', 'T', 'I', 'R']);
    expect(view.provenance?.summary).toBe('VDOT 48.4 from a 5k race, 20:30, 26 days ago');
  });

  it('prints an aligned table: letter, name, /km and /400 m, then the provenance', async () => {
    await pacesCommand({ demo: true });
    const out = output();
    expect(out).toContain('Training paces (Daniels)');
    expect(out).toContain('pace /km');
    expect(out).toContain('per 400 m');
    const rows = out.split('\n').filter((l) => /^ {2}[EMTIR] {2}/.test(l));
    expect(rows).toHaveLength(5);
    expect(rows[0]).toMatch(/E {2}Easy +\d:\d\d–\d:\d\d +\d:\d\d–\d:\d\d$/);
    // Right-aligned columns: every row ends at the same width.
    expect(new Set(rows.map((r) => r.length)).size).toBe(1);
    expect(out).toContain('VDOT 48.4 from a 5k race, 20:30, 26 days ago (fresh)');
    expect(out).toMatch(/Why this pace\? \S+daniels\.md#paces/);
  });

  it('--miles prints per-mile paces', async () => {
    await pacesCommand({ demo: true, miles: true });
    expect(output()).toContain('pace /mi');
  });

  it('is byte-identical across two runs with STRIDE_NOW pinned', async () => {
    await pacesCommand({ demo: true });
    const a = output();
    logSpy.mockClear();
    await pacesCommand({ demo: true });
    expect(output()).toBe(a);
  });

  it('live with no data: the reason and the time-trial hint', async () => {
    await pacesCommand({});
    const out = output();
    expect(out).toContain('No current VDOT yet');
    expect(out).toContain('stride time-trial add');
  });

  it('live with a stale profile VDOT: warns and points at a time trial, writes nothing', async () => {
    const store = new LocalStore(dir);
    await store.saveProfile({ ...DEMO_PROFILE, vdot: 50, updatedAt: '2026-03-01' });
    const before = fs.readdirSync(dir).sort();
    await pacesCommand({});
    const out = output();
    expect(out).toContain('VDOT 50.0 from your profile');
    expect(out).toMatch(/\((stale|expired)\)/);
    expect(out).toContain('Log a time trial');
    expect(fs.readdirSync(dir).sort()).toEqual(before);
  });
});
