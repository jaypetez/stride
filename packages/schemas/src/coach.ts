import { z } from 'zod';
import { Activity } from './activity';
import { AthleteProfile, RaceGoal } from './athlete';
import {
  IntensityLabel,
  LoadMethod,
  PlanPhase,
  SportType,
  StepIntensity,
  StepKind,
  WorkoutType,
} from './enums';
import { AcwrPoint, PmcPoint, ZoneDistribution } from './metrics';
import { Readiness } from './wellness';

/**
 * The kind of plan (MVP-026). `race` periodizes toward a goal race (base ->
 * build -> peak -> taper, race on the last day); `build` is a no-race fitness
 * block of 4-16 weeks (base then build, recovery every 4th week, no peak,
 * taper or race session). Absent means `race`, so older plans stay valid.
 */
export const PlanKind = z.enum(['race', 'build']);
export type PlanKind = z.infer<typeof PlanKind>;

/**
 * What the athlete has actually been doing lately, used to seed a new plan's
 * starting volume, long run and paces (MVP-026 shows it in the UI). Computed in
 * core by `fitnessSeed`: running only, the 28 days ending on the reference day
 * (VDOT from the last 56 days). Absent when there are fewer than 3 runs.
 */
export const FitnessSeed = z.object({
  /** Average running minutes per week over the last 28 days. */
  weeklyMinutes: z.number(),
  /** Longest single run (moving time, minutes) in the last 28 days. */
  longestRunMin: z.number(),
  /** Best VDOT from qualifying runs in the last 56 days; null when none qualify. */
  vdot: z.number().nullable(),
  /** Runs in the last 28 days. */
  runCount: z.number().int(),
});
export type FitnessSeed = z.infer<typeof FitnessSeed>;

/**
 * Heat-adjusted pacing (RACE-022), computed in core by `heatAdjustmentPct` from
 * the athlete-supplied temperature and dew point (temperature + dew point in °F
 * table). `pct` is the pace slowdown percent; `null` with `notRecommended` when
 * the sum is above 180 °F (hard running not recommended).
 */
export const HeatAdjustment = z.object({
  tempC: z.number(),
  dewPointC: z.number(),
  /** Temperature °F + dew point °F (1 dp). */
  sumF: z.number(),
  /** Pace slowdown percent (1 dp); null when `notRecommended`. */
  pct: z.number().nullable(),
  notRecommended: z.boolean(),
});
export type HeatAdjustment = z.infer<typeof HeatAdjustment>;

/** The heat adjustment applied to a workout: the conditions plus the unadjusted pace. */
export const WorkoutHeat = HeatAdjustment.extend({
  /** The target pace before the heat adjustment (s/km), when the session had one. */
  basePaceSecPerKm: z.number().optional(),
});
export type WorkoutHeat = z.infer<typeof WorkoutHeat>;

/**
 * The pre-computed "facts" bundle handed to Claude. Every number here is
 * computed deterministically in core; the LLM only reasons over it.
 */
export const CoachContext = z.object({
  generatedAt: z.string(),
  /** The athlete's local day (YYYY-MM-DD). Absent: the day of `generatedAt`, which can be UTC. */
  today: z.string().optional(),
  profile: AthleteProfile,
  /** Latest fitness/fatigue/form. */
  fitness: PmcPoint.optional(),
  acwr: AcwrPoint.optional(),
  /** CTL change per week (ramp rate). */
  rampRatePerWeek: z.number().optional(),
  /** Rolling 7-day intensity distribution. */
  weeklyDistribution: ZoneDistribution.optional(),
  weeklyVolumeKm: z.number().optional(),
  /** Most recent activities as compact summaries. */
  recentActivities: z.array(
    z.object({
      date: z.string(),
      name: z.string(),
      sportType: SportType,
      distanceKm: z.number(),
      durationSec: z.number(),
      tss: z.number(),
      loadMethod: LoadMethod,
      avgHr: z.number().optional(),
      avgPaceSecPerKm: z.number().optional(),
      /** Seconds in the hard zone, by heart rate, else by pace (`activityZoneSeconds`, as `weeklyDistribution`). */
      hardSec: z.number().optional(),
    }),
  ),
  goal: RaceGoal.optional(),
  daysToRace: z.number().optional(),
  planPhase: PlanPhase.optional(),
  /** Recent training that seeds a new plan (absent with fewer than 3 recent runs). */
  fitnessSeed: FitnessSeed.optional(),
  /**
   * Today's readiness (RACE-023): a computed score + reasons from the resting-HR
   * trend and form/workload. Absent when the caller supplied no wellness data.
   * The coach never sees the raw resting-HR series, only this.
   */
  readiness: Readiness.optional(),
  /**
   * Today's heat adjustment (RACE-022), when the athlete supplied temperature
   * and dew point. The coach sees only these computed numbers.
   */
  heat: HeatAdjustment.optional(),
  notes: z.string().optional(),
});
export type CoachContext = z.infer<typeof CoachContext>;

