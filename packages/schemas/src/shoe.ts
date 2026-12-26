import { z } from 'zod';

/** Default retirement distance for a running shoe, km (RACE-021). */
export const DEFAULT_SHOE_RETIRE_KM = 700;
/** At or above this share of its retire limit, a shoe is flagged "retire soon". */
export const SHOE_WARN_FRACTION = 0.9;
/** Upper bound for a per-shoe retire limit, km (sanity cap on user input). */
export const MAX_SHOE_RETIRE_KM = 5000;

/** A per-shoe retirement distance, km. */
export const ShoeRetireLimitKm = z.number().positive().max(MAX_SHOE_RETIRE_KM);

/**
 * One shoe in the durable shoe ledger (RACE-021), stored in `shoes.json`.
 *
 * The shoe list (id, name, primary, retired, Strava's own total distance) is
 * refreshed from Strava's `/athlete` response at every sync, and a shoe Strava
 * no longer returns is removed (GOAL.md §4: a resource gone from Strava is
 * removed immediately). `retireLimitKm` is the athlete's own setting and
 * survives every refresh.
 *
 * `ledger` maps activity id -> km run in this shoe, as counted by Stride at
 * sync. Raw activities are pruned at the 7-day cache limit, so the ledger is
 * what remembers them: keying it by activity id makes accumulation idempotent
 * (a re-synced activity overwrites its own entry, never adds a second one). It
 * holds only the id and a derived distance, no Strava content.
 *
 * Which number wins: when Strava reported a total (`stravaDistanceKm`), it is
 * the shoe's distance, because it covers every run in the shoe (including runs
 * before Stride was connected, or past the backfill budget) and any starting
 * distance the athlete entered on Strava. The ledger total is the fallback when
 * Strava has not reported one (e.g. `/athlete` was rate-limited).
 */
export const Shoe = z.object({
  /** The source's gear id (Strava shoes look like `g12345`). */
  id: z.string().min(1),
  name: z.string(),
  /** The athlete's default shoe on Strava. */
  primary: z.boolean().default(false),
  /** Retired on Strava. */
  retired: z.boolean().default(false),
  /** Retirement distance, km (default 700; set per shoe). */
  retireLimitKm: ShoeRetireLimitKm.default(DEFAULT_SHOE_RETIRE_KM),
  /** Strava's own total for this shoe, km, from the last `/athlete` refresh. */
  stravaDistanceKm: z.number().nonnegative().optional(),
  /** When `stravaDistanceKm` was last refreshed (ISO-8601). */
  stravaSyncedAt: z.string().optional(),
  /** Distance the pair already had when it was added by hand, km. Strava's own total includes it. */
  startKm: z.number().nonnegative().optional(),
  /** Activity id -> km, counted at sync (idempotent by activity id). */
  ledger: z.record(z.string(), z.number().nonnegative()).default({}),
});
export type Shoe = z.infer<typeof Shoe>;
export type ShoeInput = z.input<typeof Shoe>;

/** `ok` below 90% of the limit, `warn` (retire soon) at >= 90%, `retire` at >= 100%. */
export const ShoeStatus = z.enum(['ok', 'warn', 'retire']);
export type ShoeStatus = z.infer<typeof ShoeStatus>;

/** Which total a shoe's `distanceKm` came from (see `Shoe`). */
export const ShoeDistanceSource = z.enum(['strava', 'ledger']);
export type ShoeDistanceSource = z.infer<typeof ShoeDistanceSource>;

/** A shoe's mileage and retirement status, computed in core by `shoeMileage`. */
export const ShoeMileage = z.object({
  id: z.string(),
  name: z.string(),
  primary: z.boolean(),
  retired: z.boolean(),
  retireLimitKm: z.number(),
  /** The shoe's distance, km (1 dp): Strava's total when known, else the ledger's. */
  distanceKm: z.number(),
  distanceSource: ShoeDistanceSource,
  /** Sum of the ledger, km (1 dp). */
  ledgerKm: z.number(),
  /** Runs counted in the ledger. */
  activityCount: z.number().int(),
  /** Strava's total, km (1 dp), or null when Strava has not reported one. */
  stravaDistanceKm: z.number().nullable(),
  /** distanceKm / retireLimitKm, rounded to 3 dp (may exceed 1). */
  fraction: z.number(),
  /** Whole percent of the limit used (may exceed 100). */
  percent: z.number().int(),
  /** km left before the limit (0 once reached), 1 dp. */
  remainingKm: z.number(),
  status: ShoeStatus,
});
export type ShoeMileage = z.infer<typeof ShoeMileage>;

/** Every shoe's mileage, active shoes first. */
export const ShoesReport = z.object({
  shoes: z.array(ShoeMileage),
  defaultRetireLimitKm: z.number(),
  warnFraction: z.number(),
});
export type ShoesReport = z.infer<typeof ShoesReport>;
