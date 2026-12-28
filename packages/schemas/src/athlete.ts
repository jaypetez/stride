import { z } from 'zod';
import { ExperienceLevel, RaceDistance, Sex, Units } from './enums';

/**
 * The persistent athlete model. This is passed to the coach on every request so
 * constraints are never "forgotten." Threshold anchors (threshold speed + LTHR)
 * drive every training-load computation and should be recomputed every 4-6 weeks.
 */
export const AthleteProfile = z.object({
  id: z.string().default('me'),
  name: z.string().optional(),
  sex: Sex.default('unspecified'),
  age: z.number().int().positive().optional(),
  weightKg: z.number().positive().optional(),
  units: Units.default('metric'),
  experienceLevel: ExperienceLevel.default('intermediate'),

  // --- Physiological anchors (the foundation of every metric) ---
  /** Functional threshold running speed in m/s (pace sustainable ~1 hour). */
  thresholdSpeedMps: z.number().positive().optional(),
  /** Lactate threshold heart rate in bpm. */
  lthr: z.number().positive().optional(),
  /** Maximum heart rate in bpm (measured or estimated 208 - 0.7*age). */
  maxHr: z.number().positive().optional(),
  /** Resting heart rate in bpm. */
  restingHr: z.number().positive().optional(),
  /** Jack Daniels VDOT (pseudo-VO2max). */
  vdot: z.number().positive().optional(),
  /** ISO date the anchors were last recalculated. */
  anchorsUpdatedAt: z.string().optional(),

  // --- Coaching context ---
  goals: z.string().optional(),
  injuryHistory: z.array(z.string()).default([]),
  /** PAR-Q-style screening: true once the athlete confirms readiness. */
  medicalClearance: z.boolean().default(false),
  /** Screening flags raised during onboarding (e.g. "chest pain"). */
  healthFlags: z.array(z.string()).default([]),

  updatedAt: z.string().optional(),
});
export type AthleteProfile = z.infer<typeof AthleteProfile>;

/**
 * A strict calendar date `YYYY-MM-DD` that actually exists (rejects
 * `2026-02-30`, `07/09/2026`, garbage). Used to validate user-supplied plan
 * start / race dates at every surface (API, MCP, CLI) BEFORE planning.
 */
export const IsoDate = z
  .string()
  .regex(/^\d{4}-\d{2}-\d{2}$/, 'Expected a date in YYYY-MM-DD format')
  .refine((s) => {
    const ms = Date.parse(`${s}T00:00:00Z`);
    return Number.isFinite(ms) && new Date(ms).toISOString().slice(0, 10) === s;
  }, 'Not a real calendar date');

/** A day of the plan week: 1 = Monday ... 7 = Sunday (the plan's `day` numbering). */
export const PlanWeekday = z.number().int().min(1).max(7);

/**
 * PLAN-021: when the athlete can run. Stored with the goal (optional, so goals
 * written before it still load); {@link PlanPreferences.parse} of `{}` gives
 * the defaults: 5 run days, the long run on Sunday, kilometres.
 */
export const PlanPreferences = z.object({
  /** Running days per week, 3–7. The week template always keeps one rest day. */
  runDaysPerWeek: z.number().int().min(3).max(7).default(5),
  /** The long-run day, 1 (Monday) – 7 (Sunday). */
  longRunDay: PlanWeekday.default(7),
  /** Preferred days for quality (Q) sessions. */
  qualityDays: z.array(PlanWeekday).max(7).optional(),
  /**
   * Days the athlete cannot run; rest. The one exception is race week, which
   * needs three runs: with too few free days one easy run stays on such a day,
   * and the week's focus says it can be skipped.
   */
  unavailableDays: z.array(PlanWeekday).max(7).optional(),
  /** Display units for the plan. */
  units: z.enum(['km', 'mi']).default('km'),
  /**
   * #1219: the runner asks for long runs of 28 to 32 km in a marathon plan.
   * Absent means off. The plan builder decides whether they are safe.
   */
  extraLongRuns: z.boolean().optional(),
});
export type PlanPreferences = z.infer<typeof PlanPreferences>;
export type PlanPreferencesInput = z.input<typeof PlanPreferences>;

/** A goal race the plan is built toward. */
export const RaceGoal = z.object({
  distance: RaceDistance.default('10k'),
  /** Required when distance is "custom". */
  customDistanceM: z.number().positive().optional(),
  name: z.string().optional(),
  /** ISO date of the race. */
  date: z.string().optional(),
  /** Optional goal finish time in seconds. */
  goalTimeSec: z.number().positive().optional(),
  /** PLAN-021: the athlete's availability. Absent on older goals: use the defaults. */
  preferences: PlanPreferences.optional(),
});
export type RaceGoal = z.infer<typeof RaceGoal>;
