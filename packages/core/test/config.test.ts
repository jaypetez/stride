import os from 'node:os';
import path from 'node:path';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  expandHome,
  isLoopbackHost,
  loadConfig,
  localCreatedAt,
  localOffsetIso,
  localTodayKey,
  localWallClockIso,
  resolveLocalNowIso,
  resolveNowIso,
} from '../src/config';

const HOME = os.homedir();

describe('expandHome', () => {
  it('expands a bare ~ to the home directory', () => {
    expect(expandHome('~')).toBe(HOME);
    expect(expandHome('~/')).toBe(HOME);
  });

  it('expands a leading ~/ segment', () => {
    expect(expandHome('~/.stride')).toBe(path.join(HOME, '.stride'));
    expect(expandHome('~/data/store')).toBe(path.join(HOME, 'data', 'store'));
  });

  it('expands $HOME and the brace form of HOME', () => {
    // Built by concatenation so the source has no literal `${...}` placeholder.
    const braced = `$${'{HOME}'}`; // the runtime string "${HOME}"
    expect(expandHome('$HOME/.stride')).toBe(`${HOME}/.stride`);
    expect(expandHome(`${braced}/data`)).toBe(`${HOME}/data`);
  });

  it('expands %USERPROFILE% (Windows-style)', () => {
    const out = expandHome('%USERPROFILE%/stride');
    expect(out).toContain(HOME);
    expect(out).not.toContain('%USERPROFILE%');
  });

  it('leaves absolute and relative paths without home markers untouched', () => {
    expect(expandHome('.stride')).toBe('.stride');
    expect(expandHome('/var/lib/stride')).toBe('/var/lib/stride');
  });

  it('does not expand $HOME when it is only a prefix of a longer name', () => {
    expect(expandHome('$HOMER/x')).toBe('$HOMER/x');
  });
});

describe('loadConfig', () => {
  it('applies expandHome to STRIDE_DATA_DIR', () => {
    const config = loadConfig({ STRIDE_DATA_DIR: '~/.stride' });
    expect(config.dataDir).toBe(path.join(HOME, '.stride'));
    expect(config.dataDir.startsWith('~')).toBe(false);
  });

  it('defaults dataDir to .stride (relative, unexpanded)', () => {
    expect(loadConfig({}).dataDir).toBe('.stride');
  });

  it('defaults webOrigin to the web UI origin and honors STRIDE_WEB_ORIGIN', () => {
    expect(loadConfig({}).webOrigin).toBe('http://localhost:5173');
    expect(loadConfig({ STRIDE_WEB_ORIGIN: 'https://stride.example' }).webOrigin).toBe(
      'https://stride.example',
    );
  });

  it('binds the API to loopback by default and honors STRIDE_API_HOST', () => {
    expect(loadConfig({}).apiHost).toBe('127.0.0.1');
    expect(loadConfig({ STRIDE_API_HOST: '0.0.0.0' }).apiHost).toBe('0.0.0.0');
    expect(loadConfig({ STRIDE_API_HOST: '  ' }).apiHost).toBe('127.0.0.1');
  });

  it('reads an optional API bearer token and extra allowed hosts', () => {
    expect(loadConfig({}).apiToken).toBeUndefined();
    expect(loadConfig({ STRIDE_API_TOKEN: '' }).apiToken).toBeUndefined();
    expect(loadConfig({ STRIDE_API_TOKEN: 's3cret' }).apiToken).toBe('s3cret');
    expect(loadConfig({}).apiAllowedHosts).toEqual([]);
    expect(
      loadConfig({ STRIDE_API_ALLOWED_HOSTS: '192.168.1.5, Stride.Lan ,' }).apiAllowedHosts,
    ).toEqual(['192.168.1.5', 'stride.lan']);
  });
});

describe('isLoopbackHost', () => {
  it('accepts loopback names and addresses', () => {
    for (const h of [
      'localhost',
      'LOCALHOST',
      'app.localhost',
      '127.0.0.1',
      '127.1.2.3',
      '::1',
      '[::1]',
    ])
      expect(isLoopbackHost(h), h).toBe(true);
  });

  it('rejects LAN, wildcard and public names', () => {
    for (const h of [
      '0.0.0.0',
      '::',
      '192.168.1.5',
      'evil.example',
      'localhost.evil.example',
      '127.0.0.1.evil.example',
    ])
      expect(isLoopbackHost(h), h).toBe(false);
  });
});

