import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { LocalStore } from '@stride/core';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { profileCommand } from '../src/commands/profile';

const { confirm } = vi.hoisted(() => ({ confirm: vi.fn() }));
vi.mock('@clack/prompts', () => ({
  confirm,
  isCancel: () => false,
  intro: vi.fn(),
  outro: vi.fn(),
  cancel: vi.fn(),
}));

let dir: string;
const stdinTty = process.stdin.isTTY;

beforeEach(async () => {
  dir = await mkdtemp(path.join(os.tmpdir(), 'stride-screen-'));
  vi.stubEnv('STRIDE_DATA_DIR', dir);
  vi.spyOn(console, 'log').mockImplementation(() => {});
  process.stdin.isTTY = true;
});

afterEach(async () => {
  process.stdin.isTTY = stdinTty;
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  await rm(dir, { recursive: true, force: true });
});

it('keeps anchors a sync saved while the PAR-Q questions were being answered (#1015)', async () => {
  const store = new LocalStore(dir);
  let asked = 0;
  confirm.mockImplementation(async () => {
    asked++;
    if (asked === 3) await store.updateProfile((p) => ({ ...p, vdot: 48, lthr: 170 }));
    return asked === 1; // yes to the first question only
  });

  await profileCommand({ screen: true });

  expect(asked).toBe(7);
  const profile = await store.loadProfile();
  expect(profile).toMatchObject({ vdot: 48, lthr: 170, medicalClearance: false });
  expect(profile?.healthFlags).toHaveLength(1);
});
