import {
  type AthleteProfile,
  PlanPreferences,
  type PlanPreferencesInput,
  PlanWeekday,
  RaceDistance,
  RaceGoal,
} from '@stride/schemas';
import { z } from 'zod';
import { DEMO_PROFILE, demoHistory } from './fixtures';
import { toDateKey } from './science/dates';
import { assessGoal, type GoalAssessment, predictRaces } from './science/predictions';
import { detectRaceResults } from './science/race';
import type { LocalStore } from './store/index';

/**
 * PLAN-025: the goal-time and custom-distance inputs every plan surface (CLI,
 * API, MCP) accepts, and the one rule for folding them into the stored goal.
 * Keeping the rule here means the three surfaces can never disagree, and the
 * fields are never silently dropped when a surface rebuilds the goal.
 */

/** Longest goal time accepted: 72 hours, comfortably past any running race. */
export const MAX_GOAL_TIME_SEC = 72 * 3600;
/** Longest custom race distance accepted: 500 km. */
export const MAX_CUSTOM_DISTANCE_M = 500_000;

/** A goal finish time in whole seconds. */
export const GoalTimeSec = z.number().int().positive().max(MAX_GOAL_TIME_SEC);
/** A custom race distance in meters (only with race `custom`). */
export const CustomDistanceM = z.number().positive().max(MAX_CUSTOM_DISTANCE_M);

/**
 * PLAN-026: availability on a plan request (API body, MCP args). Every field is
 * optional and merged over the stored preferences by {@link resolvePlanGoal}.
 */
export const PlanPreferencesRequest = z
  .object({
    runDaysPerWeek: z.number().int().min(3).max(7).optional(),
    longRunDay: PlanWeekday.optional(),
    qualityDays: z.array(PlanWeekday).max(7).optional(),
    unavailableDays: z.array(PlanWeekday).max(7).optional(),
    units: z.enum(['km', 'mi']).optional(),
    /** #1219: long runs of 28 to 32 km in a marathon plan, when they are safe. */
    extraLongRuns: z.boolean().optional(),
  })
  .strict();
export type PlanPreferencesRequest = z.infer<typeof PlanPreferencesRequest>;

/** The race choices a plan surface accepts (`custom` needs a distance). */
export const PLAN_RACE_CHOICES = RaceDistance.options;

/** Why a plan goal request was refused (surfaces map it to their own flag names). */
export type PlanGoalErrorCode =
  | 'build-has-no-race'
  | 'distance-needs-custom'
  | 'custom-needs-distance'
  | 'race-in-the-past'
  | 'invalid-preferences';

/** The fewest run days a week a plan needs (`PlanPreferences.runDaysPerWeek` minimum). */
export const MIN_PLAN_RUN_DAYS = 3;

export interface PlanGoalInput {
  /** `build` plans have no race: no date, goal time or custom distance. */
  build: boolean;
  race?: RaceDistance;
  date?: string;
  /** The reference day (YYYY-MM-DD): a race before it is over. */
  today: string;
  goalTimeSec?: number;
  customDistanceM?: number;
  /** PLAN-026: availability (run days, long-run day, ...) for this and later plans. */
  preferences?: PlanPreferencesInput;
}

/**
 * PLAN-026: the request's preferences over the stored ones (field by field,
 * defaults filled), or the stored ones untouched when the request has none.
 */
function mergedPreferences(
  stored: RaceGoal | null | undefined,
  input: PlanGoalInput,
): { preferences?: PlanPreferences } | { error: string; code: PlanGoalErrorCode } {
  if (input.preferences === undefined) {
    return stored?.preferences ? { preferences: stored.preferences } : {};
  }
  const defined = Object.fromEntries(
    Object.entries(input.preferences).filter(([, v]) => v !== undefined),
  );
  const parsed = PlanPreferences.safeParse({ ...stored?.preferences, ...defined });
  if (!parsed.success) {
    const detail = parsed.error.issues.map((i) => `${i.path.join('.')}: ${i.message}`).join('; ');
    return { error: `Invalid preferences — ${detail}`, code: 'invalid-preferences' };
  }
  // Off is the same as never asked for: nothing is stored.
  if (parsed.data.extraLongRuns === false) delete parsed.data.extraLongRuns;
  const free = 7 - new Set(parsed.data.unavailableDays ?? []).size;
  if (free < MIN_PLAN_RUN_DAYS) {
    return {
      error: `Leave at least ${MIN_PLAN_RUN_DAYS} days a week to run (unavailable days leave ${free}).`,
      code: 'invalid-preferences',
    };
  }
  return { preferences: parsed.data };
}

