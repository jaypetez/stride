import type { PacesLadder, PacesProvenance, PacesView, Units } from '@stride/schemas';
import { toDateKey } from '../science/dates';
import { formatRaceTime } from '../science/predictions';
import { standardDistanceLabel } from '../science/race';
import {
  type ResolveVdotInput,
  resolveCurrentVdot,
  type VdotResolution,
  type VdotSource,
} from '../science/vdot-resolver';
import { paceLadder, type VisualZone } from './plan-visuals';

/**
 * PLAN-044: the pace ladder view every surface renders (API `GET /paces`, CLI
 * `stride paces`, the web "Paces" card). It only gathers: the current VDOT and
 * its provenance come from `resolveCurrentVdot` (PLAN-003), the five lanes and
 * their per-400 m splits from `paceLadder` (PLAN-040). Nothing here is a new
 * pace calculation; the strings are formatted once so every surface reads the
 * same words. Read-only.
 */

/** The methods page the "why this pace?" links open (PLAN-042). */
export const DANIELS_DOCS_URL =
  'https://github.com/jaypetez/stride/blob/main/docs/science/daniels.md';
/** "Why this pace?": the training-paces section of the methods page. */
export const PACES_DOCS_URL = `${DANIELS_DOCS_URL}#paces`;
/** "Where does my VDOT come from?": the VDOT section of the methods page. */
export const VDOT_DOCS_URL = `${DANIELS_DOCS_URL}#vdot`;
/** The PLAN-003 entry point for a fresher VDOT: a solo time trial. */
export const TIME_TRIAL_HINT = 'stride time-trial add --distance <m> --time <m:ss>';

/** Daniels' names for the five paces (DRF4 ch. 4), slow to fast. */
export const ZONE_NAME: Readonly<Record<VisualZone, string>> = {
  E: 'Easy',
  M: 'Marathon',
  T: 'Threshold',
  I: 'Interval',
  R: 'Repetition',
};

/** "today", "1 day ago", "26 days ago". */
export function ageWords(ageDays: number): string {
  if (ageDays <= 0) return 'today';
  return ageDays === 1 ? '1 day ago' : `${ageDays} days ago`;
}

function distanceWords(distanceM: number | null, label: string | null): string | null {
  if (label) return label;
  if (distanceM === null) return null;
  return `${(distanceM / 1000).toFixed(1)} km`;
}

function sourceWords(
  source: VdotSource,
  distance: string | null,
): { plate: string; sentence: string } {
  switch (source) {
    case 'race':
      return {
        plate: distance ? `from ${distance} race` : 'from a race',
        sentence: distance ? `from a ${distance} race` : 'from a race',
      };
    case 'time_trial':
      return {
        plate: distance ? `from ${distance} time trial` : 'from a time trial',
        sentence: distance ? `from a ${distance} time trial` : 'from a time trial',
      };
    case 'profile':
      return { plate: 'from your profile', sentence: 'from your profile' };
    case 'training':
      return { plate: 'from training runs', sentence: 'estimated from training runs' };
  }
}

/**
 * The provenance of a resolution: the used candidate's date, distance and time,
 * the source race's Strava id (when the race came from Strava) and the words.
 */
export function pacesProvenance(
  r: VdotResolution,
  races: ResolveVdotInput['races'] = [],
): PacesProvenance | null {
  if (r.vdot === null || r.source === null || r.sourceRef === null || r.freshness === null) {
    return null;
  }
  const used = r.candidates.find((c) => c.used);
  const distanceM = used?.distanceM ?? null;
  const timeSec = used?.timeSec ?? null;
  const distanceLabel = distanceM === null ? null : standardDistanceLabel(distanceM);
  const race =
    r.source === 'race' ? (races ?? []).find((x) => x.activityId === r.sourceRef) : undefined;
  const stravaActivityId =
    race && (race as { source?: string }).source === 'strava' ? race.activityId : null;
  const words = sourceWords(r.source, distanceWords(distanceM, distanceLabel));
  const time = timeSec !== null && r.source !== 'profile' ? formatRaceTime(timeSec) : null;
  const age = r.ageDays === null ? null : ageWords(r.ageDays);
  const vdot = r.vdot.toFixed(1);
  const summary = [`VDOT ${vdot} ${words.sentence}`, time, age].filter(Boolean).join(', ');
  return {
    vdot: r.vdot,
    raw: r.raw ?? r.vdot,
    source: r.source,
    sourceRef: r.sourceRef,
    date: used?.date ?? null,
    ageDays: r.ageDays,
    freshness: r.freshness,
    underestimate: r.underestimate,
    distanceM,
    timeSec,
    distanceLabel,
    adjustments: r.adjustments.filter((a) => a.applied),
    stravaActivityId,
    summary,
    plate: [`VDOT ${vdot}`, words.plate, ...(age ? [age] : [])],
  };
}

/** The ladder with each lane's Daniels name. */
export function pacesLadder(vdot: number, units: Units): PacesLadder {
  const ladder = paceLadder(vdot, units);
  return { ...ladder, lanes: ladder.lanes.map((l) => ({ ...l, name: ZONE_NAME[l.zone] })) };
}

/** Combine resolver inputs and units into the view. */
export function pacesView(inputs: ResolveVdotInput, units: Units): PacesView {
  const resolution = resolveCurrentVdot(inputs);
  const provenance = pacesProvenance(resolution, inputs.races);
  const base = {
    asOf: toDateKey(inputs.asOf),
    units,
    vdot: resolution.vdot,
    provenance,
    links: { paces: PACES_DOCS_URL, vdot: VDOT_DOCS_URL },
    timeTrialHint: TIME_TRIAL_HINT,
  };
  if (resolution.vdot === null) {
    return {
      ...base,
      ladder: null,
      reason:
        'No current VDOT yet: race a standard distance, log a time trial or set a VDOT in your profile.',
    };
  }
  return { ...base, ladder: pacesLadder(resolution.vdot, units) };
}
