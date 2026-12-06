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

/** Input for the read-only `get_races` coach/MCP tool (RACE-012). */
export const GetRacesInput = z.object({});
export type GetRacesInput = z.infer<typeof GetRacesInput>;
