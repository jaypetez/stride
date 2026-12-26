/**
 * Shoe mileage (RACE-021): a durable shoe ledger, updated at sync, with
 * retire-soon warnings. Every number is computed here; surfaces only format it.
 *
 * Pure functions over `Shoe[]` (the ledger stored in `shoes.json`):
 *  - `applyStravaShoes` refreshes the shoe list from Strava's `/athlete` payload;
 *  - `accumulateShoeDistance` counts runs into the ledger, keyed by activity id
 *    (idempotent: a re-synced activity overwrites its own entry);
 *  - `removeActivitiesFromShoes` un-counts activities deleted on Strava;
 *  - `shoeMileage` / `shoesReport` compute distance, percent and status.
 *
 * Distance precedence (see `Shoe` in @stride/schemas): Strava's own total wins
 * when present; the ledger total, on top of `startKm`, is the fallback.
 *
 * Shoes kept by hand, without Strava, get their runs from `countShoeRuns`.
 */
import {
  type Activity,
  DEFAULT_SHOE_RETIRE_KM,
  SHOE_WARN_FRACTION,
  Shoe,
  type ShoeMileage,
  ShoeRetireLimitKm,
  type ShoeStatus,
  type ShoesReport,
  type SportType,
} from '@stride/schemas';

export { demoShoes } from './demo';

/** Sport types whose distance wears a running shoe. */
const SHOE_SPORTS = new Set(['run', 'trail_run', 'treadmill_run', 'walk', 'hike']);

const round = (n: number, dp: number): number => {
  const f = 10 ** dp;
  return Math.round(n * f) / f;
};

/** One shoe as Strava's `/athlete` response lists it (`shoes[]`). */
export interface StravaShoeSummary {
  id: string;
  name: string;
  /** Strava's total distance for the shoe, metres. */
  distanceM?: number;
  primary: boolean;
  retired: boolean;
}

/**
 * Read `shoes[]` out of a raw Strava `/athlete` payload. Returns `undefined`
 * when the payload has no `shoes` array at all (an older/summary representation),
 * so the caller can leave the ledger alone instead of treating it as "no shoes".
 * Malformed entries are skipped.
 */
export function parseStravaShoes(athlete: unknown): StravaShoeSummary[] | undefined {
  const raw = (athlete as { shoes?: unknown } | null)?.shoes;
  if (!Array.isArray(raw)) return undefined;
  const out: StravaShoeSummary[] = [];
  for (const s of raw) {
    if (!s || typeof s !== 'object') continue;
    const r = s as Record<string, unknown>;
    const id = typeof r.id === 'string' || typeof r.id === 'number' ? String(r.id) : '';
    if (!id) continue;
    const name =
      typeof r.name === 'string' && r.name.trim()
        ? r.name.trim()
        : typeof r.nickname === 'string' && r.nickname.trim()
          ? r.nickname.trim()
          : id;
    const distance = typeof r.distance === 'number' && r.distance >= 0 ? r.distance : undefined;
    out.push({
      id,
      name,
      distanceM: distance,
      primary: r.primary === true,
      retired: r.retired === true,
    });
  }
  return out;
}

/**
 * Refresh the ledger from Strava's shoe list. Names, primary/retired flags and
 * Strava's total are overwritten; the athlete's `retireLimitKm` and the
 * accumulated `ledger` are kept. A shoe Strava no longer lists is dropped
 * (GOAL.md §4: a resource gone from Strava is removed immediately).
 */
export function applyStravaShoes(
  shoes: Shoe[],
  strava: StravaShoeSummary[],
  syncedAt: string,
): Shoe[] {
  const byId = new Map(shoes.map((s) => [s.id, s]));
  return strava.map((s) => {
    const prev = byId.get(s.id);
    return Shoe.parse({
      id: s.id,
      name: s.name,
      primary: s.primary,
      retired: s.retired,
      retireLimitKm: prev?.retireLimitKm ?? DEFAULT_SHOE_RETIRE_KM,
      ledger: prev?.ledger ?? {},
      ...(s.distanceM !== undefined
        ? { stravaDistanceKm: round(s.distanceM / 1000, 3), stravaSyncedAt: syncedAt }
        : {}),
    });
  });
}

/**
 * Count each activity's distance into the shoe it was run in, keyed by activity
 * id. Idempotent: re-counting the same activity overwrites its entry (so an
 * edited distance updates rather than adds), and an activity whose gear changed
 * moves to its new shoe. Only activities with a `gearId` naming a shoe in the
 * ledger and a shoe-wearing sport are counted; unknown gear (e.g. a bike) is
 * ignored. Returns a new array; the input is not mutated.
 */
