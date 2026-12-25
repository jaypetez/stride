/**
 * Readiness v2: five separate signals, each against the runner's own normal
 * band, joined by plain rules instead of a score. It can only keep or ease
 * training, never add to it. `readiness` (v1) is unchanged.
 *
 * Method, sources and evidence: docs/science/daniels.md#readiness. General
 * information, not medical advice.
 */
import type { AcwrFlag, ReadinessLevel, RhrTrend, WellnessDay } from '@stride/schemas';
import { addDays, toDateKey } from './dates';
import {
  isLowReadiness,
  RHR_BASELINE_DAYS,
  RHR_MIN_BASELINE_READINGS,
  RHR_RECENT_DAYS,
  readiness,
  restingHrTrend,
} from './readiness';
import { clamp, mean } from './util';

// --- Constants ---

/** Engineering default: HRV and sleep need this many nights in the 30-day baseline before Stride calls a band normal. */
export const RECOVERY_MIN_BASELINE_NIGHTS = 14;
/** The 7-day means need at least this many nights (Plews et al. 2014, for HRV; applied to sleep too). */
export const RECOVERY_MIN_RECENT_NIGHTS = 3;
/** Engineering default: the HRV band is this many baseline SDs of ln(RMSSD) either side of the mean. */
export const HRV_LN_BAND_SD = 1;
/** Engineering default: floor for the ln(RMSSD) SD (about 5%), so a very steady baseline does not flag noise. */
export const HRV_LN_SD_FLOOR = 0.05;
/** Engineering default: the sleep band is this many baseline SDs either side of the mean night. */
export const SLEEP_BAND_SD = 1.5;
/** Engineering default: the sleep band is never narrower than this many minutes either side. */
export const SLEEP_MIN_MARGIN_MIN = 45;
/** Engineering default: a normal week of load is judged over up to this many weeks before the last 7 days. */
export const LOAD_BASELINE_WEEKS = 6;
/** Engineering default: the load signal needs at least this many full weeks of history. */
export const LOAD_MIN_BASELINE_WEEKS = 4;
/** Engineering default: a week of load is normal within at least this share of the mean week. */
export const LOAD_MIN_MARGIN_SHARE = 0.2;
/** Engineering default: a week of load is normal within at least this many points (about an easy hour). */
export const LOAD_MIN_MARGIN = 50;
/** Engineering default: days of earlier self-reports that make the runner's usual answers. */
export const SELF_REPORT_BASELINE_DAYS = 30;
/** Engineering default: earlier self-reports needed before the runner's own usual answers replace the middle ones. */
export const SELF_REPORT_MIN_BASELINE = 7;
/** Engineering default: upper edge of normal until then, points of 12 (three middle answers). */
export const SELF_REPORT_DEFAULT_HIGH = 6;
/** Engineering default: the self-report band is never narrower than this many points. */
export const SELF_REPORT_MIN_MARGIN = 2;
/** Engineering default: a total this bad eases today on its own (three "bad" answers). */
export const SELF_REPORT_CLEAR_TOTAL = 9;
/** Engineering default: this many signals outside their band ease today. */
export const READINESS_EASE_SIGNALS = 2;
/** Engineering default: signals with data needed before Stride says "ready". */
export const READINESS_MIN_JUDGED = 2;

// --- Types ---

/** One day's recovery readings; any may be missing. */
export interface RecoveryDay {
  date: string;
  /** Resting heart rate, bpm. */
  restingHr?: number | null;
  /** Overnight HRV (RMSSD), ms. */
  hrvMs?: number | null;
  /** Hours slept in the night that ended on `date`. */
  sleepHours?: number | null;
}

/** The 10-second morning self-report, each answer 1-5. */
export interface SelfReport {
  date: string;
  /** 1 = none at all, 5 = full of energy. */
  energy: number;
  /** 1 = none, 5 = very sore. */
  soreness: number;
  /** 1 = calm, 5 = very stressed. */
  stress: number;
}

/** One day's TOTAL training load (every sport). Days left out count as 0. */
export interface LoadDay {
  date: string;
  load: number;
}

export type ReadinessSignalId = 'resting_hr' | 'hrv' | 'sleep' | 'load' | 'self_report';
/** `strained` = outside the runner's normal band on the side that asks for care. */
export type ReadinessSignalStatus = 'normal' | 'strained' | 'no_data';