/** A pace band for a structured step (s/km); `fastSecPerKm` <= `slowSecPerKm`. */
export const StepPaceRange = z
  .object({
    fastSecPerKm: z.number().positive(),
    slowSecPerKm: z.number().positive(),
  })
  .refine((r) => r.fastSecPerKm <= r.slowSecPerKm, {
    message: 'fastSecPerKm must not be slower than slowSecPerKm',
  });
export type StepPaceRange = z.infer<typeof StepPaceRange>;

/**
 * One leaf step of a structured workout (PLAN-010): at least one of
 * `distanceM`/`durationSec`; the other is derived in core from the pace-range
 * midpoint (`sessionTotals`).
 */
export const SimpleStep = z
  .object({
    kind: StepKind,
    intensity: StepIntensity,
    distanceM: z.number().positive().optional(),
    durationSec: z.number().positive().optional(),
    paceRange: StepPaceRange.optional(),
    note: z.string().optional(),
  })
  .refine((s) => s.distanceM !== undefined || s.durationSec !== undefined, {
    message: 'a step needs a distanceM or a durationSec',
  });
export type SimpleStep = z.infer<typeof SimpleStep>;

/**
 * A repeat block: `steps` run `repeat` times. Only one level of nesting: a
 * repeat holds leaf steps, never another repeat.
 */
export const RepeatStep = z.object({
  repeat: z.number().int().min(1),
  steps: z.array(SimpleStep).min(1),
});
export type RepeatStep = z.infer<typeof RepeatStep>;

/** A structured workout step: a leaf step or a one-level repeat block (PLAN-010). */
export const WorkoutStep = z.union([RepeatStep, SimpleStep]);
export type WorkoutStep = z.infer<typeof WorkoutStep>;

/** A single prescribed workout. Also used as a plan "session." */
export const WorkoutSuggestion = z.object({
  type: WorkoutType,
  label: IntensityLabel.optional(),
  title: z.string(),
  description: z.string(),
  /** ISO date, when scheduled. */
  date: z.string().optional(),
  targetDistanceM: z.number().optional(),
  targetDurationSec: z.number().optional(),
  targetPaceSecPerKm: z.number().optional(),
  targetHrZone: z.number().int().optional(),
  targetTss: z.number().optional(),
  rationale: z.string(),
  /** RACE-022: the heat adjustment applied to the target pace, when conditions were given. */
  heat: WorkoutHeat.optional(),
  /**
   * PLAN-010: the session's structure. When present, `targetDistanceM` and
   * `targetDurationSec` equal `sessionTotals(steps)` (core). Absent on legacy sessions.
   */
  steps: z.array(WorkoutStep).optional(),
  /** PLAN-010: the VDOT the session was paced from; preferred over inverting the pace. */
  vdot: z.number().positive().optional(),
  /** PLAN-010: the threshold speed (m/s) the session was paced from; preferred over `vdot`. */
  thresholdSpeedMps: z.number().positive().optional(),
  /** PLAN-010: workout-library id (filled by PLAN-011). */
  libraryId: z.string().optional(),
  /** PLAN-010: citation for the workout, e.g. "DRF4 Table 4.2 B3" (filled by PLAN-011). */
  source: z.string().optional(),
});
export type WorkoutSuggestion = z.infer<typeof WorkoutSuggestion>;

