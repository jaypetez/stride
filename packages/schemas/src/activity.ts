import { z } from 'zod';
import { ActivitySource, SportType } from './enums';

/**
 * Index-aligned time-series streams for an activity. All present streams share
 * the same length and can be zipped point-by-point. Mirrors the Strava stream
 * set; every field is optional because devices/activities vary.
 */
export const ActivityStreams = z.object({
  /** Seconds from start. */
  time: z.array(z.number()).optional(),
  /** Cumulative distance in meters. */
  distance: z.array(z.number()).optional(),
  /** Altitude in meters. */
  altitude: z.array(z.number()).optional(),
  /** Smoothed instantaneous velocity in m/s. */
  velocitySmooth: z.array(z.number()).optional(),
  /** Heart rate in bpm. */
  heartrate: z.array(z.number()).optional(),
  /** Cadence in rpm (per leg for running). */
  cadence: z.array(z.number()).optional(),
  /** Power in watts (rare for running). */
  watts: z.array(z.number()).optional(),
  /** Grade in percent. */
  gradeSmooth: z.array(z.number()).optional(),
  /** Whether the athlete was moving at each sample. */
  moving: z.array(z.boolean()).optional(),
  /**
   * GPS fixes as `[lat, lng]` (Strava's `latlng` stream). Transient: sync
   * simplifies it into {@link ActivityRoute} and drops it before storing.
   */
  latlng: z.array(z.tuple([z.number(), z.number()])).optional(),
});
export type ActivityStreams = z.infer<typeof ActivityStreams>;

/**
 * A run's detailed route (MAP-030), simplified in core from the GPS stream
 * (`simplifyRoute`, MAP-001) and stored on the cached activity, so it expires
 * with it (7-day Strava cache, GOAL.md §4).
 *
 * `distanceM` and `timeSec`, when present, are index-aligned with the decoded
 * `polyline` points: the cumulative distance (m) and elapsed time (s) of each
 * kept fix, taken from the `distance` and `time` streams. They are the track
 * the km markers and pace segments (MAP-002) are cut from.
 */
export const ActivityRoute = z.object({
  /** Google encoded polyline (precision 5) of the simplified GPS line. */
  polyline: z.string().min(1),
  /** Cumulative distance in metres at each polyline point. */
  distanceM: z.array(z.number()).optional(),
  /** Seconds from start at each polyline point. */
  timeSec: z.array(z.number()).optional(),
});
export type ActivityRoute = z.infer<typeof ActivityRoute>;

/**
 * A normalized activity. Stride maps Strava (and later FIT/GPX uploads) into
 * this shape so the rest of the system is source-agnostic.
 */
export const Activity = z.object({
  id: z.string(),
  source: ActivitySource,
  sportType: SportType,
  name: z.string(),
  /** ISO-8601 UTC start. */
  startDate: z.string(),
  /** ISO-8601 local start. */
  startDateLocal: z.string().optional(),
  timezone: z.string().optional(),
  /** Meters. */
  distance: z.number().nonnegative(),
  /** Seconds. */
  movingTime: z.number().nonnegative(),
  /** Seconds. */
  elapsedTime: z.number().nonnegative(),
  /** Meters. */
  totalElevationGain: z.number().nonnegative().default(0),
  elevHigh: z.number().optional(),
  elevLow: z.number().optional(),
  /** m/s. */
  averageSpeed: z.number().optional(),
  maxSpeed: z.number().optional(),
  averageHeartrate: z.number().optional(),
  maxHeartrate: z.number().optional(),
  hasHeartrate: z.boolean().default(false),
  averageCadence: z.number().optional(),
  /** Whether GPS/pace can be trusted (false for treadmill/manual). */
  trainer: z.boolean().default(false),
  manual: z.boolean().default(false),
  /**
   * Strava's raw `workout_type` number. Not the planned-session `WorkoutType`
   * enum: for runs 0 = default, 1 = race, 2 = long run, 3 = workout.
   */
  stravaWorkoutType: z.number().int().optional(),
  /** Whether the source marked this activity as a race (Strava run `workout_type === 1`, Garmin `eventType.typeKey === "race"`). */
  isRaceFlagged: z.boolean().optional(),
  /** Personal records set on this activity, as counted by the source. */
  prCount: z.number().int().nonnegative().optional(),
  /** Achievements (PRs, segment efforts, etc.) on this activity, as counted by the source. */
  achievementCount: z.number().int().nonnegative().optional(),
  /** The source's gear id (shoe) used for the activity. */
  gearId: z.string().optional(),
  /** Encoded summary polyline of the route (Google polyline encoding). */
  summaryPolyline: z.string().optional(),
  /** Detailed route from the GPS stream (MAP-030); absent without one. */
  route: ActivityRoute.optional(),
  streams: ActivityStreams.optional(),
  /** When Stride fetched/cached this record (ISO). Used for 7-day expiry. */
  fetchedAt: z.string().optional(),
});
export type Activity = z.infer<typeof Activity>;

/** A compact activity view for lists and LLM context (no streams). */
export const ActivitySummary = Activity.omit({ streams: true });
export type ActivitySummary = z.infer<typeof ActivitySummary>;