export interface ReadinessSignal {
  id: ReadinessSignalId;
  status: ReadinessSignalStatus;
  /** The status in words: "Normal", "Raised", "Not enough data yet"... */
  word: string;
  /** bpm, ms, hours, load points or self-report points (0-12); null without data. */
  value: number | null;
  /** The runner's normal band, in the same unit; null until it is known. */
  bandLow: number | null;
  bandHigh: number | null;
  /** Where `value` lies in the band: 0 = lower edge, 1 = upper edge (held at the edges). */
  position: number | null;
  /** Baseline readings (days, weeks of load, or earlier self-reports) and how many are needed. */
  readings: number;
  needed: number;
  /** One plain sentence. */
  sentence: string;
}

/** `ready`: go as planned. `watch`: keep the session, listen to your body. `ease`: go easier today. */
export type ReadinessVerdict = 'ready' | 'watch' | 'ease' | 'unknown';
/** The rule that gave the verdict, in the order they are tried. */
export type ReadinessRule =
  | 'illness'
  | 'self_report'
  | 'several_signals'
  | 'resting_hr'
  | 'form_and_load'
  | 'one_signal'
  | 'no_reading_today'
  | 'all_normal'
  | 'not_enough_data';
/** The illness check-in's answer (same words as `classifyIllness`). */
export type ReadinessIllness = 'none' | 'above_neck' | 'systemic' | 'cardiac';

export interface ReadinessV2 {
  asOf: string;
  verdict: ReadinessVerdict;
  /** What the plan rules read: ready = high, watch = moderate, ease = low (defer or ease), unknown. */
  level: ReadinessLevel;
  rule: ReadinessRule;
  headline: string;
  /** Why, most important first. */
  reasons: string[];
  /** Always all five, in display order. */
  signals: ReadinessSignal[];
  /** Signals with enough data to judge. */
  judged: number;
  /** Signals outside their band. */
  strained: number;
  /**
   * `readiness` (v1) is low too: a raised resting HR, or a poor form together with a high load
   * ratio. The day always eases, and a suggested run gets v1's shortest one.
   */
  backOff: boolean;
}

/** Form (TSB) and the load ratio (ACWR) on `asOf`, from total load, as `readiness` (v1) reads them. */
export interface ReadinessForm {
  tsb?: number;
  acwrFlag?: AcwrFlag;
}

export interface ReadinessV2Input {
  asOf: string;
  days: readonly RecoveryDay[];
  /** Total load per day, every sport. Only days before `asOf` are read. */
  loads: readonly LoadDay[];
  selfReports?: readonly SelfReport[];
  illness?: ReadinessIllness;
  form?: ReadinessForm;
}

// --- Helpers ---

const NO_DATA_WORD = 'Not enough data yet';
const NO_READING_TODAY =
  "Stride has no resting heart rate, HRV or sleep from today. Your readiness updates when today's data comes in.";
const r1 = (x: number): number => Number(x.toFixed(1));
const r2 = (x: number): number => Number(x.toFixed(2));
const popSd = (xs: number[], m: number): number => Math.sqrt(mean(xs.map((x) => (x - m) ** 2)));
const plural = (n: number, one: string): string => `${n} ${one}${n === 1 ? '' : 's'}`;

/** 6.67 -> "6 h 40 min". */
function hoursText(hours: number): string {
  const min = Math.round(hours * 60);
  return `${Math.floor(min / 60)} h ${min % 60} min`;
}

function noData(
  id: ReadinessSignalId,
  sentence: string,
  readings: number,
  needed: number,
  value: number | null = null,
  word = NO_DATA_WORD,
): ReadinessSignal {
  return {
    id,
    status: 'no_data',
    word,
    value,
    bandLow: null,
    bandHigh: null,
    position: null,
    readings,
    needed,
    sentence,
  };
}

/** `value`'s place in the band, 0-1. */
function positionIn(value: number, low: number, high: number): number {
  return high > low ? r2(clamp((value - low) / (high - low), 0, 1)) : 0.5;
}

