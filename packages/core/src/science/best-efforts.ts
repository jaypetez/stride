import type {
  Activity,
  ActivityStreams,
  PersonalBestEffort,
  PersonalRecord,
  PersonalRecords,
  PrDistance,
  RaceResult,
} from '@stride/schemas';
import { daysBetween, toDateKey } from './dates';

/**
 * Personal records (RACE-013).
 *
 * Two kinds of effort count toward a PR:
 *  - `segment`: the fastest contiguous stretch of an activity's `distance` /
 *    `time` streams ({@link bestEfforts}), for runs whose pace can be trusted
 *    (no treadmill, trainer or manual entries);
 *  - `race`: a whole race's elapsed time, when the race result (after user
 *    overrides, so a rejected race never counts) is within
 *    {@link PR_RACE_DISTANCE_TOLERANCE} of a standard distance. GPS measures a
 *    certified course a little long or short; the official distance counts.
 *
 * Raw activities (and their streams) are pruned after 7 days, so sync stores
 * each activity's per-distance segment efforts durably (`best-efforts.json`).
 * The PR table with full history is a pure fold over those efforts plus the
 * durable race results ({@link buildPersonalRecords}): a PR is replaced only by
 * a STRICTLY faster effort (a tie keeps the earlier one), history is the
 * chronological progression of PRs, and deletions, late backfills and race
 * overrides re-fold correctly instead of corrupting a mutable ledger.
 */

/** The tracked distances, shortest first. */
export const PR_DISTANCES: ReadonlyArray<{ key: PrDistance; label: string; meters: number }> = [
  { key: '400m', label: '400 m', meters: 400 },
  { key: '1k', label: '1 km', meters: 1000 },
  { key: '1mi', label: '1 mile', meters: 1609.344 },
  { key: '5k', label: '5k', meters: 5000 },
  { key: '10k', label: '10k', meters: 10000 },
  { key: 'half', label: 'Half marathon', meters: 21097.5 },
  { key: 'marathon', label: 'Marathon', meters: 42195 },
];

/** A race counts for a standard distance when within ±2% of it (as race detection). */
export const PR_RACE_DISTANCE_TOLERANCE = 0.02;

/** A PR set within this many days of the reference day is "new" (the medal moment). */
export const NEW_PR_WINDOW_DAYS = 7;

const RUN_TYPES = new Set(['run', 'trail_run', 'treadmill_run']);

/** The fastest contiguous segment of one target distance. */
export interface BestEffort {
  /** Target distance, meters. */
  meters: number;
  /** Seconds to cover it (2 decimals). */
  timeSec: number;
  /** Seconds from the stream start to the segment start (2 decimals). */
  startOffsetSec: number;
}

function round2(x: number): number {
  return Math.round(x * 100) / 100;
}

/**
 * Find the fastest contiguous segment of each target distance in a pair of
 * index-aligned `time` (s) and cumulative `distance` (m) streams.
 *
 * The time-vs-distance curve is treated as piecewise linear between samples,
 * so a segment's edges may fall between samples (interpolated). For a fixed
 * length the segment time is piecewise linear in its start position with
 * breakpoints where either edge crosses a sample, so the optimum always has an
 * edge ON a sample: two O(n) two-pointer sweeps per distance (segments ending
 * at each sample, then segments starting at each sample) are exact. Distance
 * glitches (a GPS value lower than the one before) are clamped to a running
 * maximum, and samples whose time does not advance are dropped. Distances
 * longer than the activity are omitted from the result.
 */
