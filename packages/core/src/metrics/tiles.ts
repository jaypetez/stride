/**
 * NAV-001: `metricTiles` (the Progress hub) and `metricDetail` (one metric's
 * page). Every number comes from an existing engine function (PMC, ACWR,
 * resting-HR trend, VDOT history, predictions, Daniels paces, streaks) and
 * every status from its existing thresholds; this module only picks days,
 * windows and rounding. Deterministic: same input + same `asOf` gives the
 * same output.
 */
import type { AcwrPoint, DailyLoad, PmcPoint, WellnessDay } from '@stride/schemas';
import { MAX_WEEKLY_RAMP } from '../coach/guardrail';
import { buildAcwrSeries, ctlRampCap } from '../science/acwr';
import { streaks } from '../science/calendar';
import { classifyForm, EASY_TARGET_PCT, weekStartOf } from '../science/charts';
import { danielsPaces } from '../science/daniels';
import { addDays, daysBetween, eachDay, toDateKey } from '../science/dates';
import { buildPmcSeries, rampRatePerWeek } from '../science/pmc';
import {
  dedupeWellness,
  RHR_BASELINE_DAYS,
  RHR_MIN_BASELINE_READINGS,
  RHR_RECENT_DAYS,
  restingHrTrend,
} from '../science/readiness';
import { mean } from '../science/util';
import { predictRaceTimeSec } from '../science/vdot';
import {
  FITNESS_RAMP_WEEKS,
  FITNESS_STEADY_PER_WEEK,
  HRV_NORMAL_BAND_SD,
  HRV_SD_FLOOR_MS,
  METRIC_CATALOGUE,
  METRIC_METHOD_VALUES,
  METRIC_METHODS,
  METRIC_RANGE_DAYS,
  METRIC_SPARKLINE_DAILY_POINTS,
  METRIC_SPARKLINE_WEEKLY_POINTS,
  METRIC_WEEK_DAYS,
  type MetricCadence,
  type MetricDefinition,
  type MetricEmptyReason,
  type MetricGroup,
  type MetricId,
  type MetricRange,
  type MetricTone,
  type MetricUnit,
  metricDefinition,
  metricTone,
  renderMetricText,
  SLEEP_TARGET_HOURS,
} from './catalogue';
import type { MetricInput } from './input';

/** One chart point. `value` is null on a day (or window) without data. */
export interface MetricSeriesPoint {
  date: string;
  value: number | null;
}

/**
 * The tile's change against `days` earlier. `from` and `to` are rounded as the value is, so a pace keeps its decimals;
 * `delta` is the difference of the two as they are printed in metric units. In miles a pace's is worked out again
 * (`paceChangeIn`).
 */
export interface MetricChange {
  days: number;
  from: number;
  to: number;
  delta: number;
  direction: 'up' | 'down' | 'flat';
}

/** One Progress tile. With `emptyReason` set, value, status and change are null. */
export interface MetricTile {
  id: MetricId;
  group: MetricGroup;
  unit: MetricUnit;
  value: number | null;
  /** One of the catalogue's `statusKeys`; null without a status (or when empty). */
  statusKey: string | null;
  /** The status's colour (`METRIC_STATUS_TONES`); `neutral` without a status. */
  tone: MetricTone;
  change: MetricChange | null;
  cadence: MetricCadence;
  /** 28 daily or 8 weekly points ending on `asOf`, oldest first; null before the first data. */
  sparkline: MetricSeriesPoint[];
  emptyReason: MetricEmptyReason | null;
}

/** The hub: every catalogue metric, in catalogue order. */
export interface MetricTiles {
  asOf: string;
  tiles: MetricTile[];
}