/** Positive readings of one field by date (last entry of a date wins), ascending. */
function readingsOf(
  days: readonly RecoveryDay[],
  pick: (d: RecoveryDay) => number | null | undefined,
): Array<{ date: string; value: number }> {
  const byDate = new Map<string, number>();
  for (const d of days) {
    const v = pick(d);
    if (v !== null && v !== undefined && v > 0) byDate.set(toDateKey(d.date), v);
  }
  return [...byDate.entries()]
    .map(([date, value]) => ({ date, value }))
    .sort((a, b) => (a.date < b.date ? -1 : 1));
}

/** The last 7 days, and the 30 days before them: a bad week never drags its own baseline. */
function windows(rows: Array<{ date: string; value: number }>, asOf: string) {
  const recentStart = addDays(asOf, -(RHR_RECENT_DAYS - 1));
  const baseStart = addDays(recentStart, -RHR_BASELINE_DAYS);
  return {
    recent: rows.filter((r) => r.date >= recentStart && r.date <= asOf),
    base: rows.filter((r) => r.date >= baseStart && r.date < recentStart).map((r) => r.value),
  };
}

// --- Signals ---

function rhrTrend(days: readonly RecoveryDay[], asOf: string): RhrTrend {
  const wellness: WellnessDay[] = readingsOf(days, (d) => d.restingHr).map((r) => ({
    date: r.date,
    restingHr: r.value,
  }));
  return restingHrTrend(wellness, asOf);
}

function restingHrSignal(t: RhrTrend): ReadinessSignal {
  if (t.flag === 'insufficient_data' || t.bandLow === null || t.bandHigh === null) {
    return noData('resting_hr', t.reason, t.baselineCount, RHR_MIN_BASELINE_READINGS, t.latest);
  }
  // The number that decided: the latest reading, or the 7-day mean when only that is raised.
  const byMean = t.flag === 'elevated' && (t.latest as number) <= t.bandHigh;
  const value = byMean ? (t.mean7 as number) : (t.latest as number);
  return {
    id: 'resting_hr',
    status: t.flag === 'elevated' ? 'strained' : 'normal',
    word: t.flag === 'elevated' ? 'Raised' : 'Normal',
    value,
    bandLow: t.bandLow,
    bandHigh: t.bandHigh,
    position: positionIn(value, t.bandLow, t.bandHigh),
    readings: t.baselineCount,
    needed: RHR_MIN_BASELINE_READINGS,
    sentence: t.reason,
  };
}

function hrvSignal(days: readonly RecoveryDay[], asOf: string): ReadinessSignal {
  const { recent, base } = windows(
    readingsOf(days, (d) => d.hrvMs),
    asOf,
  );
  const need = RECOVERY_MIN_BASELINE_NIGHTS;
  if (recent.length < RECOVERY_MIN_RECENT_NIGHTS) {
    const s = `HRV needs ${RECOVERY_MIN_RECENT_NIGHTS} nights in the last ${RHR_RECENT_DAYS} days; there ${recent.length === 1 ? 'is' : 'are'} ${recent.length} so far.`;
    return noData('hrv', s, base.length, need);
  }
  // RMSSD is skewed, so averages and spread are taken on its logarithm.
  const now = mean(recent.map((r) => Math.log(r.value)));
  const value = r1(Math.exp(now));
  if (base.length < need) {
    const s = `Stride is still learning your normal HRV: ${plural(base.length, 'night')} of the ${need} it needs.`;
    return noData('hrv', s, base.length, need, value);
  }
  const logs = base.map((v) => Math.log(v));
  const centre = mean(logs);
  const margin = HRV_LN_BAND_SD * Math.max(popSd(logs, centre), HRV_LN_SD_FLOOR);
  const low = centre - margin;
  const high = centre + margin;
  const strained = now < low;
  const band = `${Math.exp(low).toFixed(0)}-${Math.exp(high).toFixed(0)} ms`;
  const ms = `${Math.exp(now).toFixed(0)} ms`;
  return {
    id: 'hrv',
    status: strained ? 'strained' : 'normal',
    word: strained ? 'Low' : now > high ? 'Above normal' : 'Normal',
    value,
    bandLow: r1(Math.exp(low)),
    bandHigh: r1(Math.exp(high)),
    position: positionIn(now, low, high),
    readings: base.length,
    needed: need,
    sentence: strained
      ? `Your 7-day HRV of ${ms} is below your normal range of ${band}, a possible sign of stress or incomplete recovery.`
      : now > high
        ? `Your 7-day HRV of ${ms} is above your normal range of ${band}. That does not ask for a change.`
        : `Your 7-day HRV of ${ms} is within your normal range of ${band}.`,
  };
}

