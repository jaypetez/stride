/**
 * NAV-001: the fixed metric catalogue behind the Progress hub. Every app (web,
 * Android, iOS) draws the same thirteen tiles in the same four groups from
 * this table, so ids, units, change windows, status keys, Methods anchors and
 * related ids are plain data that port one to one to Kotlin (`core:shared`,
 * NAV-002). Status words and explanations are fixed text templates keyed here,
 * never model output.
 */

import { MAX_WEEKLY_RAMP } from '../coach/guardrail';
import { EASY_TARGET_PCT, FORM_BANDS } from '../science/charts';
import {
  RHR_BASELINE_DAYS,
  RHR_ELEVATED_BPM,
  RHR_ELEVATED_SD,
  RHR_MIN_BASELINE_READINGS,
  RHR_RECENT_DAYS,
} from '../science/readiness';
import { VDOT_FRESH_MAX_DAYS, VDOT_STALE_MAX_DAYS } from '../science/vdot-resolver';

/** The four Progress groups, in hub order. */
export const METRIC_GROUPS = ['formLoad', 'body', 'performance', 'history'] as const;
export type MetricGroup = (typeof METRIC_GROUPS)[number];

/** Every metric id, in hub order (group by group). */
export const METRIC_IDS = [
  'form',
  'fitness',
  'fatigue',
  'loadRatio',
  'restingHr',
  'hrv',
  'sleep',
  'vdot',
  'racePrediction',
  'trainingPaces',
  'weeklyVolume',
  'intensity',
  'streak',
] as const;
export type MetricId = (typeof METRIC_IDS)[number];

/** Unit keys; surfaces turn them into words and convert km/mi. */
export type MetricUnit =
  | 'tssPerDay'
  | 'ratio'
  | 'bpm'
  | 'ms'
  | 'hours'
  | 'vdot'
  | 'seconds'
  | 'secPerKm'
  | 'km'
  | 'percent'
  | 'weeks';

/** Sparkline and detail-series cadence: one point a day, or one per 7-day step back from `asOf`. */
export type MetricCadence = 'daily' | 'weekly';

/** Which way is better, for the change arrow's colour; null when neither is. */
export type MetricBetter = 'higher' | 'lower' | null;

/** The detail page's range switch. */
export const METRIC_RANGES = ['4w', '3m', '1y', 'all'] as const;
export type MetricRange = (typeof METRIC_RANGES)[number];

/** Days each bounded range spans, ending on `asOf` (`all` starts at the metric's first data). */
export const METRIC_RANGE_DAYS: Readonly<Record<Exclude<MetricRange, 'all'>, number>> = {
  '4w': 28,
  '3m': 91,
  '1y': 365,
};

/** Short change window: the tile's change against 7 days earlier. */
export const METRIC_CHANGE_SHORT_DAYS = 7;
/** Long change window: the tile's change against 28 days earlier. */
export const METRIC_CHANGE_LONG_DAYS = 28;
/** Points in a daily sparkline (the last 28 days, `asOf` included). */
export const METRIC_SPARKLINE_DAILY_POINTS = 28;
/** Points in a weekly sparkline (8 points 7 days apart, the last on `asOf`). */
export const METRIC_SPARKLINE_WEEKLY_POINTS = 8;
/** Days in one weekly step and in the rolling window a weekly history point sums. */
export const METRIC_WEEK_DAYS = 7;

/**
 * Fitness (CTL) moving less than this many points a week, either way, is
 * `steady`. Engineering default: CTL is reported to 1 dp and a half-point
 * weekly drift is noise next to the 4-7 points a week ramp caps.
 */
export const FITNESS_STEADY_PER_WEEK = 0.5;
/** Weeks the fitness ramp is averaged over: the same 2 weeks the coach context reads (`rampRatePerWeek(pmc, 2)`). */
export const FITNESS_RAMP_WEEKS = 2;
/**
 * HRV is `low` / `high` when its 7-day mean sits more than this many baseline
 * standard deviations from the 30-day baseline (the "normal range" of
 * Plews et al. 2013 and HRV4Training; same windows as resting HR).
 */
