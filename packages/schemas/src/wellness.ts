import { z } from 'zod';
import { IsoDate } from './athlete';

/**
 * One morning wellness check-in (RACE-023). Strava has no resting heart rate,
 * so the athlete enters it by hand (web check-in, `stride wellness add`,
 * `stride next --rhr`, `POST /wellness`). One record per calendar day: a later
 * entry for the same date replaces the earlier one. Stored durably in the local
 * store (`wellness.json`); it is the athlete's own data, not Strava content, so
 * the 7-day Strava cache expiry does not apply.
 */
export const WellnessDay = z.object({
  /** The athlete's local calendar day, YYYY-MM-DD. */
  date: IsoDate,
  /** Morning resting heart rate, bpm. */
  restingHr: z.number().int().min(25).max(150),
  /** Heart-rate variability (RMSSD, ms), when the athlete has it. Stored, not yet scored. */
  hrv: z.number().positive().max(300).optional(),
  /** Hours slept last night. Stored, not yet scored. */
  sleepHours: z.number().min(0).max(24).optional(),
});
export type WellnessDay = z.infer<typeof WellnessDay>;

/**
 * The illness check-in the CLI and the API keep (`check-in.json`, #1279): what
 * kind it was and the days, never the words of the note. The same three fields
 * as the app's kept answer. Strict: anything else in the file makes it one that
 * cannot be read, and then training is paused.
 */
export const StoredCheckIn = z.strictObject({
  symptom: z.enum(['cardiac', 'systemic', 'above_neck']),
  /** The last day it was reported (YYYY-MM-DD). */
  answeredOn: IsoDate,
  /** The first day of this spell (YYYY-MM-DD). */
  since: IsoDate,
});
export type StoredCheckIn = z.infer<typeof StoredCheckIn>;

/**
 * All that `check-in.json` holds: the answer, or once "I feel fine" or a clearance
 * ended it, only the last day it held (as the app keeps its sick days). The longer
 * marathon long runs wait after that day. No kind, and gone when nothing waits.
 */
export const CheckInFile = z.union([StoredCheckIn, z.strictObject({ lastHeld: IsoDate })]);
export type CheckInFile = z.infer<typeof CheckInFile>;

/**
 * Resting-HR trend verdict. `elevated` is a possible sign of illness, poor
 * recovery or overreaching; `insufficient_data` means there were too few
 * readings to judge (the trend then never penalises readiness).
 */
export const RhrFlag = z.enum(['normal', 'elevated', 'insufficient_data']);
export type RhrFlag = z.infer<typeof RhrFlag>;

/**
 * The resting-HR trend computed in core by `restingHrTrend` (every number is
 * computed in code). Windows end on `asOf`: the recent window is the last 7
 * days, the baseline the 30 days before that. Numbers are `null` when their
 * window has no readings.
 */
export const RhrTrend = z.object({
  /** Reference day, YYYY-MM-DD. */
  asOf: z.string(),
  flag: RhrFlag,
  /** One plain-language sentence explaining the flag. */
  reason: z.string(),
  /** The most recent reading in the recent window. */
  latest: z.number().nullable(),
  latestDate: z.string().nullable(),
  /** Mean of the readings in the recent 7-day window (1 dp). */
  mean7: z.number().nullable(),
  /** Mean of the readings in the 30-day baseline window (1 dp). */
  baseline: z.number().nullable(),
  /** Population standard deviation of the baseline readings (1 dp). */
  sd: z.number().nullable(),
  /** latest - baseline (1 dp). */
  latestDelta: z.number().nullable(),
  /** mean7 - baseline (1 dp). */
  mean7Delta: z.number().nullable(),
  /** Lower / upper edge of the normal band around the baseline (1 dp). Above the upper edge is elevated. */
  bandLow: z.number().nullable(),
  bandHigh: z.number().nullable(),
  /** Readings in the recent and baseline windows. */
  recentCount: z.number().int(),
  baselineCount: z.number().int(),
});
export type RhrTrend = z.infer<typeof RhrTrend>;

/** Readiness band. `unknown` = not enough resting-HR data (neutral, never downgrades). */
export const ReadinessLevel = z.enum(['high', 'moderate', 'low', 'unknown']);
export type ReadinessLevel = z.infer<typeof ReadinessLevel>;

/**
 * Today's readiness to train (RACE-023), computed in core by `readiness` from
 * the resting-HR trend and form/workload (TSB, ACWR). This, and only this, is
 * what the coach sees: a score and its reasons, never the raw resting-HR series.
 */
export const Readiness = z.object({
  /** 0-100; 50 (neutral) when there is not enough resting-HR data. */
  score: z.number().int().min(0).max(100),
  level: ReadinessLevel,
  /** Explicit, ordered reasons behind the score (resting HR first, then form, then workload). */
  reasons: z.array(z.string()),
  /** True when the resting-HR trend had too few readings to judge. */
  insufficientData: z.boolean(),
});
export type Readiness = z.infer<typeof Readiness>;