function sleepSignal(days: readonly RecoveryDay[], asOf: string): ReadinessSignal {
  const { recent, base } = windows(
    readingsOf(days, (d) => d.sleepHours),
    asOf,
  );
  const need = RECOVERY_MIN_BASELINE_NIGHTS;
  const last = recent.find((r) => r.date === asOf)?.value ?? null;
  const week =
    recent.length >= RECOVERY_MIN_RECENT_NIGHTS ? mean(recent.map((r) => r.value)) : null;
  if (last === null && week === null) {
    return noData('sleep', "Last night's sleep is not in yet.", base.length, need);
  }
  if (base.length < need) {
    const s = `Stride is still learning your normal sleep: ${plural(base.length, 'night')} of the ${need} it needs.`;
    return noData('sleep', s, base.length, need, last === null ? null : r2(last));
  }
  const centre = mean(base);
  const margin = Math.max(SLEEP_BAND_SD * popSd(base, centre), SLEEP_MIN_MARGIN_MIN / 60);
  const low = Math.max(0, centre - margin);
  const high = centre + margin;
  const lastShort = last !== null && last < low;
  const weekShort = week !== null && week < low;
  const strained = lastShort || weekShort;
  // The number that decided: last night, unless only the week is short or last night is missing.
  const byWeek = last === null || (weekShort && !lastShort);
  const value = byWeek ? (week as number) : (last as number);
  const band = `${hoursText(low)} to ${hoursText(high)}`;
  const what = byWeek
    ? `You slept ${hoursText(value)} a night over the last ${RHR_RECENT_DAYS} days`
    : `You slept ${hoursText(value)} last night`;
  const verdict = strained
    ? `less than your normal ${band}`
    : value > high
      ? `more than your normal ${band}`
      : `within your normal ${band}`;
  return {
    id: 'sleep',
    status: strained ? 'strained' : 'normal',
    word: strained ? 'Short' : value > high ? 'Longer than usual' : 'Normal',
    value: r2(value),
    bandLow: r2(low),
    bandHigh: r2(high),
    position: positionIn(value, low, high),
    readings: base.length,
    needed: need,
    sentence: `${what}, ${verdict}.`,
  };
}

/**
 * The last 7 finished days of total load against the runner's own earlier
 * weeks. The only load input: form (TSB) and the load ratio (ACWR) are other
 * views of the same series, so neither is read.
 */
function loadSignal(loads: readonly LoadDay[], asOf: string): ReadinessSignal {
  const byDate = new Map<string, number>();
  let first: string | null = null;
  for (const l of loads) {
    const d = toDateKey(l.date);
    if (d >= asOf || !(l.load > 0)) continue;
    byDate.set(d, (byDate.get(d) ?? 0) + l.load);
    if (first === null || d < first) first = d;
  }
  /** Load of the 7 days ending `7 * k + 1` days before asOf (k = 0: the last 7 days). */
  const week = (k: number): number => {
    let sum = 0;
    for (let i = 1; i <= 7; i++) sum += byDate.get(addDays(asOf, -(7 * k + i))) ?? 0;
    return sum;
  };
  const weeks: number[] = [];
  for (let k = 1; k <= LOAD_BASELINE_WEEKS; k++) {
    if (first !== null && first <= addDays(asOf, -7 * (k + 1))) weeks.push(week(k));
  }
  const now = week(0);
  const need = LOAD_MIN_BASELINE_WEEKS;
  if (weeks.length < need) {
    const s = `Stride is still learning your normal week of training: ${plural(weeks.length, 'full week')} of the ${need} it needs.`;
    return noData('load', s, weeks.length, need, first === null ? null : r1(now));
  }
  const centre = mean(weeks);
  const margin = Math.max(popSd(weeks, centre), LOAD_MIN_MARGIN_SHARE * centre, LOAD_MIN_MARGIN);
  const low = Math.max(0, centre - margin);
  const high = centre + margin;
  const strained = now > high;
  const band = `${low.toFixed(0)}-${high.toFixed(0)}`;
  const what = `Your training load over the last 7 days is ${now.toFixed(0)}`;
  return {
    id: 'load',
    status: strained ? 'strained' : 'normal',
    word: strained ? 'High' : now < low ? 'Lighter than usual' : 'Normal',
    value: r1(now),
    bandLow: r1(low),
    bandHigh: r1(high),
    position: positionIn(now, low, high),
    readings: weeks.length,
    needed: need,
    sentence: strained
      ? `${what}, above your normal week of ${band}.`
      : now < low
        ? `${what}, below your normal week of ${band}.`
        : `${what}, within your normal week of ${band}.`,
  };
}

