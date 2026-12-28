import {
  type AppState,
  type CoachDeps,
  demoNowIso,
  type KeptCheckIn,
  type LocalStore,
  loadAppState,
  rememberNote,
  resolveLocalNowIso,
  resolveNowIso,
  type StrideConfig,
} from '@stride/core';
import { type Activity, AthleteProfile } from '@stride/schemas';

export type App = AppState;

/**
 * Load env, the VALIDATED config (a bad STRIDE_NOW / STRIDE_API_PORT throws a
 * clear `ConfigError`), the local store, and (if configured) the Claude client.
 */
export function loadApp(): App {
  return loadAppState();
}

export async function getProfile(store: LocalStore): Promise<AthleteProfile> {
  return (await store.loadProfile()) ?? AthleteProfile.parse({});
}

export function mostRecent(activities: Activity[]): Activity | undefined {
  return [...activities].sort((a, b) => b.startDate.localeCompare(a.startDate))[0];
}

/** UTC timestamp clock (ISO) for `updatedAt`/`setAt`. Fixed via STRIDE_NOW when set, else real now. */
export function todayIso(config: StrideConfig): string {
  return resolveNowIso(config);
}

/** Today's date key: the athlete's LOCAL day, as activity and session dates are (#864). */
export function todayKey(config: StrideConfig): string {
  return resolveLocalNowIso(config).slice(0, 10);
}

/**
 * Reference clock for deciding which day is today: in demo mode the demo
 * "today" (anchored to the bundled history unless STRIDE_NOW/--now pins it),
 * else STRIDE_NOW or this machine's local wall clock (`resolveLocalNowIso`).
 */
export function refNowIso(config: StrideConfig, demo: boolean | undefined): string {
  return demo ? demoNowIso(config.now) : resolveLocalNowIso(config);
}

/** Coach dependencies, including a fixed clock when STRIDE_NOW is set. */
export function coachDeps(app: App): CoachDeps {
  return {
    llm: app.llm,
    models: app.config.models,
    nowIso: app.config.now ? () => resolveNowIso(app.config) : undefined,
  };
}

/**
 * Keep the illness a live `--note` tells of (#1279) and return what holds now;
 * null in demo mode, which reads and writes nothing.
 */
export function keptFor(
  app: App,
  opts: { demo?: boolean; note?: string },
): Promise<KeptCheckIn | null> {
  if (opts.demo) return Promise.resolve(null);
  return rememberNote(app.store, opts.note, refNowIso(app.config, false));
}
