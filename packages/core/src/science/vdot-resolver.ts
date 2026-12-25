import type { DailyLoad, RaceResult, TimeTrial } from '@stride/schemas';
import { detrainingFactor, normalizeVdotForConditions } from './daniels-adjust';
import { addDays, daysBetween, toDateKey } from './dates';
import { vdotFromEffort } from './vdot';

/**
 * PLAN-003: one authoritative "current VDOT" with provenance.
 *
 * Stride had four definitions of current fitness (profile anchor, race
 * recalibration, plan seed, predictions). New PLAN features read this resolver
 * instead; PLAN-004 and PLAN-005 later route the older paths through it. Every
 * number here is computed in code; the result says where the VDOT came from,
 * how old it is, what adjusted it and why every other candidate was not used.
 *
 * Source: Jack Daniels, *Daniels' Running Formula*, 4th edition (DRF4),
 * ch. 2, 5, 9, 10 and 16. Daniels says only "recent" and "current"; every
 * window below is a named engineering default.
 *
 * Lab VO2max is never an input (DRF4 ch. 5: VDOT is what races say, not what a
 * treadmill test says).
 */

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

/**
 * Shortest effort distance that gives a VDOT, metres. DRF4 ch. 5, Table 5.1
 * starts at 1500 m.
 */
export const VDOT_MIN_DISTANCE_M = 1500;
/**
 * Longest effort distance that gives a VDOT, metres. Engineering default: the
 * marathon (the end of DRF4 ch. 5, Table 5.1) plus a 5% GPS overrun.
 */
export const VDOT_MAX_DISTANCE_M = 44_300;
/**
 * Shortest effort that gives a VDOT, seconds (3.5 min). Engineering default:
 * below 3.5 min the Daniels-Gilbert %VO2max curve is extrapolating.
 */
export const VDOT_MIN_DURATION_SEC = 210;
/** Longest effort that gives a VDOT, seconds (300 min). Engineering default. */
export const VDOT_MAX_DURATION_SEC = 18_000;

/**
 * A source this many days old or newer has full weight (`fresh`). Engineering
 * default (DRF4 ch. 16 asks only for a "recent" race): 8 weeks, the window
 * race recalibration and the plan seed already use.
 */
export const VDOT_FRESH_MAX_DAYS = 56;
/**
 * A source older than {@link VDOT_FRESH_MAX_DAYS} and up to this many days is
 * `stale`; older is `expired` and used only when nothing else exists.
 * Engineering default (DRF4 ch. 16: with no recent race "make a conservative
 * estimate"): 16 weeks, twice the fresh window.
 */
export const VDOT_STALE_MAX_DAYS = 112;

/** A goal this long or longer is a marathon goal (metres). */
export const VDOT_MARATHON_GOAL_MIN_M = 42_195;
/**
 * For a marathon goal, sources at least this long are preferred when any
 * exist. DRF4 ch. 16: "a race distance of at least 10K. The longer and more
 * recent the race, the better." 10 km less a 1% GPS tolerance (the tolerance is
 * an engineering default).
 */
export const VDOT_MARATHON_SOURCE_MIN_M = 9_900;

/**
 * A gap with no logged training of at least this many days lowers VDOT by
 * DRF4 ch. 9, Table 9.1 (`detrainingFactor`, which is 1 up to 5 days).
 */
export const VDOT_BREAK_MIN_DAYS = 6;

// ---------------------------------------------------------------------------
// Types
// ---------------------------------------------------------------------------

/** Where a current VDOT came from, most trusted first. */
export type VdotSource = 'race' | 'time_trial' | 'profile' | 'training';

/** How recent the chosen source is (see the window constants). */
export type VdotFreshness = 'fresh' | 'stale' | 'expired';

/** Why a candidate was not used. Part of the contract. */
export type VdotRejection =
  | 'not_a_race'
  | 'untrusted_pace'
  | 'future'
  | 'distance_out_of_range'
  | 'duration_out_of_range'
  | 'invalid_conditions'
  | 'shorter_than_10k_for_marathon'
  | 'time_trial_below_race'
  | 'lower_vdot'
  | 'expired'
  | 'superseded';

/** A race result as the resolver reads it (a `RaceResult`, optionally with conditions). */
export type VdotRaceInput = Pick<
  RaceResult,
  'activityId' | 'date' | 'distance' | 'movingTime' | 'vdot' | 'isRace'
> & {
  altitudeM?: number;
  tempC?: number;
  dewPointC?: number;
};

