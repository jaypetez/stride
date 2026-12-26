/**
 * Week templates (PLAN-021): where the long run (L), the quality sessions
 * (Q1, Q2, Q3), the easy days (E, E+strides) and the rest days fall in a
 * week, given the athlete's availability ({@link PlanPreferences}).
 *
 * The template decides **slots**, not workouts: later planners fill them from
 * the workout library. The preferences name weekdays, 1 = Monday ... 7 =
 * Sunday; the template's days are plan days, 1 ... 7 from the plan's first
 * weekday (`firstWeekday`, #1162: a plan for a Saturday race starts on Sundays),
 * and the template repeats week after week, so every spacing rule
 * is checked cyclically (day 7 is followed by next week's day 1).
 *
 * Sources: J. Daniels, *Daniels' Running Formula*, 4th ed. (DRF4) ch. 10 and
 * 16 for Q days and strides; the PLAN-013 spacing rules (Stanley et al. 2013,
 * Sports Med 43:1259-77) for the gaps between hard days. Pure and
 * deterministic: an exhaustive search over the 7-day week, no clock, no
 * randomness.
 */
import {
  type DanielsPhase,
  PlanPreferences,
  type PlanPreferencesInput,
  type RaceDistance,
} from '@stride/schemas';
import { MIN_REST_DAYS } from './guardrail';

/** What a day of the template holds. */
export type WeekSlotKind = 'L' | 'Q1' | 'Q2' | 'Q3' | 'E' | 'E+strides' | 'rest';

/** Strides on an E day: 6–8 × 15–20 s (DRF4 ch. 10, 16). */
export const STRIDES = { repsMin: 6, repsMax: 8, secMin: 15, secMax: 20 } as const;
/** E days with strides each week, once strides are due (DRF4 ch. 10, 16: "at least two"). */
export const STRIDES_DAYS_PER_WEEK = 2;
/** Strides start in this week of phase I (DRF4 ch. 10); every later phase has them. */
export const STRIDES_FROM_PHASE_I_WEEK = 4;
/** An E day is at least this long, or it is a day off (DRF4 ch. 10). */
export const E_DAY_MIN_MINUTES = 30;
/** Daniels' 2Q marathon programme (DRF4 ch. 16): at most two Q sessions a week. */
export const MARATHON_MAX_QUALITY = 2;

/** One day of a week template. */
export interface WeekTemplateDay {
  /** 1 ... 7 from the plan's first weekday (`firstWeekday`; Monday by default). */
  day: number;
  slot: WeekSlotKind;
  /** E and E+strides days: the shortest worthwhile run ({@link E_DAY_MIN_MINUTES}). */
  minMinutes?: number;
  /** E+strides days: the strides prescription ({@link STRIDES}). */
  strides?: typeof STRIDES;
}

/**
 * What had to give when the preferences could not all be met, in the
 * documented relaxation order: `rest` (the run/rest layout: fewer run days
 * than asked, or the long run or a quality session moved off the requested
 * day) > `strides` > `Q3` > `Q2`. `Q1` is a last resort, only when fewer than
 * two days are left to run on.
 */
export type WeekTemplateRelaxation = 'rest' | 'strides' | 'Q3' | 'Q2' | 'Q1';

/** The order relaxations are applied in, and the order `warnings` is sorted in. */
export const RELAXATION_ORDER: readonly WeekTemplateRelaxation[] = [
  'rest',
  'strides',
  'Q3',
  'Q2',
  'Q1',
];

export interface WeekTemplateWarning {
  relaxed: WeekTemplateRelaxation;
  message: string;
}

export interface WeekTemplate {
  /** Seven days, the plan's first weekday first. */
  days: WeekTemplateDay[];
  /** Days with a run (L, Q or E). */
  runDays: number;
  /** Q sessions the preferences call for ({@link qualityCountForRunDays}). */
  targetQuality: number;
  /** Q sessions placed (Q1..Qn). */
  quality: number;
  /** Whether strides are due this week. */
  stridesDue: boolean;
  /** What was relaxed, in {@link RELAXATION_ORDER}. Empty when everything fit. */
  warnings: WeekTemplateWarning[];
}