export function accumulateShoeDistance(
  shoes: Shoe[],
  activities: Pick<Activity, 'id' | 'gearId' | 'sportType' | 'distance'>[],
): Shoe[] {
  const out = shoes.map((s) => ({ ...s, ledger: { ...s.ledger } }));
  const byId = new Map(out.map((s) => [s.id, s]));
  for (const a of activities) {
    const target =
      a.gearId && SHOE_SPORTS.has(a.sportType) && a.distance > 0 ? byId.get(a.gearId) : undefined;
    // Drop this activity from every other shoe first (gear changed, or removed).
    for (const s of out) {
      if (s !== target && a.id in s.ledger) delete s.ledger[a.id];
    }
    if (target) target.ledger[a.id] = round(a.distance / 1000, 3);
  }
  return out;
}

/** Un-count activities (e.g. deleted on Strava) from every shoe's ledger. */
export function removeActivitiesFromShoes(shoes: Shoe[], activityIds: Iterable<string>): Shoe[] {
  const ids = [...activityIds];
  if (ids.length === 0) return shoes;
  return shoes.map((s) => {
    if (!ids.some((id) => id in s.ledger)) return s;
    const ledger = { ...s.ledger };
    for (const id of ids) delete ledger[id];
    return { ...s, ledger };
  });
}

/** Thrown by `setShoeRetireLimit` for an unknown shoe or an invalid limit. */
export class ShoeError extends Error {
  constructor(
    message: string,
    readonly code: 'not_found' | 'invalid_limit',
  ) {
    super(message);
    this.name = 'ShoeError';
  }
}

/** Validate a retire limit, km (> 0 and <= 5000). */
export function parseRetireLimitKm(km: unknown): number {
  const parsed = ShoeRetireLimitKm.safeParse(km);
  if (!parsed.success) {
    throw new ShoeError(
      'The retire limit must be a number of km above 0 and at most 5000.',
      'invalid_limit',
    );
  }
  return parsed.data;
}

/** Set one shoe's retire limit. Throws `ShoeError` for an unknown id or a bad limit. */
export function setShoeRetireLimit(shoes: Shoe[], id: string, km: number): Shoe[] {
  const limit = parseRetireLimitKm(km);
  if (!shoes.some((s) => s.id === id)) throw new ShoeError(`No shoe with id "${id}".`, 'not_found');
  return shoes.map((s) => (s.id === id ? { ...s, retireLimitKm: limit } : s));
}

/**
 * Strava's web page for a shoe ("View on Strava"): gear id `g12345` ->
 * `https://www.strava.com/shoes/12345`. Undefined for a non-Strava id.
 */
export function stravaShoeUrl(id: string): string | undefined {
  const m = /^g(\d+)$/.exec(id);
  return m ? `https://www.strava.com/shoes/${m[1]}` : undefined;
}

/** Status for a share of the retire limit: warn at >= 90%, retire at >= 100%. */
export function shoeStatus(fraction: number): ShoeStatus {
  if (fraction >= 1) return 'retire';
  if (fraction >= SHOE_WARN_FRACTION) return 'warn';
  return 'ok';
}

/** A shoe's distance, share of its limit and status. */
export function shoeMileage(shoe: Shoe): ShoeMileage {
  const entries = Object.values(shoe.ledger);
  const ledgerKmRaw = entries.reduce((sum, km) => sum + km, 0);
  const fromStrava = shoe.stravaDistanceKm !== undefined;
  const distanceRaw = fromStrava
    ? (shoe.stravaDistanceKm as number)
    : (shoe.startKm ?? 0) + ledgerKmRaw;
  const fraction = distanceRaw / shoe.retireLimitKm;
  return {
    id: shoe.id,
    name: shoe.name,
    primary: shoe.primary,
    retired: shoe.retired,
    retireLimitKm: shoe.retireLimitKm,
    distanceKm: round(distanceRaw, 1),
    distanceSource: fromStrava ? 'strava' : 'ledger',
    ledgerKm: round(ledgerKmRaw, 1),
    activityCount: entries.length,
    stravaDistanceKm: fromStrava ? round(shoe.stravaDistanceKm as number, 1) : null,
    fraction: round(fraction, 3),
    percent: Math.floor(fraction * 100),
    remainingKm: round(Math.max(0, shoe.retireLimitKm - distanceRaw), 1),
    status: shoeStatus(fraction),
  };
}

/**
 * Every shoe's mileage. Order: active shoes before ones retired on Strava, the
 * primary shoe first, then by distance (most worn first), then by name.
 */