export const PlanDay = z.object({
  /** 1 = Monday … 7 = Sunday. */
  day: z.number().int().min(1).max(7),
  date: z.string().optional(),
  sessions: z.array(WorkoutSuggestion),
});
export type PlanDay = z.infer<typeof PlanDay>;

/**
 * Daniels' season phases (PLAN-020, DRF4 ch. 10): I foundation and injury
 * prevention, II early quality, III transition quality, IV final quality.
 * A new enum, so no stored-plan enum changes; the legacy {@link PlanPhase}
 * is derived from it by `danielsToPlanPhase` in `@stride/core`.
 */
export const DanielsPhase = z.enum(['I', 'II', 'III', 'IV']);
export type DanielsPhase = z.infer<typeof DanielsPhase>;

export const PlanWeek = z.object({
  weekNumber: z.number().int().positive(),
  phase: PlanPhase,
  /**
   * Daniels phase of this week (PLAN-020). Optional and additive: plans
   * written before it have none, and `phase` keeps the legacy enum via the
   * fixed mapping I -> base, II/III -> build, IV -> peak.
   */
  danielsPhase: DanielsPhase.optional(),
  focus: z.string(),
  targetTss: z.number().optional(),
  targetDistanceKm: z.number().optional(),
  /**
   * PLAN-013: Daniels' back-to-back Q days (an I session, then a T session the
   * next day; DRF4 ch. 10) are allowed in this week. The load guardrail honours
   * it only in a race week (a week holding a `race` session) of a
   * `methodology: 'daniels'` plan. Optional and additive.
   */
  allowBackToBackQ: z.boolean().optional(),
  /**
   * #1219: this week's long run may go past the normal limits, up to those of
   * the option for longer marathon long runs. Set by the plan builder only;
   * absent means the normal limits. Optional and additive.
   */
  extraLongRun: z.boolean().optional(),
  days: z.array(PlanDay),
});
export type PlanWeek = z.infer<typeof PlanWeek>;

/**
 * How a plan was built (PLAN-012/013). `daniels` plans get the Daniels and
 * evidence-based load guardrails; absent = legacy plan, legacy checks only.
 */
export const PlanMethodology = z.enum(['daniels']);
export type PlanMethodology = z.infer<typeof PlanMethodology>;

/**
 * Where a VDOT checkpoint's new value came from (PLAN-032): a race or time
 * trial that proved it, or the unproven +1 step after 4 weeks of completed
 * quality work (DRF4 ch. 2).
 */
export const PlanCheckpointSource = z.enum(['race', 'time_trial', 'unproven']);
export type PlanCheckpointSource = z.infer<typeof PlanCheckpointSource>;

/**
 * A recorded change of the plan's training VDOT (PLAN-032). Sessions from
 * `date` on were re-paced at `to`; earlier sessions keep the paces they were
 * run at. The VDOT chart (PLAN-045) reads `date` and `to`.
 */
export const PlanCheckpoint = z.object({
  /** The day the new VDOT applies from (YYYY-MM-DD). */
  date: z.string(),
  /** The training VDOT before the change. */
  from: z.number().positive(),
  /** The training VDOT after the change. */
  to: z.number().positive(),
  source: PlanCheckpointSource,
  /** The race's activity id or the time trial's id, for a proven raise. */
  sourceRef: z.string().optional(),
  /** Why, in one plain sentence. */
  reason: z.string().max(500),
});
export type PlanCheckpoint = z.infer<typeof PlanCheckpoint>;

/** A race inside a plan, run before the goal race (never the goal race itself). */
export const TuneUpRace = z.object({
  /** Race day (YYYY-MM-DD). */
  date: z.string(),
  distanceM: z.number().positive(),
  name: z.string().optional(),
});
export type TuneUpRace = z.infer<typeof TuneUpRace>;

/**
 * Days a plan must keep off (`rest`), easy only (`easy`) or shorter (`light`),
 * whatever a later re-plan builds there: time off the athlete asked for, or
 * the days after a pain check-in. A hold only ever takes running away.
 */