export function bestEfforts(
  streams: Pick<ActivityStreams, 'time' | 'distance'>,
  distances: readonly number[],
): BestEffort[] {
  const rawT = streams.time ?? [];
  const rawD = streams.distance ?? [];
  const len = Math.min(rawT.length, rawD.length);
  const t: number[] = [];
  const d: number[] = [];
  for (let k = 0; k < len; k++) {
    const tk = rawT[k];
    const dk = rawD[k];
    if (!Number.isFinite(tk) || !Number.isFinite(dk)) continue;
    if (t.length > 0 && tk <= t[t.length - 1]) continue;
    t.push(tk);
    d.push(d.length > 0 ? Math.max(dk, d[d.length - 1]) : dk);
  }
  const n = t.length;
  const out: BestEffort[] = [];
  if (n < 2) return out;

  /** Time at cumulative distance `x`, interpolated within samples [k, k+1]. */
  const timeAt = (k: number, x: number): number => {
    const span = d[k + 1] - d[k];
    if (span <= 0) return t[k + 1];
    return t[k] + ((t[k + 1] - t[k]) * (x - d[k])) / span;
  };

  for (const target of distances) {
    if (!(target > 0) || d[n - 1] - d[0] < target) continue;
    let best = Number.POSITIVE_INFINITY;
    let bestStart = 0;

    // Sweep 1: segment ENDS at sample j; its start (d[j] - target) lies in [i, i+1].
    let i = 0;
    for (let j = 1; j < n; j++) {
      const startD = d[j] - target;
      if (startD < d[0]) continue;
      while (i + 1 < j && d[i + 1] <= startD) i++;
      const ts = timeAt(i, startD);
      const dt = t[j] - ts;
      if (dt < best) {
        best = dt;
        bestStart = ts;
      }
    }

    // Sweep 2: segment STARTS at sample s; its end (d[s] + target) lies in [k, k+1].
    let k = 0;
    for (let s = 0; s < n - 1; s++) {
      const endD = d[s] + target;
      if (endD > d[n - 1]) break;
      if (k < s) k = s;
      while (k + 1 < n - 1 && d[k + 1] < endD) k++;
      const te = timeAt(k, endD);
      const dt = te - t[s];
      if (dt < best) {
        best = dt;
        bestStart = t[s];
      }
    }

    if (Number.isFinite(best) && best > 0) {
      out.push({
        meters: target,
        timeSec: round2(best),
        startOffsetSec: round2(Math.max(0, bestStart - t[0])),
      });
    }
  }
  return out;
}

function paceTrusted(a: Pick<Activity, 'trainer' | 'manual' | 'sportType'>): boolean {
  return !a.trainer && !a.manual && a.sportType !== 'treadmill_run';
}

/**
 * The durable segment efforts of one activity: its best effort per tracked
 * distance from streams. Empty for non-runs, untrusted pace or no streams.
 */
export function activitySegmentEfforts(activity: Activity): PersonalBestEffort[] {
  if (!RUN_TYPES.has(activity.sportType) || !paceTrusted(activity)) return [];
  const streams = activity.streams;
  if (!streams?.time || !streams.distance) return [];
  const byMeters = new Map(PR_DISTANCES.map((p) => [p.meters, p]));
  const date = toDateKey(activity.startDateLocal ?? activity.startDate);
  return bestEfforts(
    streams,
    PR_DISTANCES.map((p) => p.meters),
  ).flatMap((e) => {
    const p = byMeters.get(e.meters);
    if (!p) return [];
    return [
      {
        distance: p.key,
        meters: p.meters,
        timeSec: e.timeSec,
        method: 'segment' as const,
        activityId: activity.id,
        activityName: activity.name,
        date,
        startDate: activity.startDate,
        startOffsetSec: e.startOffsetSec,
      },
    ];
  });
}

/**
 * Whole-race efforts: each race result that is a race (`isRace` AFTER user
 * overrides) and within {@link PR_RACE_DISTANCE_TOLERANCE} of a standard
 * distance counts its elapsed time (the gun-to-finish clock) for that
 * distance. Treadmill/manual results (untrusted distance) never count.
 */