/** One metric's detail page. */
export interface MetricDetail {
  id: MetricId;
  range: MetricRange;
  asOf: string;
  cadence: MetricCadence;
  /** First day of the series; null when the metric has no data at all. */
  from: string | null;
  /** The range's points, oldest first (from the later of the range start and the first data). */
  series: MetricSeriesPoint[];
  /** The tile, exactly as on the hub. */
  headline: MetricTile;
  /** `<id>.<statusKey>` into `METRIC_EXPLANATIONS`; null when empty or without a status. */
  explanationKey: string | null;
  /** The numbers the explanation template reads, rounded for display. */
  explanationValues: Record<string, number>;
  /** `METRIC_METHODS` key for "How Stride works it out" (the metric id; NAV-004). */
  methodKey: MetricId;
  /** The numbers the method template reads: engine constants, the same for everyone. */
  methodValues: Record<string, number>;
  /** Methods page anchor (`docs/science/daniels.md#<anchor>`); set for every metric. */
  methodsAnchor: string | null;
  related: MetricId[];
}

/** A metric's computed status: its key and the template's numbers. */
interface MetricStatus {
  key: string | null;
  values: Record<string, number>;
}

/** How one metric reads the input. Every function sees only days on or before `asOf`. */
interface MetricEngine {
  /** First day with data, or null. */
  start: string | null;
  /** The series point on a day (daily) or for the 7 days ending on it (weekly); unrounded. */
  point(day: string): number | null;
  /** The tile value as of a day; unrounded. */
  value(day: string): number | null;
  /** The number the change compares (the value, unless noted). */
  trend(day: string): number | null;
  empty(): MetricEmptyReason | null;
  status(): MetricStatus;
}

const round = (x: number, decimals: number): number => Number(x.toFixed(decimals));
const r1 = (x: number): number => round(x, 1);
const r2 = (x: number): number => round(x, 2);

/** Drop the null entries from a template's values. */
function defined(values: Record<string, number | null>): Record<string, number> {
  const out: Record<string, number> = {};
  for (const [k, v] of Object.entries(values)) if (v !== null) out[k] = v;
  return out;
}

/** Shared, `asOf`-bounded views of the input, built once per call. */
interface Context {
  asOf: string;
  input: MetricInput;
  loads: DailyLoad[];
  loadStart: string | null;
  pmc: Map<string, PmcPoint>;
  pmcSeries: PmcPoint[];
  acwr: Map<string, AcwrPoint>;
  wellness: WellnessDay[];
  vdotSteps: MetricInput['vdotSteps'];
}

function context(input: MetricInput, asOfIso: string): Context {
  const asOf = toDateKey(asOfIso);
  const loads = input.dailyLoads
    .filter((d) => toDateKey(d.date) <= asOf)
    .sort((a, b) => a.date.localeCompare(b.date));
  const pmcSeries = loads.length ? buildPmcSeries(loads, { throughDate: asOf }) : [];
  const acwrSeries = loads.length ? buildAcwrSeries(loads, { throughDate: asOf }) : [];
  return {
    asOf,
    input,
    loads,
    loadStart: loads[0]?.date ?? null,
    pmc: new Map(pmcSeries.map((p) => [p.date, p])),
    pmcSeries,
    acwr: new Map(acwrSeries.map((p) => [p.date, p])),
    wellness: dedupeWellness(input.wellness).filter((d) => d.date <= asOf),
    vdotSteps: input.vdotSteps
      .filter((s) => toDateKey(s.date) <= asOf)
      .map((s) => ({ date: toDateKey(s.date), vdot: s.vdot }))
      .sort((a, b) => a.date.localeCompare(b.date)),
  };
}

// --- form and load ---------------------------------------------------------

function pmcEngine(c: Context, pick: (p: PmcPoint) => number, status: () => MetricStatus) {
  const at = (day: string) => {
    const p = c.pmc.get(day);
    return p ? pick(p) : null;
  };
  return {
    start: c.loadStart,
    point: at,
    value: at,
    trend: at,
    empty: (): MetricEmptyReason | null => (c.loadStart ? null : 'noActivities'),
    status,
  };
}

function formEngine(c: Context): MetricEngine {
  return pmcEngine(
    c,
    (p) => p.tsb,
    () => {
      const p = c.pmc.get(c.asOf) as PmcPoint;
      return {
        key: classifyForm(p.tsb).key,
        values: { tsb: r1(p.tsb), ctl: r1(p.ctl), atl: r1(p.atl) },
      };
    },
  );
}

