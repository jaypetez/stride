import { z } from 'zod';
import { IntensityLabel, LoadMethod } from './enums';

/** A heart-rate training zone (bpm bounds). */
export const HrZone = z.object({
  zone: z.number().int(),
  name: z.string(),
  minBpm: z.number(),
  maxBpm: z.number(),
});
export type HrZone = z.infer<typeof HrZone>;

/** A pace training zone expressed in speed (m/s) so bounds are monotonic. */
export const PaceZone = z.object({
  zone: z.number().int(),
  label: IntensityLabel,
  name: z.string(),
  minSpeedMps: z.number(),
  maxSpeedMps: z.number(),
});
export type PaceZone = z.infer<typeof PaceZone>;

export const Zones = z.object({
  hr: z.array(HrZone).default([]),
  pace: z.array(PaceZone).default([]),
});
export type Zones = z.infer<typeof Zones>;

/** Three-zone (polarized) time distribution used to steer toward ~80/20. */
export const ZoneDistribution = z.object({
  easySec: z.number().nonnegative(),
  moderateSec: z.number().nonnegative(),
  hardSec: z.number().nonnegative(),
  easyPct: z.number(),
  moderatePct: z.number(),
  hardPct: z.number(),
});
export type ZoneDistribution = z.infer<typeof ZoneDistribution>;

/** Computed metrics for a single activity. All numbers come from code, not the LLM. */
export const ActivityMetrics = z.object({
  activityId: z.string(),
  tss: z.number().nonnegative(),
  method: LoadMethod,
  intensityFactor: z.number().optional(),
  durationSec: z.number().nonnegative(),
  distanceM: z.number().nonnegative(),
  averageSpeedMps: z.number().optional(),
  /** Normalized Graded Pace expressed as speed (m/s). */
  gradeAdjustedSpeedMps: z.number().optional(),
  averagePaceSecPerKm: z.number().optional(),
  gradeAdjustedPaceSecPerKm: z.number().optional(),
  averageHr: z.number().optional(),
  /** NGP-or-speed / avg HR — aerobic efficiency. */
  efficiencyFactor: z.number().optional(),
  /** Pa:HR decoupling percent over a steady run. */
  aerobicDecouplingPct: z.number().optional(),
  /** Seconds spent in each HR zone, keyed by zone number. */
  hrZoneSeconds: z.record(z.string(), z.number()).optional(),
  /** Seconds spent in each pace zone, keyed by zone number. */
  paceZoneSeconds: z.record(z.string(), z.number()).optional(),
  zoneDistribution: ZoneDistribution.optional(),
});
export type ActivityMetrics = z.infer<typeof ActivityMetrics>;

/**
 * One pruned activity's training load within its day (#863): derived scalars
 * only, like the day total itself. See `DailyLoad.prunedLoads`.
 */
export const PrunedActivityLoad = z.object({
  tss: z.number().nonnegative(),
  durationSec: z.number().nonnegative(),
  distanceM: z.number().nonnegative(),
  method: LoadMethod,
  /** See `DailyLoad.otherDistanceM`. */
  otherDistanceM: z.number().nonnegative().optional(),
});
export type PrunedActivityLoad = z.infer<typeof PrunedActivityLoad>;

/**
 * One day of aggregated training load — the single source of truth downstream
 * (GOAL.md §7). This per-day aggregate is a *derived scientific metric* (like
 * CTL/ATL themselves), not a reproduction of Strava content: it carries no GPS,
 * streams, titles, or per-activity detail. It therefore persists durably even
 * though raw Strava activities expire at 7 days (GOAL.md §4).
 *
 * Compliance-conservative refinement: `activityIds` is retained only while a day
 * is still backed by retained raw activities (< 7 days). Once a day "freezes"
 * past the retention window its `activityIds` are zeroed (see
 * `LocalStore.upsertDailyLoads`), so we never keep a durable pointer to Strava
 * data we are no longer permitted to cache. The scalar aggregate stays.
 */
export const DailyLoad = z.object({
  /** YYYY-MM-DD (local). */
  date: z.string(),
  tss: z.number().nonnegative(),
  durationSec: z.number().nonnegative(),
  distanceM: z.number().nonnegative(),
  method: LoadMethod,
  activityIds: z.array(z.string()).default([]),
  /**
   * #1182: the part of `distanceM` that was not run (rides, walks, ...), so a
   * week's running distance outlives the 7-day cache. Absent when every metre
   * was run, and in days written before #1182 (a rebuild fills them in).
   */
  otherDistanceM: z.number().nonnegative().optional(),
  /**
   * #863: the derived load of activities counted in this day whose raw data was
   * pruned from the 7-day cache while another activity of the day is still
   * cached, keyed by activity id. Already included in `tss`/`durationSec`/
   * `distanceM`; kept so the next recompute of the day (from the activities
   * still cached) adds them back once, and drops one that is fetched again.
   * Dropped, like `activityIds`, once no cached activity backs the day.
   * Optional: files written before #863 have none.
   */
  prunedLoads: z.record(z.string(), PrunedActivityLoad).optional(),
});
export type DailyLoad = z.infer<typeof DailyLoad>;

/** A point on the Performance Management Chart. */
export const PmcPoint = z.object({
  date: z.string(),
  /** Chronic Training Load (fitness), 42-day EWMA. */
  ctl: z.number(),
  /** Acute Training Load (fatigue), 7-day EWMA. */
  atl: z.number(),
  /** Training Stress Balance (form) = yesterday's CTL - ATL. */
  tsb: z.number(),
});
export type PmcPoint = z.infer<typeof PmcPoint>;

export const AcwrFlag = z.enum(['low', 'ok', 'high', 'very_high']);
export type AcwrFlag = z.infer<typeof AcwrFlag>;

/** Acute:chronic workload ratio (EWMA method) — an injury-risk guardrail. */
export const AcwrPoint = z.object({
  date: z.string(),
  acwr: z.number(),
  acuteLoad: z.number(),
  chronicLoad: z.number(),
  flag: AcwrFlag,
});
export type AcwrPoint = z.infer<typeof AcwrPoint>;
