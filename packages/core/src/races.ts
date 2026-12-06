import type { RaceOverride, RaceVerdict, ResolvedRaceResult } from '@stride/schemas';
import { DEMO_PROFILE, demoActivity, demoHistory } from './fixtures';
import {
  detectRaceResults,
  resolveRaceResults,
  STANDARD_DISTANCE_TOLERANCE,
  STANDARD_RACE_DISTANCES,
} from './science/race';
import type { LocalStore } from './store/index';

/**
 * Race surfaces (RACE-012): the one shape the CLI, API, MCP and web read.
 * Everything here is a projection of RACE-011's durable race results (or, in
 * demo mode, of the scorer run over the bundled demo history); nothing is
 * computed beyond labelling and ordering.
 */

/** A resolved race result plus its standard-distance label, for display. */
export interface RaceEntry extends ResolvedRaceResult {
  /** e.g. `5k`, `half marathon`; null when the distance is not a standard one. */
  distanceLabel: string | null;
}

/** Races (final verdict) and near-miss candidates, each newest first. */
export interface RaceList {
  races: RaceEntry[];
  candidates: RaceEntry[];
}

/** The standard race distance within ±2% of `meters`, or null. */
export function standardDistanceLabel(meters: number): string | null {
  let best: { label: string; err: number } | null = null;
  for (const d of STANDARD_RACE_DISTANCES) {
    const err = Math.abs(meters - d.meters) / d.meters;
    if (err <= STANDARD_DISTANCE_TOLERANCE && (!best || err < best.err)) {
      best = { label: d.label, err };
    }
  }
  return best?.label ?? null;
}

/** Split resolved results into races and candidates, newest first, with labels. */
export function toRaceList(results: ResolvedRaceResult[]): RaceList {
  const entries = results
    .map((r) => ({ ...r, distanceLabel: standardDistanceLabel(r.distance) }))
    .sort(
      (a, b) => b.startDate.localeCompare(a.startDate) || a.activityId.localeCompare(b.activityId),
    );
  return {
    races: entries.filter((e) => e.isRace),
    candidates: entries.filter((e) => !e.isRace),
  };
}

/**
 * Demo race results: the RACE-011 scorer over the bundled demo history, with
 * optional IN-MEMORY overrides (demo is read-only; nothing is ever stored).
 * `nowIso` stamps `detectedAt`/`setAt`, so a pinned clock gives identical bytes.
 */
export function demoRaceResults(
  nowIso: string,
  overrides: Array<{ activityId: string; verdict: RaceVerdict }> = [],
): ResolvedRaceResult[] {
  const results = detectRaceResults(
    [...demoHistory(), demoActivity()],
    { profile: DEMO_PROFILE },
    nowIso,
  );
  const applied: RaceOverride[] = overrides.map((o) => ({ ...o, setAt: nowIso }));
  return resolveRaceResults(results, applied);
}

/** The race list for a request: the demo scorer output, or the store's durable results. */
export async function loadRaceList(
  source: { demo: true; nowIso: string } | { demo: false; store: LocalStore },
): Promise<RaceList> {
  return toRaceList(
    source.demo ? demoRaceResults(source.nowIso) : await source.store.loadResolvedRaceResults(),
  );
}

/** Find one entry by activity id across races and candidates. */
export function findRaceEntry(list: RaceList, activityId: string): RaceEntry | undefined {
  return [...list.races, ...list.candidates].find((e) => e.activityId === activityId);
}

/**
 * Derived race facts for the coach (`get_races`): numbers and labels only.
 * The activity name and the free-text reasons are deliberately left out:
 * compute-in-code, reason-in-LLM, and the Strava policy limits on AI use of
 * Strava content (the coach gets a derived record, never the activity).
 */
export interface CoachRaceFact {
  activityId: string;
  date: string;
  distanceLabel: string | null;
  distanceKm: number;
  movingTimeSec: number;
  vdot: number;
  score: number;
  decidedBy: 'scorer' | 'user';
}

export function coachRaceFacts(list: RaceList): {
  races: CoachRaceFact[];
  candidateCount: number;
} {
  return {
    races: list.races.map((r) => ({
      activityId: r.activityId,
      date: r.date,
      distanceLabel: r.distanceLabel,
      distanceKm: Math.round(r.distance) / 1000,
      movingTimeSec: r.movingTime,
      vdot: r.vdot,
      score: r.score,
      decidedBy: r.decidedBy,
    })),
    candidateCount: list.candidates.length,
  };
}
