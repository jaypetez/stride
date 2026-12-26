import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { LocalStore, type SyncResult, syncStrava } from '@stride/core';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { syncCommand } from '../src/commands/sync';

/** What `stride sync` asks core for, and what it tells the athlete and the shell. */

vi.mock('@stride/core', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@stride/core')>()),
  syncStrava: vi.fn(),
}));

const RESULT: SyncResult = {
  fetched: 12,
  enriched: 5,
  total: 9,
  pruned: 0,
  mode: 'incremental',
  daysUpdated: 7,
  deleted: 0,
  shoes: 0,
  races: 0,
  newPrs: [],
};

/** A checkpoint run with only what the command prints. */
const checkpoint = (run: object, reason: string, extra: object = {}) =>
  ({ ...run, checkpoint: { action: 'none', reason, ...extra } }) as unknown as NonNullable<
    SyncResult['planCheckpoint']
  >;

let dir: string;
let out: string[];

beforeEach(async () => {
  dir = await mkdtemp(path.join(os.tmpdir(), 'stride-cli-sync-'));
  vi.stubEnv('STRIDE_DATA_DIR', dir);
  vi.stubEnv('STRAVA_CLIENT_ID', '1');
  vi.stubEnv('STRAVA_CLIENT_SECRET', 'secret');
  out = [];
  for (const method of ['log', 'error', 'warn'] as const) {
    vi.spyOn(console, method).mockImplementation((...args) => void out.push(args.join(' ')));
  }
  vi.mocked(syncStrava).mockReset().mockResolvedValue(RESULT);
});

afterEach(async () => {
  process.exitCode = undefined;
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  await rm(dir, { recursive: true, force: true });
});

const request = () => vi.mocked(syncStrava).mock.lastCall?.[0];

describe('stride sync: the request', () => {
  it('syncs the configured store with the default budget', async () => {
    await syncCommand({});
    expect(request()).toMatchObject({ enrichCount: 15 });
    expect(request()?.pages).toBeUndefined();
    expect(request()?.store).toBeInstanceOf(LocalStore);
    expect(request()?.store.dir).toBe(dir);
  });

  it('passes the flags on', async () => {
    await syncCommand({ pages: '3', full: true, rebuild: true, backfill: true, reconcile: true });
    expect(request()).toMatchObject({
      pages: 3,
      enrichCount: 30,
      rebuild: true,
      backfill: true,
      reconcile: true,
    });
  });

  it.each(['0', '-1', 'many'])('refuses --pages %s without calling Strava', async (pages) => {
    await syncCommand({ pages });
    expect(out.join('\n')).toContain(`Invalid --pages "${pages}"`);
    expect(process.exitCode).toBe(1);
    expect(syncStrava).not.toHaveBeenCalled();
  });
});

describe('stride sync: the report', () => {
  it('a plain sync says what was stored and nothing else', async () => {
    await syncCommand({});
    const text = out.join('\n');
    expect(text).toContain('Synced 12 activities (5 with streams) in incremental mode.');
    expect(text).toContain('9 raw stored · 7 load-days updated.');
    expect(text).not.toMatch(/Pruned|Reconciled|record|checkpoint|Shoe|Rate limit/);
    expect(process.exitCode).toBeUndefined();
  });

  it('reports pruned and deleted runs, records, shoes and the rate limit', async () => {
    vi.mocked(syncStrava).mockResolvedValue({
      ...RESULT,
      pruned: 2,
      deleted: 1,
      shoes: 3,
      newPrs: ['5k', '10k'],
      rateLimit: { shortUsage: 20, shortLimit: 200, dailyUsage: 40, dailyLimit: 2000 },
    });
    await syncCommand({});
    const text = out.join('\n');
    expect(text).toContain('Pruned 2 Strava activities past the 7-day cache limit.');
    expect(text).toContain('Reconciled 1 activities deleted on Strava.');
    expect(text).toContain('New personal record: 5k, 10k.');
    expect(text).toContain('Shoe ledger: 3 shoes');
    expect(text).toContain('Rate limit: 20/200 (15 min) · 40/2000 (day).');
  });

  it('says when the plan was re-paced, refused or waits', async () => {
    const cases = [
      [
        checkpoint({ applied: true, revision: 3 }, 'VDOT 48 to 49.'),
        /49\. Plan re-paced.*revision 3/,
      ],
      [checkpoint({ applied: false, error: 'plan is over' }, 'x'), /not applied: plan is over/],
      [
        checkpoint({ applied: false, eased: true, revision: 4 }, 'VDOT 48 to 49.'),
        /^(?!.*(VDOT|re-paced)).*made easier for now.*paces stay the same \(revision 4\)/s,
      ],
      [
        checkpoint({ applied: false }, 'Wait a week.', { deferredUntil: '2026-07-20' }),
        /VDOT checkpoint: Wait a week\./,
      ],
    ] as const;
    for (const [planCheckpoint, message] of cases) {
      out.length = 0;
      vi.mocked(syncStrava).mockResolvedValue({ ...RESULT, planCheckpoint });
      await syncCommand({});
      expect(out.join('\n')).toMatch(message);
    }
  });

  it('warns when the rate limit cut the sync short, but still succeeds', async () => {
    vi.mocked(syncStrava).mockImplementation(async (params) => {
      params.onRateLimit?.();
      return RESULT;
    });
    await syncCommand({});
    expect(out.join('\n')).toContain('Hit Strava rate limit; stopping early');
    expect(process.exitCode).toBeUndefined();
  });

  it('a failed sync exits non-zero with the reason', async () => {
    vi.mocked(syncStrava).mockRejectedValue(new Error('A Strava sync is already in progress.'));
    await syncCommand({});
    expect(out.join('\n')).toContain('Sync failed: A Strava sync is already in progress.');
    expect(process.exitCode).toBe(1);
  });
});