/** 0 (best) to 12 (worst): the three answers on one scale. */
export function selfReportStrain(r: SelfReport): number {
  const answer = (x: number) => clamp(Math.round(x), 1, 5);
  return 5 - answer(r.energy) + (answer(r.soreness) - 1) + (answer(r.stress) - 1);
}

/** True when the answers alone ask for an easier day: no energy, very sore, or bad all round. */
export function selfReportIsClear(r: SelfReport): boolean {
  return r.energy <= 1 || r.soreness >= 5 || selfReportStrain(r) >= SELF_REPORT_CLEAR_TOTAL;
}

function selfReportSignal(
  reports: readonly SelfReport[],
  asOf: string,
): { signal: ReadinessSignal; clear: boolean } {
  const byDate = new Map<string, SelfReport>();
  for (const r of reports) byDate.set(toDateKey(r.date), r);
  const from = addDays(asOf, -SELF_REPORT_BASELINE_DAYS);
  const base = [...byDate.entries()]
    .filter(([d]) => d >= from && d < asOf)
    .map(([, r]) => selfReportStrain(r));
  const need = SELF_REPORT_MIN_BASELINE;
  const today = byDate.get(asOf);
  if (!today) {
    const s = 'You have not said how you feel today. It is optional and takes 10 seconds.';
    return {
      signal: noData('self_report', s, base.length, need, null, 'Not answered'),
      clear: false,
    };
  }
  const own = base.length >= need;
  const centre = mean(base);
  const margin = Math.max(popSd(base, centre), SELF_REPORT_MIN_MARGIN);
  const low = own ? Math.max(0, centre - margin) : 0;
  const high = own ? centre + margin : SELF_REPORT_DEFAULT_HIGH;
  const value = selfReportStrain(today);
  const clear = selfReportIsClear(today);
  const strained = clear || value > high;
  const answers = `energy ${today.energy} of 5, soreness ${today.soreness} of 5, stress ${today.stress} of 5`;
  return {
    clear,
    signal: {
      id: 'self_report',
      status: strained ? 'strained' : 'normal',
      word: clear ? 'Run down' : strained ? (own ? 'Worse than usual' : 'Below par') : 'Normal',
      value,
      bandLow: r1(low),
      bandHigh: r1(high),
      position: positionIn(value, low, high),
      readings: base.length,
      needed: need,
      sentence: clear
        ? `You feel run down today: ${answers}.`
        : strained
          ? `You feel ${own ? 'worse than you usually do' : 'below par'} today: ${answers}.`
          : `You feel ${own ? 'about as usual' : 'fine'} today: ${answers}.`,
    },
  };
}

// --- The rules ---

const LEVEL: Record<ReadinessVerdict, ReadinessLevel> = {
  ready: 'high',
  watch: 'moderate',
  ease: 'low',
  unknown: 'unknown',
};

const ILLNESS_HEADLINE: Record<Exclude<ReadinessIllness, 'none'>, string> = {
  above_neck: 'You have a cold. Easy running at most today.',
  systemic: 'You are ill. Rest until you are better.',
  cardiac: 'Do not train today. These symptoms need a clinician first.',
};

/** Measured on `asOf` itself; a night's sleep and HRV carry the date the night ended. */
function measuredOn(days: readonly RecoveryDay[], asOf: string): boolean {
  return [
    readingsOf(days, (d) => d.restingHr),
    readingsOf(days, (d) => d.hrvMs),
    readingsOf(days, (d) => d.sleepHours),
  ].some((readings) => readings.some((r) => r.date === asOf));
}