function fitnessEngine(c: Context): MetricEngine {
  return pmcEngine(
    c,
    (p) => p.ctl,
    () => {
      const p = c.pmc.get(c.asOf) as PmcPoint;
      const ramp = rampRatePerWeek(c.pmcSeries, FITNESS_RAMP_WEEKS);
      const cap = ctlRampCap(c.input.experienceLevel);
      const key =
        ramp > cap
          ? 'rampTooFast'
          : ramp >= FITNESS_STEADY_PER_WEEK
            ? 'building'
            : ramp <= -FITNESS_STEADY_PER_WEEK
              ? 'declining'
              : 'steady';
      return { key, values: { ctl: r1(p.ctl), rampPerWeek: r1(ramp), rampCap: cap } };
    },
  );
}

function fatigueEngine(c: Context): MetricEngine {
  return pmcEngine(
    c,
    (p) => p.atl,
    () => {
      const p = c.pmc.get(c.asOf) as PmcPoint;
      return {
        key: p.atl > p.ctl ? 'aboveFitness' : 'belowFitness',
        values: { atl: r1(p.atl), ctl: r1(p.ctl) },
      };
    },
  );
}

function loadRatioEngine(c: Context): MetricEngine {
  const at = (day: string) => c.acwr.get(day)?.acwr ?? null;
  return {
    start: c.loadStart,
    point: at,
    value: at,
    trend: at,
    empty: () => (c.loadStart ? null : 'noActivities'),
    status: () => {
      // The ACWR series' own flag: its bands (and warm-up) are not repeated here.
      const p = c.acwr.get(c.asOf) as AcwrPoint;
      return {
        key: p.flag,
        values: { ratio: r2(p.acwr), acute: r1(p.acuteLoad), chronic: r1(p.chronicLoad) },
      };
    },
  };
}

// --- body ------------------------------------------------------------------

type WellnessField = 'restingHr' | 'hrv' | 'sleepHours';

/** The days with a reading of `field`, oldest first. */
function readings(c: Context, field: WellnessField): Array<{ date: string; value: number }> {
  const out: Array<{ date: string; value: number }> = [];
  for (const d of c.wellness) {
    const v = d[field];
    if (typeof v === 'number') out.push({ date: d.date, value: v });
  }
  return out;
}

/** Readings of a field in `[day - days + 1, day]`. */
function windowOf(rows: Array<{ date: string; value: number }>, day: string, days: number) {
  const from = addDays(day, -(days - 1));
  return rows.filter((r) => r.date >= from && r.date <= day);
}

/**
 * A wellness metric: the series is each day's reading; the value is the
 * latest reading in the resting-HR recent window (`RHR_RECENT_DAYS`) ending on
 * the day, the same "latest" the resting-HR trend reports.
 */
function wellnessEngine(
  c: Context,
  field: WellnessField,
  status: (rows: Array<{ date: string; value: number }>) => MetricStatus,
): MetricEngine {
  const rows = readings(c, field);
  const byDate = new Map(rows.map((r) => [r.date, r.value]));
  const latest = (day: string) => {
    const w = windowOf(rows, day, RHR_RECENT_DAYS);
    return w.length ? (w[w.length - 1] as { value: number }).value : null;
  };
  return {
    start: rows[0]?.date ?? null,
    point: (day) => byDate.get(day) ?? null,
    value: latest,
    trend: latest,
    empty: () => {
      if (rows.length === 0) return 'noReadings';
      return latest(c.asOf) === null ? 'noRecentReadings' : null;
    },
    status: () => status(rows),
  };
}

function restingHrEngine(c: Context): MetricEngine {
  return wellnessEngine(c, 'restingHr', () => {
    // The resting-HR trend's own flag and band: nothing is re-derived here.
    const t = restingHrTrend(c.wellness, c.asOf);
    return {
      key: t.flag,
      values: defined({
        latest: t.latest,
        mean7: t.mean7,
        baseline: t.baseline,
        bandLow: t.bandLow,
        bandHigh: t.bandHigh,
        baselineCount: t.baselineCount,
      }),
    };
  });
}