export const PlanHold = z.object({
  /** First and last day (YYYY-MM-DD), both included. */
  from: z.string(),
  to: z.string(),
  kind: z.enum(['rest', 'easy', 'light']),
  /** The share of each planned run that stays (`easy` and `light`); absent = 1. */
  share: z.number().positive().max(1).optional(),
  cause: z.enum(['time_off', 'pain']),
});
export type PlanHold = z.infer<typeof PlanHold>;

export const TrainingPlan = z.object({
  id: z.string(),
  createdAt: z.string(),
  /** Plan kind (MVP-026); absent = `race`. Only build plans set it. */
  kind: PlanKind.optional(),
  /** PLAN-013: the planning methodology; absent = legacy plan. Optional and additive. */
  methodology: PlanMethodology.optional(),
  goal: RaceGoal,
  startDate: z.string(),
  endDate: z.string().optional(),
  summary: z.string().optional(),
  /**
   * PLAN-031: the plan's revision, 1 for a plan as built and +1 per re-plan.
   * Optional and additive: absent = 1.
   */
  revision: z.number().int().positive().optional(),
  /** PLAN-031: the day (YYYY-MM-DD) the last re-plan regenerated the plan from. */
  replannedFrom: z.string().optional(),
  /** PLAN-031: why the plan was last re-planned (free text). */
  replanReason: z.string().max(500).optional(),
  /**
   * PLAN-032: every change of the training VDOT during the plan, oldest
   * first. Optional and additive: absent = no checkpoint yet.
   */
  checkpoints: z.array(PlanCheckpoint).optional(),
  weeks: z.array(PlanWeek),
  /** Races inside the plan, oldest first. Optional and additive; every re-plan keeps them. */
  tuneUps: z.array(TuneUpRace).optional(),
  /** Days off and easy days a re-plan must keep. Optional and additive. */
  holds: z.array(PlanHold).optional(),
  /**
   * Set once the race was brought forward with no time for a new taper: the
   * race day (YYYY-MM-DD) later corrections are counted from. While it is set
   * the training only gets easier. Internal: never shown. A re-plan with room
   * for a new taper drops it.
   * Optional and additive: absent = `goal.date`.
   */
  raceBuiltFor: z.string().optional(),
  /**
   * The last day (YYYY-MM-DD) without a longer long run (#1219), after a break,
   * an illness, an injury or pain, or after a longer long run of the plan it
   * replaced. Only for a plan that asks for them.
   * Optional and additive: absent = no such day.
   */
  longRunsNotUntil: z.string().optional(),
});
export type TrainingPlan = z.infer<typeof TrainingPlan>;

/**
 * A STRUCTURAL plan proposal from the LLM (Option A). The model chooses the
 * shape of the block — the phase per week, and per day a workout type, a short
 * emphasis, and a rationale — but NEVER any numbers. Deterministic code
 * materializes each proposed session into a real `WorkoutSuggestion` via
 * `makeSession`, so every load/pace/distance still comes from the athlete's
 * anchors. This schema is passed to structured outputs (`messages.parse` +
 * `zodOutputFormat`); the compute-in-code rule is preserved by construction.
 */
export const LlmPlanDay = z.object({
  /** 1 = Monday … 7 = Sunday. */
  dayOfWeek: z.number().int().min(1).max(7),
  workoutType: WorkoutType,
  /** A short physiological emphasis for the day (e.g. "aerobic base"). */
  emphasis: z.string(),
  /** The "why" for this session — surfaced by the Explainer behavior. */
  rationale: z.string(),
  /**
   * PLAN-027: a workout-library id for a quality slot, chosen ONLY from the ids
   * the code offers for that slot in the prompt. Code builds the session from
   * the id at the athlete's paces; any other id is ignored. Optional, so older
   * proposals stay valid.
   */
  libraryId: z.string().optional(),
});
export type LlmPlanDay = z.infer<typeof LlmPlanDay>;

export const LlmPlanWeek = z.object({
  weekNumber: z.number().int().positive(),
  phase: PlanPhase,
  days: z.array(LlmPlanDay),
});
export type LlmPlanWeek = z.infer<typeof LlmPlanWeek>;

export const LlmPlanProposal = z.object({
  weeks: z.array(LlmPlanWeek),
});
export type LlmPlanProposal = z.infer<typeof LlmPlanProposal>;