export const HRV_NORMAL_BAND_SD = 1;
/**
 * Floor for the HRV baseline SD, ms, so a very steady baseline does not flag
 * nightly noise. Engineering default (as `RHR_SD_FLOOR` is for resting HR).
 */
export const HRV_SD_FLOOR_MS = 2;
/**
 * Sleep is `short` when the 7-day mean is under this many hours (the AASM /
 * Sleep Research Society consensus: adults need 7 or more).
 */
export const SLEEP_TARGET_HOURS = 7;

/**
 * The colour a status is drawn in: the web's `StatTone` (`StatTile`), with
 * `neutral` for its `default`. Mapped here, next to the status keys, so no app
 * keeps its own status-to-colour table (docs/design/progress.md, Tones).
 */
export const METRIC_TONES = ['neutral', 'accent', 'accent2', 'warn', 'danger'] as const;
export type MetricTone = (typeof METRIC_TONES)[number];

/** Why a tile has no value. Fixed keys for fixed text. */
export const METRIC_EMPTY_REASONS = [
  'noActivities',
  'noRecentActivities',
  'noReadings',
  'noRecentReadings',
  'noVdot',
  'noPrediction',
] as const;
export type MetricEmptyReason = (typeof METRIC_EMPTY_REASONS)[number];

/** One catalogue entry. */
export interface MetricDefinition {
  id: MetricId;
  group: MetricGroup;
  unit: MetricUnit;
  /** Decimals the value and change are rounded to. */
  decimals: number;
  /** The tile's change compares with this many days earlier. */
  changeDays: number;
  cadence: MetricCadence;
  better: MetricBetter;
  /** Every status key the metric can return, in a fixed order. */
  statusKeys: readonly string[];
  /**
   * Anchor of the Methods page section (`docs/science/daniels.md#<anchor>`)
   * that explains the metric. Every metric has one since NAV-004; the type
   * stays nullable for the wire (null would hide the link).
   */
  methodsAnchor: string | null;
  /** Tiles the detail page links to. */
  related: readonly MetricId[];
}