/**
 * Readiness v2 as of `asOf`. The first rule that applies decides:
 *
 * 1. Any illness reported: ease (the illness rules decide the session).
 * 2. The self-report alone is clearly bad ({@link selfReportIsClear}): ease.
 * 3. {@link READINESS_EASE_SIGNALS} or more signals outside their band: ease.
 * 4. `readiness` (v1) is low: ease, so v2 is never less careful than v1. By v1's own limits that is
 *    a raised resting HR on its own (it can be a sign of illness), or with a normal resting HR a
 *    poor form (TSB) together with a high load ratio (ACWR). Either of those two alone is not enough.
 * 5. Exactly one other signal: watch. The session stays; one odd reading is often noise.
 * 6. Nothing outside, but the resting HR, HRV or sleep that says so is all from earlier days: unknown.
 *    Old readings can still ask for care (rules 3 to 5), they never give the all-clear.
 * 7. Nothing outside, {@link READINESS_MIN_JUDGED} signals judged and one of them not load: ready.
 *    Without any known resting HR, HRV or sleep (no wearable), how the runner feels is enough.
 * 8. Else unknown: the plan stays as it is.
 */
export function readinessV2(input: ReadinessV2Input): ReadinessV2 {
  const asOf = toDateKey(input.asOf);
  const self = selfReportSignal(input.selfReports ?? [], asOf);
  const trend = rhrTrend(input.days, asOf);
  const v1 = readiness({ rhr: trend, tsb: input.form?.tsb, acwrFlag: input.form?.acwrFlag });
  const backOff = isLowReadiness(v1);
  const signals = [
    restingHrSignal(trend),
    hrvSignal(input.days, asOf),
    sleepSignal(input.days, asOf),
    loadSignal(input.loads, asOf),
    self.signal,
  ];
  const judged = signals.filter((s) => s.status !== 'no_data');
  const strained = signals.filter((s) => s.status === 'strained');
  const illness = input.illness ?? 'none';

  const result = (
    verdict: ReadinessVerdict,
    rule: ReadinessRule,
    headline: string,
    why: ReadinessSignal[],
    first: string[] = [],
  ): ReadinessV2 => ({
    asOf,
    verdict,
    level: LEVEL[verdict],
    rule,
    headline,
    reasons: [...first, ...why.map((s) => s.sentence)],
    signals,
    judged: judged.length,
    strained: strained.length,
    backOff,
  });

  if (illness !== 'none') return result('ease', 'illness', ILLNESS_HEADLINE[illness], strained);
  if (self.clear) {
    const rest = strained.filter((s) => s.id !== 'self_report');
    return result('ease', 'self_report', 'You feel run down. Take it easy today.', [
      self.signal,
      ...rest,
    ]);
  }
  if (strained.length >= READINESS_EASE_SIGNALS) {
    const headline = `${strained.length} signals are outside your normal range. Take it easy today.`;
    return result('ease', 'several_signals', headline, strained);
  }
  if (trend.flag === 'elevated') {
    const headline = 'Your resting heart rate is clearly raised. Take it easy today.';
    return result('ease', 'resting_hr', headline, strained);
  }
  if (backOff) {
    const headline = 'Your form and your load ratio are both poor. Take it easy today.';
    // v1's sentences for the two; its first one is about the (normal) resting HR.
    return result('ease', 'form_and_load', headline, strained, v1.reasons.slice(1));
  }
  if (strained.length === 1) {
    const headline =
      'One signal is outside your normal range. Keep your plan, and ease off if it feels hard.';
    return result('watch', 'one_signal', headline, strained);
  }
  if (judged.length >= READINESS_MIN_JUDGED && judged.some((s) => s.id !== 'load')) {
    const body = judged.some((s) => s.id !== 'load' && s.id !== 'self_report');
    if (body && !measuredOn(input.days, asOf)) {
      const headline = 'No reading from today yet. Your plan stays as it is.';
      return result('unknown', 'no_reading_today', headline, [], [NO_READING_TODAY]);
    }
    return result('ready', 'all_normal', 'Your signals look normal. Train as planned.', judged);
  }
  return result(
    'unknown',
    'not_enough_data',
    'Not enough data yet to judge your readiness. Your plan stays as it is.',
    signals.filter((s) => s.status === 'no_data'),
  );
}