/**
 * HRV status, on the resting-HR trend's windows: the 7-day mean against the
 * 30 days before it, `low` / `high` outside `baseline ± max(sd, floor)`.
 */
function hrvEngine(c: Context): MetricEngine {
  return wellnessEngine(c, 'hrv', (rows) => {
    const recent = windowOf(rows, c.asOf, RHR_RECENT_DAYS);
    const base = windowOf(rows, addDays(c.asOf, -RHR_RECENT_DAYS), RHR_BASELINE_DAYS);
    const latest = recent.length ? (recent[recent.length - 1] as { value: number }).value : null;
    const mean7 = mean(recent.map((r) => r.value));
    if (base.length < RHR_MIN_BASELINE_READINGS) {
      return {
        key: 'insufficient_data',
        values: defined({ latest, mean7: r1(mean7), baselineCount: base.length }),
      };
    }
    const baseline = mean(base.map((r) => r.value));
    const sd = Math.sqrt(mean(base.map((r) => (r.value - baseline) ** 2)));
    const margin = HRV_NORMAL_BAND_SD * Math.max(sd, HRV_SD_FLOOR_MS);
    const key = mean7 < baseline - margin ? 'low' : mean7 > baseline + margin ? 'high' : 'balanced';
    return {
      key,
      values: defined({
        latest,
        mean7: r1(mean7),
        baseline: r1(baseline),
        bandLow: r1(baseline - margin),
        bandHigh: r1(baseline + margin),
        baselineCount: base.length,
      }),
    };
  });
}

/** Sleep status: the 7-day mean against {@link SLEEP_TARGET_HOURS}. */
function sleepEngine(c: Context): MetricEngine {
  return wellnessEngine(c, 'sleepHours', (rows) => {
    const recent = windowOf(rows, c.asOf, RHR_RECENT_DAYS);
    const mean7 = mean(recent.map((r) => r.value));
    const latest = (recent[recent.length - 1] as { value: number }).value;
    return {
      key: mean7 >= SLEEP_TARGET_HOURS ? 'enough' : 'short',
      values: { latest, mean7: r1(mean7), target: SLEEP_TARGET_HOURS },
    };
  });
}

// --- performance -----------------------------------------------------------

/**
 * The VDOT on a day: the last step on or before it. The series starts at the
 * later of the first step and the first load, so a VDOT carried from before
 * any recorded run does not stretch the chart back over empty years.
 */
function vdotAt(c: Context): { start: string | null; at: (day: string) => number | null } {
  const first = c.vdotSteps[0]?.date ?? null;
  const start = first && c.loadStart && c.loadStart > first ? c.loadStart : first;
  return {
    start,
    at: (day) => {
      let v: number | null = null;
      for (const s of c.vdotSteps) {
        if (s.date > day) break;
        v = s.vdot;
      }
      return v;
    },
  };
}

function vdotEngine(c: Context): MetricEngine {
  const { start, at } = vdotAt(c);
  return {
    start,
    point: at,
    value: at,
    trend: at,
    empty: () => (at(c.asOf) === null ? 'noVdot' : null),
    status: (): MetricStatus => {
      const now = c.input.vdotNow;
      const vdot = at(c.asOf) as number;
      return now
        ? { key: now.freshness, values: { vdot: r1(vdot), ageDays: now.ageDays } }
        : { key: null, values: { vdot: r1(vdot) } };
    },
  };
}

/**
 * The race prediction: the value is the fused median (as on the predictions
 * page); the series and the change use the VDOT-equivalent time at each day's
 * VDOT (`predictRaceTimeSec`, the VDOT history's right axis), since fused
 * predictions are not kept per day.
 */