/** The catalogue, in hub order. */
export const METRIC_CATALOGUE: readonly MetricDefinition[] = [
  {
    id: 'form',
    group: 'formLoad',
    unit: 'tssPerDay',
    decimals: 1,
    changeDays: METRIC_CHANGE_SHORT_DAYS,
    cadence: 'daily',
    better: null,
    // The FORM_BANDS keys (science/charts.ts), highest first.
    statusKeys: ['fresh', 'neutral', 'optimal', 'overreaching'],
    methodsAnchor: 'load',
    related: ['fitness', 'fatigue', 'loadRatio'],
  },
  {
    id: 'fitness',
    group: 'formLoad',
    unit: 'tssPerDay',
    decimals: 1,
    changeDays: METRIC_CHANGE_LONG_DAYS,
    cadence: 'daily',
    better: 'higher',
    statusKeys: ['rampTooFast', 'building', 'steady', 'declining'],
    methodsAnchor: 'load',
    related: ['fatigue', 'form', 'weeklyVolume'],
  },
  {
    id: 'fatigue',
    group: 'formLoad',
    unit: 'tssPerDay',
    decimals: 1,
    changeDays: METRIC_CHANGE_SHORT_DAYS,
    cadence: 'daily',
    better: null,
    statusKeys: ['aboveFitness', 'belowFitness'],
    methodsAnchor: 'load',
    related: ['fitness', 'form', 'loadRatio'],
  },
  {
    id: 'loadRatio',
    group: 'formLoad',
    unit: 'ratio',
    decimals: 2,
    changeDays: METRIC_CHANGE_SHORT_DAYS,
    cadence: 'daily',
    better: null,
    // The AcwrFlag values (science/acwr.ts).
    statusKeys: ['low', 'ok', 'high', 'very_high'],
    methodsAnchor: 'caps',
    related: ['fatigue', 'fitness', 'weeklyVolume'],
  },
  {
    id: 'restingHr',
    group: 'body',
    unit: 'bpm',
    decimals: 0,
    changeDays: METRIC_CHANGE_SHORT_DAYS,
    cadence: 'daily',
    better: 'lower',
    // The RhrFlag values (restingHrTrend).
    statusKeys: ['normal', 'elevated', 'insufficient_data'],
    methodsAnchor: 'body',
    related: ['hrv', 'sleep', 'form'],
  },
  {
    id: 'hrv',
    group: 'body',
    unit: 'ms',
    decimals: 1,
    changeDays: METRIC_CHANGE_SHORT_DAYS,
    cadence: 'daily',
    better: 'higher',
    statusKeys: ['high', 'balanced', 'low', 'insufficient_data'],
    methodsAnchor: 'body',
    related: ['restingHr', 'sleep', 'form'],
  },
  {
    id: 'sleep',
    group: 'body',
    unit: 'hours',
    decimals: 1,
    changeDays: METRIC_CHANGE_SHORT_DAYS,
    cadence: 'daily',
    better: 'higher',
    statusKeys: ['enough', 'short'],
    methodsAnchor: 'body',
    related: ['hrv', 'restingHr', 'fatigue'],
  },
  {
    id: 'vdot',
    group: 'performance',
    unit: 'vdot',
    decimals: 1,
    changeDays: METRIC_CHANGE_LONG_DAYS,
    cadence: 'weekly',
    better: 'higher',
    // The VdotFreshness values (vdotFreshness).
    statusKeys: ['fresh', 'stale', 'expired'],
    methodsAnchor: 'vdot',
    related: ['racePrediction', 'trainingPaces', 'fitness'],
  },
  {
    id: 'racePrediction',
    group: 'performance',
    unit: 'seconds',
    decimals: 0,
    changeDays: METRIC_CHANGE_LONG_DAYS,
    cadence: 'weekly',
    better: 'lower',
    // The prediction ConfidenceLevel values.
    statusKeys: ['high', 'medium', 'low'],
    methodsAnchor: 'predictions',
    related: ['vdot', 'trainingPaces', 'form'],
  },
  {
    id: 'trainingPaces',
    group: 'performance',
    unit: 'secPerKm',
    decimals: 0,
    changeDays: METRIC_CHANGE_LONG_DAYS,
    cadence: 'weekly',
    better: 'lower',
    // The VdotSource values: where the paces' VDOT came from.
    statusKeys: ['race', 'time_trial', 'profile', 'training'],
    methodsAnchor: 'paces',
    related: ['vdot', 'racePrediction', 'intensity'],
  },
  {
    id: 'weeklyVolume',
    group: 'history',
    unit: 'km',
    decimals: 1,
    changeDays: METRIC_CHANGE_LONG_DAYS,
    cadence: 'weekly',
    better: null,
    statusKeys: ['rampTooFast', 'normal', 'rest'],
    methodsAnchor: 'season',
    related: ['fitness', 'loadRatio', 'streak'],
  },
  {
    id: 'intensity',
    group: 'history',
    unit: 'percent',
    decimals: 1,
    changeDays: METRIC_CHANGE_LONG_DAYS,
    cadence: 'weekly',
    better: null,
    statusKeys: ['onTarget', 'tooHard'],
    methodsAnchor: 'history',
    related: ['weeklyVolume', 'trainingPaces', 'fatigue'],
  },
  {
    id: 'streak',
    group: 'history',
    unit: 'weeks',
    decimals: 0,
    changeDays: METRIC_CHANGE_SHORT_DAYS,
    cadence: 'weekly',
    better: 'higher',
    statusKeys: ['active', 'atRisk', 'none'],
    methodsAnchor: 'history',
    related: ['weeklyVolume', 'fitness', 'intensity'],
  },
];

/** The catalogue entry for an id. */
export function metricDefinition(id: MetricId): MetricDefinition {
  const def = METRIC_CATALOGUE.find((d) => d.id === id);
  if (!def) throw new Error(`Unknown metric id: ${id}`);
  return def;
}

