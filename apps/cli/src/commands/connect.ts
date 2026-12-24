import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import http from 'node:http';
import {
  assertStravaConfigured,
  buildAuthorizeUrl,
  exchangeCodeForTokens,
  missingStravaScopes,
  StravaClient,
} from '@stride/core';
import { AthleteProfile } from '@stride/schemas';
import { getProfile, loadApp, todayIso } from '../app';
import { dim, errorMsg, info, success, warn } from '../ui';

/** Default time to wait for the browser OAuth round-trip before giving up. */
const DEFAULT_OAUTH_TIMEOUT_MS = 5 * 60_000;

function openBrowser(url: string): void {
  const [command, ...args] =
    process.platform === 'win32'
      ? ['cmd', '/c', 'start', '', url]
      : [process.platform === 'darwin' ? 'open' : 'xdg-open', url];
  try {
    const child = spawn(command, args, { detached: true, stdio: 'ignore' });
    // A missing program is an `error` event, not a throw: without a listener it
    // ends the process while it waits for the callback (#1038).
    child.on('error', () => {});
    child.unref();
  } catch {
    // If we can't open a browser, the user can copy the printed URL.
  }
}

/** The OAuth callback result: the code plus the `scope` Strava says was granted. */
export interface OAuthCallback {
  code: string;
  /** Comma-separated scopes the user actually granted (absent if Strava omitted it). */
  scope?: string;
}

/**
 * A user-facing warning when the granted scopes are narrower than Stride needs
 * (the Strava consent screen lets users untick scopes), else `null`.
 */
export function scopeWarning(granted: string | undefined): string | null {
  const missing = missingStravaScopes(granted);
  if (missing.length === 0) return null;
  return (
    `Strava did not grant the required scope(s): ${missing.join(', ')}. ` +
    'Sync will miss activities (including private runs). Re-run `stride connect` and ' +
    'keep "View data about your private activities" ticked.'
  );
}

export interface WaitForOAuthCodeOptions {
  /** Port to bind. Use `0` to let the OS pick a free port (see `onListening`). */
  port: number;
  /** Interface to bind. Defaults to loopback so the code isn't LAN-reachable. */
  host?: string;
  /** Only requests to this path are treated as the OAuth callback. */
  path?: string;
  /** The CSRF `state` value that must be echoed back by Strava. */
  state: string;
  /** How long to wait before rejecting with a timeout error. */
  timeoutMs?: number;
  /** Called once the server is listening, with the actually-bound address. */
  onListening?: (address: { port: number; host: string }) => void;
}

/**
 * Run a one-shot loopback HTTP server that captures the OAuth `code` Strava
 * redirects back to. Bound to `127.0.0.1` by default (never all interfaces),
 * enforces the CSRF `state` check, times out so the CLI can't hang forever, and
 * always closes the server (success, failure, or timeout) so no listener leaks.
 */