function racePredictionEngine(c: Context): MetricEngine {
  const pred = c.input.prediction;
  const { start, at } = vdotAt(c);
  const point = (day: string) => {
    const v = at(day);
    return pred && v !== null ? predictRaceTimeSec(v, pred.distanceM) : null;
  };
  return {
    start,
    point,
    value: (day) => (pred && day === c.asOf ? pred.medianSec : point(day)),
    trend: point,
    empty: () => (pred ? null : 'noPrediction'),
    status: () => {
      const p = pred as NonNullable<typeof pred>;
      return {
        key: p.confidence,
        values: {
          distanceM: p.distanceM,
          medianSec: p.medianSec,
          lowSec: p.lowSec,
          highSec: p.highSec,
        },
      };
    },
  };
}

function trainingPacesEngine(c: Context): MetricEngine {
  const { start, at } = vdotAt(c);
  const point = (day: string) => {
    const v = at(day);
    return v === null ? null : danielsPaces(v).threshold.secPerKm;
  };
  return {
    start,
    point,
    value: point,
    trend: point,
    empty: () => (at(c.asOf) === null ? 'noVdot' : null),
    status: () => {
      const vdot = at(c.asOf) as number;
      const paces = danielsPaces(vdot);
      const values = {
        vdot: r1(vdot),
        thresholdSecPerKm: round(paces.threshold.secPerKm, PACE_DECIMALS),
        easyFastSecPerKm: round(paces.easy.fast.secPerKm, PACE_DECIMALS),
        easySlowSecPerKm: round(paces.easy.slow.secPerKm, PACE_DECIMALS),
      };
      return { key: c.input.vdotNow?.source ?? null, values };
    },
  };
}

// --- history ---------------------------------------------------------------

/** Loads in the 7 days ending on `day`. */
function weekLoads(c: Context, day: string): DailyLoad[] {
  const from = addDays(day, -(METRIC_WEEK_DAYS - 1));
  return c.loads.filter((d) => d.date >= from && d.date <= day);
}

/**
 * Distance in the 7 days ending on each point (rolling, so the latest point
 * is never a part week). Status: the same 7 days' load against the 7 before,
 * with the guardrail's week-over-week cap (`MAX_WEEKLY_RAMP`). With `input.runDays` the distance is the runs' alone.
 */
function weeklyVolumeEngine(c: Context): MetricEngine {
  const distances: ReadonlyArray<{ date: string; distanceM: number }> = c.input.runDays ?? c.loads;
  const km = (day: string) => {
    const from = addDays(day, -(METRIC_WEEK_DAYS - 1));
    return (
      distances.reduce((s, d) => {
        const key = toDateKey(d.date);
        return key >= from && key <= day ? s + d.distanceM : s;
      }, 0) / 1000
    );
  };
  const tss = (day: string) => weekLoads(c, day).reduce((s, d) => s + d.tss, 0);
  return {
    start: c.loadStart,
    point: km,
    value: km,
    trend: km,
    empty: () => (c.loadStart ? null : 'noActivities'),
    status: () => {
      const prevDay = addDays(c.asOf, -METRIC_WEEK_DAYS);
      const now = { km: km(c.asOf), tss: tss(c.asOf) };
      const prev = { km: km(prevDay), tss: tss(prevDay) };
      const capPct = Math.round((MAX_WEEKLY_RAMP - 1) * 100);
      if (now.km === 0 && now.tss === 0) return { key: 'rest', values: { km: 0, capPct } };
      const values = defined({
        km: r1(now.km),
        previousKm: r1(prev.km),
        rampPct: prev.tss > 0 ? Math.round((now.tss / prev.tss - 1) * 100) : null,
        capPct,
      });
      const key = prev.tss > 0 && now.tss > prev.tss * MAX_WEEKLY_RAMP ? 'rampTooFast' : 'normal';
      return { key, values };
    },
  };
}

/** Easy / moderate / hard share of the 7 days ending on `day` (`zoneDistribution`'s rounding); null without time. */
function intensitySplit(c: Context, day: string) {
  const from = addDays(day, -(METRIC_WEEK_DAYS - 1));
  let easy = 0;
  let moderate = 0;
  let hard = 0;
  for (const d of c.input.intensity) {
    const key = toDateKey(d.date);
    if (key < from || key > day) continue;
    easy += d.easySec;
    moderate += d.moderateSec;
    hard += d.hardSec;
  }
  const total = easy + moderate + hard;
  if (total <= 0) return null;
  const pct = (x: number) => r1((100 * x) / total);
  return { easyPct: pct(easy), moderatePct: pct(moderate), hardPct: pct(hard) };
}