/** Options for {@link weekTemplate}. */
export interface WeekTemplateOptions {
  /** 1-based week within the Daniels phase; strides start in phase I week 4. Default 1. */
  phaseWeek?: number;
  /** The weekday (1 = Monday ... 7 = Sunday) the plan's weeks start on. Default 1. */
  firstWeekday?: number;
}

/** The plan day (1 ... 7) a weekday falls on when plan weeks start on `firstWeekday`. */
export function planDayOfWeekday(weekday: number, firstWeekday: number): number {
  return ((weekday - firstWeekday + 7) % 7) + 1;
}

/** The weekday (1 = Monday ... 7 = Sunday) of a plan day when plan weeks start on `firstWeekday`. */
export function weekdayOfPlanDay(day: number, firstWeekday: number): number {
  return ((day + firstWeekday - 2) % 7) + 1;
}

/**
 * Q sessions per week by running days (science §2 [default]): 1 for <= 3
 * runs, 2 for 4–6, 3 only for 7. A marathon caps at 2 (Daniels' 2Q programme,
 * DRF4 ch. 16).
 */
export function qualityCountForRunDays(runDays: number, distance?: RaceDistance): number {
  const n = runDays <= 3 ? 1 : runDays <= 6 ? 2 : 3;
  return distance === 'marathon' ? Math.min(n, MARATHON_MAX_QUALITY) : n;
}

/** Strides are due from week {@link STRIDES_FROM_PHASE_I_WEEK} of phase I and in every later phase. */
export function stridesDue(phase: DanielsPhase, phaseWeek = 1): boolean {
  return phase !== 'I' || phaseWeek >= STRIDES_FROM_PHASE_I_WEEK;
}

const isQ = (k: WeekSlotKind) => k === 'Q1' || k === 'Q2' || k === 'Q3';
const isRun = (k: WeekSlotKind) => k !== 'rest';
/** The day after `d`, wrapping day 7 onto next week's day 1. */
const nextDay = (d: number) => (d % 7) + 1;

/**
 * The PLAN-013 spacing rules a template must meet, checked cyclically:
 * no two Q sessions on consecutive days (>= 48 h between I/R sessions, and the
 * template does not know which Q is I or R), and no long run the day after a
 * Q. Daniels' back-to-back Q pair is a race-week pattern only (PLAN-013), so a
 * template never uses it. Returns one message per broken rule; empty is valid.
 */
export function templateSpacingViolations(days: readonly WeekTemplateDay[]): string[] {
  const byDay = new Map(days.map((d) => [d.day, d.slot]));
  const out: string[] = [];
  for (let d = 1; d <= 7; d++) {
    const here = byDay.get(d) ?? 'rest';
    if (!isQ(here)) continue;
    const next = byDay.get(nextDay(d)) ?? 'rest';
    if (isQ(next)) out.push(`${here} on day ${d} is followed by ${next} on day ${nextDay(d)}`);
    if (next === 'L') out.push(`${here} on day ${d} is followed by the long run`);
  }
  return out;
}

const bit = (d: number) => 1 << (d - 1);
const has = (mask: number, d: number) => (mask & bit(d)) !== 0;
function popcount(mask: number): number {
  let n = 0;
  for (let m = mask; m; m &= m - 1) n++;
  return n;
}
function daysOf(mask: number): number[] {
  const out: number[] = [];
  for (let d = 1; d <= 7; d++) if (has(mask, d)) out.push(d);
  return out;
}

/** The smallest cyclic gap (in days) between the given sorted days; 7 for one day or none. */
function minCyclicGap(days: readonly number[]): number {
  if (days.length < 2) return 7;
  let min = 7;
  for (let i = 0; i < days.length; i++) {
    const a = days[i] as number;
    const b = i + 1 < days.length ? (days[i + 1] as number) : (days[0] as number) + 7;
    min = Math.min(min, b - a);
  }
  return min;
}