export interface ResolveVdotInput {
  /** Reference day (YYYY-MM-DD or ISO datetime). */
  asOf: string;
  /** Race results with overrides applied (`isRace` is the final verdict). */
  races?: VdotRaceInput[];
  timeTrials?: TimeTrial[];
  /** The profile's VDOT and the day it was set, when the athlete has one. */
  profile?: { vdot?: number | null; updatedAt?: string | null } | null;
  /** The training-run estimate (`fitnessSeed(...).vdot`), used only as a last resort. */
  trainingVdot?: number | null;
  /** The goal race distance, metres (a marathon goal prefers sources of at least 10 km). */
  goalDistanceM?: number;
  /**
   * The durable daily-load series, for the break factor. A day with any logged
   * training (`durationSec > 0`) ends a break; the series does not record the
   * sport, so cross-training days count as training (engineering default).
   * Omitted or empty: no break factor.
   */
  dailyLoads?: Array<Pick<DailyLoad, 'date' | 'durationSec'>>;
  /** Leg-based aerobic cross-training during the break (Table 9.1 FVDOT-2). */
  crossTraining?: boolean;
}

/** One possible VDOT source and what the resolver made of it. */
export interface VdotCandidate {
  source: VdotSource;
  /** Activity id, time-trial id, `profile` or `training`. */
  sourceRef: string;
  /** Day of the effort (or of the profile value), null when unknown. */
  date: string | null;
  ageDays: number | null;
  distanceM: number | null;
  timeSec: number | null;
  /** VDOT as run, 1 dp (0 when it could not be computed). */
  raw: number;
  /** Sea-level, neutral-weather VDOT, 1 dp. */
  normalized: number;
  used: boolean;
  /** Why it was not used (null for the used candidate). */
  rejection: VdotRejection | null;
  /** The rejection (or selection) in plain words. */
  reason: string;
}

/** A change between the raw and the current VDOT. */
export interface VdotResolverAdjustment {
  kind: 'altitude' | 'heat' | 'detraining';
  applied: boolean;
  /** Multiplier on VDOT (detraining only). */
  factor?: number;
  /** Longest gap with no logged training since the source, days (detraining only). */
  gapDays?: number;
  /** Seconds the condition added to the effort (altitude and heat only). */
  addedSec?: number;
  note: string;
}

export interface VdotResolution {
  /** The current VDOT, 1 dp; null when there is nothing to go on. */
  vdot: number | null;
  /** The chosen source's VDOT as run, 1 dp; null when there is none. */
  raw: number | null;
  source: VdotSource | null;
  sourceRef: string | null;
  ageDays: number | null;
  freshness: VdotFreshness | null;
  /** True for the training-run estimate (whole-run average pace underestimates VDOT). */
  underestimate: boolean;
  adjustments: VdotResolverAdjustment[];
  /** Every candidate, the used one first, then by normalised VDOT (highest first). */
  candidates: VdotCandidate[];
  /** Plain-words notes about the choice (e.g. "make a conservative estimate"). */
  reasons: string[];
}

// ---------------------------------------------------------------------------
// Resolver
// ---------------------------------------------------------------------------

const r1 = (x: number) => Number(x.toFixed(1));

/** `fresh` up to 56 days, `stale` to 112, `expired` beyond (the window constants). */
export function vdotFreshness(ageDays: number): VdotFreshness {
  if (ageDays <= VDOT_FRESH_MAX_DAYS) return 'fresh';
  if (ageDays <= VDOT_STALE_MAX_DAYS) return 'stale';
  return 'expired';
}

interface Work {
  c: VdotCandidate;
  /** Unrounded normalised VDOT, for selection. */
  norm: number;
  /** Unrounded raw VDOT. */
  rawFull: number;
  conditions: VdotResolverAdjustment[];
}

function reject(w: Work, rejection: VdotRejection, reason: string): void {
  w.c.rejection = rejection;
  w.c.reason = reason;
}