/** Output of analyzing one workout. `disclaimer` is attached to EVERY output. */
export const AnalysisResult = z.object({
  activity: Activity.omit({ streams: true }),
  headline: z.string(),
  explanation: z.string(),
  flags: z.array(z.string()).default([]),
  /** Standard safety disclaimer, present on every coach output. */
  disclaimer: z.string(),
});
export type AnalysisResult = z.infer<typeof AnalysisResult>;

export const RedFlagSeverity = z.enum(['info', 'warning', 'stop']);
export type RedFlagSeverity = z.infer<typeof RedFlagSeverity>;

/** A safety signal detected deterministically before/around LLM calls. */
export const RedFlag = z.object({
  severity: RedFlagSeverity,
  message: z.string(),
  source: z.string(),
});
export type RedFlag = z.infer<typeof RedFlag>;

/**
 * Strength of the evidence behind a guardrail rule (PLAN-013): `moderate` and
 * `strong` rules may fail a plan; `weak` ones only warn.
 */
export const EvidenceStrength = z.enum(['strong', 'moderate', 'weak']);
export type EvidenceStrength = z.infer<typeof EvidenceStrength>;

/** A plan guardrail violation found by the deterministic validator. */
export const GuardrailViolation = z.object({
  rule: z.string(),
  message: z.string(),
  severity: z.enum(['warning', 'error']),
  weekNumber: z.number().int().optional(),
  /** PLAN-013: evidence rating of the rule; absent on legacy rules. */
  evidence: EvidenceStrength.optional(),
});
export type GuardrailViolation = z.infer<typeof GuardrailViolation>;

export const PlanValidation = z.object({
  valid: z.boolean(),
  violations: z.array(GuardrailViolation).default([]),
  /** True when the validator had to repair the proposed plan to make it valid. */
  repaired: z.boolean().default(false),
});
export type PlanValidation = z.infer<typeof PlanValidation>;

// --- Safety envelopes (every coach output carries a disclaimer + flags) ---

/**
 * The next-workout result. It IS the prescribed `WorkoutSuggestion` (so existing
 * callers keep working) plus the standard `disclaimer` and any safety `flags`.
 */
export const NextWorkoutResult = WorkoutSuggestion.extend({
  disclaimer: z.string(),
  flags: z.array(z.string()).default([]),
});
export type NextWorkoutResult = z.infer<typeof NextWorkoutResult>;

/** The plan result envelope: the plan, its validation, plus disclaimer + flags. */
export const PlanResult = z.object({
  plan: TrainingPlan,
  validation: PlanValidation,
  disclaimer: z.string(),
  flags: z.array(z.string()).default([]),
  /** The recent training the plan was seeded from; absent for an unseeded plan. */
  seed: FitnessSeed.optional(),
  /**
   * #1219: whether the plan has the longer marathon long runs the runner asked
   * for, and why not. Absent when they did not ask.
   */
  extraLongRuns: z
    .object({ on: z.boolean(), refusal: z.string().optional(), reason: z.string().optional() })
    .optional(),
  /** A STOP flag: `plan` is a week of rest to show, never to save over a stored plan. */
  halted: z.literal(true).optional(),
});
export type PlanResult = z.infer<typeof PlanResult>;

// --- Plan progress (PLAN-030): planned sessions matched to activities ---

/**
 * The outcome of one planned session (PLAN-030, ENGINE-006). `completed`,
 * `partial` and `missed` come from the matcher (`matchPlan` in core);
 * `skipped` is only ever set by the user. A new enum: no stored-plan enum
 * (`PlanPhase`, `WorkoutType`, `IntensityLabel`) changes.
 */
export const PlanSessionStatus = z.enum(['completed', 'partial', 'missed', 'skipped']);
export type PlanSessionStatus = z.infer<typeof PlanSessionStatus>;

/**
 * A user override of one session (`stride plan mark`, `PATCH /plan/progress/:key`):
 * `done` forces `completed`, `skipped` marks it skipped, `unlink` stops any
 * activity matching it. Overrides always win over the matcher.
 */