function intensityEngine(c: Context): MetricEngine {
  const days = c.input.intensity
    .map((d) => toDateKey(d.date))
    .filter((d) => d <= c.asOf)
    .sort();
  const at = (day: string) => intensitySplit(c, day)?.easyPct ?? null;
  return {
    start: days[0] ?? null,
    point: at,
    value: at,
    trend: at,
    empty: () => {
      if (days.length === 0) return 'noActivities';
      return at(c.asOf) === null ? 'noRecentActivities' : null;
    },
    status: () => {
      const s = intensitySplit(c, c.asOf) as NonNullable<ReturnType<typeof intensitySplit>>;
      return {
        // The 80/20 target the HR-zone chart uses.
        key: s.easyPct >= EASY_TARGET_PCT ? 'onTarget' : 'tooHard',
        values: { ...s, targetPct: EASY_TARGET_PCT },
      };
    },
  };
}

/** The current week streak (`streaks`): weeks in a row with an activity. */
function streakEngine(c: Context): MetricEngine {
  const at = (day: string) => streaks(c.loads, day).currentWeeks;
  return {
    start: c.loadStart,
    point: at,
    value: at,
    trend: at,
    empty: () => (c.loadStart ? null : 'noActivities'),
    status: () => {
      const s = streaks(c.loads, c.asOf);
      const thisWeek = weekStartOf(c.asOf);
      const key =
        s.currentWeeks === 0
          ? 'none'
          : s.currentWeeksStart &&
              addDays(s.currentWeeksStart, METRIC_WEEK_DAYS * (s.currentWeeks - 1)) === thisWeek
            ? 'active'
            : 'atRisk';
      return {
        key,
        values: {
          weeks: s.currentWeeks,
          days: s.currentDays,
          longestWeeks: s.longestWeeks,
          longestDays: s.longestDays,
          totalActiveDays: s.totalActiveDays,
        },
      };
    },
  };
}

const ENGINES: Readonly<Record<MetricId, (c: Context) => MetricEngine>> = {
  form: formEngine,
  fitness: fitnessEngine,
  fatigue: fatigueEngine,
  loadRatio: loadRatioEngine,
  restingHr: restingHrEngine,
  hrv: hrvEngine,
  sleep: sleepEngine,
  vdot: vdotEngine,
  racePrediction: racePredictionEngine,
  trainingPaces: trainingPacesEngine,
  weeklyVolume: weeklyVolumeEngine,
  intensity: intensityEngine,
  streak: streakEngine,
};

// --- assembling tiles and details ------------------------------------------

/**
 * Decimals a pace keeps until it is printed. A pace is rounded once, after the change to the runner's unit, as the pace
 * ladder does: whole seconds per km turned into miles can be a second off it.
 */
const PACE_DECIMALS = 6;

/** Decimals of a metric's value and its page's series. */
const valueDecimals = (def: MetricDefinition): number =>
  def.unit === 'secPerKm' ? PACE_DECIMALS : def.decimals;

/** A point rounded to `decimals`, null before the metric's first data. */
function pointOf(e: MetricEngine, day: string, decimals: number): MetricSeriesPoint {
  const v = e.start !== null && day >= e.start ? e.point(day) : null;
  return { date: day, value: v === null ? null : round(v, decimals) };
}

/** The point days ending on `asOf`, oldest first: daily, or 7 days apart. */
function pointDays(cadence: MetricCadence, from: string, asOf: string): string[] {
  if (cadence === 'daily') return from > asOf ? [] : eachDay(from, asOf);
  const out: string[] = [];
  for (let day = asOf; day >= from; day = addDays(day, -METRIC_WEEK_DAYS)) out.unshift(day);
  return out;
}