/**
 * Build the plan's goal from the request and the stored goal.
 *
 * - The race distance falls back to the stored one, then `10k`.
 * - `customDistanceM` and `goalTimeSec` fall back to the stored values when the
 *   request leaves them out, but only while the race is the same one (same
 *   distance, and for `custom` the same meters): a 10k goal time is never
 *   carried onto a new marathon goal.
 * - The athlete's `preferences` (PLAN-021) are always carried over; the
 *   request's `preferences` (PLAN-026) are merged over them, field by field.
 * - The race date falls back to the stored one, only while the race is the same
 *   one and still to come (#1165). A requested date before `today` is an error.
 * - `custom` without a distance, a distance on a standard race, and any of the
 *   race fields on a `build` plan are errors.
 */
export function resolvePlanGoal(
  stored: RaceGoal | null | undefined,
  input: PlanGoalInput,
): { goal: RaceGoal } | { error: string; code: PlanGoalErrorCode } {
  const prefs = mergedPreferences(stored, input);
  if ('error' in prefs) return prefs;
  if (input.build) {
    if (input.goalTimeSec !== undefined || input.customDistanceM !== undefined) {
      return {
        error: 'A build plan has no race; drop the goal time and custom distance.',
        code: 'build-has-no-race',
      };
    }
    const distance = input.race ?? stored?.distance ?? '10k';
    return {
      goal: RaceGoal.parse({
        distance,
        name: (stored?.distance === distance ? stored.name : undefined) ?? distance,
        ...prefs,
      }),
    };
  }
  const distance = input.race ?? stored?.distance ?? '10k';
  const sameDistance = stored != null && stored.distance === distance;
  if (distance !== 'custom' && input.customDistanceM !== undefined) {
    return { error: 'A custom distance needs race "custom".', code: 'distance-needs-custom' };
  }
  const customDistanceM =
    distance === 'custom'
      ? (input.customDistanceM ?? (sameDistance ? stored?.customDistanceM : undefined))
      : undefined;
  if (distance === 'custom' && customDistanceM === undefined) {
    return { error: 'A custom race needs a distance in meters.', code: 'custom-needs-distance' };
  }
  if (input.date !== undefined && toDateKey(input.date) < input.today) {
    return { error: 'The race date is in the past.', code: 'race-in-the-past' };
  }
  const sameRace = sameDistance && stored?.customDistanceM === customDistanceM;
  const goalTimeSec = input.goalTimeSec ?? (sameRace ? stored?.goalTimeSec : undefined);
  const storedDate =
    sameRace && stored?.date !== undefined && toDateKey(stored.date) >= input.today
      ? stored.date
      : undefined;
  return {
    goal: RaceGoal.parse({
      distance,
      // A stored name belongs to its race (#865): a new race is named after its distance.
      name: (sameRace ? stored?.name : undefined) ?? distance,
      date: input.date ?? storedDate,
      ...(customDistanceM !== undefined ? { customDistanceM } : {}),
      ...(goalTimeSec !== undefined ? { goalTimeSec } : {}),
      // PLAN-021: availability belongs to the athlete, not the race: always kept.
      ...prefs,
    }),
  };
}

/**
 * The goal rating a plan response carries: {@link assessGoal}, plus
 * `suggestedGoalSec` (the current Daniels prediction) when the goal is
 * unrealistic, so the athlete sees a time worth aiming for instead.
 */
export interface PlanGoalAssessment extends GoalAssessment {
  suggestedGoalSec?: number;
}

export function planGoalAssessment(
  goal: RaceGoal | null,
  ctx: {
    profile: AthleteProfile;
    raceResults?: Parameters<typeof predictRaces>[0]['raceResults'];
    timeTrials?: Parameters<typeof predictRaces>[0]['timeTrials'];
    asOfDate: string;
  },
): PlanGoalAssessment {
  const assessment = assessGoal(goal, predictRaces(ctx));
  if (assessment.rating === 'unrealistic' && assessment.predictedTimeSec !== undefined) {
    return { ...assessment, suggestedGoalSec: assessment.predictedTimeSec };
  }
  return assessment;
}

/** Demo: rated against the races detected in the bundled history. */
export function demoPlanGoalAssessment(goal: RaceGoal | null, nowIso: string): PlanGoalAssessment {
  const raceResults = detectRaceResults(demoHistory(), { profile: DEMO_PROFILE }, nowIso);
  return planGoalAssessment(goal, { profile: DEMO_PROFILE, raceResults, asOfDate: nowIso });
}

/** Live: rated against the store's resolved race results (overrides win). */
export async function loadPlanGoalAssessment(
  store: LocalStore,
  goal: RaceGoal | null,
  profile: AthleteProfile,
  asOfDate: string,
): Promise<PlanGoalAssessment> {
  const [raceResults, timeTrials] = await Promise.all([
    store.loadResolvedRaceResults(),
    store.loadTimeTrials(),
  ]);
  return planGoalAssessment(goal, { profile, raceResults, timeTrials, asOfDate });
}
