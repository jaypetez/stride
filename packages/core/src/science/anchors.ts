import type { Activity, AthleteProfile } from '@stride/schemas';
import { thresholdSpeedFromVdot, vdotFromEffort, vdotFromThresholdSpeed } from './vdot';
import { resolveCurrentVdot } from './vdot-resolver';

/**
 * Physiological anchors resolve threshold pace/speed and HR references from the
 * athlete profile, falling back to estimates when values are missing. Everything
 * downstream (load, zones, PMC) depends on these — recompute every 4-6 weeks.
 */

export function resolveMaxHr(profile: AthleteProfile): number | undefined {
  if (profile.maxHr) return profile.maxHr;
  if (profile.age) return 208 - 0.7 * profile.age; // Tanaka
  return undefined;
}

export function resolveLthr(profile: AthleteProfile): number | undefined {
  if (profile.lthr) return profile.lthr;
  const max = resolveMaxHr(profile);
  return max ? 0.9 * max : undefined;
}

export function resolveRestingHr(profile: AthleteProfile): number {
  return profile.restingHr ?? 60;
}

/**
 * Where the profile's threshold anchor came from (PLAN-004): `user` when the
 * profile holds a threshold pace, `profile` when it was derived from the
 * profile VDOT through {@link resolveCurrentVdot}.
 */
export type ThresholdAnchorSource = 'user' | 'profile';

/** The profile's threshold anchor: speed and VDOT always agree. */
export interface ThresholdAnchor {
  /** Threshold speed, m/s. */
  thresholdSpeedMps: number;
  /**
   * The anchor VDOT. `user`: the VDOT that threshold speed implies
   * ({@link vdotFromThresholdSpeed}, unrounded); `profile`: the resolver's VDOT
   * (1 dp).
   */
  vdot: number;
  source: ThresholdAnchorSource;
}

/**
 * Day the resolver measures the profile's age from when the anchors carry no
 * date. Only the provenance depends on it, never the VDOT (no loads are passed).
 */
const ANCHOR_UNDATED_AS_OF = '1970-01-01';

/**
 * The ONE threshold-anchor precedence rule (PLAN-004), used by every surface
 * (load, zones, race detection, planner, predictions, race recalibration):
 *
 * 1. A threshold pace in the profile (`thresholdSpeedMps`, entered by the
 *    athlete or written by a recalibration together with its VDOT) wins,
 *    source `user`; the anchor VDOT is the VDOT that pace implies.
 * 2. Otherwise the profile VDOT goes through {@link resolveCurrentVdot} and
 *    threshold speed = `thresholdSpeedFromVdot(resolved VDOT)`, source
 *    `profile`.
 * 3. Otherwise there is no anchor (`undefined`).
 *
 * So `resolveThresholdSpeed` and `currentAnchorVdot` can never disagree.
 * Zero values count as missing (JS truthiness), as before.
 */
export function resolveThresholdAnchor(profile: AthleteProfile): ThresholdAnchor | undefined {
  if (profile.thresholdSpeedMps) {
    return {
      thresholdSpeedMps: profile.thresholdSpeedMps,
      vdot: vdotFromThresholdSpeed(profile.thresholdSpeedMps),
      source: 'user',
    };
  }
  if (profile.vdot) {
    const resolved = resolveCurrentVdot({
      asOf: profile.anchorsUpdatedAt ?? ANCHOR_UNDATED_AS_OF,
      profile: { vdot: profile.vdot, updatedAt: profile.anchorsUpdatedAt ?? null },
    });
    if (resolved.vdot !== null && resolved.vdot > 0) {
      return {
        thresholdSpeedMps: thresholdSpeedFromVdot(resolved.vdot),
        vdot: resolved.vdot,
        source: 'profile',
      };
    }
  }
  return undefined;
}

/** Threshold speed (m/s) by the {@link resolveThresholdAnchor} precedence rule. */
export function resolveThresholdSpeed(profile: AthleteProfile): number | undefined {
  return resolveThresholdAnchor(profile)?.thresholdSpeedMps;
}

export interface EstimatedAnchors {
  vdot?: number;
  thresholdSpeedMps?: number;
  maxHr?: number;
  lthr?: number;
}

const RUN_TYPES = new Set(['run', 'trail_run', 'treadmill_run']);

/**
 * Estimate anchors from activity history. Threshold comes from the best (highest
 * VDOT) sustained effort; HR references come from observed maxima. This is a
 * pragmatic MVP heuristic — treat results as trends, not truth.
 */
export function estimateAnchors(activities: Activity[]): EstimatedAnchors {
  let bestVdot = 0;
  let maxHrObserved = 0;

  for (const a of activities) {
    if (a.maxHeartrate && a.maxHeartrate > maxHrObserved) {
      maxHrObserved = a.maxHeartrate;
    }
    if (!RUN_TYPES.has(a.sportType)) continue;
    // Skip manual (self-reported) and treadmill (belt-estimated distance)
    // efforts: their pace can't be trusted to fit a VDOT anchor.
    if (a.manual || a.trainer) continue;
    // Only efforts long enough to be meaningful (>= 10 min) and with distance.
    if (a.movingTime < 600 || a.distance <= 0) continue;
    const vdot = vdotFromEffort(a.distance, a.movingTime);
    if (vdot > bestVdot) bestVdot = vdot;
  }

  const result: EstimatedAnchors = {};
  if (bestVdot > 0) {
    result.vdot = Number(bestVdot.toFixed(1));
    result.thresholdSpeedMps = Number(thresholdSpeedFromVdot(bestVdot).toFixed(3));
  }
  if (maxHrObserved > 0) {
    result.maxHr = maxHrObserved;
    result.lthr = Number((0.9 * maxHrObserved).toFixed(0));
  }
  return result;
}
