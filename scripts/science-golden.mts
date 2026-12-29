#!/usr/bin/env -S npx tsx
/**
 * Science golden exporter (issue #383, ADR 0010).
 *
 * Calls the REAL `packages/core` sports-science, planner, guardrail and safety
 * functions on fixed, deterministic fixtures and writes `{ input, output }`
 * cases to `contracts/science-golden/*.json`. Those files are the parity
 * contract for the Kotlin port of the engine: every Kotlin function must
 * reproduce `output` from nothing but `input` (numbers within 1e-6 relative).
 *
 *   pnpm science:golden          # regenerate the committed files
 *   pnpm science:golden --check  # regenerate in memory; exit 1 listing stale files
 *
 * Determinism: a pinned reference clock (STRIDE_NOW, default DEFAULT_NOW), a
 * seeded PRNG for every synthetic stream (never Math.random), recursively sorted
 * object keys, shortest round-trip number formatting and a trailing newline.
 */
import fs from 'node:fs';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import {
  checkInHold,
  planInHold,
  recordCheckIn,
  suggestionInHold,
} from '../packages/core/src/coach/check-in-hold.ts';
import {
  checkpointFor,
  checkpointVdot,
  evaluateCheckpoint,
  planTrainingVdot,
  readinessFlags,
} from '../packages/core/src/coach/checkpoints.ts';
import {
  buildDanielsPlan,
  type DanielsPlanParams,
  danielsWeekTotals,
  structuredSessionTss,
  weekEmphasis,
} from '../packages/core/src/coach/daniels-plan.ts';
import {
  acceptedFindings,
  adaptForGap,
  adaptForIllness,
  adaptForInjury,
  adaptForMissedLongRuns,
  adaptPlanForToday,
  applyReadinessToPlan,
  detectGap,
  detectRunningGap,
  effectiveWeekLoads,
  gapBand,
  gapReturnDays,
  type HeldDays,
  illnessHeld,
} from '../packages/core/src/coach/disruptions.ts';
import { type ExecutionOptions, executionReport } from '../packages/core/src/coach/execution.ts';
import {
  type ExtraLongRunCheck,
  extraLongRunReason,
  extraLongRunRefusal,
} from '../packages/core/src/coach/extra-long-runs.ts';
import { fitWorkoutMessages, sessionToFitWorkout } from '../packages/core/src/coach/fit-workout.ts';
import { planFuelRuns, planRaceMinutes } from '../packages/core/src/coach/fuel-plan.ts';
import {
  repairPlan,
  validateNextWorkout,
  validateNextWorkoutHeat,
  validatePlan,
} from '../packages/core/src/coach/guardrail.ts';
import {
  DANIELS_CAP_POLICY,
  danielsVolumeCaps,
  LOAD_GUARDRAIL_POLICY,
  type RecentRun,
  repairDanielsCaps,
  sessionCapFindings,
  sessionHardZone,
  sessionWorkVolume,
  singleRunLimitM,
  singleRunSpikes,
  trimSessionToCaps,
  validateDanielsCaps,
  validateDanielsLoad,
  weekZoneTimeSec,
} from '../packages/core/src/coach/guardrail-daniels.ts';
import { validateDanielsTaper, validateTaper } from '../packages/core/src/coach/guardrail-taper.ts';
import { describeIcsSession, planToIcs } from '../packages/core/src/coach/ics.ts';
import {
  longRunProgress,
  longRunReadiness,
  longRunThresholdM,
} from '../packages/core/src/coach/long-runs.ts';
import {
  marathon2QWeek,
  marathonBaseWeeks,
  marathonLong30kWeeks,
  marathonTrainingVdot,
} from '../packages/core/src/coach/marathon-plan.ts';
import {
  activityIntensityLevel,
  coverageRatio,
  intensityLevelOf,
  matchActivityToSession,
  matchPlan,
  plannedIntensityLevel,
  planSessions,
  summarizeProgress,
} from '../packages/core/src/coach/matching.ts';
import { type PainReport, painCheckIn } from '../packages/core/src/coach/pain.ts';
import { editPlan, type PlanEditRequest } from '../packages/core/src/coach/plan-edit.ts';
import {
  buildAthletePlan,
  danielsPlanInputs,
  type PlanHistoryRun,
} from '../packages/core/src/coach/plan-inputs.ts';
import { holdOn } from '../packages/core/src/coach/plan-keep.ts';
import { planAsShown } from '../packages/core/src/coach/plan-shown.ts';
import {
  glyphText,
  planHeaderPlate,
  sessionPaceText,
  sessionStepLines,
  sessionSummaryText,
  shortDayLabel,
  stripBar,
} from '../packages/core/src/coach/plan-text.ts';
import {
  paceLadder,
  planA11ySummary,
  seasonStrip,
  weekIntensityVsCaps,
  workoutGlyph,
} from '../packages/core/src/coach/plan-visuals.ts';
import {
  applyHeatToWorkout,
  buildPlanSkeleton,
  makeSession,
  proposeNextWorkout,
  resolveRaceDistanceM,
  thresholdFromSession,
} from '../packages/core/src/coach/planner.ts';
import { RACE_CHECKLIST, raceWeekView } from '../packages/core/src/coach/race-week.ts';
import { easeWorkout } from '../packages/core/src/coach/readiness-workout.ts';
import {
  type RecoverySignal,
  recoveryBlock,
  recoveryBlockDays,
  recoveryConflicts,
  usualWeeklyMinutes,
  validateRecoveryBlock,
} from '../packages/core/src/coach/recovery.ts';
import {
  extraLongRunsReplaced,
  metresRunByDay,
  planDayDate,
  ReplanError,
  type ReplanGap,
  replan,
  replanEntryOptions,
  replanProgress,
  replanWeekStart,
  restoreLongRuns,
} from '../packages/core/src/coach/replan.ts';
import {
  longestRunCheck,
  type RunDistance,
  recentRunSpike,
  runSpike,
} from '../packages/core/src/coach/run-spike.ts';
import {
  classifierWarnings,
  classifyIllness,
  DISCLAIMER,
  describesInjury,
  detectRedFlags,
  PARQ_QUESTIONS,
  screenReadiness,
  shouldHalt,
} from '../packages/core/src/coach/safety.ts';
import {
  allocateDanielsPhases,
  DANIELS_PRIORITY,
  danielsEntryOptions,
  danielsToPlanPhase,
  marathonWeeklyKmRange,
  mileageStepKm,
  phaseIICapKm,
  progressWeeklyKm,
  seasonSkeleton,
} from '../packages/core/src/coach/season.ts';
import {
  danielsPoints,
  describeSteps,
  flattenSteps,
  sessionTotals,
  withSteps,
} from '../packages/core/src/coach/steps.ts';
import {
  type StrengthInput,
  strengthOutlook,
  strengthWeek,
  validateStrengthWeek,
} from '../packages/core/src/coach/strength.ts';
import {
  buildStrengthSession,
  STRENGTH_EQUIPMENT,
  STRENGTH_EXERCISES,
  STRENGTH_MINUTES,
  STRENGTH_PHASES,
  STRENGTH_ROUTINES,
  strengthSession,
  strengthSteps,
} from '../packages/core/src/coach/strength-library.ts';
import {
  applyTaper,
  cutQualitySession,
  goalRaceSession,
  raceWeek,
  TAPER_REFERENCE_WEEKS,
  type TaperSummary,
  type TaperSummaryWeek,
  taperDistanceClass,
  taperLengthDays,
  taperSummaryOf,
  taperWeekCuts,
} from '../packages/core/src/coach/taper.ts';
import { type WeekReviewInput, weekReview } from '../packages/core/src/coach/week-review.ts';
import {
  qualityCountForRunDays,
  stridesDue,
  templateSpacingViolations,
  type WeekSlotKind,
  weekTemplate,
} from '../packages/core/src/coach/week-template.ts';
import {
  mergePlanDays,
  type PlanBreak,
  type PlanDayRecord,
  planDayRecords,
  type WeeksOnPlanInput,
  weeksOnPlan,
} from '../packages/core/src/coach/weeks-on-plan.ts';
import {
  breaksBoutLimit,
  DANIELS_WORKOUT_IDS,
  DANIELS_WORKOUTS,
  danielsWorkout,
  danielsWorkoutOffered,
  workoutsFor,
} from '../packages/core/src/coach/workouts.ts';
import {
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  demoWellness,
} from '../packages/core/src/fixtures.ts';
import {
  FITNESS_RAMP_WEEKS,
  FITNESS_STEADY_PER_WEEK,
  HRV_NORMAL_BAND_SD,
  HRV_SD_FLOOR_MS,
  METRIC_CATALOGUE,
  METRIC_CHANGE_LONG_DAYS,
  METRIC_CHANGE_SHORT_DAYS,
  METRIC_EMPTY_REASONS,
  METRIC_EMPTY_TEXT,
  METRIC_EXPLANATIONS,
  METRIC_GROUPS,
  METRIC_IDS,
  METRIC_METHOD_VALUES,
  METRIC_METHODS,
  METRIC_RANGE_DAYS,
  METRIC_RANGES,
  METRIC_SPARKLINE_DAILY_POINTS,
  METRIC_SPARKLINE_WEEKLY_POINTS,
  METRIC_STATUS_TONES,
  METRIC_STATUS_WORDS,
  METRIC_TONES,
  METRIC_WEEK_DAYS,
  SLEEP_TARGET_HOURS,
} from '../packages/core/src/metrics/catalogue.ts';
import {
  demoMetricInput,
  METRIC_DEFAULT_PREDICTION_M,
  type MetricInput,
} from '../packages/core/src/metrics/input.ts';
import { metricDetail, metricTiles } from '../packages/core/src/metrics/tiles.ts';
import { metricTrend, weeklyLoadSplit } from '../packages/core/src/metrics/trends.ts';
import { metricExplanation } from '../packages/core/src/metrics/view.ts';
import {
  activitySegmentEfforts,
  bestEfforts,
  buildPersonalRecords,
  newPersonalRecords,
  PR_DISTANCES,
  raceEfforts,
} from '../packages/core/src/science/best-efforts.ts';
import { danielsPaces, velocityAtVo2 } from '../packages/core/src/science/daniels.ts';
import {
  altitudeRaceAdjustmentSec,
  altitudeTrainingPaceAdjust,
  detrainingFactor,
  easyDaysAfterRace,
  easyDaysBeforeRace,
  normalizeVdotForConditions,
  returnToRunPlan,
  weightAdjustedVdot,
} from '../packages/core/src/science/daniels-adjust.ts';
import {
  type DurabilityOptions,
  type DurabilityReason,
  type DurabilityRun,
  durabilityRunsMissing,
  durabilityTrend,
  runDurability,
} from '../packages/core/src/science/durability.ts';
import {
  carbRange,
  type FuelPractice,
  type FuelProduct,
  fuelSchedule,
  fuelVisibility,
  gutTrainingPlan,
  hydrationGuide,
  practiceLimitGPerHour,
  raceFuel,
  sweatLoss,
  toleratedGPerHour,
} from '../packages/core/src/science/fuelling.ts';
import {
  addDays,
  aerobicDecoupling,
  banisterTrimp,
  buildAcwrSeries,
  buildPmcSeries,
  type CalendarHeatmapOptions,
  calendarHeatmap,
  computeActivityLoad,
  computeHrZones,
  computeNgp,
  computePaceZones,
  computeZones,
  ctlRampCap,
  daysBetween,
  efficiencyFactor,
  estimateAnchors,
  fitnessSeed,
  gradeAdjustFactor,
  heatAdjustmentPct,
  heatAdjustPace,
  isoWeekday,
  predictRaceTimeSec,
  rampRatePerWeek,
  readiness,
  resolveLthr,
  resolveMaxHr,
  resolveRestingHr,
  resolveThresholdAnchor,
  resolveThresholdSpeed,
  restingHrTrend,
  streaks,
  thresholdSpeedFromVdot,
  timeInHrZones,
  toDailyLoads,
  trainingSpeeds,
  vdotFromEffort,
  zoneDistribution,
} from '../packages/core/src/science/index.ts';
import { loadOverview, splitLoads } from '../packages/core/src/science/load-series.ts';
import {
  type FusionInput,
  fusePredictions,
  individualRiegelExponent,
  type MaximalEffort,
  marathonTrainingPaceSecPerKm,
  tandaMarathon,
  vickersModel1,
  vickersModel2,
} from '../packages/core/src/science/marathon.ts';
import {
  type ElevationPoint,
  pacingInputError,
  pacingPlan,
  parseGpxProfile,
  raceDayReadiness,
  resampleProfile,
} from '../packages/core/src/science/pacing.ts';
import {
  cleanGpsFixes,
  encodePolyline,
  gpsDistanceM,
  type LatLng,
  ROUTE_TRIM_OPTIONS,
  ROUTE_TRIM_SETTING_LABEL,
  routeFromPoints,
  routeFromPolyline,
  type SimplifyRouteOptions,
  simplifyRoute,
  simplifyRouteIndices,
  trimmedRoute,
  trimRoute,
} from '../packages/core/src/science/polyline.ts';
import {
  assessGoal,
  goalDistanceM,
  type PredictionContext,
  type PredictionRace,
  predictRaces,
  type RacePredictions,
  riegelTimeSec,
} from '../packages/core/src/science/predictions.ts';
import {
  currentAnchorVdot,
  detectRace,
  detectRaceResults,
  recalibrateAnchorsFromRaces,
  resolveRaceResults,
  toRaceResult,
} from '../packages/core/src/science/race.ts';
import {
  type LoadDay,
  type ReadinessV2Input,
  type RecoveryDay,
  readinessV2,
  type SelfReport,
} from '../packages/core/src/science/readiness-v2.ts';
import {
  cleanRouteTrack,
  type RouteTrack,
  routePaceBandLimits,
  routePaceSegments,
  routeSplitMarkers,
  trimmedRouteSplitMarkers,
  trimRouteTrack,
} from '../packages/core/src/science/route-track.ts';
import { type RunLap, runSplits } from '../packages/core/src/science/run-track.ts';
import {
  trainingBreaks,
  vdotHistory,
  vdotHistoryWeeks,
  vdotPredictionBand,
} from '../packages/core/src/science/vdot-history.ts';
import {
  longestTrainingGapDays,
  resolveCurrentVdot,
  vdotFreshness,
} from '../packages/core/src/science/vdot-resolver.ts';
import {
  changeDefaultShoe,
  countShoeRuns,
  deleteDefaultShoe,
  forgetShoe,
  type ShoeDefault,
  type ShoePick,
  type ShoeRun,
  shoesReport,
} from '../packages/core/src/shoes/index.ts';
import {
  RULED_OUT_NOTES,
  STILL_ILL_NOTES,
  STILL_STOP_NOTES,
} from '../packages/core/test/illness-notes.fixtures.ts';
import {
  EASY,
  frozenGps,
  INTERVALS,
  LONG,
  lostSamples,
  session as plannedSession,
  REVIEW_PLAN,
  reps,
  reviewProgress,
  reviewRun,
  reviewWellness,
  runOf,
  SHORT_LONG_PLAN,
  TEMPO,
} from '../packages/core/test/run-fixtures.ts';
import {
  Activity,
  type ActivityStreams,
  AthleteProfile,
  type CoachContext,
  type DailyLoad,
  type DanielsPhase,
  type FitnessSeed,
  type GuardrailViolation,
  type PlanDay,
  type PlanHold,
  type PlanPhase,
  PlanPreferences,
  type PlanPreferencesInput,
  type PlanProgress,
  type PlanProgressEntry,
  type PlanProgressOverride,
  type PlanSessionStatus,
  type PlanWeek,
  type RaceDistance,
  RaceGoal,
  type RaceOverride,
  type RaceResult,
  Shoe,
  type SimpleStep,
  type TrainingPlan,
  type Units,
  type WellnessDay,
  type WorkoutStep,
  type WorkoutSuggestion,
  type WorkoutType,
} from '../packages/schemas/src/index.ts';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
export const GOLDEN_DIR = path.join(ROOT, 'contracts', 'science-golden');
/**
 * Goldens with no TypeScript twin, written and checked by Kotlin (IOS-013, ADR 0012):
 * `android/core/shared` SharedGoldenTest, SyncRecomputeGoldenTest, TodayGoldenTest, TodayAnswerGoldenTest, DayGoldenTest, PlanBuilderGoldenTest, PlanAdaptGoldenTest, PlanCalendarGoldenTest, PlanEditFormGoldenTest, PlanPacesTest, PlanModelsGoldenTest, WatchWorkoutGoldenTest, ProfileRulesGoldenTest, FitnessGoldenTest, MetricTilesScreenGoldenTest, ProgressScreenGoldenTest, ReviewPagesGoldenTest, RaceGoldenTest, RaceHubGoldenTest, RacePagesGoldenTest, AfterRaceGoldenTest, RunsListGoldenTest, RunPageGoldenTest, RunDetailGoldenTest, RunFeelGoldenTest, MorningReportGoldenTest, TodayWidgetGoldenTest, CheckInAnswersGoldenTest, WarningSignGoldenTest and DataExportGoldenTest (`:core:shared:jvmTest -PupdateGoldens=true`).
 * The check cases of `coach-facts.json`, `coach-number-check.json` and `coach-hold-check.json` do have a TypeScript twin,
 * which only replays them (`packages/core/test/number-check.test.ts`, #1144, and `hold-check.test.ts`, #1195); Kotlin stays their owner.
 * `--check` leaves them alone instead of reporting them as unexpected.
 */
export const KOTLIN_GOLDENS: ReadonlySet<string> = new Set([
  'after-race.json',
  'run-detail-screen.json',
  'run-feel.json',
  'run-page.json',
  'week-review-screen.json',
  'review-pages.json',
  'check-in-answers.json',
  'coach-facts.json',
  'coach-hold-check.json',
  'coach-number-check.json',
  'coach-plan-today.json',
  'data-export.json',
  'demo-season.json',
  'fitness-screen.json',
  'metric-tiles-screen.json',
  'morning-report.json',
  'plan-adapt.json',
  'plan-builder.json',
  'plan-calendar.json',
  'plan-edit-form.json',
  'plan-models.json',
  'plan-paces.json',
  'profile-rules.json',
  'progress-screen.json',
  'race-cockpit.json',
  'race-hub.json',
  'race-day.json',
  'race-evidence.json',
  'race-pages.json',
  'sync-recompute.json',
  'today-answer.json',
  'today-day.json',
  'today-screen.json',
  'today-widget.json',
  'runs-list.json',
  'warning-sign-question.json',
  'watch-workouts.json',
]);
/** Reference clock used when STRIDE_NOW is unset (matches scripts/smoke.mjs). */
export const DEFAULT_NOW = '2026-07-09T00:00:00Z';
/** Bump when the file/case layout (not the numbers) changes incompatibly. */
const FORMAT_VERSION = 1;

// ---------------------------------------------------------------------------
// Deterministic JSON
// ---------------------------------------------------------------------------

type Json = null | boolean | number | string | Json[] | { [k: string]: Json };

function isPrimitive(v: unknown): boolean {
  return v === null || v === undefined || typeof v !== 'object';
}

function scalar(v: unknown, where: string): string {
  if (v === null || v === undefined) return 'null';
  if (typeof v === 'number') {
    if (!Number.isFinite(v)) throw new Error(`non-finite number at ${where}: ${v}`);
    return Object.is(v, -0) ? '0' : JSON.stringify(v);
  }
  if (typeof v === 'string' || typeof v === 'boolean') return JSON.stringify(v);
  throw new Error(`unsupported value at ${where}: ${typeof v}`);
}

/**
 * Stable JSON: object keys sorted recursively (code-unit order), `undefined`
 * object members omitted (=> absent/null in Kotlin), `undefined` array items
 * become `null`, arrays of scalars (and short scalar-only objects) kept on one
 * line, 2-space indentation.
 * Numbers use JS's shortest round-trip form, i.e. full double precision.
 */
export function stableStringify(value: unknown, indent = '', where = '$'): string {
  if (isPrimitive(value)) return scalar(value, where);
  const next = `${indent}  `;
  if (Array.isArray(value)) {
    if (value.length === 0) return '[]';
    if (value.every(isPrimitive)) {
      return `[${value.map((v, i) => scalar(v, `${where}[${i}]`)).join(', ')}]`;
    }
    const items = value.map((v, i) => `${next}${stableStringify(v, next, `${where}[${i}]`)}`);
    return `[\n${items.join(',\n')}\n${indent}]`;
  }
  const obj = value as Record<string, unknown>;
  const keys = Object.keys(obj)
    .filter((k) => obj[k] !== undefined)
    .sort();
  if (keys.length === 0) return '{}';
  if (keys.every((k) => isPrimitive(obj[k]))) {
    const inline = `{${keys.map((k) => `${JSON.stringify(k)}: ${scalar(obj[k], `${where}.${k}`)}`).join(', ')}}`;
    if (indent.length + inline.length <= 100) return inline;
  }
  const members = keys.map(
    (k) => `${next}${JSON.stringify(k)}: ${stableStringify(obj[k], next, `${where}.${k}`)}`,
  );
  return `{\n${members.join(',\n')}\n${indent}}`;
}

// ---------------------------------------------------------------------------
// Case plumbing
// ---------------------------------------------------------------------------

interface GoldenCase {
  name: string;
  fn: string;
  input: Record<string, unknown>;
  output: unknown;
}

interface GoldenFile {
  file: string;
  description: string;
  functions: Record<string, string>;
  notes?: string[];
  cases: GoldenCase[];
}

/**
 * Record a case. The input is snapshotted to plain JSON BEFORE the call, and the
 * function receives a deep clone, so in-place mutation by core can't leak into
 * the recorded input.
 */
function run<I extends Record<string, unknown>>(
  cases: GoldenCase[],
  name: string,
  fn: string,
  input: I,
  call: (input: I) => unknown,
): void {
  const snapshot = JSON.parse(stableStringify(input)) as Record<string, unknown>;
  const output = call(structuredClone(input));
  cases.push({ name, fn, input: snapshot, output: output === undefined ? null : output });
}

// ---------------------------------------------------------------------------
// Fixtures
// ---------------------------------------------------------------------------

/** mulberry32 — tiny seeded PRNG (uniform in [0, 1)). */
function mulberry32(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const r1 = (x: number) => Number(x.toFixed(1));
const r3 = (x: number) => Number(x.toFixed(3));

interface SynthOptions {
  seed: number;
  samples: number;
  /** Seconds between samples. */
  dtSec?: number;
  speedMps: number;
  /** Peak grade (fraction) of the sinusoidal terrain. */
  gradeAmp?: number;
  gradePeriodSec?: number;
  baseHr?: number;
  /** Total bpm drift over the run (cardiac drift). */
  hrDrift?: number;
  /** Uniform speed noise amplitude (m/s). */
  speedNoise?: number;
  /** Recording gap: time jumps by `jumpSec` before sample `atIndex`. */
  gap?: { atIndex: number; jumpSec: number };
  /** Standing stop: samples [from, to) have zero speed and moving=false. */
  stop?: { from: number; to: number };
  streams: Array<keyof ActivityStreams>;
}

/** Deterministic synthetic activity streams (rounded like a real device). */
function synthStreams(o: SynthOptions): ActivityStreams {
  const rand = mulberry32(o.seed);
  const dt = o.dtSec ?? 1;
  const gradeAmp = o.gradeAmp ?? 0;
  const period = o.gradePeriodSec ?? 240;
  const baseHr = o.baseHr ?? 145;
  const drift = o.hrDrift ?? 0;
  const noise = o.speedNoise ?? 0;
  const s = {
    time: [] as number[],
    distance: [] as number[],
    altitude: [] as number[],
    velocitySmooth: [] as number[],
    heartrate: [] as number[],
    gradeSmooth: [] as number[],
    cadence: [] as number[],
    moving: [] as boolean[],
  };
  let t = 0;
  let dist = 0;
  let alt = 250;
  for (let i = 0; i < o.samples; i++) {
    if (i > 0) t += dt;
    if (o.gap && i === o.gap.atIndex) t += o.gap.jumpSec;
    const stopped = !!o.stop && i >= o.stop.from && i < o.stop.to;
    // Quantize the terrain phase so it is pure integer arithmetic + one sin.
    const grade = gradeAmp * Math.sin((2 * Math.PI * (t % period)) / period);
    const jitter = (rand() - 0.5) * 2 * noise;
    const speed = stopped ? 0 : Math.max(0, o.speedMps * (1 - 1.5 * grade) + jitter);
    if (i > 0) {
      dist += speed * dt;
      alt += speed * dt * grade;
    }
    const hrNoise = Math.round((rand() - 0.5) * 4);
    const hr = stopped
      ? baseHr - 20
      : baseHr + grade * 150 + (drift * i) / Math.max(1, o.samples - 1) + hrNoise;
    s.time.push(t);
    s.distance.push(r1(dist));
    s.altitude.push(r1(alt));
    s.velocitySmooth.push(r3(speed));
    s.heartrate.push(Math.round(hr));
    s.gradeSmooth.push(r1(grade * 100));
    s.cadence.push(stopped ? 0 : 85 + Math.round(rand() * 4));
    s.moving.push(!stopped);
  }
  const out: ActivityStreams = {};
  for (const k of o.streams) (out as Record<string, unknown>)[k] = s[k as keyof typeof s];
  return out;
}

function last<T>(xs: T[] | undefined): T | undefined {
  return xs && xs.length > 0 ? xs[xs.length - 1] : undefined;
}

function mean(xs: number[]): number {
  return xs.reduce((a, b) => a + b, 0) / xs.length;
}

/** A schema-parsed activity built around a stream set (summary fields derived). */
function activityFrom(
  id: string,
  streams: ActivityStreams | undefined,
  over: Partial<Activity> = {},
): Activity {
  const time = streams?.time;
  const duration = time && time.length > 0 ? (last(time) ?? 0) - time[0] : 0;
  const distance = last(streams?.distance) ?? 0;
  const hr = streams?.heartrate;
  return Activity.parse({
    id,
    source: 'upload',
    sportType: 'run',
    name: id,
    startDate: '2026-07-01T06:00:00Z',
    startDateLocal: '2026-07-01T08:00:00',
    distance,
    movingTime: duration,
    elapsedTime: duration,
    averageSpeed: duration > 0 ? distance / duration : undefined,
    averageHeartrate: hr && hr.length > 0 ? Math.round(mean(hr)) : undefined,
    maxHeartrate: hr && hr.length > 0 ? Math.max(...hr) : undefined,
    hasHeartrate: !!hr && hr.length > 0,
    streams,
    ...over,
  });
}

/** Summary-only activity (no streams), schema-parsed so defaults are explicit. */
function summary(id: string, over: Partial<Activity>): Activity {
  return Activity.parse({
    id,
    source: 'upload',
    sportType: 'run',
    name: id,
    startDate: '2026-07-01T06:00:00Z',
    distance: 0,
    movingTime: 0,
    elapsedTime: 0,
    ...over,
  });
}

const profile = (p: Record<string, unknown>): AthleteProfile => AthleteProfile.parse(p);

const PROFILES = {
  demo: profile(DEMO_PROFILE),
  vdotOnly: profile({ id: 'vdot-only', vdot: 45, restingHr: 55, maxHr: 185 }),
  ageOnly: profile({ id: 'age-only', age: 40 }),
  lthrOnly: profile({ id: 'lthr-only', lthr: 160 }),
  female: profile({
    id: 'female',
    sex: 'female',
    maxHr: 192,
    restingHr: 52,
    lthr: 172,
    thresholdSpeedMps: 3.6,
  }),
  male: profile({ id: 'male', sex: 'male', maxHr: 190, restingHr: 48, thresholdSpeedMps: 4.1 }),
  empty: profile({ id: 'empty' }),
  beginner: profile({ id: 'beginner', experienceLevel: 'beginner', thresholdSpeedMps: 2.8 }),
};

const STREAMS = {
  flat: synthStreams({
    seed: 1,
    samples: 900,
    speedMps: 3.0,
    baseHr: 148,
    hrDrift: 6,
    speedNoise: 0.15,
    streams: ['time', 'distance', 'altitude', 'velocitySmooth', 'heartrate', 'cadence'],
  }),
  hillyAltitude: synthStreams({
    seed: 2,
    samples: 720,
    speedMps: 2.9,
    gradeAmp: 0.12,
    gradePeriodSec: 300,
    baseHr: 150,
    hrDrift: 8,
    speedNoise: 0.1,
    // No velocity/grade streams: speed from distance/time, grade from altitude.
    streams: ['time', 'distance', 'altitude', 'heartrate'],
  }),
  hillyGradeSmooth: synthStreams({
    seed: 3,
    samples: 600,
    speedMps: 3.1,
    gradeAmp: 0.08,
    gradePeriodSec: 180,
    baseHr: 152,
    speedNoise: 0.1,
    streams: ['time', 'distance', 'velocitySmooth', 'gradeSmooth', 'heartrate'],
  }),
  steepClamp: synthStreams({
    seed: 4,
    samples: 300,
    dtSec: 2,
    speedMps: 1.4,
    gradeAmp: 0.6, // beyond Minetti's +/-0.45 validity: exercises the clamp
    gradePeriodSec: 400,
    baseHr: 160,
    streams: ['time', 'distance', 'altitude', 'velocitySmooth', 'heartrate'],
  }),
  gapsAndStops: synthStreams({
    seed: 5,
    samples: 800,
    speedMps: 3.2,
    gradeAmp: 0.03,
    baseHr: 155,
    hrDrift: 5,
    speedNoise: 0.2,
    gap: { atIndex: 400, jumpSec: 95 },
    stop: { from: 200, to: 260 },
    streams: ['time', 'distance', 'altitude', 'velocitySmooth', 'heartrate', 'moving'],
  }),
  distanceTimeOnly: synthStreams({
    seed: 6,
    samples: 500,
    dtSec: 3,
    speedMps: 3.4,
    speedNoise: 0.3,
    streams: ['time', 'distance'],
  }),
  noTime: synthStreams({
    seed: 7,
    samples: 400,
    speedMps: 3.0,
    gradeAmp: 0.05,
    speedNoise: 0.1,
    streams: ['velocitySmooth', 'heartrate'],
  }),
  intervals: (() => {
    // 10 x (60 s hard / 60 s easy) with HR lagging the speed changes.
    const base = synthStreams({
      seed: 8,
      samples: 1200,
      speedMps: 3.0,
      baseHr: 150,
      speedNoise: 0.05,
      streams: ['time', 'distance', 'velocitySmooth', 'heartrate'],
    });
    const v = base.velocitySmooth!;
    const hr = base.heartrate!;
    const dist: number[] = [];
    let d = 0;
    for (let i = 0; i < v.length; i++) {
      const hard = Math.floor(i / 60) % 2 === 1;
      v[i] = r3(hard ? v[i] * 1.45 : v[i] * 0.85);
      hr[i] = Math.round(hr[i] + (hard ? Math.min(25, (i % 60) * 0.6) : -8));
      if (i > 0) d += v[i];
      dist.push(r1(d));
    }
    base.distance = dist;
    return base;
  })(),
  hrOnly: synthStreams({
    seed: 9,
    samples: 600,
    dtSec: 2,
    speedMps: 2.5,
    baseHr: 140,
    hrDrift: 10,
    streams: ['time', 'heartrate'],
  }),
  single: { time: [0], distance: [0], velocitySmooth: [2.5], heartrate: [120] },
  empty: {},
};

const DEMO = Activity.parse(demoActivity());
const HISTORY = demoHistory().map((a) => Activity.parse(a));

// Shared activities used by more than one file.
const ACT = {
  flat: activityFrom('flat-hr', STREAMS.flat),
  hilly: activityFrom('hilly-altitude', STREAMS.hillyAltitude, { sportType: 'trail_run' }),
  hillyGrade: activityFrom('hilly-grade-smooth', STREAMS.hillyGradeSmooth),
  steep: activityFrom('steep-clamp', STREAMS.steepClamp, { sportType: 'trail_run' }),
  gaps: activityFrom('gaps-and-stops', STREAMS.gapsAndStops, {
    // Moving time excludes the 60 s standing stop; elapsed includes it + the gap.
    movingTime: (last(STREAMS.gapsAndStops.time) ?? 0) - 60,
  }),
  distTime: activityFrom('distance-time-only', STREAMS.distanceTimeOnly),
  noTime: activityFrom('no-time-stream', STREAMS.noTime, {
    movingTime: 400,
    elapsedTime: 400,
    distance: 1200,
    averageSpeed: 3.0,
  }),
  intervals: activityFrom('intervals', STREAMS.intervals),
  treadmill: activityFrom('treadmill-hr-stream', STREAMS.hrOnly, {
    sportType: 'treadmill_run',
    trainer: true,
    distance: 3000,
    averageSpeed: 2.5,
  }),
  manualAvgHr: summary('manual-avg-hr', {
    source: 'manual',
    manual: true,
    distance: 8000,
    movingTime: 2700,
    elapsedTime: 2700,
    averageSpeed: 8000 / 2700,
    averageHeartrate: 150,
    maxHeartrate: 168,
    hasHeartrate: true,
  }),
  summaryOnly: summary('summary-only', {
    distance: 10000,
    movingTime: 3000,
    elapsedTime: 3100,
    averageSpeed: 10000 / 3000,
    averageHeartrate: 158,
    maxHeartrate: 176,
    hasHeartrate: true,
  }),
  noHrNoPace: summary('no-hr-no-pace', {
    sportType: 'treadmill_run',
    trainer: true,
    distance: 5000,
    movingTime: 1800,
    elapsedTime: 1800,
  }),
  zero: summary('zero-length', { distance: 0, movingTime: 0, elapsedTime: 0 }),
  single: activityFrom('single-sample', STREAMS.single, {
    movingTime: 60,
    elapsedTime: 60,
    distance: 150,
    averageSpeed: 2.5,
  }),
};

// ---------------------------------------------------------------------------
// Files
// ---------------------------------------------------------------------------

const PMC_DEFAULTS = { ctlDays: 42, atlDays: 7, seedCtl: 0, seedAtl: 0 };
const ACWR_DEFAULTS = { acuteDays: 7, chronicDays: 28, warmupDays: 28 };

function loadFile(): GoldenFile {
  const cases: GoldenCase[] = [];

  for (const g of [-0.6, -0.45, -0.2, -0.1, -0.05, 0, 0.03, 0.05, 0.1, 0.2, 0.45, 0.6]) {
    run(cases, `grade ${g}`, 'gradeAdjustFactor', { gradeFraction: g }, (i) =>
      gradeAdjustFactor(i.gradeFraction),
    );
  }

  const ngpStreams: Array<[string, ActivityStreams]> = [
    ['demo rolling hills (fixtures.demoActivity)', DEMO.streams!],
    ['flat with noise', STREAMS.flat],
    ['hilly: speed from distance/time, grade from altitude', STREAMS.hillyAltitude],
    ['hilly: gradeSmooth stream (percent)', STREAMS.hillyGradeSmooth],
    ['steep terrain beyond +/-45% (grade clamp)', STREAMS.steepClamp],
    ['recording gap + standing stop', STREAMS.gapsAndStops],
    ['distance/time only, 3 s sampling', STREAMS.distanceTimeOnly],
    ['no time stream (index used as seconds)', STREAMS.noTime],
    ['intervals', STREAMS.intervals],
    ['heart rate only (no speed) -> null', STREAMS.hrOnly],
    ['single sample -> null', STREAMS.single],
    ['empty streams -> null', STREAMS.empty],
  ];
  for (const [name, streams] of ngpStreams) {
    run(cases, name, 'computeNgp', { streams }, (i) => computeNgp(i.streams));
  }

  const loadCases: Array<[string, Activity, AthleteProfile]> = [
    ['demo activity, demo profile -> rtss (streams)', DEMO, PROFILES.demo],
    ['flat, demo profile -> rtss (streams)', ACT.flat, PROFILES.demo],
    ['hilly altitude, threshold from vdot -> rtss', ACT.hilly, PROFILES.vdotOnly],
    ['hilly gradeSmooth, female profile -> rtss', ACT.hillyGrade, PROFILES.female],
    ['steep clamp -> rtss', ACT.steep, PROFILES.demo],
    ['gaps and stops -> rtss', ACT.gaps, PROFILES.male],
    ['intervals -> rtss', ACT.intervals, PROFILES.demo],
    ['summary only -> rtss (average speed)', ACT.summaryOnly, PROFILES.demo],
    ['hr only streams, no threshold -> hrtss (stream)', ACT.flat, PROFILES.lthrOnly],
    ['gaps and stops, no threshold -> hrtss (stream, moving mask)', ACT.gaps, PROFILES.lthrOnly],
    [
      'no moving stream, elapsed > moving -> hrtss scaled by moving/elapsed',
      { ...ACT.flat, id: 'flat-elapsed', movingTime: 800, elapsedTime: 899 },
      PROFILES.ageOnly,
    ],
    ['treadmill with hr stream -> hrtss (pace untrusted)', ACT.treadmill, PROFILES.demo],
    ['manual with avg hr -> hrtss (average)', ACT.manualAvgHr, PROFILES.demo],
    ['summary only, lthr from age -> hrtss (average)', ACT.summaryOnly, PROFILES.ageOnly],
    ['treadmill, no HR -> duration fallback', ACT.noHrNoPace, PROFILES.demo],
    ['summary only, empty profile -> duration fallback', ACT.summaryOnly, PROFILES.empty],
    ['zero-length activity -> none', ACT.zero, PROFILES.demo],
    [
      'ride (sport other) with avg hr -> hrtss, never rtss (#862)',
      { ...ACT.summaryOnly, id: 'ride', sportType: 'other', averageSpeed: 7.5, distance: 22500 },
      PROFILES.demo,
    ],
    [
      'ride (sport other) without hr -> duration fallback (#862)',
      {
        ...ACT.noHrNoPace,
        id: 'ride-no-hr',
        sportType: 'other',
        trainer: false,
        averageSpeed: 7.5,
      },
      PROFILES.demo,
    ],
    [
      'walk with avg hr -> hrtss, never running pace',
      { ...ACT.summaryOnly, id: 'walk', sportType: 'walk', averageSpeed: 1.4, distance: 4200 },
      PROFILES.demo,
    ],
    [
      'hike with streams -> hrtss from the hr stream',
      { ...ACT.flat, id: 'hike', sportType: 'hike' },
      PROFILES.demo,
    ],
    [
      'hike without hr -> duration at the easy walking intensity',
      {
        ...ACT.noHrNoPace,
        id: 'hike-no-hr',
        sportType: 'hike',
        trainer: false,
        averageSpeed: 1.1,
      },
      PROFILES.demo,
    ],
    ['single-sample streams -> rtss (average speed)', ACT.single, PROFILES.demo],
    ['no time stream -> rtss (streams)', ACT.noTime, PROFILES.demo],
  ];
  for (const [name, activity, prof] of loadCases) {
    run(cases, name, 'computeActivityLoad', { activity, profile: prof }, (i) =>
      computeActivityLoad(i.activity, i.profile),
    );
  }

  const trimpCases: Array<[string, Activity, AthleteProfile]> = [
    ['male weighting', ACT.summaryOnly, PROFILES.male],
    ['female weighting', ACT.summaryOnly, PROFILES.female],
    ['unspecified sex uses male weighting', ACT.flat, PROFILES.demo],
    ['maxHr from age, resting default 60', ACT.manualAvgHr, PROFILES.ageOnly],
    [
      'hrr clamped to 1 (avg above max)',
      { ...ACT.summaryOnly, averageHeartrate: 200 },
      PROFILES.male,
    ],
    ['no average HR -> null', ACT.noHrNoPace, PROFILES.demo],
    ['no max HR reference -> null', ACT.summaryOnly, PROFILES.lthrOnly],
    ['maxHr <= resting -> null', ACT.summaryOnly, profile({ id: 'odd', maxHr: 50, restingHr: 60 })],
  ];
  for (const [name, activity, prof] of trimpCases) {
    run(cases, name, 'banisterTrimp', { activity, profile: prof }, (i) =>
      banisterTrimp(i.activity, i.profile),
    );
  }

  return {
    file: 'load.json',
    description: 'Per-activity training load: NGP, rTSS/hrTSS/duration fallback chain, TRIMP.',
    functions: {
      gradeAdjustFactor:
        'packages/core/src/science/util.ts (Minetti cost ratio; helper used by NGP)',
      computeNgp: 'packages/core/src/science/load.ts',
      computeActivityLoad: 'packages/core/src/science/load.ts',
      banisterTrimp: 'packages/core/src/science/load.ts',
    },
    notes: [
      'computeNgp returns null when fewer than 2 speed samples can be derived.',
      'computeActivityLoad output omits absent optional fields (intensityFactor, ngpSpeedMps, meanGapSpeedMps, averageSpeedMps, averageHr); treat absent as null.',
      'computeActivityLoad does NOT round; tss/intensityFactor are full precision.',
    ],
    cases,
  };
}

function pmcFile(): GoldenFile {
  const cases: GoldenCase[] = [];

  const multiPerDay: Activity[] = [
    { ...ACT.summaryOnly, id: 'am-run', startDateLocal: '2026-06-01T07:00:00' },
    { ...ACT.noHrNoPace, id: 'pm-treadmill', startDateLocal: '2026-06-01T18:00:00' },
    { ...ACT.flat, id: 'utc-only', startDate: '2026-06-03T23:30:00Z', startDateLocal: undefined },
    { ...ACT.zero, id: 'zero', startDate: '2026-06-03T05:00:00Z', startDateLocal: undefined },
    { ...ACT.manualAvgHr, id: 'manual', startDateLocal: '2026-05-30T09:00:00' },
  ];
  const dailyCases: Array<[string, Activity[], AthleteProfile]> = [
    ['demo history (6 weeks)', HISTORY, PROFILES.demo],
    [
      'multiple activities per day; method rank; startDate fallback; unsorted input',
      multiPerDay,
      PROFILES.demo,
    ],
    ['no activities', [], PROFILES.demo],
  ];
  const dailies: Record<string, DailyLoad[]> = {};
  for (const [name, activities, prof] of dailyCases) {
    run(cases, name, 'toDailyLoads', { activities, profile: prof }, (i) => {
      const out = toDailyLoads(i.activities, i.profile);
      dailies[name] = out;
      return out;
    });
  }
  const demoDailies = toDailyLoads(HISTORY, PROFILES.demo);

  // A sparse, spiky synthetic series that trips every ACWR flag after warm-up.
  const rand = mulberry32(42);
  const spiky: DailyLoad[] = [];
  for (let d = 0; d < 70; d++) {
    const date = new Date(Date.UTC(2026, 0, 1) + d * 86_400_000).toISOString().slice(0, 10);
    let tss = d % 7 === 6 ? 0 : 30 + Math.round(rand() * 40);
    if (d >= 49 && d < 56) tss = 140 + Math.round(rand() * 30); // spike week
    if (d >= 60) tss = d % 3 === 0 ? 10 : 0; // detraining
    if (d % 11 === 5) continue; // missing days (gaps in the daily series)
    spiky.push({ date, tss, durationSec: 0, distanceM: 0, method: 'rtss', activityIds: [] });
  }

  const pmcCases: Array<[string, DailyLoad[], Record<string, unknown>]> = [
    ['demo history, defaults', demoDailies, { ...PMC_DEFAULTS }],
    [
      'demo history projected 21 days past last activity',
      demoDailies,
      {
        ...PMC_DEFAULTS,
        throughDate: '2026-07-26',
      },
    ],
    [
      'throughDate before last activity truncates the series',
      demoDailies,
      {
        ...PMC_DEFAULTS,
        throughDate: '2026-06-01',
      },
    ],
    ['seeded CTL/ATL', demoDailies, { ...PMC_DEFAULTS, seedCtl: 45, seedAtl: 60 }],
    ['custom time constants', spiky, { ctlDays: 28, atlDays: 5, seedCtl: 0, seedAtl: 0 }],
    ['spiky series with missing days', spiky, { ...PMC_DEFAULTS }],
    ['single day', [demoDailies[0]], { ...PMC_DEFAULTS, throughDate: '2026-06-01' }],
    ['empty series', [], { ...PMC_DEFAULTS }],
  ];
  const pmcSeries: Record<string, ReturnType<typeof buildPmcSeries>> = {};
  for (const [name, dailyLoads, options] of pmcCases) {
    run(cases, name, 'buildPmcSeries', { dailyLoads, options }, (i) => {
      const out = buildPmcSeries(i.dailyLoads, i.options);
      pmcSeries[name] = out;
      return out;
    });
  }

  const acwrCases: Array<[string, DailyLoad[], Record<string, unknown>]> = [
    ['demo history, defaults', demoDailies, { ...ACWR_DEFAULTS }],
    [
      'demo history projected 21 days',
      demoDailies,
      {
        ...ACWR_DEFAULTS,
        throughDate: '2026-07-26',
      },
    ],
    [
      'throughDate before last activity truncates the series',
      demoDailies,
      { ...ACWR_DEFAULTS, throughDate: '2026-06-20' },
    ],
    ['spiky series: low/ok/high/very_high flags', spiky, { ...ACWR_DEFAULTS }],
    ['spiky series, no warm-up suppression', spiky, { ...ACWR_DEFAULTS, warmupDays: 0 }],
    ['custom windows', spiky, { acuteDays: 5, chronicDays: 21, warmupDays: 10 }],
    [
      'fewer days than acute window (seed = mean over the available calendar days)',
      demoDailies.slice(0, 3),
      {
        ...ACWR_DEFAULTS,
      },
    ],
    ['empty series', [], { ...ACWR_DEFAULTS }],
  ];
  for (const [name, dailyLoads, options] of acwrCases) {
    run(cases, name, 'buildAcwrSeries', { dailyLoads, options }, (i) =>
      buildAcwrSeries(i.dailyLoads, i.options),
    );
  }

  const demoPmc = pmcSeries['demo history, defaults'];
  for (const [name, series, weeks] of [
    ['demo PMC, 1 week', demoPmc, 1],
    ['demo PMC, 2 weeks', demoPmc, 2],
    ['short series (clamped look-back)', demoPmc.slice(0, 4), 2],
    ['single point -> 0', demoPmc.slice(0, 1), 1],
  ] as const) {
    run(cases, name, 'rampRatePerWeek', { series, weeks }, (i) =>
      rampRatePerWeek(i.series, i.weeks),
    );
  }
  for (const experience of ['beginner', 'intermediate', 'advanced'] as const) {
    run(cases, experience, 'ctlRampCap', { experience }, (i) => ctlRampCap(i.experience));
  }

  return {
    file: 'pmc.json',
    description: 'Daily load aggregation, PMC (CTL/ATL/TSB) and EWMA ACWR series.',
    functions: {
      toDailyLoads: 'packages/core/src/science/pmc.ts',
      buildPmcSeries: 'packages/core/src/science/pmc.ts',
      buildAcwrSeries: 'packages/core/src/science/acwr.ts',
      rampRatePerWeek: 'packages/core/src/science/pmc.ts',
      ctlRampCap: 'packages/core/src/science/acwr.ts',
    },
    notes: [
      'Dates are YYYY-MM-DD keys; toDailyLoads uses startDateLocal (else startDate), first 10 chars, no timezone math.',
      'buildPmcSeries/buildAcwrSeries emit one point per calendar day from the first daily load to throughDate when given (extending past OR truncating before the last load), else to the last load, filling missing days with 0 TSS.',
      'PMC ctl/atl/tsb and ACWR acwr/acuteLoad/chronicLoad are rounded with toFixed(2) per point, but the EWMA state carries full precision between days.',
      'PMC alpha = 1 - exp(-1/N); ACWR lambda = 2/(N+1), both EWMAs seeded with the mean TSS of the first acuteDays CALENDAR DAYS of the series (missing days = 0; never past the series end).',
      'options objects list every default explicitly; throughDate is optional (absent = no projection).',
    ],
    cases,
  };
}

function zonesFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const [name, lthr, maxHr] of [
    ['lthr 165, maxHr 188', 165, 188],
    ['lthr 172, maxHr 192', 172, 192],
    ['no maxHr -> top = 1.15 x lthr', 160, undefined],
    ['maxHr <= lthr -> top = 1.15 x lthr', 170, 165],
    ['fractional lthr (from age)', 0.9 * (208 - 0.7 * 40), 208 - 0.7 * 40],
  ] as const) {
    run(cases, name, 'computeHrZones', { lthr, maxHr }, (i) => computeHrZones(i.lthr, i.maxHr));
  }
  for (const v of [3.33, 3.6, 2.8, thresholdSpeedFromVdot(45)]) {
    run(cases, `threshold ${v} m/s`, 'computePaceZones', { thresholdSpeedMps: v }, (i) =>
      computePaceZones(i.thresholdSpeedMps),
    );
  }
  for (const [name, prof] of Object.entries(PROFILES)) {
    run(cases, `profile ${name}`, 'computeZones', { profile: prof }, (i) =>
      computeZones(i.profile),
    );
  }

  const demoZones = computeHrZones(165, 188);
  const tihr: Array<[string, ActivityStreams, ReturnType<typeof computeHrZones>]> = [
    ['demo activity', DEMO.streams!, demoZones],
    ['flat run', STREAMS.flat, demoZones],
    ['intervals', STREAMS.intervals, demoZones],
    ['gaps and stops with moving mask', STREAMS.gapsAndStops, demoZones],
    ['no time stream', STREAMS.noTime, computeHrZones(160)],
    ['2 s sampling', STREAMS.hrOnly, computeHrZones(150, 180)],
  ];
  for (const [name, s, zones] of tihr) {
    run(
      cases,
      name,
      'timeInHrZones',
      { hr: s.heartrate!, time: s.time, zones, moving: s.moving },
      (i) => timeInHrZones(i.hr, i.time, i.zones, i.moving),
    );
  }
  run(
    cases,
    'bpm above top zone / below zero edge falls into last zone',
    'timeInHrZones',
    { hr: [250, 80, 140, 199, 300], time: [0, 5, 10, 12, 20], zones: demoZones },
    (i) => timeInHrZones(i.hr, i.time, i.zones),
  );
  run(
    cases,
    'time stream length mismatch -> index seconds',
    'timeInHrZones',
    { hr: [140, 150, 160, 170], time: [0, 10], zones: demoZones },
    (i) => timeInHrZones(i.hr, i.time, i.zones),
  );

  const zd: Array<[string, Activity[], AthleteProfile]> = [
    ['demo activity (HR stream path)', [DEMO], PROFILES.demo],
    ['demo history (summary averages path)', HISTORY, PROFILES.demo],
    ['intervals + gaps (HR stream, moving mask)', [ACT.intervals, ACT.gaps], PROFILES.demo],
    [
      'speed stream path (threshold only, no lthr)',
      [ACT.hilly, ACT.hillyGrade, ACT.gaps],
      profile({
        id: 'pace-only',
        thresholdSpeedMps: 3.3,
      }),
    ],
    [
      'average speed fallback',
      [ACT.summaryOnly, ACT.distTime],
      profile({
        id: 'pace-only',
        thresholdSpeedMps: 3.3,
      }),
    ],
    ['nothing known -> easy', [ACT.summaryOnly, ACT.noHrNoPace], PROFILES.empty],
    ['no activities -> zeros', [], PROFILES.demo],
  ];
  for (const [name, activities, prof] of zd) {
    run(cases, name, 'zoneDistribution', { activities, profile: prof }, (i) =>
      zoneDistribution(i.activities, i.profile),
    );
  }

  return {
    file: 'zones.json',
    description: 'HR and pace zones, time-in-zone and the polarized (easy/moderate/hard) split.',
    functions: {
      computeHrZones: 'packages/core/src/science/zones.ts',
      computePaceZones: 'packages/core/src/science/zones.ts',
      computeZones: 'packages/core/src/science/zones.ts',
      timeInHrZones: 'packages/core/src/science/zones.ts',
      zoneDistribution: 'packages/core/src/science/zones.ts',
    },
    notes: [
      'computeHrZones rounds bpm bounds with Math.round (JS: half rounds toward +Infinity).',
      'computePaceZones rounds speed bounds to 3 dp (toFixed(3)); top of zone 5 = 2.0 x threshold.',
      'timeInHrZones: zone match is minBpm <= bpm < maxBpm, else the LAST zone; keys are zone numbers as strings; seconds are unrounded.',
      'zoneDistribution rounds seconds with Math.round and percentages with toFixed(1).',
    ],
    cases,
  };
}

function vdotFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const [name, distanceM, timeSec] of [
    ['5k in 20:00', 5000, 1200],
    ['5k in 25:00', 5000, 1500],
    ['10k in 40:00', 10000, 2400],
    ['10k in 55:00', 10000, 3300],
    ['half in 1:30:00', 21097, 5400],
    ['marathon in 3:30:00', 42195, 12600],
    ['mile in 5:30', 1609.34, 330],
    ['zero distance -> 0', 0, 1200],
    ['zero time -> 0', 5000, 0],
  ] as const) {
    run(cases, name, 'vdotFromEffort', { distanceM, timeSec }, (i) =>
      vdotFromEffort(i.distanceM, i.timeSec),
    );
  }
  for (const vdot of [30, 40, 45, 50, 60, 70]) {
    for (const distanceM of [1500, 5000, 10000, 21097, 42195]) {
      run(cases, `vdot ${vdot} @ ${distanceM} m`, 'predictRaceTimeSec', { vdot, distanceM }, (i) =>
        predictRaceTimeSec(i.vdot, i.distanceM),
      );
    }
  }
  run(cases, 'vdot 0 -> 0', 'predictRaceTimeSec', { vdot: 0, distanceM: 5000 }, (i) =>
    predictRaceTimeSec(i.vdot, i.distanceM),
  );
  run(cases, 'distance 0 -> 0', 'predictRaceTimeSec', { vdot: 50, distanceM: 0 }, (i) =>
    predictRaceTimeSec(i.vdot, i.distanceM),
  );
  for (const vdot of [30, 40, 50, 60, 70, 85]) {
    run(cases, `vdot ${vdot}`, 'trainingSpeeds', { vdot }, (i) => trainingSpeeds(i.vdot));
    run(cases, `vdot ${vdot}`, 'thresholdSpeedFromVdot', { vdot }, (i) =>
      thresholdSpeedFromVdot(i.vdot),
    );
  }
  return {
    file: 'vdot.json',
    description: 'Jack Daniels VDOT model: VDOT from an effort, race prediction, training speeds.',
    functions: {
      vdotFromEffort: 'packages/core/src/science/vdot.ts',
      predictRaceTimeSec: 'packages/core/src/science/vdot.ts',
      trainingSpeeds: 'packages/core/src/science/vdot.ts',
      thresholdSpeedFromVdot: 'packages/core/src/science/vdot.ts',
    },
    notes: [
      'predictRaceTimeSec bisects time in [60, 21600] s for exactly 60 iterations and returns the midpoint; it is bounded at 6 h.',
      'trainingSpeeds/thresholdSpeedFromVdot return m/s (velocity in m/min divided by 60); E/M/T/I/R = 70/84/88/98/110 % of VDOT.',
      'Nothing here is rounded.',
    ],
    cases,
  };
}

function anchorsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const mixed: Activity[] = [
    ACT.flat,
    ACT.intervals,
    { ...ACT.manualAvgHr, maxHeartrate: 199 }, // manual: HR counts, pace doesn't
    ACT.treadmill,
    summary('fast-but-short', { distance: 2500, movingTime: 540, elapsedTime: 540 }),
    summary('walk', { sportType: 'walk', distance: 6000, movingTime: 3600, elapsedTime: 3600 }),
    summary('hike-with-high-hr', {
      sportType: 'hike',
      distance: 9000,
      movingTime: 9000,
      elapsedTime: 9000,
      maxHeartrate: 201,
    }),
    summary('trail-race', {
      sportType: 'trail_run',
      distance: 15000,
      movingTime: 4500,
      elapsedTime: 4600,
    }),
  ];
  for (const [name, activities] of [
    ['demo history', HISTORY],
    ['demo activity', [DEMO]],
    ['mixed: manual/treadmill/short/non-run filtered for VDOT, HR from all', mixed],
    ['no qualifying runs, no HR -> {}', [ACT.zero, ACT.noHrNoPace]],
    ['no activities -> {}', []],
  ] as const) {
    run(cases, name, 'estimateAnchors', { activities: [...activities] }, (i) =>
      estimateAnchors(i.activities),
    );
  }
  for (const [name, prof] of Object.entries(PROFILES)) {
    run(cases, `profile ${name}`, 'resolveMaxHr', { profile: prof }, (i) =>
      resolveMaxHr(i.profile),
    );
    run(cases, `profile ${name}`, 'resolveLthr', { profile: prof }, (i) => resolveLthr(i.profile));
    run(cases, `profile ${name}`, 'resolveRestingHr', { profile: prof }, (i) =>
      resolveRestingHr(i.profile),
    );
    run(cases, `profile ${name}`, 'resolveThresholdSpeed', { profile: prof }, (i) =>
      resolveThresholdSpeed(i.profile),
    );
    run(cases, `profile ${name}`, 'resolveThresholdAnchor', { profile: prof }, (i) =>
      resolveThresholdAnchor(i.profile),
    );
  }
  // PLAN-004 precedence: a threshold pace wins over a disagreeing VDOT (both
  // field orders), else the resolved profile VDOT (1 dp) sets the speed.
  for (const [name, prof] of [
    ['threshold pace wins over VDOT', profile({ id: 'both-a', thresholdSpeedMps: 3.6, vdot: 55 })],
    [
      'threshold pace wins (VDOT listed first)',
      profile({ id: 'both-b', vdot: 55, thresholdSpeedMps: 3.6 }),
    ],
    ['VDOT only, 2 dp -> resolved to 1 dp', profile({ id: 'vdot-2dp', vdot: 47.26 })],
    [
      'VDOT only, dated anchors',
      profile({ id: 'vdot-dated', vdot: 50, anchorsUpdatedAt: '2026-05-01T00:00:00Z' }),
    ],
  ] as const) {
    run(cases, `precedence: ${name}`, 'resolveThresholdSpeed', { profile: prof }, (i) =>
      resolveThresholdSpeed(i.profile),
    );
    run(cases, `precedence: ${name}`, 'resolveThresholdAnchor', { profile: prof }, (i) =>
      resolveThresholdAnchor(i.profile),
    );
  }
  return {
    file: 'anchors.json',
    description: 'Physiological anchors: estimation from history and profile resolution chains.',
    functions: {
      estimateAnchors: 'packages/core/src/science/anchors.ts',
      resolveMaxHr: 'packages/core/src/science/anchors.ts',
      resolveLthr: 'packages/core/src/science/anchors.ts',
      resolveRestingHr: 'packages/core/src/science/anchors.ts',
      resolveThresholdSpeed: 'packages/core/src/science/anchors.ts',
      resolveThresholdAnchor: 'packages/core/src/science/anchors.ts',
    },
    notes: [
      'estimateAnchors rounds vdot toFixed(1), thresholdSpeedMps toFixed(3), lthr toFixed(0) (of 0.9 x max observed HR); absent keys mean unknown.',
      'VDOT candidates: sportType in {run, trail_run, treadmill_run}, not manual, not trainer, movingTime >= 600 s, distance > 0. Max HR is taken from ALL activities.',
      'resolve* return null (absent) when unknown, except resolveRestingHr which defaults to 60.',
      'Truthiness: profile fields equal to 0 are treated as missing (JS `if (x)`).',
      'PLAN-004 precedence: thresholdSpeedMps wins (source user, vdot = vo2FromVelocity(speed*60)/0.88 unrounded); else profile.vdot through resolveCurrentVdot (1 dp, source profile) and speed = thresholdSpeedFromVdot(that); else null. resolveThresholdSpeed is resolveThresholdAnchor(...).thresholdSpeedMps.',
    ],
    cases,
  };
}

/** Race-detection fixtures: summary runs at a given local start (UTC+2). */
function raceRun(id: string, local: string, over: Partial<Activity>): Activity {
  const [d, t] = local.split('T');
  const hour = Number(t.slice(0, 2)) - 2;
  return summary(id, {
    startDate: `${d}T${String(hour).padStart(2, '0')}${t.slice(2)}Z`,
    startDateLocal: local,
    ...over,
  });
}

function raceFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const P = PROFILES.demo;
  // Thu 2026-07-02: a 6 km tempo, the rolling-best reference for most cases.
  const tempo = raceRun('tempo', '2026-07-02T08:00:00', {
    name: 'Tempo Run',
    distance: 6000,
    movingTime: 1656,
    elapsedTime: 1656,
    averageHeartrate: 172,
    hasHeartrate: true,
  });
  type Ctx = { profile: AthleteProfile; history: Activity[]; raceResults?: RaceResult[] };
  const ctx: Ctx = { profile: P, history: [tempo] };
  const detect: Array<[string, Activity, Ctx]> = [
    [
      'parkrun 5k on a Saturday morning -> race (all signals)',
      raceRun('parkrun', '2026-07-04T09:00:00', {
        name: 'Saturday parkrun',
        distance: 5010,
        movingTime: 1230,
        elapsedTime: 1236,
        averageHeartrate: 176,
        hasHeartrate: true,
      }),
      ctx,
    ],
    [
      'weekday tempo -> not a race (vdot + intensity + gap = 0.4)',
      raceRun('tempo-2', '2026-07-09T08:00:00', {
        name: 'Tempo Run',
        distance: 6000,
        movingTime: 1656,
        elapsedTime: 1656,
        averageHeartrate: 172,
        hasHeartrate: true,
      }),
      ctx,
    ],
    [
      'flagged but slow, weekday evening -> race (flag alone)',
      raceRun('flagged-slow', '2026-07-08T19:00:00', {
        name: 'Evening Run',
        distance: 7300,
        movingTime: 2900,
        elapsedTime: 3400,
        averageHeartrate: 140,
        hasHeartrate: true,
        isRaceFlagged: true,
      }),
      ctx,
    ],
    [
      'Strava workout_type 1 without isRaceFlagged -> race',
      raceRun('workout-type-1', '2026-07-08T19:00:00', {
        name: 'Evening Run',
        distance: 4000,
        movingTime: 1500,
        elapsedTime: 1500,
        stravaWorkoutType: 1,
      }),
      ctx,
    ],
    [
      'treadmill 5k -> not a race (distance/vdot/pace skipped)',
      raceRun('treadmill-5k', '2026-07-04T09:00:00', {
        sportType: 'treadmill_run',
        trainer: true,
        name: 'Treadmill 5k',
        distance: 5000,
        movingTime: 1500,
        elapsedTime: 1500,
        averageHeartrate: 160,
        hasHeartrate: true,
      }),
      ctx,
    ],
    [
      'trail race far off any standard distance -> race (name + effort + weekend)',
      raceRun('trail-race', '2026-07-04T08:00:00', {
        sportType: 'trail_run',
        name: 'Mountain Trail Race',
        distance: 23400,
        movingTime: 9600,
        elapsedTime: 9700,
        totalElevationGain: 1200,
        averageHeartrate: 158,
        hasHeartrate: true,
      }),
      ctx,
    ],
    [
      'no HR: pace-vs-threshold intensity fallback, weak name token',
      raceRun('no-hr-10k', '2026-07-05T08:30:00', {
        name: 'Sunday 10k',
        distance: 10050,
        movingTime: 2520,
        elapsedTime: 2530,
      }),
      ctx,
    ],
    [
      'no local start -> no weekend signal',
      summary('no-local', {
        startDate: '2026-07-04T07:00:00Z',
        name: 'Half Marathon',
        distance: 21100,
        movingTime: 5760,
        elapsedTime: 5800,
      }),
      ctx,
    ],
    [
      'long stops and a plain name -> nothing but distance',
      raceRun('stops', '2026-07-07T12:00:00', {
        name: 'Lunch Run',
        distance: 5000,
        movingTime: 1800,
        elapsedTime: 2400,
      }),
      ctx,
    ],
    [
      'vdot 94-97% of the best -> half-weight vdot signal',
      raceRun('vdot-close', '2026-07-08T08:00:00', {
        name: 'Progression',
        distance: 6000,
        movingTime: 1710,
        elapsedTime: 1710,
      }),
      ctx,
    ],
    [
      'durable race results extend the rolling best past the raw prune',
      raceRun('after-prune', '2026-07-08T08:00:00', {
        name: 'Progression',
        distance: 6000,
        movingTime: 1710,
        elapsedTime: 1710,
      }),
      {
        profile: P,
        history: [],
        raceResults: [toRaceResult(tempo, detectRace(tempo, { profile: P }), now)],
      },
    ],
    [
      'walk -> score 0 (non-run)',
      raceRun('walk', '2026-07-04T09:00:00', {
        sportType: 'walk',
        name: 'Charity Race Walk',
        distance: 5000,
        movingTime: 3000,
        elapsedTime: 3000,
        isRaceFlagged: true,
      }),
      ctx,
    ],
  ];
  for (const [name, activity, context] of detect) {
    run(cases, name, 'detectRace', { activity, context }, (i) => detectRace(i.activity, i.context));
  }

  run(
    cases,
    'demo history: parkrun + half are races; tempo/easy/long are not',
    'detectRaceResults',
    { activities: HISTORY, context: { profile: P, overriddenIds: [] }, detectedAt: now },
    (i) => detectRaceResults(i.activities, i.context, i.detectedAt),
  );

  const results = detectRaceResults(HISTORY, { profile: P }, now);
  const pick = (id: string) => results.find((r) => r.activityId === id) as RaceResult;
  const sample = [pick('demo-race-parkrun'), pick('demo-race-half'), pick('demo-hist-3')];
  const overrides: RaceOverride[] = [
    { activityId: 'demo-race-half', verdict: 'rejected', setAt: now },
    { activityId: 'demo-hist-3', verdict: 'confirmed', setAt: now },
    { activityId: 'unknown', verdict: 'confirmed', setAt: now },
  ];
  run(
    cases,
    'overrides always win; unknown ids ignored',
    'resolveRaceResults',
    { results: sample, overrides },
    (i) => resolveRaceResults(i.results, i.overrides),
  );
  run(
    cases,
    'no overrides -> scorer verdicts',
    'resolveRaceResults',
    { results: sample, overrides: [] },
    (i) => resolveRaceResults(i.results, i.overrides),
  );

  type RaceRef = { activityId: string; date: string; vdot: number; isRace: boolean };
  const race = (activityId: string, date: string, vdot: number, isRace = true): RaceRef => ({
    activityId,
    date,
    vdot,
    isRace,
  });
  const recal: Array<[string, AthleteProfile, RaceRef[]]> = [
    ['race beats the anchor -> recalibrate', PROFILES.vdotOnly, [race('a', '2026-06-20', 47.3)]],
    [
      'best of several recent races wins',
      PROFILES.vdotOnly,
      [race('a', '2026-06-20', 46.1), race('b', '2026-07-04', 48.4), race('c', '2026-07-01', 47.0)],
    ],
    [
      'race does not beat the anchor -> null',
      profile({ id: 'vdot-50', vdot: 50 }),
      [race('a', '2026-07-04', 48.4)],
    ],
    ['equal after rounding -> null', PROFILES.vdotOnly, [race('a', '2026-07-04', 45.04)]],
    ['older than the window -> null', PROFILES.vdotOnly, [race('a', '2026-04-01', 52)]],
    ['dated after asOf -> null', PROFILES.vdotOnly, [race('a', '2026-07-20', 52)]],
    ['not a race (rejected) -> null', PROFILES.vdotOnly, [race('a', '2026-07-04', 52, false)]],
    ['untrusted pace (vdot 0) -> null', PROFILES.vdotOnly, [race('a', '2026-07-04', 0)]],
    [
      'threshold-only profile: anchor VDOT derived from speed',
      PROFILES.female,
      [race('a', '2026-07-04', 60)],
    ],
    ['empty profile: any race recalibrates', PROFILES.empty, [race('a', '2026-07-04', 40)]],
  ];
  for (const [name, prof, races] of recal) {
    run(
      cases,
      name,
      'recalibrateAnchorsFromRaces',
      { profile: prof, races, asOfDate: now, dailyLoads: [] },
      (i) => recalibrateAnchorsFromRaces(i.profile, i.races, i.asOfDate, i.dailyLoads),
    );
  }
  // PLAN-004: break-aware recalibration (DRF4 Table 9.1 through resolveCurrentVdot).
  type LoadRef = { date: string; durationSec: number };
  const trainDays = (from: string, to: string, off: [string, string][] = []): LoadRef[] => {
    const out: LoadRef[] = [];
    for (let d = from; d <= to; d = addDays(d, 1)) {
      if (!off.some(([a, b]) => d >= a && d <= b)) out.push({ date: d, durationSec: 3600 });
    }
    return out;
  };
  const anchored = profile({ id: 'anchored', vdot: 50, anchorsUpdatedAt: '2026-05-01T00:00:00Z' });
  const layoff: [string, string] = ['2026-05-11', '2026-06-21']; // 42 days, back on 06-22
  const breakCases: Array<[string, AthleteProfile, RaceRef[], LoadRef[]]> = [
    [
      'finished 6-week layoff lowers the anchor by Table 9.1',
      anchored,
      [],
      trainDays('2026-04-01', '2026-07-08', [layoff]),
    ],
    [
      'ongoing break -> null (only finished breaks count)',
      anchored,
      [],
      trainDays('2026-04-01', '2026-05-10'),
    ],
    [
      'one slow race in the window, no break -> null',
      anchored,
      [race('a', '2026-07-04', 44)],
      trainDays('2026-04-01', '2026-07-08'),
    ],
    [
      'post-break race beats the post-break anchor -> race',
      anchored,
      [race('a', '2026-07-04', 46)],
      trainDays('2026-04-01', '2026-07-08', [layoff]),
    ],
    [
      'pre-break race outside the 56-day window -> break',
      anchored,
      [race('a', '2026-05-09', 52)],
      trainDays('2026-04-01', '2026-07-08', [layoff]),
    ],
    [
      'undated anchor: no break factor -> null',
      PROFILES.vdotOnly,
      [],
      trainDays('2026-04-01', '2026-07-08', [layoff]),
    ],
    [
      '5-day gap is inside the Table 9.1 grace -> null',
      anchored,
      [],
      trainDays('2026-04-01', '2026-07-08', [['2026-06-01', '2026-06-05']]),
    ],
  ];
  for (const [name, prof, races, dailyLoads] of breakCases) {
    run(
      cases,
      name,
      'recalibrateAnchorsFromRaces',
      { profile: prof, races, asOfDate: now, dailyLoads },
      (i) => recalibrateAnchorsFromRaces(i.profile, i.races, i.asOfDate, i.dailyLoads),
    );
  }
  for (const [name, prof] of [
    ['vdot set', PROFILES.vdotOnly],
    ['threshold only', PROFILES.female],
    ['threshold pace wins over VDOT', profile({ id: 'both', thresholdSpeedMps: 3.6, vdot: 55 })],
    ['nothing known', PROFILES.empty],
  ] as const) {
    run(cases, name, 'currentAnchorVdot', { profile: prof }, (i) => currentAnchorVdot(i.profile));
  }

  return {
    file: 'race.json',
    description:
      'Race detection (RACE-011): the weighted scorer, override resolution and anchor recalibration.',
    functions: {
      detectRace: 'packages/core/src/science/race.ts',
      detectRaceResults: 'packages/core/src/science/race.ts',
      resolveRaceResults: 'packages/core/src/science/race.ts',
      recalibrateAnchorsFromRaces: 'packages/core/src/science/race.ts',
      currentAnchorVdot: 'packages/core/src/science/race.ts',
    },
    notes: [
      'Weights: flag 0.6, name strong 0.25 / weak 0.1, distance 0.2, vdot >= 97% of 56-day best 0.2 / >= 94% 0.1, intensity 0.15, gap 0.05, weekend morning 0.1. Score = min(1, sum) toFixed(3); isRace = score >= 0.5.',
      'Reasons/signals are sorted by weight descending; ties keep the order flag, name, distance, vdot, intensity, gap, weekend. Reason strings are part of the contract.',
      'Treadmill (trainer or treadmill_run) and manual activities skip distance, vdot and pace-intensity; vdot output is 0 for them. Non-run sports score 0 with no reasons.',
      'Weekday/hour come from startDateLocal chars (no timezone math); a missing startDateLocal means no weekend signal.',
      'detectRaceResults keeps runs with isRace, score >= 0.3, or an override; sorted by startDate then activityId.',
      'PLAN-004 recalibration: anchor = currentAnchorVdot (1 dp) dated anchorsUpdatedAt; best confirmed race in 56 days. Each goes through resolveCurrentVdot({ asOf: last training day <= asOfDate (finished breaks only), profile: { vdot, updatedAt: date }, dailyLoads }) for the Table 9.1 break factor. Race wins when its post-break VDOT > the post-break anchor (kind race); else a lower post-break anchor gives kind break; null when the 1 dp VDOT is unchanged. thresholdSpeedMps is 4 dp.',
      'Inputs use the RACE-010 Activity fields (isRaceFlagged, stravaWorkoutType); the Kotlin port (RACE-016) is android/core/science/.../race/Race.kt.',
    ],
    cases,
  };
}

function efficiencyFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const acts: Array<[string, Activity]> = [
    ['demo activity', DEMO],
    ['flat with drift', ACT.flat],
    ['hilly (grade from altitude)', ACT.hilly],
    ['hilly (gradeSmooth)', ACT.hillyGrade],
    ['steep clamp', ACT.steep],
    ['gap + stop', ACT.gaps],
    ['intervals', ACT.intervals],
    ['no time stream', ACT.noTime],
    ['hr-only streams (EF falls back to averageSpeed; decoupling undefined)', ACT.treadmill],
    ['summary only (no streams)', ACT.summaryOnly],
    ['no HR at all', ACT.noHrNoPace],
    [
      'HR stream but no averageHeartrate (EF uses stream mean)',
      { ...ACT.flat, id: 'no-avg-hr', averageHeartrate: undefined },
    ],
    ['too few samples', ACT.single],
    ['zero-length', ACT.zero],
  ];
  for (const [name, activity] of acts) {
    run(cases, name, 'efficiencyFactor', { activity }, (i) => efficiencyFactor(i.activity));
    run(cases, name, 'aerobicDecoupling', { activity }, (i) => aerobicDecoupling(i.activity));
  }
  return {
    file: 'efficiency.json',
    description: 'Efficiency Factor and aerobic decoupling (Pa:HR).',
    functions: {
      efficiencyFactor: 'packages/core/src/science/efficiency.ts',
      aerobicDecoupling: 'packages/core/src/science/efficiency.ts',
    },
    notes: [
      'Both return null (TS undefined) when not computable.',
      'efficiencyFactor = meanGap speed (m/s) x 60 / avg HR, rounded toFixed(2); avg HR prefers activity.averageHeartrate over the stream mean; speed prefers computeNgp(streams).meanGapSpeedMps over averageSpeed.',
      'aerobicDecoupling is a percentage rounded toFixed(1); halves split at time midpoint (times[i] < mid goes to the first half); needs >= 4 HR samples and a speed stream of the same length.',
    ],
    cases,
  };
}

function coachContext(over: Partial<CoachContext>, prof: AthleteProfile): CoachContext {
  return {
    generatedAt: '2026-07-09T00:00:00Z',
    profile: prof,
    recentActivities: [],
    ...over,
  };
}

function plannerFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const recent = (tss: number, durationSec: number, distanceKm: number) => ({
    date: '2026-07-08',
    name: 'Run',
    sportType: 'run' as const,
    distanceKm,
    durationSec,
    tss,
    loadMethod: 'rtss' as const,
  });
  const pmcAt = (tsb: number) => ({ date: '2026-07-08', ctl: 40, atl: 40 - tsb, tsb });
  const dist = (hardPct: number) => ({
    easySec: 0,
    moderateSec: 0,
    hardSec: 0,
    easyPct: 100 - hardPct,
    moderatePct: 0,
    hardPct,
  });
  const acwr = (flag: 'low' | 'ok' | 'high' | 'very_high') => ({
    date: '2026-07-08',
    acwr: 1,
    acuteLoad: 40,
    chronicLoad: 40,
    flag,
  });
  const P = PROFILES.demo;
  const nextCases: Array<[string, CoachContext, AthleteProfile?]> = [
    ['very high ACWR -> recovery', coachContext({ acwr: acwr('very_high'), fitness: pmcAt(5) }, P)],
    ['deep fatigue TSB < -25 -> recovery', coachContext({ fitness: pmcAt(-30) }, P)],
    [
      'last session hard -> easy 45',
      coachContext({ fitness: pmcAt(0), recentActivities: [recent(90, 3600, 12)] }, P),
    ],
    [
      'hard session two days ago -> threshold',
      coachContext(
        { today: '2026-07-10', fitness: pmcAt(0), recentActivities: [recent(90, 3600, 12)] },
        P,
      ),
    ],
    [
      'quick pace but no time in the hard zone, some fatigue -> threshold',
      coachContext(
        { fitness: pmcAt(-11.7), recentActivities: [{ ...recent(90, 3600, 12), hardSec: 0 }] },
        P,
      ),
    ],
    [
      'easy jog after a hard session the same day -> easy 45',
      coachContext(
        {
          fitness: pmcAt(0),
          recentActivities: [
            { ...recent(20, 1800, 5), hardSec: 0 },
            { ...recent(70, 3600, 12), hardSec: 900 },
          ],
        },
        P,
      ),
    ],
    [
      'easy long run the same day -> easy 45',
      coachContext(
        { fitness: pmcAt(0), recentActivities: [{ ...recent(110, 6900, 20.5), hardSec: 0 }] },
        P,
      ),
    ],
    [
      'long ride the same day does not count as a long run -> threshold',
      coachContext(
        {
          fitness: pmcAt(0),
          recentActivities: [{ ...recent(70, 6900, 40), sportType: 'other' as const, hardSec: 0 }],
        },
        P,
      ),
    ],
    [
      'five days off -> easy 45',
      coachContext(
        { today: '2026-07-14', fitness: pmcAt(8), recentActivities: [recent(90, 3600, 12)] },
        P,
      ),
    ],
    [
      'second day back after a break -> easy 45',
      coachContext(
        {
          today: '2026-07-15',
          fitness: pmcAt(8),
          recentActivities: [{ ...recent(40, 3000, 9), date: '2026-07-14' }, recent(40, 3000, 9)],
        },
        P,
      ),
    ],
    [
      'hard session yesterday, UTC clock a day ahead -> easy 45',
      coachContext(
        {
          generatedAt: '2026-07-10T01:30:00Z',
          today: '2026-07-09',
          fitness: pmcAt(0),
          recentActivities: [recent(90, 3600, 12)],
        },
        P,
      ),
    ],
    [
      'fresh with little intensity -> threshold',
      coachContext({ fitness: pmcAt(-5), weeklyDistribution: dist(10) }, P),
    ],
    [
      'fresh, peak phase -> interval',
      coachContext({ fitness: pmcAt(2), weeklyDistribution: dist(5), planPhase: 'peak' }, P),
    ],
    [
      'enough intensity, no recent long -> long 80',
      coachContext(
        {
          fitness: pmcAt(-3),
          weeklyDistribution: dist(25),
          recentActivities: [recent(40, 3000, 9)],
        },
        P,
      ),
    ],
    [
      'enough intensity, recent long -> easy 50',
      coachContext(
        {
          fitness: pmcAt(-3),
          weeklyDistribution: dist(25),
          recentActivities: [recent(40, 3000, 9), recent(110, 6000, 16)],
        },
        P,
      ),
    ],
    [
      'tired-ish, enough intensity -> easy 50',
      coachContext({ fitness: pmcAt(-15), weeklyDistribution: dist(30) }, P),
    ],
    ['empty context, defaults (tsb 0, hardPct 0) -> threshold', coachContext({}, P)],
    [
      'threshold from vdot (recovery branch)',
      coachContext({ fitness: pmcAt(-30) }, PROFILES.vdotOnly),
      PROFILES.vdotOnly,
    ],
    ['no anchors -> default 3.0 m/s threshold', coachContext({}, PROFILES.empty), PROFILES.empty],
  ];
  for (const [name, context, prof = P] of nextCases) {
    run(cases, name, 'proposeNextWorkout', { context, profile: prof }, (i) =>
      proposeNextWorkout(i.context, i.profile),
    );
  }

  const start = now.slice(0, 10);
  const goal = (g: Record<string, unknown>) => RaceGoal.parse(g);
  const skeletons: Array<[string, AthleteProfile, RaceGoal, number]> = [
    ['10k, 8 weeks, demo profile', P, goal({ distance: '10k', name: 'Autumn 10k' }), 8],
    ['5k, 4 weeks, beginner', PROFILES.beginner, goal({ distance: '5k' }), 4],
    ['half, 12 weeks, vdot-only profile', PROFILES.vdotOnly, goal({ distance: 'half' }), 12],
    ['marathon, 16 weeks, female', PROFILES.female, goal({ distance: 'marathon' }), 16],
    [
      'custom 15k, 6 weeks, no anchors',
      PROFILES.empty,
      goal({
        distance: 'custom',
        customDistanceM: 15000,
      }),
      6,
    ],
    ['2 weeks (no taper/peak arithmetic edge)', P, goal({ distance: '10k' }), 2],
    ['1 week', P, goal({ distance: '5k' }), 1],
    [
      'race 10 weeks out, 8 requested: start shifts so week 8 ends on race day',
      P,
      goal({ distance: '10k', name: 'Autumn 10k', date: addDays(start, 69) }),
      8,
    ],
    [
      'race in 3.5 weeks, 8 requested: shrinks to 3 whole weeks',
      P,
      goal({ distance: '5k', date: addDays(start, 24) }),
      8,
    ],
    [
      'race goal as full ISO datetime',
      PROFILES.vdotOnly,
      goal({ distance: 'half', date: `${addDays(start, 83)}T07:30:00Z` }),
      12,
    ],
    [
      'marathon race day exempt from the long-run cap',
      PROFILES.female,
      goal({ distance: 'marathon', date: addDays(start, 111) }),
      16,
    ],
    [
      '2-week build with race: hard day 6 eased before the race',
      P,
      goal({ distance: '10k', date: addDays(start, 13) }),
      2,
    ],
    [
      'race before the start date: no alignment',
      P,
      goal({ distance: '10k', date: addDays(start, -3) }),
      4,
    ],
  ];
  for (const [name, prof, g, weeks] of skeletons) {
    const params = {
      profile: prof,
      goal: g,
      weeks,
      startDate: now,
      planId: `golden-${weeks}w`,
      createdAt: now,
    };
    run(cases, name, 'buildPlanSkeleton', { params }, (i) => buildPlanSkeleton(i.params));
  }

  // MVP-025: plans seeded from the last 4 weeks of training (fitnessSeed).
  const seedOf = (
    weeklyMinutes: number,
    longestRunMin: number,
    vdot: number | null,
    runCount = 12,
  ): FitnessSeed => ({ weeklyMinutes, longestRunMin, vdot, runCount });
  const seeded: Array<[string, AthleteProfile, RaceGoal, number, FitnessSeed | null]> = [
    [
      'seeded: low-volume beginner, 5k, 8 weeks',
      PROFILES.beginner,
      goal({ distance: '5k' }),
      8,
      seedOf(75, 30, null, 9),
    ],
    [
      'seeded: below the 60 min/week floor, 10k, 6 weeks',
      PROFILES.empty,
      goal({ distance: '10k' }),
      6,
      seedOf(30, 15, null, 3),
    ],
    [
      'seeded: medium volume with VDOT paces, 10k, 12 weeks',
      P,
      goal({ distance: '10k', name: 'Autumn 10k' }),
      12,
      seedOf(180, 60, 45),
    ],
    [
      'seeded: medium volume, short long run (floor 40), half, 10 weeks',
      PROFILES.vdotOnly,
      goal({ distance: 'half' }),
      10,
      seedOf(240, 25, 48.3),
    ],
    [
      'seeded: high volume, marathon, 16 weeks',
      PROFILES.female,
      goal({ distance: 'marathon' }),
      16,
      seedOf(420, 120, 55.1),
    ],
    [
      'seeded: very high volume holds (cap), half with race date, 20 weeks',
      PROFILES.male,
      goal({ distance: 'half', date: addDays(start, 139) }),
      20,
      seedOf(700, 150, 62),
    ],
    [
      'seeded: long run capped by its 40% share, 4 weeks',
      P,
      goal({ distance: '10k' }),
      4,
      seedOf(120, 110, 40),
    ],
    [
      'seeded: from the demo history (fitnessSeed at the reference clock), 8 weeks',
      P,
      goal({ distance: '10k' }),
      8,
      fitnessSeed(HISTORY, now),
    ],
    [
      'fallback: fewer than 3 recent runs -> seed null = the unseeded skeleton',
      P,
      goal({ distance: '10k' }),
      8,
      fitnessSeed(HISTORY.slice(0, 2), now),
    ],
  ];
  for (const [name, prof, g, weeks, seed] of seeded) {
    const params = {
      profile: prof,
      goal: g,
      weeks,
      startDate: now,
      planId: `golden-seeded-${weeks}w`,
      createdAt: now,
      seed,
    };
    run(cases, name, 'buildPlanSkeleton', { params }, (i) => buildPlanSkeleton(i.params));
  }

  // MVP-026: no-race "build my fitness" plans (kind: 'build').
  const builds: Array<[string, AthleteProfile, number, FitnessSeed | null]> = [
    ['build: unseeded template fallback, 4 weeks', P, 4, null],
    ['build: unseeded template fallback, 16 weeks (long-run cap)', P, 16, null],
    ['build: low-volume beginner, 6 weeks', PROFILES.ageOnly, 6, seedOf(75, 30, null, 9)],
    ['build: below the 60 min/week floor, 5 weeks', P, 5, seedOf(30, 15, null, 3)],
    ['build: medium volume with VDOT paces, 8 weeks', PROFILES.vdotOnly, 8, seedOf(180, 60, 45)],
    ['build: high volume, 12 weeks', P, 12, seedOf(420, 120, 55.1)],
    ['build: very high volume holds (cap), 16 weeks', P, 16, seedOf(700, 150, 62)],
    [
      'build: from the demo history (fitnessSeed at the reference clock), 10 weeks',
      P,
      10,
      fitnessSeed(HISTORY, now),
    ],
    ['build: requested 2 weeks clamps to 4', P, 2, seedOf(120, 45, 40)],
    ['build: requested 30 weeks clamps to 16', P, 30, seedOf(150, 50, 42)],
  ];
  for (const [name, prof, weeks, seed] of builds) {
    const params = {
      profile: prof,
      // A race date on a build plan is ignored (no alignment, no race session).
      goal: goal({ distance: '10k', date: '2026-09-20' }),
      weeks,
      startDate: now,
      planId: `golden-build-${weeks}w`,
      createdAt: now,
      seed,
      kind: 'build' as const,
    };
    run(cases, name, 'buildPlanSkeleton', { params }, (i) => buildPlanSkeleton(i.params));
  }

  const types: WorkoutType[] = [
    'easy',
    'long',
    'recovery',
    'tempo',
    'threshold',
    'interval',
    'repetition',
    'race',
    'rest',
    'cross_training',
  ];
  for (const type of types) {
    run(
      cases,
      `${type} 47.5 min @ 3.33`,
      'makeSession',
      { type, durationMin: 47.5, thresholdSpeedMps: 3.33, opts: { date: start } },
      (i) => makeSession(i.type, i.durationMin, i.thresholdSpeedMps, i.opts),
    );
  }
  run(
    cases,
    'zero threshold omits pace',
    'makeSession',
    { type: 'easy', durationMin: 30, thresholdSpeedMps: 0, opts: {} },
    (i) => makeSession(i.type as WorkoutType, i.durationMin, i.thresholdSpeedMps, i.opts),
  );
  run(
    cases,
    'custom rationale and description',
    'makeSession',
    {
      type: 'tempo',
      durationMin: 40,
      thresholdSpeedMps: 4.0,
      opts: { rationale: 'Because.', description: 'Custom.' },
    },
    (i) => makeSession(i.type as WorkoutType, i.durationMin, i.thresholdSpeedMps, i.opts),
  );
  for (const g of [
    { distance: '5k' },
    { distance: '10k' },
    { distance: 'half' },
    { distance: 'marathon' },
    { distance: 'custom', customDistanceM: 15000 },
    { distance: 'custom' },
  ]) {
    run(cases, JSON.stringify(g), 'resolveRaceDistanceM', { goal: goal(g) }, (i) =>
      resolveRaceDistanceM(i.goal),
    );
  }

  return {
    file: 'planner.json',
    description: 'Deterministic next-workout suggestion, periodized plan skeleton, session maker.',
    functions: {
      proposeNextWorkout: 'packages/core/src/coach/planner.ts',
      buildPlanSkeleton: 'packages/core/src/coach/planner.ts',
      makeSession: 'packages/core/src/coach/planner.ts',
      resolveRaceDistanceM: 'packages/core/src/coach/planner.ts',
    },
    notes: [
      `buildPlanSkeleton params.startDate/createdAt are the pinned reference clock (${now}); startDate is truncated to YYYY-MM-DD inside.`,
      'With goal.date on/after the start, buildPlanSkeleton aligns to the race (alignToRace): weeks = max(1, min(requested, floor((daysBetween(start, race)+1)/7))), start = race - (weeks*7-1); the last week day 7 is a race session (goal distance at threshold speed) and a hard day 6 becomes an easy run of the same length.',
      'Strings (titles, descriptions, rationales incl. interpolated numbers like "TSB -30") are part of the contract and must match exactly.',
      'makeSession: durationSec = Math.round(min*60); targetTss = toFixed(0) of IF^2*hours*100; pace = Math.round(1000/speed) s/km; distance = Math.round(speed*durationSec); pace is omitted (absent) when speed <= 0.',
      'proposeNextWorkout threshold: profile.thresholdSpeedMps, else from vdot, else 3.0 m/s.',
      'buildPlanSkeleton params.seed (MVP-025, from fitnessSeed): absent/null = the fixed-minute skeleton. Present: paces from thresholdSpeedFromVdot(seed.vdot) when vdot is truthy; week volumes/long runs from seededShapes (start = max(60, weeklyMinutes); long = min(max(longestRunMin, 40), 140, 0.4*volume); same-phase loading weeks grow x1.08 up to max(start, min(2*start, 600)), a phase change holds volume; long x1.08 within 140 / 0.4*volume / 110 in peak; recovery 0.65x and taper 0.5x the last loading volume, recovery long = min(last long, 0.4*volume)); non-long sessions are template minutes x (volume - long) / template non-long minutes.',
      "buildPlanSkeleton params.kind (MVP-026): absent/'race' = the race plan above. 'build' = weeks clamped to 4..16 (Math.round, NaN -> 4); no alignToRace (goal.date ignored), start = the startDate key; phases base for week <= max(1, round(0.4*weeks)) else build (no peak, no taper); every 4th week recovery; no race session; seededShapes and the unseeded long-run progression use these phases unchanged; the plan gets kind 'build' and summary buildPlanSummary(weeks).",
    ],
    cases,
  };
}

function seedFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = now.slice(0, 10);
  const day = (n: number, hour = '06:00:00') => `${addDays(asOf, n)}T${hour}Z`;
  const r = (id: string, n: number, over: Partial<Activity> = {}) =>
    summary(id, {
      startDate: day(n),
      distance: 8000,
      movingTime: 2400,
      elapsedTime: 2500,
      ...over,
    });
  const window = [
    r('today-30min', 0, { movingTime: 1800, distance: 6000 }),
    r('first-day-in-window', -27, { movingTime: 5400, distance: 15000 }),
    r('manual-counts-for-volume', -10, {
      source: 'manual',
      manual: true,
      movingTime: 3000,
      distance: 12000,
    }),
    r('treadmill-counts-for-volume', -5, {
      sportType: 'treadmill_run',
      trainer: true,
      distance: 12000,
      movingTime: 2700,
    }),
    r('trail-run', -3, { sportType: 'trail_run', distance: 10000, movingTime: 3600 }),
    r('one-day-too-old', -28, { movingTime: 9000 }),
    r('after-asOf', 1, { movingTime: 9000 }),
    r('walk-ignored', -2, { sportType: 'walk', distance: 5000, movingTime: 3600 }),
    r('hike-ignored', -4, { sportType: 'hike', distance: 9000, movingTime: 9000 }),
  ];
  const cases_: Array<[string, Activity[], string]> = [
    ['demo history at the reference clock', HISTORY, now],
    [
      'demo history two weeks later (window partly empty)',
      HISTORY,
      `${addDays(asOf, 14)}T00:00:00Z`,
    ],
    ['window edges, manual/treadmill/trail runs count for volume, non-runs ignored', window, asOf],
    [
      'local start day wins over the UTC start',
      [
        r('late-local', -27, {
          startDate: day(-28, '23:30:00'),
          startDateLocal: `${addDays(asOf, -27)}T01:30:00Z`,
        }),
        r('a', 0),
        r('b', -1),
      ],
      asOf,
    ],
    [
      'VDOT from the last 56 days only; short / manual / treadmill / under-10-min efforts skipped',
      [
        r('a', 0, { distance: 2900, movingTime: 700 }), // < 3 km
        r('b', -1, { distance: 4000, movingTime: 590 }), // < 10 min
        r('c', -2, { distance: 9000, movingTime: 2400, manual: true }),
        r('d', -3, { distance: 9000, movingTime: 2400, trainer: true }),
        r('in-vdot-window', -55, { distance: 10000, movingTime: 2700 }),
        r('too-old-for-vdot', -56, { distance: 10000, movingTime: 2000 }),
      ],
      asOf,
    ],
    [
      'no qualifying VDOT run -> vdot null',
      [
        r('a', 0, { distance: 2000, movingTime: 900 }),
        r('b', -1, { distance: 2000, movingTime: 900 }),
        r('c', -2, { distance: 2500, movingTime: 900 }),
      ],
      asOf,
    ],
    ['exactly 3 runs -> seed', [r('a', 0), r('b', -7), r('c', -14)], asOf],
    ['2 runs -> null', [r('a', 0), r('b', -7)], asOf],
    ['2 runs + 1 outside the window -> null', [r('a', 0), r('b', -7), r('c', -28)], asOf],
    ['no activities -> null', [], asOf],
    ['asOf as a full ISO datetime', window, `${asOf}T18:45:00Z`],
  ];
  for (const [name, activities, at] of cases_) {
    run(cases, name, 'fitnessSeed', { activities: [...activities], asOf: at }, (i) =>
      fitnessSeed(i.activities, i.asOf),
    );
  }
  return {
    file: 'seed.json',
    description:
      'Fitness seed (MVP-025): recent running volume, long run and VDOT that seed a new plan.',
    functions: { fitnessSeed: 'packages/core/src/science/seed.ts' },
    notes: [
      'Runs only (run, trail_run, treadmill_run), bucketed by the first 10 chars of startDateLocal ?? startDate; asOf is truncated to YYYY-MM-DD.',
      'Volume window: the 28 days ending on asOf inclusive (asOf-27 .. asOf). weeklyMinutes = toFixed(sum(movingTime)/60/4, 1); longestRunMin = toFixed(max(movingTime)/60, 1); runCount = runs in the window. Manual and treadmill runs count for volume.',
      'vdot = toFixed(best vdotFromEffort, 1) over asOf-55 .. asOf from runs that are not manual or trainer, movingTime >= 600 s and distance >= 3000 m; null when none.',
      'Output is null when the volume window holds fewer than 3 runs.',
    ],
    cases,
  };
}

const T = 3.33;
type Entry = [number, WorkoutSuggestion];
const S = {
  rest: (d: number): Entry => [d, makeSession('rest', 0, T)],
  easy: (d: number, m: number): Entry => [d, makeSession('easy', m, T)],
  long: (d: number, m: number): Entry => [d, makeSession('long', m, T)],
  tempo: (d: number, m: number): Entry => [d, makeSession('tempo', m, T)],
  thr: (d: number, m: number): Entry => [d, makeSession('threshold', m, T)],
  int: (d: number, m: number): Entry => [d, makeSession('interval', m, T)],
  rec: (d: number, m: number): Entry => [d, makeSession('recovery', m, T)],
};

function week(weekNumber: number, phase: PlanPhase, entries: Entry[], withTss = false): PlanWeek {
  const days = entries.map(([day, s]) => ({ day, sessions: [s] }));
  const tss = days.reduce((a, d) => a + (d.sessions[0].targetTss ?? 0), 0);
  return {
    weekNumber,
    phase,
    focus: `${phase} week`,
    ...(withTss ? { targetTss: tss } : {}),
    days,
  };
}

function plan(id: string, weeks: PlanWeek[]): TrainingPlan {
  return {
    id,
    createdAt: '2026-07-09T00:00:00Z',
    goal: RaceGoal.parse({ distance: '10k' }),
    startDate: '2026-07-13',
    endDate: '2026-08-09',
    weeks,
  };
}

function guardrailFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const healthyWeek = (n: number, phase: PlanPhase = 'base') =>
    week(n, phase, [
      S.rest(1),
      S.easy(2, 45),
      S.thr(3, 40),
      S.easy(4, 40),
      S.rest(5),
      S.easy(6, 40),
      S.long(7, 70),
    ]);
  const plans: Array<[string, TrainingPlan]> = [
    [
      'valid skeleton (10k, 8 weeks)',
      buildPlanSkeleton({
        profile: PROFILES.demo,
        goal: RaceGoal.parse({ distance: '10k' }),
        weeks: 8,
        startDate: now,
        planId: 'skeleton',
        createdAt: now,
      }),
    ],
    ['healthy hand-built two weeks', plan('healthy', [healthyWeek(1), healthyWeek(2)])],
    [
      'back-to-back hard days',
      plan('b2b', [
        week(1, 'build', [
          S.rest(1),
          S.thr(2, 50),
          S.int(3, 45),
          S.easy(4, 40),
          S.rest(5),
          S.tempo(6, 40),
          S.long(7, 75),
        ]),
      ]),
    ],
    [
      'no rest day',
      plan('no-rest', [
        week(1, 'base', [
          S.easy(1, 30),
          S.easy(2, 45),
          S.thr(3, 40),
          S.easy(4, 40),
          S.easy(5, 35),
          S.easy(6, 40),
          S.long(7, 70),
        ]),
      ]),
    ],
    [
      'recovery runs do NOT count as rest',
      plan('recovery-rest', [
        week(1, 'base', [
          S.rec(1, 30),
          S.easy(2, 45),
          S.thr(3, 40),
          S.easy(4, 40),
          S.easy(5, 35),
          S.easy(6, 40),
          S.long(7, 70),
        ]),
      ]),
    ],
    [
      'long run over 45% of the week',
      plan('long-cap', [
        week(1, 'base', [S.rest(1), S.easy(2, 30), S.rest(3), S.easy(4, 30), S.long(7, 150)]),
      ]),
    ],
    [
      'TSS ramp > 35% between loading weeks (taper/recovery skipped)',
      plan('ramp', [
        healthyWeek(1),
        week(2, 'recovery', [S.rest(1), S.easy(2, 30), S.rest(3), S.easy(4, 30), S.long(7, 50)]),
        week(3, 'build', [
          S.rest(1),
          S.thr(2, 70),
          S.easy(3, 60),
          S.tempo(4, 60),
          S.rest(5),
          S.easy(6, 60),
          S.long(7, 110),
        ]),
      ]),
    ],
    [
      'week.targetTss overrides session sum for ramp',
      plan('cached-tss', [
        week(1, 'base', [S.rest(1), S.easy(2, 45), S.long(7, 60)], true),
        { ...healthyWeek(2), targetTss: 50 },
      ]),
    ],
    [
      'everything wrong at once',
      plan('all-bad', [
        week(1, 'base', [S.easy(1, 30), S.easy(2, 30), S.easy(3, 30), S.long(7, 60)]),
        week(2, 'build', [
          S.thr(1, 60),
          S.int(2, 60),
          S.tempo(3, 60),
          S.easy(4, 50),
          S.easy(5, 50),
          S.easy(6, 50),
          S.long(7, 180),
        ]),
      ]),
    ],
    [
      'week of daily recovery runs has no rest day',
      plan('all-recovery', [
        week(1, 'recovery', [
          S.rec(1, 30),
          S.rec(2, 30),
          S.rec(3, 30),
          S.rec(4, 30),
          S.rec(5, 30),
          S.rec(6, 30),
          S.rec(7, 30),
        ]),
      ]),
    ],
    [
      'hard day 7 then hard day 1 of the next week',
      plan('b2b-across-weeks', [
        week(1, 'build', [
          S.rest(1),
          S.easy(2, 45),
          S.easy(3, 40),
          S.easy(4, 40),
          S.rest(5),
          S.easy(6, 40),
          S.int(7, 50),
        ]),
        week(2, 'build', [
          S.thr(1, 50),
          S.easy(2, 45),
          S.easy(3, 40),
          S.rest(4),
          S.easy(5, 40),
          S.rest(6),
          S.long(7, 70),
        ]),
      ]),
    ],
    [
      'race day is exempt from the long-run cap',
      plan('race-week', [
        week(1, 'taper', [
          S.rest(1),
          S.thr(2, 30),
          S.easy(3, 30),
          S.rest(4),
          S.easy(5, 25),
          S.rest(6),
          [7, makeSession('race', 210, T)],
        ]),
      ]),
    ],
    ['empty plan', plan('empty', [])],
  ];

  const ctxs: Array<[string, Record<string, unknown>]> = [
    ['cold start (TSS ratio ramp)', { experienceLevel: 'intermediate' }],
    ['seeded CTL ramp, beginner', { seedCtl: 20, seedAtl: 25, experienceLevel: 'beginner' }],
    ['seeded CTL ramp, advanced', { seedCtl: 55, seedAtl: 50, experienceLevel: 'advanced' }],
  ];
  for (const [pname, p] of plans) {
    for (const [cname, ctx] of ctxs) {
      run(cases, `${pname} / ${cname}`, 'validatePlan', { plan: p, ctx }, (i) =>
        validatePlan(i.plan, i.ctx),
      );
      if (cname.includes('advanced')) continue; // keep the file size in check
      run(cases, `${pname} / ${cname}`, 'repairPlan', { plan: p, ctx }, (i) =>
        repairPlan(i.plan, i.ctx),
      );
    }
  }
  // Repaired plans re-validated (what the coach does after repair).
  for (const [pname, p] of plans.slice(2)) {
    const ctx = { experienceLevel: 'intermediate' as const };
    const repaired = repairPlan(p, ctx).plan;
    run(cases, `re-validate repaired: ${pname}`, 'validatePlan', { plan: repaired, ctx }, (i) =>
      validatePlan(i.plan, i.ctx),
    );
  }

  return {
    file: 'guardrail.json',
    description: 'Plan guardrail validator and deterministic repairer.',
    functions: {
      validatePlan: 'packages/core/src/coach/guardrail.ts',
      repairPlan: 'packages/core/src/coach/guardrail.ts',
    },
    notes: [
      'Constants: MAX_WEEKLY_RAMP=1.35, MIN_REST_DAYS=1, LONG_RUN_MAX_FRACTION=0.45, MIN_SESSION_MIN=10, MAX_REPAIR_ITERS=40, projection epoch 2000-01-01.',
      'ctx.seedCtl PRESENT switches the ramp rule to the CTL-rise cap (ctlRampCap by experienceLevel) projected through buildPmcSeries; ABSENT uses the week-over-week TSS ratio. experienceLevel defaults to intermediate; seedAtl to 0.',
      'Violation messages (incl. the "≤" character and toFixed(1) CTL numbers) are part of the contract.',
      'repairPlan returns {plan, fixed}; it never mutates its input and recomputes week targetTss/targetDistanceKm.',
      'Rest days are rest-only (a recovery run is not rest); back-to-back hard days are also checked across the week boundary (week N day 7 -> week N+1 day 1, repaired first by easing week N+1 day 1); race sessions are excluded from the long-run cap (both total and longest).',
    ],
    cases,
  };
}

/** Notes that are an injury today, then notes that are not. */
const INJURY_NOTES = [
  'sharp knee pain, injured',
  'I injured my calf',
  'calf injury',
  'stabbing pain under the kneecap',
  'the pain was really sharp',
  'pulled my left hamstring',
  'I think I strained a muscle',
  'rolled my ankle on the trail',
  'limping since yesterday',
  'maybe a stress fracture',
  'still not injury-free, tore my calf',
  '',
  'sore calf',
  'some pain in my left shin',
  'no sharp pain today',
  'not injured, just tired',
  "I'm not really injured",
  'it isn\u2019t an injury',
  'injury-free for a year',
  'back from injury and feeling good',
  'worried about injury',
  'injury prevention exercises',
  'was injured last year',
  'foam rolled my calf',
  'pulled my hat down',
];

/** Symptoms added on 2026-12-24, then the ordinary talk next to them. */
const ADDED_STOPS = [
  'felt like a heart attack',
  'my afib came back',
  'A-fib again',
  'diagnosed with atrial fibrillation',
  'arrhythmia during the tempo',
  'coughing up blood',
  'coughed up a bit of blood',
  'blood in my phlegm',
  'chest discomfort on the hill',
  'my chest felt uncomfortable',
  'discomfort in my chest',
  'pain down my left arm',
  'pain radiating down my arm',
  'left arm went numb',
  'numbness in my left arm',
];
const ADDED_NOT_STOPS = [
  'Heart Attack Hill repeats',
  'cough, then a blood test',
  'uncomfortable chest strap',
  'sore arms from the gym',
  'left arm hurts from the bench press',
  'pain in my left arm after the flu jab',
  'arms felt heavy',
  'ran down the hill with both arms out',
  'hard to breathe on the last rep',
];

function safetyFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  run(cases, 'constant', 'PARQ_QUESTIONS', {}, () => PARQ_QUESTIONS);
  run(cases, 'constant', 'DISCLAIMER', {}, () => DISCLAIMER);
  const p = PROFILES.demo;
  const flagged = profile({
    id: 'flagged',
    medicalClearance: false,
    healthFlags: ['heart condition', 'bone or joint problem'],
  });
  const notes: Array<[string, Record<string, unknown>]> = [
    ['chest pain -> stop', { text: 'Felt some chest pain on the last hill' }],
    ['case-insensitive -> stop', { text: 'CHEST TIGHTNESS after intervals' }],
    ['shortness of breath -> stop', { text: 'I was short of breath at an easy pace' }],
    ['dizziness -> stop', { text: 'got dizzy near the end' }],
    ['fainted -> stop', { text: 'I nearly fainted at the finish' }],
    ['passed out -> stop', { text: 'passed out briefly after the race' }],
    ['blacked out -> stop', { text: 'blacked out for a second' }],
    ['palpitations -> stop', { text: 'heart palpitations during the tempo' }],
    ['bare palpitations -> stop', { text: 'Palpitations on the last rep' }],
    ['lightheaded -> stop', { text: 'felt lightheaded after the hill' }],
    ['chest feels tight -> stop', { text: 'my chest feels tight on climbs' }],
    ["can't breathe -> stop", { text: "I can't breathe properly when I push" }],
    ['heart racing -> stop', { text: 'heart was racing at rest' }],
    ['negative: tight hamstrings', { text: 'tight hamstrings after the long run' }],
    ['negative: heart rate talk', { text: 'heart rate stayed in zone 2' }],
    ['severe pain -> stop (no extra warning)', { text: 'severe pain in my knee' }],
    ['pain -> warning', { text: 'some pain in my left shin' }],
    ['injured -> warning', { text: 'I am injured, calf strain' }],
    ['soreness -> warning', { text: 'general soreness today' }],
    ['sick -> warning', { text: 'feeling sick' }],
    ['fever -> warning', { text: 'had a fever yesterday' }],
    ['negative: happy note', { text: 'Felt great, smooth and relaxed!' }],
    ['negative: word boundary ("painting" is not "pain")', { text: 'painting the fence' }],
    ['negative: "chest" alone', { text: 'Wore my new chest strap' }],
    // #1062: other wordings of the same symptoms, and the ordinary talk next to them.
    ...[
      'chest pains and pressure in my chest',
      'a sharp pain on the left side of my chest',
      'my chest really hurt on the hill',
      'chest was hurting after the run',
      'tight chest',
      'my chest feels a bit heavy',
      'severe pains in my side',
      'kept passing out',
      'thought I was blacking out',
      'faintness after the last rep',
      'I lost consciousness for a moment',
      'I went unconscious',
      'collapsed after the run',
      'I nearly collapsed at the finish',
      'heart skipped a beat',
      'heart keeps skipping',
      'my heart was really racing in bed',
      'heart fluttered on the sofa',
      'my heart missed a beat',
      'skipped heartbeats after coffee',
      'irregular heartbeats',
      'my heartbeat felt irregular',
      'difficulty in breathing',
      'unable to catch my breath',
      'out of breath at rest',
      'breathlessness out of proportion to the pace',
      'unusually out of breath',
      'chest  pain',
      'chest\npain',
      'chest\u00a0pain',
      'can\u2018t breathe',
    ].map((text): [string, Record<string, unknown>] => [
      `wording: ${JSON.stringify(text)} -> stop`,
      { text },
    ]),
    ...[
      'chest press and rows at the gym',
      'chest day, then an easy 5k',
      'tight chest strap, had to loosen it',
      'pressure on the chest strap made it slip',
      'a chest cold since Monday',
      'collapsed on the sofa afterwards',
      'I collapsed after the run on the couch',
      'my pace collapsed during the last km',
      'race pressure got to me',
      'at the heart of racing season',
      'volunteered passing out water at the race',
      'out of breath after the sprint',
    ].map((text): [string, Record<string, unknown>] => [
      `negative wording: ${JSON.stringify(text)}`,
      { text },
    ]),
    ...[...ADDED_STOPS, ...ADDED_NOT_STOPS].map((text): [string, Record<string, unknown>] => [
      `added wording: ${JSON.stringify(text)}`,
      { text },
    ]),
    ['empty text', { text: '' }],
    ['no text field', {}],
    ['profile health flags + no clearance', { text: 'all good', profile: flagged }],
    ['cleared profile adds nothing', { text: 'all good', profile: p }],
    ['very high ACWR -> load warning', { acwrFlag: 'very_high' }],
    ['high ACWR -> nothing', { acwrFlag: 'high' }],
    ['TSB -31 -> load warning', { tsb: -31 }],
    ['TSB -30 -> nothing (strict <)', { tsb: -30 }],
    [
      'everything at once',
      { text: 'chest pain and sore legs', profile: flagged, tsb: -40, acwrFlag: 'very_high' },
    ],
  ];
  for (const [name, input] of notes) {
    run(cases, name, 'detectRedFlags', { input }, (i) => detectRedFlags(i.input));
    run(cases, name, 'shouldHalt', { flags: detectRedFlags(input) }, (i) => shouldHalt(i.flags));
  }
  for (const text of INJURY_NOTES) {
    run(cases, JSON.stringify(text), 'describesInjury', { text }, (i) => describesInjury(i.text));
  }
  for (const [name, answers] of [
    ['all no -> cleared', [false, false, false, false, false, false, false]],
    ['chest pain yes', [false, true, false, false, false, false, false]],
    ['several yes', [true, false, true, true, false, true, false]],
    ['short answers array -> not cleared (incomplete)', [false, true]],
    ['empty answers -> not cleared (incomplete)', []],
    ['too many answers -> not cleared', [false, false, false, false, false, false, false, false]],
  ] as const) {
    run(cases, name, 'screenReadiness', { answers: [...answers] }, (i) =>
      screenReadiness(i.answers),
    );
  }
  for (const [name, labels] of [
    ['known labels', ['injury', 'sleep']],
    ['case/whitespace normalized + dedup', [' Injury ', 'INJURY', 'stress']],
    ['unknown ignored', ['banana', 'fatigue']],
    ['empty', []],
  ] as const) {
    run(cases, name, 'classifierWarnings', { labels: [...labels] }, (i) =>
      classifierWarnings(i.labels),
    );
  }
  return {
    file: 'safety.json',
    description:
      'Safety layer: PAR-Q questions, disclaimer, red-flag detection, readiness screening.',
    functions: {
      PARQ_QUESTIONS: 'packages/core/src/coach/safety.ts (constant; input is {})',
      DISCLAIMER: 'packages/core/src/coach/safety.ts (constant; input is {})',
      detectRedFlags: 'packages/core/src/coach/safety.ts',
      shouldHalt: 'packages/core/src/coach/safety.ts',
      describesInjury: 'packages/core/src/coach/safety.ts',
      screenReadiness: 'packages/core/src/coach/safety.ts',
      classifierWarnings: 'packages/core/src/coach/safety.ts',
    },
    notes: [
      'detectRedFlags keyword regexes are case-insensitive with \\b word boundaries; at most one stop keyword flag, and keyword warnings are only checked when there is no stop flag.',
      'Flag order: keyword, health (healthFlags), health (medicalClearance === false), load (ACWR very_high), load (tsb < -30).',
      'screenReadiness clears only a COMPLETE answer list (length === PARQ_QUESTIONS.length) of all "no"; a wrong-length list appends the "incomplete screening" health flag.',
    ],
    cases,
  };
}

function readinessFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = now.slice(0, 10);
  /** Readings at `asOf - n` for each `[n, bpm]`. */
  const w = (entries: Array<[number, number]>): WellnessDay[] =>
    entries.map(([n, restingHr]) => ({ date: addDays(asOf, -n), restingHr }));
  /** 30 baseline days (asOf-36 .. asOf-7) from a repeating bpm pattern. */
  const baseline = (pattern: number[]): Array<[number, number]> =>
    Array.from({ length: 30 }, (_, i) => [i + 7, pattern[i % pattern.length] as number]);
  const steady = baseline([49, 51]); // mean 50, SD 1 -> margin 3
  const noisy = baseline([44, 56]); // mean 50, SD 6 -> margin 5 (bpm rule)
  const flat = baseline([50]); // SD 0 -> SD floor 1.5 -> margin 3
  const sparse = (entries: Array<[number, number]>) => entries.filter(([n]) => n % 3 === 0);

  const trends: Array<[string, WellnessDay[], string]> = [
    ['normal: latest inside the band', w([...steady, [0, 52], [2, 50]]), asOf],
    ['elevated: latest above baseline + 2 SD (< +5 bpm)', w([...steady, [0, 54]]), asOf],
    ['exactly on the upper band edge is normal', w([...steady, [0, 53]]), asOf],
    ['noisy baseline: +5 bpm rule decides (normal at +5)', w([...noisy, [0, 55]]), asOf],
    ['noisy baseline: elevated above +5 bpm', w([...noisy, [0, 56]]), asOf],
    ['flat baseline: SD floor keeps +2 bpm normal', w([...flat, [0, 52]]), asOf],
    ['flat baseline: elevated at +4 bpm', w([...flat, [0, 54]]), asOf],
    [
      'sustained: 7-day mean elevated though today is normal',
      w([...steady, [6, 56], [5, 57], [4, 56], [3, 55], [2, 56], [0, 52]]),
      asOf,
    ],
    ['recent week stays out of the baseline', w([...steady, [6, 70], [0, 70]]), asOf],
    ['sparse manual logging still judged', w([...sparse(steady), [1, 51]]), asOf],
    ['no reading in the last 7 days -> insufficient', w(steady), asOf],
    [
      '4 baseline readings -> insufficient',
      w([
        [10, 50],
        [12, 51],
        [14, 49],
        [16, 50],
        [0, 60],
      ]),
      asOf,
    ],
    [
      '1 baseline reading -> insufficient (singular)',
      w([
        [10, 50],
        [0, 60],
      ]),
      asOf,
    ],
    ['no data -> insufficient', [], asOf],
    ['readings after asOf ignored; asOf as datetime', w([...steady, [0, 51], [-1, 80]]), now],
    [
      'duplicate date: last entry wins',
      [...w([...steady, [0, 70]]), { date: asOf, restingHr: 51 }],
      asOf,
    ],
    // NAV-001 added HRV and sleep to the demo check-ins; the trend reads only
    // resting HR, so the case keeps its resting-HR-only input byte for byte.
    [
      'demo wellness at the reference clock',
      demoWellness(now).map(({ date, restingHr }) => ({ date, restingHr })),
      now,
    ],
  ];
  for (const [name, days, at] of trends) {
    run(cases, name, 'restingHrTrend', { days, asOf: at }, (i) => restingHrTrend(i.days, i.asOf));
  }

  const normal = restingHrTrend(w([...steady, [0, 50]]), asOf);
  const elevated = restingHrTrend(w([...steady, [0, 58]]), asOf);
  const insufficient = restingHrTrend([], asOf);
  const scores: Array<[string, Parameters<typeof readiness>[0]]> = [
    ['normal, fresh, ok -> 100 high', { rhr: normal, tsb: 2, acwrFlag: 'ok' }],
    ['normal, TSB -10 boundary -> 100', { rhr: normal, tsb: -10, acwrFlag: 'ok' }],
    ['normal, TSB -10.1 -> 90', { rhr: normal, tsb: -10.1, acwrFlag: 'ok' }],
    ['normal, TSB -20 -> 90', { rhr: normal, tsb: -20, acwrFlag: 'ok' }],
    ['normal, TSB -25 -> 80', { rhr: normal, tsb: -25, acwrFlag: 'ok' }],
    ['normal, TSB -25, ACWR high -> 65 moderate', { rhr: normal, tsb: -25, acwrFlag: 'high' }],
    ['normal, TSB -35 -> 65 moderate', { rhr: normal, tsb: -35, acwrFlag: 'ok' }],
    ['normal, TSB -35, ACWR high -> 50 low', { rhr: normal, tsb: -35, acwrFlag: 'high' }],
    ['normal, TSB -35, very high -> 35 low', { rhr: normal, tsb: -35, acwrFlag: 'very_high' }],
    ['normal, ACWR very high -> 70 moderate', { rhr: normal, tsb: 0, acwrFlag: 'very_high' }],
    ['normal, ACWR low counts as fine', { rhr: normal, tsb: 0, acwrFlag: 'low' }],
    ['elevated alone -> 55 low', { rhr: elevated, tsb: 0, acwrFlag: 'ok' }],
    [
      'elevated + everything bad -> clamps at 0',
      { rhr: elevated, tsb: -40, acwrFlag: 'very_high' },
    ],
    ['normal, no load data -> RHR only', { rhr: normal }],
    ['elevated, no load data -> 55 low', { rhr: elevated }],
    [
      'insufficient RHR -> neutral 50 unknown',
      { rhr: insufficient, tsb: -40, acwrFlag: 'very_high' },
    ],
  ];
  for (const [name, input] of scores) {
    run(cases, name, 'readiness', { ...input }, (i) => readiness(i));
  }

  // proposeNextWorkout with readiness on the context (planner.json keeps the
  // readiness-free cases so it stays readable by the current Kotlin model).
  const P = PROFILES.demo;
  const ctx = (over: Partial<CoachContext>): CoachContext => ({
    generatedAt: '2026-07-09T00:00:00Z',
    profile: P,
    recentActivities: [],
    fitness: { date: '2026-07-08', ctl: 40, atl: 45, tsb: -5 },
    weeklyDistribution: {
      easySec: 0,
      moderateSec: 0,
      hardSec: 0,
      easyPct: 95,
      moderatePct: 0,
      hardPct: 5,
    },
    ...over,
  });
  const lowReady = readiness({ rhr: elevated, tsb: -5, acwrFlag: 'ok' });
  const veryLowReady = readiness({ rhr: elevated, tsb: -35, acwrFlag: 'high' });
  const nexts: Array<[string, CoachContext]> = [
    [
      'fresh + high readiness -> threshold (unchanged)',
      ctx({ readiness: readiness({ rhr: normal, tsb: -5 }) }),
    ],
    [
      'fresh + unknown readiness -> threshold (neutral)',
      ctx({ readiness: readiness({ rhr: insufficient }) }),
    ],
    ['fresh + low readiness (elevated RHR) -> easy 40', ctx({ readiness: lowReady })],
    [
      'peak phase + low readiness -> easy 40, not intervals',
      ctx({ planPhase: 'peak', readiness: lowReady }),
    ],
    ['very low readiness (< 40) -> recovery 30', ctx({ readiness: veryLowReady })],
    [
      'very high ACWR still wins over readiness -> recovery 30',
      ctx({
        acwr: { date: '2026-07-08', acwr: 1.6, acuteLoad: 60, chronicLoad: 37, flag: 'very_high' },
        readiness: lowReady,
      }),
    ],
  ];
  for (const [name, context] of nexts) {
    run(cases, name, 'proposeNextWorkout', { context, profile: P }, (i) =>
      proposeNextWorkout(i.context, i.profile),
    );
  }

  const T3 = 3.33;
  for (const type of ['interval', 'threshold', 'long', 'easy', 'recovery'] as const) {
    for (const [label, r] of [
      ['low', lowReady],
      ['high', readiness({ rhr: normal, tsb: 0 })],
    ] as const) {
      run(
        cases,
        `${type} with ${label} readiness`,
        'validateNextWorkout',
        { suggestion: makeSession(type, 50, T3), readiness: r },
        (i) => validateNextWorkout(i.suggestion, i.readiness),
      );
    }
  }

  return {
    file: 'readiness.json',
    description:
      'Resting-HR trend, readiness score and the low-readiness next-workout downgrade (RACE-023).',
    functions: {
      restingHrTrend: 'packages/core/src/science/readiness.ts',
      readiness: 'packages/core/src/science/readiness.ts',
      proposeNextWorkout: 'packages/core/src/coach/planner.ts (with context.readiness)',
      validateNextWorkout: 'packages/core/src/coach/guardrail.ts',
    },
    notes: [
      'restingHrTrend: days are deduped by date (last entry in input order wins) and dates after asOf (truncated to YYYY-MM-DD) are ignored. Recent window asOf-6..asOf; baseline window asOf-36..asOf-7 (30 days). latest = the last recent reading; mean7 = mean of recent readings; baseline = mean, sd = POPULATION SD of baseline readings.',
      'margin = min(5, 2 * max(sd, 1.5)); bandLow/bandHigh = baseline -/+ margin. flag: insufficient_data when no recent reading, or fewer than 5 baseline readings (checked in that order); else elevated when latest > baseline + margin, else when mean7 > baseline + margin; else normal. Comparisons use UNROUNDED values; reported mean7/baseline/sd/deltas/band are toFixed(1). Reason strings are part of the contract.',
      'readiness: insufficient_data -> score 50, level unknown, reasons [trend reason, neutral sentence], insufficientData true. Else score = clamp(100 - rhr(elevated 45) - tsb(>= -10: 0, >= -20: 10, >= -30: 20, else 35; absent: 0) - acwr(high 15, very_high 30, else 0), 0, 100); level high >= 75, moderate >= 60, else low. Reasons: trend reason, then a form sentence (or the no-load sentence when tsb is absent), then a workload sentence when acwrFlag is present.',
      'proposeNextWorkout: after the very_high-ACWR / TSB < -25 recovery branch and before every other branch, level low returns recovery 30 min when score < 40, else easy 40 min, with the readiness rationale. Levels high/moderate/unknown change nothing.',
      'validateNextWorkout: with level low, a quality type (tempo, threshold, interval, repetition, race) or long yields one error violation (rule readiness-low-no-hard); otherwise [].',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// readiness-v2.json — five signals and plain rules (revamp)
// ---------------------------------------------------------------------------

function readinessV2File(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = now.slice(0, 10);
  /** 37 steady days (two alternating readings), then `last` over the newest days (index 0 = asOf). */
  const days = (last: Array<Partial<RecoveryDay>> = []): RecoveryDay[] =>
    Array.from({ length: 37 }, (_, n) => ({
      date: addDays(asOf, -n),
      restingHr: n % 2 ? 49 : 51,
      hrvMs: n % 2 ? 58 : 64,
      sleepHours: n % 2 ? 7.25 : 7.75,
      ...last[n],
    }));
  const bad = (n: number, over: Partial<RecoveryDay>) => Array.from({ length: n }, () => over);
  /** 50 days of 5 sessions a week; the last 7 finished days scaled by `recent`. */
  const loads = (recent = 1, history = 49): LoadDay[] =>
    Array.from({ length: history }, (_, i) => ({
      date: addDays(asOf, -(i + 1)),
      load: i % 7 === 2 || i % 7 === 5 ? 0 : (40 + (i % 7) * 5 + (i % 3)) * (i < 7 ? recent : 1),
    })).filter((l) => l.load > 0);
  const report = (n: number, energy: number, soreness: number, stress: number): SelfReport => ({
    date: addDays(asOf, -n),
    energy,
    soreness,
    stress,
  });
  const usual = Array.from({ length: 10 }, (_, i) => report(i + 1, 4, 2, i % 2 ? 2 : 3));

  const inputs: Array<[string, ReadinessV2Input]> = [
    ['everything normal -> ready', { asOf, days: days(), loads: loads() }],
    [
      'only resting HR raised, far above the band -> ease on it alone',
      { asOf, days: days(bad(3, { restingHr: 66 })), loads: loads() },
    ],
    [
      'resting HR normal today but raised over the week -> ease; the 7-day mean is shown',
      { asOf, days: days([{ restingHr: 52 }, ...bad(6, { restingHr: 58 })]), loads: loads() },
    ],
    ['only HRV low -> watch', { asOf, days: days(bad(7, { hrvMs: 44 })), loads: loads() }],
    [
      'HRV above the band is not a strain',
      { asOf, days: days(bad(7, { hrvMs: 85 })), loads: loads() },
    ],
    [
      'one low HRV night does not move the 7-day mean out of the band',
      { asOf, days: days([{ hrvMs: 52 }]), loads: loads() },
    ],
    ['one short night -> watch', { asOf, days: days([{ sleepHours: 4.4 }]), loads: loads() }],
    [
      'a short week with a normal last night -> watch on the week',
      { asOf, days: days([{ sleepHours: 7 }, ...bad(6, { sleepHours: 6 })]), loads: loads() },
    ],
    ['a long night is not a strain', { asOf, days: days([{ sleepHours: 9.6 }]), loads: loads() }],
    ['only load high -> watch', { asOf, days: days(), loads: loads(1.8) }],
    ['a light week is not a strain', { asOf, days: days(), loads: loads(0.3) }],
    [
      'resting HR raised and HRV low -> ease',
      { asOf, days: days(bad(7, { restingHr: 60, hrvMs: 44 })), loads: loads() },
    ],
    [
      'load high and a short night -> ease; load counts once',
      { asOf, days: days([{ sleepHours: 5 }]), loads: loads(1.8) },
    ],
    [
      'all four measured signals out -> ease',
      { asOf, days: days(bad(7, { restingHr: 60, hrvMs: 40, sleepHours: 5 })), loads: loads(2) },
    ],
    [
      'fine self-report, no history of answers -> ready',
      { asOf, days: days(), loads: loads(), selfReports: [report(0, 3, 3, 3)] },
    ],
    [
      'self-report below par alone -> watch',
      { asOf, days: days(), loads: loads(), selfReports: [report(0, 2, 4, 3)] },
    ],
    [
      'worse than the usual answers -> watch',
      { asOf, days: days(), loads: loads(), selfReports: [...usual, report(0, 3, 3, 4)] },
    ],
    [
      'the same answers as usual -> ready',
      { asOf, days: days(), loads: loads(), selfReports: [...usual, report(0, 4, 2, 3)] },
    ],
    [
      'no energy -> ease on the self-report alone',
      { asOf, days: days(), loads: loads(), selfReports: [...usual, report(0, 1, 2, 2)] },
    ],
    [
      'very sore -> ease on the self-report alone',
      { asOf, days: days(), loads: loads(), selfReports: [report(0, 4, 5, 1)] },
    ],
    [
      'bad all round (9 of 12) -> ease, other strained signals follow',
      {
        asOf,
        days: days([{ sleepHours: 4 }]),
        loads: loads(),
        selfReports: [report(0, 2, 4, 4)],
      },
    ],
    [
      'the last answer of a day wins; an answer after asOf is ignored',
      {
        asOf,
        days: days(),
        loads: loads(),
        selfReports: [report(0, 1, 5, 5), report(0, 4, 2, 2), report(-1, 1, 5, 5)],
      },
    ],
    [
      'illness wins over normal signals',
      { asOf, days: days(), loads: loads(), illness: 'above_neck' },
    ],
    [
      'systemic illness with raised resting HR',
      { asOf, days: days(bad(2, { restingHr: 62 })), loads: loads(), illness: 'systemic' },
    ],
    ['cardiac symptoms', { asOf, days: days(), loads: loads(), illness: 'cardiac' }],
    ['no data at all -> unknown', { asOf, days: [], loads: [] }],
    ['load alone is never "ready"', { asOf, days: [], loads: loads() }],
    [
      'a new user: 9 days of readings, 2 weeks of load -> still learning',
      { asOf, days: days().slice(0, 9), loads: loads(1, 14) },
    ],
    [
      "last night's sleep missing: judged on the week",
      { asOf, days: days([{ sleepHours: null }]), loads: loads() },
    ],
    [
      'no nights this week -> HRV and sleep have no data',
      { asOf, days: days(bad(7, { hrvMs: null, sleepHours: null })), loads: loads() },
    ],
    [
      'asOf as a datetime; load on asOf and later is not read',
      { asOf: now, days: days(), loads: [...loads(), { date: asOf, load: 900 }] },
    ],
  ];
  inputs.push(
    [
      'resting HR at the edge of the band (3 bpm above) -> ready',
      { asOf, days: days([{ restingHr: 53 }]), loads: loads() },
    ],
    [
      'one raised resting HR reading just over the edge -> ease, as v1',
      { asOf, days: days([{ restingHr: 54 }]), loads: loads() },
    ],
    [
      'raised resting HR and nothing else known -> ease',
      {
        asOf,
        days: days([{ restingHr: 60 }]).map(({ date, restingHr }) => ({ date, restingHr })),
        loads: [],
      },
    ],
    [
      'HRV low and a short night -> ease; the resting HR is normal',
      { asOf, days: days(bad(7, { hrvMs: 40, sleepHours: 5 })), loads: loads() },
    ],
  );
  const steady = { asOf, days: days(), loads: loads() };
  const form = (
    name: string,
    tsb: number,
    acwrFlag: 'ok' | 'high' | 'very_high',
  ): [string, ReadinessV2Input] => [name, { ...steady, form: { tsb, acwrFlag } }];
  inputs.push(
    form('deep fatigue and a high load ratio, resting HR normal -> ease, as v1', -30.1, 'high'),
    form('accumulated fatigue and a very high load ratio -> ease, as v1', -20.1, 'very_high'),
    form('form at -30 with a high load ratio -> v1 is moderate, ready', -30, 'high'),
    form('form at -20 with a very high load ratio -> v1 is moderate, ready', -20, 'very_high'),
    form('deep fatigue alone is not enough', -45, 'ok'),
    form('a very high load ratio alone is not enough', 5, 'very_high'),
    [
      'poor form and load ratio with low HRV -> ease; the HRV sentence follows',
      { ...steady, days: days(bad(7, { hrvMs: 44 })), form: { tsb: -35, acwrFlag: 'high' } },
    ],
    [
      'poor form and load ratio without a resting HR to judge -> as v1, not enough',
      { asOf, days: [], loads: loads(), form: { tsb: -35, acwrFlag: 'very_high' } },
    ],
  );
  /** The watch last synced `n` days ago. */
  const stopped = (n: number, last: Array<Partial<RecoveryDay>> = []) => days(last).slice(n);
  const fine = [report(0, 4, 2, 2)];
  inputs.push(
    [
      'no sync since yesterday -> no reading from today, never the all-clear',
      { ...steady, days: stopped(1) },
    ],
    [
      'no sync since yesterday, feeling fine -> still no reading from today',
      { ...steady, days: stopped(1), selfReports: fine },
    ],
    [
      "last night's sleep is in before today's resting HR -> ready",
      { ...steady, days: days([{ restingHr: null, hrvMs: null }]) },
    ],
    [
      'today holds a row without values -> no reading from today',
      { ...steady, days: days([{ restingHr: null, hrvMs: null, sleepHours: null }]) },
    ],
    [
      'no sync for 3 days, resting HR raised before -> ease as ever',
      { ...steady, days: stopped(3, bad(5, { restingHr: 62 })) },
    ],
    [
      'no sync since yesterday, HRV low before -> watch as ever',
      { ...steady, days: stopped(1, bad(7, { hrvMs: 40 })) },
    ],
    [
      'no wearable, feeling fine -> ready on the self-report and load',
      { ...steady, days: [], selfReports: fine },
    ],
    [
      'no sync for over a week, feeling fine -> as without a wearable',
      { ...steady, days: stopped(8), selfReports: fine },
    ],
  );
  for (const [name, input] of inputs) {
    run(cases, name, 'readinessV2', { ...input }, (i) => readinessV2(i as ReadinessV2Input));
  }

  const at = (name: string) =>
    readinessV2(inputs.find(([n]) => n.startsWith(name))?.[1] as ReadinessV2Input);
  const ease = at('HRV low and a short night');
  const raised = at('only resting HR raised');
  const watch = at('only HRV low');
  const T3 = 3.33;
  const suggestions: Array<[string, WorkoutSuggestion]> = [
    ['intervals', makeSession('interval', 50, T3, { date: asOf })],
    ['a short tempo keeps its 30 minutes', makeSession('tempo', 30, T3, { vdot: 50 })],
    ['long run', makeSession('long', 100, T3)],
    [
      'a 41 min long run: easy pace is quicker, so the time shrinks',
      makeSession('long', 41, T3, { vdot: 50 }),
    ],
    ['easy 60', makeSession('easy', 60, T3)],
    ['easy 30', makeSession('easy', 30, T3)],
    ['cross-training 60', makeSession('cross_training', 60, T3)],
    ['rest', makeSession('rest', 0, T3)],
  ];
  for (const [name, suggestion] of suggestions) {
    run(
      cases,
      `ease: ${name}`,
      'easeWorkout',
      { suggestion, readiness: ease, illness: 'none' },
      (i) => easeWorkout(i.suggestion, i.readiness, i.illness as 'none'),
    );
    run(
      cases,
      `raised resting HR: ${name}`,
      'easeWorkout',
      { suggestion, readiness: raised, illness: 'none' },
      (i) => easeWorkout(i.suggestion, i.readiness, i.illness as 'none'),
    );
  }
  run(
    cases,
    'watch: intervals stay',
    'easeWorkout',
    { suggestion: makeSession('interval', 50, T3), readiness: watch, illness: 'none' },
    (i) => easeWorkout(i.suggestion, i.readiness, i.illness as 'none'),
  );
  run(
    cases,
    'systemic illness: rest',
    'easeWorkout',
    { suggestion: makeSession('easy', 40, T3), readiness: ease, illness: 'systemic' },
    (i) => easeWorkout(i.suggestion, i.readiness, i.illness as 'systemic'),
  );

  return {
    file: 'readiness-v2.json',
    description: "Readiness v2: five signals against the runner's own bands, joined by rules.",
    functions: {
      readinessV2: 'packages/core/src/science/readiness-v2.ts',
      easeWorkout: 'packages/core/src/coach/readiness-workout.ts',
    },
    notes: [
      'Windows as restingHrTrend: recent asOf-6..asOf, baseline the 30 days before. HRV: mean of ln(RMSSD), band 1 population SD (floor 0.05), 14 baseline and 3 recent nights. Sleep: last night (dated asOf) or the 7-day mean, band max(1.5 SD, 45 min). Load: the 7 finished days before asOf against up to 6 earlier weeks (at least 4), band max(SD, 20%, 50).',
      'Self-report strain = (5 - energy) + (soreness - 1) + (stress - 1), 0-12. Alone it eases when energy is 1, soreness is 5 or the strain is 9 or more.',
      'Rules in order: illness, clear self-report, two or more strained, resting HR strained alone (ease), poor form with a high load ratio by the points of readiness v1 (ease; needs a judged resting HR), one other strained (watch), all normal but no resting HR, HRV or sleep dated asOf while one of them is judged (unknown), all normal with 2 judged and one of them not load (ready), else unknown. Comparisons use unrounded values; every string is part of the contract.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// load-series.json — total and running load, the single-run spike (revamp)
// ---------------------------------------------------------------------------

function loadSeriesFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const day0 = '2026-05-01';
  /** Runs on 4 days a week, a ride on Wednesdays, a walk on Sundays. */
  const rows = Array.from({ length: 60 }, (_, i) => ({ i, w: i % 7 }))
    .filter(({ w }) => w !== 5)
    .map(({ i, w }) => {
      const sportType = (w === 2 ? 'other' : w === 6 ? 'walk' : w === 4 ? 'trail_run' : 'run') as
        | 'other'
        | 'walk'
        | 'trail_run'
        | 'run';
      return {
        id: `a${i}`,
        date: addDays(day0, i),
        sportType,
        tss: 30 + ((i * 7) % 23) + (w === 2 ? 40 : 0),
        durationSec: 2400 + i * 10,
        distanceM: sportType === 'other' ? 0 : 7000 + i * 20,
        method: (w === 2 ? 'hrtss' : w === 6 ? 'duration' : 'rtss') as
          | 'hrtss'
          | 'duration'
          | 'rtss',
      };
    });
  const sameDay = [
    { ...(rows[0] as (typeof rows)[number]), id: 'ride', sportType: 'other' as const, tss: 55 },
    rows[0] as (typeof rows)[number],
  ];
  const series: Array<[string, typeof rows]> = [
    ['60 days of runs, rides and walks', rows],
    ['a ride and a run on one day', sameDay],
    ['rides only: no running load', rows.filter((r) => r.sportType === 'other')],
    ['nothing', []],
  ];
  for (const [name, r] of series) {
    run(cases, name, 'splitLoads', { rows: r }, (i) => splitLoads(i.rows));
    run(cases, name, 'loadOverview', { rows: r, asOf: '2026-06-28' }, (i) =>
      loadOverview(splitLoads(i.rows), i.asOf),
    );
  }
  run(
    cases,
    'runs only this week',
    'loadOverview',
    {
      rows: rows.filter((r) => r.sportType !== 'other' && r.sportType !== 'walk'),
      asOf: '2026-06-25',
    },
    (i) => loadOverview(splitLoads(i.rows), i.asOf),
  );

  const runs = [
    { date: '2026-06-01', distanceM: 12000 },
    { date: '2026-06-05', distanceM: 8000 },
    { date: '2026-06-10', distanceM: 16000 },
    { date: '2026-06-14', distanceM: 16000 },
    { date: '2026-06-20', distanceM: 6000 },
  ];
  const spikes: Array<[string, number, string]> = [
    ['at the limit is usual', 17600, '2026-06-22'],
    ['12% longer', 18000, '2026-06-22'],
    ['31% longer', 21000, '2026-06-22'],
    ['more than double', 33000, '2026-06-22'],
    ['shorter', 5000, '2026-06-22'],
    ['the long runs have left the window', 14000, '2026-07-05'],
    ['30 days before still counts', 16000, '2026-07-01'],
    ['31 days before does not', 16000, '2026-07-02'],
  ];
  for (const [name, distanceM, date] of spikes) {
    run(
      cases,
      name,
      'runSpike',
      { run: { date, distanceM }, history: runs, units: 'metric' },
      (i) => runSpike(i.run, i.history, i.units as Units),
    );
  }
  run(
    cases,
    'in miles; a datetime; short runs keep the 1 km floor',
    'runSpike',
    {
      run: { date: '2026-06-22T07:00:00Z', distanceM: 5300 },
      history: [3000, 4000, 4200].map((distanceM, i) => ({ date: `2026-06-1${i}`, distanceM })),
      units: 'imperial',
    },
    (i) => runSpike(i.run, i.history, i.units as Units),
  );
  const week = [
    ...runs,
    { date: '2026-06-22', distanceM: 18000 },
    { date: '2026-06-24', distanceM: 27000 },
  ];
  for (const [name, asOf] of [
    ['the biggest spike of the week', '2026-06-25'],
    ['none in the last 7 days', '2026-07-05'],
  ] as const) {
    run(cases, name, 'recentRunSpike', { runs: week, asOf, units: 'metric' }, (i) =>
      recentRunSpike(i.runs, i.asOf, i.units as Units),
    );
  }
  run(
    cases,
    'a check-in rests today: no advice for the next days',
    'recentRunSpike',
    { runs: week, asOf: '2026-06-25', units: 'metric', resting: true },
    (i) => recentRunSpike(i.runs, i.asOf, i.units as Units, 7, i.resting),
  );
  const few = [
    { date: '2026-06-03', distanceM: 5000 },
    { date: '2026-06-10', distanceM: 5000 },
    { date: '2026-06-22', distanceM: 18000 },
    { date: '2026-06-24', distanceM: 5000 },
  ];
  const checks: Array<[string, RunDistance[], string, boolean]> = [
    ['a spike comes first', week, '2026-06-25', false],
    ['a spike on a day of rest', week, '2026-06-25', true],
    ['every run as long as usual', runs, '2026-06-20', false],
    ['no run in the last 7 days', week, '2026-07-05', false],
    ['a long run after only two short ones is no all-clear', few, '2026-06-25', false],
    ['the first run ever', few, '2026-06-05', false],
    [
      'a run without a distance is not checked',
      [{ date: '2026-06-24', distanceM: 0 }],
      '2026-06-25',
      false,
    ],
  ];
  for (const [name, checked, asOf, resting] of checks) {
    run(cases, name, 'longestRunCheck', { runs: checked, asOf, units: 'metric', resting }, (i) =>
      longestRunCheck(i.runs, i.asOf, i.units as Units, 7, i.resting),
    );
  }

  return {
    file: 'load-series.json',
    description: 'Total and running load series, their overview, and the single-run spike check.',
    functions: {
      splitLoads: 'packages/core/src/science/load-series.ts',
      loadOverview: 'packages/core/src/science/load-series.ts',
      runSpike: 'packages/core/src/coach/run-spike.ts',
      recentRunSpike: 'packages/core/src/coach/run-spike.ts',
      longestRunCheck: 'packages/core/src/coach/run-spike.ts',
    },
    notes: [
      'splitLoads: total sums every row by date, running only run, trail_run and treadmill_run; a day keeps the strongest load method. loadOverview: fatigue and form are ATL and TSB of the total PMC, the running numbers are the PMC and ACWR of the running series, both through asOf.',
      'runSpike: compared with the longest of the runs dated run-30..run-1 (latest wins a tie); at least 3 runs. The limit is singleRunLimitM plus 1 m of slack; above 1.3x and 2x the longest are the higher steps.',
      'longestRunCheck: the biggest spike of the last 7 days, else the longest run with status no_data, which is no all-clear; null when every run was usual.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// metric-trends.json — the Progress charts' trend line and weekly load split (revamp)
// ---------------------------------------------------------------------------

function metricTrendsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const day0 = '2026-05-01';
  const series = (values: Array<number | null>) =>
    values.map((value, i) => ({ date: addDays(day0, i), value }));
  const trends: Array<[string, Array<number | null>]> = [
    ['a hard/easy saw-tooth', Array.from({ length: 28 }, (_, i) => ((i * 13) % 17) - 8.4)],
    [
      'gaps are skipped',
      [48, null, 49, null, null, 52, 50, null, null, null, null, null, null, 47],
    ],
    ['too few values', [6.5, null, null, 7.5]],
    ['no values', [null, null, null]],
    ['empty', []],
  ];
  for (const [name, values] of trends) {
    run(cases, name, 'metricTrend', { series: series(values) }, (i) => metricTrend(i.series));
  }
  const rows = Array.from({ length: 40 }, (_, i) => ({
    id: `a${i}`,
    date: addDays(day0, i),
    sportType: (i % 4 === 1 ? 'other' : i % 9 === 0 ? 'walk' : 'run') as 'other' | 'walk' | 'run',
    tss: 25.25 + ((i * 7) % 31),
    durationSec: 3000,
    distanceM: 8000,
    method: 'rtss' as const,
  }));
  const splits: Array<[string, typeof rows, string, number]> = [
    ['runs, rides and walks', rows, '2026-06-09', 12],
    ['only the newest weeks', rows, '2026-06-09', 2],
    ['no training in the newest weeks', rows, '2026-06-25', 4],
    ['no load yet', [], '2026-06-09', 12],
  ];
  for (const [name, r, asOf, weeks] of splits) {
    run(cases, name, 'weeklyLoadSplit', { rows: r, asOf, weeks }, (i) =>
      weeklyLoadSplit(splitLoads(i.rows), i.asOf, i.weeks),
    );
  }
  return {
    file: 'metric-trends.json',
    description: 'The 7-day trend line of a daily metric and the weekly running/other load split.',
    functions: {
      metricTrend: 'packages/core/src/metrics/trends.ts',
      weeklyLoadSplit: 'packages/core/src/metrics/trends.ts',
    },
    notes: [
      'metricTrend: trailing 7-day mean of the values present, 2 dp; null with fewer than 3 values in the window.',
      'weeklyLoadSplit: 7-day windows ending on asOf, oldest first, none that ends before the first load; input is splitLoads(rows).',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// best-efforts.json — personal records (RACE-013)
// ---------------------------------------------------------------------------

function bestEffortsFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const pick = (s: ActivityStreams) => ({ time: s.time, distance: s.distance });
  const meters = PR_DISTANCES.map((p) => p.meters);
  const streams = {
    noisy: pick(
      synthStreams({
        seed: 13,
        samples: 700,
        dtSec: 2,
        speedMps: 3.6,
        speedNoise: 0.4,
        streams: ['time', 'distance'],
      }),
    ),
    withGap: pick(
      synthStreams({
        seed: 14,
        samples: 500,
        speedMps: 3.2,
        speedNoise: 0.2,
        gap: { atIndex: 250, jumpSec: 45 },
        streams: ['time', 'distance'],
      }),
    ),
    withStop: pick(
      synthStreams({
        seed: 15,
        samples: 600,
        speedMps: 3.4,
        stop: { from: 200, to: 260 },
        streams: ['time', 'distance'],
      }),
    ),
  };
  for (const [name, s] of Object.entries(streams)) {
    run(
      cases,
      `${name}: every PR distance`,
      'bestEfforts',
      { streams: s, distances: meters },
      (i) => bestEfforts(i.streams, i.distances),
    );
  }
  run(
    cases,
    'surge mid-run, interpolated edges',
    'bestEfforts',
    {
      streams: {
        time: [0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100],
        distance: [0, 30, 60, 100, 145, 190, 235, 265, 295, 325, 355],
      },
      distances: [100, 150, 200],
    },
    (i) => bestEfforts(i.streams, i.distances),
  );
  run(
    cases,
    'GPS glitch (backwards distance), repeated and NaN timestamps, invalid targets',
    'bestEfforts',
    {
      streams: { time: [0, 10, 20, 20, 30, 40, 50], distance: [0, 40, 30, 999, 120, 160, 200] },
      distances: [100, 0, -5, 500],
    },
    (i) => bestEfforts(i.streams, i.distances),
  );
  run(
    cases,
    'too short / missing streams',
    'bestEfforts',
    { streams: { time: [0], distance: [0] }, distances: [400] },
    (i) => bestEfforts(i.streams, i.distances),
  );

  const act = (o: Partial<Activity>): Activity =>
    Activity.parse({
      id: 'be-1',
      source: 'strava',
      sportType: 'run',
      name: 'Morning Run',
      startDate: '2026-07-01T05:00:00Z',
      startDateLocal: '2026-07-01T07:00:00',
      distance: 2240,
      movingTime: 700,
      elapsedTime: 700,
      streams: streams.noisy,
      ...o,
    });
  run(cases, 'streamed outdoor run', 'activitySegmentEfforts', { activity: act({}) }, (i) =>
    activitySegmentEfforts(i.activity),
  );
  run(
    cases,
    'treadmill run: no efforts',
    'activitySegmentEfforts',
    { activity: act({ sportType: 'treadmill_run' }) },
    (i) => activitySegmentEfforts(i.activity),
  );
  run(
    cases,
    'no streams: no efforts',
    'activitySegmentEfforts',
    { activity: act({ streams: undefined }) },
    (i) => activitySegmentEfforts(i.activity),
  );

  const race = (o: Record<string, unknown>) => ({
    activityId: 'r',
    name: 'Race',
    date: '2026-06-13',
    startDate: '2026-06-13T08:00:00Z',
    distance: 5000,
    movingTime: 1230,
    elapsedTime: 1235,
    isRace: true,
    sportType: 'run',
    vdot: 48.4,
    ...o,
  });
  run(
    cases,
    'race results: ±2% match, rejected, untrusted, off-distance, elapsed fallback',
    'raceEfforts',
    {
      races: [
        race({ activityId: 'parkrun' }),
        race({
          activityId: 'gps-short-half',
          distance: 20800,
          movingTime: 5760,
          elapsedTime: 5765,
        }),
        race({ activityId: 'rejected', isRace: false }),
        race({ activityId: 'treadmill', vdot: 0 }),
        race({ activityId: 'seven-k', distance: 7000 }),
        race({ activityId: 'no-elapsed', distance: 10050, movingTime: 2600, elapsedTime: 0 }),
      ],
    },
    (i) => raceEfforts(i.races as Parameters<typeof raceEfforts>[0]),
  );

  const e = (o: Record<string, unknown>) => ({
    distance: '5k',
    meters: 5000,
    timeSec: 1300,
    method: 'segment',
    activityId: 'a',
    activityName: 'Run',
    date: '2026-06-01',
    startDate: '2026-06-01T07:00:00Z',
    ...o,
  });
  const efforts = [
    e({ activityId: 'c', timeSec: 1250, date: '2026-06-20', startDate: '2026-06-20T07:00:00Z' }),
    e({ activityId: 'a' }),
    e({ activityId: 'tie', date: '2026-06-10', startDate: '2026-06-10T07:00:00Z' }),
    e({
      activityId: 'slower',
      timeSec: 1280,
      date: '2026-06-25',
      startDate: '2026-06-25T07:00:00Z',
    }),
    e({
      activityId: 'race',
      method: 'race',
      timeSec: 1240,
      date: '2026-07-04',
      startDate: '2026-07-04T08:00:00Z',
    }),
    e({
      activityId: 'race',
      timeSec: 1236.5,
      date: '2026-07-04',
      startDate: '2026-07-04T08:00:00Z',
    }),
    e({
      activityId: 'future',
      timeSec: 1100,
      date: '2026-08-01',
      startDate: '2026-08-01T07:00:00Z',
    }),
    e({
      distance: '1k',
      meters: 1000,
      activityId: 'k',
      timeSec: 230.25,
      date: '2026-07-07',
      startDate: '2026-07-07T07:00:00Z',
    }),
  ];
  run(
    cases,
    'progression, tie, slower, same-activity, future, new window',
    'buildPersonalRecords',
    { efforts, asOf: now },
    (i) => buildPersonalRecords(i.efforts as Parameters<typeof buildPersonalRecords>[0], i.asOf),
  );
  run(
    cases,
    'custom 30-day new window',
    'buildPersonalRecords',
    { efforts, asOf: now, newWindowDays: 30 },
    (i) =>
      buildPersonalRecords(
        i.efforts as Parameters<typeof buildPersonalRecords>[0],
        i.asOf,
        i.newWindowDays,
      ),
  );
  run(cases, 'no efforts', 'buildPersonalRecords', { efforts: [], asOf: now }, (i) =>
    buildPersonalRecords([], i.asOf),
  );
  const before = buildPersonalRecords(
    efforts.slice(0, 4) as Parameters<typeof buildPersonalRecords>[0],
    now,
  );
  const after = buildPersonalRecords(efforts as Parameters<typeof buildPersonalRecords>[0], now);
  run(cases, 'new PRs between two tables', 'newPersonalRecords', { before, after }, (i) =>
    newPersonalRecords(i.before, i.after),
  );

  return {
    file: 'best-efforts.json',
    description:
      'Personal records (RACE-013): fastest contiguous segments from streams, whole-race efforts and the PR ledger fold.',
    functions: {
      bestEfforts: 'packages/core/src/science/best-efforts.ts',
      activitySegmentEfforts: 'packages/core/src/science/best-efforts.ts',
      raceEfforts: 'packages/core/src/science/best-efforts.ts',
      buildPersonalRecords: 'packages/core/src/science/best-efforts.ts',
      newPersonalRecords: 'packages/core/src/science/best-efforts.ts',
    },
    notes: [
      'bestEfforts: samples with a non-finite or non-advancing time are dropped; distance is clamped to its running max. Time-vs-distance is linear between samples; the optimum has an edge on a sample, so sweep segments ending at each sample, then starting at each sample (two-pointer). timeSec and startOffsetSec are rounded to 2 dp; targets <= 0, NaN or longer than the activity are omitted.',
      'PR distances (m): 400, 1000, 1609.344, 5000, 10000, 21097.5, 42195. activitySegmentEfforts: runs only; treadmill_run, trainer and manual give none; date = toDateKey(startDateLocal ?? startDate).',
      'raceEfforts: isRace (after overrides) and vdot > 0 and not treadmill_run; first PR distance within ±2%; timeSec = elapsedTime if > 0 else movingTime.',
      'buildPersonalRecords: per distance, drop efforts dated after asOf; sort by startDate, timeSec, activityId, method; an effort becomes the PR only if strictly faster; if the current PR has the same activityId it is replaced in place. isNew = 0 <= daysBetween(best.date, asOf) < newWindowDays (default 7). improvementSec (2 dp) = previous - best.',
      'newPersonalRecords: distances in `after` with no record in `before` or a strictly lower best time.',
      'The Kotlin port (RACE-016) is android/core/science/.../race/BestEfforts.kt.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// heat.json (RACE-022)
// ---------------------------------------------------------------------------

function heatFile(): GoldenFile {
  const cases: GoldenCase[] = [];

  // [name, tempC, dewPointC]: cool, every band, the 180 edge and beyond.
  const conditions: Array<[string, number, number]> = [
    ['freezing and dry -> 0%', -5, -15],
    ['cool: 10/5 C (91 F) -> 0%', 10, 5],
    ['10/10 C (100 F sum) -> 0%', 10, 10],
    ['mild: 15/10 C (109 F)', 15, 10],
    ['18/12 C (118.0 F)', 18, 12],
    ['20/15 C (127 F)', 20, 15],
    ['24/16 C (136.0 F)', 24, 16],
    ['25/20 C (145 F)', 25, 20],
    ['warm: 30/20 C (154 F)', 30, 20],
    ['28/24 C (157.6 F)', 28, 24],
    ['humid: 30/25 C (163 F)', 30, 25],
    ['32/26 C (168.4 F)', 32, 26],
    ['33/28 C (173.8 F)', 33, 28],
    ['top band: 35/29 C (179.2 F)', 35, 29],
    ['decimal inputs: 34.4/27.8 C', 34.4, 27.8],
    ['saturated: 31/31 C (175.6 F)', 31, 31],
    ['just over 180 F: 36/30 C (182.8 F) -> not recommended', 36, 30],
    ['extreme: 40/30 C (190 F) -> not recommended', 40, 30],
  ];
  for (const [name, tempC, dewPointC] of conditions) {
    run(cases, name, 'heatAdjustmentPct', { tempC, dewPointC }, (i) =>
      heatAdjustmentPct(i.tempC, i.dewPointC),
    );
  }

  const paces: Array<[string, number, number, number]> = [
    ['easy pace, cool -> unchanged', 400, 10, 5],
    ['easy pace, warm 5.1%', 400, 30, 20],
    ['threshold pace, humid', 270, 30, 25],
    ['rounding to whole seconds', 333, 24, 16],
    ['too hot -> no pace', 300, 40, 30],
  ];
  for (const [name, paceSecPerKm, tempC, dewPointC] of paces) {
    run(cases, name, 'heatAdjustPace', { paceSecPerKm, tempC, dewPointC }, (i) =>
      heatAdjustPace(i.paceSecPerKm, i.tempC, i.dewPointC),
    );
  }

  const T3 = 3.33;
  const heats = {
    cool: heatAdjustmentPct(10, 5),
    warm: heatAdjustmentPct(30, 20),
    hot: heatAdjustmentPct(40, 30),
  };
  const types: WorkoutType[] = [
    'easy',
    'recovery',
    'long',
    'tempo',
    'threshold',
    'interval',
    'repetition',
    'race',
    'rest',
    'cross_training',
  ];
  for (const type of types) {
    for (const [label, heat] of Object.entries(heats)) {
      const suggestion = makeSession(type, type === 'rest' ? 0 : 50, T3);
      run(
        cases,
        `${type} in ${label} conditions`,
        'applyHeatToWorkout',
        { suggestion, heat },
        (i) => applyHeatToWorkout(i.suggestion, i.heat),
      );
    }
  }

  for (const type of ['interval', 'long', 'easy', 'rest'] as const) {
    for (const [label, heat] of [
      ['too hot', heats.hot],
      ['warm', heats.warm],
    ] as const) {
      run(
        cases,
        `${type} (unadjusted) when ${label}`,
        'validateNextWorkoutHeat',
        { suggestion: makeSession(type, type === 'rest' ? 0 : 50, T3), heat },
        (i) => validateNextWorkoutHeat(i.suggestion, i.heat),
      );
    }
  }

  for (const [name, heat] of [
    ['too hot -> heat warning', heats.hot],
    ['warm -> no flag', heats.warm],
  ] as const) {
    run(cases, name, 'detectRedFlags', { input: { heat } }, (i) => detectRedFlags(i.input));
  }

  return {
    file: 'heat.json',
    description:
      'Heat-adjusted target paces from temperature + dew point, the too-hot next-workout swap and the heat red flag (RACE-022).',
    functions: {
      heatAdjustmentPct: 'packages/core/src/science/heat.ts',
      heatAdjustPace: 'packages/core/src/science/heat.ts',
      applyHeatToWorkout: 'packages/core/src/coach/planner.ts',
      validateNextWorkoutHeat: 'packages/core/src/coach/guardrail.ts',
      detectRedFlags: 'packages/core/src/coach/safety.ts (input.heat)',
    },
    notes: [
      'heatAdjustmentPct: sumF = toFixed(1) of (tempC * 9/5 + 32) + (dewPointC * 9/5 + 32). sumF > 180 -> { pct: null, notRecommended: true }. Else pct = toFixed(1) of the linear interpolation through the band edges (sumF, pct): (100,0) (110,0.5) (120,1) (130,2) (140,3) (150,4.5) (160,6) (170,8) (180,10); sumF <= 100 -> 0. The ROUNDED sumF is what is interpolated. Output echoes tempC and dewPointC.',
      'Invalid inputs throw (not in the goldens): tempC outside -50..60, dewPointC < -60 or non-finite, dewPointC > tempC.',
      'heatAdjustPace: paceSecPerKm = round(pace * (1 + pct / 100)), or null when notRecommended; plus every heatAdjustmentPct field.',
      'applyHeatToWorkout: rest and cross_training gain only `heat`. notRecommended: tempo/threshold/interval/repetition/race/long become makeSession(easy, 30, thresholdFromSession(s)) with the heat rationale; then targetPaceSecPerKm and targetDistanceM are removed, the description gets the run-by-effort sentence appended, and heat.basePaceSecPerKm is the removed pace. Otherwise pace = round(base * (1 + pct/100)), targetDistanceM = round(targetDurationSec * 1000 / pace), heat.basePaceSecPerKm = base (applies at 0% too).',
      'validateNextWorkoutHeat: only when notRecommended: a quality type or long -> rule heat-not-recommended-no-hard; any targetPaceSecPerKm -> rule heat-not-recommended-no-pace (in that order); else [].',
    ],
    cases,
  };
}

/**
 * #1172: race predictions with time trials among the evidence. Apart from
 * predictions.json, which iOS replays through a facade without time trials.
 */
function predictionsTimeTrialsFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = now.slice(0, 10);
  const race = (activityId: string, back: number, distance: number, movingTime: number) => ({
    activityId,
    date: addDays(asOf, -back),
    name: 'Race',
    distance,
    movingTime,
    vdot: r1(vdotFromEffort(distance, movingTime)),
    isRace: true,
  });
  const trial = (id: string, back: number, distanceM: number, timeSec: number) => ({
    id,
    date: addDays(asOf, -back),
    distanceM,
    timeSec,
  });
  const fiveK = race('5k', 26, 5000, 1200);
  const half = race('half', 40, 21_097.5, 5760);
  const loads = Array.from({ length: 56 }, (_, i) => ({
    date: addDays(asOf, -i),
    tss: 50,
    durationSec: 6.5 * 320,
    distanceM: 6500,
    method: 'rtss' as const,
    activityIds: [],
  }));
  const contexts: Array<[string, Omit<PredictionContext, 'profile' | 'asOfDate'>]> = [
    ['no race: the time trial, before the anchor', { timeTrials: [trial('a', 4, 5000, 1200)] }],
    [
      'newer and faster than the race: the time trial',
      { raceResults: [fiveK], timeTrials: [trial('a', 4, 5000, 1180)] },
    ],
    [
      'newer but slower: the race',
      { raceResults: [fiveK], timeTrials: [trial('a', 4, 5000, 1230)] },
    ],
    [
      'faster but older: the race',
      { raceResults: [fiveK], timeTrials: [trial('a', 38, 5000, 1100)] },
    ],
    [
      'same day as the race and faster: the time trial',
      { raceResults: [fiveK], timeTrials: [trial('a', 26, 5000, 1180)] },
    ],
    [
      'the newest of several, the faster one on a tie, a time in tenths',
      {
        timeTrials: [
          trial('old', 60, 5000, 1100),
          trial('b', 5, 5000, 1210),
          trial('a', 5, 3000, 690.4),
        ],
      },
    ],
    [
      'too old, in the future, too short, too long or implausible: the anchor',
      {
        timeTrials: [
          trial('old', 121, 5000, 1200),
          trial('future', -1, 5000, 1200),
          trial('short', 5, 1000, 200),
          trial('long', 5, 50_000, 18_000),
          trial('fast', 5, 5000, 600),
          trial('zero', 5, 5000, 0),
        ],
      },
    ],
    [
      'a time trial, a half and 8 weeks of volume: Vickers 2 pairs them',
      { raceResults: [half], timeTrials: [trial('a', 4, 5000, 1150)], dailyLoads: loads },
    ],
  ];
  for (const [name, over] of contexts) {
    const ctx: PredictionContext = { profile: PROFILES.vdotOnly, asOfDate: now, ...over };
    run(cases, name, 'predictRaces', { ctx }, (i) => predictRaces(i.ctx));
  }
  return {
    file: 'predictions-time-trials.json',
    description:
      'Race predictions with logged time trials among the evidence (#1153, #1172): predictRaces with ctx.timeTrials.',
    functions: { predictRaces: 'packages/core/src/science/predictions.ts' },
    notes: [
      'The newest time trial in the race window and limits (the faster on a tie, then the lower id) is the source when there is no usable race, or when it is faster than the race and not older. Source factor 0.9.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// predictions.json (RACE-014)
// ---------------------------------------------------------------------------

function predictionsFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = now.slice(0, 10);

  for (const [name, t1, d1, d2] of [
    ['20:00 5k -> 10k', 1200, 5000, 10_000],
    ['20:00 5k -> half', 1200, 5000, 21_097.5],
    ['20:00 5k -> marathon', 1200, 5000, 42_195],
    ['40:00 10k -> marathon', 2400, 10_000, 42_195],
    ['1:36:00 half -> 5k (scaling down)', 5760, 21_097.5, 5000],
    ['same distance -> same time', 1200, 5000, 5000],
    ['zero time -> 0', 0, 5000, 10_000],
  ] as const) {
    run(cases, name, 'riegelTimeSec', { t1Sec: t1, d1M: d1, d2M: d2 }, (i) =>
      riegelTimeSec(i.t1Sec, i.d1M, i.d2M),
    );
  }

  const race = (
    over: Partial<PredictionRace> & { distance: number; movingTime: number },
  ): PredictionRace => ({
    activityId: 'r1',
    date: '2026-06-28',
    name: 'Race',
    isRace: true,
    vdot: r1(vdotFromEffort(over.distance, over.movingTime)),
    ...over,
  });
  const fiveK = race({ activityId: '5k', date: '2026-06-13', distance: 5000, movingTime: 1200 });
  const half = race({ activityId: 'half', distance: 21_097.5, movingTime: 5760 });
  const demoRaces = resolveRaceResults(
    detectRaceResults(HISTORY, { profile: PROFILES.demo }, now),
    [],
  );

  const ctxCases: Array<[string, AthleteProfile, PredictionRace[]]> = [
    ['demo history: most recent race (half) is the source', PROFILES.demo, demoRaces],
    ['most recent race wins over a faster older one', PROFILES.empty, [fiveK, half]],
    ['user-confirmed race: full source factor', PROFILES.empty, [{ ...half, decidedBy: 'user' }]],
    [
      'same-day tie -> higher VDOT',
      PROFILES.empty,
      [
        race({ activityId: 'a', date: '2026-07-04', distance: 5000, movingTime: 1300 }),
        race({ activityId: 'b', date: '2026-07-04', distance: 5000, movingTime: 1250 }),
      ],
    ],
    [
      'race at the 120-day window edge: age factor 0.5',
      PROFILES.empty,
      [{ ...half, date: addDays(asOf, -120) }],
    ],
    [
      'race 75 days old: age factor decays linearly',
      PROFILES.empty,
      [{ ...half, date: addDays(asOf, -75) }],
    ],
    [
      'rejected / untrusted / too short / ultra / old / future races skipped -> anchor',
      PROFILES.vdotOnly,
      [
        { ...half, activityId: 'rejected', isRace: false },
        { ...half, activityId: 'treadmill', vdot: 0 },
        race({ activityId: 'short', date: '2026-07-05', distance: 1200, movingTime: 240 }),
        race({ activityId: 'ultra', date: '2026-07-05', distance: 50_000, movingTime: 18_000 }),
        { ...half, activityId: 'old', date: addDays(asOf, -121) },
        { ...half, activityId: 'future', date: addDays(asOf, 1) },
      ],
    ],
    ['VDOT anchor, dated', profile({ id: 'dated', vdot: 50, anchorsUpdatedAt: '2026-06-01' }), []],
    ['VDOT anchor, undated: age factor 0.5', PROFILES.vdotOnly, []],
    ['threshold-speed-only anchor', PROFILES.female, []],
    ['no race, no anchor -> reason', PROFILES.empty, []],
    ['implausible anchor VDOT -> reason', profile({ id: 'implausible', vdot: 95 }), []],
  ];
  for (const [name, prof, raceResults] of ctxCases) {
    run(cases, name, 'predictRaces', { ctx: { profile: prof, raceResults, asOfDate: now } }, (i) =>
      predictRaces(i.ctx),
    );
  }
  // PLAN-005: two races (individual exponent, Vickers 2) plus 8 weeks of
  // 6.5 km/day at 5:20/km (45.5 km/week: Vickers 1, Tanda).
  const volumeLoads = Array.from({ length: 56 }, (_, i) => ({
    date: addDays(asOf, -i),
    tss: 50,
    durationSec: 6.5 * 320,
    distanceM: 6500,
    method: 'rtss' as const,
    activityIds: [],
  }));
  const tenK = race({ activityId: '10k', date: '2026-06-14', distance: 10_000, movingTime: 2700 });
  run(
    cases,
    'PLAN-005: half + 10k + 8 weeks of volume -> marathon range',
    'predictRaces',
    {
      ctx: {
        profile: PROFILES.empty,
        raceResults: [half, tenK],
        dailyLoads: volumeLoads,
        asOfDate: now,
      },
    },
    (i) => predictRaces(i.ctx),
  );

  const fromHalf = predictRaces({ profile: PROFILES.empty, raceResults: [half], asOfDate: now });
  const none = predictRaces({ profile: PROFILES.empty, raceResults: [], asOfDate: now });
  const g = (over: Record<string, unknown>) => RaceGoal.parse({ distance: '10k', ...over });
  const goalCases: Array<[string, RaceGoal | null, RacePredictions]> = [
    [
      '10k 45:00 -> realistic (already predicted)',
      g({ goalTimeSec: 2700, date: '2026-09-06' }),
      fromHalf,
    ],
    ['10k 43:00 -> realistic (within 2%)', g({ goalTimeSec: 2580 }), fromHalf],
    ['10k 42:00 -> stretch', g({ goalTimeSec: 2520, date: '2026-09-06' }), fromHalf],
    ['10k 40:00 -> unrealistic', g({ goalTimeSec: 2400 }), fromHalf],
    ['marathon 3:15:00 -> stretch', g({ distance: 'marathon', goalTimeSec: 11_700 }), fromHalf],
    ['custom 15k', g({ distance: 'custom', customDistanceM: 15_000, goalTimeSec: 4200 }), fromHalf],
    [
      'custom 100k -> outside the range',
      g({ distance: 'custom', customDistanceM: 100_000, goalTimeSec: 36_000 }),
      fromHalf,
    ],
    ['no goal time -> reason', g({}), fromHalf],
    ['no goal -> reason', null, fromHalf],
    ['no predictions -> their reason', g({ goalTimeSec: 2400 }), none],
  ];
  for (const [name, goal, predictions] of goalCases) {
    run(cases, name, 'assessGoal', { goal, predictions }, (i) => assessGoal(i.goal, i.predictions));
  }

  for (const distance of ['5k', '10k', 'half', 'marathon'] as const) {
    run(cases, `goal distance ${distance}`, 'goalDistanceM', { goal: { distance } }, (i) =>
      goalDistanceM(i.goal),
    );
  }

  return {
    file: 'predictions.json',
    description:
      'Race predictions (RACE-014): Daniels VDOT and Riegel times per distance, confidence, and goal feasibility.',
    functions: {
      riegelTimeSec: 'packages/core/src/science/predictions.ts',
      predictRaces: 'packages/core/src/science/predictions.ts',
      assessGoal: 'packages/core/src/science/predictions.ts',
      goalDistanceM: 'packages/core/src/science/predictions.ts',
    },
    notes: [
      'Riegel: T2 = T1 * (D2/D1)^k, k = 1.06 by default (0 for non-positive inputs).',
      'PLAN-005 range: estimators[] per distance and range = fusePredictions (marathon.json) of the fused ones. Up to the half: vdot and riegel (individual exponent when >= 2 recent races at distinct distances, else 1.06), each sd 0.03 when 0.5 <= d/source <= 2 else 0.06, + 0.005 per 30.44 days of source age. Marathon: vdot is the optimistic bound (not fused); riegel uses the individual exponent else 1.08; with dailyLoads covering the last 56 days: vickers1 (sd 0.065 + age), vickers2 with the most recent other recent race >= 1.5x apart (sd 0.065 + age of the older), tanda (sd 0.03, when not suppressed). +0.02 sigma for the marathon when there is no race >= 40 km, no volume, or < 40 km/week.',
      'Source: the most recent race (isRace, vdot > 0, movingTime > 0, 1500 <= distance <= 44305 m, asOf-120d <= date <= asOf, VDOT recomputed from distance and round(movingTime) within [25, 90]); same date -> higher VDOT, then lower activityId. Else the anchor VDOT (profile.vdot, else vo2(thresholdSpeed*60)/0.88) when within [25, 90]: effort = 10 km in round(predictRaceTimeSec(anchor, 10000)), and the working VDOT is recomputed from that effort. Else source null, predictions [], reason.',
      'Per distance (5k 5000, 10k 10000, half 21097.5, marathon 42195): vdotTimeSec = round(predictRaceTimeSec(vdot, d)); riegelTimeSec = round(riegel(source.timeSec, source.distanceM, d)); spreadSec = riegel - vdot.',
      'confidence = toFixed(2) of age * gap * source. age: 1 when ageDays <= 28, 0.5 when >= 120 or unknown, else 1 - 0.5 * (ageDays - 28) / 92. gap: 1 / (1 + 0.2 * |log2(d / source.distanceM)|). source: user-confirmed race 1, scorer race 0.9, anchor 0.75. Level high >= 0.75, medium >= 0.5, else low.',
      'assessGoal (PLAN-005): predicted = the fused range median at the goal distance (log-time interpolated in log-distance between standard rows for custom distances); current = vdotFromEffort(goalDistance, predicted); required = vdotFromEffort(goalDistance, goalTimeSec); improvement = required / current - 1; realistic <= 0.02 < stretch <= 0.06 < unrealistic. gapSec = round(predicted) - goalTimeSec. requiredVdot/currentVdot toFixed(1), improvementPct toFixed(3). Reason strings are part of the contract.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// marathon.json (PLAN-005)
// ---------------------------------------------------------------------------

function marathonFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const HALF_M = 21_097.5;
  for (const [name, t, miles] of [
    ['half 1:45:00 @ 30 mi/wk -> 3:54:10', 6300, 30],
    ['half 1:45:00 @ 50 mi/wk -> 3:44:34', 6300, 50],
    ['half 1:30:00 @ 40 mi/wk -> 3:20:24', 5400, 40],
    ['half 2:00:00 @ 20 mi/wk -> 4:29:41', 7200, 20],
    ['half 1:15:00 @ 70 mi/wk -> 2:42:47', 4500, 70],
  ] as const) {
    run(cases, `Vickers model 1: ${name}`, 'vickersModel1', { d: HALF_M, t, miles }, (i) =>
      vickersModel1(i.d, i.t, i.miles),
    );
  }
  run(
    cases,
    'Vickers model 2: 10k 45:00 + half 1:40:00 @ 40 mi/wk -> 3:40:24',
    'vickersModel2',
    { a: { distanceM: 10_000, timeSec: 2700 }, b: { distanceM: HALF_M, timeSec: 6000 }, miles: 40 },
    (i) => vickersModel2(i.a, i.b, i.miles),
  );
  for (const [name, k, p] of [
    ['K 50, P 330 -> 3:35:12', 50, 330],
    ['K 70, P 300 -> 3:16:00', 70, 300],
    ['K 100, P 270 -> 2:54:25', 100, 270],
    ['K 29.9 -> suppressed', 29.9, 330],
    ['result slower than 3:40 -> suppressed', 40, 400],
    ['result faster than 2:45 -> suppressed', 140, 220],
  ] as const) {
    run(cases, `Tanda: ${name}`, 'tandaMarathon', { k, p }, (i) => tandaMarathon(i.k, i.p));
  }
  const exponentCases: Array<[string, MaximalEffort[], string | undefined]> = [
    [
      '10k 45:00 + half 1:40:00',
      [
        { distanceM: 10_000, timeSec: 2700 },
        { distanceM: HALF_M, timeSec: 6000 },
      ],
      undefined,
    ],
    [
      'raw below 1.02 -> clamped',
      [
        { distanceM: 5000, timeSec: 1200 },
        { distanceM: 10_000, timeSec: 2300 },
      ],
      undefined,
    ],
    [
      'three races, least squares',
      [
        { distanceM: 5000, timeSec: 1200 },
        { distanceM: 10_000, timeSec: 2570 },
        { distanceM: HALF_M, timeSec: 5700 },
      ],
      undefined,
    ],
    [
      'one race outside 6 months -> null',
      [
        { distanceM: 5000, timeSec: 1200, date: '2026-07-01' },
        { distanceM: 10_000, timeSec: 2500, date: '2025-12-01' },
      ],
      '2026-07-09',
    ],
    ['single distance -> null', [{ distanceM: 5000, timeSec: 1200 }], undefined],
  ];
  for (const [name, efforts, asOf] of exponentCases) {
    run(
      cases,
      `individual exponent: ${name}`,
      'individualRiegelExponent',
      { efforts, asOf: asOf ?? null },
      (i) => individualRiegelExponent(i.efforts, i.asOf ?? undefined),
    );
  }
  const fusionCases: Array<[string, FusionInput[], number]> = [
    ['one estimator, floored', [{ timeSec: 10_000, relSd: 0.01 }], 0],
    [
      'two equal SDs, correlation 0.5',
      [
        { timeSec: 10_000, relSd: 0.04 },
        { timeSec: 12_100, relSd: 0.04 },
      ],
      0,
    ],
    [
      'marathon mix + inexperience',
      [
        { timeSec: 12_145, relSd: 0.0318 },
        { timeSec: 13_154, relSd: 0.0668 },
        { timeSec: 12_900, relSd: 0.0693 },
        { timeSec: 12_970, relSd: 0.03 },
      ],
      0.02,
    ],
    ['no input -> null', [], 0],
  ];
  for (const [name, inputs, extraSd] of fusionCases) {
    run(cases, `fusion: ${name}`, 'fusePredictions', { inputs, extraSd }, (i) =>
      fusePredictions(i.inputs, { extraSd: i.extraSd }),
    );
  }
  for (const [name, vdot, weeklyKm, vickersMarathonSec] of [
    ['48 km/wk: Vickers pace wins', 44.6, 48, 14_050],
    ['90 km/wk: Daniels M', 44.6, 90, 14_050],
  ] as const) {
    run(
      cases,
      `M pace: ${name}`,
      'marathonTrainingPaceSecPerKm',
      { vdot, weeklyKm, vickersMarathonSec },
      (i) => marathonTrainingPaceSecPerKm(i.vdot, i),
    );
  }
  return {
    file: 'marathon.json',
    description:
      'Marathon realism (PLAN-005): individual Riegel exponent, Vickers-Vertosick models 1/2, Tanda, log-time fusion and the volume-aware M pace.',
    functions: {
      individualRiegelExponent: 'packages/core/src/science/marathon.ts',
      vickersModel1: 'packages/core/src/science/marathon.ts',
      vickersModel2: 'packages/core/src/science/marathon.ts',
      tandaMarathon: 'packages/core/src/science/marathon.ts',
      fusePredictions: 'packages/core/src/science/marathon.ts',
      marathonTrainingPaceSecPerKm: 'packages/core/src/science/marathon.ts',
    },
    notes: [
      'Individual exponent: efforts within 183 days of asOf (all when no asOf); null with < 2 distinct round(distance). k = least-squares slope of ln t on ln d, clamped [1.02, 1.20]; exponent = (n k + 2 * 1.08) / (n + 2).',
      'Vickers 1: vR = 42195 / (t (42195/d)^1.07); v = 0.16018617 + 0.83076202 vR + 0.06423826 miles/10; T = 42195 / v. Vickers 2: k from the two races (r2 longer); kM = 1.4510756 - 0.23797948 k - 0.01410023 miles/10; T = t2 (42195/d2)^kM.',
      'Tanda: Pm = 17.1 + 140 exp(-0.0053 K) + 0.55 P s/km; T = 42.195 Pm; null unless 30 <= K <= 150 and 9900 <= T <= 13200.',
      'Fusion: w = 1/sd^2; mu = sum(w ln t)/sum(w); sigma = max(0.025, sqrt(sum_ij w_i w_j rho_ij sd_i sd_j)/sum(w)) + extraSd, rho = 0.5 off-diagonal; median/low/high = round(exp(mu), exp(mu -/+ 1.28 sigma)); sigma toFixed(4).',
      'M pace: Daniels M (danielsPaces) unless weeklyKm < 80 and a Vickers time is given, then max(Daniels M, vickers / 42.195).',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// pacing.json (RACE-015)
// ---------------------------------------------------------------------------

function pacingFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const hilly: ElevationPoint[] = [
    { distanceM: 0, elevationM: 10 },
    { distanceM: 2000, elevationM: 10 },
    { distanceM: 3000, elevationM: 40 },
    { distanceM: 5000, elevationM: 40 },
    { distanceM: 6000, elevationM: 10 },
    { distanceM: 10_000, elevationM: 10 },
  ];
  // A rolling half: elevations every 250 m from a seeded PRNG plus a slow wave.
  const rand = mulberry32(1515);
  const rolling: ElevationPoint[] = [];
  let ele = 50;
  for (let d = 0; d <= 21_250; d += 250) {
    ele += (rand() - 0.5) * 8 + 3 * Math.sin(d / 1500);
    rolling.push({ distanceM: d, elevationM: Number(ele.toFixed(2)) });
  }

  const plans: Array<[string, Parameters<typeof pacingPlan>[0]]> = [
    ['flat 10k even, 42:00', { distanceM: 10_000, targetSec: 2520 }],
    ['flat 10k negative, 42:00', { distanceM: 10_000, targetSec: 2520, strategy: 'negative' }],
    [
      'hilly 10k even (climb km 3, descent km 6)',
      { distanceM: 10_000, targetSec: 2520, profile: hilly },
    ],
    [
      'hilly 10k negative',
      { distanceM: 10_000, targetSec: 2520, strategy: 'negative', profile: hilly },
    ],
    [
      'GPX-length profile stretched to the race (10.15 km -> 10 km)',
      {
        distanceM: 10_000,
        targetSec: 2520,
        profile: hilly.map((p) => ({ ...p, distanceM: p.distanceM * 1.01 + 50 })),
      },
    ],
    [
      'steep: 20% grade is clamped to 15%',
      {
        distanceM: 3000,
        targetSec: 900,
        profile: [
          { distanceM: 0, elevationM: 0 },
          { distanceM: 1000, elevationM: 0 },
          { distanceM: 2000, elevationM: 200 },
          { distanceM: 3000, elevationM: 200 },
        ],
      },
    ],
    ['5k even, non-integer target 1234.6 s', { distanceM: 5000, targetSec: 1234.6 }],
    [
      'half negative, rolling course',
      { distanceM: 21_097.5, targetSec: 5700, strategy: 'negative', profile: rolling },
    ],
    ['marathon even, 3:30:00', { distanceM: 42_195, targetSec: 12_600 }],
    ['mile race', { distanceM: 1609.344, targetSec: 330 }],
    ['10k warm: 30/20 C', { distanceM: 10_000, targetSec: 2520, tempC: 30, dewPointC: 20 }],
    ['10k cool: 10/5 C -> 0%', { distanceM: 10_000, targetSec: 2520, tempC: 10, dewPointC: 5 }],
    [
      '10k too hot: 40/30 C -> no splits',
      { distanceM: 10_000, targetSec: 2520, tempC: 40, dewPointC: 30, profile: hilly },
    ],
  ];
  for (const [name, input] of plans) {
    run(cases, name, 'pacingPlan', { input }, (i) => pacingPlan(i.input));
  }

  const ok = { distanceM: 10_000, targetSec: 2520 };
  const invalid: Array<[string, Record<string, unknown>]> = [
    ['valid -> null', { ...ok, strategy: 'negative', profile: hilly }],
    ['distance too short', { ...ok, distanceM: 500 }],
    ['zero target', { ...ok, targetSec: 0 }],
    ['pace too fast', { ...ok, targetSec: 600 }],
    ['unknown strategy', { ...ok, strategy: 'positive' }],
    ['temperature without dew point', { ...ok, tempC: 20 }],
    ['dew point above temperature', { ...ok, tempC: 20, dewPointC: 25 }],
    ['one-point profile', { ...ok, profile: [{ distanceM: 0, elevationM: 0 }] }],
    [
      'decreasing profile',
      {
        ...ok,
        profile: [
          { distanceM: 10, elevationM: 0 },
          { distanceM: 5, elevationM: 0 },
        ],
      },
    ],
  ];
  for (const [name, input] of invalid) {
    run(cases, name, 'pacingInputError', { input }, (i) =>
      pacingInputError(i.input as unknown as Parameters<typeof pacingInputError>[0]),
    );
  }

  run(cases, 'resample every 100 m', 'resampleProfile', { profile: hilly, stepM: 100 }, (i) =>
    resampleProfile(i.profile, i.stepM),
  );
  run(
    cases,
    'resample every 1000 m from an offset start',
    'resampleProfile',
    { profile: rolling.slice(3, 20), stepM: 1000 },
    (i) => resampleProfile(i.profile, i.stepM),
  );

  const gpx = [
    '<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>',
    '<trkpt lat="37.7749" lon="-122.4194"><ele>10</ele></trkpt>',
    '<trkpt lon="-122.4194" lat="37.7839"><ele>25.5</ele></trkpt>',
    '<trkpt lat="37.7839" lon="-122.4080"></trkpt>',
    '<trkpt lat="37.7929" lon="-122.4080"><ele>18</ele></trkpt>',
    '</trkseg></trk></gpx>',
  ].join('\n');
  run(
    cases,
    'GPX track (attributes in either order, a point without ele)',
    'parseGpxProfile',
    { xml: gpx },
    (i) => parseGpxProfile(i.xml),
  );

  // Race-day readiness: a one-week taper plan ending on race day.
  const today = now.slice(0, 10);
  const race = addDays(today, 7);
  const taperPlan = (tss: number[], over: Partial<TrainingPlan> = {}): TrainingPlan => ({
    id: 'taper',
    createdAt: now,
    goal: RaceGoal.parse({ distance: '10k', date: race }),
    startDate: addDays(race, -6),
    weeks: [
      {
        weekNumber: 1,
        phase: 'taper',
        focus: 'taper',
        days: tss.map((t, d) => ({
          day: d + 1,
          sessions: [{ type: 'easy', title: 'Easy', description: '', rationale: '', targetTss: t }],
        })),
      },
    ],
    ...over,
  });
  const pmc = (lastDate: string, ctl: number, atl: number) => [
    { date: addDays(lastDate, -1), ctl, atl, tsb: 0 },
    { date: lastDate, ctl, atl, tsb: 0 },
  ];
  const zeros = [0, 0, 0, 0, 0, 0, 0];
  const readinessCases: Array<[string, TrainingPlan, ReturnType<typeof pmc>]> = [
    [
      'light taper week from balance -> in window',
      taperPlan([30, 30, 30, 20, 20, 10, 0]),
      pmc(today, 60, 60),
    ],
    [
      'heavy final week -> too fatigued',
      taperPlan([120, 120, 120, 120, 120, 120, 0]),
      pmc(today, 50, 80),
    ],
    [
      'three weeks off from high fitness -> too fresh',
      taperPlan(zeros),
      pmc(addDays(race, -21), 90, 70),
    ],
    ["race tomorrow -> today's CTL - ATL", taperPlan(zeros), pmc(addDays(race, -1), 60, 50)],
    ['race-day TSS never counts', taperPlan([40, 40, 40, 40, 40, 40, 500]), pmc(today, 50, 50)],
    ['no history -> unknown', taperPlan(zeros), []],
    ['race passed -> unknown', taperPlan(zeros), pmc(addDays(race, 1), 40, 40)],
    [
      "race today -> today's TSB, yesterday's CTL and ATL (#1155)",
      taperPlan(zeros),
      [
        { date: addDays(race, -1), ctl: 50, atl: 42, tsb: 5 },
        { date: race, ctl: 51, atl: 49, tsb: 8 },
      ],
    ],
    [
      'race today and tired: no advice about the taper',
      taperPlan(zeros),
      [{ date: race, ctl: 40, atl: 60, tsb: -18 }],
    ],
    ['build plan -> unknown', taperPlan(zeros, { kind: 'build' }), pmc(today, 40, 40)],
    [
      'no goal date -> plan end date',
      taperPlan([10, 10, 10, 10, 10, 10, 0], {
        goal: RaceGoal.parse({ distance: '10k' }),
        endDate: race,
      }),
      pmc(today, 40, 45),
    ],
  ];
  for (const [name, plan, series] of readinessCases) {
    run(cases, name, 'raceDayReadiness', { plan, pmc: series }, (i) =>
      raceDayReadiness(i.plan, i.pmc),
    );
  }

  return {
    file: 'pacing.json',
    description:
      'Race-day pacing: per-km and per-mile target splits (even / negative, hill-adjusted, heat-adjusted), course profiles from GPX, and the race-day taper TSB check (RACE-015).',
    functions: {
      pacingPlan: 'packages/core/src/science/pacing.ts',
      pacingInputError: 'packages/core/src/science/pacing.ts',
      resampleProfile: 'packages/core/src/science/pacing.ts',
      parseGpxProfile: 'packages/core/src/science/pacing.ts',
      raceDayReadiness: 'packages/core/src/science/pacing.ts',
    },
    notes: [
      'pacingPlan: targetSec = round(base * (1 + heat.pct / 100)) with heat = heatAdjustmentPct(tempC, dewPointC), else round(base). heat.notRecommended -> km = mile = [], halves 0, gain/loss 0.',
      'Cut points: 0, distanceM, distanceM/2 and every multiple (toFixed(6)) of 100 m, 1000 m and 1609.344 m below distanceM, sorted, de-duplicated. Each piece [a, b] has weight (b - a) * pace * cost: pace = 1 (even) or 1 + 0.03 * (0.5 - mid / distanceM) (negative, mid = (a + b) / 2); cost = gradeAdjustFactor(clamp(grade, -0.15, 0.15)) of the 100 m step floor(a / 100 + 1e-9) (capped to the last step), 1 without a profile. Piece time = weight / sum(weights) * targetSec.',
      'Profile: race distance x maps to first + x / distanceM * (last - first) on the profile, elevation linearly interpolated. Step grade = (elev(b) - elev(a)) / (b - a) over [s * 100, min((s + 1) * 100, distanceM)].',
      'Splits (1000 m and 1609.344 m): cumulativeSec = round(exact cumulative time), the last = targetSec; timeSec = difference of cumulatives; paceSecPerKm = round(exact split time / length * 1000), paceSecPerMile likewise * 1609.344; gradePct = toFixed(1) of net elevation change / length * 100; gainM/lossM = toFixed(1) of summed piece rises/drops. startM/endM/distanceM toFixed(3). firstHalfSec = round(exact time to halfway), secondHalfSec = targetSec - firstHalfSec. avgPace* = round(targetSec / distanceM * unit).',
      'pacingInputError: the first failing check, in order: distance [800, 100000] m; target > 0; pace in [120, 1200] s/km; strategy even|negative; tempC and dewPointC together; heatConditionsError; profile (>= 2 points, <= 50000, distances >= 0 and non-decreasing, elevations in [-500, 9000], positive span). Messages are part of the contract.',
      'resampleProfile: x = 0, step, 2*step, ... < span - 1e-6 measured from the first point, plus the span itself; distance and elevation toFixed(2).',
      'parseGpxProfile: trkpt (else rtept) elements, lat/lon attributes in any order; cumulative haversine distance (R = 6371008.8 m) over every point; only points with a numeric <ele> are emitted. Fewer than 2 such points or no distance -> RangeError.',
      "raceDayReadiness: race day = goal.date, else endDate (build plans: none). Seed = last PMC point (ctl, atl). Daily TSS = sum of session targetTss per plan day (date, else startDate + (week - 1) * 7 + day - 1) for each day after the last PMC day up to race day; race day itself is 0. Run buildPmcSeries with the seed; projectedTsb = toFixed(1) of race-day tsb (yesterday's CTL - ATL); projectedCtl/Atl = toFixed(1) of the day before. Verdict: < 5 too-fatigued, > 25 too-fresh, else in-window. Messages are part of the contract.",
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// long-runs.json (RVP race cockpit)
// ---------------------------------------------------------------------------

function longRunsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const [name, distanceM] of [
    ['marathon -> 30 km', 42_195],
    ['half -> 14 km', 21_097.5],
    ['5k -> 14 km', 5000],
    ['over 30 km counts as a marathon', 35_000],
  ] as Array<[string, number]>) {
    run(cases, name, 'longRunThresholdM', { distanceM }, (i) => longRunThresholdM(i.distanceM));
  }

  const session = (over: Partial<WorkoutSuggestion>): WorkoutSuggestion => ({
    type: 'long',
    title: 'Long run',
    description: '',
    rationale: '',
    ...over,
  });
  const mRun = (date: string, mSec: number): WorkoutSuggestion =>
    session({
      date,
      title: 'M run',
      targetDistanceM: 26_000,
      steps: [
        { kind: 'warmup', intensity: 'E', distanceM: 5000, durationSec: 1700 },
        {
          kind: 'work',
          intensity: 'M',
          durationSec: mSec,
          paceRange: { fastSecPerKm: 295, slowSecPerKm: 305 },
        },
        {
          repeat: 2,
          steps: [
            {
              kind: 'work',
              intensity: 'M',
              distanceM: 1000,
              paceRange: { fastSecPerKm: 295, slowSecPerKm: 305 },
            },
            { kind: 'recovery', intensity: 'jog', durationSec: 60 },
          ],
        },
      ],
    });
  const plan = (goal: RaceGoal): TrainingPlan => ({
    id: 'plan-long',
    createdAt: '2026-03-01T00:00:00Z',
    goal,
    startDate: '2026-03-02',
    endDate: '2026-04-05',
    weeks: ['2026-03-08', '2026-03-15', '2026-03-22', '2026-03-29', '2026-04-05'].map(
      (sunday, w) => ({
        weekNumber: w + 1,
        phase: w === 4 ? 'taper' : 'build',
        focus: '',
        days: [
          {
            day: 1,
            date: addDays(sunday, -6),
            sessions: [session({ type: 'rest', title: 'Rest' })],
          },
          {
            day: 7,
            date: sunday,
            sessions: [
              w === 0
                ? mRun(sunday, 3000)
                : w === 1
                  ? session({ targetDistanceM: 30_000 })
                  : w === 2
                    ? mRun(sunday, 3600)
                    : w === 3
                      ? session({ targetDistanceM: 32_000.4 })
                      : session({ type: 'race', title: 'Race day', targetDistanceM: 42_195 }),
            ],
          },
        ],
      }),
    ),
  });
  const progress = (
    entries: Array<[string, PlanProgressEntry['status']]>,
    planId = 'plan-long',
  ): PlanProgress => ({
    planId,
    updatedAt: '2026-03-20T00:00:00Z',
    entries: entries.map(([date, status]) => ({
      key: `${date}.0`,
      date,
      index: 0,
      status,
      source: 'matcher',
    })),
    overrides: [],
  });
  const marathon = RaceGoal.parse({ distance: 'marathon', date: '2026-04-05' });
  const half = RaceGoal.parse({ distance: 'half', date: '2026-04-05' });
  const r = (date: string, distanceM: number, sportType = 'run') => ({
    date,
    distanceM,
    sportType,
  });
  const runs = [
    r('2025-12-20', 33_000),
    r('2025-12-27', 31_000),
    r('2026-03-08', 26_100.4),
    r('2026-03-15', 29_800),
    r('2026-03-17', 40_000, 'ride'),
    r('2026-03-18', 15_000, 'treadmill_run'),
    r('2026-03-19', 0),
    r('2026-03-29', 32_000),
  ];
  const inputs: Array<[string, Parameters<typeof longRunProgress>[0]]> = [
    [
      'marathon, mid-plan: old, future, ride and empty runs left out; 29.8 km counts as 30',
      {
        plan: plan(marathon),
        runs,
        progress: progress([
          ['2026-03-08', 'completed'],
          ['2026-03-15', 'partial'],
        ]),
        asOf: '2026-03-20',
      },
    ],
    [
      'half: 14 km threshold; a session done today is no longer ahead',
      {
        plan: plan(half),
        runs,
        progress: progress([['2026-03-22', 'completed']]),
        asOf: '2026-03-22T18:00:00Z',
      },
    ],
    [
      'no runs and no progress, before the start',
      { plan: plan(marathon), runs: [], asOf: '2026-03-01' },
    ],
    [
      'progress of another plan is ignored',
      {
        plan: plan(marathon),
        runs,
        progress: progress([['2026-03-08', 'completed']], 'old'),
        asOf: '2026-03-20',
      },
    ],
    ['race day: nothing left', { plan: plan(marathon), runs, progress: null, asOf: '2026-04-05' }],
  ];
  for (const [name, input] of inputs) {
    run(cases, name, 'longRunProgress', { input }, (i) => longRunProgress(i.input));
  }
  const short = [r('2026-01-24', 33_000), r('2026-03-08', 18_000), r('2026-04-05', 42_195)];
  const readiness: Array<[string, Parameters<typeof longRunReadiness>[0]]> = [
    ['longer runs still planned', { plan: plan(marathon), runs: short, asOf: '2026-03-20' }],
    [
      'the long runs are over: the longest one done, without an older one or the race',
      { plan: plan(marathon), runs: short, asOf: '2026-04-05' },
    ],
    [
      'long runs skipped: the plan no longer counts them',
      {
        plan: plan(marathon),
        runs: short,
        progress: progress([
          ['2026-03-22', 'skipped'],
          ['2026-03-29', 'skipped'],
        ]),
        asOf: '2026-03-20',
      },
    ],
    [
      'the long runs are over: 24.8 km counts as 25',
      { plan: plan(marathon), runs: [r('2026-03-15', 24_800)], asOf: '2026-04-04' },
    ],
    ['no run at all', { plan: plan(marathon), runs: [], asOf: '2026-04-04' }],
    [
      'no race date',
      { plan: plan(RaceGoal.parse({ distance: 'marathon' })), runs: short, asOf: '2026-03-20' },
    ],
  ];
  for (const [name, input] of readiness) {
    run(cases, name, 'longRunReadiness', { input }, (i) => longRunReadiness(i.input));
  }
  return {
    file: 'long-runs.json',
    description:
      'Long-run progress toward a goal race: the longest run, runs over the threshold, what the plan still holds, and time at marathon pace.',
    functions: {
      longRunThresholdM: 'packages/core/src/coach/long-runs.ts',
      longRunProgress: 'packages/core/src/coach/long-runs.ts',
      longRunReadiness: 'packages/core/src/coach/long-runs.ts',
    },
    notes: [
      'Threshold: 30000 m for a marathon-class distance (over 30 km), else 14000 m. A run or session counts from 0.99 of it.',
      'Window: the 84 days ending asOf. Only run, trail_run and treadmill_run. longestM is Math.round; ties take the later date.',
      'Planned: sessions dated asOf or later without a progress entry; race, rest and cross-training excluded. Marathon-pace seconds come from sessionTotals(steps).byIntensity.M over the whole plan; done = sessions with status completed.',
      'Readiness: the 70 days ending on race day, race day itself left out. planned = sessions dated asOf or later without a progress entry, done = runs up to asOf. isShort: planned under 25000 m and done under 0.99 of it.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// calendar.json (RACE-020)
// ---------------------------------------------------------------------------

/** A daily load for the calendar goldens (only the fields the calendar reads matter). */
function calDay(date: string, tss: number, over: Partial<DailyLoad> = {}): DailyLoad {
  return {
    date,
    tss,
    durationSec: tss > 0 ? r1(tss * 55) : 0,
    distanceM: tss > 0 ? r1(tss * 110) : 0,
    method: tss > 0 ? 'rtss' : 'none',
    activityIds: tss > 0 ? [`c-${date}`] : [],
    ...over,
  };
}

function calendarFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = now.slice(0, 10);
  const demoLoads = toDailyLoads([...HISTORY, DEMO], DEMO_PROFILE);

  // A seeded 20-week block: ~5 runs a week with varied loads, a missed week and
  // a few no-load (duration-only) days, ending on the reference day.
  const rand = mulberry32(552);
  const block: DailyLoad[] = [];
  for (let i = 0; i < 140; i++) {
    const date = addDays(asOf, i - 139);
    if (i >= 63 && i < 77) continue; // 14 days off: one full Monday week missed (breaks the week streak)
    const p = rand();
    if (p < 0.3) continue; // rest day
    if (p < 0.33) {
      block.push(calDay(date, 0, { durationSec: 1500, method: 'none' }));
      continue;
    }
    block.push(calDay(date, r1(20 + rand() * 120)));
  }

  const heat = (name: string, dailyLoads: DailyLoad[], options: Record<string, unknown>) =>
    run(cases, name, 'calendarHeatmap', { dailyLoads, options }, (i) =>
      calendarHeatmap(i.dailyLoads, i.options as CalendarHeatmapOptions),
    );
  heat('demo history, default width (53) through the reference day', demoLoads, {
    throughDate: asOf,
  });
  heat('seeded 20-week block, 26 weeks, ISO throughDate', block, {
    weeks: 26,
    throughDate: `${asOf}T21:15:00-07:00`,
  });
  heat(
    'default width (53) ends at the last load',
    [calDay('2026-05-02', 35), calDay('2026-06-30', 50)],
    {},
  );
  heat('no loads, no throughDate -> empty', [], {});
  heat('no loads, 3 weeks -> all rest', [], { weeks: 3, throughDate: '2026-03-04' });
  heat(
    'quartile edges [10,20,30,40] -> levels 1..4',
    [10, 20, 30, 40].map((t, i) => calDay(addDays('2026-07-06', i), t)),
    {
      weeks: 1,
      throughDate: '2026-07-12',
    },
  );
  heat(
    'load on an edge stays in the lower level',
    [10, 20, 30].map((t, i) => calDay(addDays('2026-07-06', i), t)),
    {
      weeks: 1,
      throughDate: '2026-07-12',
    },
  );
  heat(
    'raw edges classify, not rounded',
    [10, 10.04, 10.06, 10.1].map((t, i) => calDay(addDays('2026-07-06', i), t)),
    {
      weeks: 1,
      throughDate: '2026-07-12',
    },
  );
  heat(
    'duplicates summed, unsorted, loads after throughDate ignored',
    [
      calDay('2026-07-08', 20),
      calDay('2026-07-06', 10),
      calDay('2026-07-08', 15),
      calDay('2026-07-11', 90),
    ],
    { weeks: 2, throughDate: '2026-07-09' },
  );
  heat(
    'across US/EU DST changes (spring)',
    [calDay('2026-03-07', 40), calDay('2026-03-08', 50), calDay('2026-03-29', 60)],
    {
      weeks: 6,
      throughDate: '2026-04-05',
    },
  );
  heat('width clamped to 1 (weeks 0)', [calDay('2026-07-01', 30), calDay('2026-07-07', 45)], {
    weeks: 0,
    throughDate: '2026-07-09',
  });
  heat('fractional width floors', [calDay('2026-07-01', 30)], { weeks: 2.9 });

  const streak = (name: string, dailyLoads: DailyLoad[], at: string) =>
    run(cases, name, 'streaks', { dailyLoads, asOf: at }, (i) => streaks(i.dailyLoads, i.asOf));
  const consecutive = (start: string, loads: number[]) =>
    loads.map((t, i) => calDay(addDays(start, i), t));
  streak('demo history as of the reference day', demoLoads, asOf);
  streak('seeded block as of the reference day', block, asOf);
  streak('seeded block, ISO asOf mid-history', block, `${addDays(asOf, -40)}T06:00:00Z`);
  streak('no activity -> zeros', [], asOf);
  streak('4 days ending today', consecutive('2026-07-06', [10, 10, 10, 10]), '2026-07-09');
  streak(
    'today not run yet keeps the streak',
    consecutive('2026-07-05', [10, 10, 10, 10]),
    '2026-07-09',
  );
  streak('a missed full day breaks it', consecutive('2026-07-05', [10, 10, 10, 10]), '2026-07-10');
  streak(
    'rest day break; longest kept',
    consecutive('2026-06-20', [10, 10, 10, 10, 10, 0, 10, 10]),
    '2026-06-27',
  );
  streak(
    'tie -> most recent longest',
    consecutive('2026-06-01', [10, 10, 0, 10, 10]),
    '2026-06-20',
  );
  streak(
    'duration-only day counts',
    [calDay('2026-07-08', 0, { durationSec: 1200 }), calDay('2026-07-09', 30)],
    '2026-07-09',
  );
  streak('loads after asOf ignored', consecutive('2026-07-08', [10, 10, 10, 10]), '2026-07-09');
  const weekly = ['2026-05-31', '2026-06-07', '2026-06-14', '2026-06-15'].map((d) => calDay(d, 20));
  streak('Monday-start weeks: Sundays then a Monday', weekly, '2026-06-21');
  const twoWeeks = ['2026-06-01', '2026-06-08'].map((d) => calDay(d, 20));
  streak('empty current week keeps the week streak', twoWeeks, '2026-06-17');
  streak('an empty full week breaks it', twoWeeks, '2026-06-22');
  streak(
    'week streak across the new year',
    ['2026-12-21', '2026-12-28', '2027-01-04'].map((d) => calDay(d, 20)),
    '2027-01-06',
  );
  streak(
    'day streak across DST (spring forward)',
    consecutive('2026-03-05', [30, 30, 30, 30, 30, 30, 30]),
    '2026-03-11',
  );

  return {
    file: 'calendar.json',
    description:
      'Training calendar (RACE-020): the daily-load heatmap grid with quartile load levels, and run-day / active-week streaks.',
    functions: {
      calendarHeatmap: 'packages/core/src/science/calendar.ts',
      streaks: 'packages/core/src/science/calendar.ts',
    },
    notes: [
      'Active day: tss > 0 || durationSec > 0 || distanceM > 0. Rows for the same date (first 10 chars) are summed; input order does not matter.',
      'calendarHeatmap: weeks = clamp(floor(options.weeks ?? 53), 1, 106) (NaN -> 53). end = toDateKey(throughDate) else the last active date; none -> start/end null, everything empty/0. start = Monday of end minus 7*(weeks-1) days. Columns are Monday..Sunday; days after end are future (all 0, level 0); loads outside [start, end] are ignored.',
      'Levels: active days in the window sorted by raw tss; edges = R-7 quantiles at 0.25/0.5/0.75 (h = (n-1)p, a + (h-floor(h))(b-a)); level = 1 + count(edges with tss > edge) on RAW values; inactive = 0. thresholds = toFixed(1) of the edges ([] when no active day).',
      'Cell tss/distanceKm (distanceM/1000) toFixed(1), durationSec Math.round. months: one label per column containing a day "-01" (month = YYYY-MM). totalTss/totalDurationSec Math.round, totalDistanceKm toFixed(1), maxTss toFixed(1) of the raw max (0 when none).',
      'streaks: active dates <= toDateKey(asOf). Runs of consecutive days (and of consecutive Monday week starts). current = the last run when it ends on asOf or the day before (weeks: this week or last week), else 0. longest: the longest run, ties -> the most recent. Starts/ends null when 0.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// season.json (PLAN-020)
// ---------------------------------------------------------------------------

function seasonFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const SEASON = 'packages/core/src/coach/season.ts';

  run(cases, 'DRF4 Figure 10.2 priorities', 'DANIELS_PRIORITY', {}, () => [...DANIELS_PRIORITY]);

  for (let weeks = 1; weeks <= 26; weeks++) {
    run(cases, `${weeks} weeks`, 'allocateDanielsPhases', { weeks, opts: {} }, (i) =>
      allocateDanielsPhases(i.weeks, i.opts),
    );
  }
  const variants: Array<[string, number, Record<string, boolean>]> = [
    ['skip phase I, 6 weeks', 6, { skipPhaseI: true }],
    ['skip phase I, 12 weeks', 12, { skipPhaseI: true }],
    ['skip phase I, 20 weeks (overflow to II)', 20, { skipPhaseI: true }],
    ['start at III, 6 weeks', 6, { startAtIII: true }],
    ['start at III, 14 weeks (overflow to III)', 14, { startAtIII: true }],
    ['after a break, 6 weeks (overrides skip)', 6, { returningFromBreak: true, skipPhaseI: true }],
    ['after a break, 12 weeks', 12, { returningFromBreak: true }],
    ['after a break, 3 weeks', 3, { returningFromBreak: true }],
  ];
  for (const [name, weeks, opts] of variants) {
    run(cases, name, 'allocateDanielsPhases', { weeks, opts }, (i) =>
      allocateDanielsPhases(i.weeks, i.opts),
    );
  }

  const entries: Array<[string, Parameters<typeof danielsEntryOptions>[0]]> = [
    ['new runner', { weeksOfRegularRunning: 2 }],
    ['6 weeks regular -> may skip I', { weeksOfRegularRunning: 6 }],
    ['demanding weeks -> may start at III', { weeksOfRegularRunning: 8, demandingWeeks: 3 }],
    ['demanding but not regular -> phase I', { weeksOfRegularRunning: 2, demandingWeeks: 4 }],
    [
      '4-week break -> rebuild phase I',
      { weeksOfRegularRunning: 20, demandingWeeks: 4, breakWeeks: 4 },
    ],
  ];
  for (const [name, input] of entries) {
    run(cases, name, 'danielsEntryOptions', { input }, (i) => danielsEntryOptions(i.input));
  }

  for (const phase of ['I', 'II', 'III', 'IV'] as const) {
    run(cases, `phase ${phase}`, 'danielsToPlanPhase', { phase }, (i) =>
      danielsToPlanPhase(i.phase),
    );
  }
  run(
    cases,
    'taper week',
    'danielsToPlanPhase',
    { phase: 'IV' as const, role: 'taper' as const },
    (i) => danielsToPlanPhase(i.phase, i.role),
  );
  run(
    cases,
    'recovery week',
    'danielsToPlanPhase',
    { phase: 'II' as const, role: 'recovery' as const },
    (i) => danielsToPlanPhase(i.phase, i.role),
  );

  for (const runsPerWeek of [1, 3, 5, 7, 10, 14]) {
    run(cases, `${runsPerWeek} runs/week`, 'mileageStepKm', { runsPerWeek }, (i) =>
      mileageStepKm(i.runsPerWeek),
    );
  }

  const progress: Array<[string, number[], number, number, Record<string, number>]> = [
    ['one week -> hold', [40], 5, 100, {}],
    ['two weeks -> hold', [40, 40], 5, 100, {}],
    ['three weeks held -> step', [40, 40, 40], 5, 100, {}],
    ['just stepped -> hold', [40, 40, 40, 48], 5, 100, {}],
    ['new level held -> step', [40, 48, 48, 48], 5, 100, {}],
    ['4-week hold, 3 held -> hold', [40, 40, 40], 5, 100, { holdWeeks: 4 }],
    ['4-week hold, 4 held -> step', [40, 40, 40, 40], 5, 100, { holdWeeks: 4 }],
    ['noise within half a step -> step from lowest', [30, 31, 30.5], 5, 100, {}],
    ['spike breaks the level -> hold', [30, 36, 30.5], 5, 100, {}],
    ['16 km cap on the step', [50, 50, 50], 12, 200, {}],
    ['never above peak', [95, 95, 95], 10, 100, {}],
    ['above peak -> back to peak', [120], 5, 100, {}],
  ];
  for (const [name, history, runsPerWeek, peakKm, opts] of progress) {
    run(cases, name, 'progressWeeklyKm', { history, runsPerWeek, peakKm, opts }, (i) =>
      progressWeeklyKm(i.history, i.runsPerWeek, i.peakKm, i.opts),
    );
  }

  for (const [name, phaseIWeeksKm] of [
    ['last three equal', [20, 30, 30, 30]],
    ['lowest of the last three', [30, 30, 34]],
    ['no phase I', []],
  ] as Array<[string, number[]]>) {
    run(cases, name, 'phaseIICapKm', { phaseIWeeksKm }, (i) => phaseIICapKm(i.phaseIWeeksKm));
  }

  run(cases, '110 km peak', 'marathonWeeklyKmRange', { peakKm: 110 }, (i) =>
    marathonWeeklyKmRange(i.peakKm),
  );

  const seasons: Array<[string, number, Parameters<typeof seasonSkeleton>[1]]> = [
    ['18 weeks, 6 runs, 30 -> 70 km', 18, { startKm: 30, runsPerWeek: 6, peakKm: 70 }],
    [
      'skip phase I: cap at start + 16',
      20,
      { startKm: 40, runsPerWeek: 10, peakKm: 120, skipPhaseI: true },
    ],
    ['4-week holds', 12, { startKm: 25, runsPerWeek: 4, peakKm: 60, holdWeeks: 4 }],
    ['after a break', 10, { startKm: 15, runsPerWeek: 3, peakKm: 40, returningFromBreak: true }],
    ['start above peak', 6, { startKm: 90, runsPerWeek: 6, peakKm: 80 }],
  ];
  for (const [name, weeks, opts] of seasons) {
    run(cases, name, 'seasonSkeleton', { weeks, opts }, (i) => seasonSkeleton(i.weeks, i.opts));
  }

  return {
    file: 'season.json',
    description:
      "Season skeleton: Daniels' phases I-IV allocation (DRF4 ch. 10, Figure 10.2), skip rules, the legacy phase mapping and stepwise weekly mileage (DRF4 ch. 4, 13, 16) (PLAN-020).",
    functions: {
      DANIELS_PRIORITY: SEASON,
      allocateDanielsPhases: SEASON,
      danielsEntryOptions: SEASON,
      danielsToPlanPhase: SEASON,
      mileageStepKm: SEASON,
      progressWeeklyKm: SEASON,
      phaseIICapKm: SEASON,
      marathonWeeklyKmRange: SEASON,
      seasonSkeleton: SEASON,
    },
    notes: [
      'allocateDanielsPhases: walk DANIELS_PRIORITY (index i = priority i + 1), skipping the boxes of excluded phases (I when skipPhaseI; I and II when startAtIII), until N weeks are assigned; extra weeks go to the first phase used (I, II or III). returningFromBreak wins over both skips and then turns the last-assigned non-I weeks into I until phase I has min(N, 4). weeks = counts expanded in order I, II, III, IV.',
      'danielsEntryOptions: breakWeeks >= 4 -> { returningFromBreak: true }; else skipPhaseI = weeksOfRegularRunning >= 6, startAtIII = skipPhaseI && demandingWeeks >= 3.',
      'danielsToPlanPhase: role taper -> taper, role recovery -> recovery, else I base, II build, III build, IV peak.',
      'mileageStepKm = toFixed(1) of min(16, 1.6 * runsPerWeek); runsPerWeek is an integer in [1, 14].',
      'progressWeeklyKm: hold in [3, 4] (default 3). held = history has >= hold weeks and each of the last hold weeks is within 0.5 * step of the latest. next = held ? min(last hold weeks) + step : latest; output toFixed(1) of min(peakKm, next).',
      'phaseIICapKm = toFixed(1) of min(last 3 phase I weeks) + 16; no phase I weeks -> null.',
      'marathonWeeklyKmRange = toFixed(1) of 0.8 and 1.0 * peakKm.',
      'seasonSkeleton: week 1 = toFixed(1) of min(peakKm, startKm); later weeks = progressWeeklyKm of all earlier weeks; a phase II week is then min(km, phaseIICapKm(phase I weeks so far) ?? toFixed(1) of startKm + 16). phase = danielsToPlanPhase(danielsPhase).',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// daniels-paces.json (PLAN-001)
// ---------------------------------------------------------------------------

function danielsPacesFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const vo2 of [12.6, 26.4, 44, 49, 74.8]) {
    run(cases, `vo2 ${vo2}`, 'velocityAtVo2', { vo2 }, (i) => velocityAtVo2(i.vo2));
  }
  // Every Table 5.2 fixture row, the Table 5.3 range, the bout-limit edges
  // (first printed VDOT and the half step before), the R-offset seams and
  // fractional VDOTs between rows.
  for (const vdot of [
    20, 22.5, 25, 29.5, 30, 33, 33.5, 34, 35, 36.5, 37, 40, 40.5, 45, 45.5, 46, 47, 47.5, 48, 49,
    49.5, 50, 51, 52.7, 55, 55.5, 56, 60, 65, 65.5, 66, 70, 75, 76.5, 77, 80, 85,
  ]) {
    run(cases, `vdot ${vdot}`, 'danielsPaces', { vdot }, (i) => danielsPaces(i.vdot));
  }
  for (const [name, vdot] of [
    ['below the table -> clamped to 20', 12],
    ['above the table -> clamped to 85', 92.4],
  ] as const) {
    run(cases, name, 'danielsPaces', { vdot }, (i) => danielsPaces(i.vdot));
  }
  return {
    file: 'daniels-paces.json',
    description:
      "Daniels training paces from VDOT (PLAN-001), pinned to Daniels' Running Formula 4th ed. Table 5.2 (VDOT 30-85) and Table 5.3 (M below 30).",
    functions: {
      velocityAtVo2: 'packages/core/src/science/daniels.ts',
      danielsPaces: 'packages/core/src/science/daniels.ts',
    },
    notes: [
      'velocityAtVo2(x) m/min = (-0.182258 + sqrt(0.182258^2 + 4*0.000104*(x + 4.6))) / (2*0.000104). secPerKm at fraction f = 60000 / velocityAtVo2(f * vdot).',
      'vdot is clamped to [20, 85]; outOfTable = clamped !== input. NaN throws (never in these cases).',
      'E fast f = 0.717 + 0.00028*vdot; E slow f = 0.63 + 0.0012*min(5, max(0, 35 - vdot)). T f = 0.88. I per km f = 0.975; I secPer400 uses f = 0.98 (I secPerMile follows the per-km pace).',
      'M = predictRaceTimeSec(vdot, 42195) / 42.195 + offset, offset linear over (30,11)(31,11)(32,9)(33,8)(34,7)(35,6)(36,5)(37,5)(38,4)(39,4)(40,2.5)(41,2)(42,2)(43,1.4)(44,1.3)(45,0.9)(46,0), 0 above 46. Below 30: linear over (20,574)(25,490)(30,M(30)).',
      'R secPer400 = I secPer400 - offset, offset linear over (47,8)(48,7)(49,7)(50,6), 8 below 47, 6 above 50. R secPerKm = 2.5 * secPer400.',
      'PaceSet: secPerMile = secPerKm * 1.609344, secPer400 = secPerKm * 0.4 (except I secPer400, above).',
      'Splits: T 400/1000/mile and I 400/1000/mile = Math.round of the pace times the distance; I 1200 = Math.round(3 * I secPer400). R400 = Math.round(R secPer400); R200/R300/R600 = ceil(x - 0.5) of R400 * 0.5/0.75/1.5 (halves round down); R800 = 2 * R400.',
      'A split is null below its first printed VDOT: I1000 37, I1200 46, I mile 66, R400 34, R600 56, R800 77.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// plan-text.json (PLAN-046)
// ---------------------------------------------------------------------------

function planTextFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const E = { fastSecPerKm: 304, slowSecPerKm: 343 };
  const I = { fastSecPerKm: 241, slowSecPerKm: 241 };
  const intervals: WorkoutStep[] = [
    { kind: 'warmup', intensity: 'E', durationSec: 600, paceRange: E },
    {
      repeat: 5,
      steps: [
        { kind: 'work', intensity: 'I', distanceM: 1000, paceRange: I },
        { kind: 'recovery', intensity: 'jog', durationSec: 180, paceRange: E },
      ],
    },
    { kind: 'recovery', intensity: 'jog', distanceM: 400, paceRange: E },
    { kind: 'cooldown', intensity: 'E', durationSec: 600, paceRange: E },
  ];
  const strides: WorkoutStep[] = [
    { kind: 'steady', intensity: 'E', durationSec: 3000, paceRange: E },
    { repeat: 6, steps: [{ kind: 'work', intensity: 'R', durationSec: 20 }] },
  ];
  for (const units of ['metric', 'imperial'] as const) {
    run(cases, `intervals, ${units}`, 'sessionStepLines', { steps: intervals, units }, (i) =>
      sessionStepLines(i.steps as WorkoutStep[], i.units),
    );
  }
  run(
    cases,
    'no pace ranges',
    'sessionStepLines',
    { steps: strides.slice(1), units: 'metric' as Units },
    (i) => sessionStepLines(i.steps as WorkoutStep[], i.units),
  );

  const structured = withSteps(
    {
      type: 'interval',
      label: 'I',
      title: '5 × 1 km I',
      description: '10 min E + 5 × 1 km I w/3 min jg + 400 m jg + 10 min E',
      rationale: 'Intervals raise VO2max.',
      vdot: 48.4,
      source: 'DRF4 Table 4.3 A1',
      targetTss: 62,
    },
    intervals,
  );
  const easy: WorkoutSuggestion = {
    type: 'easy',
    label: 'E',
    title: 'Easy run (45 min)',
    description: '45 min at a conversational, aerobic pace.',
    rationale: 'Most volume should be easy.',
    targetDistanceM: 7800,
    targetDurationSec: 2700,
    targetPaceSecPerKm: 349,
    targetHrZone: 2,
    targetTss: 35,
    vdot: 48.4,
  };
  for (const units of ['metric', 'imperial'] as const) {
    for (const [name, s] of [
      ['structured', structured],
      ['easy, no steps', easy],
    ] as const) {
      run(cases, `${name}, ${units}`, 'sessionPaceText', { session: s, units }, (i) =>
        sessionPaceText(i.session as WorkoutSuggestion, i.units),
      );
      run(cases, `${name}, ${units}`, 'sessionSummaryText', { session: s, units }, (i) =>
        sessionSummaryText(i.session as WorkoutSuggestion, i.units),
      );
    }
  }
  for (const [name, steps] of [
    ['intervals', intervals],
    ['easy + strides', strides],
  ] as const) {
    run(cases, name, 'glyphText', { steps, cols: 12 }, (i) =>
      glyphText(workoutGlyph(i.steps as WorkoutStep[]), i.cols),
    );
  }
  for (const [km, maxKm] of [
    [0, 50],
    [0.1, 50],
    [25, 50],
    [43.7, 50],
    [50, 50],
  ]) {
    run(cases, `${km} of ${maxKm} km`, 'stripBar', { km, maxKm }, (i) => stripBar(i.km, i.maxKm));
  }
  run(cases, 'a Thursday', 'shortDayLabel', { dateKey: '2026-07-30' }, (i) =>
    shortDayLabel(i.dateKey),
  );

  const week: PlanWeek = {
    weekNumber: 1,
    phase: 'build',
    danielsPhase: 'II',
    focus: 'Phase II, early quality',
    targetDistanceKm: 18.4,
    days: [
      {
        day: 1,
        date: '2027-01-04',
        sessions: [
          {
            type: 'rest',
            title: 'Rest day',
            description: 'Full rest.',
            rationale: 'Recovery.',
            targetDurationSec: 0,
          },
        ],
      },
      { day: 2, date: '2027-01-05', sessions: [structured] },
      { day: 3, date: '2027-01-06', sessions: [easy] },
    ],
  };
  const plan: TrainingPlan = {
    id: 'golden-plan',
    createdAt: '2027-01-01T08:00:00.000Z',
    methodology: 'daniels',
    goal: { distance: '10k', name: 'Golden 10k', date: '2027-01-10', goalTimeSec: 2520 },
    startDate: '2027-01-04',
    endDate: '2027-01-10',
    weeks: [week],
  };
  run(
    cases,
    'structured session, metric',
    'describeIcsSession',
    { session: structured, week, units: 'metric' as Units },
    (i) => describeIcsSession(i.session as WorkoutSuggestion, i.week as PlanWeek, i.units),
  );
  run(
    cases,
    'one Daniels week, metric',
    'planToIcs',
    { plan, opts: { now: '2027-01-02T03:04:05Z', tz: 'Europe/Oslo' } },
    (i) => planToIcs(i.plan as TrainingPlan, i.opts),
  );
  run(
    cases,
    'one Daniels week, imperial',
    'planToIcs',
    { plan, opts: { now: '2027-01-02T03:04:05Z', units: 'imperial' } },
    (i) => planToIcs(i.plan as TrainingPlan, i.opts as { now: string; units: 'imperial' }),
  );
  run(cases, 'race plan with a goal time', 'planHeaderPlate', { plan, opts: { vdot: 48.4 } }, (i) =>
    planHeaderPlate(i.plan as TrainingPlan, i.opts),
  );

  return {
    file: 'plan-text.json',
    description:
      'Plan text shared by the CLI and the iCalendar export: step lines with pace ranges, session paces and titles, text glyphs, strip bars, the header plate, ICS event descriptions and a whole VCALENDAR (PLAN-046; not ported to Kotlin yet).',
    functions: {
      sessionStepLines: 'packages/core/src/coach/plan-text.ts',
      sessionPaceText: 'packages/core/src/coach/plan-text.ts',
      sessionSummaryText: 'packages/core/src/coach/plan-text.ts',
      glyphText: 'packages/core/src/coach/plan-text.ts (of workoutGlyph)',
      stripBar: 'packages/core/src/coach/plan-text.ts',
      shortDayLabel: 'packages/core/src/coach/plan-text.ts',
      planHeaderPlate: 'packages/core/src/coach/plan-text.ts',
      describeIcsSession: 'packages/core/src/coach/ics.ts',
      planToIcs: 'packages/core/src/coach/ics.ts',
    },
    notes: [
      'planToIcs output is the exact file bytes: CRLF line endings, 75-octet folding (between UTF-8 code points), RFC 5545 TEXT escaping.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// steps.json (PLAN-010)
// ---------------------------------------------------------------------------

function stepsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const band = (fastSecPerKm: number, slowSecPerKm: number) => ({ fastSecPerKm, slowSecPerKm });

  const sessions: Array<[string, WorkoutStep[]]> = [
    [
      'classic: 2 km E + 5 × 1 km I w/3 min jg + 2 km E',
      [
        { kind: 'warmup', intensity: 'E', distanceM: 2000, paceRange: band(300, 330) },
        {
          repeat: 5,
          steps: [
            { kind: 'work', intensity: 'I', distanceM: 1000, paceRange: band(240, 244) },
            { kind: 'recovery', intensity: 'jog', durationSec: 180 },
          ],
        },
        { kind: 'cooldown', intensity: 'E', distanceM: 2000, paceRange: band(300, 330) },
      ],
    ],
    [
      'cruise intervals by time with odd seconds',
      [
        { kind: 'warmup', intensity: 'E', durationSec: 600, paceRange: band(330, 360) },
        {
          repeat: 3,
          steps: [
            { kind: 'work', intensity: 'T', durationSec: 480, paceRange: band(250, 254) },
            { kind: 'recovery', intensity: 'jog', durationSec: 90 },
          ],
        },
        { kind: 'cooldown', intensity: 'E', durationSec: 600, paceRange: band(330, 360) },
      ],
    ],
    [
      'reps, rest between sets, a 2-mile M finish',
      [
        { repeat: 8, steps: [{ kind: 'work', intensity: 'R', durationSec: 30 }] },
        { kind: 'recovery', intensity: 'rest', durationSec: 120 },
        { kind: 'steady', intensity: 'M', distanceM: 3218.688, paceRange: band(270, 276) },
      ],
    ],
    [
      'multi-step repeat with a walk recovery, no pace bands',
      [
        {
          repeat: 2,
          steps: [
            { kind: 'work', intensity: 'R', distanceM: 400 },
            { kind: 'work', intensity: 'R', distanceM: 200 },
            { kind: 'recovery', intensity: 'walk', distanceM: 400 },
          ],
        },
      ],
    ],
    [
      'DRF4 sanity week at VDOT 50: 5.5 h E, 20 min T, 16 min I (~94 points)',
      [
        { kind: 'steady', intensity: 'E', durationSec: 19_800 },
        { repeat: 4, steps: [{ kind: 'work', intensity: 'T', durationSec: 300 }] },
        { repeat: 4, steps: [{ kind: 'work', intensity: 'I', durationSec: 240 }] },
      ],
    ],
    [
      'whole-metre miles: 1609 m is 1 mi (#1166)',
      [{ repeat: 3, steps: [{ kind: 'work', intensity: 'T', distanceM: 1609 }] }],
    ],
    ['no steps', []],
  ];

  for (const [name, steps] of sessions) {
    run(cases, name, 'flattenSteps', { steps }, (i) => flattenSteps(i.steps));
    run(cases, name, 'sessionTotals', { steps }, (i) => sessionTotals(i.steps));
    for (const units of ['metric', 'imperial'] as const) {
      run(cases, `${name} (${units})`, 'describeSteps', { steps, units }, (i) =>
        describeSteps(i.steps, i.units),
      );
    }
    run(cases, name, 'danielsPoints', { steps }, (i) => danielsPoints(i.steps));
  }

  const FAST = 4.0;
  const classic = sessions[0][1];
  run(
    cases,
    'withSteps: targets become the step totals',
    'withSteps',
    { session: makeSession('interval', 50, FAST), steps: classic },
    (i) => withSteps(i.session, i.steps),
  );

  // A Daniels-paced session: its pace is not threshold × paceIf.
  const anchored: WorkoutSuggestion = {
    ...makeSession('threshold', 50, FAST),
    targetPaceSecPerKm: 241,
  };
  const anchorCases: Array<[string, WorkoutSuggestion]> = [
    ['legacy: inverts the pace', anchored],
    ['thresholdSpeedMps wins', { ...anchored, thresholdSpeedMps: FAST, vdot: 30 }],
    ['vdot when no thresholdSpeedMps', { ...anchored, vdot: 50 }],
    ['no pace, no anchors -> default', { ...makeSession('rest', 0, FAST), type: 'easy' }],
  ];
  for (const [name, session] of anchorCases) {
    run(cases, name, 'thresholdFromSession', { session }, (i) => thresholdFromSession(i.session));
  }

  const withAnchor = withSteps({ ...anchored, thresholdSpeedMps: FAST }, sessions[1][1]);
  for (const [label, heat] of [
    ['warm', heatAdjustmentPct(30, 20)],
    ['too hot', heatAdjustmentPct(40, 30)],
  ] as const) {
    run(
      cases,
      `structured threshold session with an anchor, ${label}`,
      'applyHeatToWorkout',
      { suggestion: withAnchor, heat },
      (i) => applyHeatToWorkout(i.suggestion, i.heat),
    );
  }

  return {
    file: 'steps.json',
    description:
      'Structured workout steps: flattening, totals, Daniels notation, Daniels points, explicit pace anchors and heat on structured sessions (PLAN-010; not ported to Kotlin yet).',
    functions: {
      flattenSteps: 'packages/core/src/coach/steps.ts',
      sessionTotals: 'packages/core/src/coach/steps.ts',
      describeSteps: 'packages/core/src/coach/steps.ts',
      danielsPoints: 'packages/core/src/coach/steps.ts',
      withSteps: 'packages/core/src/coach/steps.ts',
      thresholdFromSession: 'packages/core/src/coach/planner.ts',
      applyHeatToWorkout: 'packages/core/src/coach/planner.ts (with steps)',
    },
    notes: [
      'flattenSteps: a repeat block contributes its steps `repeat` times, in order.',
      'sessionTotals: per leaf step, mid = (fast + slow) / 2 s/km when paceRange is set. distanceM = given, else round(durationSec * 1000 / mid), else 0; durationSec = given, else round(distanceM * mid / 1000), else 0. Totals and byIntensity (every StepIntensity key present) sum the rounded per-step values.',
      'describeSteps: leaf = amount + " " + label (E M T I R, jog -> jg, walk, rest). Amount is the distance when given (metric: < 1000 m -> "<round(m)> m", else km; imperial: < 1609.344 m -> metres, else mi; up to 2 decimals via Number(x.toFixed(2))), else the time (< 60 s -> "N s", whole minutes -> "N min", else "M:SS min"). Parts join with " + ", except a kind=recovery part, which joins with " w/". A repeat is "N × inner"; the inner is parenthesised unless it is one step or one step followed by a recovery.',
      'danielsPoints: sum over intensities of (byIntensity.durationSec / 60) * points-per-minute (E 0.2, M 0.4, T 0.6, I 1.0, R 1.5, jog 0.2, walk 0, rest 0; DRF4 Figure 4.5 also lists 10K 0.8 and FR 2.0), Number(toFixed(1)).',
      'withSteps: the session with steps set and targetDistanceM/targetDurationSec = sessionTotals(steps).',
      'thresholdFromSession: thresholdSpeedMps when > 0, else thresholdSpeedFromVdot(vdot) when vdot > 0, else the legacy 1000 / targetPaceSecPerKm / paceIf(type), else 3.0.',
      'applyHeatToWorkout with steps: warm -> every paceRange bound becomes round(x * (1 + pct/100)) and the targets are recomputed with withSteps (targetPaceSecPerKm is still round(base * (1 + pct/100))). notRecommended -> as heat.json, steps are removed too; vdot/thresholdSpeedMps are carried onto the swapped easy session.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// daniels-adjust.json (PLAN-002)
// ---------------------------------------------------------------------------

function danielsAdjustFile(): GoldenFile {
  const cases: GoldenCase[] = [];

  // Table 9.1: every book row in both columns, the floors, and a fractional day.
  for (const days of [0, 5, 6, 7, 10, 14, 21, 28, 35, 42, 49, 56, 63, 70, 71, 72, 100, 42.9]) {
    for (const crossTraining of [false, true]) {
      run(
        cases,
        `${days} days off, ${crossTraining ? 'with' : 'no'} cross-training`,
        'detrainingFactor',
        { days, options: { crossTraining } },
        (i) => detrainingFactor(i.days, i.options),
      );
    }
  }

  const weights: Array<[string, number, number, number]> = [
    ['book example: 50 * 60 / 63.1', 50, 60, 63.1],
    ['lost weight', 45, 70, 67.5],
    ['unchanged', 52.3, 61, 61],
  ];
  for (const [name, vdot, preBreakKg, currentKg] of weights) {
    run(cases, name, 'weightAdjustedVdot', { vdot, preBreakKg, currentKg }, (i) =>
      weightAdjustedVdot(i.vdot, i.preBreakKg, i.currentKg),
    );
  }

  // Table 9.2: each category edge, the book example (6 weeks, 60 mi/week) and the long-break caps.
  const returns: Array<[string, number, number]> = [
    ['no break', 0, 50],
    ['3 days off', 3, 50],
    ['5 days off', 5, 64],
    ['6 days off: 3 + 3', 6, 50],
    ['7 days off: odd split', 7, 50],
    ['28 days off: 14 + 14', 28, 80],
    ['29 days off: 9 + 10 + 10', 29, 80],
    ['book example: 42 days off, 60 mi/week', 42, 60 * 1.609344],
    ['56 days off: 18 + 19 + 19', 56, 80],
    ['57 days off: five 3-week blocks under the caps', 57, 60],
    ['120 days off: five 3-week blocks at the caps', 120, 200],
  ];
  for (const [name, breakDays, preBreakWeeklyKm] of returns) {
    run(cases, name, 'returnToRunPlan', { breakDays, preBreakWeeklyKm }, (i) =>
      returnToRunPlan(i.breakDays, i.preBreakWeeklyKm),
    );
  }

  for (const [name, distanceM] of [
    ['800 m', 800],
    ['5k', 5000],
    ['10k', 10000],
    ['15k', 15000],
    ['half marathon', 21097.5],
    ['marathon', 42195],
  ] as const) {
    run(cases, name, 'easyDaysAfterRace', { distanceM }, (i) => easyDaysAfterRace(i.distanceM));
  }
  for (const important of [false, true]) {
    run(
      cases,
      important ? 'important race' : 'ordinary race',
      'easyDaysBeforeRace',
      { options: { important } },
      (i) => easyDaysBeforeRace(i.options),
    );
  }

  // Table 6.1: every cell, interpolation, the 750 m ramp, the clamp, extrapolation, short races.
  for (const altitudeM of [1000, 1500, 2000, 2250]) {
    for (const min of [5, 10, 20, 30]) {
      run(
        cases,
        `Table 6.1: ${altitudeM} m, ${min} min`,
        'altitudeRaceAdjustmentSec',
        { raceSec: min * 60, altitudeM, options: {} },
        (i) => altitudeRaceAdjustmentSec(i.raceSec, i.altitudeM, i.options),
      );
    }
  }
  const altitudes: Array<[string, number, number, { distanceM?: number }]> = [
    ['interpolated: 1750 m, 15 min', 900, 1750, {}],
    ['interpolated: 1250 m, 10 min', 600, 1250, {}],
    ['sea level -> 0', 1200, 0, {}],
    ['750 m -> 0', 1200, 750, {}],
    ['875 m: halfway up the ramp to 1000 m', 1200, 875, {}],
    ['3000 m clamps to 2250 m (outsideSource)', 1200, 3000, {}],
    ['marathon at 2000 m (extrapolated past 30 min)', 3 * 3600, 2000, { distanceM: 42195 }],
    ['2:30 race at 2000 m (below 5 min)', 150, 2000, {}],
    ['800 m race is not slowed', 120, 2250, { distanceM: 800 }],
    ['1500 m race at 2250 m', 240, 2250, { distanceM: 1500 }],
  ];
  for (const [name, raceSec, altitudeM, options] of altitudes) {
    run(cases, name, 'altitudeRaceAdjustmentSec', { raceSec, altitudeM, options }, (i) =>
      altitudeRaceAdjustmentSec(i.raceSec, i.altitudeM, i.options),
    );
  }

  const paces = { E: 330, L: 330, M: 290, T: 270, I: 248, R: 230 };
  for (const altitudeM of [0, 750, 1425, 2100, 2250, 2600]) {
    run(
      cases,
      `training paces at ${altitudeM} m`,
      'altitudeTrainingPaceAdjust',
      { paces, altitudeM },
      (i) => altitudeTrainingPaceAdjust(i.paces, i.altitudeM),
    );
  }
  run(
    cases,
    'only T given',
    'altitudeTrainingPaceAdjust',
    { paces: { T: 270 }, altitudeM: 2000 },
    (i) => altitudeTrainingPaceAdjust(i.paces, i.altitudeM),
  );

  const conditions: Array<[string, number, Record<string, number>]> = [
    ['no conditions', 50, {}],
    ['5k at 2000 m', 50, { altitudeM: 2000, distanceM: 5000 }],
    ['10k (default distance) at 1600 m', 45, { altitudeM: 1600 }],
    ['below 750 m: no altitude cost', 50, { altitudeM: 500 }],
    ['800 m at altitude: no cost', 60, { altitudeM: 2000, distanceM: 800 }],
    ['temperature only: heat not applied', 50, { tempC: 30 }],
    ['hot marathon', 50, { tempC: 30, dewPointC: 20, distanceM: 42195 }],
    ['cool: no heat cost', 50, { tempC: 10, dewPointC: 5 }],
    ['too hot: beyond the heat table', 50, { tempC: 40, dewPointC: 30 }],
    ['altitude and heat', 45, { altitudeM: 1800, tempC: 28, dewPointC: 18 }],
  ];
  for (const [name, raw, cond] of conditions) {
    run(cases, name, 'normalizeVdotForConditions', { raw, conditions: cond }, (i) =>
      normalizeVdotForConditions(i.raw, i.conditions),
    );
  }

  const src = 'packages/core/src/science/daniels-adjust.ts';
  return {
    file: 'daniels-adjust.json',
    description:
      "Daniels adjustment tables (PLAN-002, Daniels' Running Formula 4th ed.): VDOT after a break (Table 9.1), load on return (Table 9.2), easy days around races, altitude race and training-pace adjustments (Table 6.1), and VDOT normalised for conditions.",
    functions: {
      detrainingFactor: src,
      weightAdjustedVdot: src,
      returnToRunPlan: src,
      easyDaysAfterRace: src,
      easyDaysBeforeRace: src,
      altitudeRaceAdjustmentSec: src,
      altitudeTrainingPaceAdjust: src,
      normalizeVdotForConditions: src,
    },
    notes: [
      'detrainingFactor: d = floor(days); d <= 5 -> 1. Without cross-training max(800, 1000 - 3(d - 5)) / 1000; with it max(900, floor((10000 - 15(d - 5)) / 10)) / 1000 (integer arithmetic, exact).',
      'returnToRunPlan: d = floor(breakDays). 0 -> no phases; 1-5 -> 5 days at 1; 6-28 -> floor(d/2) at 0.5 then the rest at 0.75; 29-56 -> a = floor(d/3), b = floor((d-a)/2), c = d-a-b at 1/3, 0.5, 0.75 (last with strides); > 56 -> five 21-day blocks at 1/3, 0.5, 0.7, 0.85, 1 capped at 48/64/97/121/145 km. weeklyKm = min(fraction * preBreakWeeklyKm, cap).',
      'easyDaysAfterRace = Math.round(distanceM / 3000) (JS rounding: halves up). easyDaysBeforeRace: 2, or 3 when important.',
      'altitudeRaceAdjustmentSec: t = raceSec/60; row(t) = t < 5 ? at5 * t/5 : at5 + rate(t - 5) with rows 1000 (1.5, 0.55), 1500 (3.75, 1.75), 2000 (6, 3), 2250 (7.75, 3.55). 0 when distanceM <= 800 or altitude <= 750; 750-1000 m scales the 1000 m row linearly from 0; linear between rows; altitude clamped to 2250 (outsideSource = altitude > 2250); extrapolated = t < 5 or t > 30.',
      'altitudeTrainingPaceAdjust: scale = clamp((alt - 750) / (2100 - 750), 0, 1); I += 8.75 * scale, T += 9 * scale s/km; E, L, M, R unchanged; only the given keys are returned.',
      'normalizeVdotForConditions: raceSec = predictRaceTimeSec(raw, distanceM ?? 10000). Altitude: sea-level time by fixed point s = raceSec - added(s) (start s = raceSec, stop when |change| < 1e-9, max 50 steps). Heat only with tempC and dewPointC: neutral = s / (1 + pct/100) from heatAdjustmentPct; notRecommended -> not applied. normalized = vdotFromEffort(distanceM, final s) when any adjustment applied, else raw. Notes are part of the contract.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// workouts.json (PLAN-011)
// ---------------------------------------------------------------------------

function workoutsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const build = (name: string, id: string, options: Parameters<typeof danielsWorkout>[1]) =>
    run(cases, name, 'danielsWorkout', { id, options }, (i) => danielsWorkout(i.id, i.options));

  // Every library id at VDOT 50, metric, at its bracket's lower bound.
  for (const id of DANIELS_WORKOUT_IDS) {
    const weeklyKm = DANIELS_WORKOUTS[id].bracket.minKm;
    run(cases, `${id} at VDOT 50`, 'danielsWorkoutOffered', { id, vdot: 50 }, (i) =>
      danielsWorkoutOffered(i.id, i.vdot),
    );
    if (danielsWorkoutOffered(id, 50)) build(`${id} at VDOT 50`, id, { vdot: 50, weeklyKm });
  }

  // Ranges: lower count below the bracket midpoint, else the upper.
  build('T-B1 below the midpoint -> 5 reps', 'T-B1', { vdot: 50, weeklyKm: 66 });
  build('T-B1 at the midpoint -> 6 reps', 'T-B1', { vdot: 50, weeklyKm: 90 });
  build('I-E1 above an open-ended bracket -> 8 reps', 'I-E1', { vdot: 60, weeklyKm: 160 });
  build('STRIDES upper ranges', 'STRIDES', { vdot: 40, weeklyKm: 50 });
  build('COMBO-TLT 60 min E', 'COMBO-TLT', { vdot: 55, weeklyKm: 120 });

  // Bout limits and units.
  build('I-D1 at VDOT 35 -> H reps', 'I-D1', { vdot: 35, weeklyKm: 80 });
  build('I-D3 at VDOT 50 -> 5 min H', 'I-D3', { vdot: 50, weeklyKm: 80 });
  build('I-D3 at VDOT 70 -> mile reps', 'I-D3', { vdot: 70, weeklyKm: 80 });
  build('I-C4 at VDOT 46 -> 1200 m over 5:00 at the step pace', 'I-C4', {
    vdot: 46,
    weeklyKm: 70,
  });
  build('R-D7 at VDOT 60 (offered)', 'R-D7', { vdot: 60, weeklyKm: 90 });
  build('COMBO-SPLITM imperial', 'COMBO-SPLITM', { vdot: 50, weeklyKm: 120, units: 'imperial' });
  build('COMBO-MT imperial', 'COMBO-MT', { vdot: 45, weeklyKm: 60, units: 'imperial' });
  build('VDOT above the table -> clamped', 'T-A1', { vdot: 92, weeklyKm: 40 });
  for (const [pace, distanceM, vdot] of [
    ['I', 1000, 35],
    ['I', 1000, 37],
    ['I', 800, 30],
    ['I', 1200, 46],
    ['R', 600, 45],
    ['R', 600, 56],
    ['R', 400, 33],
    ['R', 300, 30],
  ] as const) {
    run(
      cases,
      `${distanceM} m ${pace} at VDOT ${vdot}`,
      'breaksBoutLimit',
      { pace, distanceM, vdot },
      (i) => breaksBoutLimit(i.pace, i.distanceM, i.vdot),
    );
  }
  for (const [family, weeklyKm, vdot] of [
    ['M', 120, undefined],
    ['T', 50, undefined],
    ['T', 90, undefined],
    ['I', 73, undefined],
    ['I', 200, undefined],
    ['R', 90, undefined],
    ['R', 90, 45],
    ['combo', 100, undefined],
    ['strides', 0, undefined],
  ] as const) {
    const options = vdot === undefined ? {} : { vdot };
    run(
      cases,
      `${family} at ${weeklyKm} km${vdot === undefined ? '' : ` VDOT ${vdot}`}`,
      'workoutsFor',
      { family, weeklyKm, options },
      (i) => workoutsFor(i.family, i.weeklyKm, i.options),
    );
  }

  return {
    file: 'workouts.json',
    description:
      "Deterministic Daniels workout library (PLAN-011) from Daniels' Running Formula 4th ed. ch. 4, Tables 4.1-4.4 plus combinations and strides (not ported to Kotlin yet).",
    functions: {
      danielsWorkout: 'packages/core/src/coach/workouts.ts',
      danielsWorkoutOffered: 'packages/core/src/coach/workouts.ts',
      breaksBoutLimit: 'packages/core/src/coach/workouts.ts',
      workoutsFor: 'packages/core/src/coach/workouts.ts',
    },
    notes: [
      'The library (DANIELS_WORKOUTS) is a fixed table of templates; the port copies it entry by entry. Each case input is the library id plus the options.',
      'Paces: danielsPaces(vdot) (clamped to 20-85), Math.round of secPerKm. E steps and jog recoveries use paceRange { fast: E fast, slow: E slow }; M/T/I/R steps use fast = slow = that pace.',
      'Warm-up (entries with warmup: true): 10 min E + 4 × (20 s R + 40 s jog), then the template, then 10 min E cool-down.',
      'Ranges [lo, hi] (rep counts, minutes, seconds) resolve to lo when weeklyKm < (bracket.minKm + bracket.maxKm) / 2, else hi.',
      'Distances: m as-is; mi = n × 1609.344 in both unit systems; roadMi = n × 1609.344 in imperial, round(n × 1.609344 × 2) / 2 km in metric.',
      'breaksBoutLimit(pace, d, vdot): true when Table 5.2 leaves the split blank (I 1000 < 37, I 1200 < 46, I mile < 66, R 400 < 34, R 600 < 56, R 800 < 77), or when round(d × round(secPerKm) / 1000) exceeds 300 s (I) / 120 s (R).',
      'An I distance rep that breaks the limit becomes durationSec = min(300, max(240, floor(d × pace / 1000 / 60) × 60)) with note "H: <d> m exceeds the I bout limit"; time-based I reps carry note "H". A session with an R distance rep that breaks the limit is not offered (danielsWorkout throws).',
      'Output: withSteps(session, steps) where session = { type, label, title, description: describeSteps(steps, units), targetPaceSecPerKm (E: round((fast + slow) / 2), else the label pace), rationale, vdot, thresholdSpeedMps: thresholdSpeedFromVdot(vdot), libraryId, source }.',
      'workoutsFor: ids of the family with minKm <= weeklyKm and (weeklyKm < maxKm or openEnded), in catalogue order; with options.vdot, offered ones only.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// taper.json (PLAN-022)
// ---------------------------------------------------------------------------

/**
 * A training block for the taper cases: Daniels phases, `weekTemplate` days,
 * E days and long runs that grow 10% every 3 weeks (the long run held to 40%
 * of the week), a recovery week every 4th week before the last 3, and Q slots
 * filled with legacy sessions (library steps are pinned by cutQualitySession),
 * then held to Daniels' caps (repairDanielsCaps on a Daniels plan).
 */
function taperBlock(o: {
  weeks: number;
  distance: RaceDistance;
  vdot: number;
  runDaysPerWeek?: number;
  easyMin?: number;
  longMin?: number;
}): PlanWeek[] {
  const threshold = thresholdSpeedFromVdot(o.vdot);
  const qType: Record<string, WorkoutType> = {
    Q1: 'threshold',
    Q2: 'interval',
    Q3: 'repetition',
  };
  const weeks: PlanWeek[] = allocateDanielsPhases(o.weeks).weeks.map((danielsPhase, i) => {
    const w = i + 1;
    const step = 1 + 0.1 * Math.floor(i / 3);
    const recovery = w % 4 === 0 && w <= o.weeks - 3;
    const scale = recovery ? 0.65 : 1;
    const t = weekTemplate({ runDaysPerWeek: o.runDaysPerWeek ?? 5 }, danielsPhase, o.distance);
    const days: PlanDay[] = t.days.map((d) => {
      const date = addDays('2027-01-04', i * 7 + d.day - 1);
      // Rest days carry no session (smaller golden; the taper ignores them).
      if (d.slot === 'L' || d.slot === 'rest') return { day: d.day, date, sessions: [] };
      const s =
        d.slot === 'E' || d.slot === 'E+strides'
          ? makeSession('easy', (o.easyMin ?? 40) * step * scale, threshold, { date })
          : makeSession(qType[d.slot] as WorkoutType, 50 * scale, threshold, { date });
      return { day: d.day, date, sessions: [s] };
    });
    const otherMin = days.reduce((a, d) => a + (d.sessions[0]?.targetDurationSec ?? 0) / 60, 0);
    const longMin = Math.min(140, (o.longMin ?? 70) * step * scale, (0.4 / 0.6) * otherMin);
    for (const d of days) {
      if (t.days.find((x) => x.day === d.day)?.slot === 'L') {
        d.sessions.push(makeSession('long', longMin, threshold, { date: d.date }));
      }
    }
    return {
      weekNumber: w,
      phase: recovery ? 'recovery' : danielsToPlanPhase(danielsPhase),
      danielsPhase,
      focus: `Block week ${w}`,
      days,
    };
  });
  // Held to Daniels' caps, as the Daniels planner's blocks are.
  return repairDanielsCaps({
    id: 'block',
    createdAt: '2026-12-09T00:00:00Z',
    methodology: 'daniels',
    goal: { distance: o.distance },
    startDate: '2027-01-04',
    weeks,
  }).plan.weeks;
}

const TAPER_PROSE = new Set(['description', 'rationale', 'title', 'focus']);
const TAPER_DROPPED = new Set(['targetHrZone', 'source', 'date']);

/**
 * The taper golden pins numbers, not prose: every `description`,
 * `rationale`, `title` and `focus` is blanked, and `targetHrZone`, `source`
 * and dates are dropped (all optional; no taper number reads them; race-day
 * dates are pinned by the goalRaceSession cases).
 */
function noProse<T>(x: T): T {
  return JSON.parse(
    JSON.stringify(x, (k, v) => (TAPER_PROSE.has(k) ? '' : TAPER_DROPPED.has(k) ? undefined : v)),
  ) as T;
}

/**
 * applyTaper output as pinned: the summary, and per week its totals and one
 * row per session, [day, type, label, targetDistanceM, targetDurationSec,
 * targetPaceSecPerKm, targetTss] (null when absent), plus the steps of
 * sessions that have them. raceWeek is pinned by its own cases.
 */
function taperProjection(r: ReturnType<typeof applyTaper>) {
  return {
    summary: r.summary,
    weeks: r.weeks.map((w) => ({
      ...taperRows([w])[0],
      targetDistanceKm: w.targetDistanceKm,
      targetTss: w.targetTss,
      steps: w.days.flatMap((d) =>
        d.sessions.flatMap((x) => (x.steps ? [{ day: d.day, steps: x.steps }] : [])),
      ),
    })),
  };
}

type TaperRow = [
  number,
  WorkoutType,
  string | null,
  number | null,
  number | null,
  number | null,
  number | null,
];
interface TaperRowWeek {
  weekNumber: number;
  phase: PlanPhase;
  danielsPhase: PlanWeek['danielsPhase'] | null;
  sessions: TaperRow[];
}

/** Weeks as compact rows: one [day, type, label, m, s, s/km, tss] per session. */
function taperRows(weeks: readonly PlanWeek[]): TaperRowWeek[] {
  return weeks.map((w) => ({
    weekNumber: w.weekNumber,
    phase: w.phase,
    danielsPhase: w.danielsPhase ?? null,
    sessions: w.days.flatMap((d) =>
      d.sessions.map(
        (x): TaperRow => [
          d.day,
          x.type,
          x.label ?? null,
          x.targetDistanceM ?? null,
          x.targetDurationSec ?? null,
          x.targetPaceSecPerKm ?? null,
          x.targetTss ?? null,
        ],
      ),
    ),
  }));
}

/** Rebuild PlanWeeks from rows: days 1-7, prose blank, absent fields left out. */
function fromTaperRows(rows: readonly TaperRowWeek[]): PlanWeek[] {
  return rows.map((w) => ({
    weekNumber: w.weekNumber,
    phase: w.phase,
    ...(w.danielsPhase ? { danielsPhase: w.danielsPhase } : {}),
    focus: '',
    days: [1, 2, 3, 4, 5, 6, 7].map((day) => ({
      day,
      sessions: w.sessions
        .filter((r) => r[0] === day)
        .map(([, type, label, m, sec, pace, tss]) => ({
          type,
          ...(label ? { label: label as WorkoutSuggestion['label'] } : {}),
          title: '',
          description: '',
          rationale: '',
          ...(m !== null ? { targetDistanceM: m } : {}),
          ...(sec !== null ? { targetDurationSec: sec } : {}),
          ...(pace !== null ? { targetPaceSecPerKm: pace } : {}),
          ...(tss !== null ? { targetTss: tss } : {}),
        })),
    })),
  }));
}

type TaperCase = [
  string,
  Parameters<typeof taperBlock>[0],
  Omit<Parameters<typeof applyTaper>[1], 'blockWeeks'>,
];

function taperFile(): GoldenFile {
  const cases: GoldenCase[] = [];

  const distances: Array<RaceDistance | number> = [
    '5k',
    '10k',
    'half',
    'marathon',
    'custom',
    8000,
    15_000,
    25_000,
    42_195,
  ];
  for (const distance of distances) {
    run(cases, `class ${distance}`, 'taperDistanceClass', { distance }, (i) =>
      taperDistanceClass(i.distance),
    );
    for (const blockWeeks of [1, 2, 11, 12, 24]) {
      run(
        cases,
        `${distance}, ${blockWeeks}-week block`,
        'taperLengthDays',
        { distance, blockWeeks },
        (i) => taperLengthDays(i.distance, i.blockWeeks),
      );
    }
  }
  for (const lengthDays of [1, 3, 7, 10, 14, 21]) {
    run(cases, `${lengthDays} days`, 'taperWeekCuts', { lengthDays }, (i) =>
      taperWeekCuts(i.lengthDays),
    );
  }
  for (const distance of ['5k', '10k', 'half', 'marathon'] as const) {
    for (const importance of ['goal', 'ordinary'] as const) {
      run(cases, `${distance} ${importance}`, 'raceWeek', { distance, importance }, (i) =>
        raceWeek(i.distance, i.importance),
      );
    }
  }
  const races: Array<[string, Parameters<typeof goalRaceSession>[0]]> = [
    ['10k at goal pace', { distanceM: 10_000, goalTimeSec: 2400, vdot: 50, date: '2027-03-14' }],
    ['half at the predicted pace', { distanceM: 21_097, vdot: 48, name: 'City Half' }],
    [
      'marathon at goal pace (label M)',
      { distanceM: 42_195, goalTimeSec: 11_400, vdot: 52, marathon: true },
    ],
  ];
  for (const [name, o] of races) {
    run(cases, name, 'goalRaceSession', { o }, (i) => goalRaceSession(i.o));
  }

  const quality: Array<[string, WorkoutSuggestion, number]> = [
    ['T-B1: 5 reps -> 3 (40%)', danielsWorkout('T-B1', { vdot: 50, weeklyKm: 66 }), 0.4],
    [
      'T-B3: 3 reps, 50% -> 2 shorter reps',
      danielsWorkout('T-B3', { vdot: 50, weeklyKm: 90 }),
      0.5,
    ],
    ['I-B2: 5 × 3 min H, 45%', danielsWorkout('I-B2', { vdot: 55, weeklyKm: 60 }), 0.45],
    ['partial week (17%)', danielsWorkout('T-B3', { vdot: 50, weeklyKm: 90 }), (0.4 * 3) / 7],
    ['legacy threshold, 50%', makeSession('threshold', 50, 3.6), 0.5],
  ];
  for (const [name, session, q] of quality) {
    run(cases, name, 'cutQualitySession', { session: noProse(session), q }, (i) =>
      noProse(cutQualitySession(i.session, i.q)),
    );
  }

  // One case per distance and taper length (the marathon both sides of the
  // 12-week cutoff), a low-volume block where the 10-min floors bind, and race
  // day at goal pace vs the VDOT-predicted pace. Breadth is in the property test.
  const tapers: TaperCase[] = [
    [
      '5k, 8 weeks: 7 days, race at goal pace',
      { weeks: 8, distance: '5k', vdot: 50 },
      { distance: '5k', goalTimeSec: 1200 },
    ],
    [
      '10k, 10 weeks: 10 days, 90-min long-run cap, predicted pace',
      { weeks: 10, distance: '10k', vdot: 55, runDaysPerWeek: 6, easyMin: 65, longMin: 120 },
      { distance: '10k' },
    ],
    [
      'half, 12 weeks: 14 days, predicted pace',
      { weeks: 12, distance: 'half', vdot: 50 },
      { distance: 'half' },
    ],
    [
      'marathon, 11 weeks: 14 days',
      { weeks: 11, distance: 'marathon', vdot: 45 },
      { distance: 'marathon' },
    ],
    [
      'marathon, 12 weeks: 21 days, race at goal pace',
      { weeks: 12, distance: 'marathon', vdot: 50 },
      { distance: 'marathon', goalTimeSec: 11_700 },
    ],
    [
      'half, 3 runs a week, low volume: the 10-min floors bind',
      { weeks: 10, distance: 'half', vdot: 35, runDaysPerWeek: 3, easyMin: 25, longMin: 40 },
      { distance: 'half' },
    ],
    // #1163: the race week around the days the athlete cannot run.
    [
      '10k, the race-week Q day unavailable: the Q moves a day earlier',
      { weeks: 8, distance: '10k', vdot: 50 },
      { distance: '10k', unavailableDays: [3] },
    ],
    [
      'half, days 2-4 unavailable: no Q, a rest day becomes an easy run',
      { weeks: 10, distance: 'half', vdot: 50 },
      { distance: 'half', unavailableDays: [2, 3, 4] },
    ],
    [
      'half, days 3-5 unavailable: no Q the day after the long run',
      { weeks: 10, distance: 'half', vdot: 50 },
      { distance: 'half', unavailableDays: [3, 4, 5] },
    ],
    [
      '5k, days 1, 2 and 5 unavailable: the runs left grow only to the taper floor',
      { weeks: 8, distance: '5k', vdot: 50 },
      { distance: '5k', unavailableDays: [1, 2, 5] },
    ],
    [
      'marathon, four days unavailable: one easy run stays on such a day',
      { weeks: 12, distance: 'marathon', vdot: 50 },
      { distance: 'marathon', unavailableDays: [1, 2, 3, 4] },
    ],
  ];
  // Only the reference weeks and the taper weeks go in.
  const tail = (o: Omit<TaperCase[2], 'blockWeeks'>, weeks: number) =>
    TAPER_REFERENCE_WEEKS + Math.ceil(taperLengthDays(o.distanceM ?? o.distance, weeks) / 7);
  for (const [name, block, o] of tapers) {
    const weeks = taperRows(taperBlock(block).slice(-tail(o, block.weeks)));
    const options = { ...o, blockWeeks: block.weeks };
    run(cases, name, 'applyTaper', { weeks, o: options }, (i) =>
      taperProjection(applyTaper(fromTaperRows(i.weeks), i.o)),
    );
  }

  const fiveK = applyTaper(taperBlock({ weeks: 8, distance: '5k', vdot: 50 }).slice(-2), {
    distance: '5k',
    blockWeeks: 8,
  });
  const fiveKRows = taperRows(fiveK.weeks);
  run(
    cases,
    'tapered 5k, measured back',
    'taperSummaryOf',
    { weeks: fiveKRows, o: { distance: '5k' as RaceDistance, blockWeeks: 8 } },
    (i) => taperSummaryOf(fromTaperRows(i.weeks), i.o),
  );
  const s = applyTaper(taperBlock({ weeks: 12, distance: 'half', vdot: 50 }).slice(-4), {
    distance: 'half',
    blockWeeks: 12,
  }).summary;
  const [w1, w2] = s.weeks as [TaperSummaryWeek, TaperSummaryWeek];
  const summaries: Array<[string, TaperSummary]> = [
    ['Daniels half taper passes', s],
    ['mean cut 29% fails', { ...s, meanCut: 0.29 }],
    ['mean cut 30% passes', { ...s, meanCut: 0.3 }],
    ['mean cut 71% fails', { ...s, meanCut: 0.71 }],
    ['22 days fails', { ...s, lengthDays: 22 }],
    ['flat second week fails', { ...s, weeks: [w1, { ...w2, volumeKm: w1.volumeKm }] }],
    ['rebound over the pre-taper week fails', { ...s, preTaperKm: w1.volumeKm - 1 }],
    ['no taper weeks', { ...s, weeks: [] }],
  ];
  for (const [name, t] of summaries) {
    run(cases, name, 'validateTaper', { t }, (i) => validateTaper(i.t));
  }

  const fullVolume = taperRows(
    taperBlock({ weeks: 8, distance: '5k', vdot: 50 })
      .slice(-2)
      .map((w, i) => (i >= 1 ? { ...w, phase: 'taper' as const } : w)),
  );
  const plans: Array<[string, Omit<TrainingPlan, 'weeks'> & { weeks: TaperRowWeek[] }]> = [
    [
      'tapered 5k passes',
      {
        id: 'taper-5k',
        createdAt: '2026-12-09T00:00:00Z',
        goal: { distance: '5k' },
        startDate: '2027-01-04',
        weeks: fiveKRows,
      },
    ],
    [
      'full-volume "taper" fails',
      {
        id: 'taper-flat',
        createdAt: '2026-12-09T00:00:00Z',
        goal: { distance: '5k' },
        startDate: '2027-01-04',
        weeks: fullVolume,
      },
    ],
  ];
  for (const [name, p] of plans) {
    run(cases, name, 'validateDanielsTaper', { plan: p }, (i) =>
      validateDanielsTaper({ ...i.plan, weeks: fromTaperRows(i.plan.weeks) }),
    );
  }

  return {
    file: 'taper.json',
    description:
      'Distance-specific progressive taper and Daniels race week (PLAN-022): Bosquet 2007 volume cuts with intensity kept, DRF4 ch. 13/15/16 race weeks, and the taper guardrail (not ported to Kotlin yet).',
    functions: {
      taperDistanceClass: 'packages/core/src/coach/taper.ts',
      taperLengthDays: 'packages/core/src/coach/taper.ts',
      taperWeekCuts: 'packages/core/src/coach/taper.ts',
      raceWeek: 'packages/core/src/coach/taper.ts',
      goalRaceSession: 'packages/core/src/coach/taper.ts',
      cutQualitySession: 'packages/core/src/coach/taper.ts',
      applyTaper: 'packages/core/src/coach/taper.ts',
      taperSummaryOf: 'packages/core/src/coach/taper.ts',
      validateTaper: 'packages/core/src/coach/guardrail-taper.ts',
      validateDanielsTaper: 'packages/core/src/coach/guardrail-taper.ts',
    },
    notes: [
      'Length: 5k 7, 10k 10, half 14 days; marathon 21 when blockWeeks >= 12 else 14; min(that, 21, 7 × blockWeeks). Custom metres: <= 7500 5k, < 15000 10k, <= 30000 half, else marathon; "custom" without metres is 10 km.',
      'Weekly cuts by taper weeks (ceil(lengthDays / 7)): 1 [0.5], 2 [0.4, 0.6], 3 [0.25, 0.45, 0.6]; a partial first week (taperDays = lengthDays - 7 × (n - 1)) applies weekCut = cut × taperDays / 7 to the whole week.',
      'Reference volume: mean of the last 2 weeks before the taper whose phase is not recovery/taper (km = sum of targetDistanceM, race excluded); week target = min(reference × (1 - weekCut), previous week × 0.95).',
      'Taper weeks: quality sessions (tempo/threshold/interval/repetition) lose q = clamp(cut, 0.4, 0.6) × taperDays / 7 of their work (cutQualitySession; stride blocks of R reps <= 30 s are kept); other runs share the remaining budget with one factor in [10 min floor, 1], each run <= 40% of the week minutes, a 5k/10k goal race caps L at 90 min in the last 4 weeks; then if a quality session is > 44% of the week minutes the other runs are water-filled up (each <= that session).; the long run is also held to Daniels long-run cap for the target week (danielsVolumeCaps(targetM).longM, 150 min, 5 m margin). Every taper week (and a week the 90-min cap shortened) then goes through capToDaniels: trimSessionToCaps on each structured session and the long-run cap against the actual week (race included), re-derived up to 12 passes',
      'Race week (raceWeek days 1-6 out): runs besides the race <= max(3, normal runs), shortest E dropped first; the Q is 2 mi E + reps + 1 mi E (T pace and E range from danielsPaces, whole s/km), reps dropped while its distance > 50% of the target, then E warm-up/cool-down scaled (>= 25%); E days share the budget by their minutes (marathon: factor <= 1), the half L is 2/3 of the longest reference long run (factor 1 unless the 40% share binds), floors 10 min; marathon -7 makes the previous week day 7 an easy run of min(its minutes, 90).',
      'Race day: makeSession("race", t / 60, distanceM / t) with t = goalTimeSec or predictRaceTimeSec(vdot, distanceM), label removed (M for the marathon), targetDistanceM = round(distanceM), vdot clamped to 20-85, thresholdSpeedMps from vdot.',
      'meanCut = sum(reference - volume) / (reference × lengthDays / 7). Guardrail errors: daniels.taper_cut (meanCut < 0.30 or > 0.70), daniels.taper_length (> 21 days), daniels.taper_shape (a week not below the one before; the first against the pre-taper week). validateDanielsTaper on a plan with no pre-taper week only checks the length.',
      'Weeks are given as rows: { weekNumber, phase, danielsPhase, sessions: [[day, type, label, targetDistanceM, targetDurationSec, targetPaceSecPerKm, targetTss]] } (null when absent). The function input is rebuilt from them (fromTaperRows): days 1-7, focus/title/description/rationale "", no dates, absent fields left out. cutQualitySession inputs/outputs blank description, rationale, title and drop targetHrZone, source and date. applyTaper output is projected: { summary, weeks: [{ weekNumber, phase, danielsPhase, targetDistanceKm, targetTss, sessions: [[day, type, label, targetDistanceM, targetDurationSec, targetPaceSecPerKm, targetTss]], steps: [{ day, steps }] }] } (raceWeek is pinned by its own cases). Rest days in the input blocks have no session, and the blocks are held to Daniels caps (repairDanielsCaps on a Daniels plan).',
      'applyTaper inputs are the last TAPER_REFERENCE_WEEKS (2) + ceil(taper days / 7) weeks of a block built from weekTemplate; blockWeeks is the full block length.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// vdot-resolver.json (PLAN-003)
// ---------------------------------------------------------------------------

function vdotResolverFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = '2026-07-09';
  const ago = (d: number) => addDays(asOf, -d);
  const race = (
    id: string,
    daysAgo: number,
    distance: number,
    movingTime: number,
    vdot: number,
  ) => ({
    activityId: id,
    date: ago(daysAgo),
    distance,
    movingTime,
    vdot,
    isRace: true,
  });
  const tt = (
    daysAgo: number,
    distanceM: number,
    timeSec: number,
    over: Record<string, number> = {},
  ) => ({
    id: `tt-${ago(daysAgo)}-${distanceM}m-${timeSec}s`,
    date: ago(daysAgo),
    distanceM,
    timeSec,
    ...over,
  });
  const days = (from: number, to: number) => {
    const out: Array<{ date: string; durationSec: number }> = [];
    for (let d = from; d >= to; d--) out.push({ date: ago(d), durationSec: 2400 });
    return out;
  };

  for (const ageDays of [0, 56, 57, 112, 113]) {
    run(cases, `freshness at ${ageDays} days`, 'vdotFreshness', { ageDays }, (i) =>
      vdotFreshness(i.ageDays),
    );
  }

  const gaps: Array<[string, ReturnType<typeof days>, string | null]> = [
    ['21 days off before today', days(45, 22), ago(40)],
    ['break before the source does not count', [...days(60, 51), ...days(40, 0)], ago(40)],
    ['ongoing gap, no source date', days(60, 22), null],
    ['trained today: no ongoing gap', days(10, 0), null],
    ['empty series', [], ago(10)],
  ];
  for (const [name, dailyLoads, fromKey] of gaps) {
    run(cases, name, 'longestTrainingGapDays', { dailyLoads, fromKey, asOf }, (i) =>
      longestTrainingGapDays(i.dailyLoads, i.fromKey, i.asOf),
    );
  }

  const resolve: Array<[string, Parameters<typeof resolveCurrentVdot>[0]]> = [
    [
      'newest vs highest: the higher in-window race wins',
      { asOf, races: [race('new', 10, 10_000, 2700, 45.3), race('old', 40, 10_000, 2520, 49.2)] },
    ],
    [
      'marathon goal: a 10k beats a faster 5k',
      {
        asOf,
        goalDistanceM: 42_195,
        races: [race('5k', 20, 5000, 1140, 52.4), race('10k', 30, 10_000, 2520, 49.2)],
      },
    ],
    ['stale race (80 days)', { asOf, races: [race('r', 80, 10_000, 2520, 49.2)] }],
    [
      'expired race beats the training estimate, conservative',
      { asOf, races: [race('r', 150, 10_000, 2520, 49.2)], trainingVdot: 44 },
    ],
    [
      'dated profile beats an expired race',
      {
        asOf,
        races: [race('old', 150, 10_000, 2400, 51.9)],
        profile: { vdot: 47, updatedAt: `${ago(20)}T08:00:00Z` },
      },
    ],
    [
      'time trial below an in-window race is ignored',
      { asOf, races: [race('r', 20, 10_000, 2520, 49.2)], timeTrials: [tt(5, 5000, 1300)] },
    ],
    [
      'time trial above an in-window race wins',
      { asOf, races: [race('r', 20, 10_000, 2700, 45.3)], timeTrials: [tt(5, 5000, 1170)] },
    ],
    [
      '3.4-min effort rejected; training estimate as last resort',
      { asOf, timeTrials: [tt(3, 1600, 204)], trainingVdot: 40 },
    ],
    [
      'rejections: distance, future, untrusted pace, not a race',
      {
        asOf,
        races: [
          race('short', 5, 1400, 300, 40),
          race('future', -2, 10_000, 2400, 51.9),
          race('treadmill', 5, 10_000, 2400, 0),
          { ...race('workout', 5, 10_000, 2400, 51.9), isRace: false },
          race('ok', 6, 10_000, 2700, 45.3),
        ],
      },
    ],
    [
      '21-day break: x 0.952',
      { asOf, races: [race('r', 40, 10_000, 2520, 50)], dailyLoads: days(45, 22) },
    ],
    [
      '21-day break with cross-training: x 0.976',
      {
        asOf,
        races: [race('r', 40, 10_000, 2520, 50)],
        dailyLoads: days(45, 22),
        crossTraining: true,
      },
    ],
    [
      'altitude-normalised time trial',
      {
        asOf,
        races: [race('sea', 10, 5000, 1255, 47.1)],
        timeTrials: [tt(5, 5000, 1260, { altitudeM: 2000 })],
      },
    ],
    [
      'heat-normalised time trial',
      { asOf, timeTrials: [tt(5, 10_000, 2600, { tempC: 28, dewPointC: 20 })] },
    ],
    [
      'undated profile beats the training estimate',
      { asOf, profile: { vdot: 47 }, trainingVdot: 45.2 },
    ],
    [
      'profile dated after the reference day: not used (#1154)',
      { asOf, profile: { vdot: 55, updatedAt: ago(-5) }, trainingVdot: 45.2 },
    ],
    [
      'profile stamped a day ahead (UTC): used',
      { asOf, profile: { vdot: 47, updatedAt: ago(-1) }, trainingVdot: 45.2 },
    ],
    ['nothing to go on', { asOf }],
  ];
  for (const [name, input] of resolve) {
    run(cases, name, 'resolveCurrentVdot', { input }, (i) => resolveCurrentVdot(i.input));
  }

  const src = 'packages/core/src/science/vdot-resolver.ts';
  return {
    file: 'vdot-resolver.json',
    description:
      'One authoritative current VDOT with provenance (PLAN-003): races and time trials in a 112-day window, normalised for conditions, highest wins (marathon goals prefer >= 10 km); then the profile, then the most recent expired source, then the training estimate; the Table 9.1 break factor for the longest gap since the source.',
    functions: {
      vdotFreshness: src,
      longestTrainingGapDays: src,
      resolveCurrentVdot: src,
    },
    notes: [
      'vdotFreshness: <= 56 fresh, <= 112 stale, else expired.',
      'longestTrainingGapDays: active days = dailyLoads with durationSec > 0 (no active day -> 0). fromKey null: 0 if asOf is active, else consecutive inactive days counting back from asOf - 1, stopping at the first active day. Otherwise the longest run of inactive days in [max(fromKey + 1, first active day), asOf) (asOf itself excluded).',
      'resolveCurrentVdot: race candidates use vdot as raw and movingTime for the duration check; time trials use vdotFromEffort(distanceM, timeSec). Checks in order: future (age < 0), distance 1500-44300 m, duration 210-18000 s, raw > 0 (untrusted_pace), then normalizeVdotForConditions(raw, { altitudeM, tempC, dewPointC, distanceM }) (a throw -> invalid_conditions); a valid race with isRace false -> not_a_race.',
      'Tiers: (1) valid race/time trial with age <= 112, marathon filter (goal >= 42195 m: drop sources < 9900 m when any >= 9900 m exist), highest unrounded normalized wins (ties: newer date, race before time trial, then sourceRef); others lower_vdot, or time_trial_below_race for a time trial under a chosen race. (2) profile with vdot > 0 and age <= 112 or no date. (3) expired races/time trials plus an expired profile, marathon filter, most recent wins (ties as tier 1), others expired, with the "conservative estimate" reason. (4) training estimate, underestimate true. Unmarked leftovers: expired when age > 112, else superseded.',
      'Break factor: only when dailyLoads is non-empty; gap = longestTrainingGapDays(loads, chosen date or null, asOf); when gap >= 6, vdot *= detrainingFactor(gap, { crossTraining }). Freshness: training fresh, undated profile stale, else vdotFreshness(ageDays).',
      'Output numbers (vdot, raw, candidate raw/normalized) are rounded with toFixed(1) after selection; candidates sort used first, then normalized descending, then sourceRef. Reasons and notes are part of the contract.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// vdot-history.json (PLAN-045)
// ---------------------------------------------------------------------------

function vdotHistoryFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = '2026-07-09';
  const ago = (d: number) => addDays(asOf, -d);
  const race = (id: string, daysAgo: number, distance: number, movingTime: number) => ({
    activityId: id,
    date: ago(daysAgo),
    distance,
    movingTime,
    vdot: Number(vdotFromEffort(distance, movingTime).toFixed(1)),
    isRace: true,
  });
  const days = (from: number, to: number) => {
    const out: Array<{ date: string; durationSec: number }> = [];
    for (let d = from; d >= to; d--) out.push({ date: ago(d), durationSec: 2400 });
    return out;
  };
  const goal = { distanceM: 10_000, date: addDays(asOf, 59), goalTimeSec: 2520, name: '10k' };
  const prediction = { medianSec: 2589, lowSec: 2418, highSec: 2773 };

  for (const weeks of [undefined, 0, 7.6, 500]) {
    run(cases, `weeks ${weeks}`, 'vdotHistoryWeeks', { weeks: weeks ?? null }, (i) =>
      vdotHistoryWeeks(i.weeks ?? undefined),
    );
  }
  run(
    cases,
    'finished and ongoing breaks',
    'trainingBreaks',
    { dailyLoads: [...days(60, 40), ...days(30, 12)], from: ago(84), asOf },
    (i) => trainingBreaks(i.dailyLoads, i.from, i.asOf),
  );
  run(
    cases,
    'weekly band to race day',
    'vdotPredictionBand',
    { prediction, distanceM: 10_000, asOf, raceDate: goal.date },
    (i) => vdotPredictionBand(i.prediction, i.distanceM, i.asOf, i.raceDate),
  );
  run(
    cases,
    'degenerate range: fusion floor',
    'vdotPredictionBand',
    {
      prediction: { medianSec: 1200, lowSec: 1200, highSec: 1200 },
      distanceM: 5000,
      asOf,
      raceDate: addDays(asOf, 3),
    },
    (i) => vdotPredictionBand(i.prediction, i.distanceM, i.asOf, i.raceDate),
  );

  const histories: Array<[string, Parameters<typeof vdotHistory>[0]]> = [
    [
      'races, a time trial and a carried profile, with goal and band',
      {
        asOf,
        races: [race('r1', 60, 5000, 1260), race('r2', 30, 10_000, 2520)],
        timeTrials: [{ id: 'tt1', date: ago(10), distanceM: 5000, timeSec: 1170 }],
        profile: { vdot: 44, updatedAt: ago(100) },
        goal,
        prediction,
      },
    ],
    [
      'a slower race never lowers VDOT',
      { asOf, races: [race('fast', 40, 10_000, 2400), race('slow', 20, 10_000, 2700)] },
    ],
    [
      'break factor on the day training resumed, and an ongoing break',
      {
        asOf,
        races: [race('r', 50, 10_000, 2520)],
        dailyLoads: [...days(55, 40), ...days(19, 9)],
      },
    ],
    [
      'checkpoint sets VDOT on its day',
      {
        asOf,
        races: [race('r', 50, 10_000, 2520)],
        checkpoints: [{ date: ago(20), from: 49.2, to: 50.6, reason: 'Race-proven raise' }],
      },
    ],
    [
      'goal without a date: no band',
      { asOf, weeks: 6, races: [race('r', 30, 5000, 1230)], goal: { distanceM: 21_097.5 } },
    ],
    [
      'profile set after the first race: never before its day (#1154)',
      {
        asOf,
        races: [race('r1', 50, 5000, 1440), race('r2', 4, 5000, 1215)],
        profile: { vdot: 49.2, updatedAt: ago(4) },
      },
    ],
    [
      'only a profile, set in the window: a step on its day',
      { asOf, profile: { vdot: 47, updatedAt: ago(10) }, goal },
    ],
    [
      'an untrusted race has no VDOT (#1156)',
      {
        asOf,
        races: [race('r', 30, 10_000, 2520), { ...race('treadmill', 12, 10_000, 2400), vdot: 0 }],
      },
    ],
    ['nothing to go on', { asOf }],
  ];
  for (const [name, input] of histories) {
    run(cases, name, 'vdotHistory', { input }, (i) => vdotHistory(i.input));
  }

  const src = 'packages/core/src/science/vdot-history.ts';
  return {
    file: 'vdot-history.json',
    description:
      'VDOT progression (PLAN-045): a step series that changes only on evidence (race, time trial, checkpoint, break), each step = resolveCurrentVdot as of its day, plus an 80% prediction band to race day that widens with ageSd and a shared VDOT / goal-time axis.',
    functions: {
      vdotHistoryWeeks: src,
      trainingBreaks: src,
      vdotPredictionBand: src,
      vdotHistory: src,
    },
    notes: [
      'vdotHistoryWeeks: undefined or non-finite -> 12; else round, clamp 1-104.',
      'trainingBreaks: active days = dailyLoads with durationSec > 0 and date <= asOf, sorted unique. A gap between consecutive active days of daysBetween - 1 >= 6 that ends (next active day) after `from` is a break dated the resume day. An ongoing gap daysBetween(last, asOf) - 1 >= 6 is a break dated asOf.',
      'vdotPredictionBand: mu = ln(median); s0 = ln(high/low) / (2 * 1.28), or 0.025 when high <= low; points every 7 days from asOf (day 0) and on race day; sigma = s0 + 0.005 * d / 30.44; low/median/high = round(exp(mu -/0/+ 1.28 sigma)); VDOTs = toFixed(1) of vdotFromEffort(distance, time), lowVdot from highSec.',
      'vdotHistory: from = asOf - 7 * weeks. Events in (from, asOf]: isRace races, time trials, checkpoints (to > 0), trainingBreaks (factor = detrainingFactor(gap, { crossTraining })). Sorted by date, then race, time_trial, checkpoint, break, then ref; same-day events form one step. Start step: resolveCurrentVdot as of `from`. Each event day: resolveCurrentVdot as of that day with goalDistanceM = goal distance, profile replaced by the newest checkpoint on or before the day ({ vdot: to, updatedAt: date }); a checkpoint day uses the checkpoint `to` instead (other evidence used = false). Days with a null VDOT are skipped.',
      'Evidence: race/time_trial vdot and used come from the matching resolver candidate (normalized), note = candidate reason; break used = any applied detraining adjustment; goalTimeSec = round(predictRaceTimeSec(vdot, goal distance)).',
      'Band only with a goal, a goal date after asOf and a prediction (else bandReason). Axis: all step and evidence VDOTs, band low/high and goal VDOT; step = first of 1, 2, 5, 10 with (ceil(max) - floor(min) + 2) / step <= 6 (else 20); min = floor((min - 1) / step) * step, max = ceil((max + 1) / step) * step. Reasons and notes are part of the contract.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// matching.json (PLAN-030)
// ---------------------------------------------------------------------------

/** One week Mon 2026-07-06..Sun 07-12; `byDay` maps weekday (1..7) to sessions, else rest. */
function matchingPlan(byDay: Record<number, WorkoutSuggestion[]>): TrainingPlan {
  const days = Array.from({ length: 7 }, (_, i) => {
    const date = `2026-07-${String(6 + i).padStart(2, '0')}`;
    const sessions = (byDay[i + 1] ?? [makeSession('rest', 0, 3.33)]).map((s) => ({
      ...s,
      date,
    }));
    return { day: i + 1, date, sessions };
  });
  return {
    id: 'plan-matching',
    createdAt: '2026-07-01T00:00:00Z',
    goal: RaceGoal.parse({ distance: '10k' }),
    startDate: '2026-07-06',
    endDate: '2026-07-12',
    weeks: [{ weekNumber: 1, phase: 'base', focus: 'golden', days }],
  };
}

/** A summary-only run (no streams): `km` at `secPerKm`, average HR `hr`. */
function matchingRun(
  id: string,
  local: string,
  km: number,
  o: { secPerKm?: number; hr?: number; sport?: Activity['sportType'] } = {},
): Activity {
  const movingTime = Math.round(km * (o.secPerKm ?? 330));
  return Activity.parse({
    id,
    source: 'strava',
    sportType: o.sport ?? 'run',
    name: 'Run',
    startDate: `${local}Z`,
    startDateLocal: local,
    distance: km * 1000,
    movingTime,
    elapsedTime: movingTime,
    averageSpeed: (km * 1000) / movingTime,
    averageHeartrate: o.hr ?? 140,
    hasHeartrate: true,
  });
}

function matchingFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const profile = AthleteProfile.parse({ thresholdSpeedMps: 3.33, lthr: 165, maxHr: 188 });
  const easy8: WorkoutSuggestion = {
    ...makeSession('easy', 44, 3.33),
    targetDistanceM: 8000,
    targetDurationSec: 2640,
  };
  const intervals = withSteps(makeSession('interval', 50, 3.33), [
    { kind: 'warmup', intensity: 'E', durationSec: 900 },
    {
      repeat: 5,
      steps: [
        { kind: 'work', intensity: 'I', durationSec: 180 },
        { kind: 'recovery', intensity: 'jog', durationSec: 120 },
      ],
    },
    { kind: 'cooldown', intensity: 'E', durationSec: 600 },
  ]);
  const strides = withSteps(makeSession('easy', 40, 3.33), [
    { kind: 'steady', intensity: 'E', durationSec: 2300 },
    { repeat: 4, steps: [{ kind: 'work', intensity: 'R', durationSec: 20 }] },
  ]);
  const { label: _label, ...unlabelled } = makeSession('repetition', 40, 3.33);

  const splits: Array<[string, { easy: number; moderate: number; hard: number }]> = [
    ['nothing', { easy: 0, moderate: 0, hard: 0 }],
    ['mostly easy', { easy: 95, moderate: 3, hard: 2 }],
    ['moderate at the share', { easy: 90, moderate: 10, hard: 0 }],
    ['hard at the share', { easy: 80, moderate: 10, hard: 10 }],
  ];
  for (const [name, split] of splits) {
    run(cases, name, 'intensityLevelOf', { split }, (i) => intensityLevelOf(i.split));
  }
  const planned: Array<[string, WorkoutSuggestion]> = [
    ['intervals from steps', intervals],
    ['easy with strides from steps', strides],
    ['tempo from its label', makeSession('tempo', 40, 3.33)],
    ['repetition from its type', unlabelled],
  ];
  for (const [name, session] of planned) {
    run(cases, name, 'plannedIntensityLevel', { session }, (i) => plannedIntensityLevel(i.session));
  }
  const actual: Array<[string, Activity]> = [
    ['easy HR', matchingRun('a', '2026-07-07T07:00:00', 8)],
    ['moderate HR', matchingRun('a', '2026-07-07T07:00:00', 8, { hr: 155 })],
    ['hard HR', matchingRun('a', '2026-07-07T07:00:00', 8, { hr: 172 })],
  ];
  for (const [name, activity] of actual) {
    run(cases, name, 'activityIntensityLevel', { activity, profile }, (i) =>
      activityIntensityLevel(i.activity, i.profile),
    );
  }
  const coverage: Array<[string, number, number]> = [
    ['distance is enough', 8000, 1000],
    ['duration is enough', 4000, 2640],
    ['partial', 5000, 1650],
  ];
  for (const [name, distanceM, durationSec] of coverage) {
    run(cases, name, 'coverageRatio', { session: easy8, distanceM, durationSec }, (i) =>
      coverageRatio(i.session, i.distanceM, i.durationSec),
    );
  }

  const week = matchingPlan({ 2: [easy8], 4: [intervals], 6: [easy8], 7: [easy8] });
  run(cases, 'matchable sessions, rest days skipped', 'planSessions', { plan: week }, (i) =>
    planSessions(i.plan),
  );
  const sessions = planSessions(week);
  const single: Array<[string, Activity]> = [
    ['same day', matchingRun('a', '2026-07-07T07:00:00', 8)],
    ['next day, closest coverage', matchingRun('a', '2026-07-10T07:00:00', 7)],
    ['out of the window', matchingRun('a', '2026-07-14T07:00:00', 8)],
    ['too short', matchingRun('a', '2026-07-07T07:00:00', 2)],
    ['not a run', matchingRun('a', '2026-07-07T07:00:00', 8, { sport: 'walk' })],
  ];
  // #1164: a finished race is completed, however easy its heart rate looks.
  const race10k = {
    ...makeSession('race', 50, 3.6),
    targetDistanceM: 10_000,
    targetDurationSec: 3000,
  };
  const raceDay = planSessions(matchingPlan({ 7: [race10k] }));
  // A 4:30 marathon stopped at 30 km after 3:45: most of the time, not the distance.
  const marathonDay = planSessions(
    matchingPlan({
      7: [{ ...makeSession('race', 270, 3.6), targetDistanceM: 42_195, targetDurationSec: 16_200 }],
    }),
  );
  const dropOut = matchingRun('a', '2026-07-12T09:00:00', 30);
  for (const [name, activity, sessions] of [
    [
      'race finished at an easy heart rate: completed',
      matchingRun('a', '2026-07-12T09:00:00', 10),
      raceDay,
    ],
    ['race cut short: partial', matchingRun('a', '2026-07-12T09:00:00', 6), raceDay],
    [
      'marathon stopped at 30 km, 83% of its time: partial',
      { ...dropOut, movingTime: 13_500, elapsedTime: 13_500, averageSpeed: 30_000 / 13_500 },
      marathonDay,
    ],
    [
      'an easy run the day before the race: no match',
      matchingRun('a', '2026-07-11T09:00:00', 8),
      raceDay,
    ],
    [
      'the race distance the day after: no match',
      matchingRun('a', '2026-07-13T09:00:00', 10),
      raceDay,
    ],
    [
      'a race just before midnight, the next day in UTC: completed',
      {
        ...matchingRun('a', '2026-07-12T23:50:00', 10),
        startDate: '2026-07-13T06:50:00Z',
        startDateLocal: '2026-07-12T23:50:00Z',
      },
      raceDay,
    ],
  ] as const) {
    run(cases, name, 'matchActivityToSession', { activity, sessions, profile }, (i) =>
      matchActivityToSession(i.activity, i.sessions, i.profile),
    );
  }
  for (const [name, activity] of single) {
    run(cases, name, 'matchActivityToSession', { activity, sessions, profile }, (i) =>
      matchActivityToSession(i.activity, i.sessions, i.profile),
    );
  }

  const asOf = '2026-07-11T06:00:00Z';
  const runs = [
    matchingRun('tue', '2026-07-07T07:00:00', 8),
    matchingRun('thu-am', '2026-07-09T06:00:00', 4),
    matchingRun('thu-pm', '2026-07-09T18:00:00', 9.2, { hr: 155 }),
  ];
  const first = matchPlan(week, runs, [], asOf, { profile });
  const scenarios: Array<{
    name: string;
    activities: Activity[];
    overrides: PlanProgressOverride[];
    asOf: string;
    prior?: PlanProgress;
    removedActivityIds?: string[];
  }> = [
    { name: 'a week in progress', activities: runs, overrides: [], asOf },
    {
      name: 'overrides win: done, skipped, unlink',
      activities: runs,
      overrides: [
        { key: '2026-07-09.0', action: 'done', setAt: asOf },
        { key: '2026-07-07.0', action: 'unlink', setAt: asOf },
        { key: '2026-07-11.0', action: 'skipped', setAt: asOf },
      ],
      asOf,
    },
    {
      name: 'a duplicate activity does not double-count',
      activities: [runs[0], runs[0]],
      overrides: [],
      asOf,
    },
    {
      name: 'after the prune, prior matches are kept',
      activities: [],
      overrides: [],
      asOf: '2026-07-20T00:00:00Z',
      prior: first,
    },
    {
      name: 'a match of an activity deleted upstream is dropped',
      activities: [],
      overrides: [],
      asOf: '2026-07-20T00:00:00Z',
      prior: first,
      removedActivityIds: ['tue'],
    },
  ];
  const raceWeek = matchingPlan({ 7: [race10k] });
  const jog = matchingRun('jog', '2026-07-11T09:00:00', 8);
  const wrong: PlanProgress = {
    planId: raceWeek.id,
    updatedAt: '2026-07-11T10:00:00Z',
    entries: [
      {
        key: '2026-07-12.0',
        date: '2026-07-12',
        index: 0,
        status: 'partial',
        activityId: 'jog',
        actualDistanceM: 8000,
        actualDurationSec: 2640,
        matchedAt: '2026-07-11T10:00:00Z',
        source: 'matcher',
      },
    ],
    overrides: [],
  };
  const doneRace = (setAt: string): PlanProgressOverride[] => [
    { key: '2026-07-12.0', action: 'done', setAt },
  ];
  const raceMorning = '2026-07-12T07:00:00Z';
  const raceScenarios: typeof scenarios = [
    {
      name: 'race: a saved match with the jog of the day before is corrected',
      activities: [jog],
      overrides: [],
      asOf: raceMorning,
      prior: wrong,
    },
    {
      name: 'race: the same once the jog is pruned',
      activities: [],
      overrides: [],
      asOf: '2026-07-20T00:00:00Z',
      prior: wrong,
    },
    {
      name: 'race: a match dated before the race is dated again',
      activities: [matchingRun('race', '2026-07-12T09:00:00', 10)],
      overrides: [],
      asOf: '2026-07-12T12:00:00Z',
      prior: { ...wrong, entries: [{ ...wrong.entries[0], activityId: 'race' }] },
    },
    {
      name: 'race: marked done before its day',
      activities: [],
      overrides: doneRace('2026-07-09T08:00:00Z'),
      asOf: '2026-07-09T08:00:00Z',
    },
    {
      name: 'race: an old early mark, first seen on race morning',
      activities: [],
      overrides: doneRace('2026-07-09T08:00:00Z'),
      asOf: raceMorning,
    },
    {
      name: 'race: marked done on race morning in Asia, stored in UTC',
      activities: [],
      overrides: doneRace('2026-07-11T23:30:00Z'),
      asOf: '2026-07-12T08:30:00Z',
    },
  ];
  const all = [
    ...scenarios.map((sc) => ({ ...sc, plan: week })),
    ...raceScenarios.map((sc) => ({ ...sc, plan: raceWeek })),
  ];
  for (const sc of all) {
    run(
      cases,
      sc.name,
      'matchPlan',
      {
        plan: sc.plan,
        activities: sc.activities,
        overrides: sc.overrides,
        asOf: sc.asOf,
        options: { profile, prior: sc.prior, removedActivityIds: sc.removedActivityIds },
      },
      (i) => matchPlan(i.plan, i.activities, i.overrides, i.asOf, i.options),
    );
  }
  run(
    cases,
    'summary with a partial',
    'summarizeProgress',
    { plan: week, progress: first, asOf },
    (i) => summarizeProgress(i.plan, i.progress, i.asOf),
  );

  return {
    file: 'matching.json',
    description:
      'Plan progress: matching activities to planned sessions (PLAN-030, to the ENGINE-006 spec; ported to Kotlin in PLAN-060).',
    functions: {
      intensityLevelOf: 'packages/core/src/coach/matching.ts',
      plannedIntensityLevel: 'packages/core/src/coach/matching.ts',
      activityIntensityLevel: 'packages/core/src/coach/matching.ts',
      coverageRatio: 'packages/core/src/coach/matching.ts',
      planSessions: 'packages/core/src/coach/matching.ts',
      matchActivityToSession: 'packages/core/src/coach/matching.ts',
      matchPlan: 'packages/core/src/coach/matching.ts',
      summarizeProgress: 'packages/core/src/coach/matching.ts',
    },
    notes: [
      'Intensity ladder: 0 easy, 1 moderate, 2 hard. intensityLevelOf: total = easy + moderate + hard; 0 when total is 0; 2 when hard / total >= 0.1; 1 when (moderate + hard) / total >= 0.1; else 0.',
      'plannedIntensityLevel: with steps, sum sessionTotals byIntensity durationSec into easy (E, jog, walk, rest), moderate (M, T) and hard (I, R) and apply intensityLevelOf; else the label (E 0, M/T 1, I/R 2); else the type (easy/long/recovery/rest/cross_training 0, tempo/threshold/race 1, interval/repetition 2).',
      'activityIntensityLevel: intensityLevelOf(activityZoneSeconds(activity, profile)) (zones.json).',
      'coverageRatio: max of distance / targetDistanceM and duration / targetDurationSec over the targets that are > 0; 1 when neither is.',
      'planSessions: every dated, non-rest session, key = "<date>.<index within the day>", sorted by date then index.',
      'A pair (activity, session) is a candidate when the activity is a run/trail_run/treadmill_run, |local date - session date| <= 1 day (0 for a race) and coverage >= 0.4. Status: completed when coverage >= 0.8 and actual level >= planned level, else partial; a race needs no level when the distance of the activity is >= 0.8 x targetDistanceM. Activity facts: distance and moving time rounded; pace = round(movingTime / (distance / 1000)) when both > 0; local date = first 10 chars of startDateLocal ?? startDate.',
      'Pairs are taken greedily in order: day gap, |1 - coverage|, |planned level - actual level|, session date, session index, activity startDate, activity id; each session and activity at most once. Activities are deduplicated by id (the last copy wins).',
      'matchPlan: overrides for unknown keys are ignored; per key the latest setAt wins; then a done override of a race is dropped, also from the output, when asOf is before the date of the race or setAt is before 10:00 UTC on the day before the race. A prior entry (same planId) with an activityId that is absent from the activities, not in removedActivityIds, not released by a skipped/unlink override and, for a race, with no matchedAt dated before the race is kept as-is. Per session: skipped override -> {status skipped, source user}; else the kept or matched entry (matchedAt from the prior entry when it had the same activity and, for a race, is not dated before it, else asOf); a done override then forces status completed, source user; else an unmatched session dated before asOf is missed; else no entry (pending).',
      'summarizeProgress: counts per status over the entries of this plan; pending = sessions - decided; adherencePct = round(100 * (completed + 0.5 * partial) / decided), null when nothing is decided.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// daniels-guardrail.json (PLAN-013: evidence-based load guardrails)
// ---------------------------------------------------------------------------

function danielsGuardrailFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const LT = 3.33;
  type DgEntry = [number, WorkoutSuggestion];
  const at = (d: number, type: WorkoutType, min: number): DgEntry => [
    d,
    makeSession(type, min, LT),
  ];
  const off = (d: number): DgEntry => at(d, 'rest', 0);
  const easy = (d: number, min = 40): DgEntry => at(d, 'easy', min);
  /** A run of exactly `km`, its duration from the long-run pace. */
  const runKm = (d: number, km: number, type: WorkoutType = 'long'): DgEntry => [
    d,
    { ...makeSession(type, (km * 1000) / (LT * 0.72) / 60, LT), targetDistanceM: km * 1000 },
  ];
  const dgWeek = (
    n: number,
    entries: DgEntry[],
    phase: PlanPhase = 'build',
    extra: Partial<PlanWeek> = {},
  ): PlanWeek => ({
    weekNumber: n,
    phase,
    focus: `${phase} week`,
    ...extra,
    days: entries.map(([day, session]) => ({ day, sessions: [session] })),
  });
  const dgPlan = (id: string, weeks: PlanWeek[]): TrainingPlan => ({
    id,
    createdAt: '2026-07-09T00:00:00Z',
    methodology: 'daniels',
    goal: RaceGoal.parse({ distance: '10k' }),
    startDate: '2026-07-13',
    weeks,
  });
  const history = (km: number) => [{ date: '2026-07-05', distanceM: km * 1000 }];
  // Five 85 min easy runs (~12.7 km each) keep a 21 km long run within
  // Daniels' 25% long-run cap (PLAN-012), so only the spike rule fires.
  const fullWeek = (km: number) =>
    dgPlan(`spike-${km}`, [
      dgWeek(1, [
        off(1),
        easy(2, 85),
        easy(3, 85),
        easy(4, 85),
        easy(5, 85),
        easy(6, 85),
        runKm(7, km),
      ]),
    ]);
  const lone = (km: number) => dgPlan(`lone-${km}`, [dgWeek(1, [off(1), runKm(7, km, 'easy')])]);

  run(cases, 'policy constants', 'LOAD_GUARDRAIL_POLICY', {}, () => LOAD_GUARDRAIL_POLICY);
  for (const priorMaxM of [0, 4200, 9000, 10_000, 18_000, 30_000]) {
    run(cases, `limit after ${priorMaxM} m`, 'singleRunLimitM', { priorMaxM }, (i) =>
      singleRunLimitM(i.priorMaxM),
    );
  }

  const spikeCases: Array<[string, TrainingPlan, number]> = [
    ['21 km after 18 km fails (+16.7%)', fullWeek(21), 18],
    ['19.8 km after 18 km passes (+10%)', fullWeek(19.8), 18],
    ['5 km after 4.2 km passes (+1 km floor)', lone(5), 4.2],
    ['5.3 km after 4.2 km fails', lone(5.3), 4.2],
  ];
  for (const [name, plan, km] of spikeCases) {
    run(cases, name, 'singleRunSpikes', { plan, ctx: { recentRuns: history(km) } }, (i) =>
      singleRunSpikes(i.plan, i.ctx),
    );
  }
  run(
    cases,
    "plan's own earlier runs are the baseline; history older than 30 days is ignored",
    'singleRunSpikes',
    {
      plan: dgPlan('two-weeks', [
        dgWeek(1, [off(1), easy(3, 30), runKm(7, 10)]),
        dgWeek(2, [off(1), easy(3, 30), runKm(7, 12)]),
      ]),
      ctx: { recentRuns: [{ date: '2026-06-01', distanceM: 30_000 }] },
    },
    (i) => singleRunSpikes(i.plan, i.ctx),
  );

  const zoneSessions: Array<[string, WorkoutSuggestion]> = [
    ['interval (legacy type)', makeSession('interval', 50, LT)],
    ['threshold (legacy type)', makeSession('threshold', 50, LT)],
    ['long 80 min', makeSession('long', 80, LT)],
    ['long 100 min', makeSession('long', 100, LT)],
    [
      'long 70 min with M steps',
      withSteps(makeSession('long', 70, LT), [
        { kind: 'warmup', intensity: 'E', durationSec: 3000 },
        { kind: 'steady', intensity: 'M', durationSec: 1200 },
      ]),
    ],
    [
      'interval typed, E-only steps',
      withSteps(makeSession('interval', 40, LT), [
        { kind: 'steady', intensity: 'E', durationSec: 2400 },
      ]),
    ],
    ['easy', makeSession('easy', 40, LT)],
  ];
  for (const [name, session] of zoneSessions) {
    run(cases, name, 'sessionHardZone', { session }, (i) => sessionHardZone(i.session));
  }

  const raceWeek = (allow: boolean) =>
    dgPlan(`race-week-${allow}`, [
      dgWeek(
        1,
        [
          off(1),
          at(2, 'interval', 45),
          at(3, 'threshold', 40),
          easy(4, 30),
          off(5),
          easy(6, 20),
          runKm(7, 10, 'race'),
        ],
        'taper',
        allow ? { allowBackToBackQ: true } : {},
      ),
    ]);
  const vol = (n: number, km: number, phase: PlanPhase = 'build') =>
    dgWeek(
      n,
      [
        off(1),
        runKm(2, km / 4, 'easy'),
        runKm(4, km / 4, 'easy'),
        off(5),
        runKm(6, km / 4, 'easy'),
        runKm(7, km / 4),
      ],
      phase,
    );
  const z1Plan = dgPlan('z1', [
    dgWeek(1, [
      off(1),
      at(2, 'threshold', 60),
      easy(3, 30),
      at(4, 'interval', 60),
      easy(5, 30),
      at(7, 'tempo', 40),
    ]),
  ]);
  const validateCases: Array<[string, TrainingPlan]> = [
    [
      'I Tue + R Wed fails (48 h between Z3)',
      dgPlan('i-r', [
        dgWeek(1, [off(1), at(2, 'interval', 50), at(3, 'repetition', 45), easy(5), easy(6)]),
      ]),
    ],
    [
      'I Tue + long run Wed fails',
      dgPlan('i-long', [dgWeek(1, [off(1), at(2, 'interval', 50), at(3, 'long', 80), easy(5)])]),
    ],
    [
      'T Tue + I Thu passes',
      dgPlan('t-i', [
        dgWeek(1, [
          off(1),
          at(2, 'threshold', 50),
          easy(3),
          at(4, 'interval', 50),
          easy(6),
          at(7, 'long', 80),
        ]),
      ]),
    ],
    ['race week I then T with allowBackToBackQ passes', raceWeek(true)],
    ['race week I then T without allowBackToBackQ fails', raceWeek(false)],
    [
      'two-week volume +33% warns',
      dgPlan('two-week', [vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 50)]),
    ],
    [
      'four loading weeks warn (deload cadence)',
      dgPlan('no-deload', [vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 30)]),
    ],
    [
      'a deload week resets the cadence',
      dgPlan('deload', [vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 25, 'recovery'), vol(5, 30)]),
    ],
    ['Z1 share under 70% warns', z1Plan],
  ];
  for (const [name, plan] of validateCases) {
    // A recent 15 km run so the spike rule stays out of the way of these cases.
    const ctx = { recentRuns: history(15) };
    run(cases, name, 'validateDanielsLoad', { plan, ctx }, (i) =>
      validateDanielsLoad(i.plan, i.ctx),
    );
    run(cases, name, 'validatePlan', { plan, ctx }, (i) => validatePlan(i.plan, i.ctx));
  }
  // #1219: a week marked for a longer marathon long run, on each limit and past it.
  const markedPlan = (
    km: number,
    weekKm: number,
    goal: RaceGoal,
    marked = true,
    minutes?: number,
  ) => {
    const long = runKm(7, km);
    if (minutes) long[1] = { ...long[1], targetDurationSec: minutes * 60 };
    const e = (weekKm - km) / 4;
    const easyKm = (d: number) => runKm(d, e, 'easy');
    return {
      ...dgPlan(`marked-${km}-${weekKm}`, [
        dgWeek(
          1,
          [off(1), easyKm(2), easyKm(3), off(4), easyKm(5), easyKm(6), long],
          'build',
          marked ? { extraLongRun: true } : {},
        ),
      ]),
      goal,
    };
  };
  const marathonGoal = RaceGoal.parse({ distance: 'marathon' });
  const markedCases: Array<[string, TrainingPlan]> = [
    ['marked: 28 km, 40% of 70 km, 180 min passes', markedPlan(28, 70, marathonGoal, true, 180)],
    ['marked: 181 min fails', markedPlan(28, 70, marathonGoal, true, 181)],
    ['marked: 28.4 km is over 40% of 70 km', markedPlan(28.4, 70, marathonGoal, true, 175)],
    ['marked: 33 km is over the limit for any week', markedPlan(33, 90, marathonGoal, true, 170)],
    ['not marked: the normal limits', markedPlan(28, 70, marathonGoal, false, 180)],
    [
      'marked, but not a marathon: the normal limits',
      markedPlan(28, 70, RaceGoal.parse({ distance: 'half' }), true, 180),
    ],
  ];
  // The week after a marked 70 km week: at most 90% of it, and 0.5% for rounding.
  const thenWeek = (easy: number, phase: PlanPhase = 'build') => {
    const p = markedPlan(28, 70, marathonGoal, true, 180);
    const d = (day: number) => runKm(day, easy / 4, 'easy');
    const next = dgWeek(2, [off(1), d(2), d(3), off(4), d(5), d(6), runKm(7, 15)], phase);
    return { ...p, id: `then-${easy}-${phase}`, weeks: [...p.weeks, next] };
  };
  markedCases.push(
    ['after a longer long run: 90.4% of the week passes', thenWeek(48.3)],
    ['after a longer long run: 90.6% gets shorter easy runs', thenWeek(48.4)],
    ['after a longer long run: a full week gets shorter easy runs', thenWeek(56)],
    ['after a longer long run: a taper week is recovery already', thenWeek(48.4, 'taper')],
  );
  // The long run is on Sunday 2026-07-19.
  const raceOn = (date: string) => markedPlan(28, 70, { ...marathonGoal, date }, true, 180);
  markedCases.push(
    ['marked, 20 days before a Saturday race: passes', raceOn('2026-08-08')],
    ['marked, 19 days before the race: the normal limits', raceOn('2026-08-07')],
  );
  for (const [name, plan] of markedCases) {
    run(cases, name, 'validateDanielsCaps', { plan }, (i) => validateDanielsCaps(i.plan));
    run(cases, name, 'repairPlan', { plan, ctx: { recentRuns: history(30) } }, (i) => {
      const out = repairPlan(i.plan, i.ctx);
      return { ...out, validation: validatePlan(out.plan, i.ctx) };
    });
  }
  run(cases, 'Z1 time of a mixed week', 'weekZoneTimeSec', { week: z1Plan.weeks[0] }, (i) =>
    weekZoneTimeSec(i.week),
  );

  const repairCases: Array<[string, TrainingPlan, Array<{ date: string; distanceM: number }>]> = [
    ['spike: cap 21 km at the 19.8 km limit', fullWeek(21), history(18)],
    [
      'spacing: downgrade the R after I and the T before the long run',
      dgPlan('spacing', [
        dgWeek(1, [
          off(1),
          at(2, 'interval', 50),
          at(3, 'repetition', 45),
          easy(4),
          at(5, 'threshold', 45),
          at(6, 'long', 80),
          easy(7),
        ]),
      ]),
      [],
    ],
    [
      'layoff: rebuild the long run gradually',
      dgPlan(
        'layoff',
        [1, 2, 3, 4].map((n) =>
          // Four 55 min easy runs keep a 12 km long run within Daniels' 30% cap (PLAN-012).
          dgWeek(n, [
            off(1),
            easy(2, 55),
            easy(3, 55),
            easy(4, 55),
            off(5),
            easy(6, 55),
            runKm(7, 12),
          ]),
        ),
      ),
      [{ date: '2026-07-10', distanceM: 8000 }],
    ],
  ];
  for (const [name, plan, recentRuns] of repairCases) {
    run(cases, name, 'repairPlan', { plan, ctx: { recentRuns } }, (i) => {
      const out = repairPlan(i.plan, i.ctx);
      return { ...out, validation: validatePlan(out.plan, i.ctx) };
    });
  }

  danielsCapCases(cases, { dgPlan, dgWeek, off, runKm, LT });

  return {
    file: 'daniels-guardrail.json',
    description:
      'Evidence-based load guardrails for methodology "daniels" plans: single-run spike (Frandsen 2025), hard-day spacing (Stanley 2013) and weak-evidence weekly warnings (PLAN-013; not ported to Kotlin yet).',
    functions: {
      LOAD_GUARDRAIL_POLICY: 'packages/core/src/coach/guardrail-daniels.ts',
      singleRunLimitM: 'packages/core/src/coach/guardrail-daniels.ts',
      singleRunSpikes: 'packages/core/src/coach/guardrail-daniels.ts',
      sessionHardZone: 'packages/core/src/coach/guardrail-daniels.ts',
      weekZoneTimeSec: 'packages/core/src/coach/guardrail-daniels.ts',
      validateDanielsLoad: 'packages/core/src/coach/guardrail-daniels.ts',
      DANIELS_CAP_POLICY: 'packages/core/src/coach/guardrail-daniels.ts',
      danielsVolumeCaps: 'packages/core/src/coach/guardrail-daniels.ts',
      sessionWorkVolume: 'packages/core/src/coach/guardrail-daniels.ts',
      sessionCapFindings: 'packages/core/src/coach/guardrail-daniels.ts',
      trimSessionToCaps: 'packages/core/src/coach/guardrail-daniels.ts',
      validateDanielsCaps: 'packages/core/src/coach/guardrail-daniels.ts',
      validatePlan: 'packages/core/src/coach/guardrail.ts (methodology daniels)',
      repairPlan: 'packages/core/src/coach/guardrail.ts (methodology daniels)',
    },
    notes: [
      'Day index abs = (weekNumber - 1) * 7 + (day - 1) from plan.startDate; a recentRuns date maps to daysBetween(startDate, date). Hours = whole days * 24.',
      'singleRunLimitM(p) = p + max(0.10 * p, 1000). A run (not rest/cross_training; distance = targetDistanceM, else step totals; > 0) fails when distance > limit + 1 m, where p is the max of recentRuns and earlier plan runs with abs in [abs - 30, abs - 1]. No baseline -> not checked. Races are never checked but count as baseline.',
      'sessionHardZone: with steps, any I/R amount -> z3, else any M/T -> z2; without steps, interval/repetition/race -> z3, tempo/threshold -> z2; then a long run longer than 5400 s -> z2. Quality = hard and not type long.',
      'Spacing over hard sessions in order: same day -> load.z2_spacing (load.z3_spacing when both z3); 1 day apart and both z3 -> load.z3_spacing; 1 day apart otherwise -> load.back_to_back_q unless I (z3 quality) then T (z2 quality) in one week with allowBackToBackQ that holds a race session. Any long run the day after a quality session -> load.long_after_quality (not also reported as back_to_back_q).',
      'Warnings: two-week volume (km of weeks n-1..n > 1.30 x weeks n-3..n-2); deload cadence (4th consecutive loading-phase week without a week <= 85% of the streak peak, which resets the streak); Z1 share (E+jog+walk step time, or easy/long/recovery duration, < 70% of running time).',
      'Daniels plans skip the legacy back_to_back_hard rule. repairPlan (daniels): up to 5 passes of [Daniels cap repairs (PLAN-012), then spacing downgrades to easy (the later session; the quality session before a long run), then spike caps in calendar order via rescaleSession, then legacy repairs (2)-(4), where the ramp may also scale easy runs], stopping once validatePlan is valid.',
      'PLAN-012 caps (DRF4 ch. 4): weekly W = sum of run distances (targetDistanceM, else step totals). Long run (methodology daniels, type long): distance <= W * (0.30 if W < 64 km else 0.25) + 1 m -> daniels.long_cap; duration <= 9000 s -> daniels.long_time. Structured sessions (any plan): M <= min(29 km, W * 0.30 if W < 64 km else 0.20) -> m_cap, M time <= 6600 s -> m_time; T <= min(24 km, max(0.10 W, T metres * floor / T seconds)) with floor 1200 s for one T bout else 1800 s -> t_cap; I <= min(10 km, 0.08 W) -> i_cap, R <= min(8 km, 0.05 W) -> r_cap, each halved when a session has both I and R -> ir_combined; every cap +1 m.',
      'Volume per leaf (repeat x leaf): stepAmount distance, except an I leaf with only durationSec (H) = durationSec / 300 * 1609.344 m. An R leaf with only durationSec <= 30 s is a stride and counts nowhere; recovery-kind leaves count nowhere. Bouts: an I/R work leaf and the recovery leaf right after it in the same list: bout seconds > limit * 1.1 (I 300 s, R 120 s) -> i_bout / r_bout; I recovery seconds > 1.1 x bout seconds -> i_recovery; R recovery ok when recovery seconds * 1.1 >= 2 x bout seconds or recovery metres * 1.1 >= bout metres, else r_recovery. More than 2 sessions with I volume in a week -> i_sessions. easy/recovery sessions with steps under 1800 s -> daniels.e_min (warning). One finding per rule per session.',
      'trimSessionToCaps(s, W): other = max(0, W - distance(s)); up to 10 passes with W = other + step-total distance: fix bouts (time rep -> limit; distance rep -> floor(limit metres / 100) * 100, min 100) and recoveries (I -> bout seconds, R -> 2 x bout seconds, as durationSec only), then for each of M, T, I, R over its cap: decrement the last repeat block holding that work (while repeat > 1), then scale that work and the recovery right after it by cap / volume (floor to whole m or s, min 1). Same object back when nothing was over.',
      'Repair of the long run: up to 12 rounds; time cap via rescaleSession(150 min); distance over cap -> capSessionDistance to cap - 5 m; the excess goes in up to 3 equal-share rounds to easy/recovery runs (each <= 1.25 x its distance before this repair) via rescaleSession; the rest is dropped. i_sessions: the 3rd and later I sessions of a week become easy runs.',
    ],
    cases,
  };
}

/** PLAN-012: Daniels per-session intensity caps (appended to daniels-guardrail.json). */
function danielsCapCases(
  cases: GoldenCase[],
  h: {
    dgPlan: (id: string, weeks: PlanWeek[]) => TrainingPlan;
    dgWeek: (n: number, entries: Array<[number, WorkoutSuggestion]>) => PlanWeek;
    off: (d: number) => [number, WorkoutSuggestion];
    runKm: (d: number, km: number, type?: WorkoutType) => [number, WorkoutSuggestion];
    LT: number;
  },
): void {
  const MI = 1609.344;
  const leaf = (
    intensity: SimpleStep['intensity'],
    amount: { m?: number; sec?: number },
    pace: number,
    kind: SimpleStep['kind'] = 'work',
  ): SimpleStep => ({
    kind,
    intensity,
    ...(amount.m !== undefined ? { distanceM: amount.m } : {}),
    ...(amount.sec !== undefined ? { durationSec: amount.sec } : {}),
    paceRange: { fastSecPerKm: pace, slowSecPerKm: pace },
  });
  const jog = (amount: { m?: number; sec?: number }) => leaf('jog', amount, 330, 'recovery');
  const rep = (repeat: number, ...steps: SimpleStep[]): WorkoutStep => ({ repeat, steps });
  const wu = leaf('E', { sec: 600 }, 330, 'warmup');
  const sess = (type: WorkoutType, steps: WorkoutStep[]) =>
    withSteps(makeSession(type, 60, h.LT), [wu, ...steps]);

  run(cases, 'cap constants', 'DANIELS_CAP_POLICY', {}, () => DANIELS_CAP_POLICY);
  for (const weeklyM of [30_000, 60_000, 63_999, 64_000, 40 * MI, 80_000, 300_000]) {
    run(cases, `caps for ${weeklyM} m`, 'danielsVolumeCaps', { weeklyM }, (i) =>
      danielsVolumeCaps(i.weeklyM),
    );
  }

  const capSessions: Array<[string, WorkoutSuggestion, number]> = [
    ['T 6 km in 60 km passes', sess('threshold', [leaf('T', { m: 6000 }, 240)]), 60_000],
    ['T 6.01 km in 60 km fails', sess('threshold', [leaf('T', { m: 6010 }, 240)]), 60_000],
    ['T 4 mi in 40 mi passes', sess('threshold', [leaf('T', { m: 4 * MI }, 240)]), 40 * MI],
    ['T 20 min steady in 30 km passes', sess('threshold', [leaf('T', { sec: 1200 }, 200)]), 30_000],
    ['T 20:10 steady in 30 km fails', sess('threshold', [leaf('T', { sec: 1210 }, 200)]), 30_000],
    [
      'T 3 x 10 min cruise in 20 mi passes',
      sess('threshold', [rep(3, leaf('T', { sec: 600 }, 200), jog({ sec: 60 }))]),
      20 * MI,
    ],
    ['M 18 km in 60 km passes', sess('tempo', [leaf('M', { m: 18_000 }, 240)]), 60_000],
    ['M 18.01 km in 60 km fails', sess('tempo', [leaf('M', { m: 18_010 }, 240)]), 60_000],
    ['M 10 mi in 50 mi passes', sess('tempo', [leaf('M', { m: 10 * MI }, 240)]), 50 * MI],
    ['M 29.01 km fails', sess('tempo', [leaf('M', { m: 29_010 }, 200)]), 200_000],
    ['M 110:01 fails', sess('tempo', [leaf('M', { sec: 6601 }, 330)]), 200_000],
    [
      'I 8 x 1000 m in 100 km passes',
      sess('interval', [rep(8, leaf('I', { m: 1000 }, 200), jog({ sec: 180 }))]),
      100_000,
    ],
    [
      'H 4 x 5:02 in 50 mi fails',
      sess('interval', [rep(4, leaf('I', { sec: 302 }, 200), jog({ sec: 240 }))]),
      50 * MI,
    ],
    [
      'I bout 5:31 fails',
      sess('interval', [rep(3, leaf('I', { sec: 331 }, 200), jog({ sec: 300 }))]),
      150_000,
    ],
    [
      'I recovery 199 s after 180 s fails',
      sess('interval', [rep(4, leaf('I', { sec: 180 }, 200), jog({ sec: 199 }))]),
      150_000,
    ],
    [
      'R 10 x 502 m in 100 km fails',
      sess('repetition', [rep(10, leaf('R', { m: 502 }, 150), jog({ m: 502 }))]),
      100_000,
    ],
    [
      'R bout 2:13 fails',
      sess('repetition', [rep(3, leaf('R', { sec: 133 }, 150), jog({ sec: 270 }))]),
      200_000,
    ],
    [
      'R recovery 109 s after 60 s fails',
      sess('repetition', [rep(4, leaf('R', { sec: 60 }, 150), jog({ sec: 109 }))]),
      200_000,
    ],
    [
      'I + R: 4 x 1003 m I fails (half cap)',
      sess('interval', [
        rep(4, leaf('I', { m: 1003 }, 200), jog({ sec: 180 })),
        rep(4, leaf('R', { m: 400 }, 150), jog({ m: 400 })),
      ]),
      100_000,
    ],
    [
      'strides do not count as R',
      withSteps(makeSession('easy', 35, h.LT), [
        leaf('E', { sec: 1800 }, 330, 'steady'),
        rep(8, leaf('R', { sec: 20 }, 150), jog({ sec: 60 })),
      ]),
      10_000,
    ],
    [
      'E run of 29 min warns',
      withSteps(makeSession('easy', 29, h.LT), [leaf('E', { sec: 1740 }, 330, 'steady')]),
      50_000,
    ],
    ['library I-E1 at VDOT 80, 90 km', danielsWorkout('I-E1', { vdot: 80, weeklyKm: 90 }), 90_000],
    ['library M-A2 at VDOT 50, 40 km', danielsWorkout('M-A2', { vdot: 50, weeklyKm: 40 }), 40_000],
    [
      'library COMBO-IR at VDOT 55, 90 km',
      danielsWorkout('COMBO-IR', { vdot: 55, weeklyKm: 90 }),
      90_000,
    ],
  ];
  for (const [name, session, weeklyM] of capSessions) {
    run(cases, name, 'sessionWorkVolume', { steps: session.steps ?? [] }, (i) =>
      sessionWorkVolume(i.steps),
    );
    run(cases, name, 'sessionCapFindings', { session, weeklyM }, (i) =>
      sessionCapFindings(i.session, i.weeklyM),
    );
    run(cases, name, 'trimSessionToCaps', { session, weeklyM }, (i) =>
      trimSessionToCaps(i.session, i.weeklyM),
    );
  }

  const longWeek = (id: string, weeklyKm: number, longKm: number) => {
    const easy = (weeklyKm - longKm) / 4;
    return h.dgPlan(id, [
      h.dgWeek(1, [
        h.off(1),
        h.runKm(2, easy, 'easy'),
        h.runKm(3, easy, 'easy'),
        h.runKm(4, easy, 'easy'),
        h.runKm(5, easy, 'easy'),
        h.off(6),
        h.runKm(7, longKm),
      ]),
    ]);
  };
  const slow = longWeek('slow-long', 100, 25);
  const slowLong = slow.weeks[0].days[6].sessions[0];
  slow.weeks[0].days[6].sessions[0] = { ...slowLong, targetDurationSec: 25 * 390 };
  const iSession = () =>
    sess('interval', [rep(4, leaf('I', { sec: 180 }, 200), jog({ sec: 150 }))]);
  const threeI = h.dgPlan('three-i', [
    h.dgWeek(1, [
      h.off(1),
      [2, iSession()],
      h.runKm(3, 10, 'easy'),
      [4, iSession()],
      h.runKm(5, 10, 'easy'),
      [6, iSession()],
      h.runKm(7, 12),
    ]),
  ]);
  const libraryWeek = h.dgPlan('library-week', [
    h.dgWeek(1, [
      h.off(1),
      [2, danielsWorkout('I-B5', { vdot: 45, weeklyKm: 50 })],
      h.runKm(3, 8, 'easy'),
      h.runKm(4, 8, 'easy'),
      [5, danielsWorkout('T-B3', { vdot: 45, weeklyKm: 50 })],
      h.runKm(6, 8, 'easy'),
      h.runKm(7, 16),
    ]),
  ]);
  const kmWeek = h.dgPlan('miles-week', [
    h.dgWeek(1, [
      h.off(1),
      [
        2,
        sess('threshold', [
          leaf('E', { m: 3000 }, 330, 'warmup'),
          rep(4, leaf('T', { m: 2000 }, 240), jog({ sec: 60 })),
          leaf('E', { m: 2000 }, 330, 'cooldown'),
        ]),
      ],
      h.runKm(3, 8, 'easy'),
      h.runKm(4, 8, 'easy'),
      h.runKm(5, 8, 'easy'),
      h.runKm(7, 12),
    ]),
  ]);
  const milesWeek = {
    ...kmWeek,
    goal: { ...kmWeek.goal, preferences: PlanPreferences.parse({ units: 'mi' }) },
  };
  const planCases: Array<[string, TrainingPlan, number]> = [
    ['long run 18 km in a 60 km week passes', longWeek('long-60', 60, 18), 18],
    ['long run 18.01 km in a 60 km week fails', longWeek('long-60-over', 60, 18.01), 18.01],
    ['long run 20 km in an 80 km week passes', longWeek('long-80', 80, 20), 20],
    [
      'long run 21 km in an 80 km week: cap and move the excess',
      longWeek('long-80-over', 80, 21),
      21,
    ],
    ['slow runner: 25 km at 6:30/km is over 150 min', slow, 25],
    ['three I sessions in a week', threeI, 12],
    ['library week (I-B5 + T-B3 at VDOT 45, ~50 km)', libraryWeek, 16],
    ['a T session over its cap in a plan in miles', milesWeek, 16],
  ];
  for (const [name, plan, km] of planCases) {
    const ctx = { recentRuns: [{ date: '2026-07-10', distanceM: km * 1000 }] };
    run(cases, name, 'validateDanielsCaps', { plan }, (i) => validateDanielsCaps(i.plan));
    run(cases, name, 'repairPlan', { plan, ctx }, (i) => {
      const out = repairPlan(i.plan, i.ctx);
      return { ...out, validation: validatePlan(out.plan, i.ctx) };
    });
  }
}

// ---------------------------------------------------------------------------
// Generation / check
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// plan-visuals.json (PLAN-040)
// ---------------------------------------------------------------------------

/** A minimal unstructured session (keeps the strip fixture small). */
function vizSession(
  type: WorkoutSuggestion['type'],
  km: number,
  label?: WorkoutSuggestion['label'],
): WorkoutSuggestion {
  return {
    type,
    ...(label ? { label } : {}),
    title: type,
    description: '',
    rationale: '',
    targetDistanceM: km * 1000,
  };
}

/** A plan from per-week { day: sessions } maps (rest days have no sessions). */
function vizPlan(
  id: string,
  weeks: Array<{ phase?: DanielsPhase; days: Record<number, WorkoutSuggestion[]> }>,
  goalDate?: string,
): TrainingPlan {
  const start = '2026-07-13';
  return {
    id,
    createdAt: '2026-07-01T00:00:00Z',
    methodology: 'daniels',
    goal: RaceGoal.parse({ distance: '10k', ...(goalDate ? { date: goalDate } : {}) }),
    startDate: start,
    endDate: addDays(start, weeks.length * 7 - 1),
    weeks: weeks.map((w, wi) => ({
      weekNumber: wi + 1,
      phase: w.phase ? danielsToPlanPhase(w.phase) : 'build',
      ...(w.phase ? { danielsPhase: w.phase } : {}),
      focus: '',
      days: Object.keys(w.days)
        .map(Number)
        .sort((a, b) => a - b)
        .map((day) => {
          const date = addDays(start, wi * 7 + day - 1);
          return { day, date, sessions: (w.days[day] ?? []).map((x) => ({ ...x, date })) };
        }),
    })),
  };
}

function vizEntry(
  date: string,
  status: PlanProgress['entries'][number]['status'],
  actualDistanceM?: number,
): PlanProgress['entries'][number] {
  return {
    key: `${date}.0`,
    date,
    index: 0,
    status,
    ...(actualDistanceM !== undefined ? { actualDistanceM } : {}),
    source: status === 'skipped' ? 'user' : 'matcher',
  };
}

function tStep(distanceM: number): WorkoutStep {
  return {
    kind: 'work',
    intensity: 'T',
    distanceM,
    paceRange: { fastSecPerKm: 255, slowSecPerKm: 255 },
  };
}

const GLYPH_GOLDEN_IDS = ['M-D1', 'T-A1', 'I-D3', 'COMBO-IR'] as const;

function planVisualsFile(): GoldenFile {
  const cases: GoldenCase[] = [];

  // Glyphs: a representative set of library sessions at VDOT 50 (M, T, H-time I
  // reps and an I + R combination), each at its
  // bracket's lower bound. The test suite draws every library id.
  for (const id of GLYPH_GOLDEN_IDS) {
    const steps = danielsWorkout(id, {
      vdot: 50,
      weeklyKm: DANIELS_WORKOUTS[id].bracket.minKm,
    }).steps;
    run(cases, `${id} at VDOT 50`, 'workoutGlyph', { steps, opts: {} }, (i) =>
      workoutGlyph(i.steps as WorkoutStep[], i.opts),
    );
  }
  const glyphEdges: Array<[string, WorkoutStep[], { width?: number; height?: number }]> = [
    ['no steps -> null', [], {}],
    [
      'distance only -> weighted by distance',
      [
        { kind: 'work', intensity: 'T', distanceM: 3000 },
        { kind: 'work', intensity: 'E', distanceM: 1000 },
      ],
      { width: 41, height: 12 },
    ],
    [
      'rest takes time, draws nothing; neighbours merge',
      [
        { kind: 'warmup', intensity: 'E', durationSec: 300 },
        { kind: 'steady', intensity: 'E', durationSec: 300 },
        { kind: 'recovery', intensity: 'rest', durationSec: 60 },
        { kind: 'work', intensity: 'R', durationSec: 60 },
        { kind: 'recovery', intensity: 'walk', durationSec: 60 },
        { kind: 'recovery', intensity: 'jog', durationSec: 60 },
      ],
      { width: 32, height: 10 },
    ],
    [
      '10 segments in 16 units -> gaps narrowed to half the width',
      [
        {
          repeat: 5,
          steps: [
            { kind: 'work', intensity: 'R', durationSec: 20 },
            { kind: 'recovery', intensity: 'walk', durationSec: 20 },
          ],
        },
      ],
      { width: 16 },
    ],
  ];
  for (const [name, steps, opts] of glyphEdges) {
    run(cases, name, 'workoutGlyph', { steps, opts }, (i) => workoutGlyph(i.steps, i.opts));
  }

  // A 17-week season: phases from seasonSkeleton, legacy sessions (label/type letters).
  const skeleton = seasonSkeleton(17, { startKm: 50, runsPerWeek: 5, peakKm: 80 });
  const season = vizPlan(
    'plan-visuals-17',
    skeleton.map((w) => {
      const km = w.weeklyKm;
      // Phase I: easy + long; II: R + long; III: T + I + long; IV: T + an M long run.
      // Planned km follow the skeleton: the long run takes what the sessions leave.
      const p = w.danielsPhase;
      const days: Record<number, WorkoutSuggestion[]> = {
        2: [
          p === 'I'
            ? vizSession('easy', 8)
            : vizSession(p === 'II' ? 'repetition' : 'threshold', 8, p === 'II' ? 'R' : 'T'),
        ],
      };
      if (p === 'III') days[4] = [vizSession('interval', 9, 'I')];
      days[7] = [
        vizSession('long', Math.max(10, km - (p === 'III' ? 17 : 8)), p === 'IV' ? 'M' : undefined),
      ];
      if (w.weekNumber === 17) days[7] = [vizSession('race', 10)];
      return { phase: w.danielsPhase, days };
    }),
    addDays('2026-07-13', 16 * 7 + 6),
  );
  const progress: PlanProgress = {
    planId: season.id,
    updatedAt: '2026-09-10T00:00:00Z',
    overrides: [],
    entries: [
      vizEntry('2026-07-14', 'completed', 8200),
      vizEntry('2026-07-15', 'partial', 4100),
      vizEntry('2026-07-16', 'missed'),
      vizEntry('2026-09-08', 'completed', 10_400),
      vizEntry('2026-09-10', 'skipped'),
    ],
  };
  run(
    cases,
    '17-week season in week 9 with progress',
    'seasonStrip',
    { plan: season, progress, asOf: '2026-09-10T07:00:00Z' },
    (i) => seasonStrip(i.plan, i.progress, i.asOf),
  );

  // A short plan for the other summary branches.
  const short = vizPlan(
    'plan-visuals-2',
    [
      { phase: 'I', days: { 2: [vizSession('threshold', 8, 'T')], 7: [vizSession('long', 12)] } },
      { days: { 2: [vizSession('interval', 6, 'I')], 7: [vizSession('race', 10)] } },
    ],
    '2026-07-26',
  );
  const done: PlanProgress = {
    planId: short.id,
    updatedAt: '2026-07-27T00:00:00Z',
    overrides: [],
    entries: [vizEntry('2026-07-14', 'completed', 8000)],
  };
  const shortCases: Array<[string, PlanProgress | null, string, Units]> = [
    ['before the start', null, '2026-07-01', 'metric'],
    ['week 1 with progress', done, '2026-07-16', 'metric'],
    ['race week without a phase, miles', null, '2026-07-22', 'imperial'],
    ['after the plan', done, '2026-08-10', 'metric'],
  ];
  for (const [name, prog, asOf, units] of shortCases) {
    run(cases, name, 'planA11ySummary', { plan: short, progress: prog, asOf, units }, (i) =>
      planA11ySummary(i.plan, i.progress ?? undefined, i.asOf, i.units),
    );
  }

  // Caps bars: one week around library and hand-built sessions.
  const capWeek = (name: string, days: Record<number, WorkoutSuggestion[]>) => {
    const week = vizPlan('caps', [{ phase: 'III', days }]).weeks[0] as PlanWeek;
    run(cases, name, 'weekIntensityVsCaps', { week }, (i) => weekIntensityVsCaps(i.week));
  };
  capWeek('T and I sessions built for 60 km in a 43 km week', {
    2: [danielsWorkout('T-A1', { vdot: 50, weeklyKm: 60 })],
    3: [vizSession('easy', 10)],
    4: [danielsWorkout('I-A1', { vdot: 50, weeklyKm: 60 })],
    7: [vizSession('long', 15)],
  });
  capWeek('T over its cap in a 50 km week', {
    2: [withSteps(vizSession('threshold', 10), [tStep(10_000)])],
    4: [vizSession('easy', 40)],
  });
  capWeek('T near its cap (at) in a 50 km week', {
    2: [withSteps(vizSession('threshold', 5), [tStep(4600)])],
    4: [vizSession('easy', 45.4)],
  });
  capWeek('mixed I and R halve both caps', {
    2: [danielsWorkout('COMBO-IR', { vdot: 50, weeklyKm: 70 })],
    4: [vizSession('easy', 50)],
  });
  capWeek('long run over 150 min', {
    2: [vizSession('easy', 80)],
    7: [{ ...vizSession('long', 20), targetDurationSec: 9600 }],
  });

  for (const [vdot, units] of [
    [30, 'metric'],
    [50, 'metric'],
    [50, 'imperial'],
  ] as const) {
    run(cases, `VDOT ${vdot} ${units}`, 'paceLadder', { vdot, units }, (i) =>
      paceLadder(i.vdot, i.units),
    );
  }

  const SRC = 'packages/core/src/coach/plan-visuals.ts';
  return {
    file: 'plan-visuals.json',
    description:
      'Plan visual data for the "Lanes and splits" views (PLAN-040): workout glyphs, season strip, caps bars, pace ladder and the accessible summary sentence (not ported to Kotlin yet).',
    functions: {
      workoutGlyph: SRC,
      seasonStrip: SRC,
      weekIntensityVsCaps: SRC,
      paceLadder: SRC,
      planA11ySummary: SRC,
    },
    notes: [
      'workoutGlyph(steps, { width = 64, height = 20 }): flatten repeats; weight each leaf by stepAmount().durationSec, or by distanceM when no leaf has a time; drop zero weights; merge neighbours with the same level and zone. Levels: rest 0, walk/jog 1 (zone "recovery"), E 2, M 3, T 4, I 5, R 6. gap = min(1, width * 0.5 / (n - 1)); bar width = weight / total * (width - gap * (n - 1)); h = height * level / 6, y = height - h. d: "M{x0} {y}H{x1}V{height}H{x0}Z" per level > 0, numbers rounded to 2 dp without trailing zeros. Output x, y, w, h rounded to 2 dp. null without steps.',
      'seasonStrip: week n covers plan.startDate + 7(n - 1) .. + 6. plannedKm = run sessions (not rest/cross_training) targetDistanceM else step totals; completedKm = actualDistanceM of completed/partial progress entries dated in the week; both / 1000 rounded to 1 dp. Quality letter: with steps, the M/T/I/R intensity (sessionWorkVolume) with the most work seconds, ties to the faster; without steps, an M/T/I/R label, else tempo/threshold T, interval I, repetition R; never race or rest. isRaceWeek: a race session or the goal date in the week. Bands: consecutive weeks with the same danielsPhase.',
      'weekIntensityVsCaps: W = run distance. Zone km: structured sessions add sessionTotals byIntensity M/T/I/R distance and the rest of the session to E; unstructured sessions add their whole distance to their quality letter, else E. sharePct = km / W * 100 (1 dp). M/T/I/R cap: per structured session, sessionWorkVolume volume vs sessionEffectiveCaps (the guardrail caps); the session with the highest volume / cap ratio binds; over when volume > cap + 1 m, at when volume >= 0.9 cap, else under; no such session -> volume 0 and the base danielsVolumeCaps cap. long: the longest type-long run vs danielsVolumeCaps(W).longM (+1 m) and 9000 s, the worse status.',
      'paceLadder: danielsPaces(vdot); per unit = round(secPerKm) or round(secPerMile); per 400 = round(secPer400) of the same pace set (E slow/fast, M, T, I, R). Axis slow = ceil(E slow / 30) * 30, fast = floor(R / 30) * 30; pos(sec) = (slow - sec) / (slow - fast) rounded to 4 dp; ticks every 30 s from slow to fast. Labels m:ss, ranges slow-fast with an en dash (U+2013), collapsed when equal.',
      'planA11ySummary: built from seasonStrip; km (or km / 1.609344 for imperial) rounded to whole numbers; counts 0-10 as words ("no", "one", ...); "N of M km done" only with progress, else "M km planned".',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// Week templates (PLAN-021) and the Daniels season builder (PLAN-023)
// ---------------------------------------------------------------------------

function weekTemplateFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const runDays of [1, 3, 4, 6, 7]) {
    for (const distance of ['10k', 'marathon'] as const) {
      run(
        cases,
        `${runDays} run days, ${distance}`,
        'qualityCountForRunDays',
        { runDays, distance },
        (i) => qualityCountForRunDays(i.runDays, i.distance),
      );
    }
  }
  for (const [phase, phaseWeek] of [
    ['I', 1],
    ['I', 3],
    ['I', 4],
    ['II', 1],
    ['IV', 2],
  ] as const) {
    run(cases, `phase ${phase} week ${phaseWeek}`, 'stridesDue', { phase, phaseWeek }, (i) =>
      stridesDue(i.phase, i.phaseWeek),
    );
  }
  const prefsCases: Array<
    [string, PlanPreferencesInput, DanielsPhase, RaceDistance, number, number?]
  > = [
    ['defaults (5 days, Sunday long run), phase II', {}, 'II', '10k', 1],
    ['3 run days, phase III', { runDaysPerWeek: 3 }, 'III', '5k', 1],
    ['4 run days, phase I week 1 (no strides yet)', { runDaysPerWeek: 4 }, 'I', '10k', 1],
    ['4 run days, phase I week 4 (strides due)', { runDaysPerWeek: 4 }, 'I', '10k', 4],
    ['6 run days, phase IV', { runDaysPerWeek: 6 }, 'IV', 'half', 1],
    ['7 run days asked: 6 runs + 1 rest, three Q', { runDaysPerWeek: 7 }, 'II', '10k', 1],
    ['7 run days, marathon caps Q at 2', { runDaysPerWeek: 7 }, 'III', 'marathon', 1],
    ['long run on Saturday', { runDaysPerWeek: 5, longRunDay: 6 }, 'II', '10k', 1],
    ['preferred Q days Tue/Thu', { runDaysPerWeek: 5, qualityDays: [2, 4] }, 'III', '10k', 1],
    [
      'preferred Q days back to back (Tue/Wed): one moves',
      { runDaysPerWeek: 5, qualityDays: [2, 3] },
      'III',
      '10k',
      1,
    ],
    [
      'unavailable Mon-Wed: fewer runs, warnings',
      { runDaysPerWeek: 6, unavailableDays: [1, 2, 3] },
      'II',
      '10k',
      1,
    ],
    [
      'long-run day unavailable: the long run moves',
      { runDaysPerWeek: 5, longRunDay: 7, unavailableDays: [7] },
      'II',
      'half',
      1,
    ],
    [
      'only two days available: Q1 kept, Q2 dropped',
      { runDaysPerWeek: 5, unavailableDays: [1, 2, 3, 4, 5] },
      'III',
      '10k',
      1,
    ],
  ];
  // #1162: a plan for a Saturday race has weeks that start on Sunday (7).
  prefsCases.push(
    ['weeks start on Sunday: the Sunday long run is day 1', {}, 'II', '10k', 1, 7],
    [
      'weeks start on Thursday: weekday preferences and warnings',
      { runDaysPerWeek: 5, longRunDay: 6, qualityDays: [2, 3], unavailableDays: [1, 6] },
      'III',
      '10k',
      1,
      4,
    ],
  );
  for (const [name, prefs, phase, distance, phaseWeek, firstWeekday] of prefsCases) {
    run(
      cases,
      name,
      'weekTemplate',
      {
        prefs,
        danielsPhase: phase,
        distance,
        opts: { phaseWeek, ...(firstWeekday ? { firstWeekday } : {}) },
      },
      (i) => weekTemplate(i.prefs, i.danielsPhase, i.distance, i.opts),
    );
  }
  const slots = (spec: string) =>
    spec.split(' ').map((slot, k) => ({ day: k + 1, slot: slot as WeekSlotKind }));
  for (const [name, spec] of [
    ['valid layout', 'rest Q1 E Q2 E E L'],
    ['Q on consecutive days', 'rest Q1 Q2 E E E L'],
    ['Q the day before the long run', 'E Q1 E E E Q2 L'],
    ['Sunday Q wraps onto Monday Q', 'Q1 E E Q2 E rest Q3'],
  ] as const) {
    run(cases, name, 'templateSpacingViolations', { days: slots(spec) }, (i) =>
      templateSpacingViolations(i.days),
    );
  }
  return {
    file: 'week-template.json',
    description:
      'Week templates (PLAN-021): where the long run, the Q sessions, the E days (with strides) and the rest days fall, from the athlete preferences (not ported to Kotlin yet).',
    functions: {
      qualityCountForRunDays: 'packages/core/src/coach/week-template.ts',
      stridesDue: 'packages/core/src/coach/week-template.ts',
      weekTemplate: 'packages/core/src/coach/week-template.ts',
      templateSpacingViolations: 'packages/core/src/coach/week-template.ts',
    },
    notes: [
      'weekTemplate: exhaustive search over the 7-day week (run days, long-run day, Q days) under the hard rules (unavailable days rest, at least 1 rest day, so 7 asked run days give 6 runs + 1 rest; no Q the day before another Q or the long run, checked cyclically: day 7 is followed by day 1). Score, lexicographic, larger wins: Q count (up to qualityCountForRunDays of the asked days), strides room (2 E days when due), run days, long run on longRunDay, Q on qualityDays, min cyclic gap between hard days, min cyclic gap between run days, a rest day after the long run, then -qMask and -runMask (bit d-1 per day). Q numbered in calendar order; the first 2 E days get strides when due.',
      'qualityCountForRunDays: 1 for <= 3, 2 for 4-6, 3 for 7; marathon at most 2. stridesDue: phase I from week 4, every later phase always.',
      'Warnings are sorted by RELAXATION_ORDER (rest, strides, Q3, Q2, Q1) and their messages are part of the contract.',
    ],
    cases,
  };
}

/** A compact projection of a Daniels plan: steps are pinned through their Daniels-notation description. */
function danielsPlanView(r: ReturnType<typeof buildDanielsPlan>) {
  return {
    summary: r.plan.summary,
    kind: r.plan.kind,
    methodology: r.plan.methodology,
    startDate: r.plan.startDate,
    endDate: r.plan.endDate,
    repairs: r.repairs.map((v) => v.rule),
    ...(r.unrepaired
      ? {
          unrepairedM: r.unrepaired.weeks.map((w) =>
            w.days.map((d) => d.sessions[0].targetDistanceM ?? null),
          ),
        }
      : {}),
    warnings: r.validation.violations.map((v) => `${v.rule}@${v.weekNumber ?? '-'}`),
    ...(r.marathon
      ? {
          marathon: {
            goalVdot: r.marathon.goalVdot,
            trainingVdot: r.marathon.trainingVdot,
            mPaceSecPerKm: r.marathon.mPaceSecPerKm,
            vickersMarathonSec: r.marathon.vickersMarathonSec ?? null,
            baseWeeks: r.marathon.baseWeeks,
            longRuns30k: r.marathon.longRuns30k,
            longestFinalWeeksM: r.marathon.longestFinalWeeksM,
            volumeTier: r.marathon.volumeTier,
            advisories: r.marathon.advisories,
          },
        }
      : {}),
    // #1219: only when the runner asked for longer long runs.
    ...(r.extraLongRuns ? { extraLongRuns: r.extraLongRuns } : {}),
    weeks: r.plan.weeks.map((w) => ({
      weekNumber: w.weekNumber,
      ...(w.extraLongRun ? { extraLongRun: true } : {}),
      phase: w.phase,
      danielsPhase: w.danielsPhase,
      focus: w.focus,
      targetDistanceKm: w.targetDistanceKm,
      targetTss: w.targetTss,
      days: w.days.map((d) => {
        const s = d.sessions[0];
        return s.type === 'rest'
          ? [d.day, 'rest']
          : [
              d.day,
              s.type,
              s.libraryId ?? null,
              s.targetDistanceM ?? null,
              s.targetDurationSec ?? null,
              s.targetTss ?? null,
              s.steps ? s.description : null,
            ];
      }),
    })),
  };
}

function danielsPlanFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const base = { startDate: '2027-01-04', asOf: now, planId: 'golden' };
  const plans: Array<[string, DanielsPlanParams]> = [
    [
      '10k, 8 weeks, 5 run days, 50 km/week, VDOT 50, race on the goal date',
      {
        ...base,
        goal: { distance: '10k', date: '2027-02-28', goalTimeSec: 2520 },
        vdot: 50,
        recentWeeklyKm: 50,
        weeks: 8,
        preferences: { runDaysPerWeek: 5 },
      },
    ],
    [
      'half, 12 weeks, 6 run days, 70 km/week, VDOT 55, 30-day longest run 18 km',
      {
        ...base,
        goal: { distance: 'half', date: '2027-03-28', name: 'Spring Half' },
        vdot: 55,
        recentWeeklyKm: 70,
        longestRecentRunM: 18_000,
        weeks: 12,
        preferences: { runDaysPerWeek: 6, longRunDay: 7 },
      },
    ],
    [
      'marathon 2Q (PLAN-024), 18 weeks, 5 run days, 60 km/week peak, VDOT 50, 10k in 42:00',
      {
        ...base,
        goal: { distance: 'marathon', date: '2027-05-09', name: 'Spring Marathon' },
        vdot: 50,
        recentWeeklyKm: 60,
        peakKm: 60,
        weeks: 18,
        entry: { skipPhaseI: true },
        recentRace: { distanceM: 10_000, timeSec: 2520 },
        preferences: { runDaysPerWeek: 5, longRunDay: 7 },
      },
    ],
    [
      '10k on a Saturday, 6 weeks, no Mondays or Wednesdays, in miles (#1162, #1163, #1166)',
      {
        ...base,
        goal: { distance: '10k', date: '2027-02-27' },
        vdot: 50,
        recentWeeklyKm: 50,
        weeks: 6,
        preferences: { runDaysPerWeek: 5, longRunDay: 7, unavailableDays: [1, 3], units: 'mi' },
      },
    ],
    [
      'marathon in 8 weeks on 3 run days: a long run over its share of the week is repaired (#1088)',
      {
        ...base,
        goal: { distance: 'marathon', date: '2027-02-28' },
        vdot: 45,
        recentWeeklyKm: 30,
        recentRuns: [
          { date: '2026-12-25', distanceM: 14_000 },
          { date: '2026-12-30', distanceM: 8_000 },
        ],
        weeks: 8,
        preferences: { runDaysPerWeek: 3, longRunDay: 7 },
      },
    ],
    [
      '5k in 4 weeks from a low fitness score: the first weeks are scaled down (#1088)',
      {
        ...base,
        goal: { distance: '5k', date: '2027-01-31' },
        vdot: 45,
        recentWeeklyKm: 78,
        recentRuns: [{ date: '2026-12-31', distanceM: 12_000 }],
        weeks: 4,
        preferences: { runDaysPerWeek: 6, longRunDay: 7 },
        athleteContext: { seedCtl: 10, seedAtl: 10, experienceLevel: 'intermediate' },
      },
    ],
  ];
  // #1219: the option for longer marathon long runs, on and refused.
  const extra = (
    km: number,
    vdot: number,
    longestKm: number,
    over: Partial<DanielsPlanParams> = {},
  ): DanielsPlanParams => ({
    ...base,
    goal: { distance: 'marathon', date: '2027-05-09' },
    vdot,
    recentWeeklyKm: km,
    longestRecentRunM: longestKm * 1000,
    weeks: 18,
    entry: { skipPhaseI: true },
    preferences: { runDaysPerWeek: 5, longRunDay: 7, extraLongRuns: true },
    ...over,
  });
  plans.push(
    ['longer long runs (#1219): on, 60 km a week', extra(60, 50, 18)],
    ['longer long runs: on, 75 km a week', extra(75, 50, 22.5)],
    [
      'longer long runs: on, 75 km a week, a new plan that starts with base weeks',
      extra(75, 50, 22.5, { entry: {} }),
    ],
    [
      'longer long runs: on in a return after missed training, not in its first weeks',
      extra(75, 50, 22.5, { weekMaxKm: [50, 55, 60] }),
    ],
    ['longer long runs: refused, 28 km takes more than 3 hours', extra(75, 37.4, 22.5)],
    [
      'longer long runs: refused, too few km a week, in miles',
      extra(50, 50, 18, {
        preferences: { runDaysPerWeek: 5, longRunDay: 7, units: 'mi', extraLongRuns: true },
      }),
    ],
  );
  for (const [name, params] of plans) {
    run(cases, name, 'buildDanielsPlan', { params }, (i) =>
      danielsPlanView(buildDanielsPlan(i.params as DanielsPlanParams)),
    );
  }
  for (const [cls, phase, phaseWeek, rotationWeek, build] of [
    ['10k', 'I', 1, 0, false],
    ['5k', 'II', 1, 1, false],
    ['5k', 'II', 3, 3, false],
    ['10k', 'III', 1, 4, false],
    ['10k', 'III', 2, 5, false],
    ['10k', 'III', 2, 5, true],
    ['10k', 'IV', 1, 6, false],
    ['10k', 'IV', 2, 7, false],
    ['half', 'II', 1, 1, false],
    ['half', 'III', 1, 2, false],
  ] as const) {
    run(
      cases,
      `${cls} phase ${phase} week ${phaseWeek}${build ? ' (build)' : ''}`,
      'weekEmphasis',
      { cls, phase, phaseWeek, rotationWeek, build },
      (i) => weekEmphasis(i.cls, i.phase, i.phaseWeek, i.rotationWeek, i.build),
    );
  }
  const steps: WorkoutStep[] = [
    {
      kind: 'warmup',
      intensity: 'E',
      durationSec: 600,
      paceRange: { fastSecPerKm: 300, slowSecPerKm: 330 },
    },
    {
      repeat: 5,
      steps: [
        {
          kind: 'work',
          intensity: 'I',
          distanceM: 1000,
          paceRange: { fastSecPerKm: 230, slowSecPerKm: 230 },
        },
        { kind: 'recovery', intensity: 'jog', durationSec: 180 },
      ],
    },
    {
      kind: 'steady',
      intensity: 'M',
      durationSec: 900,
      paceRange: { fastSecPerKm: 270, slowSecPerKm: 270 },
    },
    {
      kind: 'cooldown',
      intensity: 'E',
      durationSec: 600,
      paceRange: { fastSecPerKm: 300, slowSecPerKm: 330 },
    },
  ];
  run(
    cases,
    'I + M session at threshold 3.9 m/s',
    'structuredSessionTss',
    { steps, threshold: 3.9 },
    (i) => structuredSessionTss(i.steps, i.threshold),
  );
  for (const w of [18, 17, 16, 15, 4, 1]) {
    run(cases, `${w} weeks to race`, 'marathon2QWeek', { weeksToRace: w }, (i) =>
      marathon2QWeek(i.weeksToRace),
    );
  }
  for (const w of [18, 17, 16]) {
    run(
      cases,
      `${w} weeks to race, longer long runs`,
      'marathon2QWeek',
      { weeksToRace: w, extraLongRuns: true },
      (i) => marathon2QWeek(i.weeksToRace, i.extraLongRuns),
    );
  }
  // #1219: each limit of the option, on it and just past it.
  const ready: ExtraLongRunCheck = {
    marathon: true,
    weeks: 18,
    runDays: 4,
    recentWeeklyKm: 55,
    peakKm: 71.5,
    minRunSec: 10_800,
    longestRecentM: 18_000,
    underWay: false,
    imperial: false,
  };
  const checks: Array<[string, Partial<ExtraLongRunCheck>]> = [
    ['on every limit', {}],
    ['not a marathon', { marathon: false }],
    ['3 weeks to go', { weeks: 3 }],
    ['3 run days', { runDays: 3 }],
    ['54.9 km a week', { recentWeeklyKm: 54.9 }],
    ['54.9 km a week, in miles', { recentWeeklyKm: 54.9, imperial: true }],
    ['1 second over 180 minutes', { minRunSec: 10_801 }],
    ['28 km is just over 40%', { peakKm: 69.9 }],
    ['28 km is 40%', { peakKm: 70 }],
    ['longest run 17.9 km', { longestRecentM: 17_900 }],
    ['14 weeks, longest run 19.9 km', { weeks: 14, longestRecentM: 19_900 }],
    ['12 weeks, no run', { weeks: 12, longestRecentM: 0 }],
    ['12 weeks, 22 km', { weeks: 12, longestRecentM: 22_000 }],
    ['a plan under way, 9 weeks, 23.9 km', { weeks: 9, longestRecentM: 23_900, underWay: true }],
    ['a plan under way, no run', { weeks: 9, longestRecentM: 0, underWay: true }],
  ];
  for (const [name, over] of checks) {
    run(cases, name, 'extraLongRunRefusal', { check: { ...ready, ...over } }, (i) => {
      const refusal = extraLongRunRefusal(i.check);
      return refusal ? { refusal, reason: extraLongRunReason(refusal, i.check) } : null;
    });
  }
  for (const [w, current, goal] of [
    [18, 50, 50],
    [12, 50, 50],
    [6, 50, 50],
    [18, 50, 56],
    [6, 50, 46],
    [20, 45, undefined],
  ] as const) {
    run(
      cases,
      `${w} weeks out, current ${current}, goal ${goal ?? 'none'}`,
      'marathonTrainingVdot',
      { weeksToRace: w, currentVdot: current, ...(goal !== undefined ? { goalVdot: goal } : {}) },
      (i) => marathonTrainingVdot(i.weeksToRace, i.currentVdot, i.goalVdot),
    );
  }
  for (const [weeks, entry] of [
    [12, {}],
    [12, { skipPhaseI: true }],
    [24, { skipPhaseI: true }],
    [12, { returningFromBreak: true }],
  ] as const) {
    run(
      cases,
      `${weeks} weeks, ${JSON.stringify(entry)}`,
      'marathonBaseWeeks',
      { weeks, entry },
      (i) => marathonBaseWeeks(i.weeks, i.entry),
    );
  }
  for (const [weeks, count] of [
    [18, 3],
    [18, 5],
    [8, 3],
  ] as const) {
    run(cases, `${weeks} 2Q weeks, ${count} runs`, 'marathonLong30kWeeks', { weeks, count }, (i) =>
      marathonLong30kWeeks(i.weeks, i.count),
    );
  }
  return {
    file: 'daniels-plan.json',
    description:
      'Daniels season builder for 5k, 10k and half marathon (PLAN-023) and the marathon 2Q programme (PLAN-024): phases, hold-then-step weekly km, week templates filled from the workout library by phase emphasis, the half-marathon rotation, taper and race week, validated and repaired (not ported to Kotlin yet).',
    functions: {
      buildDanielsPlan: 'packages/core/src/coach/daniels-plan.ts',
      weekEmphasis: 'packages/core/src/coach/daniels-plan.ts',
      structuredSessionTss: 'packages/core/src/coach/daniels-plan.ts',
      marathon2QWeek: 'packages/core/src/coach/marathon-plan.ts',
      extraLongRunRefusal: 'packages/core/src/coach/extra-long-runs.ts',
      marathonTrainingVdot: 'packages/core/src/coach/marathon-plan.ts',
      marathonBaseWeeks: 'packages/core/src/coach/marathon-plan.ts',
      marathonLong30kWeeks: 'packages/core/src/coach/marathon-plan.ts',
    },
    notes: [
      'buildDanielsPlan output is projected: { summary, kind, methodology, startDate, endDate, repairs: [rule], warnings: ["rule@week"], weeks: [{ weekNumber, phase, danielsPhase, focus, targetDistanceKm, targetTss, days: [[day, "rest"] | [day, type, libraryId, targetDistanceM, targetDurationSec, targetTss, description when the session has steps]] }] }, plus unrepairedM (the targetDistanceM of every day as built, by week) when repairPlan changed the plan. The description is describeSteps(steps) and pins the structure.',
      'Assembly: allocateDanielsPhases -> per week progressWeeklyKm (hold 3, step min(16, 1.6 x runs)) from recentWeeklyKm, phase II <= phaseIICapKm, peak default 1.3 x current -> weekTemplate -> Q slots from weekEmphasis (workoutsFor(family, plannedKm, { vdot }), rotating by uses per family; H = I ids whose title has " H ") trimmed to caps and fitted under the single-run limit -> long run and E days sized under the long-run share, 44% of minutes, 150 min and the spike limit -> cool-downs padded when the week is short -> TSS ramp held to 1.3 x the previous week -> applyTaper -> validatePlan + validateDanielsTaper -> repairPlan when invalid.',
      'weekEmphasis: phase I no Q; half odd rotation weeks [T, R] with the long run, even [T, I] with an M session in the long-run slot; 5k/10k phase II [R, T, R], every third phase-II week [H, M, R]; phase III [I, T or M (odd/even week), R], build III-lite drops the third; phase IV [T, R or I (odd/even), T].',
      'structuredSessionTss: per step intensity, minutes x the makeSession TSS per hour of easy (E), recovery (jog), tempo (M), threshold (T), interval (I), repetition (R); walk and rest 0; rounded.',
      'Marathon (PLAN-024, DRF4 ch. 16): base weeks (marathonBaseWeeks) then the last N weeks of the 18-week 2Q template. marathon2QWeek(weeksToRace): Q1 rotates M -> TLT -> long from 18 weeks out, Q2 T -> IR -> T; fraction of the peak M 1.0, TLT 0.8, long 1.0. Week km = min(hold-then-step level, fraction x peak). Q1 sits in the long-run slot (M: COMBO-MT, or COMBO-SPLITM from 114 km, then the Table 4.1 M ids in turn; TLT: COMBO-TLT, else the long run); Q2 in the template Q slot farthest from it (never the day after it), the other Q slots E; taper weeks hold the long run and T. marathonTrainingVdot: min(current, goal - 2) +1 per 6 weeks inside 12 weeks out, never above current; goal = vdotFromEffort(goal time) or current. M steps slowed to marathonTrainingPaceSecPerKm (Vickers model 1 from recentRace at the peak volume under 80 km/week). Long run <= min(share cap, 150 min, spike limit, 35 km) and under 30 km outside marathonLong30kWeeks (the latest count long-run weeks from 4 weeks out). The marathon view adds a projection of the result marathon info.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// PLAN-026: the builder inputs every plan surface derives from history
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Disruptions (PLAN-033): breaks, illness and readiness
// ---------------------------------------------------------------------------

const D_START = '2026-03-02';
/** One 7-letter string per week (R rest, E easy 45 or `easyMin`, Q threshold 50, L long 90, X race 40 min). */
function disruptionHandPlan(spec: string[], phases: PlanPhase[] = [], easyMin = 45): TrainingPlan {
  const make: Record<string, (date: string) => WorkoutSuggestion> = {
    R: (date) => makeSession('rest', 0, 3.8, { date }),
    E: (date) => makeSession('easy', easyMin, 3.8, { date }),
    Q: (date) => makeSession('threshold', 50, 3.8, { date }),
    L: (date) => makeSession('long', 90, 3.8, { date }),
    X: (date) => makeSession('race', 40, 3.8, { date }),
  };
  const end = addDays(D_START, spec.length * 7 - 1);
  return {
    id: 'hand',
    createdAt: `${D_START}T00:00:00Z`,
    goal: { distance: '10k', name: '10k', date: end },
    startDate: D_START,
    endDate: end,
    weeks: spec.map((w, wi) =>
      danielsWeekTotals({
        weekNumber: wi + 1,
        phase: phases[wi] ?? 'build',
        focus: 'test',
        days: [...w].map((c, di) => {
          const date = addDays(D_START, wi * 7 + di);
          return {
            day: di + 1,
            date,
            sessions: [(make[c] as (d: string) => WorkoutSuggestion)(date)],
          };
        }),
      }),
    ),
  };
}

/** Six weeks of 5 runs a week before D_START, then every plan session before `asOf - missed` run as planned. */
function disruptionLived(plan: TrainingPlan, km: number, asOf: string, missed: number) {
  const runs: Array<{ date: string; distanceM: number; sportType: string }> = [];
  for (let k = 1; k <= 42; k++) {
    const dow = k % 7;
    if (dow === 0 || dow === 3) continue;
    runs.push({
      date: addDays(D_START, -k),
      distanceM: (dow === 1 ? km * 0.3 : (km * 0.7) / 4) * 1000,
      sportType: 'run',
    });
  }
  const entries: PlanProgress['entries'] = [];
  const cut = addDays(asOf, -missed);
  for (const s of planSessions(plan)) {
    if (s.date >= asOf) continue;
    const planned = s.session.targetDistanceM ?? 0;
    const base = { key: s.key, date: s.date, index: s.index };
    if (s.date >= cut || planned <= 0) {
      entries.push({ ...base, status: 'missed', source: 'matcher' });
      continue;
    }
    runs.push({ date: s.date, distanceM: planned, sportType: 'run' });
    entries.push({
      ...base,
      status: 'completed',
      actualDistanceM: planned,
      activityId: `a-${s.key}`,
      source: 'matcher',
    });
  }
  const dailyLoads = runs.map((r) => ({ date: r.date, durationSec: 3600 }));
  const progress: PlanProgress = { planId: plan.id, updatedAt: asOf, entries, overrides: [] };
  return { runs, dailyLoads, progress };
}

/** The compact, portable view of a disruption result: what changed and why, and the week loads. */
function disruptionSummary(
  r: { reasons: string[]; changes: unknown[]; changed: boolean; halted: boolean; flags: string[] },
  plan: TrainingPlan | null,
  progress: PlanProgress,
  asOf: string,
) {
  return {
    reasons: r.reasons,
    changes: r.changes,
    changed: r.changed,
    halted: r.halted,
    flags: r.flags,
    revision: plan?.revision ?? null,
    phases: plan?.weeks.map((w) => w.phase) ?? null,
    weekLoads: plan
      ? effectiveWeekLoads(plan, progress, asOf).map((l) => ({
          weekNumber: l.weekNumber,
          km: Number(l.km.toFixed(3)),
          tss: Number(l.tss.toFixed(2)),
          quality: l.quality,
        }))
      : null,
  };
}

function disruptionsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const days of [0, 1, 2, 3, 6, 7, 13, 14, 27, 28, 60]) {
    run(cases, `${days} days`, 'gapBand', { days }, (i) => gapBand(i.days));
  }
  for (const days of [1, 6, 7, 10, 28, 29, 56, 57]) {
    run(cases, `${days} days`, 'gapReturnDays', { days }, (i) => gapReturnDays(i.days));
  }
  for (const text of [
    '',
    'legs felt great',
    'I have a head cold and a runny nose',
    'sore throat, sneezing',
    'fever and body aches',
    'stomach bug, vomiting',
    'chest congestion and a chesty cough',
    'had a cold, now chest pain',
    'palpitations on the run',
    'disproportionate breathlessness on easy runs',
    'ran in the cold this morning',
    ...RULED_OUT_NOTES,
    ...STILL_ILL_NOTES,
    ...STILL_STOP_NOTES,
  ]) {
    run(cases, text || '(empty)', 'classifyIllness', { text }, (i) => classifyIllness(i.text));
  }

  const HAND = ['RQEEERL', 'RQEEERL', 'RQEEERL', 'REEEERX'];
  for (const [name, spec, asOf, missed] of [
    ['planned rest only', HAND, '2026-03-10', 0],
    ['2 days, Q missed', HAND, '2026-03-11', 2],
    ['4 days', HAND, '2026-03-13', 4],
  ] as const) {
    run(cases, name, 'detectGap', { spec, asOf, missed }, (i) => {
      const plan = disruptionHandPlan([...i.spec]);
      const lived = disruptionLived(plan, 40, i.asOf, i.missed);
      return detectGap(lived.progress, lived.dailyLoads, i.asOf);
    });
  }

  // Rides in place of runs (#1102): a break from running, unless it is too short to ease anything.
  for (const [name, asOf, missed, rideDays] of [
    ['4 days on the bike: a break from running', '2026-03-13', 4, [1, 2, 3, 4]],
    ['2 days on the bike: not a break', '2026-03-11', 2, [1, 2]],
    ['4 days off with one ride: the longer break from running', '2026-03-13', 4, [2]],
    ['no rides: the same break as before', '2026-03-13', 4, []],
    ['rest, then a ride today: the break is not over', '2026-03-13', 4, [0]],
    ['a planned rest day, then a ride today: there is no break yet', '2026-03-10', 1, [0]],
    ['2 days off, then a ride: still no run', '2026-03-12', 3, [1]],
  ] as [string, string, number, number[]][]) {
    run(cases, name, 'detectRunningGap', { spec: HAND, asOf, missed, rideDays }, (i) => {
      const plan = disruptionHandPlan([...i.spec]);
      const lived = disruptionLived(plan, 40, i.asOf, i.missed);
      const rode = i.rideDays.map((n) => ({ date: addDays(i.asOf, -n), durationSec: 5400 }));
      return detectRunningGap(
        lived.progress,
        [...lived.dailyLoads, ...rode],
        lived.dailyLoads,
        i.asOf,
      );
    });
  }

  // adaptForGap: every band. 1-6 days on the hand plan; 7+ on a 12-week Daniels 10k
  // (buildAthletePlan from 50 km/week at VDOT 50, goal 40:00) re-planned through replan.
  const gapCases: Array<[string, 'hand' | 'daniels', string, number]> = [
    ['carry on: the missed Q moves 48 h on', 'hand', '2026-03-11', 2],
    ['resume at 80%', 'hand', '2026-03-13', 4],
    ['9 days: short return', 'daniels', '2026-04-15', 9],
    ['20 days: long return, goal downgrade', 'daniels', '2026-04-15', 20],
    ['30 days: regenerate, move the race', 'daniels', '2026-04-15', 30],
  ];
  for (const [name, kind, asOf, missed] of gapCases) {
    run(cases, name, 'adaptForGap', { kind, asOf, missed }, (i) => {
      const plan =
        i.kind === 'hand'
          ? disruptionHandPlan(HAND)
          : buildAthletePlan(
              danielsPlanInputs({
                profile: profile({}),
                runs: disruptionLived(disruptionHandPlan(HAND), 50, D_START, 0).runs,
                asOf: addDays(D_START, -1),
                currentVdot: { vdot: 50, source: 'race' },
              }),
              {
                goal: {
                  distance: '10k',
                  name: '10k',
                  goalTimeSec: 2400,
                  date: addDays(D_START, 83),
                },
                startDate: D_START,
                weeks: 12,
                asOf: D_START,
                planId: 'p',
              },
            ).result.plan;
      const lived = disruptionLived(plan, i.kind === 'hand' ? 40 : 50, i.asOf, i.missed);
      const gap = detectGap(lived.progress, lived.dailyLoads, i.asOf);
      const r = adaptForGap(plan, lived.progress, gap, {
        asOf: i.asOf,
        profile: profile({}),
        runs: lived.runs,
        currentVdot: { vdot: 50, source: 'race' },
      });
      return {
        gap,
        vdot: r.vdot,
        predictionWidenPct: r.predictionWidenPct,
        suggestedGoalSec: r.suggestedGoalSec ?? null,
        moveRace: r.moveRace ?? null,
        returnPhases: r.returnPlan?.phases ?? null,
        ...disruptionSummary(r, r.plan, lived.progress, i.asOf),
      };
    });
  }

  // Rides that end the rest but not the break from running: the resolver's factor covers `rested` days, the break is longer.
  for (const [name, days, rested] of [
    ['10 days without running, 8 of them rest', 10, 8],
    ['20 days without running, 9 of them rest, goal downgrade', 20, 9],
    ['10 days, all rest: nothing left to apply', 10, 10],
    ['10 days, no rest long enough for a factor', 10, 0],
  ] as [string, number, number][]) {
    run(cases, name, 'gapVdotAfterRides', { asOf: '2026-04-15', days, rested, vdot: 50 }, (i) => {
      const factor = detrainingFactor(i.rested);
      const plan = disruptionHandPlan(HAND);
      const goal = { ...plan.goal, goalTimeSec: 2400 };
      const gap = {
        days: i.days,
        band: gapBand(i.days),
        firstDay: addDays(i.asOf, -i.days),
        lastDay: addDays(i.asOf, -1),
        ongoing: false,
        missedKeys: [],
      };
      const r = adaptForGap({ ...plan, goal }, null, gap, {
        asOf: i.asOf,
        profile: profile({}),
        runs: [],
        currentVdot: {
          vdot: Number((i.vdot * factor).toFixed(1)),
          source: 'race',
          adjustments:
            i.rested > 0
              ? [{ kind: 'detraining', applied: true, factor, gapDays: i.rested, note: '' }]
              : [],
        },
      });
      return { vdot: r.vdot, suggestedGoalSec: r.suggestedGoalSec ?? null, reason: r.reasons[0] };
    });
  }

  for (const [name, input] of [
    ['head cold, symptom-free 03-12', { note: 'head cold', symptomFreeSince: '2026-03-12' }],
    ['head cold, still ill', { note: 'runny nose' }],
    [
      'fever 4 days, symptom-free 03-11',
      { note: 'fever', sickSince: '2026-03-07', symptomFreeSince: '2026-03-11' },
    ],
    ['stomach bug, still ill', { note: 'stomach bug' }],
    ['chest pain: halt', { note: 'had a cold, now chest pain' }],
    ['no illness', { note: 'legs felt great' }],
  ] as const) {
    run(cases, name, 'adaptForIllness', { asOf: '2026-03-10', ...input }, (i) => {
      const plan = disruptionHandPlan(HAND);
      const lived = disruptionLived(plan, 40, i.asOf, 0);
      const r = adaptForIllness(plan, lived.progress, i);
      return {
        kind: r.kind,
        qualityFrom: r.qualityFrom,
        ...disruptionSummary(r, r.plan, lived.progress, i.asOf),
      };
    });
  }

  // The break rule meets an illness: a missed Q never moves onto a day the illness holds.
  const heldWeek = ['QEEEREL', 'QEEEREL', 'QEEEREL', 'REEEERX'];
  for (const [name, input] of [
    [
      'fever on Monday, two missed days: the missed Q stays off the easy days',
      { asOf: '2026-03-11', missed: 2, note: 'fever', since: '2026-03-09' },
    ],
    [
      'head cold today, two missed days',
      { asOf: '2026-03-11', missed: 2, note: 'head cold', since: '2026-03-11' },
    ],
    [
      'fever on Tuesday, eight missed days: the re-plan leaves the rest day a rest day',
      { asOf: '2026-03-12', missed: 8, note: 'fever', since: '2026-03-10' },
    ],
    [
      'fever on Monday, eight missed days: no run longer than planned',
      { asOf: '2026-03-09', missed: 8, note: 'fever', since: '2026-03-09', easyMin: 20 },
    ],
    ['eight missed days, not ill', { asOf: '2026-03-12', missed: 8 }],
    ['two missed days, not ill: the Q moves', { asOf: '2026-03-11', missed: 2 }],
  ] as [
    string,
    { asOf: string; missed: number; note?: string; since?: string; easyMin?: number },
  ][]) {
    run(cases, name, 'adaptPlanForToday', { spec: heldWeek, easyMin: 30, ...input }, (i) => {
      const plan = disruptionHandPlan(i.spec, [], i.easyMin);
      const lived = disruptionLived(plan, 40, i.asOf, i.missed);
      const r = adaptPlanForToday({
        asOf: i.asOf,
        plan,
        progress: lived.progress,
        dailyLoads: lived.dailyLoads,
        runs: lived.runs,
        profile: profile({}),
        currentVdot: { vdot: 45, source: 'race' },
        note: i.note,
        sickSince: i.since,
        symptomFreeSince: i.since,
        readiness: {},
      });
      return { reasons: r.reasons, changes: r.changes, today: r.today };
    });
  }
  for (const [name, input] of [
    ['no illness', { note: 'legs felt great' }],
    ['a cardiac stop leaves no plan', { note: 'chest pain' }],
    ['head cold, still ill', { note: 'runny nose' }],
    ['head cold, over', { note: 'runny nose', symptomFreeSince: '2026-03-09' }],
    ['fever, still ill', { note: 'fever', sickSince: '2026-03-06' }],
    ['fever, last easy day', { note: 'fever', symptomFreeSince: '2026-03-07' }],
    ['fever, over', { note: 'fever', symptomFreeSince: '2026-03-06' }],
  ] as [string, { note: string; sickSince?: string; symptomFreeSince?: string }][]) {
    run(cases, name, 'illnessHeld', { asOf: '2026-03-10', ...input }, (i) => illnessHeld(i));
  }

  for (const [name, asOf, missed, note] of [
    ['injured on a quality day: rest', '2026-03-10', 0, 'sharp knee pain, injured'],
    ['injured on a rest day: no change', '2026-03-09', 0, 'pulled my calf'],
    ['injured on race day: the race is left alone', '2026-03-29', 0, 'pulled my calf'],
    ['sore only: no change', '2026-03-10', 0, 'sore calf'],
  ] as const) {
    run(cases, name, 'adaptForInjury', { asOf, missed, note }, (i) => {
      const plan = disruptionHandPlan(HAND);
      const lived = disruptionLived(plan, 40, i.asOf, i.missed);
      const r = adaptForInjury(plan, lived.progress, i);
      return disruptionSummary(r, r.plan, lived.progress, i.asOf);
    });
  }

  // #1219: the longer marathon long runs go first after a break, an illness or an injury, and when they are out of reach.
  const longer: ReplanScenario = {
    goal: LONGER_GOAL,
    weeks: 18,
    km: 75,
    vdot: 50,
    asOfDay: 58,
    past: 'done',
    seeded: false,
    todayDone: false,
  };
  for (const [name, past, note, gapDays, raceMoved = 0] of [
    ['all done: no change', 'done', undefined, 0],
    ['every long run missed: the normal limits', 'sundays-missed', undefined, 0],
    ['head cold', 'done', 'head cold', 0],
    ['injured', 'done', 'pulled my calf', 0],
    ['4 days off, no run missed', 'done', undefined, 4],
    ['5 days off', 'done', undefined, 5],
    ['8 days off, no re-plan possible', 'done', undefined, 8, 10],
    ['the race a day earlier, 20 days after the last one: no change', 'done', undefined, 0, -1],
    ['the race 2 days earlier: the last one goes', 'done', undefined, 0, -2],
  ] as const) {
    run(
      cases,
      `longer long runs, ${name}`,
      'longerLongRuns',
      { scenario: { ...longer, past }, note, gapDays, ...(raceMoved ? { raceMoved } : {}) },
      (i) => {
        const s = replanScenario(i.scenario);
        // A race date the weeks no longer end on cannot be re-planned.
        const { goal } = s.plan;
        if (i.raceMoved) goal.date = addDays(goal.date as string, i.raceMoved);
        const opts = { asOf: s.asOf, runs: s.runs, note: i.note };
        const gap = {
          days: i.gapDays,
          band: gapBand(i.gapDays),
          firstDay: addDays(s.asOf, -i.gapDays),
          lastDay: addDays(s.asOf, -1),
          ongoing: false,
          missedKeys: [],
        };
        const r =
          i.gapDays > 0
            ? adaptForGap(s.plan, s.progress, gap, {
                ...opts,
                profile: profile({}),
                currentVdot: s.vdot,
              })
            : i.note === 'head cold'
              ? adaptForIllness(s.plan, s.progress, opts)
              : i.note
                ? adaptForInjury(s.plan, s.progress, opts)
                : adaptForMissedLongRuns(s.plan, s.progress, opts);
        const marks = (p: TrainingPlan | null) =>
          p?.weeks.filter((w) => w.extraLongRun).map((w) => w.weekNumber);
        return {
          before: marks(s.plan),
          after: marks(r.plan),
          ...disruptionSummary(r, r.plan, s.progress, s.asOf),
        };
      },
    );
  }

  const longRunsOf = (plan: TrainingPlan) =>
    plan.weeks
      .filter((w) => w.extraLongRun)
      .map((w) => [
        w.weekNumber,
        ...w.days.flatMap((x) =>
          x.sessions.filter((y) => y.type === 'long').map((y) => y.targetDistanceM ?? 0),
        ),
      ]);
  // A runner who is never exactly on plan, checked every morning: the share of each run, in turn.
  const noisy = (seed: number) => {
    let x = seed;
    return Array.from({ length: 90 }, () => {
      x = (x * 1103515245 + 12345) % 2147483648;
      return Math.round((0.97 + (0.06 * x) / 2147483648) * 1000) / 1000;
    });
  };
  // `easy` is the share of every run that is not a longer long run; `off` holds days without running.
  type Season = [string, number, number[], { easy?: number; off?: [number, number] }?];
  const seasons: Season[] = [60, 75].flatMap((km) => [
    ...[1.02, 0.999, 0.995, 0.99, 0.95, 0.85].map((f): Season => [`always ${f} of plan`, km, [f]]),
    ...[1, 2, 3].map((n): Season => [`within 3%, runner ${n}`, km, noisy(n)]),
  ]);
  seasons.push(
    ['every long run, 30% of the easy runs', 75, [1], { easy: 0.3 }],
    ['every long run, 60% of the easy runs', 90, [1], { easy: 0.6 }],
    ['8 days off, nothing saved', 75, [1], { off: [47, 54] }],
    ['1 run missed', 75, [1], { off: [47, 47] }],
    ['4 days off', 75, [1], { off: [43, 46] }],
  );
  // A new plan waits as long after a break in the runs as a re-plan does, and for the day the caller knows.
  for (const [name, off, told] of [
    ['no break', undefined, undefined],
    ['5 days off up to the day before', [1, 5], undefined],
    ['4 days off up to the day before', [1, 4], undefined],
    ['5 days off, 3 days back', [4, 8], undefined],
    ['5 days off, 15 days back', [16, 20], undefined],
    ['told of a later day', undefined, 32],
    ['told of an earlier day than the runs say', [1, 5], 2],
  ] as Array<[string, [number, number] | undefined, number | undefined]>) {
    run(
      cases,
      `longer long runs, a new plan of 10 weeks: ${name}`,
      'newPlanLongerLongRuns',
      { km: 80, weeks: 10, vdot: 50, off, told },
      (i) => {
        const runs = replanHistory(i.km).filter((r) => {
          const ago = daysBetween(r.date, REPLAN_START);
          return !i.off || ago < i.off[0] || ago > i.off[1];
        });
        const inputs = danielsPlanInputs({
          profile: profile({}),
          runs,
          asOf: addDays(REPLAN_START, -1),
          currentVdot: { vdot: i.vdot, source: 'race' },
        });
        const { result } = buildAthletePlan(inputs, {
          goal: {
            distance: 'marathon',
            name: 'marathon',
            date: addDays(REPLAN_START, i.weeks * 7 - 1),
            preferences: { runDaysPerWeek: 5, longRunDay: 7, units: 'km', extraLongRuns: true },
          },
          startDate: REPLAN_START,
          weeks: i.weeks,
          asOf: REPLAN_START,
          planId: 'g',
          ...(i.told ? { extraLongRunsNotUntil: addDays(REPLAN_START, i.told) } : {}),
        });
        return {
          on: result.extraLongRuns?.on ?? null,
          notUntil: result.plan.longRunsNotUntil ?? null,
          longRuns: longRunsOf(result.plan),
        };
      },
    );
  }
  // A new plan keeps the easier week after the last longer long run of the plan it replaces (day 62), done or still ahead.
  for (const [days, longShift = 0] of [
    [-1],
    [1],
    [2],
    [3],
    [4],
    [5],
    [6],
    [7],
    [8],
    [1, -1],
    [2, 1],
  ] as Array<[number, number?]>) {
    const how = longShift ? `, done a day ${longShift < 0 ? 'early' : 'late'}` : '';
    run(
      cases,
      `longer long runs, a new plan made ${days} days after one${how}`,
      'newPlanAfterLongerLongRun',
      { scenario: { ...longer, asOfDay: 62 + days, longShift }, weeks: 10 },
      (i) => {
        const s = replanScenario(i.scenario);
        const start = i.scenario.asOfDay < 62 ? addDays(s.asOf, 2) : s.asOf;
        const inputs = danielsPlanInputs({
          profile: profile({}),
          runs: s.runs,
          asOf: s.asOf,
          currentVdot: s.vdot,
        });
        const done = extraLongRunsReplaced(s.plan, s.runs, s.asOf);
        const { result } = buildAthletePlan(inputs, {
          goal: { ...s.plan.goal, date: addDays(start, i.weeks * 7 - 1) },
          startDate: start,
          weeks: i.weeks,
          asOf: s.asOf,
          planId: 'g',
          ...(done ? { extraLongRunsDone: done } : {}),
        });
        return {
          replaced: done?.replaced ?? null,
          normalM: done?.normalM ?? null,
          on: result.extraLongRuns?.on ?? null,
          notUntil: result.plan.longRunsNotUntil ?? null,
          longRuns: longRunsOf(result.plan),
          weekKm: result.plan.weeks.slice(0, 3).map((w) => w.targetDistanceKm ?? null),
        };
      },
    );
  }
  // An undo puts the plan back, not its longer long runs that are too soon or too long.
  for (const [name, past, asOfDay, easedDaysAgo, paused, cutWeeks = 0] of [
    ['nothing known: the plan as it was', 'done', 58, undefined, false],
    ['3 days after an easy day', 'done', 58, 3, false],
    ['20 days after an easy day', 'done', 58, 20, false],
    ['the kept answer still eases today', 'done', 58, undefined, true],
    ['the last long runs were cut short', 'partial', 61, undefined, false],
    ['the race 14 days after this one', 'done', 81, undefined, false, 4],
  ] as const) {
    run(
      cases,
      `longer long runs, undo: ${name}`,
      'restoreLongRuns',
      {
        scenario: { ...longer, past, asOfDay, ...(cutWeeks ? { cutWeeks } : {}) },
        easedDaysAgo,
        paused,
      },
      (i) => {
        const s = replanScenario(i.scenario);
        const r = restoreLongRuns(s.plan, s.plan, s.progress, {
          asOf: s.asOf,
          runs: s.runs,
          ...(i.easedDaysAgo ? { easedUntil: addDays(s.asOf, -i.easedDaysAgo) } : {}),
          held: i.paused ? [{ from: s.asOf, to: s.asOf, stop: false }] : [],
        });
        return {
          reasons: r.reasons,
          notUntil: r.plan.longRunsNotUntil ?? null,
          longRuns: longRunsOf(r.plan),
        };
      },
    );
  }
  for (const [name, km, shares, more = {}] of seasons) {
    const scenario = { ...longer, km, asOfDay: 0 };
    run(
      cases,
      `longer long runs over 18 weeks, ${km} km, ${name}`,
      'longerLongRunsSeason',
      { scenario, shares, ...more },
      (i) => {
        const s = replanScenario(i.scenario);
        let plan = s.plan;
        const runs = [...s.runs];
        const entries: PlanProgressEntry[] = [];
        const changes: string[] = [];
        for (let d = 0; d < i.scenario.weeks * 7 - 1; d++) {
          const asOf = addDays(s.asOf, d);
          const progress: PlanProgress = {
            planId: 'g',
            updatedAt: asOf,
            entries: [...entries],
            overrides: [],
          };
          const r = adaptForMissedLongRuns(plan, progress, { asOf, runs });
          if (r.changed && r.plan) {
            plan = r.plan;
            changes.push(`${asOf}: ${r.reasons.join(' ')}`);
          }
          for (const p of planSessions(plan)) {
            const planned = p.session.targetDistanceM ?? 0;
            if (p.date !== asOf || planned <= 0) continue;
            if (i.off && d >= i.off[0] && d <= i.off[1]) {
              entries.push({
                key: p.key,
                date: p.date,
                index: p.index,
                status: 'missed',
                source: 'matcher',
              });
              continue;
            }
            const marked = p.session.type === 'long' && plan.weeks[Math.floor(d / 7)]?.extraLongRun;
            const f = marked
              ? (i.shares[entries.length % i.shares.length] as number)
              : (i.easy ?? (i.shares[entries.length % i.shares.length] as number));
            runs.push({ date: asOf, distanceM: planned * f, sportType: 'run' });
            entries.push({
              key: p.key,
              date: p.date,
              index: p.index,
              status: 'completed',
              source: 'matcher',
              activityId: `a-${p.key}`,
              actualDistanceM: Math.round(planned * f),
            });
          }
        }
        return {
          changes,
          longRuns: longRunsOf(plan),
          ranM: Math.round(Math.max(...runs.map((r) => r.distanceM))),
        };
      },
    );
  }

  const RQ = ['REQEERL', 'REQEERL', 'REQEERL', 'REEEERX'];
  const low = { level: 'low', score: 40 } as const;
  for (const [name, asOf, missed, lowDays, phases] of [
    ['low today: defer 1 day', '2026-03-11', 0, ['2026-03-11'], []],
    ['missed low Q: replayed 48 h on', '2026-03-12', 1, ['2026-03-11', '2026-03-12'], []],
    ['third low day: deload', '2026-03-13', 2, ['2026-03-11', '2026-03-12', '2026-03-13'], []],
    [
      '5 low days of 7: deload',
      '2026-03-16',
      0,
      ['2026-03-16', '2026-03-15', '2026-03-14', '2026-03-12', '2026-03-10'],
      [],
    ],
    ['taper: suspended', '2026-03-11', 0, ['2026-03-11'], ['build', 'taper']],
  ] as const) {
    run(cases, name, 'applyReadinessToPlan', { asOf, missed, lowDays, phases }, (i) => {
      const plan = disruptionHandPlan(i.phases.length ? ['REQEERL', 'REQEERX'] : RQ, [
        ...i.phases,
      ] as PlanPhase[]);
      const lived = disruptionLived(plan, 40, i.asOf, i.missed);
      const readinessMap = Object.fromEntries(i.lowDays.map((d) => [d, low]));
      const r = applyReadinessToPlan(plan, lived.progress, {
        asOf: i.asOf,
        readiness: readinessMap,
      });
      return {
        deferred: r.deferred,
        deload: r.deload,
        ...disruptionSummary(r, r.plan, lived.progress, i.asOf),
      };
    });
  }

  const SRC = 'packages/core/src/coach/disruptions.ts';
  return {
    file: 'disruptions.json',
    description:
      'Missed days, illness, breaks and low readiness (PLAN-033): defer or reduce, never add load (ported to Kotlin in PLAN-061).',
    functions: {
      gapBand: SRC,
      gapReturnDays: SRC,
      classifyIllness: 'packages/core/src/coach/safety.ts',
      detectGap: SRC,
      detectRunningGap: SRC,
      adaptForGap: SRC,
      gapVdotAfterRides: SRC,
      adaptForIllness: SRC,
      adaptForInjury: SRC,
      longerLongRuns: SRC,
      longerLongRunsSeason: SRC,
      restoreLongRuns: 'packages/core/src/coach/replan.ts',
      newPlanLongerLongRuns: 'packages/core/src/coach/plan-inputs.ts',
      newPlanAfterLongerLongRun: 'packages/core/src/coach/plan-inputs.ts',
      adaptPlanForToday: SRC,
      illnessHeld: SRC,
      applyReadinessToPlan: SRC,
    },
    notes: [
      'Plans: "hand" plans start 2026-03-02 (Monday), one 7-letter week each (R rest, E easy 45 min or `easyMin`, Q threshold 50 min, L long 90 min, X race 40 min; makeSession at threshold 3.8 m/s); the "daniels" plan is buildAthletePlan for a 12-week 10k (goal 40:00) from 50 km/week of history at VDOT 50.',
      'Lived: every plan session before asOf - missed is run as planned (a completed progress entry and a run); the rest before asOf are missed. Daily loads have 3600 s on each run day.',
      "Outputs record the reasons, the per-day changes, the plan revision, week phases and each week's effective load (past days as run): the never-add-load property is that no week exceeds the original plan's km, TSS or quality count.",
    ],
    cases,
  };
}

function planInputsFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = '2027-01-03';
  const days = (n: number, km: number, every = 1, sportType = 'run') =>
    Array.from({ length: n }, (_, k) => ({
      date: addDays(asOf, -k * every),
      distanceM: km * 1000,
      sportType,
    }));
  const p45 = profile({ vdot: 45 });
  const bare = profile({});
  const inputsCases: Array<[string, Parameters<typeof danielsPlanInputs>[0]]> = [
    ['no runs, profile VDOT', { profile: p45, runs: [], asOf }],
    ['no runs, no VDOT: the threshold default', { profile: bare, runs: [], asOf }],
    [
      'resolver VDOT wins over the profile',
      { profile: p45, runs: [], asOf, currentVdot: { vdot: 51.2, source: 'race' } },
    ],
    [
      'training estimate when the profile has none',
      { profile: bare, runs: [], asOf, trainingVdot: 42.4 },
    ],
    ['a few short runs: floored at 20 km', { profile: p45, runs: days(4, 3, 7), asOf }],
    ['daily 8 km for 5 weeks: 56 km/week', { profile: p45, runs: days(35, 8), asOf }],
    [
      'rides, future runs and old runs do not count',
      {
        profile: p45,
        runs: [
          ...days(10, 10, 2),
          { date: '2027-01-05', distanceM: 30_000, sportType: 'run' },
          { date: '2026-11-20', distanceM: 30_000, sportType: 'run' },
          { date: '2027-01-01', distanceM: 60_000, sportType: 'ride' },
        ],
        asOf,
      },
    ],
  ];
  for (const [name, input] of inputsCases) {
    run(cases, name, 'danielsPlanInputs', input, (i) => danielsPlanInputs(i));
  }
  const builds: Array<[string, Parameters<typeof danielsPlanInputs>[0], RaceGoal, number]> = [
    ['10k, 8 weeks, daily 8 km', { profile: p45, runs: days(35, 8), asOf }, { distance: '10k' }, 8],
    ['half, 12 weeks, no runs', { profile: p45, runs: [], asOf }, { distance: 'half' }, 12],
  ];
  for (const [name, inputArgs, goal, weeks] of builds) {
    run(cases, name, 'buildAthletePlan', { inputs: inputArgs, goal, weeks }, (i) => {
      const { result, baseline } = buildAthletePlan(danielsPlanInputs(i.inputs), {
        goal: i.goal,
        startDate: '2027-01-04',
        weeks: i.weeks,
        asOf: now,
        planId: 'golden',
      });
      return {
        baseline,
        methodology: result.plan.methodology,
        weekKm: result.plan.weeks.map((w) => w.targetDistanceKm),
        danielsPhases: result.plan.weeks.map((w) => w.danielsPhase ?? null),
      };
    });
  }
  return {
    file: 'plan-inputs.json',
    description:
      'The Daniels builder inputs every plan surface derives from history (PLAN-026): the plan VDOT, the start weekly km and the single-run spike baseline (not ported to Kotlin yet).',
    functions: {
      danielsPlanInputs: 'packages/core/src/coach/plan-inputs.ts',
      buildAthletePlan: 'packages/core/src/coach/plan-inputs.ts',
    },
    notes: [
      'danielsPlanInputs: vdot = currentVdot.vdot when given (source kept), else resolveCurrentVdot over the profile VDOT and trainingVdot, else round1(vdotFromThresholdSpeed(planThresholdSpeed(profile))) with source "threshold". Runs (run, trail_run, treadmill_run; distance > 0; on or before asOf): measuredWeeklyKm = round1(metres of the 28 days ending on asOf / 1000 / 4); recentWeeklyKm = max(PLAN_MIN_START_WEEKLY_KM = 20, measured); recentRuns = runs from asOf - 30 days, sorted by date then distance, metres rounded.',
      'buildAthletePlan: buildDanielsPlan with recentRuns ("recent-runs"); if it throws, with longestRecentRunM = the longest of them ("longest-run", only when there is one); if that throws, with neither ("default": 25% of the start km). Output is projected to the chosen baseline, methodology, weekly km and Daniels phases.',
    ],
    cases,
  };
}

function checkpointsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const start = '2026-06-01';
  // A small Daniels-shaped plan: 6 weeks of a T session (Tue) and a long run
  // (Sat), every session paced at `vdot`.
  const cpPlan = (
    vdot: number,
    goal: RaceGoal = RaceGoal.parse({ distance: '10k', name: '10k' }),
    checkpoints?: TrainingPlan['checkpoints'],
  ): TrainingPlan => {
    const weeks: PlanWeek[] = [];
    for (let w = 0; w < 6; w++) {
      const at = (d: number) => addDays(start, w * 7 + d - 1);
      // Checkpoints read only a session's type, date and vdot, so the golden
      // plan carries nothing else (it is not a schema-complete plan).
      const session = (type: WorkoutType, d: number): PlanDay => ({
        day: d,
        sessions: [{ type, date: at(d), vdot } as WorkoutSuggestion],
      });
      weeks.push({
        weekNumber: w + 1,
        days: [session('threshold', 2), session('long', 6)],
      } as PlanWeek);
    }
    return {
      id: 'cp',
      createdAt: '2026-05-31T00:00:00Z',
      methodology: 'daniels',
      goal: { ...goal, date: addDays(start, 41) },
      startDate: start,
      endDate: addDays(start, 41),
      ...(checkpoints ? { checkpoints } : {}),
      weeks,
    };
  };
  /** As {@link cpPlan}, with an easy run in place of the first week's quality session. */
  const cpEasyStart = (): TrainingPlan => {
    const p = cpPlan(50);
    (p.weeks[0]?.days[0]?.sessions[0] as WorkoutSuggestion).type = 'easy';
    return p;
  };
  const completed = (p: TrainingPlan, asOf: string, missedQ = 0): PlanProgress => {
    let skipped = 0;
    const entries: PlanProgress['entries'] = [];
    for (const w of p.weeks) {
      for (const d of w.days) {
        const s = d.sessions[0] as WorkoutSuggestion;
        const date = s.date as string;
        if (date >= asOf) continue;
        const miss = s.type !== 'long' && skipped < missedQ;
        if (miss) skipped++;
        entries.push({
          key: `${date}.0`,
          date,
          index: 0,
          status: miss ? 'missed' : 'completed',
          source: 'matcher',
        });
      }
    }
    return { planId: p.id, updatedAt: asOf, entries, overrides: [] };
  };
  const raceIn = (id: string, date: string, vdot: number) => ({
    activityId: id,
    date,
    distance: 10_000,
    movingTime: 2400,
    vdot,
    isRace: true,
  });
  const profile50 = { vdot: 50, updatedAt: '2026-05-31' };
  const day = (n: number) => addDays(start, n);
  /** `p` with its race `n` days after the start. */
  const raceOn = (p: TrainingPlan, n: number): TrainingPlan => ({
    ...p,
    goal: { ...p.goal, date: day(n) },
    endDate: day(n),
  });
  const raised: NonNullable<TrainingPlan['checkpoints']> = [
    { date: day(14), from: 50, to: 51.5, source: 'race', sourceRef: 'r1', reason: 'raise' },
  ];
  const unproven: NonNullable<TrainingPlan['checkpoints']> = [
    { date: day(1), from: 50, to: 51, source: 'unproven', reason: 'unproven' },
  ];

  run(
    cases,
    'plan VDOT: the highest VDOT still ahead',
    'planTrainingVdot',
    { plan: cpPlan(50), asOf: day(10) },
    (i) => planTrainingVdot(i.plan, i.asOf),
  );

  type EvalInput = {
    plan: TrainingPlan;
    progress: PlanProgress | null;
    resolver: Parameters<typeof resolveCurrentVdot>[0];
    asOf: string;
    flags: Array<{ date: string; kind: 'readiness' | 'illness' }>;
  };
  const ev = (
    plan: TrainingPlan,
    asOf: string,
    resolver: Omit<EvalInput['resolver'], 'asOf'>,
    progress: PlanProgress | null = null,
    flags: EvalInput['flags'] = [],
  ): EvalInput => ({ plan, progress, resolver: { ...resolver, asOf }, asOf, flags });
  const races2 = [raceIn('r1', day(13), 52), raceIn('r2', day(27), 54)];
  const evalCases: Array<[string, EvalInput]> = [
    [
      'race +4% raises by the 3% cap',
      ev(cpPlan(50), day(14), { races: [raceIn('r1', day(13), 52)], profile: profile50 }),
    ],
    [
      'race +3% raises to its own VDOT',
      ev(cpPlan(50), day(14), { races: [raceIn('r1', day(13), 51.5)], profile: profile50 }),
    ],
    [
      'race within 2% confirms the plan',
      ev(cpPlan(50), day(14), { races: [raceIn('r1', day(13), 50.9)], profile: profile50 }),
    ],
    [
      'a faster race 2 weeks after a raise is deferred',
      ev(cpPlan(51.5, undefined, raised), day(28), { races: races2, profile: profile50 }),
    ],
    [
      'the deferred race raises in week 3',
      ev(cpPlan(51.5, undefined, raised), day(35), { races: races2, profile: profile50 }),
    ],
    [
      'a time trial proves a raise',
      ev(cpPlan(50), day(14), {
        timeTrials: [{ id: 'tt1', date: day(12), distanceM: 5000, timeSec: 1140 }],
        profile: profile50,
      }),
    ],
    [
      'a slower race never lowers',
      ev(cpPlan(50), day(14), { races: [raceIn('r1', day(13), 47)], profile: profile50 }),
    ],
    [
      'a slower race with a readiness flag deloads',
      ev(cpPlan(50), day(14), { races: [raceIn('r1', day(13), 47)], profile: profile50 }, null, [
        { date: day(11), kind: 'readiness' },
      ]),
    ],
    [
      'unproven +1 after 4 weeks of completed quality',
      ev(raceOn(cpPlan(50), 55), day(28), { profile: profile50 }, completed(cpPlan(50), day(28))),
    ],
    [
      'no unproven raise before 4 weeks',
      ev(raceOn(cpPlan(50), 55), day(27), { profile: profile50 }, completed(cpPlan(50), day(27))),
    ],
    [
      'no unproven raise under 80% quality completion',
      ev(
        raceOn(cpPlan(50), 55),
        day(28),
        { profile: profile50 },
        completed(cpPlan(50), day(28), 1),
      ),
    ],
    [
      'no unproven raise after only 3 quality sessions, all completed',
      ev(
        raceOn(cpEasyStart(), 55),
        day(28),
        { profile: profile50 },
        completed(cpEasyStart(), day(28)),
      ),
    ],
    [
      'the fourth completed quality session raises',
      ev(
        raceOn(cpEasyStart(), 55),
        day(35),
        { profile: profile50 },
        completed(cpEasyStart(), day(35)),
      ),
    ],
    [
      'no unproven raise after a readiness flag',
      ev(raceOn(cpPlan(50), 55), day(28), { profile: profile50 }, completed(cpPlan(50), day(28)), [
        { date: day(20), kind: 'readiness' },
      ]),
    ],
    [
      'never a second unproven raise without a race',
      ev(
        raceOn(cpPlan(51, undefined, unproven), 55),
        day(29),
        { profile: profile50 },
        completed(cpPlan(51), day(29)),
      ),
    ],
    [
      'the last day of an unproven raise, 15 days before the race',
      ev(raceOn(cpPlan(50), 43), day(28), { profile: profile50 }, completed(cpPlan(50), day(28))),
    ],
    [
      'no unproven raise 14 days before the race',
      ev(raceOn(cpPlan(50), 42), day(28), { profile: profile50 }, completed(cpPlan(50), day(28))),
    ],
    [
      'a race proves a raise 14 days before the race',
      ev(raceOn(cpPlan(50), 28), day(14), {
        races: [raceIn('r1', day(13), 52)],
        profile: profile50,
      }),
    ],
    [
      'a marathon plan gets no unproven raise',
      ev(
        cpPlan(50, RaceGoal.parse({ distance: 'marathon', name: 'M' })),
        day(28),
        { profile: profile50 },
        completed(cpPlan(50), day(28)),
      ),
    ],
  ];
  for (const [name, input] of evalCases) {
    run(cases, name, 'evaluateCheckpoint', input, (i) => {
      const e = evaluateCheckpoint(i.plan, i.progress, resolveCurrentVdot(i.resolver), i.asOf, {
        flags: i.flags,
      });
      return { evaluation: e, checkpoint: checkpointFor(e, i.asOf) };
    });
  }

  const vdotCases: Array<[string, { resolver: EvalInput['resolver']; asOf: string }]> = [
    [
      'between checkpoints the plan keeps its VDOT',
      {
        resolver: { asOf: day(14), races: [raceIn('r1', day(13), 50.9)], profile: profile50 },
        asOf: day(14),
      },
    ],
    [
      'a break lowers it (Table 9.1)',
      {
        resolver: {
          asOf: day(50),
          profile: profile50,
          dailyLoads: [
            { date: day(1), durationSec: 3000 },
            { date: day(49), durationSec: 3000 },
          ],
        },
        asOf: day(50),
      },
    ],
  ];
  for (const [name, input] of vdotCases) {
    run(cases, name, 'checkpointVdot', input, (i) => {
      const p = cpPlan(50);
      const res = resolveCurrentVdot(i.resolver);
      return checkpointVdot(p, evaluateCheckpoint(p, null, res, i.asOf), res);
    });
  }

  const wellness: WellnessDay[] = [];
  for (let k = 0; k < 30; k++) wellness.push({ date: day(k), restingHr: 48 + (k % 3) });
  wellness.push({ date: day(30), restingHr: 60 });
  run(
    cases,
    'an elevated resting HR flags its day',
    'readinessFlags',
    { wellness, from: day(0), to: day(40) },
    (i) => readinessFlags(i.wellness, i.from, i.to),
  );

  return {
    file: 'checkpoints.json',
    description:
      'VDOT checkpoints during a plan (PLAN-032): race-proven raises capped at 3% and no more often than every third week, the unproven +1 after 4 weeks of completed quality work, never lower for a slower race (ported to Kotlin in PLAN-061).',
    functions: {
      planTrainingVdot: 'packages/core/src/coach/checkpoints.ts',
      evaluateCheckpoint: 'packages/core/src/coach/checkpoints.ts',
      checkpointFor: 'packages/core/src/coach/checkpoints.ts',
      checkpointVdot: 'packages/core/src/coach/checkpoints.ts',
      readinessFlags: 'packages/core/src/coach/checkpoints.ts',
    },
    notes: [
      'evaluateCheckpoint inputs carry the resolveCurrentVdot input (`resolver`), not its output; the case resolves it first.',
      'Evidence: race and time-trial candidates dated after the last checkpoint (else the plan createdAt day) and on or before asOf, whose rejection is null, lower_vdot, time_trial_below_race or superseded; compared by `normalized` against planTrainingVdot.',
      'Constants: CHECKPOINT_RAISE_THRESHOLD 0.02, CHECKPOINT_MAX_RAISE 0.03, CHECKPOINT_MIN_GAP_DAYS 21, CHECKPOINT_UNPROVEN_MIN_DAYS 28, CHECKPOINT_UNPROVEN_STEP 1, CHECKPOINT_UNPROVEN_MIN_Q 4, CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION 0.8, CHECKPOINT_UNPROVEN_RACE_DAYS 14, CHECKPOINT_FLAG_WINDOW_DAYS 7. VDOT values round to 0.1.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// replan.json (PLAN-031; Kotlin port PLAN-060)
// ---------------------------------------------------------------------------

const REPLAN_START = '2026-03-02';

/** Six weeks of runs before the plan at about `weeklyKm` (as in replan.guardrail.test.ts). */
function replanHistory(weeklyKm: number): PlanHistoryRun[] {
  const out: PlanHistoryRun[] = [];
  for (let k = 1; k <= 42; k++) {
    const dow = k % 7;
    if (dow === 0 || dow === 3) continue;
    const km = dow === 1 ? weeklyKm * 0.3 : (weeklyKm * 0.7) / 4;
    out.push({ date: addDays(REPLAN_START, -k), distanceM: km * 1000, sportType: 'run' });
  }
  return out;
}

/** A marathon whose runner asked for longer long runs (#1219). */
const LONGER_GOAL: RaceGoal = RaceGoal.parse({
  distance: 'marathon',
  name: 'marathon',
  preferences: { runDaysPerWeek: 5, longRunDay: 7, extraLongRuns: true },
});

const ranOn = ([date, distanceM]: readonly [string, number]): RecentRun => ({ date, distanceM });

type ReplanPast =
  | 'done'
  | 'third-missed'
  | 'third-run'
  | 'last10-missed'
  | 'last14-missed'
  | 'last21-missed'
  | 'longer'
  | 'partial'
  | 'nothing'
  | 'sundays-missed'
  | 'marked';

/** How much of the n-th past session was run (0 = missed), and whether it was only marked done. */
function replanOutcome(
  past: ReplanPast,
  date: string,
  asOf: string,
  n: number,
): { f: number; marked?: boolean } {
  switch (past) {
    case 'done':
      return { f: 1 };
    case 'third-missed':
      return { f: n % 3 === 0 ? 0 : 1 };
    case 'third-run':
      return { f: n % 3 === 0 ? 1 : 0 };
    case 'last10-missed':
      return { f: daysBetween(date, asOf) <= 10 ? 0 : 1 };
    case 'last14-missed':
      return { f: daysBetween(date, asOf) <= 14 ? 0 : 1 };
    case 'last21-missed':
      return { f: daysBetween(date, asOf) <= 21 ? 0 : 1 };
    case 'longer':
      return { f: 1.2 };
    case 'partial':
      return { f: 0.6 };
    case 'nothing':
      return { f: 0 };
    case 'sundays-missed':
      return { f: isoWeekday(date) === 7 ? 0 : 1 };
    case 'marked':
      return n % 2 === 0 ? { f: 1, marked: true } : { f: 1 };
  }
}

interface ReplanScenario {
  goal: RaceGoal | 'build';
  weeks: number;
  km: number;
  vdot: number;
  asOfDay: number;
  past: ReplanPast;
  seeded: boolean;
  todayDone: boolean;
  reason?: string;
  gap?: ReplanGap;
  /** Days the race is after the Sunday of the last week. */
  extra?: number;
  /** Held days, counted from asOf: [first, last]. */
  held?: [number, number];
  /** A knee pain check-in on asOf, whose days are saved in the plan. */
  pain?: PainReport['severity'];
  /** The race is this many days after a Sunday, in a plan saved with its long run on the race's weekday (#1162). */
  raceLater?: number;
  /** The runs this many days after asOf are saved as long runs of -5 m (#1201). */
  gone?: number;
  /** The race moved this many weeks nearer: the plan ends there (#1219). */
  cutWeeks?: number;
  /** Days each longer long run was done early (-1) or late (1), once that day is over (#1219). */
  longShift?: number;
}

/** The plan, progress and runs of a scenario (the replan.guardrail.test.ts construction). */
function replanScenario(c: ReplanScenario) {
  const vdot = { vdot: c.vdot, source: 'race' as const };
  const before = replanHistory(c.km);
  const inputs = danielsPlanInputs({
    profile: AthleteProfile.parse({}),
    runs: before,
    asOf: addDays(REPLAN_START, -1),
    currentVdot: vdot,
  });
  const build = c.goal === 'build';
  const goal: RaceGoal = build
    ? RaceGoal.parse({ distance: '10k', name: '10k' })
    : {
        ...(c.goal as RaceGoal),
        date: addDays(REPLAN_START, c.weeks * 7 - 1 + (c.extra ?? 0) + (c.raceLater ?? 0)),
      };
  const old = {
    runDaysPerWeek: 5,
    longRunDay: isoWeekday(goal.date ?? REPLAN_START),
    units: 'km' as const,
  };
  if (c.raceLater !== undefined) goal.preferences = old;
  const plan = buildAthletePlan(inputs, {
    goal,
    startDate: REPLAN_START,
    weeks: c.weeks,
    asOf: REPLAN_START,
    planId: 'g',
    ...(build ? { kind: 'build' as const } : {}),
  }).result.plan;
  if (c.raceLater !== undefined) {
    plan.goal = { ...plan.goal, preferences: { ...old, longRunDay: 7 } };
  }
  if (c.cutWeeks) {
    plan.weeks = plan.weeks.slice(0, -c.cutWeeks);
    plan.endDate = addDays(REPLAN_START, plan.weeks.length * 7 - 1);
    plan.goal = { ...plan.goal, date: plan.endDate };
  }
  const asOf = addDays(REPLAN_START, c.asOfDay);
  const entries: PlanProgressEntry[] = [];
  const runs = [...before];
  planSessions(plan).forEach((s, n) => {
    const base = { key: s.key, date: s.date, index: s.index };
    const planned = s.session.targetDistanceM ?? 0;
    const today = s.date === asOf && c.todayDone;
    if (s.date > asOf || (s.date === asOf && !today)) return;
    const o = today ? { f: 1 } : replanOutcome(c.past, s.date, asOf, n);
    if (o.f <= 0 || planned <= 0) {
      if (s.date < asOf) entries.push({ ...base, status: 'missed', source: 'matcher' });
      return;
    }
    if (o.marked) {
      entries.push({ ...base, status: 'completed', source: 'user' });
      return;
    }
    const moved = addDays(s.date, c.longShift ?? 0);
    const date = planned > 24_000 && moved < asOf ? moved : s.date;
    runs.push({ date, distanceM: planned * o.f, sportType: 'run' });
    entries.push({
      ...base,
      status: o.f >= 0.8 ? 'completed' : 'partial',
      activityId: `a-${s.key}`,
      actualDistanceM: Math.round(planned * o.f),
      source: 'matcher',
    });
  });
  const progress: PlanProgress = { planId: 'g', updatedAt: asOf, entries, overrides: [] };
  if (c.pain) {
    const report: PainReport = { area: 'knee', severity: c.pain, changesStride: false };
    const opts = { asOf, profile: AthleteProfile.parse({}), runs };
    const eased = painCheckIn(plan, progress, report, opts).plan;
    if (!eased) throw new Error(`${c.pain} pain eased nothing`);
    return { plan: eased, progress, runs, asOf, vdot };
  }
  if (c.gone !== undefined) {
    const day = addDays(asOf, c.gone);
    const cut = { type: 'long' as const, targetDistanceM: -5, targetDurationSec: 1, targetTss: 0 };
    for (const w of plan.weeks) {
      for (const d of w.days) {
        if (planDayDate(plan, w, d) !== day) continue;
        d.sessions = d.sessions.map((s) => ({ ...s, ...cut, steps: undefined }));
      }
    }
  }
  return { plan, progress, runs, asOf, vdot };
}

/** A compact projection of a re-planned plan: one row per session (absent fields are null). */
function replanPlanView(p: TrainingPlan) {
  return {
    revision: p.revision,
    replannedFrom: p.replannedFrom,
    replanReason: p.replanReason,
    methodology: p.methodology,
    kind: p.kind,
    startDate: p.startDate,
    endDate: p.endDate,
    summary: p.summary,
    weeks: p.weeks.map((w) => ({
      weekNumber: w.weekNumber,
      phase: w.phase,
      danielsPhase: w.danielsPhase,
      targetDistanceKm: w.targetDistanceKm,
      targetTss: w.targetTss,
      ...(w.extraLongRun ? { extraLongRun: true } : {}),
      sessions: w.days.flatMap((d) =>
        d.sessions.map((s) => [
          d.day,
          s.type,
          s.libraryId,
          s.targetDistanceM,
          s.targetDurationSec,
          s.targetTss,
        ]),
      ),
    })),
  };
}

const violationRow = (v: GuardrailViolation) =>
  `${v.severity} ${v.rule}@${v.weekNumber ?? '-'}: ${v.message}`;

function replanFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const tenK: RaceGoal = RaceGoal.parse({ distance: '10k', name: '10k' });
  const fiveK: RaceGoal = RaceGoal.parse({ distance: '5k', name: '5k' });
  const half: RaceGoal = RaceGoal.parse({ distance: 'half', name: 'half' });
  const marathon: RaceGoal = RaceGoal.parse({ distance: 'marathon', name: 'marathon' });
  const threeRuns = { runDaysPerWeek: 3, longRunDay: 7, units: 'km' as const };
  const sc = (
    goal: RaceGoal | 'build',
    weeks: number,
    km: number,
    vdot: number,
    asOfDay: number,
    past: ReplanPast,
    more: Partial<ReplanScenario> = {},
  ): ReplanScenario => ({
    goal,
    weeks,
    km,
    vdot,
    asOfDay,
    past,
    seeded: false,
    todayDone: false,
    ...more,
  });
  const scenarios: Array<[string, ReplanScenario]> = [
    [
      '10k, week 5, all done, today run, with a reason',
      sc(tenK, 10, 40, 48, 31, 'done', { todayDone: true, reason: '  Felt strong  ' }),
    ],
    ['10k, the last 10 days missed', sc(tenK, 10, 40, 48, 30, 'last10-missed')],
    [
      '10k, back from a 12-day break (Table 9.1 factor)',
      sc(tenK, 10, 40, 48, 30, 'last10-missed', { gap: { days: 12, vdotFactor: 0.96 } }),
    ],
    [
      '5k, every third session missed, CTL seed',
      sc(fiveK, 8, 35, 45, 20, 'third-missed', { seeded: true }),
    ],
    ['half, everything partial', sc(half, 12, 55, 50, 40, 'partial')],
    ['half, everything 20% longer, CTL seed', sc(half, 12, 55, 50, 15, 'longer', { seeded: true })],
    ['marathon, nothing run', sc(marathon, 14, 77, 52, 50, 'nothing')],
    ['build block, marked done without an activity', sc('build', 8, 35, 42, 25, 'marked')],
    ['10k, before the plan starts', sc(tenK, 6, 20, 38, -3, 'done')],
    [
      '5k, race week, today run',
      sc(fiveK, 6, 35, 45, 37, 'done', { seeded: true, todayDone: true }),
    ],
    ['the plan is over', sc(tenK, 6, 40, 48, 43, 'done')],
    [
      '10k, the last 10 days missed, the next 10 days held',
      sc(tenK, 10, 40, 48, 30, 'last10-missed', { held: [0, 9] }),
    ],
    [
      'half, everything 20% longer, CTL seed, a week held from yesterday',
      sc(half, 12, 55, 50, 15, 'longer', { seeded: true, held: [-1, 6] }),
    ],
    [
      '10k, 3 days a week, a week held: no intervals inside a long easy run',
      sc(
        RaceGoal.parse({ ...tenK, preferences: { runDaysPerWeek: 3, longRunDay: 7 } }),
        16,
        40,
        52,
        91,
        'done',
        { extra: 4, held: [0, 5] },
      ),
    ],
    [
      'marathon, all done, the days of severe pain saved in the plan',
      sc(marathon, 18, 40, 45, 57, 'done', { pain: 'severe' }),
    ],
    [
      '5k, saved with its long run on the race Saturday: no long run the day after one',
      sc(fiveK, 10, 40, 45, 48, 'done', { raceLater: 6 }),
    ],
    [
      'half, saved with its long run on the race Friday: the rebuilt days are eased',
      sc(half, 10, 55, 45, 34, 'done', { raceLater: 5 }),
    ],
    [
      '5k, race week, saved with a long run of -5 m today: a rest day',
      sc({ ...fiveK, preferences: threeRuns }, 6, 20, 48, 40, 'done', { extra: 3, gone: 0 }),
    ],
    [
      '5k, race week, saved with a long run of -5 m tomorrow: a rest day',
      sc({ ...fiveK, preferences: threeRuns }, 6, 20, 48, 40, 'done', { extra: 3, gone: 1 }),
    ],
    [
      '10k on 15 km a week, 23 days out: the taper shrinks with the eased join',
      sc(tenK, 8, 15, 45, 35, 'done', { raceLater: 3 }),
    ],
    [
      'marathon on 15 km a week, 24 days out: the taper shrinks with the eased join',
      sc(marathon, 8, 15, 45, 32, 'done', { raceLater: 1 }),
    ],
    [
      '10k, back after three weeks off: the first two weeks start from what was run lately',
      sc(tenK, 10, 35, 45, 48, 'last21-missed', { raceLater: 4 }),
    ],
    [
      '10k, one session in three run: no 7 days far above that',
      sc(tenK, 10, 35, 41, 48, 'third-run', { raceLater: 3 }),
    ],
    [
      'marathon, not run since the plan began, 26 days out: a small rebuild that fits',
      sc(marathon, 10, 25, 41, 45, 'nothing', { raceLater: 1 }),
    ],
    [
      '10k, not run since the plan began: the first two weeks have a limit too',
      sc(tenK, 10, 25, 41, 45, 'nothing', { raceLater: 1 }),
    ],
    [
      '10k on 6 km a week, two weeks missed: no safe rebuild, so the saved plan is eased',
      sc(tenK, 6, 6, 45, 20, 'last14-missed', { raceLater: 3 }),
    ],
    [
      'half on 70 km a week, back after two weeks off: the weeks climb to the full plan',
      sc(half, 16, 70, 48, 56, 'last14-missed', { raceLater: 2 }),
    ],
    [
      'marathon on 50 km a week, back from a 14-day break: the weeks climb to the full plan',
      sc(marathon, 16, 50, 45, 49, 'last14-missed', { gap: { days: 14, vdotFactor: 0.97 } }),
    ],
  ];
  // #1323: a rebuild far over what was run lately.
  const threeDays = (goal: RaceGoal): RaceGoal => ({ ...goal, preferences: threeRuns });
  scenarios.push(
    [
      'half, everything partial, far more than was run: the first days are cut',
      sc(threeDays(half), 10, 40, 45, 41, 'partial', { raceLater: 1 }),
    ],
    [
      'half, everything partial, and cutting the first days breaks a limit: the lighter rebuild',
      sc(threeDays(half), 10, 20, 50, 45, 'partial', { raceLater: 1 }),
    ],
    [
      '10k, one session in three run, and cutting the first days weakens the taper: the lighter rebuild',
      sc(threeDays(tenK), 10, 40, 28, 41, 'third-run', { raceLater: 1 }),
    ],
    [
      '10k on 15 km a week, everything partial: the first days are cut to 20 km, not under it',
      sc({ ...tenK, preferences: { ...threeRuns, runDaysPerWeek: 5 } }, 14, 15, 41, 68, 'partial'),
    ],
    [
      '10k on 15 km a week, a third missed: 20 km is not too much',
      sc(threeDays(tenK), 10, 15, 50, 44, 'third-missed'),
    ],
  );
  // #1219: longer marathon long runs in a plan under way.
  scenarios.push(
    ['longer long runs, week 8, all done: they stay', sc(LONGER_GOAL, 18, 75, 50, 52, 'done')],
    [
      'longer long runs, the day after the first one: an easier week',
      sc(LONGER_GOAL, 18, 75, 50, 63, 'done'),
    ],
    [
      'longer long runs, one done a day early and the race 2 weeks nearer: none beside it',
      sc(LONGER_GOAL, 18, 75, 50, 63, 'done', { cutWeeks: 2, longShift: -1 }),
    ],
    [
      'longer long runs, one done a day late and the race 2 weeks nearer: none beside it',
      sc(LONGER_GOAL, 18, 75, 50, 64, 'done', { cutWeeks: 2, longShift: 1 }),
    ],
    [
      'longer long runs, every long run missed: the normal limits',
      sc(LONGER_GOAL, 18, 75, 50, 63, 'sundays-missed'),
    ],
    [
      'longer long runs, back from an 8-day break: the normal limits',
      sc(LONGER_GOAL, 18, 75, 50, 58, 'last10-missed', { gap: { days: 10, vdotFactor: 0.98 } }),
    ],
    [
      'longer long runs, ill for a week: the normal limits',
      sc(LONGER_GOAL, 18, 75, 50, 52, 'done', { held: [0, 6] }),
    ],
    [
      'longer long runs, pain: the normal limits',
      sc(LONGER_GOAL, 18, 75, 50, 52, 'done', { pain: 'mild' }),
    ],
    [
      'longer long runs, the race now 21 days after this one: it stays',
      sc(LONGER_GOAL, 18, 75, 50, 81, 'done', { cutWeeks: 3 }),
    ],
    [
      'longer long runs, the race now 14 days after this one: the normal limits',
      sc(LONGER_GOAL, 18, 75, 50, 81, 'done', { cutWeeks: 4 }),
    ],
  );
  for (const [name, scenario] of scenarios) {
    run(cases, name, 'replan', { scenario }, (i) => {
      const c = i.scenario;
      const s = replanScenario(c);
      try {
        const r = replan(s.plan, s.progress, {
          asOf: s.asOf,
          profile: AthleteProfile.parse({}),
          runs: s.runs,
          currentVdot: s.vdot,
          ...(c.reason !== undefined ? { reason: c.reason } : {}),
          ...(c.gap ? { gap: c.gap } : {}),
          ...(c.held
            ? {
                held: [
                  { from: addDays(s.asOf, c.held[0]), to: addDays(s.asOf, c.held[1]), stop: false },
                ],
              }
            : {}),
          ...(c.seeded
            ? {
                athleteContext: {
                  seedCtl: c.km * 0.9,
                  seedAtl: c.km,
                  experienceLevel: 'intermediate' as const,
                },
              }
            : {}),
        });
        return {
          plan: replanPlanView(r.plan),
          progress: r.progress?.entries.map((e) => `${e.key} ${e.status}`),
          validation: {
            valid: r.validation.valid,
            repaired: r.validation.repaired,
            violations: r.validation.violations.map(violationRow),
          },
          inputs: {
            vdot: r.inputs.vdot,
            vdotSource: r.inputs.vdotSource,
            recentWeeklyKm: r.inputs.recentWeeklyKm,
            measuredWeeklyKm: r.inputs.measuredWeeklyKm,
            recentRuns: r.inputs.recentRuns.length,
          },
          replannedFrom: r.replannedFrom,
          fromWeek: r.fromWeek,
          savedPlanEased: r.savedPlanEased ?? false,
          ...(r.extraLongRuns ? { extraLongRuns: r.extraLongRuns } : {}),
          keptDays: r.keptDays,
          regeneratedDays: r.regeneratedDays,
          repairs: r.repairs.map((v) => `${v.rule}@${v.weekNumber ?? '-'}`),
        };
      } catch (err) {
        if (err instanceof ReplanError) {
          return { error: err.code, violations: err.violations.map(violationRow) };
        }
        throw err;
      }
    });
  }

  const shell = (weeks: PlanWeek[], id = 'g'): TrainingPlan => ({
    id,
    createdAt: '2026-03-02T07:00:00Z',
    goal: RaceGoal.parse({ distance: '10k' }),
    startDate: REPLAN_START,
    weeks,
  });
  const phaseWeek = (weekNumber: number, danielsPhase?: DanielsPhase): PlanWeek => ({
    weekNumber,
    phase: 'base',
    focus: '',
    days: [],
    ...(danielsPhase ? { danielsPhase } : {}),
  });
  const starts: Array<[string, string]> = [
    ['before the plan: week 1', '2026-02-20'],
    ["mid-week: that week's Monday", '2026-03-19T09:30:00Z'],
    ['on a Monday', '2026-03-23'],
  ];
  for (const [name, asOf] of starts) {
    run(cases, name, 'replanWeekStart', { plan: shell([]), asOf }, (i) =>
      replanWeekStart(i.plan, i.asOf),
    );
  }
  const entryCases: Array<[string, PlanWeek[]]> = [
    ['nothing behind: no options', []],
    ['phase I only', [phaseWeek(1, 'I'), phaseWeek(2, 'I')]],
    ['phase II reached: skip phase I', [phaseWeek(1, 'I'), phaseWeek(2, 'II')]],
    ['phase III reached: start at III', [phaseWeek(1, 'II'), phaseWeek(2, 'III')]],
    ['phase IV reached: start at III', [phaseWeek(1, 'IV')]],
    ['legacy weeks without a Daniels phase', [phaseWeek(1), phaseWeek(2)]],
  ];
  for (const [name, pastWeeks] of entryCases) {
    run(cases, name, 'replanEntryOptions', { pastWeeks }, (i) => replanEntryOptions(i.pastWeeks));
  }
  const progress: PlanProgress = {
    planId: 'g',
    updatedAt: '2026-03-10',
    entries: [
      {
        key: '2026-03-03.0',
        date: '2026-03-03',
        index: 0,
        status: 'completed',
        activityId: 'a',
        actualDistanceM: 8000,
        source: 'matcher',
      },
      { key: '2026-03-05.0', date: '2026-03-05', index: 0, status: 'missed', source: 'matcher' },
      { key: '2026-03-10.0', date: '2026-03-10', index: 0, status: 'completed', source: 'user' },
    ],
    overrides: [
      { key: '2026-03-10.0', action: 'done', setAt: '2026-03-10T08:00:00Z' },
      { key: '2026-03-12.0', action: 'skipped', setAt: '2026-03-10T08:00:00Z' },
    ],
  };
  const progressCases: Array<[string, TrainingPlan, string[]]> = [
    ['regenerated keys dropped, kept ones unchanged', shell([]), ['2026-03-05', '2026-03-12']],
    ["another plan's progress is returned as is", shell([], 'other'), ['2026-03-05']],
  ];
  for (const [name, plan, regenerated] of progressCases) {
    run(cases, name, 'replanProgress', { plan, progress, regenerated }, (i) =>
      replanProgress(i.plan, i.progress, new Set(i.regenerated)),
    );
  }
  const dated: PlanWeek = {
    ...phaseWeek(3),
    days: [
      { day: 2, date: '2026-03-20', sessions: [] },
      { day: 4, sessions: [] },
    ],
  };
  const dayCases: Array<[string, PlanDay]> = [
    ['a day with its own date', dated.days[0] as PlanDay],
    ['a day dated from the plan start', dated.days[1] as PlanDay],
  ];
  for (const [name, day] of dayCases) {
    run(cases, name, 'planDayDate', { plan: shell([dated]), week: dated, day }, (i) =>
      planDayDate(i.plan, i.week, i.day),
    );
  }

  // Every run counts once, on the day it was run, whatever day its session was planned on (#1219).
  const twoRuns: TrainingPlan = shell([
    {
      ...phaseWeek(1),
      days: [6, 7].map((day) => ({
        day,
        date: `2026-03-0${day + 1}`,
        sessions: [makeSession(day === 7 ? 'long' : 'easy', 60, 3)],
      })),
    },
  ]);
  const [SAT, SUN] = ['2026-03-07', '2026-03-08'];
  const long = { key: `${SUN}.0`, date: SUN, index: 0, activityId: 'b', actualDistanceM: 25_000 };
  const easy = { key: `${SAT}.0`, date: SAT, index: 0, activityId: 'a', actualDistanceM: 10_000 };
  type Ran = typeof long | { key: string; date: string; index: number };
  const ranCases: Array<[string, Ran[], RecentRun[]]> = [
    ['on their days', [easy, long], [[SAT, 10_000] as const, [SUN, 25_000] as const].map(ranOn)],
    ['the long run a day late', [long], [ranOn(['2026-03-09', 25_000])]],
    ['the long run a day early, on the day of a missed one', [long], [ranOn([SAT, 25_000])]],
    ['rounded another way', [long], [ranOn(['2026-03-09', 25_001])]],
    ['two days late is another run', [long], [ranOn(['2026-03-10', 25_000])]],
    ['another run the day after', [long], [ranOn(['2026-03-09', 8000])]],
    ['its run is not known', [long], []],
    ['marked done by hand', [{ key: long.key, date: SUN, index: 0 }], []],
    [
      'one run never does two sessions',
      [{ ...easy, actualDistanceM: 25_000 }, long],
      [ranOn([SUN, 25_000])],
    ],
  ];
  for (const [name, ran, runs] of ranCases) {
    const done: PlanProgress = {
      planId: 'g',
      updatedAt: '2026-03-10',
      entries: ran.map((e) => ({ ...e, status: 'completed', source: 'matcher' })),
      overrides: [],
    };
    run(
      cases,
      `run by day: ${name}`,
      'metresRunByDay',
      { plan: twoRuns, progress: done, runs },
      (i) => {
        const r = metresRunByDay(i.plan, i.progress, i.runs);
        return {
          byDay: Object.fromEntries([...r.byDay].sort(([a], [b]) => a.localeCompare(b))),
          doneElsewhere: [...r.doneElsewhere.keys()].sort(),
        };
      },
    );
  }

  return {
    file: 'replan.json',
    description:
      'Re-plan the rest of a season without rewriting the past (PLAN-031); ported to Kotlin in PLAN-060.',
    functions: {
      replan: 'packages/core/src/coach/replan.ts',
      replanWeekStart: 'packages/core/src/coach/replan.ts',
      replanEntryOptions: 'packages/core/src/coach/replan.ts',
      replanProgress: 'packages/core/src/coach/replan.ts',
      metresRunByDay: 'packages/core/src/coach/replan.ts',
      planDayDate: 'packages/core/src/coach/replan.ts',
    },
    notes: [
      'replan input is a scenario, built as in packages/core/test/replan.guardrail.test.ts. history: for k in 1..42 days before 2026-03-02, skip k % 7 in {0, 3}; k % 7 == 1 runs 0.3 x km, else 0.7 x km / 4 (x 1000 m, sportType run). plan = buildAthletePlan(danielsPlanInputs({ profile: {}, runs: history, asOf: 2026-03-01, currentVdot: { vdot, source: race } }), { goal, startDate: 2026-03-02, weeks, asOf: 2026-03-02, planId: g, kind: build for "build" }); a race goal gets date = start + weeks x 7 - 1 + raceLater (default 0); with raceLater the plan is built with preferences { runDaysPerWeek: 5, longRunDay: the weekday of the race, units: km } and then saved with longRunDay 7; "build" uses the goal { distance: 10k, name: 10k }.',
      'Progress (planId g, updatedAt asOf, no overrides), asOf = start + asOfDay: for the n-th planSessions entry before asOf (and on asOf only when todayDone, which runs it in full), f per past: done 1; third-missed 0 when n % 3 == 0; third-run 1 when n % 3 == 0, else 0; last10-missed 0 when daysBetween(date, asOf) <= 10; last14-missed and last21-missed the same with 14 and 21; longer 1.2; partial 0.6; nothing 0; marked: even n is a user "completed" with no activity, odd n 1. f <= 0 or no planned distance: "missed" (matcher) when before asOf, else no entry. Otherwise runs gets planned x f metres and the entry is completed (f >= 0.8) or partial, activityId "a-<key>", actualDistanceM round(planned x f), source matcher.',
      'replan options: asOf, profile {}, runs, currentVdot, reason when given, gap when given (PLAN-033: currentVdot.vdot x vdotFactor to 1 dp when 0 < vdotFactor < 1), held [a, b] as the days asOf + a to asOf + b when given (none gets more than the plan had, and nothing hard), athleteContext { seedCtl: km x 0.9, seedAtl: km, experienceLevel: intermediate } when seeded. Output: the plan projected (revision, replannedFrom, replanReason, methodology, kind, dates, summary; weeks with one row per session [day, type, libraryId, targetDistanceM, targetDurationSec, targetTss]); progress entries as "<key> <status>"; validation violations as "<severity> <rule>@<week|->: <message>"; inputs with recentRuns as a count; repairs as "<rule>@<week|->". A ReplanError gives { error: code, violations }.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// route-simplify.json (MAP-001)
// ---------------------------------------------------------------------------

/** Degrees per metre of latitude (mean Earth radius 6,371,008.8 m). */
const DEG_PER_M = 180 / (Math.PI * 6_371_008.8);
const r7 = (x: number) => Number(x.toFixed(7));

/** A seeded 1 Hz run: ~3 m steps with a drifting heading, at 7 decimals. */
function gpsWalk(seed: number, n: number, start: LatLng, turn = 0.6): LatLng[] {
  const rnd = mulberry32(seed);
  const pts: LatLng[] = [];
  let [lat, lng] = start;
  let heading = rnd() * 2 * Math.PI;
  for (let i = 0; i < n; i++) {
    pts.push([r7(lat), r7(lng)]);
    heading += (rnd() - 0.5) * turn;
    const step = 2 + rnd() * 2;
    lat += step * Math.cos(heading) * DEG_PER_M;
    lng += (step * Math.sin(heading) * DEG_PER_M) / Math.cos((lat * Math.PI) / 180);
  }
  return pts;
}

/** A closed, wobbly ~2.5 km loop sampled at n fixes (first == last). */
function gpsLoop(seed: number, n: number, center: LatLng): LatLng[] {
  const rnd = mulberry32(seed);
  const pts: LatLng[] = [];
  const kx = Math.cos((center[0] * Math.PI) / 180);
  for (let i = 0; i < n; i++) {
    const t = (i / (n - 1)) * 2 * Math.PI;
    const rM = 400 + 60 * Math.sin(3 * t) + (i === 0 || i === n - 1 ? 0 : (rnd() - 0.5) * 4);
    pts.push([
      r7(center[0] + rM * Math.sin(t) * DEG_PER_M),
      r7(center[1] + (rM * Math.cos(t) * DEG_PER_M) / kx),
    ]);
  }
  return pts;
}

function routeSimplifyFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const simplify = (name: string, points: LatLng[], options?: SimplifyRouteOptions) =>
    run(cases, name, 'simplifyRoute', { points, options }, (i) =>
      simplifyRoute(i.points, i.options),
    );

  const loop = gpsLoop(11, 360, [-1.2345, 36.8355]);
  const out = gpsWalk(21, 150, [51.5007, -0.1246], 0.15);
  const outAndBack: LatLng[] = [
    ...out,
    ...out
      .slice(0, -1)
      .reverse()
      .map(([lat, lng], i): LatLng => [r7(lat + 0.00004 + (i % 5) * 1e-6), r7(lng)]),
  ];
  const walk = gpsWalk(31, 900, [47.6062, -122.3321]);
  const line: LatLng[] = Array.from({ length: 40 }, (_, i) => [r7(40 + i * 0.00003), -3.7]);
  const spiky = gpsWalk(41, 120, [35.6762, 139.6503], 0.3);
  spiky[30] = [r7(spiky[30][0] + 0.01), spiky[30][1]]; // ~1.1 km in 1 s
  spiky[31] = [r7(spiky[31][0] + 0.01), spiky[31][1]];
  spiky[80] = [spiky[80][0], r7(spiky[80][1] - 0.02)];
  const spikyTimes = spiky.map((_, i) => i);
  const leadSpike: LatLng[] = [[r7(spiky[1][0] + 0.05), spiky[1][1]], ...spiky.slice(1, 40)];
  const junk: LatLng[] = [
    [0, 0],
    [-33.8688, 151.2093],
    [-33.86883, 151.20934],
    [95, 10],
    [-33.86886, 200],
    [0.000001, -0.000004],
    [-33.86889, 151.20941],
    [-33.86892, 151.20945],
  ];

  simplify('loop, 360 fixes, defaults (first == last kept)', loop);
  simplify('loop, maxPoints 20 (tolerance raised)', loop, { maxPoints: 20 });
  simplify('loop, tolerance 1 m', loop, { toleranceM: 1 });
  simplify('out-and-back, 299 fixes, defaults', outAndBack);
  simplify('out-and-back, tolerance 2 m, maxPoints 30', outAndBack, {
    toleranceM: 2,
    maxPoints: 30,
  });
  simplify('2-point route', [
    [10.123456, 20.654321],
    [10.12401, 20.6549],
  ]);
  simplify('single fix', [[10.1, 20.2]]);
  simplify('empty', []);
  simplify('straight line -> its ends', line);
  simplify('random walk, 900 fixes, defaults', walk);
  simplify('random walk, maxPoints 50', walk, { maxPoints: 50 });
  simplify('random walk, tolerance 20 m', walk, { toleranceM: 20 });
  simplify('random walk, maxPoints 2', walk, { maxPoints: 2 });
  simplify('GPS spikes with times (3 fixes dropped)', spiky, { timesSec: spikyTimes });
  simplify('GPS spikes without times (kept)', spiky);
  simplify('leading spike with times', leadSpike, {
    timesSec: leadSpike.map((_, i) => i),
    toleranceM: 2,
  });
  simplify('null island and out-of-range fixes', junk);

  // MAP-030/MAP-010: which input fixes survive, so per-fix distance/time can ride along.
  const indices = (name: string, points: LatLng[], options?: SimplifyRouteOptions) =>
    run(cases, name, 'simplifyRouteIndices', { points, options }, (i) =>
      simplifyRouteIndices(i.points, i.options),
    );
  indices('indices: loop, maxPoints 20', loop, { maxPoints: 20 });
  indices('indices: random walk, defaults', walk);
  indices('indices: GPS spikes with times', spiky, { timesSec: spikyTimes });
  indices('indices: leading spike with times', leadSpike, {
    timesSec: leadSpike.map((_, i) => i),
    toleranceM: 2,
  });
  indices('indices: null island and out-of-range fixes', junk);
  indices('indices: single fix', [[10.1, 20.2]]);

  for (const [name, points, times] of [
    ['spikes, 1 Hz times', spiky.slice(25, 40), spikyTimes.slice(25, 40)],
    ['leading spike', leadSpike.slice(0, 8), [0, 1, 2, 3, 4, 5, 6, 7]],
    ['junk fixes, no times', junk, undefined],
    [
      'null and repeated times: a repeated time allows <= 15 m, a null time skips the check',
      [
        [47.6, -122.3],
        [47.60005, -122.3],
        [47.6005, -122.3],
        [47.601, -122.3],
        [47.7, -122.3],
      ],
      [0, 0, 0, null, 10],
    ],
    [
      'long gap at running speed',
      [
        [47.6, -122.3],
        [47.601, -122.3],
        [47.611, -122.3],
      ],
      [0, 60, 61],
    ],
  ] as Array<[string, LatLng[], (number | null)[] | undefined]>) {
    run(cases, name, 'cleanGpsFixes', { points, timesSec: times }, (i) =>
      cleanGpsFixes(i.points, i.timesSec),
    );
  }

  run(
    cases,
    'loop route, maxPoints 60',
    'routeFromPoints',
    { points: loop, options: { maxPoints: 60 } },
    (i) => routeFromPoints(i.points, i.options),
  );
  run(cases, 'one usable fix -> null', 'routeFromPoints', { points: junk.slice(0, 2) }, (i) =>
    routeFromPoints(i.points),
  );
  for (const [name, points, options] of [
    ['loop', loop, { maxPoints: 60 }],
    ['out-and-back', outAndBack, { maxPoints: 40 }],
    ['random walk', walk, { maxPoints: 80 }],
  ] as Array<[string, LatLng[], SimplifyRouteOptions]>) {
    const simplified = simplifyRoute(points, options);
    run(cases, `encoded simplified ${name}`, 'encodePolyline', { points: simplified }, (i) =>
      encodePolyline(i.points),
    );
  }

  // MAP-030: the indices of the kept fixes, to carry distance/time streams onto the simplified line.
  for (const [name, points, options] of [
    ['loop, maxPoints 60', loop, { maxPoints: 60 }],
    ['random walk, defaults', walk, {}],
    ['GPS spikes with times', spiky, { timesSec: spikyTimes, toleranceM: 2 }],
    ['null island and out-of-range fixes', junk, {}],
    ['single fix', [[10.1, 20.2]], {}],
  ] as Array<[string, LatLng[], SimplifyRouteOptions]>) {
    run(cases, name, 'simplifyRouteIndices', { points, options }, (i) =>
      simplifyRouteIndices(i.points, i.options),
    );
  }
  for (const [name, a, b] of [
    ['100 m north at the equator', [0, 0], [0.000899, 0]],
    ['east at 60 degrees', [60, 10], [60, 10.002]],
    ['diagonal in Nairobi', [-1.2345, 36.8355], [-1.2301, 36.8402]],
  ] as Array<[string, LatLng, LatLng]>) {
    run(cases, name, 'gpsDistanceM', { a, b }, (i) => gpsDistanceM(i.a, i.b));
  }

  return {
    file: 'route-simplify.json',
    description:
      'GPS route simplification to a bounded point count, bad-fix filtering and the storable route of raw fixes (MAP-001).',
    functions: {
      simplifyRoute: 'packages/core/src/science/polyline.ts',
      simplifyRouteIndices: 'packages/core/src/science/polyline.ts',
      cleanGpsFixes: 'packages/core/src/science/polyline.ts',
      routeFromPoints: 'packages/core/src/science/polyline.ts',
      encodePolyline: 'packages/core/src/science/polyline.ts',
      gpsDistanceM: 'packages/core/src/science/polyline.ts',
    },
    notes: [
      'Points are [lat, lng] in decimal degrees. options (all optional): toleranceM (default 5, floored at 0), maxPoints (default 500, floor, at least 2), timesSec (elapsed seconds parallel to points; null = unknown).',
      'cleanGpsFixes: drop a fix that is non-finite, |lat| > 90, |lng| > 180 or null island (|lat| < 1e-5 and |lng| < 1e-5); round the rest to 5 decimals (JS Math.round(x * 1e5) / 1e5). tooFast(a, b): both times known and (dt = tb - ta) > 0 ? d / dt > 15 : d > 15, d = local equirectangular metres (kx = cos(mean of the two lats), R = 6371008.8). While start + 2 < n and tooFast(start, start+1) and not tooFast(start+1, start+2): start++. Then keep each fix from start that is not tooFast from the last kept fix.',
      'simplifyRoute: cleaned fixes; <= 2 are returned as is. Project x = lng * cos(mean lat) * R * pi/180, y = lat * R * pi/180. RDP significance with an explicit stack (pop [a, b, cap]; the point of max distance to the SEGMENT a-b (to point a when a == b), first index on ties, gets sig = min(d, cap) and the next pick number; push [best, b, sig] then [a, best, sig]); the ends have sig Infinity and pick numbers 0, 1. Keep every index with sig > toleranceM; when more than maxPoints, keep the maxPoints with the highest sig (ties: lower pick number first), in index order.',
      'simplifyRouteIndices (MAP-030): the input indices of the fixes simplifyRoute keeps, in order. gpsDistanceM: the local equirectangular metres cleanGpsFixes uses (kx = cos(mean of the two lats), R = 6371008.8).',
      'routeFromPoints: simplifyRoute, then null when < 2 points, else { points, bounds, start, finish } as routeFromPolyline.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// route-splits.json (MAP-002)
// ---------------------------------------------------------------------------

/** Haversine metres (R = 6371008.8), for the fixtures' distance streams. */
function fixtureDistanceM(a: LatLng, b: LatLng): number {
  const rad = Math.PI / 180;
  const dLat = (b[0] - a[0]) * rad;
  const dLng = (b[1] - a[1]) * rad;
  const h =
    Math.sin(dLat / 2) ** 2 + Math.cos(a[0] * rad) * Math.cos(b[0] * rad) * Math.sin(dLng / 2) ** 2;
  return 2 * 6_371_008.8 * Math.asin(Math.sqrt(h));
}

/**
 * A track over `points` like a FIT/Strava stream: distance in metres and
 * elapsed seconds (both 1 decimal) at `pace(distanceM)` s/km.
 */
function fixtureTrack(points: LatLng[], pace: (distanceM: number) => number): RouteTrack {
  const distanceM = [0];
  const timeSec = [0];
  let d = 0;
  let t = 0;
  for (let i = 1; i < points.length; i++) {
    const dd = fixtureDistanceM(points[i - 1], points[i]);
    t += (dd * pace(d)) / 1000;
    d += dd;
    distanceM.push(r1(d));
    timeSec.push(r1(t));
  }
  return { points, distanceM, timeSec };
}

/** The track with a stop after point `at`: `fixes` fixes `dtSec` apart, creeping `creepM` each. */
function fixturePause(
  tr: RouteTrack,
  at: number,
  fixes: number,
  dtSec: number,
  creepM = 0,
): RouteTrack {
  const points = tr.points.slice(0, at + 1) as LatLng[];
  const distanceM = tr.distanceM.slice(0, at + 1);
  const timeSec = tr.timeSec.slice(0, at + 1);
  for (let k = 1; k <= fixes; k++) {
    const [lat, lng] = tr.points[at];
    points.push([r7(lat + (k % 2) * creepM * DEG_PER_M), lng]);
    distanceM.push(r1(tr.distanceM[at] + k * creepM));
    timeSec.push(r1(tr.timeSec[at] + k * dtSec));
  }
  for (let i = at + 1; i < tr.points.length; i++) {
    points.push(tr.points[i]);
    distanceM.push(r1(tr.distanceM[i] + fixes * creepM));
    timeSec.push(r1(tr.timeSec[i] + fixes * dtSec));
  }
  return { points, distanceM, timeSec };
}

/** Seeded ~16 m-spaced fixes (a simplified run's spacing). */
function gpsSpread(seed: number, n: number, start: LatLng): LatLng[] {
  const rnd = mulberry32(seed);
  const pts: LatLng[] = [];
  let [lat, lng] = start;
  let heading = 0.3;
  for (let i = 0; i < n; i++) {
    pts.push([r7(lat), r7(lng)]);
    heading += (rnd() - 0.5) * 0.25;
    const step = 14 + rnd() * 4;
    lat += step * Math.cos(heading) * DEG_PER_M;
    lng += (step * Math.sin(heading) * DEG_PER_M) / Math.cos((lat * Math.PI) / 180);
  }
  return pts;
}

/** A track as JSON: a NaN coordinate is recorded as null (Kotlin reads it back as NaN). */
interface TrackJson {
  points: (number | null)[][];
  distanceM: number[];
  timeSec: number[];
}
const trackJson = (tr: RouteTrack): TrackJson => ({
  points: tr.points.map((p) => p.map((v) => (Number.isFinite(v) ? v : null))),
  distanceM: [...tr.distanceM],
  timeSec: [...tr.timeSec],
});
const trackFromJson = (tr: TrackJson): RouteTrack => ({
  points: tr.points.map((p) => p.map((v) => (v === null ? Number.NaN : v)) as LatLng),
  distanceM: tr.distanceM,
  timeSec: tr.timeSec,
});

function routeSplitsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  /** Whole s/km per pace, as the pace ladder shows them. */
  const ladder = (vdot: number) => {
    const p = danielsPaces(vdot);
    return {
      E: Math.round(p.easy.fast.secPerKm),
      Eslow: Math.round(p.easy.slow.secPerKm),
      M: Math.round(p.marathon.secPerKm),
      T: Math.round(p.threshold.secPerKm),
      I: Math.round(p.interval.secPerKm),
    };
  };
  const z50 = ladder(50);
  const z38 = ladder(38);

  const loop = gpsLoop(52, 240, [-1.2345, 36.8355]); // ~2.6 km
  const spread = gpsSpread(54, 300, [40.4168, -3.7038]); // ~4.8 km
  const noise = mulberry32(55);
  const steadyEasy = fixtureTrack(spread, () => z50.E);
  const intervals = fixtureTrack(spread, (d) =>
    d >= 1000 && d < 3000 ? (Math.floor((d - 1000) / 500) % 2 === 0 ? z50.I : z50.E + 20) : z50.E,
  );
  const progression = fixtureTrack(spread, (d) => (d < 1600 ? z38.E : d < 3200 ? z38.M : z38.T));
  const noisy = fixtureTrack(spread, () => z50.T * (1 + (noise() - 0.5) * 0.06));
  const tempoPaused = fixturePause(
    fixturePause(
      fixtureTrack(loop, (d) => (d < 800 ? z50.E : z50.T)),
      120,
      8,
      5,
      0.4,
    ),
    20,
    20,
    3,
  );
  const shuffle = fixtureTrack(spread, () => z50.Eslow + 90);
  const exactKm: RouteTrack = {
    points: [
      [0.5, 0.5],
      [0.5045, 0.5],
      [0.509, 0.5],
    ],
    distanceM: [0, 500, 1000],
    timeSec: [0, 140, 260],
  };
  const dirty: RouteTrack = {
    points: [
      [10, 10],
      [Number.NaN, 10],
      [10.0045, 10],
      [10.009, 10],
      [10.0135, 10],
      [10.018, 10],
    ],
    distanceM: [0, 100, 500, 450, 1500, 2000],
    timeSec: [0, 30, 150, 200, 450, 600],
  };
  const still: RouteTrack = {
    points: [
      [1, 1],
      [1, 1],
      [1, 1],
    ],
    distanceM: [0, 0, 0],
    timeSec: [0, 10, 20],
  };

  for (const [name, tr, unit] of [
    ['steady easy, km', steadyEasy, 'km'],
    ['steady easy, mi', steadyEasy, 'mi'],
    ['intervals, km (uneven splits)', intervals, 'km'],
    ['paused tempo loop, km (pause time counts)', tempoPaused, 'km'],
    ['finish exactly on 1 km', exactKm, 'km'],
    ['under a mile', exactKm, 'mi'],
    ['dirty: NaN fix and distance running backwards', dirty, 'km'],
    ['one point', { points: [[1, 1]], distanceM: [0], timeSec: [0] }, 'km'],
  ] as Array<[string, RouteTrack, 'km' | 'mi']>) {
    run(cases, name, 'routeSplitMarkers', { track: trackJson(tr), unit }, (i) =>
      routeSplitMarkers(trackFromJson(i.track), i.unit),
    );
  }

  for (const vdot of [20, 30, 38, 50, 66, 85]) {
    run(cases, `vdot ${vdot}`, 'routePaceBandLimits', { vdot }, (i) =>
      routePaceBandLimits(danielsPaces(i.vdot)),
    );
  }

  for (const [name, tr, vdot] of [
    ['steady easy at VDOT 50: one E band', steadyEasy, 50],
    ['intervals 2 x 500 m I with 500 m easy at VDOT 50', intervals, 50],
    ['progression E -> M -> T at VDOT 38', progression, 38],
    ['T pace with +-3% noise at VDOT 50', noisy, 50],
    ['paused tempo loop (stop and standing jitter) at VDOT 50', tempoPaused, 50],
    ['shuffle slower than easy at VDOT 50', shuffle, 50],
    ['same shuffle at VDOT 30', shuffle, 30],
    ['short run under the window', exactKm, 50],
    ['dirty track', dirty, 50],
    ['no movement', still, 50],
  ] as Array<[string, RouteTrack, number]>) {
    run(cases, name, 'routePaceSegments', { track: trackJson(tr), vdot }, (i) =>
      routePaceSegments(trackFromJson(i.track), danielsPaces(i.vdot)),
    );
  }

  run(cases, 'dirty track', 'cleanRouteTrack', { track: trackJson(dirty) }, (i) =>
    cleanRouteTrack(trackFromJson(i.track)),
  );

  return {
    file: 'route-splits.json',
    description:
      'Whole-km / whole-mile split markers on a GPS route and the route cut into Daniels pace bands (MAP-002).',
    functions: {
      routeSplitMarkers: 'packages/core/src/science/route-track.ts',
      routePaceBandLimits: 'packages/core/src/science/route-track.ts',
      routePaceSegments: 'packages/core/src/science/route-track.ts',
      cleanRouteTrack: 'packages/core/src/science/route-track.ts',
    },
    notes: [
      'track: { points: [lat, lng][], distanceM: number[], timeSec: number[] }, parallel; a null coordinate stands for NaN. Pace bands take danielsPaces(vdot).',
      'cleanRouteTrack: the first min(lengths) entries; drop a point with a non-finite lat, lng, distance or time; distance and time become running maxima.',
      'routeSplitMarkers: unit km = 1000 m, mi = 1609.344 m; < 2 points -> []. For n = 1.. while n * unit <= last distance: j = first index with distance >= x; j == 0 -> point 0 and its time; else lerp lat, lng and time by f = (x - d[j-1]) / (d[j] - d[j-1]). label String(n); distanceM toFixed 1, position toFixed 6, elapsedSec and splitSec (minus the previous marker, or minus the time at distance 0) toFixed 1.',
      'routePaceBandLimits: Math.round s/km of easy.slow, easy.fast, M, T, I, R; edges [Eslow, (Efast + M) / 2, (M + T) / 2, (T + I) / 2, (I + R) / 2], each min-ed with the previous; band k has slow edge edges[k-1] (null for slow) and fast edge edges[k] (null for R). A pace is in the first band whose fast edge is null or < the pace.',
      'routePaceSegments: stretch s (points s, s+1) moves when dt > 0 and dd / dt >= 1 m/s; raw pace dt / dd * 1000. md / mt = cumulative moving distance / time. width = min(200, total moving distance); lo = min(max(centre - width / 2, 0), total - width), centre = (md[s] + md[s+1]) / 2, hi = lo + width. Pace = distance-weighted median of the moving stretches overlapping [lo, hi] (overlap min(hi, md[j+1]) - max(lo, md[j]) > 0; sort by pace, ties by index; the first whose cumulative weight >= half the total), toFixed 1, then banded. A non-moving stretch takes the band before it (the first moving band at the start). Runs of one band become segments that share their boundary point; distanceM (track distance) and movingSec toFixed 1; secPerKm = movingSec / moving distance * 1000 toFixed 1, null when 0. No moving distance -> [].',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// route-trim.json (MAP-003)
// ---------------------------------------------------------------------------

function routeTrimFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const trim = (name: string, points: LatLng[], metres: number) =>
    run(cases, name, 'trimRoute', { points, metres }, (i) => trimRoute(i.points, i.metres));

  // The MAP-001 fixtures, simplified the way a stored route is.
  const loop = simplifyRoute(gpsLoop(11, 360, [-1.2345, 36.8355]));
  const out = gpsWalk(21, 150, [51.5007, -0.1246], 0.15);
  const outAndBack = simplifyRoute([
    ...out,
    ...out
      .slice(0, -1)
      .reverse()
      .map(([lat, lng], i): LatLng => [r7(lat + 0.00004 + (i % 5) * 1e-6), r7(lng)]),
  ]);
  const walk = simplifyRoute(gpsWalk(31, 900, [47.6062, -122.3321]));
  const line: LatLng[] = Array.from({ length: 41 }, (_, i) => [
    Number((40 + i * 0.0009).toFixed(5)),
    -3.7,
  ]);

  for (const metres of [0, 200, 500, 1000]) trim(`loop (~2.6 km), ${metres} m`, loop, metres);
  trim('out-and-back (~0.9 km), 200 m (measured along the line)', outAndBack, 200);
  trim('out-and-back (~0.9 km), 500 m: shorter than twice the trim, no map', outAndBack, 500);
  trim('random walk, 500 m', walk, 500);
  trim('random walk, 1000 m', walk, 1000);
  trim('straight line (~4 km, a point every ~100 m), 500 m', line, 500);
  trim('cut 5 cm short of a point (1000.7 m)', line, 1000.7);
  trim(
    'two points ~1.1 km apart, 200 m (cut mid-segment)',
    [
      [0, 0],
      [0, 0.01],
    ],
    200,
  );
  trim(
    'two points ~1.1 km apart, 1000 m: no map',
    [
      [0, 0],
      [0, 0.01],
    ],
    1000,
  );
  trim(
    'repeated fixes (zero-length segments), 200 m',
    [
      [10, 20],
      [10, 20],
      [10.002, 20],
      [10.004, 20],
      [10.004, 20],
      [10.006, 20],
    ],
    200,
  );
  trim('single point, 200 m', [[10, 20]], 200);
  trim('empty, 200 m', [], 200);
  trim('negative trim is Off', line.slice(0, 5), -100);

  for (const [name, encoded, metres] of [
    ['reference polyline, 1 km', '_p~iF~ps|U_ulLnnqC_mqNvxq`@', 1000],
    ['reference polyline, Off', '_p~iF~ps|U_ulLnnqC_mqNvxq`@', 0],
    ['two fixes ~1.8 m apart, 200 m: null', '??_@?', 200],
  ] as Array<[string, string, number]>) {
    run(cases, name, 'trimmedRoute', { polyline: encoded, metres }, (i) => {
      const route = routeFromPolyline(i.polyline);
      return route ? trimmedRoute(route, i.metres) : null;
    });
  }

  // MAP-012: the trim on a track (pace colours) and on split markers.
  const runTrack = fixtureTrack(gpsSpread(54, 300, [40.4168, -3.7038]), (d) =>
    d < 2000 ? 330 : 270,
  ); // ~4.8 km
  const shortTrack = fixtureTrack(gpsSpread(56, 40, [51.5, -0.12]), () => 300); // ~640 m
  const dirtyTrack: RouteTrack = {
    points: [
      [10, 10],
      [Number.NaN, 10],
      [10.0045, 10],
      [10.009, 10],
      [10.0135, 10],
      [10.018, 10],
    ],
    distanceM: [0, 100, 500, 450, 1500, 2000],
    timeSec: [0, 30, 150, 200, 450, 600],
  };
  for (const [name, tr, metres] of [
    ['run (~4.8 km), Off', runTrack, 0],
    ['run (~4.8 km), 200 m', runTrack, 200],
    ['run (~4.8 km), 1000 m', runTrack, 1000],
    ['short run (~640 m), 500 m: null', shortTrack, 500],
    ['dirty track (NaN fix, distance backwards), 200 m', dirtyTrack, 200],
  ] as Array<[string, RouteTrack, number]>) {
    run(cases, name, 'trimRouteTrack', { track: trackJson(tr), metres }, (i) =>
      trimRouteTrack(trackFromJson(i.track), i.metres),
    );
  }
  for (const [name, tr, unit, metres] of [
    ['run, km, Off', runTrack, 'km', 0],
    ['run, km, 500 m', runTrack, 'km', 500],
    ['run, km, 1000 m', runTrack, 'km', 1000],
    ['run, mi, 1000 m', runTrack, 'mi', 1000],
    ['short run, km, 500 m: none', shortTrack, 'km', 500],
  ] as Array<[string, RouteTrack, 'km' | 'mi', number]>) {
    run(cases, name, 'trimmedRouteSplitMarkers', { track: trackJson(tr), unit, metres }, (i) =>
      trimmedRouteSplitMarkers(trackFromJson(i.track), i.unit, i.metres),
    );
  }

  run(cases, 'the setting', 'routeTrimOptions', {}, () => ({
    label: ROUTE_TRIM_SETTING_LABEL,
    options: ROUTE_TRIM_OPTIONS,
  }));

  return {
    file: 'route-trim.json',
    description:
      "The start/finish privacy trim: everything within N metres (along the line) of either end of a route removed for drawing, and the setting's choices (MAP-003).",
    functions: {
      trimRoute: 'packages/core/src/science/polyline.ts',
      trimmedRoute: 'packages/core/src/science/polyline.ts',
      routeTrimOptions: 'packages/core/src/science/polyline.ts',
      trimRouteTrack: 'packages/core/src/science/route-track.ts',
      trimmedRouteSplitMarkers: 'packages/core/src/science/route-track.ts',
    },
    notes: [
      'trimRoute(points, metres): metres <= 0 or not finite -> the points unchanged. Fewer than 2 points -> []. cum[0] = 0, cum[i] = cum[i-1] + gpsDistanceM(points[i-1], points[i]) (route-simplify.json); total = cum[n-1]; not total > 2 * metres -> [] (no map). at(d): j = first index >= 1 with cum[j] >= d (or n-1); f = (d - cum[j-1]) / (cum[j] - cum[j-1]), 0 for a zero-length segment; lat and lng lerped by f, each rounded to 5 decimals (JS Math.round(x * 1e5) / 1e5). Output: at(metres), every point with metres < cum[i] < total - metres in order, at(total - metres).',
      'trimmedRoute(route, metres): route is routeFromPolyline(polyline). Off -> the route unchanged; else trimRoute(route.points), null when < 2 points, else { points, bounds, start, finish } as routeFromPolyline.',
      "routeTrimOptions: the setting's title and its choices { metres, label } in order; the default is Off (0 m). Every app shows exactly these labels.",
      'trimRouteTrack(track, metres) (MAP-012): track as in route-splits.json. Off -> the track unchanged. Else cleanRouteTrack(track); points = trimRoute(clean points, metres); < 2 points -> null. cum as in trimRoute over the clean points; at(x): the same j and f as trimRoute, distance and time lerped by f, each toFixed 1. distanceM / timeSec = at(metres), the clean value of every point with metres < cum[i] < total - metres, at(total - metres).',
      'trimmedRouteSplitMarkers(track, unit, metres) (MAP-012): routeSplitMarkers(track, unit); Off -> all of them; trimRouteTrack null -> []; else the markers with first distance <= distanceM <= last distance of trimRouteTrack.',
    ],
    cases,
  };
}

/** NAV-001: the Progress hub's metric catalogue, tiles and detail pages for the demo season. */
function metricTilesFile(now: string): GoldenFile {
  const cases: GoldenCase[] = [];
  run(cases, 'the catalogue, status words and templates', 'METRIC_CATALOGUE', {}, () => ({
    groups: METRIC_GROUPS,
    ids: METRIC_IDS,
    ranges: METRIC_RANGES,
    rangeDays: METRIC_RANGE_DAYS,
    emptyReasons: METRIC_EMPTY_REASONS,
    catalogue: METRIC_CATALOGUE,
    statusWords: METRIC_STATUS_WORDS,
    tones: METRIC_TONES,
    statusTones: METRIC_STATUS_TONES,
    emptyText: METRIC_EMPTY_TEXT,
    explanations: METRIC_EXPLANATIONS,
    methods: METRIC_METHODS,
    methodValues: METRIC_METHOD_VALUES,
    constants: {
      METRIC_CHANGE_SHORT_DAYS,
      METRIC_CHANGE_LONG_DAYS,
      METRIC_SPARKLINE_DAILY_POINTS,
      METRIC_SPARKLINE_WEEKLY_POINTS,
      METRIC_WEEK_DAYS,
      FITNESS_STEADY_PER_WEEK,
      FITNESS_RAMP_WEEKS,
      HRV_NORMAL_BAND_SD,
      HRV_SD_FLOOR_MS,
      SLEEP_TARGET_HOURS,
      METRIC_DEFAULT_PREDICTION_M,
    },
  }));

  const demo = demoMetricInput(now);
  run(cases, 'demo season at the reference clock', 'metricTiles', { input: demo, asOf: now }, (i) =>
    metricTiles(i.input as MetricInput, i.asOf),
  );
  run(
    cases,
    'demo season: every metric over every range',
    'metricDetail',
    { input: demo, asOf: now, ids: METRIC_IDS, ranges: METRIC_RANGES },
    (i) =>
      i.ids.flatMap((id) =>
        i.ranges.map((range) => metricDetail(id, range, i.input as MetricInput, i.asOf)),
      ),
  );

  const empty: MetricInput = {
    dailyLoads: [],
    wellness: [],
    intensity: [],
    experienceLevel: 'intermediate',
    vdotSteps: [],
    vdotNow: null,
    prediction: null,
  };
  run(cases, 'no data: every tile empty', 'metricTiles', { input: empty, asOf: now }, (i) =>
    metricTiles(i.input as MetricInput, i.asOf),
  );

  // Ten days of resting HR only (no HRV baseline), a stale profile VDOT, a lone
  // load 3 weeks ago: insufficient data, old readings, rest week, broken streak.
  const asOf = '2026-07-09';
  const sparse: MetricInput = {
    dailyLoads: [
      {
        date: addDays(asOf, -20),
        tss: 60,
        durationSec: 3600,
        distanceM: 10_000,
        method: 'hrtss',
        activityIds: [],
      },
    ],
    wellness: [
      ...Array.from({ length: 6 }, (_, k) => ({
        date: addDays(asOf, -14 + k),
        restingHr: 52,
        hrv: 55,
      })),
      { date: addDays(asOf, -8), restingHr: 53, sleepHours: 6.2 },
    ],
    intensity: [{ date: addDays(asOf, -20), easySec: 1800, moderateSec: 1200, hardSec: 600 }],
    experienceLevel: 'beginner',
    vdotSteps: [{ date: addDays(asOf, -200), vdot: 38.2 }],
    vdotNow: { source: 'profile', ageDays: 200, freshness: 'expired' },
    prediction: null,
  };
  run(cases, 'sparse data', 'metricTiles', { input: sparse, asOf }, (i) =>
    metricTiles(i.input as MetricInput, i.asOf),
  );
  run(
    cases,
    'sparse data: details over 4w',
    'metricDetail',
    { input: sparse, asOf, ids: METRIC_IDS, range: '4w' },
    (i) => i.ids.map((id) => metricDetail(id, '4w', i.input as MetricInput, i.asOf)),
  );

  const race = { medianSec: 7228, lowSec: 6960, highSec: 7507 };
  const paces = { thresholdSecPerKm: 309, easyFastSecPerKm: 360, easySlowSecPerKm: 403, vdot: 38 };
  const details: { key: string | null; values: Record<string, number> }[] = [
    ...METRIC_IDS.map((id) => {
      const d = metricDetail(id, '4w', demo, now);
      return { key: d.explanationKey, values: d.explanationValues };
    }),
    ...['race', 'time_trial', 'profile', 'training'].map((source) => ({
      key: `trainingPaces.${source}`,
      values: paces,
    })),
    ...[1609.344, 5000, 10_000, 12_000, 21_097.5, 42_195, 50_000].map((distanceM) => ({
      key: 'racePrediction.high',
      values: { distanceM, ...race },
    })),
    {
      key: 'racePrediction.medium',
      values: { distanceM: 5000, medianSec: 1199.6, lowSec: 59, highSec: 3600 },
    },
    { key: 'racePrediction.low', values: { distanceM: 10_000, ...race } },
    { key: 'weeklyVolume.normal', values: { km: 50, previousKm: 32.2 } },
    { key: 'weeklyVolume.rampTooFast', values: { km: 64.4, rampPct: 48, capPct: 35 } },
    { key: 'weeklyVolume.rest', values: { km: 0, capPct: 35 } },
    { key: null, values: {} },
  ];
  for (const units of ['metric', 'imperial'] as const) {
    run(cases, `the explanations, ${units}`, 'metricExplanation', { units, details }, (i) =>
      i.details.map((d) => metricExplanation(d.key, d.values, i.units)),
    );
  }

  return {
    file: 'metric-tiles.json',
    description:
      'The Progress hub (NAV-001): the fixed metric catalogue, metricTiles and metricDetail for the demo season at the pinned reference clock, plus empty and sparse inputs. Kotlin (NAV-002) replays every case from its input.',
    functions: {
      METRIC_CATALOGUE: 'packages/core/src/metrics/catalogue.ts',
      metricTiles: 'packages/core/src/metrics/tiles.ts',
      metricDetail: 'packages/core/src/metrics/tiles.ts',
      metricExplanation: 'packages/core/src/metrics/view.ts',
    },
    notes: [
      'metricExplanation: the template of the key with its values in the runner units. *SecPerKm are m:ss per km or mile, medianSec/lowSec/highSec m:ss or h:mm:ss, distanceM the standard distance label or its length with 1 decimal, km and previousKm 1 decimal; every other value prints as String(n).',
      'asOf is truncated to YYYY-MM-DD; daily loads, wellness, intensity days and VDOT steps after it are ignored. Wellness is deduped by date (restingHrTrend rule).',
      'Every value, series point and change is rounded with toFixed(catalogue decimals). change.delta = round(to - from); direction from its sign. change is null when asOf - changeDays is before the metric start or either side is null.',
      'Sparkline: 28 daily points (asOf-27..asOf) or 8 weekly points (asOf-49, asOf-42, .., asOf); a point before the metric start is null. Weekly points are the 7 days ending on that day (rolling), not calendar weeks.',
      'Metric start: first load (form, fitness, fatigue, loadRatio, weeklyVolume, streak); first reading of the field (restingHr, hrv, sleep); first intensity day (intensity); the later of the first VDOT step and the first load (vdot, racePrediction, trainingPaces).',
      'form/fitness/fatigue: buildPmcSeries(loads <= asOf, throughDate asOf) tsb/ctl/atl. form status = classifyForm(tsb).key. fitness status: ramp = rampRatePerWeek(series, 2), cap = ctlRampCap(experienceLevel); ramp > cap rampTooFast, >= 0.5 building, <= -0.5 declining, else steady. fatigue: atl > ctl aboveFitness else belowFitness.',
      'loadRatio: buildAcwrSeries(..., throughDate asOf) acwr; status = the point flag.',
      'restingHr/hrv/sleep: series = the reading that day; value = latest reading in asOf-6..asOf (empty: noReadings without any reading, noRecentReadings without one in the window). restingHr status = restingHrTrend flag. hrv: recent asOf-6..asOf, baseline asOf-36..asOf-7; fewer than 5 baseline readings insufficient_data; else margin = 1 * max(population sd, 2), low below baseline - margin, high above baseline + margin, else balanced (7-day mean compared unrounded). sleep: 7-day mean >= 7 enough else short.',
      'vdot: the last step on or before the day; status = vdotNow.freshness (null without vdotNow). trainingPaces: danielsPaces(vdot).threshold.secPerKm; status = vdotNow.source. racePrediction: value = prediction.medianSec; series and change = predictRaceTimeSec(vdot at the day, prediction.distanceM); status = prediction.confidence.',
      'weeklyVolume: km in the 7 days ending on the day. Status: 0 km and 0 TSS rest; prior 7 days TSS > 0 and TSS > prior * MAX_WEEKLY_RAMP (1.35) rampTooFast; else normal.',
      'intensity: easy share of easy+moderate+hard seconds in the 7 days ending on the day, toFixed(1); null without time. Status: easyPct >= EASY_TARGET_PCT (80) onTarget else tooHard.',
      'streak: streaks(loads, day).currentWeeks. Status: 0 none; the streak includes the week of asOf active; else atRisk.',
      'tone = METRIC_STATUS_TONES[id.statusKey], neutral without a status or when empty. methodsAnchor is a docs/science/daniels.md anchor, or null where the Methods page has no section yet.',
      'metricDetail: from = max(asOf - rangeDays + 1, metric start) (all: the metric start); daily points every day to asOf, weekly points every 7 days back from asOf while >= from. explanationKey = id.statusKey (null when empty or without status).',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// fit-workout.json (PLAN-068)
// ---------------------------------------------------------------------------

function fitWorkoutFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const band = (fastSecPerKm: number, slowSecPerKm: number) => ({ fastSecPerKm, slowSecPerKm });
  const base = (
    type: WorkoutType,
    title: string,
    steps?: WorkoutStep[],
    extra: Partial<WorkoutSuggestion> = {},
  ): WorkoutSuggestion => ({
    type,
    title,
    description: '',
    rationale: '',
    date: '2026-07-14',
    ...(steps ? { steps } : {}),
    ...extra,
  });
  const sessions: Array<[string, WorkoutSuggestion]> = [
    [
      'easy run: one E step by time',
      base('easy', 'Easy 45 min', [
        { kind: 'steady', intensity: 'E', durationSec: 2700, paceRange: band(318, 354) },
      ]),
    ],
    [
      'threshold cruise intervals: 4 × 1.6 km T w/1 min jg',
      base('threshold', '4 × 1.6 km T w/1 min jg', [
        { kind: 'warmup', intensity: 'E', distanceM: 3000, paceRange: band(318, 354) },
        {
          repeat: 4,
          steps: [
            { kind: 'work', intensity: 'T', distanceM: 1600, paceRange: band(268, 272) },
            { kind: 'recovery', intensity: 'jog', durationSec: 60 },
          ],
        },
        { kind: 'cooldown', intensity: 'E', distanceM: 2000, paceRange: band(318, 354) },
      ]),
    ],
    [
      'I-pace repeats: 5 × 3 min I w/3 min jg, then 4 × 200 m R w/200 m walk',
      base('interval', '5 × 3 min I w/3 min jg', [
        { kind: 'warmup', intensity: 'E', durationSec: 900, paceRange: band(318, 354) },
        {
          repeat: 5,
          steps: [
            { kind: 'work', intensity: 'I', durationSec: 180, paceRange: band(244, 248) },
            { kind: 'recovery', intensity: 'jog', durationSec: 180 },
          ],
        },
        {
          repeat: 4,
          steps: [
            { kind: 'work', intensity: 'R', distanceM: 200, paceRange: band(226, 230) },
            { kind: 'recovery', intensity: 'walk', distanceM: 200 },
          ],
        },
        { kind: 'recovery', intensity: 'rest', durationSec: 120 },
        { kind: 'cooldown', intensity: 'E', durationSec: 600 },
      ]),
    ],
    [
      'long run with an M-pace finish',
      base('long', 'Long 22 km w/ 6 km M finish', [
        { kind: 'steady', intensity: 'E', distanceM: 16_000, paceRange: band(318, 354) },
        { kind: 'work', intensity: 'M', distanceM: 6000, paceRange: band(286, 290) },
      ]),
    ],
    [
      'race: one open step at race pace',
      base('race', 'Race day: 10k', undefined, {
        targetPaceSecPerKm: 255,
        targetDistanceM: 10_000,
      }),
    ],
    ['rest day: no file', base('rest', 'Rest')],
    [
      'easy run without steps: no file',
      base('easy', 'Easy 8 km', undefined, { targetDistanceM: 8000 }),
    ],
  ];
  for (const [name, session] of sessions) {
    run(cases, name, 'sessionToFitWorkout', { session }, (i) => {
      const messages = fitWorkoutMessages(i.session);
      const bytes = sessionToFitWorkout(i.session);
      return messages && bytes
        ? { messages, base64: Buffer.from(bytes).toString('base64'), size: bytes.length }
        : null;
    });
  }
  return {
    file: 'fit-workout.json',
    description:
      'Garmin FIT workout files for planned sessions (PLAN-068): the messages sessionToFitWorkout writes and the encoded file as base64. The Kotlin port (PLAN-069) and iOS reproduce both.',
    functions: {
      sessionToFitWorkout: 'packages/core/src/coach/fit-workout.ts',
      fitWorkoutMessages: 'packages/core/src/coach/fit-workout.ts',
    },
    notes: [
      'Output null: the session has no workout (rest, cross-training, no steps and not a race).',
      'File: 14-byte header (size 14, protocol 0x20, profile 21223 LE, data size LE, ".FIT", header CRC), then definitions once per message type (local 0 file_id, 1 workout, 2 workout_step; little endian), data messages, and the FIT CRC-16 of everything before it (LE).',
      'file_id fields: type(0) enum 5, manufacturer(1) uint16 255, product(2) uint16 0, time_created(4) uint32 = the session date at 00:00 UTC in seconds since 1989-12-31T00:00:00Z.',
      'workout fields: sport(4) enum 1 (running), num_valid_steps(6) uint16, wkt_name(8) string of 16 bytes (title with × as x and en/em dashes as -, every other character outside 0x20-0x7E removed, runs of spaces collapsed, trimmed, at most 15 chars, NUL padded; the session type when empty).',
      'workout_step fields: message_index(254) uint16, duration_type(1) enum (time 0, distance 1, open 5, repeat_until_steps_cmplt 6), duration_value(2) uint32 (ms, cm, the first step index; 0xFFFFFFFF for open), target_type(3) enum (speed 0, open 2), target_value(4) uint32 (the repeat count for a repeat, else 0), custom_target_value_low(5) / high(6) uint32 mm/s = round(1e6 / slowSecPerKm) / round(1e6 / fastSecPerKm) (0xFFFFFFFF without a band), intensity(7) enum (active 0, rest 1, warmup 2, cooldown 3, recovery 4; 0xFF on a repeat step).',
      "Steps: one per leaf step in order; after each repeat block a repeat_until_steps_cmplt step pointing at the block's first step. Intensity: warmup/cooldown/recovery from the kind, work/steady active, any step with intensity rest is rest. A race is one open step with low = high = round(1e6 / targetPaceSecPerKm) (open target without a pace).",
    ],
    cases,
  };
}

/** The 12-week Daniels 10k (goal 40:00) of the gap and edit cases, from 50 km/week at VDOT 50. */
function editDanielsPlan(): TrainingPlan {
  return buildAthletePlan(
    danielsPlanInputs({
      profile: profile({}),
      runs: disruptionLived(disruptionHandPlan(['RQEEERL']), 50, D_START, 0).runs,
      asOf: addDays(D_START, -1),
      currentVdot: { vdot: 50, source: 'race' },
    }),
    {
      goal: { distance: '10k', name: '10k', goalTimeSec: 2400, date: addDays(D_START, 83) },
      startDate: D_START,
      weeks: 12,
      asOf: D_START,
      planId: 'p',
    },
  ).result.plan;
}

/** An edited plan's rows with what the edits store on it (the days' words are in `changes`). */
const editPlanView = (p: TrainingPlan | null) =>
  p
    ? {
        ...replanPlanView(p),
        goal: p.goal,
        tuneUps: p.tuneUps,
        holds: p.holds,
        raceBuiltFor: p.raceBuiltFor,
      }
    : null;

type PlanEditKind = 'hand' | 'daniels';

/** The scenes and the `editPlan` cases of the two plan-edit goldens. */
function planEditCases(cases: GoldenCase[]) {
  type Kind = PlanEditKind;
  const HANDS = ['RQEQERL', 'RQEQERL', 'RQEQERL', 'REEEERX'];
  const D = (n: number) => addDays(D_START, n);
  /** The plan lived to `asOf`, with `first` edits already saved. */
  const scene = (i: { kind: Kind; asOf: string; first: PlanEditRequest[]; held?: HeldDays[] }) => {
    let plan = i.kind === 'hand' ? disruptionHandPlan(HANDS) : editDanielsPlan();
    const lived = disruptionLived(plan, 50, i.asOf, 0);
    const opts = {
      asOf: i.asOf,
      profile: profile({}),
      runs: lived.runs,
      currentVdot: { vdot: 50, source: 'race' as const },
    };
    for (const q of i.first) {
      const next = editPlan(plan, lived.progress, q, opts).plan;
      if (!next) throw new Error(`golden setup edit refused: ${JSON.stringify(q)}`);
      plan = next;
    }
    return {
      plan,
      progress: lived.progress,
      opts: { ...opts, ...(i.held ? { held: i.held } : {}) },
    };
  };
  const edit = (
    name: string,
    kind: Kind,
    asOf: string,
    request: PlanEditRequest,
    first: PlanEditRequest[] = [],
    held?: HeldDays[],
  ) =>
    run(cases, name, 'editPlan', { kind, asOf, first, request, ...(held ? { held } : {}) }, (i) => {
      const s = scene(i);
      const {
        plan,
        untrimmed: _untrimmed,
        ...rest
      } = editPlan(s.plan, s.progress, i.request, s.opts);
      const ctx = {
        recentRuns: s.opts.runs
          .filter((r) => r.date < s.opts.asOf)
          .map((r) => ({ date: r.date, distanceM: Math.round(r.distanceM) })),
      };
      const accepted = plan ? acceptedFindings(plan, s.progress, s.opts.asOf, ctx, s.plan) : null;
      return { ...rest, accepted, plan: editPlanView(plan) };
    });
  return { D, scene, edit };
}

function planEditFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  type Kind = PlanEditKind;
  const { D, scene, edit } = planEditCases(cases);

  edit('move to a rest day', 'hand', D(7), { kind: 'move', from: D(8), to: D(7) });
  edit('move next to a hard day', 'hand', D(7), { kind: 'move', from: D(8), to: D(9) });
  edit('move the past', 'hand', D(9), { kind: 'move', from: D(8), to: D(9) });
  edit('move race day', 'hand', D(9), { kind: 'move', from: D(27), to: D(25) });
  edit('move into a fuller week', 'hand', D(7), { kind: 'move', from: D(13), to: D(14) });
  edit('move a quality day', 'daniels', D(22), { kind: 'move', from: D(24), to: D(26) });
  edit('move the long run', 'daniels', D(22), { kind: 'move', from: D(27), to: D(25) });
  edit('swap two runs', 'hand', D(7), { kind: 'swap', first: D(8), second: D(9) });
  edit('swap with a rest day', 'hand', D(7), { kind: 'swap', first: D(8), second: D(7) });
  for (const minutes of [5, 25, 40, 55]) {
    edit(`shorten a hard day to ${minutes}`, 'daniels', D(22), {
      kind: 'shorten',
      date: D(22),
      minutes,
    });
    edit(`shorten another hard day to ${minutes}`, 'daniels', D(43), {
      kind: 'shorten',
      date: D(45),
      minutes,
    });
  }
  edit('shorten the long run', 'daniels', D(22), { kind: 'shorten', date: D(27), minutes: 45 });
  /** The words of the day `minutes` shortens in a plan in miles. */
  const inMiles = ({
    date,
    minutes,
    ...i
  }: {
    kind: Kind;
    asOf: string;
    first: PlanEditRequest[];
    date: string;
    minutes: number;
  }) => {
    const s = scene(i);
    const goal = { ...s.plan.goal, preferences: PlanPreferences.parse({ units: 'mi' }) };
    const request: PlanEditRequest = { kind: 'shorten', date, minutes };
    const { plan } = editPlan({ ...s.plan, goal }, s.progress, request, s.opts);
    const day = plan?.weeks.flatMap((w) => w.days).find((d) => d.date === date);
    return day?.sessions.map((x) => [x.title, x.description]);
  };
  // The first day ahead with a step of 1 km or more: in miles, or `1000 m` where a plan in km has `1 km`.
  const long = Array.from({ length: 28 }, (_, k) => D(43 + k))
    .map((date) => ({ kind: 'daniels' as Kind, asOf: D(43), first: [], date, minutes: 45 }))
    .find((i) => inMiles(i)?.some(([, text]) => / mi\b|\d{4} m\b/.test(text ?? '')));
  if (!long) throw new Error('golden setup: no day to shorten has a step of 1 km');
  run(cases, 'shorten a hard day of a plan in miles', 'shortenInMiles', long, inMiles);
  edit('skip a run', 'daniels', D(22), { kind: 'skip', date: D(23) });
  edit('skip a rest day', 'hand', D(7), { kind: 'skip', date: D(7) });
  edit('one day off', 'daniels', D(22), { kind: 'time_off', from: D(24), to: D(24) });
  edit('five days off', 'daniels', D(22), { kind: 'time_off', from: D(30), to: D(34) });
  edit('ten days off', 'daniels', D(22), { kind: 'time_off', from: D(30), to: D(39) });
  edit('five weeks off', 'daniels', D(22), { kind: 'time_off', from: D(24), to: D(58) });
  edit('time off over the race', 'hand', D(9), { kind: 'time_off', from: D(20), to: D(30) });
  edit('four running days', 'daniels', D(22), { kind: 'days', runDaysPerWeek: 4 });
  edit('long run on Saturday, no Mondays', 'daniels', D(22), {
    kind: 'days',
    longRunDay: 6,
    qualityDays: [2, 4],
    unavailableDays: [1],
  });
  edit('more runs than free days', 'daniels', D(22), {
    kind: 'days',
    runDaysPerWeek: 6,
    unavailableDays: [1, 2, 3],
  });
  edit('eight running days', 'daniels', D(22), { kind: 'days', runDaysPerWeek: 8 });
  edit('race a week later', 'daniels', D(22), { kind: 'goal', date: D(90) });
  edit('race three days earlier', 'daniels', D(22), { kind: 'goal', date: D(80) });
  edit('half marathon, no goal time', 'daniels', D(22), { kind: 'goal', distance: 'half' });
  edit('a new goal time', 'daniels', D(22), { kind: 'goal', goalTimeSec: 2460 });
  edit('race in the past', 'daniels', D(22), { kind: 'goal', date: D(3) });
  const race: PlanEditRequest = { kind: 'add_tune_up', date: D(41), distanceM: 5000 };
  edit('tune-up race on the long-run day', 'daniels', D(22), race);
  edit('tune-up race on a rest day', 'daniels', D(22), {
    kind: 'add_tune_up',
    date: D(40),
    distanceM: 10000,
    name: 'Park 10k',
  });
  edit('tune-up race too close to the goal', 'daniels', D(22), {
    kind: 'add_tune_up',
    date: D(81),
    distanceM: 5000,
  });
  edit('tune-up race longer than the goal', 'daniels', D(22), {
    kind: 'add_tune_up',
    date: D(41),
    distanceM: 21097,
  });
  edit('second tune-up race too close', 'daniels', D(22), { ...race, date: D(43) }, [race]);
  edit('remove the tune-up race', 'daniels', D(22), { kind: 'remove_tune_up', date: D(41) }, [
    race,
  ]);
  edit(
    'days off over the tune-up race',
    'daniels',
    D(22),
    {
      kind: 'time_off',
      from: D(40),
      to: D(42),
    },
    [race],
  );
  edit('a rebuild keeps race and days off', 'daniels', D(22), { kind: 'goal', date: D(85) }, [
    race,
    { kind: 'time_off', from: D(51), to: D(55) },
  ]);

  const race4: PlanEditRequest = { kind: 'goal', date: D(111) };
  // The days off reach past the old race day: it and the new dates set no limit.
  edit('race four weeks later after days off near it', 'daniels', D(73), race4, [
    { kind: 'time_off', from: D(76), to: D(80) },
  ]);
  // Another weekday: the runs keep to their weekdays, and the held days stay as they were.
  edit('race ten days later after days off', 'daniels', D(59), { kind: 'goal', date: D(93) }, [
    { kind: 'time_off', from: D(60), to: D(64) },
  ]);

  // The held weeks keep their own runs and count as recovery, so the weeks after them keep their volume.
  edit('long runs on Saturday after days off', 'daniels', D(32), { kind: 'days', longRunDay: 6 }, [
    { kind: 'time_off', from: D(32), to: D(36) },
  ]);

  /** `earlier` is a report given and saved the day before. */
  const pain = (
    name: string,
    report: PainReport,
    first: PlanEditRequest[] = [],
    earlier?: PainReport,
  ) =>
    run(
      cases,
      name,
      'painCheckIn',
      { kind: 'daniels' as Kind, asOf: D(22), first, report, ...(earlier ? { earlier } : {}) },
      (i) => {
        const s = scene(i);
        if (i.earlier) {
          const before = { ...s.opts, asOf: addDays(i.asOf, -1) };
          s.plan = painCheckIn(s.plan, s.progress, i.earlier, before).plan as TrainingPlan;
        }
        const { plan, ...rest } = painCheckIn(s.plan, s.progress, i.report, s.opts);
        return { ...rest, plan: editPlanView(plan) };
      },
    );
  pain('no pain', { area: 'knee', severity: 'none', changesStride: false });
  pain('mild', { area: 'knee', severity: 'mild', changesStride: false });
  pain('mild for weeks', {
    area: 'calf',
    severity: 'mild',
    changesStride: false,
    since: D(2),
  });
  pain('moderate', { area: 'shin', severity: 'moderate', changesStride: false, since: D(20) });
  pain('moderate for a week', {
    area: 'other',
    severity: 'moderate',
    changesStride: false,
    since: D(15),
  });
  pain('severe, a race in the rest', { area: 'foot', severity: 'severe', changesStride: false }, [
    { kind: 'add_tune_up', date: D(26), distanceM: 5000 },
  ]);
  pain('mild but it changes the stride', { area: 'hip', severity: 'mild', changesStride: true });
  pain('red flag', {
    area: 'back',
    severity: 'mild',
    changesStride: false,
    note: 'felt dizzy and then chest pain',
  });
  const severe: PainReport = { area: 'knee', severity: 'severe', changesStride: false };
  for (const severity of ['mild', 'moderate', 'severe', 'none'] as const) {
    pain(`severe yesterday, ${severity} today`, { ...severe, severity }, [], severe);
  }
  pain('mild yesterday, mild today', { ...severe, severity: 'mild' }, [], {
    ...severe,
    severity: 'mild',
  });

  const overlap: PlanHold[] = [
    { from: D(0), to: D(6), kind: 'light', share: 0.8, cause: 'time_off' },
    { from: D(3), to: D(9), kind: 'easy', cause: 'pain' },
    { from: D(5), to: D(5), kind: 'rest', cause: 'pain' },
    { from: D(8), to: D(9), kind: 'easy', share: 0.5, cause: 'pain' },
  ];
  for (const [name, n] of [
    ['time off alone', 1],
    ['easy without a share over a lighter hold: the strictest kind, the smallest share', 3],
    ['a rest has no share', 5],
    ['easy without a share alone', 7],
    ['two of one kind: the smaller share', 8],
    ['no hold', 10],
  ] as const) {
    run(cases, name, 'holdOn', { holds: overlap, date: D(n) }, (i) => holdOn(i.holds, i.date));
  }
  return {
    file: 'plan-edit.json',
    description:
      'Editing a plan by hand (move, swap, shorten, skip, days off, running days, goal, tune-up races) and the pain check-in. Each case builds its plan (hand: RQEQERL x 3 + REEEERX; daniels: the 12-week 10k of disruptions.json), lives it to asOf, saves the `first` edits, then previews the request; `earlier` is a pain report saved the day before.',
    functions: {
      editPlan: 'packages/core/src/coach/plan-edit.ts',
      shortenInMiles:
        'packages/core/src/coach/plan-edit.ts (title and description of the shortened day)',
      painCheckIn: 'packages/core/src/coach/pain.ts',
      holdOn: 'packages/core/src/coach/plan-keep.ts',
    },
    notes: [
      'plan is replanPlanView plus goal, tuneUps and holds; the words of changed days are in changes',
      'edits never add load to a week except a rebuild, which replan guards',
    ],
    cases,
  };
}

/** Moving a tune-up race in one step, and a new race date that is too close. */
/** RVP-043: the weekly-volume tile over runs alone (`MetricInput.runDays`), beside loads that count every sport. */
function metricVolumeRunsFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = '2026-11-08';
  const day = (back: number, tss: number, distanceM: number): DailyLoad => ({
    date: addDays(asOf, -back),
    tss,
    durationSec: 3600,
    distanceM,
    method: 'rtss',
    activityIds: [],
  });
  const base: MetricInput = {
    // Two weeks: an 8 km run every other day, and a 40 km ride on the third day of each week.
    dailyLoads: Array.from({ length: 14 }, (_, k) => k)
      .filter((k) => k % 2 === 0 || k % 7 === 3)
      .map((k) => day(k, 50, (k % 2 === 0 ? 8000 : 0) + (k % 7 === 3 ? 40_000 : 0)))
      .reverse(),
    wellness: [],
    intensity: [],
    experienceLevel: 'intermediate',
    vdotSteps: [],
    vdotNow: null,
    prediction: null,
  };
  const runDays = [12, 10, 8, 6, 4, 2, 0].map((k) => ({
    date: addDays(asOf, -k),
    distanceM: 8000,
  }));
  const volume = (name: string, input: MetricInput) =>
    run(
      cases,
      name,
      'metricDetail',
      { input, asOf, ids: ['weeklyVolume'] as const, range: '4w' },
      (i) => i.ids.map((id) => metricDetail(id, '4w', i.input as MetricInput, i.asOf)),
    );
  volume('every sport, as before', base);
  volume('runs alone', { ...base, runDays });
  volume('rides and no run this week', {
    ...base,
    runDays: runDays.filter((d) => d.date <= '2026-11-01'),
  });
  volume('no run ever', { ...base, runDays: [] });
  return {
    file: 'metric-volume-runs.json',
    description:
      'The weekly-volume metric with and without MetricInput.runDays: with it the distance is the runs alone, as the week review and the plan count it; the load still counts every sport.',
    functions: { metricDetail: 'packages/core/src/metrics/tiles.ts' },
    notes: ['Without runDays the output is the one metric-tiles.json pins.'],
    cases,
  };
}

function planEditRacesFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const { D, scene, edit } = planEditCases(cases);
  const race: PlanEditRequest = {
    kind: 'add_tune_up',
    date: D(41),
    distanceM: 5000,
    name: 'Park 5k',
  };
  const move = (to: number, from = 41): PlanEditRequest => ({
    kind: 'move_tune_up',
    from: D(from),
    to: D(to),
  });
  edit('a week later', 'daniels', D(22), move(48), [race]);
  edit('a week earlier', 'daniels', D(22), move(34), [race]);
  edit('to a rest day of the same week', 'daniels', D(22), move(40), [race]);
  edit('to a hard day', 'daniels', D(22), move(45), [race]);
  edit('in the last three weeks', 'daniels', D(22), move(69, 64), [{ ...race, date: D(64) }]);
  edit('past a second race', 'daniels', D(22), move(64), [race, { ...race, date: D(55) }]);
  edit('too close to a second race', 'daniels', D(22), move(57), [race, { ...race, date: D(55) }]);
  edit('too close to the goal race', 'daniels', D(22), move(81), [race]);
  edit('to a passed day', 'daniels', D(22), move(20), [race]);
  edit('to the same day', 'daniels', D(22), move(41), [race]);
  edit('no race that day', 'daniels', D(22), move(48, 42), [race]);
  edit('to a day off', 'daniels', D(22), move(52), [
    race,
    { kind: 'time_off', from: D(51), to: D(53) },
  ]);
  edit('with days off elsewhere', 'daniels', D(22), move(62), [
    race,
    { kind: 'time_off', from: D(24), to: D(27) },
  ]);
  const ill = [{ from: D(22), to: D(27), stop: false }];
  edit('to a held day', 'daniels', D(22), move(27), [race], ill);
  edit('with held days', 'daniels', D(22), move(48), [race], ill);
  edit('off a held day', 'daniels', D(22), move(48, 26), [{ ...race, date: D(26) }], ill);
  edit(
    'take a race off a held day',
    'daniels',
    D(22),
    { kind: 'remove_tune_up', date: D(26) },
    [{ ...race, date: D(26) }],
    ill,
  );

  edit('goal race too close', 'daniels', D(22), { kind: 'goal', date: D(26) });
  edit('goal race just far enough', 'daniels', D(22), { kind: 'goal', date: D(32) });
  edit('a half marathon too close', 'daniels', D(22), {
    kind: 'goal',
    date: D(33),
    distance: 'half',
  });
  edit('goal race brought forward in race week', 'daniels', D(77), { kind: 'goal', date: D(81) });
  edit('goal race corrected by a day with a new goal time', 'daniels', D(75), {
    kind: 'goal',
    date: D(82),
    goalTimeSec: 2640,
  });
  edit('goal race corrected past a tune-up race', 'daniels', D(74), { kind: 'goal', date: D(80) }, [
    { ...race, date: D(76) },
  ]);
  edit('goal race at the minimum corrected by a day', 'daniels', D(73), {
    kind: 'goal',
    date: D(82),
  });
  edit('goal race just outside the minimum corrected into it', 'daniels', D(71), {
    kind: 'goal',
    date: D(80),
  });
  edit('goal race just outside the minimum, four days earlier', 'daniels', D(71), {
    kind: 'goal',
    date: D(79),
  });
  // Too close to the race for a new taper: what is left keeps the athlete's own days.
  for (const later of [1, 2, 3]) {
    edit(`goal race ${later} days later in race week`, 'daniels', D(77), {
      kind: 'goal',
      date: D(83 + later),
    });
  }
  for (const day of [1, 2, 3, 4]) {
    edit(`day ${day} off from now on in race week`, 'daniels', D(77), {
      kind: 'days',
      unavailableDays: [day],
    });
  }
  for (const runDaysPerWeek of [3, 4]) {
    edit(`${runDaysPerWeek} running days from race week on`, 'daniels', D(77), {
      kind: 'days',
      runDaysPerWeek,
    });
  }
  for (const asOf of [60, 67, 74]) {
    for (const day of [6, 7]) {
      edit(`day ${day} off from now on, as of day ${asOf}`, 'daniels', D(asOf), {
        kind: 'days',
        unavailableDays: [day],
      });
    }
  }
  const oneDay: PlanEditRequest = { kind: 'goal', date: D(82) };
  const threeDays: PlanEditRequest = { kind: 'goal', date: D(80) };
  edit('goal race corrected a second time', 'daniels', D(73), threeDays, [oneDay]);
  edit(
    'goal race corrected by more than the limit in total',
    'daniels',
    D(73),
    { kind: 'goal', date: D(79) },
    [oneDay],
  );
  edit('goal race corrected again at the limit', 'daniels', D(73), { kind: 'goal', date: D(79) }, [
    oneDay,
    threeDays,
  ]);
  const between: [string, PlanEditRequest][] = [
    ['a new name', { kind: 'goal', name: 'City 10k' }],
    ['a new goal time', { kind: 'goal', goalTimeSec: 2700 }],
    ['other running days', { kind: 'days', runDaysPerWeek: 4 }],
    ['the race a day later', { kind: 'goal', date: D(81) }],
  ];
  const fourDays: PlanEditRequest = { kind: 'goal', date: D(79) };
  for (const [words, request] of between) {
    edit(`after a correction: ${words}`, 'daniels', D(74), request, [threeDays]);
    edit(`corrected past the limit after ${words}`, 'daniels', D(74), fourDays, [
      threeDays,
      request,
    ]);
  }
  const later = (n: number): PlanEditRequest => ({ kind: 'goal', date: D(n) });
  edit('a later race is counted from its new day', 'daniels', D(78), later(80), [later(88)]);
  edit('corrected from the later day', 'daniels', D(78), later(85), [later(88)]);
  edit('corrected, then later than the first day', 'daniels', D(78), later(86), [later(81)]);
  edit('corrected again after a later day', 'daniels', D(78), later(82), [later(81), later(86)]);
  const kept: PlanEditRequest[] = [later(88), later(85)];
  run(cases, 're-plan now of a corrected plan', 'replanNow', { asOf: D(78), first: kept }, (i) => {
    const s = scene({ kind: 'daniels', ...i });
    return editPlanView(replan(s.plan, s.progress, s.opts).plan);
  });
  // Replays, on 12 weeks and 40 km a week when not given: null is "re-plan now". Each plan has its race, and none is refused.
  const replay = (
    name: string,
    distance: '10k' | 'half' | 'marathon',
    asOf: string,
    steps: (PlanEditRequest | null)[],
    {
      weeks,
      km = 40,
      held,
      missed,
      longer,
      vdot = 48,
      ...days
    }: {
      weeks?: number;
      km?: number;
      held?: HeldDays[];
      missed?: number;
      longer?: boolean;
      vdot?: number;
      runDaysPerWeek?: number;
      longRunDay?: number;
    } = {},
  ) =>
    run(
      cases,
      name,
      'replay',
      {
        distance,
        km,
        vdot,
        asOf,
        steps,
        ...(weeks ? { weeks } : {}),
        ...(held ? { held } : {}),
        ...(missed ? { missed } : {}),
        ...(longer ? { longer } : {}),
        ...days,
      },
      (i) => {
        const currentVdot = { vdot: i.vdot, source: 'race' as const };
        const start = disruptionLived(disruptionHandPlan(['RQEEERL']), i.km, D_START, 0).runs;
        let plan = buildAthletePlan(
          danielsPlanInputs({
            profile: profile({}),
            runs: start,
            asOf: addDays(D_START, -1),
            currentVdot,
          }),
          {
            goal: {
              distance: i.distance,
              name: i.distance,
              date: D((i.weeks ?? 12) * 7 - 1),
              ...(i.longer
                ? {
                    preferences: PlanPreferences.parse({
                      extraLongRuns: true,
                      runDaysPerWeek: i.runDaysPerWeek,
                      longRunDay: i.longRunDay,
                    }),
                  }
                : {}),
            },
            startDate: D_START,
            weeks: i.weeks ?? 12,
            asOf: D_START,
            planId: 'p',
          },
        ).result.plan;
        const lived = disruptionLived(plan, i.km, i.asOf, i.missed ?? 0);
        const opts = { asOf: i.asOf, profile: profile({}), runs: lived.runs, currentVdot };
        for (const q of i.steps) {
          const next = q
            ? editPlan(plan, lived.progress, q, { ...opts, ...(i.held ? { held: i.held } : {}) })
                .plan
            : replan(plan, lived.progress, opts).plan;
          if (!next) throw new Error(`golden replay refused: ${JSON.stringify(q)}`);
          plan = next;
        }
        return editPlanView(plan);
      },
    );
  replay('a corrected race moved back a day keeps its race', 'half', D(76), [later(80), later(81)]);
  // A race on another weekday draws the weeks already run from another day: they refuse nothing and cost no run ahead.
  const longer = { weeks: 18, km: 75, longer: true };
  for (const [name, asOf, days] of [
    ['a day earlier on the last day of a week', 54, [124]],
    ['six days later on the last day of a week', 54, [131]],
    ['a day earlier just after a longer long run', 44, [124]],
    ['a day earlier, then a day later', 58, [124, 125]],
    ['two days later, then one more', 63, [127, 128]],
    ['a week later just after a longer long run', 44, [132]],
    ['two weeks earlier just after a longer long run', 65, [111]],
  ] as const) {
    const moves = days.map((n) => later(n));
    replay(`longer long runs, the race ${name}`, 'marathon', D(asOf), [...moves, null], longer);
  }
  // A week that is over takes nothing from the runs ahead: each of these had less running ahead before.
  for (const [km, asOf, by] of [
    [75, 32, 3],
    [65, 34, -4],
    [65, 34, 3],
    [65, 36, -4],
  ] as const) {
    const name = `longer long runs at ${km} km, on day ${asOf} the race moved by ${by} days`;
    replay(name, 'marathon', D(asOf), [later(125 + by)], { ...longer, km });
  }
  // No longer run beside one that is no big share of its new week, or that is still ahead in a week that stays.
  const wednesdays = { weeks: 16, km: 105, vdot: 58, runDaysPerWeek: 6, longRunDay: 3 };
  const sundays = { weeks: 18, vdot: 52, longRunDay: 7 };
  for (const [name, asOf, by, runner] of [
    ['a small share of its week, the race a week later', 69, 7, wednesdays],
    ['a small share of its week, the race 3 days earlier', 69, -3, wednesdays],
    [
      'still ahead tomorrow, the race a week later',
      103,
      7,
      { ...sundays, km: 75, runDaysPerWeek: 6 },
    ],
    ['still ahead today, the race 3 days later', 104, 3, { ...sundays, km: 90, runDaysPerWeek: 5 }],
  ] as const) {
    const moved = later(runner.weeks * 7 - 1 + by);
    replay(`longer long runs: one ${name}`, 'marathon', D(asOf), [moved], {
      ...runner,
      longer: true,
    });
  }
  replay('re-plan now of a light corrected plan', 'marathon', D(77), [later(82), null]);
  replay('re-plan now in race week keeps the threshold session as it was', '10k', D(78), [null]);
  replay('a new goal time in race week adds nothing', '10k', D(78), [
    { kind: 'goal', goalTimeSec: 2500 },
  ]);
  replay('more running days in race week add nothing', '10k', D(78), [
    { kind: 'days', runDaysPerWeek: 7 },
  ]);
  replay('a race two days later in race week adds nothing hard', '10k', D(78), [later(85)]);
  replay(
    'a corrected race moved part of the way back',
    'half',
    D(104),
    [{ kind: 'days', runDaysPerWeek: 3 }, later(108), later(109)],
    { weeks: 16, km: 60 },
  );
  const eased = { from: D(68), to: D(74), stop: false };
  replay('a recovering runner keeps a few short easy runs', 'half', D(73), [later(84)], {
    km: 25,
    held: [eased],
  });
  replay('a runner with a fever gets no run back', 'half', D(73), [later(84)], {
    km: 25,
    held: [{ ...eased, stop: true }],
  });
  // A healthy runner whose rebuild on other weekdays would leave far less than the saved plan (#1214).
  replay(
    'a new long run day in race week keeps the easy running',
    'half',
    D(48),
    [{ kind: 'days', longRunDay: 6 }],
    { weeks: 8, km: 25 },
  );
  replay('re-plan now close to the race keeps the easy running', 'marathon', D(45), [null], {
    weeks: 8,
    km: 25,
  });
  replay('a new long run day before a marathon keeps the easy running', 'marathon', D(73), [
    { kind: 'days', longRunDay: 6 },
  ]);
  replay(
    'a new long run day before a marathon with days held gets nothing back',
    'marathon',
    D(73),
    [{ kind: 'days', longRunDay: 6 }],
    { held: [{ from: D(73), to: D(76), stop: true }] },
  );
  for (const missed of [5, 9]) {
    replay(
      `a new long run day before a marathon, back today after ${missed} days off, gets nothing back`,
      'marathon',
      D(73),
      [{ kind: 'days', longRunDay: 6 }],
      { missed },
    );
  }
  edit('rename long before the race', 'daniels', D(22), { kind: 'goal', name: 'City 10k' });
  const kinds: Record<string, [WorkoutSuggestion['type'], number]> = {
    R: ['rest', 0],
    E: ['easy', 45],
    I: ['interval', 60],
    T: ['threshold', 60],
    L: ['long', 100],
    X: ['race', 100],
  };
  const shapes: [string, string[]][] = [
    ['a race in a week that ramps too fast', ['RERERER', 'RTEEREX']],
    ['a tune-up race in a heavy week', ['REREREL', 'RIEEXEL', 'RTEEREX']],
    ['a hard day before the race', ['RETEREL', 'REEERIX']],
    ['a race on Monday after a hard Sunday', ['REERERT', 'XEREREL']],
    ['a long run the day after the race', ['REEEREL', 'REEEEXL']],
    ['a hard day after the race', ['REEEREL', 'REEEXTR']],
    ['two races in a row', ['REEEREL', 'REEERXX']],
    ['a race that is the longest run', ['RERERER', 'RERERRX']],
  ];
  for (const methodology of [undefined, 'daniels'] as const) {
    for (const [name, weeks] of shapes) {
      const plan: TrainingPlan = {
        id: 'repair',
        createdAt: `${D_START}T00:00:00Z`,
        ...(methodology ? { methodology } : {}),
        goal: RaceGoal.parse({ distance: 'half', name: 'half' }),
        startDate: D_START,
        weeks: weeks.map((w, i) => ({
          weekNumber: i + 1,
          phase: 'build',
          focus: '',
          days: [...w].map((c, d) => {
            const [type, min] = kinds[c] as [WorkoutSuggestion['type'], number];
            const date = D(i * 7 + d);
            return { day: d + 1, date, sessions: [{ ...makeSession(type, min, 3.8), date }] };
          }),
        })),
      };
      run(
        cases,
        `repair, ${methodology ?? 'legacy'}: ${name}`,
        'repairPlan',
        { plan, ctx: { seedCtl: 12, seedAtl: 12 } },
        (i) => {
          const r = repairPlan(i.plan, i.ctx);
          return { plan: replanPlanView(r.plan), fixed: r.fixed.map(violationRow) };
        },
      );
    }
  }
  edit('goal race too far to be a correction', 'daniels', D(75), { kind: 'goal', date: D(79) });
  edit(
    'goal race corrected with held days',
    'daniels',
    D(75),
    { kind: 'goal', date: D(82) },
    [],
    [{ from: D(75), to: D(78), stop: false }],
  );
  edit(
    'goal race corrected onto a held day',
    'daniels',
    D(75),
    { kind: 'goal', date: D(80) },
    [],
    [{ from: D(75), to: D(80), stop: false }],
  );
  edit('goal race a day later in race week', 'daniels', D(77), { kind: 'goal', date: D(84) });
  return {
    file: 'plan-edit-races.json',
    description:
      'Moving a tune-up race in one step, a new goal race date that is too close or corrects the old one, and the repairs, which leave every race as it is. The scenes are those of plan-edit.json; `held` are days an illness holds.',
    functions: {
      editPlan: 'packages/core/src/coach/plan-edit.ts',
      repairPlan: 'packages/core/src/coach/guardrail.ts',
      replanNow: 'packages/core/src/coach/replan.ts#replan',
      replay: 'packages/core/src/coach/plan-edit.ts',
    },
    notes: [
      'plan is replanPlanView plus goal, tuneUps and holds; the words of changed days are in changes',
      'a moved race is one revision: the week it leaves is rebuilt, the week it goes to pays for it',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// fuelling.json, race-week.json, recovery.json (Android revamp, lane fuel)
// ---------------------------------------------------------------------------

function fuellingFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const durationMin of [0, 44.9, 45, 74, 75, 105, 150, 150.5, 210, 330]) {
    run(cases, `${durationMin} min`, 'carbRange', { durationMin }, (i) => carbRange(i.durationMin));
  }
  for (const input of [
    { healthFlags: [] as string[], halted: false },
    { healthFlags: ['heart condition'], halted: false },
    { healthFlags: [] as string[], halted: true },
    { healthFlags: ['heart condition'], halted: true },
  ]) {
    run(
      cases,
      `flags ${input.healthFlags.length}, halted ${input.halted}`,
      'fuelVisibility',
      { input },
      (i) => fuelVisibility(i.input),
    );
  }

  const runs = [0, 7, 14, 21, 28, 35, 42, 49].map((d, i) => ({
    key: `run-${i}`,
    date: addDays('2026-07-12', d),
    durationMin: [90, 105, 120, 60, 135, 150, 165, 95][i] as number,
  }));
  const log = (
    date: string,
    durationMin: number,
    takenG: number,
    comfort: FuelPractice['comfort'],
  ): FuelPractice => ({ date, durationMin, takenG, comfort });
  const logSets: [string, FuelPractice[]][] = [
    ['no practice yet', []],
    ['one comfortable run', [log('2026-07-05', 90, 50, 'good')]],
    ['comfortable yesterday: no second step within a week', [log('2026-07-08', 100, 75, 'good')]],
    [
      'mild discomfort holds',
      [log('2026-06-28', 90, 60, 'good'), log('2026-07-05', 90, 75, 'mild')],
    ],
    ['bad steps back', [log('2026-06-28', 120, 100, 'good'), log('2026-07-05', 120, 120, 'bad')]],
    [
      'bad, then comfortable lower',
      [log('2026-07-05', 120, 80, 'good'), log('2026-06-28', 120, 120, 'bad')],
    ],
    ['a gel on a short run proves nothing', [log('2026-07-07', 30, 25, 'good')]],
    ['trouble on a short run counts', [log('2026-07-07', 40, 25, 'bad')]],
    ['only bad runs', [log('2026-06-28', 120, 60, 'bad'), log('2026-07-05', 120, 40, 'bad')]],
    ['more than the clamp', [log('2026-07-05', 120, 260, 'good')]],
    [
      'nothing taken and a later entry are ignored',
      [log('2026-07-05', 120, 0, 'good'), log('2026-07-30', 120, 120, 'bad')],
    ],
  ];
  for (const [name, logs] of logSets) {
    run(
      cases,
      `${name}, goal 60 g/h`,
      'gutTrainingPlan',
      { p: { runs, goalGPerHour: 60, logs, asOf: '2026-07-09', raceDate: '2026-09-04' } },
      (i) => gutTrainingPlan(i.p),
    );
    run(cases, name, 'toleratedGPerHour', { logs, asOf: '2026-07-09' }, (i) =>
      toleratedGPerHour(i.logs, i.asOf),
    );
    run(cases, name, 'practiceLimitGPerHour', { logs, asOf: '2026-07-09' }, (i) =>
      practiceLimitGPerHour(i.logs, i.asOf),
    );
  }
  run(
    cases,
    'goal above the clamp, no race date',
    'gutTrainingPlan',
    { p: { runs, goalGPerHour: 120, logs: [], asOf: '2026-07-20' } },
    (i) => gutTrainingPlan(i.p),
  );
  run(
    cases,
    'goal below the starting rate',
    'gutTrainingPlan',
    { p: { runs, goalGPerHour: 20, logs: [], asOf: '2026-07-09' } },
    (i) => gutTrainingPlan(i.p),
  );

  const races: Parameters<typeof raceFuel>[0][] = [
    { raceDurationMin: 40 },
    { raceDurationMin: 105 },
    { raceDurationMin: 105, chosenGPerHour: 90, toleratedGPerHour: 70 },
    { raceDurationMin: 225 },
    { raceDurationMin: 225, toleratedGPerHour: 45 },
    { raceDurationMin: 225, chosenGPerHour: 80, toleratedGPerHour: 85 },
    { raceDurationMin: 270, chosenGPerHour: 40, toleratedGPerHour: 60 },
    { raceDurationMin: 225, chosenGPerHour: 140, toleratedGPerHour: 90 },
    { raceDurationMin: 225, toleratedGPerHour: 0 },
    // Only bad runs: the starting rate already upset the stomach.
    { raceDurationMin: 225, practiceLimitGPerHour: 20 },
    { raceDurationMin: 225, practiceLimitGPerHour: 0 },
    { raceDurationMin: 225, chosenGPerHour: 10, practiceLimitGPerHour: 20 },
    { raceDurationMin: 225, toleratedGPerHour: 50, practiceLimitGPerHour: 40 },
  ];
  races.forEach((p, n) => {
    run(cases, `race ${n + 1}`, 'raceFuel', { p }, (i) => raceFuel(i.p));
  });

  const gel: FuelProduct = { id: 'gel', name: 'Gel', carbsG: 25 };
  const drink: FuelProduct = { id: 'drink', name: 'Drink, 250 ml', carbsG: 18.5 };
  const chew: FuelProduct = { id: 'chew', name: 'Chew', carbsG: 4 };
  const bar: FuelProduct = { id: 'bar', name: 'Bar', carbsG: 60 };
  const schedules: [string, Parameters<typeof fuelSchedule>[0]][] = [
    ['gels over a long run', { durationMin: 150, gPerHour: 40, products: [gel] }],
    [
      'marathon on gels and a drink',
      { durationMin: 225, gPerHour: 60, products: [gel, drink], distanceM: 42_195 },
    ],
    ['small chews are taken together', { durationMin: 90, gPerHour: 60, products: [chew, gel] }],
    ['one serving is too large', { durationMin: 80, gPerHour: 30, products: [bar] }],
    [
      'a large serving falls to the smaller one',
      { durationMin: 80, gPerHour: 30, products: [bar, gel] },
    ],
    ['no products', { durationMin: 150, gPerHour: 60, products: [] }],
    [
      'unusable products are skipped',
      {
        durationMin: 150,
        gPerHour: 60,
        products: [{ id: 'x', name: ' ', carbsG: 20 }, { id: 'y', name: 'Zero', carbsG: 0 }, gel],
      },
    ],
    ['rate above the clamp', { durationMin: 240, gPerHour: 130, products: [gel] }],
    ['nothing to take', { durationMin: 0, gPerHour: 60, products: [gel] }],
  ];
  for (const [name, p] of schedules) {
    run(cases, name, 'fuelSchedule', { p }, (i) => fuelSchedule(i.p));
  }

  const sweat: [string, Parameters<typeof sweatLoss>[0]][] = [
    ['lost weight', { beforeKg: 70, afterKg: 69.2, drunkMl: 400, durationMin: 90 }],
    ['gained weight', { beforeKg: 70, afterKg: 70.4, drunkMl: 1200, durationMin: 120 }],
    ['gained more than was drunk', { beforeKg: 70, afterKg: 70.4, drunkMl: 100, durationMin: 60 }],
  ];
  for (const [name, t] of sweat) run(cases, name, 'sweatLoss', { t }, (i) => sweatLoss(i.t));
  for (const measuredMlPerHour of [[], [800], [900, 640, 1100]]) {
    run(cases, `${measuredMlPerHour.length} tests`, 'hydrationGuide', { measuredMlPerHour }, (i) =>
      hydrationGuide(i.measuredMlPerHour),
    );
  }
  const plan = raceWeekPlan();
  for (const asOf of ['2026-07-06', '2026-07-13']) {
    run(cases, `practice runs from ${asOf}`, 'planFuelRuns', { plan, asOf }, (i) =>
      planFuelRuns(i.plan, i.asOf),
    );
  }
  run(cases, 'from the race session', 'planRaceMinutes', { plan }, (i) => planRaceMinutes(i.plan));
  const timed = { ...plan, goal: { ...plan.goal, goalTimeSec: 12_600 } };
  run(cases, 'from the goal time', 'planRaceMinutes', { plan: timed }, (i) =>
    planRaceMinutes(i.plan),
  );
  run(cases, 'no race', 'planRaceMinutes', { plan: { ...plan, weeks: [] } }, (i) =>
    planRaceMinutes(i.plan),
  );
  const src = 'packages/core/src/science/fuelling.ts';
  return {
    file: 'fuelling.json',
    description:
      'Carbohydrate ranges, gut training, race-day rate, intake schedules and sweat loss (Android revamp). Evidence: docs/evidence/fuelling.md.',
    functions: {
      carbRange: src,
      fuelVisibility: src,
      gutTrainingPlan: src,
      toleratedGPerHour: src,
      practiceLimitGPerHour: src,
      raceFuel: src,
      fuelSchedule: src,
      sweatLoss: src,
      hydrationGuide: src,
      planFuelRuns: 'packages/core/src/coach/fuel-plan.ts',
      planRaceMinutes: 'packages/core/src/coach/fuel-plan.ts',
    },
    notes: [
      'Every floor adds 1e-9 first, so 87.5 g at 50 g/h for 105 min is not lost to a last bit.',
    ],
    cases,
  };
}

/** A race plan with a 2-week taper, trimmed to what race week and recovery read. */
function raceWeekPlan(): TrainingPlan {
  const session = (type: WorkoutType, title: string, km: number, min: number) => ({
    type,
    title,
    description: title,
    rationale: 'fixture',
    targetDistanceM: km * 1000,
    targetDurationSec: min * 60,
  });
  const rest = { type: 'rest' as const, title: 'Rest', description: 'Rest', rationale: 'fixture' };
  const easy = (km: number) => session('easy', 'Easy run', km, km * 6);
  const week = (n: number, last: ReturnType<typeof session>): PlanWeek => ({
    weekNumber: n,
    phase: 'taper',
    focus: 'Taper',
    days: [
      { day: 1, sessions: [rest] },
      { day: 2, sessions: [easy(8)] },
      { day: 3, sessions: [session('threshold', 'Cruise intervals', 9.4, 50)] },
      { day: 4, sessions: [rest] },
      { day: 5, sessions: [easy(6)] },
      { day: 6, sessions: [easy(3)] },
      { day: 7, sessions: [last] },
    ],
  });
  return {
    id: 'plan-race-week',
    createdAt: '2026-07-01T00:00:00Z',
    goal: { distance: 'marathon', date: '2026-07-19' },
    startDate: '2026-07-06',
    weeks: [
      week(1, session('long', 'Long run', 18, 108)),
      week(2, session('race', 'Marathon', 42.195, 225)),
    ],
  };
}

function raceWeekFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  run(cases, 'the default checklist', 'RACE_CHECKLIST', {}, () => RACE_CHECKLIST);
  const plan = raceWeekPlan();
  const edits = [
    { itemId: 'race_details', hidden: false, doneAt: '2026-07-12T09:00:00Z' },
    { itemId: 'travel', hidden: true },
    { itemId: 'bib', hidden: false, text: ' Bib from the expo hall ', daysBefore: 2 },
    { itemId: 'own-1', hidden: false, text: 'Ask Sam for a lift', daysBefore: 3 },
    { itemId: 'own-2', hidden: false, text: '  ' },
    { itemId: 'own-3', hidden: false, text: 'Far too early', daysBefore: 40 },
    {
      itemId: 'own-1',
      hidden: false,
      text: 'Ask Sam for a lift',
      daysBefore: 3,
      doneAt: '2026-07-15',
    },
  ];
  for (const asOf of ['2026-07-05', '2026-07-12', '2026-07-16', '2026-07-19', '2026-07-20']) {
    run(
      cases,
      `with a plan and edits, on ${asOf}`,
      'raceWeekView',
      { p: { raceDate: '2026-07-19', asOf, plan, edits } },
      (i) => raceWeekView(i.p),
    );
  }
  run(
    cases,
    'no plan, no edits, ISO race date',
    'raceWeekView',
    { p: { raceDate: '2026-07-19T07:00:00Z', asOf: '2026-07-15', edits: [] } },
    (i) => raceWeekView(i.p),
  );
  return {
    file: 'race-week.json',
    description:
      'Race week and race day: the taper sessions of the last seven days and the dated, editable checklist (Android revamp).',
    functions: {
      RACE_CHECKLIST: 'packages/core/src/coach/race-week.ts',
      raceWeekView: 'packages/core/src/coach/race-week.ts',
    },
    cases,
  };
}

/** Short long runs under the name they are shown by (#1223): the copy to show, and what is written from it. */
function planShownFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const legacy = buildPlanSkeleton({
    goal: RaceGoal.parse({ distance: 'half' }),
    startDate: '2026-07-27',
    weeks: 2,
    planId: 'legacy',
    createdAt: '2026-07-20T00:00:00Z',
    profile: AthleteProfile.parse({}),
    seed: { weeklyMinutes: 240, longestRunMin: 25, vdot: 48.3, runCount: 12 },
  });
  const withSteps: TrainingPlan = {
    ...SHORT_LONG_PLAN,
    weeks: SHORT_LONG_PLAN.weeks.map((w) => ({
      ...w,
      days: w.days.map((d) => ({
        ...d,
        sessions: d.sessions.map((s) =>
          s.type === 'long'
            ? {
                ...s,
                steps: [{ kind: 'steady' as const, intensity: 'E' as const, durationSec: 1200 }],
              }
            : s,
        ),
      })),
    })),
  };
  const longer: TrainingPlan = {
    ...SHORT_LONG_PLAN,
    weeks: SHORT_LONG_PLAN.weeks.map((w) => ({ ...w, extraLongRun: true })),
  };
  const why = (rationale: string): TrainingPlan => ({
    ...SHORT_LONG_PLAN,
    weeks: SHORT_LONG_PLAN.weeks.map((w) => ({
      ...w,
      days: w.days.map((d) => ({
        ...d,
        sessions: d.sessions.map((s) => (s.type === 'long' ? { ...s, rationale } : s)),
      })),
    })),
  });
  const builds =
    "The long run builds aerobic endurance, held to Daniels' share of the week (DRF4 ch. 4).";
  const done = (status: PlanSessionStatus) => reviewProgress({ '2026-07-05': status });
  const plans: [string, TrainingPlan, PlanProgress | null][] = [
    ['no short long run', REVIEW_PLAN, null],
    ['a long run cut under the easy runs', SHORT_LONG_PLAN, null],
    ['the same, done', SHORT_LONG_PLAN, done('completed')],
    ['the same, partly done', SHORT_LONG_PLAN, done('partial')],
    ['the same, missed', SHORT_LONG_PLAN, done('missed')],
    [
      'the progress of another plan',
      SHORT_LONG_PLAN,
      { ...done('completed'), planId: 'another-plan' },
    ],
    ['with faster parts or steps', withSteps, null],
    ['a week with a longer long run', longer, null],
    ['no reason of its own', why(''), null],
    ['a cut of its own', why("Shortened: the long run's share of a lighter week."), null],
    [
      'what a long run is for, then two caps',
      why(
        `${builds} Capped at 6.8 km to stay within 30% of the week (Daniels' long-run cap). Capped at 6.5 km.`,
      ),
      null,
    ],
    [
      'a race week',
      why('Race week (DRF4 ch. 15): two-thirds of your normal long run keeps endurance.'),
      null,
    ],
    ['a check-in', why('Planned: Long run. Easy running only for now.'), null],
    ['a plan from before Daniels, seeded with short long runs', legacy, null],
  ];
  for (const [name, plan, progress] of plans) {
    run(cases, name, 'planAsShown', { plan, progress }, (i) => planAsShown(i.plan, i.progress));
  }
  for (const progress of [null, done('completed')]) {
    const name = progress ? 'done' : 'ahead';
    run(cases, `calendar, ${name}`, 'planToIcs', { plan: SHORT_LONG_PLAN, progress }, (i) =>
      planToIcs(i.plan, { progress: i.progress }),
    );
    const p = {
      raceDate: '2026-07-12',
      asOf: '2026-07-05',
      plan: SHORT_LONG_PLAN,
      progress,
      edits: [],
    };
    run(cases, `race week, ${name}`, 'raceWeekView', { p }, (i) => raceWeekView(i.p));
  }
  return {
    file: 'plan-shown.json',
    description:
      'A long run that ended up shorter than the easy runs of its week, under the name it is shown by (#1223). The stored plan stays as it is.',
    functions: {
      planAsShown: 'packages/core/src/coach/plan-shown.ts',
      planToIcs: 'packages/core/src/coach/ics.ts',
      raceWeekView: 'packages/core/src/coach/race-week.ts',
    },
    cases,
  };
}

function recoveryFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  for (const raceDistanceM of [0, 5000, 10_000, 21_097, 30_000, 42_195, 100_000]) {
    run(cases, `${raceDistanceM} m`, 'recoveryBlockDays', { raceDistanceM }, (i) =>
      recoveryBlockDays(i.raceDistanceM),
    );
  }
  const signalSets: [string, string, RecoverySignal[]][] = [
    ['before the race', '2026-07-19', []],
    ['day one', '2026-07-20', []],
    [
      'low readiness and pain extend it',
      '2026-07-30',
      [
        { date: '2026-07-18', pain: true },
        { date: '2026-07-24', lowReadiness: true },
        { date: '2026-07-27', pain: true },
        { date: '2026-07-27', illness: 'none' },
        { date: '2026-08-02', pain: true },
      ],
    ],
    [
      'illness, and pain on three days',
      '2026-08-05',
      [
        { date: '2026-07-25', illness: 'above_neck' },
        { date: '2026-07-26', illness: 'systemic' },
        { date: '2026-08-03', pain: true },
        { date: '2026-08-04', pain: true },
        { date: '2026-08-05', pain: true },
      ],
    ],
    ['a stop symptom halts it', '2026-07-28', [{ date: '2026-07-27', illness: 'cardiac' }]],
    ['over', '2026-09-20', []],
    ['over, but in pain today', '2026-09-20', [{ date: '2026-09-20', pain: true }]],
  ];
  for (const raceDistanceM of [10_000, 42_195]) {
    for (const [name, asOf, signals] of signalSets) {
      const p = { raceDate: '2026-07-19', raceDistanceM, asOf, usualWeeklyMin: 280, signals };
      run(cases, `${raceDistanceM} m, ${name}`, 'recoveryBlock', { p }, (i) => recoveryBlock(i.p));
    }
  }
  for (const usualWeeklyMin of [undefined, 40, 900]) {
    const p = {
      raceDate: '2026-07-19',
      raceDistanceM: 21_097,
      asOf: '2026-07-20',
      signals: [] as RecoverySignal[],
      ...(usualWeeklyMin === undefined ? {} : { usualWeeklyMin }),
    };
    run(cases, `half, usual week ${usualWeeklyMin ?? 'unknown'}`, 'recoveryBlock', { p }, (i) =>
      recoveryBlock(i.p),
    );
  }
  const block = recoveryBlock({
    raceDate: '2026-07-19',
    raceDistanceM: 10_000,
    asOf: '2026-07-20',
    usualWeeklyMin: 280,
    signals: [],
  });
  run(cases, 'a built block', 'validateRecoveryBlock', { block, usualWeeklyMin: 280 }, (i) =>
    validateRecoveryBlock(i.block, i.usualWeeklyMin),
  );
  const broken = structuredClone(block);
  for (const d of broken.days) d.maxMinutes = 90;
  broken.days.splice(9, 1);
  (broken.days[3] as { held: boolean }).held = true;
  run(
    cases,
    'a broken block',
    'validateRecoveryBlock',
    { block: broken, usualWeeklyMin: 280 },
    (i) => validateRecoveryBlock(i.block, i.usualWeeklyMin),
  );
  const next = { ...raceWeekPlan(), startDate: '2026-07-27' };
  run(cases, 'a next plan that starts too soon', 'recoveryConflicts', { block, plan: next }, (i) =>
    recoveryConflicts(i.block, i.plan),
  );
  const training = Array.from({ length: 30 }, (_, i) => ({
    date: addDays('2026-07-18', -2 * i),
    minutes: 30 + (i % 4) * 15,
  }));
  for (const runs of [training, training.slice(0, 5)]) {
    const p = { runs, raceDate: '2026-07-19' };
    run(cases, `${runs.length} runs`, 'usualWeeklyMinutes', { p }, (i) => usualWeeklyMinutes(i.p));
  }
  const src = 'packages/core/src/coach/recovery.ts';
  return {
    file: 'recovery.json',
    description:
      'The gentle block after a goal race: rest and easy running only, longer after low readiness, pain or illness (Android revamp). A convention, weakly evidenced: docs/evidence/fuelling.md.',
    functions: {
      recoveryBlockDays: src,
      usualWeeklyMinutes: src,
      recoveryBlock: src,
      validateRecoveryBlock: src,
      recoveryConflicts: src,
    },
    cases,
  };
}

// ---------------------------------------------------------------------------
// Execution lane (RVP): execution scoring, durability, run splits, week review
// ---------------------------------------------------------------------------

function executionFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const WARM = { sec: 900, pace: 340 };
  const COOL = { sec: 600, pace: 345 };
  const GOOD = [240, 239, 241, 238, 240];
  const o = { dt: 5 };
  const tempo = plannedSession([
    { kind: 'warmup', intensity: 'E', distanceM: 2000, paceRange: EASY },
    { kind: 'work', intensity: 'T', distanceM: 5000, paceRange: TEMPO },
    { kind: 'cooldown', intensity: 'E', distanceM: 2000, paceRange: EASY },
  ]);
  const tempoRun = [
    { sec: 680, pace: 340 },
    { sec: 1290, pace: 258 },
    { sec: 680, pace: 340 },
  ];
  const strides = plannedSession(
    [
      { kind: 'steady', intensity: 'E', durationSec: 1800, paceRange: EASY },
      {
        repeat: 4,
        steps: [
          {
            kind: 'work',
            intensity: 'R',
            durationSec: 20,
            paceRange: { fastSecPerKm: 215, slowSecPerKm: 222 },
          },
          { kind: 'recovery', intensity: 'jog', durationSec: 60 },
        ],
      },
    ],
    { type: 'easy' },
  );
  const raceDay = plannedSession(undefined, {
    type: 'race',
    targetDistanceM: 10_000,
    targetPaceSecPerKm: 255,
  });
  const uphill = (grade: number) =>
    reps([268, 270, 269, 271, 268]).map((s) => ({ ...s, grade: s.pace < 300 ? grade : -0.03 }));
  const warmDay = { tempC: 28, dewPointC: 18 };
  const standingDay = { tempC: 40, dewPointC: 30 };
  const slowReps = runOf([WARM, ...reps([252, 252, 253, 251, 252]), COOL], { ...o, seed: 9 });
  const lap = (startOffsetSec: number, durationSec: number, distanceM: number) => ({
    startOffsetSec,
    durationSec,
    distanceM,
    averageHr: 150,
  });
  const rows: Array<[string, WorkoutSuggestion, Activity, ExecutionOptions?]> = [
    ['intervals as planned', INTERVALS, runOf([WARM, ...reps(GOOD), COOL], o)],
    [
      'intervals, noisy GPS',
      INTERVALS,
      runOf([WARM, ...reps(GOOD), COOL], { ...o, noise: 0.2, seed: 2 }),
    ],
    [
      'intervals, some fast and some slow',
      INTERVALS,
      runOf([WARM, ...reps([220, 225, 240, 255, 262]), COOL], { ...o, seed: 3 }),
    ],
    ['no warm-up', INTERVALS, runOf([...reps(GOOD), COOL], { ...o, seed: 4 })],
    [
      'a long warm-up',
      INTERVALS,
      runOf([{ sec: 2700, pace: 340 }, ...reps(GOOD), COOL], { ...o, seed: 5 }),
    ],
    ['stopped after 3 reps', INTERVALS, runOf([WARM, ...reps([240, 240, 240])], { ...o, seed: 6 })],
    ['an easy run instead', INTERVALS, runOf([{ sec: 3000, pace: 340 }], { ...o, seed: 7 })],
    [
      'standing recoveries and a stop in the warm-up',
      INTERVALS,
      runOf(
        [{ sec: 400, pace: 340 }, { sec: 240, pace: 0 }, { sec: 500, pace: 340 }, ...reps(GOOD, 0)],
        { ...o, seed: 8 },
      ),
    ],
    [
      'uphill reps (grade-adjusted)',
      INTERVALS,
      runOf([WARM, ...uphill(0.02), COOL], { ...o, seed: 10 }),
    ],
    ['slow reps on a cool day', INTERVALS, slowReps],
    ['the same reps on a warm day', INTERVALS, slowReps, { conditions: warmDay }],
    ['the same reps when it is too hot', INTERVALS, slowReps, { conditions: standingDay }],
    [
      'treadmill: time only',
      INTERVALS,
      runOf([WARM, ...reps(GOOD), COOL], {
        ...o,
        seed: 11,
        over: { trainer: true, sportType: 'treadmill_run' },
      }),
    ],
    ['tempo by distance', tempo, runOf(tempoRun, { ...o, seed: 12 })],
    [
      'tempo cut short',
      tempo,
      runOf(
        [
          { sec: 680, pace: 340 },
          { sec: 800, pace: 258 },
          { sec: 680, pace: 340 },
        ],
        { ...o, seed: 13 },
      ),
    ],
    [
      'tempo with one lap per step',
      tempo,
      runOf(tempoRun, { ...o, seed: 14 }),
      { laps: [lap(0, 680, 2000), lap(680, 1290, 5000), lap(1970, 680, 2000)] },
    ],
    [
      'one lap per step, no streams',
      tempo,
      { ...runOf(tempoRun, { ...o, seed: 14 }), streams: undefined },
      { laps: [lap(0, 680, 2000), lap(680, 1290, 5000), lap(1970, 680, 2000)] },
    ],
    [
      'totals only',
      tempo,
      { ...runOf(tempoRun, { ...o, seed: 14 }), streams: undefined },
      { laps: [lap(0, 1500, 4600), lap(1500, 1150, 4400)] },
    ],
    [
      'easy run with strides',
      strides,
      runOf(
        [
          { sec: 1800, pace: 340 },
          ...[0, 1, 2, 3].flatMap(() => [
            { sec: 20, pace: 220 },
            { sec: 60, pace: 420 },
          ]),
        ],
        { ...o, seed: 15 },
      ),
    ],
    [
      'easy run with one planned pace and a VDOT: the whole easy range counts',
      plannedSession(undefined, {
        type: 'easy',
        label: 'E',
        targetDistanceM: 7270,
        targetDurationSec: 2640,
        targetPaceSecPerKm: 363,
        vdot: 45,
      }),
      runOf([{ sec: 2700, pace: 335 }], { dt: 20, seed: 21 }),
    ],
    [
      'long run with one planned pace and no VDOT, run too fast',
      plannedSession(undefined, {
        type: 'long',
        label: 'E',
        targetDurationSec: 4000,
        targetPaceSecPerKm: 417,
      }),
      runOf([{ sec: 4100, pace: 345 }], { dt: 20, seed: 22 }),
    ],
    [
      'no faster part on target',
      INTERVALS,
      runOf([WARM, ...reps([222, 225, 256, 220, 258]), COOL], { ...o, seed: 23 }),
    ],
    ['long run, easy', LONG, runOf([{ sec: 7200, pace: 340 }], { dt: 20, seed: 16 })],
    ['long run, a little fast', LONG, runOf([{ sec: 7200, pace: 300 }], { dt: 20, seed: 17 })],
    ['long run, much longer', LONG, runOf([{ sec: 9600, pace: 340 }], { dt: 20, seed: 18 })],
    ['long run, cut short', LONG, runOf([{ sec: 4000, pace: 340 }], { dt: 20, seed: 19 })],
    ['a race without steps', raceDay, runOf([{ sec: 2540, pace: 254 }], { dt: 10, seed: 20 })],
    [
      'GPS lost during the second rep: no samples',
      INTERVALS,
      lostSamples(runOf([WARM, ...reps(GOOD), COOL], { ...o, seed: 24 }), 1200, 1380),
    ],
    [
      'GPS lost during the second rep: the distance stands still',
      INTERVALS,
      frozenGps(runOf([WARM, ...reps(GOOD), COOL], { ...o, seed: 24 }), 1200, 1380),
    ],
    [
      'GPS lost for most of the reps',
      INTERVALS,
      lostSamples(runOf([WARM, ...reps(GOOD), COOL], { ...o, seed: 24 }), 900, 2000),
    ],
    [
      'one long lap, with streams',
      tempo,
      runOf(tempoRun, { ...o, seed: 14 }),
      { laps: [lap(0, 2650, 9000)] },
    ],
    [
      'one long lap, no streams, shorter than planned',
      tempo,
      { ...runOf(tempoRun.slice(0, 2), { ...o, seed: 14 }), streams: undefined },
      { laps: [lap(0, 1970, 7000)] },
    ],
    [
      'long run, a little fast, while a check-in rests today',
      LONG,
      runOf([{ sec: 7200, pace: 300 }], { dt: 20, seed: 17 }),
      { resting: true },
    ],
    [
      'long run, much longer, while a check-in rests today',
      LONG,
      runOf([{ sec: 9600, pace: 340 }], { dt: 20, seed: 18 }),
      { resting: true },
    ],
    ['rest day', plannedSession(undefined, { type: 'rest' }), runOf([WARM], { dt: 20 })],
    ['a ride', INTERVALS, runOf([WARM], { dt: 20, over: { sportType: 'other' } })],
  ];
  for (const [name, session, activity, options] of rows) {
    run(cases, name, 'executionReport', { session, activity, options: options ?? {} }, (i) =>
      executionReport(i.session, i.activity, i.options),
    );
  }
  return {
    file: 'execution.json',
    description:
      'Execution scoring (RVP): a run lined up with the steps of its planned session. Describes only; never feeds matching, load or VDOT.',
    functions: { executionReport: 'packages/core/src/coach/execution.ts' },
    notes: [
      'Output null: nothing to compare (not a run, a rest day, a session without any target).',
      'Paces are whole s/km, distances and times whole metres and seconds, heart rate 1 decimal.',
    ],
    cases,
  };
}

/** How long an illness check-in holds, whichever plan is saved (#1134, #1135). */
function checkInHoldFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const day = '2026-12-24';
  const symptoms = ['cardiac', 'systemic', 'above_neck'] as const;
  for (const symptom of symptoms) {
    for (const sick of [0, 1, 4]) {
      const answer = { symptom, answeredOn: day, since: addDays(day, -sick) };
      for (const offset of [-1, 0, 1, 2, 3, 4, 5, 6, 400]) {
        for (const cleared of [false, true]) {
          run(
            cases,
            `${symptom}, ${sick} days in, day ${offset}${cleared ? ', cleared' : ''}`,
            'checkInHold',
            { answer, today: addDays(day, offset), cleared },
            (i) => checkInHold(i.answer, i.today, i.cleared),
          );
        }
      }
    }
  }
  run(cases, 'no answer', 'checkInHold', { answer: null, today: day, cleared: false }, (i) =>
    checkInHold(i.answer, i.today, i.cleared),
  );
  const previous = [
    null,
    ...symptoms.map((symptom) => ({ symptom, answeredOn: day, since: addDays(day, -1) })),
  ];
  for (const p of previous) {
    for (const symptom of [...symptoms, 'none'] as const) {
      for (const offset of [-2, 0, 3, 4]) {
        run(
          cases,
          `${symptom} after ${p?.symptom ?? 'nothing'}, day ${offset}`,
          'recordCheckIn',
          { previous: p, symptom, today: addDays(day, offset) },
          (i) => recordCheckIn(i.previous, i.symptom, i.today),
        );
      }
    }
  }
  // The last rest day, the first and the last easy day of a fever, the day after, and the other answers.
  const next = (type: WorkoutSuggestion['type'], minutes: number): WorkoutSuggestion => ({
    type,
    title: `Suggested ${type}`,
    description: 'From the training data.',
    rationale: 'Form is fine.',
    targetDurationSec: minutes * 60,
    targetDistanceM: minutes * 200,
    targetPaceSecPerKm: 300,
    targetTss: minutes,
  });
  const suggestions = [
    next('threshold', 60),
    next('interval', 50),
    next('long', 110),
    next('easy', 40),
    next('easy', 70),
    next('recovery', 30),
    next('race', 45),
    next('rest', 0),
  ];
  for (const symptom of symptoms) {
    for (const offset of symptom === 'systemic' ? [1, 2, 3, 4] : [0, 1]) {
      const hold = checkInHold({ symptom, answeredOn: day, since: day }, addDays(day, offset));
      for (const s of suggestions) {
        run(
          cases,
          `${symptom}, day ${offset}, ${s.type} ${(s.targetDurationSec ?? 0) / 60} min`,
          'suggestionInHold',
          { next: s, hold },
          (i) => suggestionInHold(i.next, i.hold),
        );
      }
    }
  }
  // A week by itself, with hard days and a race, under each hold: what a surface shows without today's adapted plan.
  const monday = '2026-12-21';
  const dated = (s: WorkoutSuggestion, i: number) => ({ ...s, date: addDays(monday, i) });
  const kinds = [1, 4, 3, 0, 2, 7, 6].map((k) => suggestions[k]);
  const plan: TrainingPlan = {
    id: 'held-week',
    goal: { distance: '10k', date: addDays(monday, 6) },
    startDate: monday,
    createdAt: `${monday}T00:00:00Z`,
    weeks: [
      {
        weekNumber: 1,
        phase: 'peak',
        focus: 'Race week',
        targetTss: 400,
        targetDistanceKm: 70,
        days: kinds.map((s, i) => ({
          day: i + 1,
          date: addDays(monday, i),
          sessions: [dated(s, i)],
        })),
      },
    ],
  };
  const held = (
    symptom: (typeof symptoms)[number],
    answered: number,
    later = 0,
    ran: string[] = [],
  ) => {
    const answeredOn = addDays(monday, answered);
    const today = addDays(answeredOn, later);
    const hold = checkInHold({ symptom, answeredOn, since: answeredOn }, today);
    run(
      cases,
      `${symptom} on day ${answered + 1}, seen ${later} days on${ran.length ? ', already run' : ''}`,
      'planInHold',
      { plan, hold, today, ran },
      (i) => planInHold(i.plan, i.hold, i.today, i.ran),
    );
  };
  for (const symptom of symptoms) for (const answered of [0, 6]) held(symptom, answered);
  // The race on a fever's last easy day, its first one and a rest day; the clock set back; a day already run; no hold.
  for (const answered of [3, 4, 5]) held('systemic', answered);
  held('systemic', 1, 2);
  held('systemic', 1, -1);
  held('systemic', 0, 0, [`${monday}.0`]);
  held('systemic', 0, 4);
  // A pain check-in saved in the plan: the illness's longest run times the stage's share, on that stage's days only.
  const stage = (from: number, to: number, share?: number): PlanHold => ({
    from: addDays(monday, from),
    to: addDays(monday, to),
    kind: 'easy',
    ...(share !== undefined ? { share } : {}),
    cause: 'pain',
  });
  const holds: Record<string, PlanHold[]> = {
    'a pain stage of 75%': [stage(0, 6, 0.75)],
    'two pain stages': [stage(0, 2, 0.5), stage(3, 5, 0.75)],
    'a pain stage without a share': [stage(0, 6)],
    'time off, which is no pain': [{ ...stage(0, 6, 0.5), cause: 'time_off' }],
  };
  for (const [name, planned] of Object.entries(holds)) {
    for (const symptom of symptoms) {
      for (const answered of [0, 1]) {
        const answeredOn = addDays(monday, answered);
        const hold = checkInHold({ symptom, answeredOn, since: answeredOn }, answeredOn);
        run(
          cases,
          `${symptom} on day ${answered + 1} with ${name}`,
          'planInHold',
          { plan: { ...plan, holds: planned }, hold, today: answeredOn, ran: [] },
          (i) => planInHold(i.plan, i.hold, i.today, i.ran),
        );
      }
    }
  }
  const src = 'packages/core/src/coach/check-in-hold.ts';
  return {
    file: 'check-in-hold.json',
    description:
      'How long an illness check-in holds: a cardiac stop until a clinician clears the runner, a fever for its rest and easy days, a head cold for the day.',
    functions: { checkInHold: src, planInHold: src, recordCheckIn: src, suggestionInHold: src },
    cases,
  };
}

/** shoes.json (RVP-082): shoes kept by hand, without Strava. */
function shoesFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const day = (n: number) => 1_793_400_000 + n * 86_400;
  const shoe = (id: string, name: string, more: Partial<Shoe> = {}): Shoe =>
    Shoe.parse({ id, name, ...more });
  const rand = mulberry32(82);
  const sports = ['run', 'run', 'run', 'trail_run', 'treadmill_run', 'walk', 'hike', 'other'];
  const runs: ShoeRun[] = Array.from({ length: 48 }, (_, i) => ({
    id: `r${i}`,
    startSec: day(i * 2) + Math.floor(rand() * 40_000),
    sportType: sports[Math.floor(rand() * sports.length)] as ShoeRun['sportType'],
    distance: i % 11 === 10 ? 0 : r1(3000 + rand() * 19_000),
  }));
  const shoes = [
    shoe('a', 'Daily pair', { primary: true, startKm: 455.5, retireLimitKm: 800 }),
    shoe('b', 'Race pair', { retireLimitKm: 160 }),
    shoe('c', 'Old pair', { retired: true, startKm: 702, retireLimitKm: 700 }),
    shoe('d', 'Another pair'),
    shoe('e', 'New pair'),
  ];
  const defaults: ShoeDefault[] = [
    { fromSec: day(0), shoeId: 'c' },
    { fromSec: day(14), shoeId: null },
    { fromSec: day(20), shoeId: 'a' },
  ];
  const picks: ShoePick[] = runs
    .filter((_, i) => i % 5 === 0)
    .map((r, i) => ({ activityId: r.id, shoeId: i % 4 === 3 ? null : 'b' }));
  picks.push({ activityId: 'gone', shoeId: 'a' }, { activityId: 'r1', shoeId: 'unknown' });
  type Ledger = { shoes: Shoe[]; runs: ShoeRun[]; picks: ShoePick[]; defaults: ShoeDefault[] };
  const report = (name: string, input: Ledger) =>
    run(cases, name, 'shoesReport', input, (i) =>
      shoesReport(countShoeRuns(i.shoes, i.runs, i.picks, i.defaults)).shoes.map(
        // What only a Strava ledger has is left out.
        ({ distanceSource: _source, stravaDistanceKm: _strava, ...row }) => row,
      ),
    );
  const all: Ledger = { shoes, runs, picks, defaults };
  report('a season: defaults that changed, picks, walks and a retired pair', all);
  report('the same without picks', { ...all, picks: [] });
  report('the same without a default', { ...all, defaults: [] });
  report('some runs deleted', { ...all, runs: runs.filter((_, i) => i % 3 !== 0) });
  report('a shoe deleted: its runs are in none', {
    shoes: shoes.filter((s) => s.id !== 'a'),
    runs,
    picks: forgetShoe(picks, 'a'),
    defaults: forgetShoe(defaults, 'a'),
  });
  for (const startKm of [629.9, 630, 699.9, 700, 987.65]) {
    report(`${startKm} of 700 km`, { ...all, shoes: [shoe('x', 'Pair', { startKm })], runs: [] });
  }
  const changes: Array<[string, ShoeDefault[], string | null, number, number]> = [
    ['the first default, from the start of today', [], 'a', day(3) + 30_000, day(3)],
    ['another one, from now', defaults, 'b', day(40) + 30_000, day(40)],
    ['the same one changes nothing', defaults, 'a', day(40) + 30_000, day(40)],
    ['none any more', defaults, null, day(40) + 30_000, day(40)],
    ['one after none today, not from before that', defaults, 'b', day(14) + 90, day(13)],
    ['a clock set back drops what is ahead', defaults, 'b', day(10), day(10) - 20_000],
    ['none when there was none', [], null, day(1), day(1)],
  ];
  for (const [name, before, shoeId, nowSec, daySec] of changes) {
    run(cases, name, 'changeDefaultShoe', { defaults: before, shoeId, nowSec, daySec }, (i) =>
      changeDefaultShoe(i.defaults, i.shoeId, i.nowSec, i.daySec),
    );
  }
  const deletions: Array<[string, ShoeDefault[], string, number]> = [
    ['the default deleted: its time ends now', defaults, 'a', day(40) + 30_000],
    ['another one deleted: only its own time goes', defaults, 'c', day(40) + 30_000],
    ['one that never was the default', defaults, 'b', day(40)],
    ['one deleted in the second it became the default', defaults, 'a', day(20)],
  ];
  for (const [name, before, shoeId, nowSec] of deletions) {
    run(cases, name, 'deleteDefaultShoe', { defaults: before, shoeId, nowSec }, (i) =>
      deleteDefaultShoe(i.defaults, i.shoeId, i.nowSec),
    );
  }
  const src = 'packages/core/src/shoes/index.ts';
  return {
    file: 'shoes.json',
    description:
      'Shoe mileage without Strava: which shoe each run was done in, the totals, the retire-soon status and what a new default changes.',
    functions: { shoesReport: src, changeDefaultShoe: src, deleteDefaultShoe: src },
    notes: [
      'shoesReport: countShoeRuns, then the rows of shoesReport without distanceSource and stravaDistanceKm.',
    ],
    cases,
  };
}

function durabilityFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const o = { dt: 20 };
  const LONG_RUN = [{ sec: 7200, pace: 335 }];
  const fading = [
    { sec: 3600, pace: 330 },
    { sec: 1800, pace: 345 },
    { sec: 1800, pace: 365 },
  ];
  const hills = (grade: number) =>
    Array.from({ length: 12 }, (_, i) => ({
      sec: 600,
      pace: 335,
      grade: i % 2 === 0 ? grade : -grade,
    }));
  const noHr = runOf(LONG_RUN, { ...o, seed: 33 });
  if (noHr.streams) noHr.streams.heartrate = undefined;
  const rows: Array<[string, Activity, DurabilityOptions?]> = [
    ['steady and held', runOf(LONG_RUN, { ...o, seed: 30, drift: 4 })],
    ['fading with drift', runOf(fading, { ...o, seed: 31, drift: 10 })],
    ['heart rate drifts, pace holds', runOf(LONG_RUN, { ...o, seed: 32, drift: 16 })],
    [
      'steady, weather known and cool',
      runOf(LONG_RUN, { ...o, seed: 30, drift: 4 }),
      { conditions: { tempC: 10, dewPointC: 5 } },
    ],
    ['no heart rate', noHr],
    ['rolling, grade-adjusted', runOf(hills(0.015), { ...o, seed: 34, drift: 4 })],
    ['hilly', runOf(hills(0.05), { ...o, seed: 35 })],
    ['hot', runOf(LONG_RUN, o), { conditions: { tempC: 30, dewPointC: 20 } }],
    [
      'stop-start',
      runOf(
        [
          { sec: 3600, pace: 335 },
          { sec: 400, pace: 0 },
          { sec: 3600, pace: 335 },
        ],
        o,
      ),
    ],
    ['planned workout', runOf(LONG_RUN, o), { workout: true }],
    ['unplanned workout', runOf([{ sec: 1200, pace: 335 }, ...reps(Array(14).fill(240))], o)],
    ['race', runOf(LONG_RUN, { ...o, over: { isRaceFlagged: true } })],
    ['too short', runOf([{ sec: 3000, pace: 335 }], o)],
    ['treadmill', runOf(LONG_RUN, { ...o, over: { trainer: true, sportType: 'treadmill_run' } })],
    ['no streams', { ...runOf(LONG_RUN, o), streams: undefined }],
    ['a ride', runOf([{ sec: 600, pace: 140 }], { ...o, over: { sportType: 'other' } })],
  ];
  for (const [name, activity, options] of rows) {
    run(cases, name, 'runDurability', { activity, options: options ?? {} }, (i) =>
      runDurability(i.activity, i.options),
    );
  }
  const point = (day: number, lossPct: number): DurabilityRun => ({
    activityId: `run-${day}`,
    date: `2026-05-${day}`,
    result: { comparable: true, efficiencyLossPct: lossPct },
  });
  const leftOut = (day: number, reason: DurabilityReason): DurabilityRun => ({
    activityId: `run-${day}`,
    date: `2026-05-${day}`,
    result: { comparable: false, reason },
  });
  const blocks: Array<[string, DurabilityRun[]]> = [
    ['not enough', [point(10, 6), point(17, 5), leftOut(24, 'hot'), leftOut(25, 'too_short')]],
    ['improving', [point(24, 4), point(10, 8), point(17, 5), point(12, 7), leftOut(26, 'hilly')]],
    ['steady, odd count', [10, 12, 14, 16, 18].map((d, i) => point(d, 5 + (i % 2) / 2))],
    ['slipping', [point(10, 3), point(12, 4), point(14, 9), point(16, 6), point(18, 7)]],
    ['no runs', []],
  ];
  for (const [name, runs] of blocks) {
    run(cases, name, 'durabilityTrend', { runs, from: '2026-05-01', to: '2026-05-31' }, (i) =>
      durabilityTrend(i.runs, i.from, i.to),
    );
  }
  for (const compared of [0, 1, 3, 4, 12]) {
    run(cases, `${compared} runs`, 'durabilityRunsMissing', { compared }, (i) =>
      durabilityRunsMissing(i.compared),
    );
  }
  const varied = runOf(
    [
      { sec: 600, pace: 300 },
      { sec: 60, pace: 0 },
      { sec: 900, pace: 360 },
    ],
    {
      dt: 10,
      seed: 36,
    },
  );
  const noStreams = { ...varied, streams: undefined };
  const unitLaps = (metres: number[]) =>
    metres.map((distanceM, i) => ({ startOffsetSec: i * 300, durationSec: 300 + i, distanceM }));
  const splitRows: Array<[string, Activity, RunLap[], number]> = [
    ['km splits', varied, [], 1000],
    ['mile splits', varied, [], 1609.344],
    ['from kilometre laps', noStreams, unitLaps([1000, 1003, 998, 420]), 1000],
    ['other laps', noStreams, unitLaps([1500, 800, 400]), 1000],
  ];
  for (const [name, activity, laps, unitM] of splitRows) {
    run(cases, name, 'runSplits', { activity, laps, unitM }, (i) =>
      runSplits(i.activity, i.laps, i.unitM),
    );
  }
  return {
    file: 'durability.json',
    description:
      'Long-run durability, its trend over a block, and run splits (RVP). Training runs are an extrapolation from race research (Smyth et al. 2022).',
    functions: {
      runDurability: 'packages/core/src/science/durability.ts',
      durabilityTrend: 'packages/core/src/science/durability.ts',
      durabilityRunsMissing: 'packages/core/src/science/durability.ts',
      runSplits: 'packages/core/src/science/run-track.ts',
    },
    notes: ['Percentages 1 decimal; paces whole s/km; split bars 3 decimals.'],
    cases,
  };
}

function weekReviewFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const activities = [
    reviewRun('2026-06-24', 10),
    reviewRun('2026-06-30', 8),
    reviewRun('2026-07-01', 9.4),
    reviewRun('2026-07-02', 6),
    reviewRun('2026-07-04', 6),
    reviewRun('2026-07-05', 18),
    reviewRun('2026-07-03', 25, { isRun: false, id: 'ride' }),
  ];
  const full = reviewProgress({
    '2026-06-30': 'completed',
    '2026-07-01': 'completed',
    '2026-07-02': 'completed',
    '2026-07-04': 'completed',
    '2026-07-05': 'completed',
  });
  const base: WeekReviewInput = {
    weekStart: '2026-06-29',
    asOf: '2026-07-06',
    plan: REVIEW_PLAN,
    progress: full,
    activities,
  };
  const mixed: WeekReviewInput = {
    ...base,
    progress: reviewProgress({
      '2026-06-30': 'completed',
      '2026-07-01': 'partial',
      '2026-07-02': 'missed',
      '2026-07-04': 'skipped',
      '2026-07-05': 'completed',
    }),
    wellness: reviewWellness(50, 7.5, 55, 6.6),
  };
  const missed = reviewProgress({ '2026-06-30': 'completed', '2026-07-05': 'missed' });
  const justStarted: WeekReviewInput = {
    ...base,
    plan: null,
    progress: null,
    activities: [],
    asOf: '2026-06-29',
  };
  const rows: Array<[string, WeekReviewInput]> = [
    [
      'the whole week, with everything',
      {
        ...base,
        activities: activities.map((a) => (a.isRun ? { ...a, runningLoad: a.load } : a)),
        wellness: reviewWellness(50, 7.5, 50, 7.4),
        records: [{ date: '2026-07-01', label: '1 km', timeSec: 236, previousTimeSec: 241 }],
        planChanges: [
          { date: '2026-07-04', text: 'Wednesday moved to Thursday.' },
          { date: '2026-06-20', text: 'An older change.' },
        ],
        execution: {
          '2026-07-01.0': { status: 'on_target', summary: 'All 5 faster parts were on target.' },
        },
      },
    ],
    ['a mixed week, short nights', mixed],
    [
      'a good week for sleep, ran on a rest day',
      {
        ...base,
        activities: [...activities, reviewRun('2026-07-03', 4, { id: 'extra' })],
        wellness: reviewWellness(52, 7, 48, 8),
      },
    ],
    [
      'Wednesday of a week in progress',
      {
        ...base,
        asOf: '2026-07-01',
        progress: reviewProgress({ '2026-06-30': 'completed' }),
      },
    ],
    [
      'a long run cut under the easy runs, missed',
      { ...mixed, plan: SHORT_LONG_PLAN, progress: missed },
    ],
    [
      'a week with days a check-in held or eased',
      { ...mixed, notJudged: ['2026-07-01', '2026-07-02', '2026-07-03'] },
    ],
    [
      'a whole week held, with an easy run on a workout day',
      {
        ...mixed,
        activities: [reviewRun('2026-07-01', 5)],
        notJudged: ['2026-06-30', '2026-07-01', '2026-07-02', '2026-07-04', '2026-07-05'],
      },
    ],
    [
      'a week in progress, eased yesterday and today',
      {
        ...base,
        asOf: '2026-07-01',
        activities: [],
        progress: reviewProgress({ '2026-06-30': 'missed' }),
        notJudged: ['2026-06-30', '2026-07-01'],
      },
    ],
    ['a week that is not matched yet', { ...base, weekStart: '2026-07-06', asOf: '2026-07-13' }],
    ['no plan', { ...base, plan: null, progress: null }],
    ['no plan, no runs', { ...base, plan: null, progress: null, activities: [] }],
    ['no plan, the week just started', justStarted],
    ['a mixed week, short nights, while a check-in rests today', { ...mixed, resting: true }],
    [
      'no plan, the week just started, while a check-in rests today',
      { ...justStarted, resting: true },
    ],
  ];
  for (const [name, input] of rows) {
    run(cases, name, 'weekReview', { input }, (i) => weekReview(i.input));
  }
  return {
    file: 'week-review.json',
    description:
      'The week review (RVP): planned against done, rest days as something done, key sessions, vitals against normal, and next week.',
    functions: { weekReview: 'packages/core/src/coach/week-review.ts' },
    notes: ['The Kotlin port lives in android/core/shared (review/WeekReview.kt).'],
    cases,
  };
}

// ---------------------------------------------------------------------------
// strength.json (RVP: the strength scheduler and its session library)
// ---------------------------------------------------------------------------

function strengthFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  run(cases, 'every exercise', 'strengthExercises', {}, () => STRENGTH_EXERCISES);
  run(cases, 'every routine', 'strengthRoutines', {}, () => STRENGTH_ROUTINES);
  for (const phase of STRENGTH_PHASES) {
    for (const equipment of STRENGTH_EQUIPMENT) {
      for (const minutes of STRENGTH_MINUTES) {
        for (const variant of ['a', 'b'] as const) {
          const intro = phase === 'foundation' || phase === 'build';
          for (const i of intro && minutes !== 10 ? [false, true] : [false]) {
            const spec = { phase, equipment, minutes, variant, intro: i };
            run(cases, JSON.stringify(spec), 'buildStrengthSession', { spec }, (x) =>
              buildStrengthSession(x.spec),
            );
          }
        }
      }
    }
  }
  for (const id of ['mobility.hips', 'strength.peak.gym.35.b', 'strength.light.gym.35.a', 'nope']) {
    run(cases, `id ${id}`, 'strengthSession', { id }, (x) => strengthSession(x.id));
  }
  run(
    cases,
    'steps with sides and rests',
    'strengthSteps',
    { id: 'strength.build.none.20.b' },
    (x) => strengthSteps(strengthSession(x.id) ?? { items: [] }),
  );

  const start = '2026-03-02';
  const plan = (
    phases: PlanPhase[],
    week: WorkoutType[],
    extra: Partial<TrainingPlan> = {},
  ): TrainingPlan => ({
    id: 'p',
    createdAt: `${start}T00:00:00Z`,
    kind: 'build',
    goal: { distance: '10k' },
    startDate: start,
    weeks: phases.map((phase, w) => ({
      weekNumber: w + 1,
      phase,
      focus: '',
      days: week.map((type, d) => ({
        day: d + 1,
        date: addDays(start, w * 7 + d),
        sessions: [{ type, title: type, description: '', rationale: '' }],
      })),
    })),
    ...extra,
  });
  const usual: WorkoutType[] = ['easy', 'threshold', 'easy', 'easy', 'interval', 'rest', 'long'];
  const daily: WorkoutType[] = ['easy', 'easy', 'tempo', 'recovery', 'easy', 'easy', 'long'];
  const prefs = (over: Partial<StrengthInput['preferences']> = {}) => ({
    sessionsPerWeek: 2,
    equipment: 'none' as const,
    minutes: 20 as const,
    avoidDays: [] as number[],
    startedOn: '2026-01-05',
    ...over,
  });
  const season = plan(['base', 'recovery', 'build', 'peak', 'taper'], usual);
  const race = plan(['build', 'peak', 'taper'], daily, {
    kind: 'race',
    goal: { distance: '10k', date: '2026-03-22' },
  });
  const inputs: Array<[string, StrengthInput]> = [
    ...[0, 7, 14, 21, 28, 35].map((n): [string, StrengthInput] => [
      `season week ${n / 7 + 1}`,
      { asOf: addDays(start, n), preferences: prefs({ sessionsPerWeek: 3 }), plan: season },
    ]),
    ...[0, 7, 14, 21, 28].map((n): [string, StrengthInput] => [
      `race plan week ${n / 7 + 1}`,
      {
        asOf: addDays(start, n),
        preferences: prefs({ equipment: 'gym', minutes: 35 }),
        plan: race,
      },
    ]),
    ['off', { asOf: start, preferences: prefs({ sessionsPerWeek: 0 }), plan: season }],
    ['never started', { asOf: start, preferences: prefs({ startedOn: null }), plan: season }],
    [
      'starts on a Thursday',
      {
        asOf: '2026-03-05',
        preferences: prefs({ startedOn: '2026-03-05', minutes: 35 }),
        plan: season,
      },
    ],
    [
      'days to keep free',
      { asOf: start, preferences: prefs({ avoidDays: [2, 5] }), plan: plan(['build'], daily) },
    ],
    [
      'no plan, a race on the profile',
      {
        asOf: '2026-03-04',
        preferences: prefs({ sessionsPerWeek: 3 }),
        plan: null,
        raceDates: ['2026-03-20'],
      },
    ],
    [
      'no plan, three sessions, two done',
      {
        asOf: '2026-03-06',
        preferences: prefs({ sessionsPerWeek: 3, startedOn: '2026-02-02' }),
        plan: null,
        doneDates: ['2026-03-02', '2026-03-05', '2026-02-20'],
      },
    ],
    [
      'low readiness',
      { asOf: '2026-03-03', preferences: prefs(), plan: season, lowReadiness: true },
    ],
    [
      'low readiness, already done',
      {
        asOf: '2026-03-03',
        preferences: prefs(),
        plan: season,
        lowReadiness: true,
        doneDates: ['2026-03-03'],
      },
    ],
    ['ill', { asOf: '2026-03-04', preferences: prefs(), plan: season, ill: true }],
    ['halted', { asOf: '2026-03-02', preferences: prefs(), plan: season, halted: true, ill: true }],
    ['pain', { asOf: '2026-03-06', preferences: prefs(), plan: season, painOn: '2026-03-05' }],
  ];
  for (const [name, input] of inputs) {
    run(cases, name, 'strengthOutlook', { input }, (x) => strengthOutlook(x.input));
  }
  run(
    cases,
    'a week made for no plan, checked against one',
    'validateStrengthWeek',
    {
      weekInput: inputs[15][1],
      input: { ...inputs[0][1], preferences: prefs({ sessionsPerWeek: 2 }) },
    },
    (x) => validateStrengthWeek(strengthWeek(x.weekInput, '2026-03-30'), x.input),
  );
  return {
    file: 'strength.json',
    description:
      'Strength sessions around the running plan (RVP): the exercise library, the sessions built from it, and the weekly scheduler.',
    functions: {
      strengthExercises: 'packages/core/src/coach/strength-library.ts (STRENGTH_EXERCISES)',
      strengthRoutines: 'packages/core/src/coach/strength-library.ts (STRENGTH_ROUTINES)',
      buildStrengthSession: 'packages/core/src/coach/strength-library.ts',
      strengthSession: 'packages/core/src/coach/strength-library.ts',
      strengthSteps:
        'packages/core/src/coach/strength-library.ts, over strengthSession(id) (the input is the id)',
      strengthOutlook: 'packages/core/src/coach/strength.ts',
      validateStrengthWeek:
        "packages/core/src/coach/strength.ts, over strengthWeek(weekInput, '2026-03-30')",
    },
    notes: [
      'A session done on its own day counts for it; one done on another day counts for the earliest open session before it, else the next open one.',
      'Dropped and missed sessions are never moved: the scheduler only ever removes sessions, and never changes the running plan.',
    ],
    cases,
  };
}

// ---------------------------------------------------------------------------
// weeks-on-plan.json (#1114)
// ---------------------------------------------------------------------------

const WEEKS_TYPES: Record<string, WorkoutType> = {
  R: 'rest',
  E: 'easy',
  Q: 'tempo',
  L: 'long',
  C: 'cross_training',
};

/** One letter a day, Monday first. */
function weeksPlan(
  weeks: number,
  over: Partial<TrainingPlan> = {},
  pattern = 'REQRERL',
): TrainingPlan {
  const start = over.startDate ?? '2026-06-01';
  return {
    id: 'weeks',
    createdAt: `${start}T06:00:00Z`,
    kind: 'build',
    goal: { distance: 'half' },
    startDate: start,
    weeks: Array.from({ length: weeks }, (_, w) => ({
      weekNumber: w + 1,
      phase: 'base' as const,
      focus: '',
      days: [...pattern].map((c, d) => ({
        day: d + 1,
        date: addDays(start, w * 7 + d),
        sessions: [
          { type: WEEKS_TYPES[c] as WorkoutType, title: c, description: '', rationale: '' },
        ],
      })),
    })),
    ...over,
  };
}

/** Everything before `asOf` completed, but for `except`; null leaves a day without a verdict. */
function weeksProgress(
  plan: TrainingPlan,
  asOf: string,
  except: Record<string, PlanSessionStatus | null>,
): PlanProgress {
  return {
    planId: plan.id,
    updatedAt: asOf,
    overrides: [],
    entries: planSessions(plan)
      .filter((s) => s.date < asOf && except[s.date] !== null)
      .map((s) => ({
        key: s.key,
        date: s.date,
        index: s.index,
        status: except[s.date] ?? 'completed',
        source: 'matcher' as const,
      })),
  };
}

/** `plan` without the sessions from `from` through `to`. */
function weeksWithout(plan: TrainingPlan, from: string, to: string): TrainingPlan {
  return {
    ...plan,
    weeks: plan.weeks.map((w) => ({
      ...w,
      days: w.days.map((d) =>
        d.date && d.date >= from && d.date <= to ? { ...d, sessions: [] } : d,
      ),
    })),
  };
}

/** Ten weeks with only the first session on or after every `every`th day done: each gap is a break. */
function weeksSeldom(every: number) {
  const plan = weeksPlan(10);
  const dates = planSessions(plan).map((s) => s.date);
  const turn = (d: string) => Math.floor(daysBetween('2026-06-02', d) / every);
  const first = dates.filter((d, i) => i === 0 || turn(dates[i - 1] as string) < turn(d));
  return weeksRan(plan, (d) => first.includes(d));
}

/** `plan` with only the sessions on the days `did` accepts done, and the breaks that makes. */
function weeksRan(plan: TrainingPlan, did: (date: string) => boolean) {
  const dates = planSessions(plan).map((s) => s.date);
  const ran = dates.filter(did);
  const except: Record<string, PlanSessionStatus> = {};
  for (const d of dates) if (!ran.includes(d)) except[d] = 'missed';
  const breaks: PlanBreak[] = ran
    .slice(1)
    .map((d, i) => ({ firstDay: addDays(ran[i] as string, 1), lastDay: addDays(d, -1) }))
    .filter((b) => b.firstDay <= b.lastDay);
  return { plan, except, breaks };
}

function weeksOnPlanFile(): GoldenFile {
  const cases: GoldenCase[] = [];
  const asOf = '2026-06-22';
  const input = (
    except: Record<string, PlanSessionStatus | null> = {},
    over: Partial<WeeksOnPlanInput> = {},
  ): WeeksOnPlanInput => {
    const plan = over.plan === undefined ? weeksPlan(4) : over.plan;
    const day = over.asOf ?? asOf;
    return {
      plan,
      progress: plan ? weeksProgress(plan, day, except) : null,
      asOf: day,
      syncedOn: day,
      ...over,
    };
  };
  const two = { '2026-06-09': 'missed', '2026-06-10': 'missed' } as const;
  const twoDates = Object.keys(two);
  const away: PlanBreak = { firstDay: '2026-06-05', lastDay: '2026-06-08' };
  const leftOut = {
    '2026-06-05': 'missed',
    '2026-06-07': 'missed',
    '2026-06-10': 'missed',
    '2026-06-12': 'missed',
  } as const;
  const weekday = (date: string) => daysBetween('2026-06-01', date) % 7;
  const next = weeksPlan(4, { id: 'next', startDate: '2026-07-06' });
  const before = (except: Record<string, PlanSessionStatus | null>) =>
    planDayRecords({ ...input(except), plan: weeksPlan(3) });
  const race = weeksPlan(3, { kind: 'race', goal: { distance: 'half', date: '2026-06-21' } });
  const rows: Array<[string, WeeksOnPlanInput]> = [
    ['three weeks as planned', input()],
    ['one session missed', input({ '2026-06-09': 'missed' })],
    ['two sessions missed end the run of weeks', input(two)],
    ['one missed, one skipped', input({ '2026-06-09': 'skipped', '2026-06-14': 'missed' })],
    ['done in part', input({ '2026-06-09': 'partial', '2026-06-10': 'partial' })],
    ['held, stopped or eased days', input(two, { excusedDates: twoDates })],
    ['easy days of a comeback, back that week', input(leftOut, { breaks: [away] })],
    [
      'easy days of a comeback, away all week',
      input({ ...leftOut, '2026-06-09': 'missed', '2026-06-14': 'missed' }, { breaks: [away] }),
    ],
    [
      'a break of two days excuses nothing',
      input(two, { breaks: [{ firstDay: '2026-06-07', lastDay: '2026-06-08' }] }),
    ],
    [
      'a week a comeback emptied, nothing run',
      input({}, { plan: weeksWithout(weeksPlan(4), '2026-06-08', '2026-06-14'), breaks: [away] }),
    ],
    [
      'a week a comeback emptied, held for a day',
      input(
        {},
        {
          plan: weeksWithout(weeksPlan(4), '2026-06-08', '2026-06-14'),
          breaks: [away],
          excusedDates: ['2026-06-09'],
        },
      ),
    ],
    ...[7, 10, 14].flatMap((n): Array<[string, WeeksOnPlanInput]> => {
      const { plan, except, breaks } = weeksSeldom(n);
      const over = { asOf: '2026-08-10', breaks };
      const emptied = breaks.reduce(
        (p, b) => weeksWithout(p, addDays(b.lastDay, 2), addDays(b.lastDay, 6)),
        plan,
      );
      return [
        [`one run every ${n} days`, input(except, { ...over, plan })],
        [`one run every ${n} days, sessions taken out`, input(except, { ...over, plan: emptied })],
      ];
    }),
    ...(
      [
        ['Friday left out every week', weeksRan(weeksPlan(12), (d) => weekday(d) !== 4)],
        [
          'Thursday left out every week, three runs',
          weeksRan(weeksPlan(12, {}, 'RERQRRL'), (d) => weekday(d) !== 3),
        ],
        [
          'a full week after two single misses',
          weeksRan(weeksPlan(3), (d) => d !== '2026-06-05' && d !== '2026-06-12'),
        ],
        [
          'two runs every second week',
          weeksRan(weeksPlan(12), (d) => [1, 2].includes(daysBetween('2026-06-01', d) % 14)),
        ],
      ] as const
    ).map(([name, { plan, except, breaks }]): [string, WeeksOnPlanInput] => [
      name,
      input(except, { plan, breaks, asOf: addDays('2026-06-01', plan.weeks.length * 7) }),
    ]),
    [
      'days before the easing was noted',
      input({ ...two, '2026-06-07': 'skipped' }, { easingKnownFrom: '2026-06-15' }),
    ],
    ['runs on other days change nothing', input(two, { runDates: ['2026-06-08', '2026-06-11'] })],
    [
      'time off in the plan',
      input(two, {
        plan: weeksPlan(4, {
          holds: [{ from: '2026-06-08', to: '2026-06-10', kind: 'rest', cause: 'time_off' }],
        }),
      }),
    ],
    [
      'race week and no start',
      input(
        { '2026-06-16': 'missed', '2026-06-17': 'missed', '2026-06-21': 'missed' },
        { plan: race },
      ),
    ],
    [
      'cross-training is not judged',
      input(
        { '2026-06-01': 'missed', '2026-06-03': 'missed' },
        { plan: weeksPlan(4, {}, 'CECRERL') },
      ),
    ],
    [
      'this week is in progress',
      input({ '2026-06-16': 'missed', '2026-06-17': 'missed' }, { asOf: '2026-06-21' }),
    ],
    ['the first week', input({}, { asOf: '2026-06-03' })],
    ['before the plan starts', input({}, { asOf: '2026-05-28' })],
    ['no plan', input({}, { plan: null, earlier: before({}) })],
    ['no verdict yet for last week', input({ '2026-06-16': null, '2026-06-17': null })],
    [
      'missed since the last sync is not known yet',
      input({ '2026-06-16': 'missed', '2026-06-17': 'missed' }, { syncedOn: '2026-06-16' }),
    ],
    ['never synced', input({ '2026-06-16': 'missed', '2026-06-17': 'missed' }, { syncedOn: null })],
    [
      'made on a Friday',
      input(
        { '2026-06-05': 'missed', '2026-06-07': 'missed' },
        { plan: weeksPlan(4, { createdAt: '2026-06-05T09:00:00Z' }) },
      ),
    ],
    [
      'a new plan after weeks without one',
      input({}, { plan: next, asOf: '2026-07-13', earlier: before({}) }),
    ],
    [
      'a new plan after a broken week',
      input({}, { plan: next, asOf: '2026-07-13', earlier: before(two) }),
    ],
    [
      'held days in an earlier plan',
      input({}, { plan: next, asOf: '2026-07-13', earlier: before(two), excusedDates: twoDates }),
    ],
    [
      'open days of an earlier plan, synced since',
      input(
        {},
        {
          plan: next,
          asOf: '2026-07-13',
          earlier: before({ '2026-06-16': null, '2026-06-17': null }),
        },
      ),
    ],
    [
      'open days of an earlier plan with runs on them',
      input(
        {},
        {
          plan: next,
          asOf: '2026-07-13',
          earlier: before({ '2026-06-16': null, '2026-06-17': null }),
          runDates: ['2026-06-16', '2026-06-17'],
        },
      ),
    ],
    ['a plan that is over', input({}, { asOf: '2026-08-10' })],
    [
      'weeks judged before stay as they were',
      input(two, {
        settled: [
          { weekStart: '2026-05-25', state: 'kept' },
          { weekStart: '2026-06-08', state: 'kept' },
        ],
      }),
    ],
    [
      'weeks judged before they were over',
      input(
        {},
        {
          asOf: '2026-06-20',
          settled: [
            { weekStart: '2026-06-15', state: 'not_kept' },
            { weekStart: '2026-06-22', state: 'kept' },
          ],
        },
      ),
    ],
  ];
  for (const [name, i] of rows) {
    run(cases, name, 'weeksOnPlan', { input: i }, (c) => weeksOnPlan(c.input));
  }
  run(
    cases,
    'days of a plan',
    'planDayRecords',
    { input: input({ ...two, '2026-06-14': null }) },
    (c) => planDayRecords({ ...c.input, plan: c.input.plan as TrainingPlan }),
  );
  const rec = (date: string, missed: number, open: number): PlanDayRecord => ({
    date,
    missed,
    open,
  });
  run(
    cases,
    'the record with less left out counts',
    'mergePlanDays',
    {
      a: [rec('2026-06-02', 1, 0), rec('2026-06-01', 0, 0), rec('2026-06-03', 0, 1)],
      b: [rec('2026-06-01', 1, 0), rec('2026-06-02', 0, 0), rec('2026-06-03', 1, 0)],
    },
    (c) => mergePlanDays(c.a, c.b),
  );
  return {
    file: 'weeks-on-plan.json',
    description:
      'Weeks on plan (#1114): weeks in a row in which the runner did what the plan asked, as eased that day.',
    functions: {
      weeksOnPlan: 'packages/core/src/coach/weeks-on-plan.ts',
      planDayRecords: 'packages/core/src/coach/weeks-on-plan.ts',
      mergePlanDays: 'packages/core/src/coach/weeks-on-plan.ts',
    },
    notes: [
      'A week (Monday to Sunday) that is over: fewer than 4 plan days -> not_counted; 2 or more missed -> not_kept; missed + open >= 2 -> waiting; else kept. An open day from more than 1 day before syncedOn is no longer waited for: not_counted. A run on an open day of `earlier` settles it. Only not_kept ends the run; waiting, not_counted and weeks without a plan leave it as it is.',
      "No session can be left out on an excused day (held, stopped, or eased for any reason), in a plan hold, or from 7 days before a race plan's goal date through it. `breaks` of 3 days or more: the gapReturnDays easy days after one ask for nothing in a week (Monday to Sunday) with a session of the plan done, unless it began on the easy days after another break, given or found between the sessions done (3 days or more with a session in them). A week with easy days of such a second break, or with easy days and no session done, has the record of its first day only, unless 2 or more sessions of the plan were done in it, 2 or more were left out or a day was held: not_counted. Cross-training is not judged. completed or partial = done; skipped = missed; the matcher's missed counts only for days before syncedOn, else open; no entry = open. Before easingKnownFrom a session not done is open, never missed.",
      "Days before the plan's createdAt and from asOf on are left out. Two records of one day: the lower missed + open, then the lower open. A week in `settled` that is over by asOf has the state given there; a later one is ignored.",
    ],
    cases,
  };
}

/** Generate every golden file in memory: { 'load.json': '<content>\n', ... }. */
export function generateGoldens(now: string = process.env.STRIDE_NOW ?? DEFAULT_NOW) {
  const files = [
    loadFile(),
    pmcFile(),
    zonesFile(),
    vdotFile(),
    anchorsFile(),
    raceFile(now),
    efficiencyFile(),
    plannerFile(now),
    seedFile(now),
    guardrailFile(now),
    safetyFile(),
    readinessFile(now),
    readinessV2File(now),
    loadSeriesFile(),
    metricTrendsFile(),
    heatFile(),
    bestEffortsFile(now),
    predictionsFile(now),
    predictionsTimeTrialsFile(now),
    pacingFile(now),
    calendarFile(now),
    seasonFile(),
    danielsPacesFile(),
    stepsFile(),
    danielsAdjustFile(),
    workoutsFile(),
    vdotResolverFile(),
    matchingFile(),
    danielsGuardrailFile(),
    marathonFile(),
    planVisualsFile(),
    planTextFile(),
    taperFile(),
    vdotHistoryFile(),
    weekTemplateFile(),
    danielsPlanFile(now),
    planInputsFile(now),
    checkpointsFile(),
    disruptionsFile(),
    planEditFile(),
    planEditRacesFile(),
    replanFile(),
    routeSimplifyFile(),
    routeSplitsFile(),
    routeTrimFile(),
    metricTilesFile(now),
    metricVolumeRunsFile(),
    fitWorkoutFile(),
    fuellingFile(),
    raceWeekFile(),
    planShownFile(),
    recoveryFile(),
    longRunsFile(),
    executionFile(),
    durabilityFile(),
    weekReviewFile(),
    weeksOnPlanFile(),
    strengthFile(),
    checkInHoldFile(),
    shoesFile(),
  ];
  const out: Record<string, string> = {};
  for (const f of files) {
    const doc = {
      meta: {
        formatVersion: FORMAT_VERSION,
        generator: 'scripts/science-golden.mts',
        regenerate: 'pnpm science:golden',
        now,
        tolerance: { relative: 1e-6 },
        description: f.description,
        functions: f.functions,
        notes: f.notes ?? [],
        caseCount: f.cases.length,
      },
      cases: f.cases,
    };
    out[f.file] = `${stableStringify(doc as unknown as Json)}\n`;
  }
  return out;
}

/**
 * Relative tolerance for the staleness check. V8's `Math.pow`/`**` is not
 * bit-stable across Node majors (e.g. `x ** 0.25` differs by 1 ULP between
 * Node 22 and 24), so a byte-exact check would flap across the CI matrix. Any
 * real behaviour change moves numbers far more than this, and it is still five
 * orders of magnitude tighter than the 1e-6 Kotlin parity tolerance.
 */
export const CHECK_RELATIVE_TOLERANCE = 1e-12;

function numbersClose(a: number, b: number): boolean {
  if (a === b) return true;
  const scale = Math.max(Math.abs(a), Math.abs(b));
  return Math.abs(a - b) <= CHECK_RELATIVE_TOLERANCE * Math.max(scale, 1e-300);
}

/** Structural equality: exact for everything except numbers (see tolerance). */
export function sameGolden(a: unknown, b: unknown): boolean {
  if (typeof a === 'number' && typeof b === 'number') return numbersClose(a, b);
  if (a === null || b === null || typeof a !== 'object' || typeof b !== 'object') return a === b;
  if (Array.isArray(a) !== Array.isArray(b)) return false;
  if (Array.isArray(a) && Array.isArray(b)) {
    return a.length === b.length && a.every((x, i) => sameGolden(x, b[i]));
  }
  const ao = a as Record<string, unknown>;
  const bo = b as Record<string, unknown>;
  const ak = Object.keys(ao).sort();
  const bk = Object.keys(bo).sort();
  return ak.length === bk.length && ak.every((k, i) => k === bk[i] && sameGolden(ao[k], bo[k]));
}

function sameContent(onDisk: string, generated: string): boolean {
  if (onDisk === generated) return true;
  try {
    return sameGolden(JSON.parse(onDisk), JSON.parse(generated));
  } catch {
    return false;
  }
}

/**
 * Names of golden files in `dir` that differ from (or are missing vs)
 * `generated`. Byte-identical files pass; otherwise the parsed JSON must match
 * exactly except for numbers, which may differ by CHECK_RELATIVE_TOLERANCE.
 */
export function staleFiles(generated: Record<string, string>, dir: string = GOLDEN_DIR): string[] {
  const stale: string[] = [];
  for (const [name, content] of Object.entries(generated)) {
    const file = path.join(dir, name);
    // Normalize CRLF so a Windows checkout with autocrlf doesn't read as stale.
    const onDisk = fs.existsSync(file)
      ? fs.readFileSync(file, 'utf8').replace(/\r\n/g, '\n')
      : null;
    if (onDisk === null || !sameContent(onDisk, content)) stale.push(name);
  }
  const expected = new Set(Object.keys(generated));
  if (fs.existsSync(dir)) {
    for (const name of fs.readdirSync(dir)) {
      if (name.endsWith('.json') && !expected.has(name) && !KOTLIN_GOLDENS.has(name)) {
        stale.push(`${name} (unexpected)`);
      }
    }
  }
  return stale.sort();
}

function main(argv: string[]): number {
  const check = argv.includes('--check');
  const generated = generateGoldens();
  if (check) {
    const stale = staleFiles(generated);
    if (stale.length > 0) {
      process.stderr.write(
        `Science goldens are stale (run \`pnpm science:golden\` and commit):\n${stale
          .map((s) => `  - contracts/science-golden/${s}`)
          .join('\n')}\n`,
      );
      return 1;
    }
    process.stderr.write(`Science goldens up to date (${Object.keys(generated).length} files).\n`);
    return 0;
  }
  fs.mkdirSync(GOLDEN_DIR, { recursive: true });
  for (const [name, content] of Object.entries(generated)) {
    fs.writeFileSync(path.join(GOLDEN_DIR, name), content);
  }
  process.stderr.write(
    `Wrote ${Object.keys(generated).length} files to contracts/science-golden/.\n`,
  );
  return 0;
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  process.exitCode = main(process.argv.slice(2));
}