export const PlanProgressAction = z.enum(['done', 'skipped', 'unlink']);
export type PlanProgressAction = z.infer<typeof PlanProgressAction>;

/** A session key: the session's date and its index within that day, e.g. `2026-07-06.0`. */
export const PlanSessionKey = z.string().regex(/^\d{4}-\d{2}-\d{2}\.\d{1,2}$/);
export type PlanSessionKey = z.infer<typeof PlanSessionKey>;

/** One planned session's progress: its status and, when matched, the activity's actuals. */
export const PlanProgressEntry = z.object({
  key: PlanSessionKey,
  /** The session's date (YYYY-MM-DD). */
  date: z.string(),
  /** The session's index within its day's `sessions`. */
  index: z.number().int().nonnegative(),
  status: PlanSessionStatus,
  /** The matched activity, when one fulfils the session. */
  activityId: z.string().optional(),
  actualDistanceM: z.number().nonnegative().optional(),
  actualDurationSec: z.number().nonnegative().optional(),
  actualPaceSecPerKm: z.number().positive().optional(),
  /** When the activity was first matched to this session (ISO). */
  matchedAt: z.string().optional(),
  /** Who decided the status: the matcher or a user override. */
  source: z.enum(['matcher', 'user']),
});
export type PlanProgressEntry = z.infer<typeof PlanProgressEntry>;

export const PlanProgressOverride = z.object({
  key: PlanSessionKey,
  action: PlanProgressAction,
  setAt: z.string(),
});
export type PlanProgressOverride = z.infer<typeof PlanProgressOverride>;

/**
 * Durable plan progress (`plan-progress.json`), written at sync so a matched
 * session outlives the 7-day raw Strava prune. Tied to one plan by `planId`;
 * a new plan starts with empty progress.
 */
export const PlanProgress = z.object({
  planId: z.string(),
  updatedAt: z.string(),
  /** Sessions with a decided status; a pending (future, unmatched) session has no entry. */
  entries: z.array(PlanProgressEntry),
  overrides: z.array(PlanProgressOverride).default([]),
});
export type PlanProgress = z.infer<typeof PlanProgress>;

/** Session counts for a plan's progress (rest days are not counted). */
export const PlanProgressSummary = z.object({
  planId: z.string(),
  asOf: z.string(),
  total: z.number().int().nonnegative(),
  completed: z.number().int().nonnegative(),
  partial: z.number().int().nonnegative(),
  missed: z.number().int().nonnegative(),
  skipped: z.number().int().nonnegative(),
  pending: z.number().int().nonnegative(),
  /** Completed (partial counts half) / decided sessions, percent (0 dp); null with none decided. */
  adherencePct: z.number().nullable(),
});
export type PlanProgressSummary = z.infer<typeof PlanProgressSummary>;

// --- Read-only §8 tool input schemas (shared by the coach runner + MCP) ---

export const GetTrainingLoadInput = z.object({});
export type GetTrainingLoadInput = z.infer<typeof GetTrainingLoadInput>;

export const GetRecentActivitiesInput = z.object({
  limit: z.number().int().min(1).max(50).optional(),
});
export type GetRecentActivitiesInput = z.infer<typeof GetRecentActivitiesInput>;

export const GetPaceZonesInput = z.object({});
export type GetPaceZonesInput = z.infer<typeof GetPaceZonesInput>;

export const GetNextWorkoutInputsInput = z.object({});
export type GetNextWorkoutInputsInput = z.infer<typeof GetNextWorkoutInputsInput>;

export const GetPlanContextInput = z.object({});
export type GetPlanContextInput = z.infer<typeof GetPlanContextInput>;

/** PLAN-027: input for the read-only `get_training_paces` tool (resolved VDOT + Daniels paces). */
export const GetTrainingPacesInput = z.object({});
export type GetTrainingPacesInput = z.infer<typeof GetTrainingPacesInput>;

/**
 * PLAN-027: input for the read-only `get_plan_week` tool. `week` is the plan
 * week number (1-based); absent = the week holding today (or the nearest one).
 */
export const GetPlanWeekInput = z.object({
  week: z.number().int().min(1).max(52).optional(),
});
export type GetPlanWeekInput = z.infer<typeof GetPlanWeekInput>;