/** Q days are legal: no Q the day before another Q or the long run (cyclic). */
function spacingOk(qMask: number, longDay: number): boolean {
  for (const d of daysOf(qMask)) {
    const n = nextDay(d);
    if (has(qMask, n) || n === longDay) return false;
  }
  return true;
}

interface Layout {
  runMask: number;
  longDay: number;
  qMask: number;
  score: number[];
}

/** Lexicographic: larger is better. */
function better(a: number[], b: number[]): boolean {
  for (let i = 0; i < a.length; i++) {
    const x = a[i] as number;
    const y = b[i] as number;
    if (x !== y) return x > y;
  }
  return false;
}

/**
 * The week template for `prefs` in a Daniels phase.
 *
 * Every layout of run days, long-run day and Q days is searched; the hard
 * rules are never broken (unavailable days rest, at least
 * {@link MIN_REST_DAYS} rest day, {@link templateSpacingViolations} empty).
 * Among legal layouts the best is chosen by, in order:
 *
 * 1. the most Q sessions, up to {@link qualityCountForRunDays} of the asked
 *    run days (so Q2 and Q3 are the last things given up);
 * 2. strides on {@link STRIDES_DAYS_PER_WEEK} E days, when due;
 * 3. the most run days, up to the asked count (the rest/run layout gives
 *    first);
 * 4. the long run on `longRunDay`, then Q sessions on `qualityDays`;
 * 5. engineering tie-breaks: hard days (L and Q) as far apart as possible,
 *    run days spread out, a rest day after the long run, Q sessions early in
 *    the week (Q1 first, so a disrupted week still gets the main stimulus).
 *
 * Q sessions are numbered in calendar order: Q1 is the earliest. E days get
 * {@link E_DAY_MIN_MINUTES}; the first two E days get strides when due.
 * Anything the preferences asked for and did not get is reported in
 * `warnings`, in {@link RELAXATION_ORDER}.
 */
