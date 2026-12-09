import { type AthleteProfile, TimeTrial } from '@stride/schemas';
import { DEMO_PROFILE, demoHistory } from './fixtures';
import { demoRaceResults } from './races';
import { heatConditionsError } from './science/heat';
import { toDailyLoads } from './science/pmc';
import { fitnessSeed } from './science/seed';
import {
  type ResolveVdotInput,
  resolveCurrentVdot,
  type VdotResolution,
} from './science/vdot-resolver';
import type { LocalStore } from './store/index';

/**
 * PLAN-003: recording time trials and resolving the current VDOT from what a
 * surface (CLI, API) has: the store, or the bundled demo data. The rules live in
 * `science/vdot-resolver.ts`; this file only gathers the inputs.
 */

/** A stable id for a time trial: the same effort recorded twice gets the same id. */
export function timeTrialId(date: string, distanceM: number, timeSec: number): string {
  return `tt-${date}-${Math.round(distanceM)}m-${Math.round(timeSec)}s`;
}

/** A time trial as a surface receives it (date defaults to today). */
export interface TimeTrialEntry {
  date?: string;
  distanceM: number;
  timeSec: number;
  altitudeM?: number;
  tempC?: number;
  dewPointC?: number;
  note?: string;
}

/**
 * Validate a time-trial entry and build the stored record. Errors are plain
 * words for the CLI and the API: out-of-range distance or time, a date after
 * `todayKey`, or a dew point without a temperature (or above it).
 */
export function buildTimeTrial(
  entry: TimeTrialEntry,
  todayKey: string,
): { trial: TimeTrial } | { error: string } {
  const date = entry.date ?? todayKey;
  if (entry.dewPointC !== undefined && entry.tempC === undefined) {
    return { error: 'A dew point needs a temperature too.' };
  }
  if (entry.tempC !== undefined && entry.dewPointC !== undefined) {
    const heat = heatConditionsError(entry.tempC, entry.dewPointC);
    if (heat) return { error: heat };
  }
  const parsed = TimeTrial.safeParse({
    id: timeTrialId(date, entry.distanceM, entry.timeSec),
    date,
    distanceM: entry.distanceM,
    timeSec: entry.timeSec,
    ...(entry.altitudeM !== undefined ? { altitudeM: entry.altitudeM } : {}),
    ...(entry.tempC !== undefined ? { tempC: entry.tempC } : {}),
    ...(entry.dewPointC !== undefined ? { dewPointC: entry.dewPointC } : {}),
    ...(entry.note !== undefined ? { note: entry.note } : {}),
  });
  if (!parsed.success) {
    const detail = parsed.error.issues.map((i) => `${i.path.join('.')}: ${i.message}`).join('; ');
    return { error: `Invalid time trial — ${detail}` };
  }
  if (parsed.data.date > todayKey) {
    return { error: `A time trial cannot be dated after today (${todayKey}).` };
  }
  return { trial: parsed.data };
}

function profileInput(profile: AthleteProfile | null) {
  return profile?.vdot !== undefined
    ? { vdot: profile.vdot, updatedAt: profile.anchorsUpdatedAt ?? null }
    : null;
}

/** Demo resolver inputs: the bundled history's races, profile and loads, plus `timeTrials`. */
export function demoVdotInputs(nowIso: string, timeTrials: TimeTrial[] = []): ResolveVdotInput {
  const history = demoHistory();
  return {
    asOf: nowIso,
    races: demoRaceResults(nowIso),
    timeTrials,
    profile: profileInput(DEMO_PROFILE),
    trainingVdot: fitnessSeed(history, nowIso)?.vdot ?? null,
    dailyLoads: toDailyLoads(history, DEMO_PROFILE),
  };
}

/** Demo: the bundled history's races, profile and loads, plus `timeTrials` (none by default). */
export function demoCurrentVdot(nowIso: string, timeTrials: TimeTrial[] = []): VdotResolution {
  return resolveCurrentVdot(demoVdotInputs(nowIso, timeTrials));
}

/** Live resolver inputs: the store's resolved races, time trials, profile, daily loads and recent runs. */
export async function loadVdotInputs(store: LocalStore, nowIso: string): Promise<ResolveVdotInput> {
  const [races, timeTrials, profile, dailyLoads, activities] = await Promise.all([
    store.loadResolvedRaceResults(),
    store.loadTimeTrials(),
    store.loadProfile(),
    store.loadDailyLoads(),
    store.loadActivities(),
  ]);
  return {
    asOf: nowIso,
    races,
    timeTrials,
    profile: profileInput(profile),
    trainingVdot: fitnessSeed(activities, nowIso)?.vdot ?? null,
    dailyLoads,
  };
}

/** Live: the store's resolved races, time trials, profile, daily loads and recent runs. */
export async function loadCurrentVdot(store: LocalStore, nowIso: string): Promise<VdotResolution> {
  return resolveCurrentVdot(await loadVdotInputs(store, nowIso));
}