function sparklineOf(def: MetricDefinition, e: MetricEngine, asOf: string): MetricSeriesPoint[] {
  const span =
    def.cadence === 'daily'
      ? METRIC_SPARKLINE_DAILY_POINTS - 1
      : METRIC_WEEK_DAYS * (METRIC_SPARKLINE_WEEKLY_POINTS - 1);
  return pointDays(def.cadence, addDays(asOf, -span), asOf).map((d) => pointOf(e, d, def.decimals));
}

export const changeDirectionOf = (delta: number): MetricChange['direction'] =>
  delta > 0 ? 'up' : delta < 0 ? 'down' : 'flat';

function changeOf(def: MetricDefinition, e: MetricEngine, asOf: string): MetricChange | null {
  const earlier = addDays(asOf, -def.changeDays);
  if (e.start === null || earlier < e.start) return null;
  const toRaw = e.trend(asOf);
  const fromRaw = e.trend(earlier);
  if (toRaw === null || fromRaw === null) return null;
  const delta = round(round(toRaw, def.decimals) - round(fromRaw, def.decimals), def.decimals);
  return {
    days: def.changeDays,
    from: round(fromRaw, valueDecimals(def)),
    to: round(toRaw, valueDecimals(def)),
    delta,
    direction: changeDirectionOf(delta),
  };
}

function tileOf(def: MetricDefinition, e: MetricEngine, c: Context): MetricTile {
  const emptyReason = e.empty();
  const base = {
    id: def.id,
    group: def.group,
    unit: def.unit,
    cadence: def.cadence,
    sparkline: sparklineOf(def, e, c.asOf),
  };
  if (emptyReason) {
    return { ...base, value: null, statusKey: null, tone: 'neutral', change: null, emptyReason };
  }
  const v = e.value(c.asOf);
  const statusKey = e.status().key;
  return {
    ...base,
    value: v === null ? null : round(v, valueDecimals(def)),
    statusKey,
    tone: metricTone(def.id, statusKey),
    change: changeOf(def, e, c.asOf),
    emptyReason: null,
  };
}

/** Every catalogue metric's tile as of `asOf` (YYYY-MM-DD or ISO), in catalogue order. */
export function metricTiles(input: MetricInput, asOf: string): MetricTiles {
  const c = context(input, asOf);
  return {
    asOf: c.asOf,
    tiles: METRIC_CATALOGUE.map((def) => tileOf(def, ENGINES[def.id](c), c)),
  };
}

/** One metric's detail as of `asOf` over `range`: series, headline, explanation, Methods anchor, related ids. */
export function metricDetail(
  id: MetricId,
  range: MetricRange,
  input: MetricInput,
  asOf: string,
): MetricDetail {
  const def = metricDefinition(id);
  const c = context(input, asOf);
  const e = ENGINES[id](c);
  const headline = tileOf(def, e, c);
  let from: string | null = null;
  if (e.start !== null) {
    const rangeStart = range === 'all' ? e.start : addDays(c.asOf, -(METRIC_RANGE_DAYS[range] - 1));
    from = daysBetween(e.start, rangeStart) > 0 ? rangeStart : e.start;
  }
  const series =
    from === null
      ? []
      : pointDays(def.cadence, from, c.asOf).map((d) => pointOf(e, d, valueDecimals(def)));
  const status = headline.emptyReason ? null : e.status();
  return {
    id,
    range,
    asOf: c.asOf,
    cadence: def.cadence,
    from: series[0]?.date ?? null,
    series,
    headline,
    explanationKey: status?.key ? `${id}.${status.key}` : null,
    explanationValues: status?.values ?? {},
    methodKey: id,
    methodValues: { ...METRIC_METHOD_VALUES[id] },
    methodsAnchor: def.methodsAnchor,
    related: [...def.related],
  };
}

/** A detail's "How Stride works it out" sentence, its numbers filled in (NAV-004). */
export function metricMethodText(detail: Pick<MetricDetail, 'methodKey' | 'methodValues'>): string {
  return renderMetricText(METRIC_METHODS[detail.methodKey], detail.methodValues);
}