export function shoesReport(shoes: Shoe[]): ShoesReport {
  const rows = shoes.map(shoeMileage).sort((a, b) => {
    if (a.retired !== b.retired) return a.retired ? 1 : -1;
    if (a.primary !== b.primary) return a.primary ? -1 : 1;
    if (a.distanceKm !== b.distanceKm) return b.distanceKm - a.distanceKm;
    return a.name.localeCompare(b.name);
  });
  return {
    shoes: rows,
    defaultRetireLimitKm: DEFAULT_SHOE_RETIRE_KM,
    warnFraction: SHOE_WARN_FRACTION,
  };
}

// ---------------------------------------------------------------------------
// Shoes kept by hand (RVP-082, Android). No Strava gear: a run is in the shoe
// picked for it, else in the shoe that was the default when the run started.
// The default is a list of changes, not one value, so a new default never moves
// older runs. Kotlin twin of this and the mileage: core:science shoes/Shoes.kt.
// ---------------------------------------------------------------------------

/** Sports that go to the default shoe by themselves; a walk or hike has to be picked. */
const DEFAULT_SHOE_SPORTS = new Set<string>(['run', 'trail_run', 'treadmill_run']);

/** What the ledger needs of an activity. */
export interface ShoeRun {
  id: string;
  /** Start, epoch seconds. */
  startSec: number;
  sportType: SportType;
  /** Metres. */
  distance: number;
}

/** The runner's own choice for one run; `null` = none of their shoes. */
export interface ShoePick {
  activityId: string;
  shoeId: string | null;
}

/** From `fromSec` (epoch seconds) on, runs without a pick are in `shoeId`; `null` = in no shoe. */
export interface ShoeDefault {
  fromSec: number;
  shoeId: string | null;
}

/** The default at `atSec`, or `null`. */
export function defaultShoeAt(defaults: ShoeDefault[], atSec: number): string | null {
  let found: ShoeDefault | undefined;
  for (const d of defaults) {
    if (d.fromSec <= atSec && (found === undefined || d.fromSec >= found.fromSec)) found = d;
  }
  return found?.shoeId ?? null;
}

/** The shoe `run` was done in, or `null`. */
export function shoeForRun(
  run: ShoeRun,
  picks: ShoePick[],
  defaults: ShoeDefault[],
): string | null {
  const pick = picks.find((p) => p.activityId === run.id);
  if (pick) return pick.shoeId;
  return DEFAULT_SHOE_SPORTS.has(run.sportType) ? defaultShoeAt(defaults, run.startSec) : null;
}

/**
 * The shoes with their ledgers counted afresh from `runs`, so a changed pick, a
 * deleted run or an edited distance is right at once.
 */
export function countShoeRuns(
  shoes: Shoe[],
  runs: ShoeRun[],
  picks: ShoePick[],
  defaults: ShoeDefault[],
): Shoe[] {
  const byRun = new Map(picks.map((p) => [p.activityId, p]));
  return accumulateShoeDistance(
    shoes.map((s) => ({ ...s, ledger: {} })),
    runs.map((r) => {
      const pick = byRun.get(r.id);
      return {
        id: r.id,
        sportType: r.sportType,
        distance: r.distance,
        gearId: shoeForRun(r, pick ? [pick] : [], defaults) ?? undefined,
      };
    }),
  );
}

/**
 * The default becomes `shoeId` (`null` = none) at `nowSec`. Runs that started
 * before keep the shoe they had. When there was no default, the new one counts
 * from the start of today (`daySec`), so a run done this morning is in it.
 */
export function changeDefaultShoe(
  defaults: ShoeDefault[],
  shoeId: string | null,
  nowSec: number,
  daySec: number,
): ShoeDefault[] {
  // A change after now can only come from a clock that was set back.
  const past = defaults.filter((d) => d.fromSec <= nowSec).sort((a, b) => a.fromSec - b.fromSec);
  const last = past.at(-1);
  if ((last?.shoeId ?? null) === shoeId) return past;
  const fromSec = last?.shoeId ? nowSec : Math.max(daySec, last?.fromSec ?? daySec);
  return [...past.filter((d) => d.fromSec < fromSec), { fromSec, shoeId }];
}

/**
 * The changes without a deleted shoe. When it is the default, its time as that ends at `nowSec`, so the
 * next default does not take the runs done in it today; the time it had is then in no shoe.
 */
export function deleteDefaultShoe(
  defaults: ShoeDefault[],
  shoeId: string,
  nowSec: number,
): ShoeDefault[] {
  const isDefault = defaultShoeAt(defaults, nowSec) === shoeId;
  const ended = isDefault ? changeDefaultShoe(defaults, null, nowSec, nowSec) : defaults;
  return forgetShoe(ended, shoeId);
}

/** A deleted shoe: its runs are in no shoe, and never move to another one by themselves. */
export function forgetShoe<T extends { shoeId: string | null }>(entries: T[], shoeId: string): T[] {
  return entries.map((e) => (e.shoeId === shoeId ? { ...e, shoeId: null } : e));
}