export function waitForOAuthCode(opts: WaitForOAuthCodeOptions): Promise<OAuthCallback> {
  const {
    port,
    host = '127.0.0.1',
    path = '/',
    state,
    timeoutMs = DEFAULT_OAUTH_TIMEOUT_MS,
    onListening,
  } = opts;

  return new Promise<OAuthCallback>((resolve, reject) => {
    let settled = false;
    const server = http.createServer();
    let timer: ReturnType<typeof setTimeout> | undefined;

    // Single exit path: stop the timer, close the server (so we never leak the
    // listener), then settle the promise exactly once.
    const settle = (err: Error | null, code?: string, scope?: string): void => {
      if (settled) return;
      settled = true;
      if (timer) clearTimeout(timer);
      server.close();
      if (err) reject(err);
      else resolve(scope === undefined ? { code: code ?? '' } : { code: code ?? '', scope });
    };

    server.on('request', (req, res) => {
      const reqUrl = new URL(req.url ?? '/', `http://${host}:${port}`);
      if (reqUrl.pathname !== path) {
        res.writeHead(404).end('Not found');
        return;
      }
      const returnedCode = reqUrl.searchParams.get('code');
      const returnedState = reqUrl.searchParams.get('state');
      const oauthError = reqUrl.searchParams.get('error');
      res.writeHead(200, { 'content-type': 'text/html', Connection: 'close' });
      if (oauthError || !returnedCode) {
        res.end('<h2>Stride: authorization failed.</h2><p>You can close this tab.</p>');
        settle(new Error(oauthError ?? 'No authorization code returned.'));
        return;
      }
      if (returnedState !== state) {
        res.end('<h2>Stride: state mismatch.</h2><p>Please try again.</p>');
        settle(new Error('OAuth state mismatch — aborting for safety.'));
        return;
      }
      res.end(
        '<h2>Stride connected ✓</h2><p>You can close this tab and return to the terminal.</p>',
      );
      settle(null, returnedCode, reqUrl.searchParams.get('scope') ?? undefined);
    });

    server.on('error', (err) => settle(err));

    timer = setTimeout(() => {
      settle(
        new Error(
          `Strava authorization timed out after ${Math.round(timeoutMs / 1000)}s — no callback ` +
            'received. Re-run `stride connect` to try again.',
        ),
      );
    }, timeoutMs);
    // Don't let a pending timeout keep the process alive on its own.
    timer.unref();

    server.listen(port, host, () => {
      const addr = server.address();
      const actualPort = typeof addr === 'object' && addr ? addr.port : port;
      onListening?.({ port: actualPort, host });
    });
  });
}

export async function connectCommand(): Promise<void> {
  const app = loadApp();
  try {
    assertStravaConfigured(app.config);
  } catch (err) {
    errorMsg((err as Error).message);
    return;
  }

  const redirect = new URL(app.config.strava.redirectUri);
  const port = Number(redirect.port || '80');
  const state = randomUUID();
  const authorizeUrl = buildAuthorizeUrl(app.config.strava, state);

  let code: string;
  let grantedScope: string | undefined;
  try {
    // Bind loopback only (127.0.0.1) so the OAuth code is never reachable from
    // the LAN, and time out rather than hang if the browser flow is abandoned.
    const result = await waitForOAuthCode({
      port,
      host: '127.0.0.1',
      path: redirect.pathname,
      state,
      onListening: () => {
        info('Opening Strava authorization in your browser…');
        dim(`If it doesn't open automatically, visit:\n  ${authorizeUrl}\n`);
        openBrowser(authorizeUrl);
      },
    });
    code = result.code;
    grantedScope = result.scope;
  } catch (err) {
    errorMsg((err as Error).message);
    return;
  }

  // Strava echoes the granted scopes on the callback; the user may have
  // unticked some on the consent screen. Warn loudly rather than sync silently
  // incomplete data.
  const missingScopeWarning = scopeWarning(grantedScope);
  if (missingScopeWarning) warn(missingScopeWarning);

  const tokens = await exchangeCodeForTokens(app.config.strava, code);
  await app.store.saveTokens(tokens);

  // Seed the profile from the athlete record (best-effort).
  try {
    const client = new StravaClient({
      config: app.config.strava,
      tokens,
      onTokensRefreshed: (t) => app.store.saveTokens(t),
    });
    const athlete = await client.getAthlete();
    const profile = await getProfile(app.store);
    await app.store.saveProfile(
      AthleteProfile.parse({
        ...profile,
        id: athlete.id ? String(athlete.id) : profile.id,
        name: athlete.firstname
          ? `${athlete.firstname} ${athlete.lastname ?? ''}`.trim()
          : profile.name,
        sex: athlete.sex === 'M' ? 'male' : athlete.sex === 'F' ? 'female' : profile.sex,
        weightKg: athlete.weight ?? profile.weightKg,
        updatedAt: todayIso(app.config),
      }),
    );
  } catch {
    // Non-fatal: profile can be filled in on sync.
  }

  success('Connected to Strava. Run `stride sync` to import your activities.');
}