/** Status words, keyed `<metricId>.<statusKey>`. */
export const METRIC_STATUS_WORDS: Readonly<Record<string, string>> = {
  'form.fresh': 'Fresh',
  'form.neutral': 'Neutral',
  'form.optimal': 'Building',
  'form.overreaching': 'Overreaching',
  'fitness.rampTooFast': 'Rising too fast',
  'fitness.building': 'Building',
  'fitness.steady': 'Steady',
  'fitness.declining': 'Declining',
  'fatigue.aboveFitness': 'Above fitness',
  'fatigue.belowFitness': 'Below fitness',
  'loadRatio.low': 'Low',
  'loadRatio.ok': 'In range',
  'loadRatio.high': 'High',
  'loadRatio.very_high': 'Very high',
  'restingHr.normal': 'Normal',
  'restingHr.elevated': 'Elevated',
  'restingHr.insufficient_data': 'Too few readings',
  'hrv.high': 'Above normal',
  'hrv.balanced': 'Balanced',
  'hrv.low': 'Below normal',
  'hrv.insufficient_data': 'Too few readings',
  'sleep.enough': 'Enough',
  'sleep.short': 'Short',
  'vdot.fresh': 'Fresh',
  'vdot.stale': 'Getting old',
  'vdot.expired': 'Out of date',
  'racePrediction.high': 'High confidence',
  'racePrediction.medium': 'Medium confidence',
  'racePrediction.low': 'Low confidence',
  'trainingPaces.race': 'From a race',
  'trainingPaces.time_trial': 'From a time trial',
  'trainingPaces.profile': 'From your profile',
  'trainingPaces.training': 'From training',
  'weeklyVolume.rampTooFast': 'Jumped',
  'weeklyVolume.normal': 'Normal',
  'weeklyVolume.rest': 'Rest week',
  'intensity.onTarget': 'Mostly easy',
  'intensity.tooHard': 'Too hard',
  'streak.active': 'Active',
  'streak.atRisk': 'In progress',
  'streak.none': 'No streak',
};

/**
 * The tone of each status, keyed `<metricId>.<statusKey>`. A tile without a
 * status (or empty) is `neutral`.
 */
export const METRIC_STATUS_TONES: Readonly<Record<string, MetricTone>> = {
  'form.fresh': 'accent',
  'form.neutral': 'neutral',
  'form.optimal': 'accent2',
  'form.overreaching': 'danger',
  'fitness.rampTooFast': 'warn',
  'fitness.building': 'accent2',
  'fitness.steady': 'neutral',
  'fitness.declining': 'neutral',
  'fatigue.aboveFitness': 'neutral',
  'fatigue.belowFitness': 'neutral',
  'loadRatio.low': 'neutral',
  'loadRatio.ok': 'accent2',
  'loadRatio.high': 'warn',
  'loadRatio.very_high': 'danger',
  'restingHr.normal': 'accent2',
  'restingHr.elevated': 'warn',
  'restingHr.insufficient_data': 'neutral',
  'hrv.high': 'accent2',
  'hrv.balanced': 'accent2',
  'hrv.low': 'warn',
  'hrv.insufficient_data': 'neutral',
  'sleep.enough': 'accent2',
  'sleep.short': 'warn',
  'vdot.fresh': 'accent2',
  'vdot.stale': 'warn',
  'vdot.expired': 'warn',
  'racePrediction.high': 'neutral',
  'racePrediction.medium': 'neutral',
  'racePrediction.low': 'neutral',
  'trainingPaces.race': 'neutral',
  'trainingPaces.time_trial': 'neutral',
  'trainingPaces.profile': 'neutral',
  'trainingPaces.training': 'neutral',
  'weeklyVolume.rampTooFast': 'warn',
  'weeklyVolume.normal': 'neutral',
  'weeklyVolume.rest': 'neutral',
  'intensity.onTarget': 'accent2',
  'intensity.tooHard': 'warn',
  'streak.active': 'neutral',
  'streak.atRisk': 'neutral',
  'streak.none': 'neutral',
};