/** Validate a race or time trial; returns the work item (possibly already rejected). */
function performance(
  source: 'race' | 'time_trial',
  ref: string,
  date: string,
  distanceM: number,
  timeSec: number,
  raw: number,
  asOfKey: string,
  conditions: { altitudeM?: number; tempC?: number; dewPointC?: number },
): Work {
  const ageDays = daysBetween(date, asOfKey);
  const w: Work = {
    c: {
      source,
      sourceRef: ref,
      date,
      ageDays,
      distanceM,
      timeSec,
      raw: r1(Math.max(0, raw)),
      normalized: r1(Math.max(0, raw)),
      used: false,
      rejection: null,
      reason: '',
    },
    norm: raw,
    rawFull: raw,
    conditions: [],
  };
  if (ageDays < 0) {
    reject(w, 'future', `Dated ${date}, after the reference day.`);
  } else if (!(distanceM >= VDOT_MIN_DISTANCE_M && distanceM <= VDOT_MAX_DISTANCE_M)) {
    reject(
      w,
      'distance_out_of_range',
      `${Math.round(distanceM)} m is outside ${VDOT_MIN_DISTANCE_M}-${VDOT_MAX_DISTANCE_M} m.`,
    );
  } else if (!(timeSec >= VDOT_MIN_DURATION_SEC && timeSec <= VDOT_MAX_DURATION_SEC)) {
    reject(
      w,
      'duration_out_of_range',
      `${(timeSec / 60).toFixed(1)} min is outside ${VDOT_MIN_DURATION_SEC / 60}-${VDOT_MAX_DURATION_SEC / 60} min.`,
    );
  } else if (!(raw > 0)) {
    reject(w, 'untrusted_pace', 'No VDOT: the pace cannot be trusted (treadmill or manual).');
  } else {
    try {
      const n = normalizeVdotForConditions(raw, { ...conditions, distanceM });
      w.norm = n.normalized;
      w.c.normalized = r1(n.normalized);
      w.conditions = n.adjustments.map((a) => ({
        kind: a.kind,
        applied: a.applied,
        addedSec: a.addedSec,
        note: a.note,
      }));
    } catch (err) {
      reject(w, 'invalid_conditions', err instanceof Error ? err.message : String(err));
    }
  }
  return w;
}

/** Highest normalised VDOT first; ties go to the newer, then to a race over a time trial. */
function byStrength(a: Work, b: Work): number {
  if (b.norm !== a.norm) return b.norm - a.norm;
  const da = a.c.date ?? '';
  const db = b.c.date ?? '';
  if (da !== db) return db.localeCompare(da);
  if (a.c.source !== b.c.source) return a.c.source === 'race' ? -1 : 1;
  return a.c.sourceRef.localeCompare(b.c.sourceRef);
}

/** Most recent first; ties go to the higher normalised VDOT. */
function byRecency(a: Work, b: Work): number {
  const da = a.c.date ?? '';
  const db = b.c.date ?? '';
  if (da !== db) return db.localeCompare(da);
  return byStrength(a, b);
}

/** Apply the marathon restriction to a pool: drop sources under 10 km when any are long enough. */
function marathonFilter(pool: Work[], goalDistanceM: number | undefined): Work[] {
  if (goalDistanceM === undefined || goalDistanceM < VDOT_MARATHON_GOAL_MIN_M) return pool;
  const short = (w: Work) => w.c.distanceM !== null && w.c.distanceM < VDOT_MARATHON_SOURCE_MIN_M;
  if (!pool.some((w) => w.c.distanceM !== null && !short(w))) return pool;
  for (const w of pool) {
    if (short(w)) {
      reject(
        w,
        'shorter_than_10k_for_marathon',
        'A marathon goal uses races of at least 10 km when there are any (DRF4 ch. 16).',
      );
    }
  }
  return pool.filter((w) => !short(w));
}

/**
 * Longest run of consecutive whole days with no logged training after
 * `fromKey` (exclusive) and before `asOfKey` (today is not over, so it is not
 * a day off yet), counted only from the first day the series covers.
 * `fromKey` null: only the ongoing gap (0 when there was training today).
 */
export function longestTrainingGapDays(
  dailyLoads: Array<Pick<DailyLoad, 'date' | 'durationSec'>>,
  fromKey: string | null,
  asOfKey: string,
): number {
  const active = new Set<string>();
  let first: string | null = null;
  for (const d of dailyLoads) {
    if (!(d.durationSec > 0)) continue;
    const k = toDateKey(d.date);
    active.add(k);
    if (first === null || k < first) first = k;
  }
  if (first === null) return 0;
  const today = toDateKey(asOfKey);
  if (fromKey === null) {
    if (active.has(today)) return 0;
    let gap = 0;
    for (let k = addDays(today, -1); k >= first && !active.has(k); k = addDays(k, -1)) gap++;
    return gap;
  }
  let start = addDays(fromKey, 1);
  if (start < first) start = first;
  let longest = 0;
  let run = 0;
  for (let k = start; k < today; k = addDays(k, 1)) {
    if (active.has(k)) {
      run = 0;
    } else {
      run++;
      if (run > longest) longest = run;
    }
  }
  return longest;
}