export function weekTemplate(
  prefsInput: PlanPreferencesInput,
  danielsPhase: DanielsPhase,
  distance?: RaceDistance,
  opts: WeekTemplateOptions = {},
): WeekTemplate {
  const prefs = PlanPreferences.parse(prefsInput);
  const first = opts.firstWeekday ?? 1;
  const toPlanDay = (weekday: number) => planDayOfWeekday(weekday, first);
  const toWeekday = (day: number) => weekdayOfPlanDay(day, first);
  const longRunDay = toPlanDay(prefs.longRunDay);
  const unavailable = new Set((prefs.unavailableDays ?? []).map(toPlanDay));
  const preferredQ = new Set((prefs.qualityDays ?? []).map(toPlanDay));
  let unavailMask = 0;
  for (const d of unavailable) unavailMask |= bit(d);
  let preferredQMask = 0;
  for (const d of preferredQ) preferredQMask |= bit(d);

  const maxRuns = Math.min(prefs.runDaysPerWeek, 7 - MIN_REST_DAYS);
  const targetQuality = qualityCountForRunDays(prefs.runDaysPerWeek, distance);
  const due = stridesDue(danielsPhase, opts.phaseWeek ?? 1);

  let best: Layout | undefined;
  const consider = (runMask: number, longDay: number, qMask: number) => {
    const runs = popcount(runMask);
    const q = popcount(qMask);
    const eDays = runs - q - (longDay ? 1 : 0);
    const hard = daysOf(qMask | (longDay ? bit(longDay) : 0));
    const score = [
      q,
      !due || eDays >= STRIDES_DAYS_PER_WEEK ? 1 : 0,
      runs,
      longDay === longRunDay ? 1 : 0,
      popcount(qMask & preferredQMask),
      minCyclicGap(hard),
      minCyclicGap(daysOf(runMask)),
      longDay && !has(runMask, nextDay(longDay)) ? 1 : 0,
      -qMask,
      -runMask,
    ];
    if (!best || better(score, best.score)) best = { runMask, longDay, qMask, score };
  };

  for (let runMask = 0; runMask < 128; runMask++) {
    if (runMask & unavailMask) continue;
    const runs = popcount(runMask);
    if (runs > maxRuns) continue;
    if (runs === 0) {
      consider(0, 0, 0);
      continue;
    }
    for (const longDay of daysOf(runMask)) {
      const rest = runMask & ~bit(longDay);
      const maxQ = Math.min(targetQuality, runs - 1);
      // Every subset of the remaining run days, the empty set included.
      for (let sub = rest; ; sub = (sub - 1) & rest) {
        if (popcount(sub) <= maxQ && spacingOk(sub, longDay)) consider(runMask, longDay, sub);
        if (sub === 0) break;
      }
    }
  }
  // The empty week always qualifies, so a layout exists.
  const chosen = best as Layout;

  const days: WeekTemplateDay[] = [];
  let qIndex = 0;
  let stridesLeft = due ? STRIDES_DAYS_PER_WEEK : 0;
  for (let d = 1; d <= 7; d++) {
    if (!has(chosen.runMask, d)) days.push({ day: d, slot: 'rest' });
    else if (d === chosen.longDay) days.push({ day: d, slot: 'L' });
    else if (has(chosen.qMask, d)) {
      qIndex++;
      days.push({ day: d, slot: `Q${qIndex}` as WeekSlotKind });
    } else if (stridesLeft > 0) {
      stridesLeft--;
      days.push({ day: d, slot: 'E+strides', minMinutes: E_DAY_MIN_MINUTES, strides: STRIDES });
    } else days.push({ day: d, slot: 'E', minMinutes: E_DAY_MIN_MINUTES });
  }

  const runDays = days.filter((d) => isRun(d.slot)).length;
  const quality = qIndex;
  const warnings: WeekTemplateWarning[] = [];
  if (runDays < prefs.runDaysPerWeek) {
    const why =
      prefs.runDaysPerWeek > 7 - MIN_REST_DAYS && runDays === maxRuns
        ? `every week keeps at least ${MIN_REST_DAYS} rest day`
        : 'too few available days';
    warnings.push({
      relaxed: 'rest',
      message: `${runDays} run days instead of ${prefs.runDaysPerWeek}: ${why}.`,
    });
  }
  if (chosen.longDay && chosen.longDay !== longRunDay) {
    warnings.push({
      relaxed: 'rest',
      message: `Long run moved from day ${prefs.longRunDay} to day ${toWeekday(chosen.longDay)}.`,
    });
  }
  if (preferredQ.size > 0) {
    const off = days.filter((d) => isQ(d.slot) && !preferredQ.has(d.day));
    const wanted = Math.min(quality, preferredQ.size);
    if (popcount(chosen.qMask & preferredQMask) < wanted) {
      warnings.push({
        relaxed: 'rest',
        message: `Quality moved off the preferred days: ${off.map((d) => `${d.slot} on day ${toWeekday(d.day)}`).join(', ')}.`,
      });
    }
  }
  if (due) {
    const withStrides = days.filter((d) => d.slot === 'E+strides').length;
    if (withStrides < STRIDES_DAYS_PER_WEEK) {
      warnings.push({
        relaxed: 'strides',
        message: `Strides on ${withStrides} E day(s) instead of ${STRIDES_DAYS_PER_WEEK}: not enough easy days.`,
      });
    }
  }
  for (const n of [3, 2, 1] as const) {
    if (targetQuality >= n && quality < n) {
      warnings.push({
        relaxed: `Q${n}`,
        message: `Q${n} dropped: no day for it that keeps 48 h between quality sessions and none the day before the long run.`,
      });
    }
  }
  if (!chosen.longDay) {
    warnings.push({ relaxed: 'rest', message: 'No day available to run this week.' });
  }
  warnings.sort(
    (a, b) => RELAXATION_ORDER.indexOf(a.relaxed) - RELAXATION_ORDER.indexOf(b.relaxed),
  );

  return { days, runDays, targetQuality, quality, stridesDue: due, warnings };
}