/** The tone of a metric's status; `neutral` without one. */
export function metricTone(id: MetricId, statusKey: string | null): MetricTone {
  return (statusKey && METRIC_STATUS_TONES[`${id}.${statusKey}`]) || 'neutral';
}

/** Empty-state text, keyed by {@link MetricEmptyReason}. */
export const METRIC_EMPTY_TEXT: Readonly<Record<MetricEmptyReason, string>> = {
  noActivities: 'No runs yet. Sync or record a run to see this.',
  noRecentActivities: 'No runs in the last week.',
  noReadings: 'No readings yet. Log a morning check-in or connect a watch.',
  noRecentReadings: 'No reading in the last 7 days.',
  noVdot: 'No race, time trial or VDOT to work from yet.',
  noPrediction: 'Not enough data for a race estimate yet.',
};

/**
 * Explanation templates, keyed `<metricId>.<statusKey>`. `{name}` is replaced
 * with the detail's `explanationValues[name]` in the runner's units, `{perUnit}`
 * with `/km` or `/mi` and `{distanceUnit}` with `km` or `mi`
 * (`metricExplanation` in view.ts).
 */
export const METRIC_EXPLANATIONS: Readonly<Record<string, string>> = {
  'form.fresh':
    'Form is {tsb}: fitness {ctl} is well above fatigue {atl}. You are rested, a good time to race or test yourself.',
  'form.neutral':
    'Form is {tsb}: fitness {ctl} and fatigue {atl} are close. Normal training, neither rested nor worn down.',
  'form.optimal':
    'Form is {tsb}: fatigue {atl} is above fitness {ctl}. This is the productive training zone; recovery days let it turn into fitness.',
  'form.overreaching':
    'Form is {tsb}: fatigue {atl} is far above fitness {ctl}. Below -30 the risk of illness and injury rises; ease off.',
  'fitness.rampTooFast':
    'Fitness is {ctl}, rising {rampPerWeek} a week, above your cap of {rampCap} a week. Hold the load steady for a few days.',
  'fitness.building':
    'Fitness is {ctl}, rising {rampPerWeek} a week (your cap is {rampCap}). Training is building fitness.',
  'fitness.steady':
    'Fitness is {ctl}, moving {rampPerWeek} a week. Training is holding fitness where it is.',
  'fitness.declining':
    'Fitness is {ctl}, falling {rampPerWeek} a week. Less training than your recent average; normal in a recovery week or taper.',
  'fatigue.aboveFitness':
    'Fatigue is {atl}, above fitness {ctl}: the last week was harder than your 6-week average.',
  'fatigue.belowFitness':
    'Fatigue is {atl}, at or below fitness {ctl}: the last week was easier than your 6-week average.',
  'loadRatio.low':
    'Your last week ({acute}) is well below your 4-week average ({chronic}), a ratio of {ratio}. Fine for a rest week; fitness slips if it lasts.',
  'loadRatio.ok':
    'Your last week ({acute}) against your 4-week average ({chronic}) is a ratio of {ratio}, inside the 0.8-1.3 range.',
  'loadRatio.high':
    'Your last week ({acute}) is above your 4-week average ({chronic}), a ratio of {ratio}. Above 1.3 the injury risk starts to rise.',
  'loadRatio.very_high':
    'Your last week ({acute}) is far above your 4-week average ({chronic}), a ratio of {ratio}. Above 1.5 the injury risk is clearly higher; back off.',
  'restingHr.normal':
    'Resting HR {latest} bpm is inside your normal range of {bandLow}-{bandHigh} bpm (baseline {baseline} bpm).',
  'restingHr.elevated':
    'Resting HR {latest} bpm (7-day mean {mean7}) is above your normal range of {bandLow}-{bandHigh} bpm, a possible sign of illness, poor recovery or overreaching.',
  'restingHr.insufficient_data':
    'Resting HR {latest} bpm. Only {baselineCount} readings in the 30-day baseline, so the trend cannot be judged yet.',
  'hrv.high':
    'HRV 7-day mean {mean7} ms is above your normal range of {bandLow}-{bandHigh} ms (baseline {baseline} ms).',
  'hrv.balanced':
    'HRV 7-day mean {mean7} ms is inside your normal range of {bandLow}-{bandHigh} ms (baseline {baseline} ms).',
  'hrv.low':
    'HRV 7-day mean {mean7} ms is below your normal range of {bandLow}-{bandHigh} ms, a sign of stress or incomplete recovery.',
  'hrv.insufficient_data':
    'HRV {latest} ms. Only {baselineCount} readings in the 30-day baseline, so the trend cannot be judged yet.',
  'sleep.enough':
    'You slept {mean7} hours a night over the last 7 days, at or above the {target} hours adults need.',
  'sleep.short':
    'You slept {mean7} hours a night over the last 7 days, under the {target} hours adults need. Short sleep slows recovery.',
  'vdot.fresh':
    'VDOT {vdot}, from evidence {ageDays} days old. Recent enough to set paces and predictions with confidence.',
  'vdot.stale':
    'VDOT {vdot}, from evidence {ageDays} days old. A race or time trial would bring it up to date.',
  'vdot.expired':
    'VDOT {vdot}, from evidence {ageDays} days old. Too old to trust; run a race or time trial.',
  'racePrediction.high':
    'Estimated {distanceM} time {medianSec} (likely {lowSec}-{highSec}). The models agree closely.',
  'racePrediction.medium':
    'Estimated {distanceM} time {medianSec} (likely {lowSec}-{highSec}). The models partly agree.',
  'racePrediction.low':
    'Estimated {distanceM} time {medianSec} (likely {lowSec}-{highSec}). The models disagree; treat it as a rough guide.',
  'trainingPaces.race':
    'Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from VDOT {vdot} set by a race.',
  'trainingPaces.time_trial':
    'Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from VDOT {vdot} set by a time trial.',
  'trainingPaces.profile':
    'Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from the VDOT {vdot} in your profile.',
  'trainingPaces.training':
    'Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from VDOT {vdot} estimated from training runs.',
  'weeklyVolume.rampTooFast':
    '{km} {distanceUnit} in the last 7 days. Load is up {rampPct}% on the 7 days before, over the {capPct}% weekly cap.',
  'weeklyVolume.normal':
    '{km} {distanceUnit} in the last 7 days, against {previousKm} {distanceUnit} the 7 days before.',
  'weeklyVolume.rest': 'No running in the last 7 days.',
  'intensity.onTarget':
    '{easyPct}% of your training time in the last 7 days was easy, meeting the {targetPct}% target.',
  'intensity.tooHard':
    'Only {easyPct}% of your training time in the last 7 days was easy, under the {targetPct}% target. More easy running builds fitness with less fatigue.',
  'streak.active':
    '{weeks} weeks in a row with a run, this week included. Longest: {longestWeeks} weeks.',
  'streak.atRisk':
    '{weeks} weeks in a row with a run. This week is in progress. Longest: {longestWeeks} weeks.',
  'streak.none': 'No run last week or this week yet. Longest streak: {longestWeeks} weeks.',
};