/**
 * Resolve the athlete's current VDOT (PLAN-003).
 *
 * 1. **Races and time trials** dated within {@link VDOT_STALE_MAX_DAYS} days
 *    that pass the validity window (1500 m-44.3 km, 3.5-300 min, a trusted
 *    pace) are normalised for conditions (`normalizeVdotForConditions`) and
 *    the highest wins (DRF4 ch. 5: "it is usually just fine to use your
 *    highest value"). A marathon goal uses only sources of at least 10 km when
 *    any exist (DRF4 ch. 16). So a time trial never lowers an in-window race,
 *    and one slower race never lowers VDOT (DRF4 ch. 2).
 * 2. Else the **profile** VDOT, when it is not expired (an unknown date counts
 *    as `stale`).
 * 3. Else the most recent **expired** source (race, time trial or profile),
 *    flagged with "make a conservative estimate" (DRF4 ch. 16).
 * 4. Else the **training-run estimate**, flagged `underestimate: true`.
 *
 * The chosen VDOT is then multiplied by the DRF4 ch. 9, Table 9.1 break factor
 * for the longest gap with no logged training since the source's date (for a
 * source without a date, the ongoing gap), when that gap is at least
 * {@link VDOT_BREAK_MIN_DAYS} days. Pure and deterministic.
 */