export function raceEfforts(
  races: Array<
    Pick<
      RaceResult,
      | 'activityId'
      | 'name'
      | 'date'
      | 'startDate'
      | 'distance'
      | 'movingTime'
      | 'elapsedTime'
      | 'isRace'
      | 'sportType'
      | 'vdot'
    >
  >,
): PersonalBestEffort[] {
  const out: PersonalBestEffort[] = [];
  for (const r of races) {
    // vdot is 0 exactly when the scorer did not trust the pace (treadmill/manual).
    if (!r.isRace || r.vdot <= 0 || r.sportType === 'treadmill_run') continue;
    const timeSec = r.elapsedTime > 0 ? r.elapsedTime : r.movingTime;
    if (!(timeSec > 0)) continue;
    const p = PR_DISTANCES.find(
      (x) => Math.abs(r.distance - x.meters) <= x.meters * PR_RACE_DISTANCE_TOLERANCE,
    );
    if (!p) continue;
    out.push({
      distance: p.key,
      meters: p.meters,
      timeSec,
      method: 'race',
      activityId: r.activityId,
      activityName: r.name,
      date: r.date,
      startDate: r.startDate,
    });
  }
  return out;
}

function chronological(a: PersonalBestEffort, b: PersonalBestEffort): number {
  return (
    a.startDate.localeCompare(b.startDate) ||
    a.timeSec - b.timeSec ||
    a.activityId.localeCompare(b.activityId) ||
    a.method.localeCompare(b.method)
  );
}

/**
 * Fold efforts into the PR table. Efforts dated after `asOf` are ignored (a
 * pinned clock never sees the future). Per distance, efforts are replayed in
 * chronological order and an effort becomes the PR only when it is STRICTLY
 * faster than the current one; `history` is that progression, oldest first.
 * When one activity yields both a race and a segment effort, the faster one is
 * used (the same activity never appears twice in a row in the history).
 */
export function buildPersonalRecords(
  efforts: PersonalBestEffort[],
  asOf: string,
  newWindowDays: number = NEW_PR_WINDOW_DAYS,
): PersonalRecords {
  const asOfDay = toDateKey(asOf);
  const records: PersonalRecord[] = [];
  const missing: PrDistance[] = [];
  for (const p of PR_DISTANCES) {
    const candidates = efforts
      .filter((e) => e.distance === p.key && e.date <= asOfDay && e.timeSec > 0)
      .sort(chronological);
    const history: PersonalBestEffort[] = [];
    for (const e of candidates) {
      const current = history[history.length - 1];
      if (current && e.timeSec >= current.timeSec) continue;
      if (current && current.activityId === e.activityId) history[history.length - 1] = e;
      else history.push(e);
    }
    const best = history[history.length - 1];
    if (!best) {
      missing.push(p.key);
      continue;
    }
    const previous = history[history.length - 2];
    const age = daysBetween(best.date, asOfDay);
    records.push({
      distance: p.key,
      label: p.label,
      meters: p.meters,
      best,
      history,
      isNew: age >= 0 && age < newWindowDays,
      ...(previous ? { improvementSec: round2(previous.timeSec - best.timeSec) } : {}),
    });
  }
  return { asOf: asOfDay, newWindowDays, records, missing };
}

/**
 * The PR table from raw activities and resolved race results: segment efforts
 * from every activity's streams plus whole-race times. Used by demo mode,
 * where the bundled history is summaries only (so its PRs come from the demo
 * races) and the demo activity carries streams (its short-distance segments).
 */
export function personalRecordsFrom(
  activities: Activity[],
  races: Parameters<typeof raceEfforts>[0],
  asOf: string,
): PersonalRecords {
  return buildPersonalRecords(
    [...activities.flatMap(activitySegmentEfforts), ...raceEfforts(races)],
    asOf,
  );
}

/**
 * Distances whose PR changed between two tables (a new best effort, or a
 * first-ever one), shortest first. A distance that LOST its record (e.g. a
 * rejected race) is not a new PR.
 */
export function newPersonalRecords(before: PersonalRecords, after: PersonalRecords): PrDistance[] {
  const prior = new Map(before.records.map((r) => [r.distance, r.best.timeSec]));
  return after.records
    .filter((r) => {
      const was = prior.get(r.distance);
      return was === undefined || r.best.timeSec < was;
    })
    .map((r) => r.distance);
}

/** "20:35" / "1:36:05" for a duration in seconds (rounded to whole seconds). */
export function formatEffortTime(seconds: number): string {
  const total = Math.round(seconds);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const ss = String(s).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
}