/** Replace each `{name}` in a template with `values[name]` (left as is when missing). */
export function renderMetricText(
  template: string,
  values: Readonly<Record<string, number | string>>,
): string {
  return template.replace(/\{(\w+)\}/g, (whole, name: string) =>
    name in values ? String(values[name]) : whole,
  );
}

/**
 * NAV-004: "How Stride works it out", one fixed template per metric, keyed by
 * the detail's `methodKey` (the metric id). `{name}` reads the detail's
 * `methodValues[name]` ({@link METRIC_METHOD_VALUES}); the Methods page
 * section at `methodsAnchor` says the rest.
 */
export const METRIC_METHODS: Readonly<Record<MetricId, string>> = {
  form: "Form is yesterday's fitness minus yesterday's fatigue (TSB), from the training load of every run. Above {freshMin} you are fresh; below {overreachingMax} you are overreaching.",
  fitness:
    'Fitness is your average daily training load over about 6 weeks, weighted towards recent days (CTL). Its change is averaged over {rampWeeks} weeks; under {steadyPerWeek} a week either way is steady.',
  fatigue:
    'Fatigue is your average daily training load over about a week, weighted towards recent days (ATL). Above fitness means the last week was harder than usual.',
  loadRatio:
    'The load ratio divides the last 7 days of training load by the last 28 days (the acute:chronic workload ratio). 0.8-1.3 is in range; above 1.5 the injury risk is clearly higher.',
  restingHr:
    'Your morning resting HR against your own {baselineDays}-day baseline. It is elevated when the latest reading or the {recentDays}-day mean is more than {elevatedBpm} bpm or {elevatedSd} standard deviations above it, whichever is lower; the baseline needs {minReadings} readings.',
  hrv: 'Your overnight HRV: its {recentDays}-day mean against your own {baselineDays}-day baseline, normal within {bandSd} standard deviation (at least {sdFloorMs} ms); the baseline needs {minReadings} readings.',
  sleep:
    'Your nightly sleep: its {recentDays}-day mean against the {targetHours} hours adults need.',
  vdot: "VDOT is Jack Daniels' fitness number, set by races and time trials and estimated from training. Its evidence is fresh for {freshDays} days and out of date after {staleDays}.",
  racePrediction:
    "The estimate fuses Daniels' VDOT tables with Riegel's formula (Vickers and Tanda for the marathon) into a median and an 80% range.",
  trainingPaces: "Your training paces come from Daniels' tables at your current VDOT.",
  weeklyVolume:
    'Distance in the {windowDays} days ending on each point, so the latest point is never a part week. Load up more than {capPct}% on the 7 days before counts as a jump.',
  intensity:
    'The share of your training time spent easy, under 90% of your threshold, over the last {windowDays} days, against the {targetPct}% easy target (the 80/20 rule).',
  streak: 'Weeks in a row, Monday to Sunday, with at least one run.',
};