describe('local today (#864)', () => {
  const originalTz = process.env.TZ;
  afterEach(() => {
    vi.useRealTimers();
    if (originalTz === undefined) delete process.env.TZ;
    else process.env.TZ = originalTz;
  });

  function at(tz: string, utcIso: string) {
    process.env.TZ = tz;
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(utcIso));
  }

  it('west of UTC in the evening: today is the local day, not the UTC one', () => {
    at('America/Los_Angeles', '2026-07-07T03:00:00Z'); // 20:00 PDT on 6 July
    const config = loadConfig({});
    expect(localWallClockIso()).toBe('2026-07-06T20:00:00.000Z');
    expect(resolveLocalNowIso(config)).toBe('2026-07-06T20:00:00.000Z');
    expect(localTodayKey(config)).toBe('2026-07-06');
    // Timestamps stay true UTC.
    expect(resolveNowIso(config)).toBe('2026-07-07T03:00:00.000Z');
  });

  it('east of UTC in the morning: today is the local day', () => {
    at('Pacific/Auckland', '2026-07-08T20:00:00Z'); // 08:00 NZST on 9 July
    const config = loadConfig({});
    expect(resolveLocalNowIso(config)).toBe('2026-07-09T08:00:00.000Z');
    expect(localTodayKey(config)).toBe('2026-07-09');
  });

  it('localOffsetIso is the true instant, written on the local day (#1181)', () => {
    at('America/Los_Angeles', '2026-12-11T06:00:00Z'); // 22:00 PST on 10 December
    expect(localOffsetIso()).toBe('2026-12-10T22:00:00.000-08:00');
    expect(Date.parse(localOffsetIso())).toBe(Date.now());
    at('Pacific/Auckland', '2026-12-09T17:00:00Z'); // 06:00 NZDT on 10 December
    expect(localOffsetIso()).toBe('2026-12-10T06:00:00.000+13:00');
    expect(Date.parse(localOffsetIso())).toBe(Date.now());
    at('UTC', '2026-12-09T17:00:00Z');
    expect(localOffsetIso()).toBe('2026-12-09T17:00:00.000Z');
  });

  it('localCreatedAt re-dates a plan stored in UTC only to an earlier day', () => {
    process.env.TZ = 'America/Los_Angeles';
    expect(localCreatedAt('2026-12-11T06:00:00.000Z')).toBe('2026-12-10T22:00:00.000-08:00');
    expect(localCreatedAt('2026-12-10T20:00:00.000Z')).toBe('2026-12-10T20:00:00.000Z');
    expect(localCreatedAt('2026-12-11T06:00:00+13:00')).toBe('2026-12-11T06:00:00+13:00');
    expect(localCreatedAt('not a time')).toBe('not a time');
    process.env.TZ = 'Pacific/Auckland';
    expect(localCreatedAt('2026-12-09T17:00:00.000Z')).toBe('2026-12-09T17:00:00.000Z');
  });

  it('localCreatedAt leaves a plan alone under a pinned STRIDE_NOW, in any zone', () => {
    const pinned = loadConfig({ STRIDE_NOW: '2026-12-11T02:00:00Z' });
    for (const tz of ['America/Los_Angeles', 'UTC', 'Pacific/Auckland']) {
      process.env.TZ = tz;
      expect(localCreatedAt('2026-12-11T02:00:00Z', pinned), tz).toBe('2026-12-11T02:00:00Z');
    }
    process.env.TZ = 'America/Los_Angeles';
    expect(localCreatedAt('2026-12-11T02:00:00Z', loadConfig({})).slice(0, 10)).toBe('2026-12-10');
  });

  it('a pinned STRIDE_NOW is used unchanged (deterministic)', () => {
    at('Pacific/Auckland', '2026-07-08T20:00:00Z');
    const config = loadConfig({ STRIDE_NOW: '2026-07-01T23:30:00Z' });
    expect(resolveLocalNowIso(config)).toBe('2026-07-01T23:30:00Z');
    expect(localTodayKey(config)).toBe('2026-07-01');
  });
});
