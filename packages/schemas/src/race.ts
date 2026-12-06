import { z } from 'zod';
import { ActivitySource, SportType } from './enums';

/**
 * A user's verdict on whether an activity was a race. Stored separately from
 * the scorer's output and always wins over it (including across re-syncs).
 */
export const RaceVerdict = z.enum(['confirmed', 'rejected']);
export type RaceVerdict = z.infer<typeof RaceVerdict>;

/**
 * A durable race-detection record for one activity (RACE-011).
 *
 * Raw Strava activities are pruned after 7 days, so the race scorer's output is
 * persisted at sync time as this compact record. It is the history that race
 * lists, PR tables and anchor recalibration read once the raw activity is gone.
 * `isRace` is the SCORER's verdict; apply any {@link RaceOverride} on top of it
 * (core's `resolveRaceResults`).
 */
export const RaceResult = z.object({
  /** The source activity's id. */
  activityId: z.string(),
  /** Local calendar day of the start, YYYY-MM-DD. */
  date: z.string(),
  /** ISO-8601 UTC start. */
  startDate: z.string(),
  name: z.string(),
  /** Where the activity came from (Strava, upload, manual). */
  source: ActivitySource,
  sportType: SportType,
  /** Meters. */
  distance: z.number().nonnegative(),
  /** Seconds. */
  movingTime: z.number().nonnegative(),
  /** Seconds. */
  elapsedTime: z.number().nonnegative(),
  /** Daniels VDOT of the effort; 0 when pace can't be trusted (treadmill/manual). */
  vdot: z.number().nonnegative(),
  /** Scorer confidence, 0..1. */
  score: z.number().min(0).max(1),
  /** The scorer's verdict (`score >= RACE_SCORE_THRESHOLD`), before overrides. */
  isRace: z.boolean(),
  /** Human-readable reasons, strongest signal first. */
  reasons: z.array(z.string()).default([]),
  /** When this record was (re)computed, ISO. */
  detectedAt: z.string(),
});
export type RaceResult = z.infer<typeof RaceResult>;

/** A user override for one activity's race status. */
export const RaceOverride = z.object({
  activityId: z.string(),
  verdict: RaceVerdict,
  /** When the user set it, ISO. */
  setAt: z.string(),
});
export type RaceOverride = z.infer<typeof RaceOverride>;

/** A race result with any user override applied: what surfaces should show. */
export const ResolvedRaceResult = RaceResult.extend({
  /** The final verdict: the override when present, else the scorer's. */
  isRace: z.boolean(),
  /** The scorer's own verdict, kept for display ("you overrode this"). */
  detectedIsRace: z.boolean(),
  /** Who decided `isRace`. */
  decidedBy: z.enum(['scorer', 'user']),
  override: RaceVerdict.optional(),
});
export type ResolvedRaceResult = z.infer<typeof ResolvedRaceResult>;

/** The standard distances Stride tracks personal records for (RACE-013). */
export const PrDistance = z.enum(['400m', '1k', '1mi', '5k', '10k', 'half', 'marathon']);
export type PrDistance = z.infer<typeof PrDistance>;

/**
 * One timed effort over a standard distance (RACE-013). `segment` efforts are
 * the fastest contiguous stretch of an activity's distance/time streams;
 * `race` efforts are a whole race's time (a race result whose distance matches
 * the standard distance). Compact and durable: it outlives the 7-day raw cache.
 */
export const PersonalBestEffort = z.object({
  distance: PrDistance,
  /** The standard distance in meters. */
  meters: z.number().positive(),
  /** Seconds to cover `meters`. */
  timeSec: z.number().positive(),
  method: z.enum(['segment', 'race']),
  activityId: z.string(),
  activityName: z.string(),
  /** Local calendar day of the activity, YYYY-MM-DD. */
  date: z.string(),
  /** ISO-8601 UTC start of the activity. */
  startDate: z.string(),
  /** Seconds from the activity start to the segment start (segment efforts only). */
  startOffsetSec: z.number().nonnegative().optional(),
});
export type PersonalBestEffort = z.infer<typeof PersonalBestEffort>;

/** The record for one standard distance: the current best and every PR it beat. */
export const PersonalRecord = z.object({
  distance: PrDistance,
  label: z.string(),
  meters: z.number().positive(),
  best: PersonalBestEffort,
  /** Every PR ever set at this distance, oldest first; the last one is `best`. */
  history: z.array(PersonalBestEffort),
  /** Whether `best` was set within the "new PR" window before `asOf`. */
  isNew: z.boolean(),
  /** Seconds the current PR took off the previous one (absent for a first effort). */
  improvementSec: z.number().nonnegative().optional(),
});
export type PersonalRecord = z.infer<typeof PersonalRecord>;

/** The personal-records table that every surface shows. */
export const PersonalRecords = z.object({
  /** The reference day the "new PR" window is measured back from, YYYY-MM-DD. */
  asOf: z.string(),
  newWindowDays: z.number().int().positive(),
  /** One entry per distance with at least one effort, in distance order. */
  records: z.array(PersonalRecord),
  /** Distances with no qualifying effort yet. */
  missing: z.array(PrDistance),
});
export type PersonalRecords = z.infer<typeof PersonalRecords>;
/** Input for the read-only `get_races` coach/MCP tool (RACE-012). */
export const GetRacesInput = z.object({});
export type GetRacesInput = z.infer<typeof GetRacesInput>;