const formBand = (key: string) => FORM_BANDS.find((b) => b.key === key);

/** The numbers each method template reads: engine constants, never per-user data. */
export const METRIC_METHOD_VALUES: Readonly<Record<MetricId, Readonly<Record<string, number>>>> = {
  form: {
    freshMin: formBand('fresh')?.min ?? 0,
    overreachingMax: formBand('overreaching')?.max ?? 0,
  },
  fitness: { rampWeeks: FITNESS_RAMP_WEEKS, steadyPerWeek: FITNESS_STEADY_PER_WEEK },
  fatigue: {},
  loadRatio: {},
  restingHr: {
    baselineDays: RHR_BASELINE_DAYS,
    recentDays: RHR_RECENT_DAYS,
    elevatedBpm: RHR_ELEVATED_BPM,
    elevatedSd: RHR_ELEVATED_SD,
    minReadings: RHR_MIN_BASELINE_READINGS,
  },
  hrv: {
    recentDays: RHR_RECENT_DAYS,
    baselineDays: RHR_BASELINE_DAYS,
    bandSd: HRV_NORMAL_BAND_SD,
    sdFloorMs: HRV_SD_FLOOR_MS,
    minReadings: RHR_MIN_BASELINE_READINGS,
  },
  sleep: { recentDays: RHR_RECENT_DAYS, targetHours: SLEEP_TARGET_HOURS },
  vdot: { freshDays: VDOT_FRESH_MAX_DAYS, staleDays: VDOT_STALE_MAX_DAYS },
  racePrediction: {},
  trainingPaces: {},
  weeklyVolume: {
    windowDays: METRIC_WEEK_DAYS,
    capPct: Math.round((MAX_WEEKLY_RAMP - 1) * 100),
  },
  intensity: { windowDays: METRIC_WEEK_DAYS, targetPct: EASY_TARGET_PCT },
  streak: {},
};
