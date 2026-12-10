import { z } from 'zod';
import { Units } from './enums';

/**
 * PLAN-044: the pace ladder view (`GET /paces`, `stride paces --json`, the web
 * "Paces" card). Core's `pacesView` builds it from the VDOT resolver (PLAN-003)
 * and `paceLadder` (PLAN-040); this schema validates what the surfaces emit.
 * Paces are whole seconds per km (or mile) and per 400 m.
 */

const DateKey = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);

export const PaceZoneLetter = z.enum(['E', 'M', 'T', 'I', 'R']);
export type PaceZoneLetter = z.infer<typeof PaceZoneLetter>;

export const PacesLane = z.object({
  zone: PaceZoneLetter,
  /** Index into the Night track `chart.zones` tokens (E 0 .. R 4). */
  zoneIndex: z.number().int().min(0).max(4),
  /** Daniels' name: Easy, Marathon, Threshold, Interval, Repetition. */
  name: z.string().min(1),
  slowSec: z.number().int().positive(),
  fastSec: z.number().int().positive(),
  /** `m:ss`; E as `slow–fast`. */
  label: z.string().min(1),
  per400SlowSec: z.number().int().positive(),
  per400FastSec: z.number().int().positive(),
  per400Label: z.string().min(1),
  /** Positions on the shared axis, 0 (slow end) to 1 (fast end). */
  from: z.number().min(0).max(1),
  to: z.number().min(0).max(1),
});
export type PacesLane = z.infer<typeof PacesLane>;

export const PacesLadder = z.object({
  vdot: z.number().positive(),
  units: Units,
  unit: z.enum(['/km', '/mi']),
  per400Unit: z.literal('/400 m'),
  axis: z.object({
    slowSec: z.number().int().positive(),
    fastSec: z.number().int().positive(),
    ticks: z.array(
      z.object({ sec: z.number().int(), label: z.string(), pos: z.number().min(0).max(1) }),
    ),
  }),
  lanes: z.array(PacesLane).length(5),
});
export type PacesLadder = z.infer<typeof PacesLadder>;

export const PacesProvenance = z.object({
  vdot: z.number().positive(),
  raw: z.number().nonnegative(),
  source: z.enum(['race', 'time_trial', 'profile', 'training']),
  sourceRef: z.string(),
  date: DateKey.nullable(),
  ageDays: z.number().int().nullable(),
  freshness: z.enum(['fresh', 'stale', 'expired']),
  underestimate: z.boolean(),
  distanceM: z.number().positive().nullable(),
  timeSec: z.number().positive().nullable(),
  distanceLabel: z.string().nullable(),
  adjustments: z.array(
    z.object({
      kind: z.enum(['altitude', 'heat', 'detraining']),
      applied: z.boolean(),
      factor: z.number().optional(),
      gapDays: z.number().optional(),
      addedSec: z.number().optional(),
      note: z.string(),
    }),
  ),
  /** The source race's Strava activity id ("View on Strava"); null otherwise. */
  stravaActivityId: z.string().nullable(),
  summary: z.string().min(1),
  plate: z.array(z.string().min(1)).min(2),
});
export type PacesProvenance = z.infer<typeof PacesProvenance>;

export const PacesView = z.object({
  asOf: DateKey,
  units: Units,
  vdot: z.number().positive().nullable(),
  provenance: PacesProvenance.nullable(),
  ladder: PacesLadder.nullable(),
  reason: z.string().optional(),
  links: z.object({ paces: z.url(), vdot: z.url() }),
  timeTrialHint: z.string().min(1),
});
export type PacesView = z.infer<typeof PacesView>;