export function resolveCurrentVdot(input: ResolveVdotInput): VdotResolution {
  const asOfKey = toDateKey(input.asOf);
  const perf: Work[] = [];

  for (const r of input.races ?? []) {
    const w = performance(
      'race',
      r.activityId,
      toDateKey(r.date),
      r.distance,
      r.movingTime,
      r.vdot,
      asOfKey,
      {
        altitudeM: r.altitudeM,
        tempC: r.tempC,
        dewPointC: r.dewPointC,
      },
    );
    if (!r.isRace && w.c.rejection === null) {
      reject(w, 'not_a_race', 'Not a race (scorer verdict or your override).');
    }
    perf.push(w);
  }
  for (const t of input.timeTrials ?? []) {
    perf.push(
      performance(
        'time_trial',
        t.id,
        toDateKey(t.date),
        t.distanceM,
        t.timeSec,
        // A time trial's VDOT comes straight from distance and time.
        vdotFromEffort(t.distanceM, t.timeSec),
        asOfKey,
        { altitudeM: t.altitudeM, tempC: t.tempC, dewPointC: t.dewPointC },
      ),
    );
  }

  const others: Work[] = [];
  let profile: Work | null = null;
  const pv = input.profile?.vdot;
  if (pv !== undefined && pv !== null) {
    const date = input.profile?.updatedAt ? toDateKey(input.profile.updatedAt) : null;
    const ageDays = date === null ? null : daysBetween(date, asOfKey);
    profile = {
      c: {
        source: 'profile',
        sourceRef: 'profile',
        date,
        ageDays,
        distanceM: null,
        timeSec: null,
        raw: r1(Math.max(0, pv)),
        normalized: r1(Math.max(0, pv)),
        used: false,
        rejection: null,
        reason: '',
      },
      norm: pv,
      rawFull: pv,
      conditions: [],
    };
    if (!(pv > 0)) reject(profile, 'untrusted_pace', 'The profile VDOT is not a positive number.');
    // The stamp is a UTC instant, the reference day a local one: up to a day ahead is today (#1154).
    else if (ageDays !== null && ageDays < -1) {
      reject(profile, 'future', `Dated ${date}, after the reference day.`);
    }
    others.push(profile);
  }
  let training: Work | null = null;
  const tv = input.trainingVdot;
  if (tv !== undefined && tv !== null) {
    training = {
      c: {
        source: 'training',
        sourceRef: 'training',
        date: null,
        ageDays: null,
        distanceM: null,
        timeSec: null,
        raw: r1(Math.max(0, tv)),
        normalized: r1(Math.max(0, tv)),
        used: false,
        rejection: null,
        reason: '',
      },
      norm: tv,
      rawFull: tv,
      conditions: [],
    };
    if (!(tv > 0)) reject(training, 'untrusted_pace', 'The training estimate is not positive.');
    others.push(training);
  }

  const valid = perf.filter((w) => w.c.rejection === null);
  const inWindow = valid.filter((w) => (w.c.ageDays ?? 0) <= VDOT_STALE_MAX_DAYS);
  const expired = valid.filter((w) => (w.c.ageDays ?? 0) > VDOT_STALE_MAX_DAYS);
  const reasons: string[] = [];
  let chosen: Work | null = null;

  const profileUsable = profile !== null && profile.c.rejection === null;
  const profileExpired =
    profileUsable && profile?.c.ageDays != null && profile.c.ageDays > VDOT_STALE_MAX_DAYS;

  if (inWindow.length > 0) {
    const pool = marathonFilter(inWindow, input.goalDistanceM).sort(byStrength);
    chosen = pool[0];
    for (const w of pool.slice(1)) {
      if (w.c.source === 'time_trial' && chosen.c.source === 'race') {
        reject(w, 'time_trial_below_race', 'A time trial never lowers an in-window race VDOT.');
      } else {
        reject(w, 'lower_vdot', `Lower than the chosen ${chosen.c.normalized}.`);
      }
    }
  } else if (profileUsable && !profileExpired && profile) {
    chosen = profile;
  } else {
    const pool = marathonFilter(
      [...expired, ...(profileUsable && profile ? [profile] : [])],
      input.goalDistanceM,
    ).sort(byRecency);
    if (pool.length > 0) {
      chosen = pool[0];
      for (const w of pool.slice(1)) {
        reject(w, 'expired', 'Older than the most recent expired source.');
      }
      reasons.push(
        `No source in the last ${VDOT_STALE_MAX_DAYS} days: make a conservative estimate (DRF4 ch. 16), and race or run a time trial to update it.`,
      );
    } else if (training && training.c.rejection === null) {
      chosen = training;
      reasons.push(
        'Estimated from training runs (whole-run average pace), so it underestimates: race or run a time trial for a better value.',
      );
    }
  }

  // Everything still unmarked was not used.
  for (const w of [...perf, ...others]) {
    if (w === chosen || w.c.rejection !== null) continue;
    if ((w.c.ageDays ?? 0) > VDOT_STALE_MAX_DAYS && w.c.source !== 'training') {
      reject(
        w,
        'expired',
        `Older than ${VDOT_STALE_MAX_DAYS} days and a more recent source exists.`,
      );
    } else {
      reject(w, 'superseded', `A more trusted source (${chosen?.c.source ?? 'none'}) was used.`);
    }
  }

  const all = [...perf, ...others];
  if (!chosen) {
    reasons.push('No race, time trial, profile value or training estimate: no current VDOT.');
    return {
      vdot: null,
      raw: null,
      source: null,
      sourceRef: null,
      ageDays: null,
      freshness: null,
      underestimate: false,
      adjustments: [],
      candidates: all.map((w) => w.c).sort(candidateOrder),
      reasons,
    };
  }

  chosen.c.used = true;
  chosen.c.reason = `Chosen: ${chosen.c.source}.`;
  const adjustments: VdotResolverAdjustment[] = [...chosen.conditions];
  let vdot = chosen.norm;

  const loads = input.dailyLoads ?? [];
  if (loads.length > 0) {
    const gapDays = longestTrainingGapDays(loads, chosen.c.date, asOfKey);
    if (gapDays >= VDOT_BREAK_MIN_DAYS) {
      const factor = detrainingFactor(gapDays, { crossTraining: input.crossTraining });
      vdot *= factor;
      adjustments.push({
        kind: 'detraining',
        applied: factor < 1,
        factor,
        gapDays,
        note: `${gapDays} days without training: VDOT x ${factor} (DRF4 Table 9.1${input.crossTraining ? ', with cross-training' : ''}).`,
      });
    }
  }

  const freshness: VdotFreshness =
    chosen.c.source === 'training'
      ? 'fresh'
      : chosen.c.ageDays === null
        ? 'stale'
        : vdotFreshness(chosen.c.ageDays);
  if (chosen.c.source === 'profile' && chosen.c.ageDays === null) {
    reasons.push('The profile VDOT has no date, so it counts as stale.');
  }

  return {
    vdot: r1(vdot),
    raw: r1(chosen.rawFull),
    source: chosen.c.source,
    sourceRef: chosen.c.sourceRef,
    ageDays: chosen.c.ageDays,
    freshness,
    underestimate: chosen.c.source === 'training',
    adjustments,
    candidates: all.map((w) => w.c).sort(candidateOrder),
    reasons,
  };
}

function candidateOrder(a: VdotCandidate, b: VdotCandidate): number {
  if (a.used !== b.used) return a.used ? -1 : 1;
  if (b.normalized !== a.normalized) return b.normalized - a.normalized;
  return a.sourceRef.localeCompare(b.sourceRef);
}
