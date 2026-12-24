import { spawn } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { mkdtemp, rm } from 'node:fs/promises';
import http from 'node:http';
import type { AddressInfo } from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { LocalStore } from '@stride/core';
import { AthleteProfile } from '@stride/schemas';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { connectCommand } from '../src/commands/connect';

/** `stride connect` end to end: real callback server, fake browser and Strava. */

vi.mock('node:child_process', async (importOriginal) => ({
  ...(await importOriginal<typeof import('node:child_process')>()),
  spawn: vi.fn(),
}));

let dir: string;
let store: LocalStore;
let errSpy: ReturnType<typeof vi.spyOn>;
let logSpy: ReturnType<typeof vi.spyOn>;
const printed = (spy: ReturnType<typeof vi.spyOn>) => spy.mock.calls.flat().join('\n');

async function freePort(): Promise<number> {
  const server = http.createServer();
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;
  await new Promise((resolve) => server.close(resolve));
  return port;
}

/** Strava's token and athlete endpoints. */
function stubStrava(athlete: () => Response) {
  vi.stubGlobal('fetch', async (url: string | URL | Request) => {
    if (String(url).includes('/oauth/token')) {
      return Response.json({
        access_token: 'access',
        refresh_token: 'refresh',
        expires_at: 9_999_999_999,
      });
    }
    return athlete();
  });
}

/** What the athlete does with the authorize link: approve, granting `scope`. */
function approve(authorizeUrl: string, scope: string) {
  const link = new URL(authorizeUrl);
  const callback = new URL(link.searchParams.get('redirect_uri') ?? '');
  callback.hostname = '127.0.0.1';
  callback.searchParams.set('state', link.searchParams.get('state') ?? '');
  callback.searchParams.set('code', 'the-code');
  callback.searchParams.set('scope', scope);
  http.get(callback, (res) => res.resume());
}

/** The browser program: starts, or fails to the way a missing one does. */
function stubBrowser(scope: string, failure?: Error) {
  vi.mocked(spawn).mockImplementation(((_command: string, args: string[]) => {
    const child = Object.assign(new EventEmitter(), { unref: () => {} });
    setImmediate(() => {
      if (failure) child.emit('error', failure);
      approve(args.at(-1) ?? '', scope);
    });
    return child;
  }) as unknown as typeof spawn);
}

const ALL_SCOPES = 'read,activity:read_all';

beforeEach(async () => {
  dir = await mkdtemp(path.join(os.tmpdir(), 'stride-connect-'));
  store = new LocalStore(dir);
  vi.stubEnv('STRIDE_DATA_DIR', dir);
  vi.stubEnv('STRAVA_CLIENT_ID', '1');
  vi.stubEnv('STRAVA_CLIENT_SECRET', 'secret');
  vi.stubEnv('STRAVA_REDIRECT_URI', `http://localhost:${await freePort()}/callback`);
  logSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
  errSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
});

afterEach(async () => {
  process.exitCode = undefined;
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  await rm(dir, { recursive: true, force: true });
});

describe('stride connect', () => {
  it('without a browser program, still connects from the printed link (#1038)', async () => {
    stubStrava(() => Response.json({ id: 42, firstname: 'Sam', lastname: 'Lee', sex: 'F' }));
    stubBrowser(ALL_SCOPES, new Error('spawn xdg-open ENOENT'));
    await connectCommand();

    expect(printed(logSpy)).toContain('https://www.strava.com/oauth/authorize?');
    expect(printed(logSpy)).toContain('Connected to Strava');
    expect(await store.loadTokens()).toMatchObject({ accessToken: 'access' });
    expect(await store.loadProfile()).toMatchObject({ id: '42', name: 'Sam Lee', sex: 'female' });
    expect(process.exitCode).toBeUndefined();
  });

  it('warns when a needed scope was unticked, and keeps what the profile had', async () => {
    await store.saveProfile(AthleteProfile.parse({ vdot: 48, healthFlags: ['chest pain'] }));
    stubStrava(() => Response.json({ id: 42, firstname: 'Sam' }));
    stubBrowser('read');
    await connectCommand();

    expect(printed(logSpy) + printed(errSpy)).toContain('did not grant the required scope');
    expect(await store.loadProfile()).toMatchObject({
      name: 'Sam',
      vdot: 48,
      healthFlags: ['chest pain'],
    });
  });

  it('is connected even when the athlete record cannot be read', async () => {
    stubStrava(() => Response.json({ message: 'down' }, { status: 500 }));
    stubBrowser(ALL_SCOPES);
    await connectCommand();
    expect(await store.loadTokens()).toMatchObject({ refreshToken: 'refresh' });
    expect(await store.loadProfile()).toBeNull();
    expect(printed(logSpy)).toContain('Connected to Strava');
  });
});
