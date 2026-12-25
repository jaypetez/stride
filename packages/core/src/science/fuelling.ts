/**
 * Carbohydrate during long runs and the race, gut training and drinking
 * (Android revamp, lane `fuel`).
 *
 * Evidence (docs/evidence/fuelling.md has the quotes, strength and limits):
 * - Thomas, Erdman, Burke 2016, ACSM/AND/DC position statement, Table 2: not
 *   needed below 45 min; small amounts for 45-75 min; 30-60 g/h for 1-2.5 h;
 *   up to 90 g/h beyond 2.5-3 h.
 * - Jeukendrup 2014 (Sports Med 44 Suppl 1:S25-33): 60 g/h for 2-3 h, 90 g/h
 *   beyond that, more than 60 g/h only from mixed sources (glucose with
 *   fructose), and less for athletes at lower absolute intensities.
 * - Costa 2017, Miall 2018, Martinez 2023: two weeks of repeated feeding on
 *   runs lowered gut symptoms (small trials). None of them tested a weekly
 *   step size: the steps below are engineering defaults.
 * - Hew-Butler 2017 (update after the 3rd EAH consensus): drink to thirst; weight gain
 *   means more was drunk than lost.
 *
 * General information, not medical advice. This module never gives a fluid
 * target, a sodium, caffeine or supplement dose, or anything about body weight
 * beyond using it to measure sweat loss.
 */
import { addDays, daysBetween, toDateKey } from './dates';
import { clamp } from './util';

// --- Carbohydrate range ---

/** The hard clamp on every rate in this module, g/h (the top of both guidelines). */
export const FUEL_MAX_G_PER_HOUR = 90;
/** Above this rate one carbohydrate source is absorbed too slowly: mixed sources are needed (Jeukendrup 2014). */
export const FUEL_SINGLE_SOURCE_MAX_G_PER_HOUR = 60;
/** Position statement Table 2: no carbohydrate needed below this. */
export const FUEL_NONE_BELOW_MIN = 45;
/** Table 2: "small amounts" up to here. Its next row starts at 60 min; Stride keeps the lower band in the overlap. */
export const FUEL_SMALL_BELOW_MIN = 75;
/** Table 2: 30-60 g/h up to here, up to 90 g/h beyond. */
export const FUEL_MODERATE_MAX_MIN = 150;

export type CarbBand = 'none' | 'small' | 'moderate' | 'high';

export interface CarbRange {
  band: CarbBand;
  lowGPerHour: number;
  highGPerHour: number;
  /** The top of the range needs a glucose and fructose mix. */
  needsMixedSources: boolean;
}

function checkNonNegative(x: number, what: string): void {
  if (!Number.isFinite(x) || x < 0) throw new RangeError(`${what} must be a non-negative number.`);
}

/**
 * The carbohydrate range for an effort expected to last `durationMin` minutes.
 * "Small amounts" has no published number: 0-30 g/h (the next band's low end)
 * is an engineering default.
 *
 * @throws RangeError for a negative or non-finite duration.
 */
export function carbRange(durationMin: number): CarbRange {
  checkNonNegative(durationMin, 'Duration');
  const range = (band: CarbBand, lowGPerHour: number, highGPerHour: number): CarbRange => ({
    band,
    lowGPerHour,
    highGPerHour,
    needsMixedSources: highGPerHour > FUEL_SINGLE_SOURCE_MAX_G_PER_HOUR,
  });
  if (durationMin < FUEL_NONE_BELOW_MIN) return range('none', 0, 0);
  if (durationMin < FUEL_SMALL_BELOW_MIN) return range('small', 0, 30);
  if (durationMin <= FUEL_MODERATE_MAX_MIN) return range('moderate', 30, 60);
  return range('high', 60, FUEL_MAX_G_PER_HOUR);
}

// --- Whether to show fuel numbers at all ---

/** `ok`, or why the numbers are hidden and the runner is pointed to a professional. */
export type FuelVisibility = 'ok' | 'health_flag' | 'stop';

/** Fuel numbers are hidden with any health-screening flag on file, or while a STOP red flag halts coaching. */
export function fuelVisibility(input: { healthFlags: string[]; halted: boolean }): FuelVisibility {
  if (input.halted) return 'stop';
  return input.healthFlags.length > 0 ? 'health_flag' : 'ok';
}

// --- Gut training ---

/** How the stomach felt on a fuelled run. */
export type StomachComfort = 'good' | 'mild' | 'bad';

/** One logged fuelled run. */
export interface FuelPractice {
  /** YYYY-MM-DD. */
  date: string;
  durationMin: number;
  /** Carbohydrate taken over the whole run, grams. */
  takenG: number;
  comfort: StomachComfort;
}

/** A run still to come that can carry fuel practice. */
export interface FuelRun {
  key: string;
  date: string;
  durationMin: number;
}

/** Engineering default: the first practice rate, the low end of the 1-2.5 h range. */
export const GUT_START_G_PER_HOUR = 30;
/** Engineering default: a step up or down. */
export const GUT_STEP_G_PER_HOUR = 10;
/** Engineering default: at least this many days between two steps up. */
export const GUT_STEP_MIN_DAYS = 7;
/** Engineering default: no step up this close to the race. */
export const GUT_LAST_STEP_DAYS_BEFORE_RACE = 7;
/** Engineering default: runs this long carry practice, and only they prove a rate is tolerated. */
export const GUT_MIN_RUN_MIN = FUEL_SMALL_BELOW_MIN;
/** Logged rates are rounded DOWN to this many g/h. */
export const GUT_RATE_ROUND_G = 5;

export type GutChange = 'start' | 'up' | 'hold' | 'down';

export interface GutStep {
  key: string;
  date: string;
  durationMin: number;
  gPerHour: number;
  /** Grams for the whole run, rounded down. */
  totalG: number;
  change: GutChange;
}

export interface GutTrainingPlan {
  goalGPerHour: number;
  /** The highest rate logged as comfortable and not taken back by a later bad run; null before any. */
  toleratedGPerHour: number | null;
  /** One entry per remaining practice run. After the first they assume the run before went well. */
  steps: GutStep[];
}

export interface GutTrainingParams {
  runs: FuelRun[];
  /** The race rate worked toward, clamped to 0-90 g/h. */
  goalGPerHour: number;
  logs: FuelPractice[];
  asOf: string;
  raceDate?: string;
}

const EPS = 1e-9;

/** Whole grams for `durationMin` at `gPerHour`, rounded down. */
function gramsFor(gPerHour: number, durationMin: number): number {
  return Math.floor((gPerHour * durationMin) / 60 + EPS);
}

/** A run's logged rate, rounded down to 5 g/h and clamped to 90 g/h. */
export function practiceRate(log: Pick<FuelPractice, 'takenG' | 'durationMin'>): number {
  if (!(log.durationMin > 0) || !(log.takenG > 0)) return 0;
  const rate = log.takenG / (log.durationMin / 60);
  return Math.min(
    FUEL_MAX_G_PER_HOUR,
    Math.floor(rate / GUT_RATE_ROUND_G + EPS) * GUT_RATE_ROUND_G,
  );
}

interface GutState {
  current: number;
  tolerated: number | null;
  last: { date: string; comfort: StomachComfort } | null;
}

function gutState(logs: FuelPractice[], asOf: string): GutState {
  const day = toDateKey(asOf);
  const past = logs
    .filter((l) => toDateKey(l.date) <= day && l.takenG > 0 && l.durationMin > 0)
    // A short comfortable run proves nothing (one gel in 30 min reads as 50 g/h); trouble always counts.
    .filter((l) => l.comfort !== 'good' || l.durationMin >= GUT_MIN_RUN_MIN)
    .map((l) => ({ ...l, date: toDateKey(l.date) }))
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0));
  const s: GutState = { current: GUT_START_G_PER_HOUR, tolerated: null, last: null };
  for (const l of past) {
    const rate = practiceRate(l);
    if (l.comfort === 'good') {
      s.tolerated = Math.max(s.tolerated ?? 0, rate);
      s.current = s.tolerated;
    } else {
      s.current = Math.min(s.current, rate);
      if (l.comfort === 'bad') {
        s.current = Math.max(0, s.current - GUT_STEP_G_PER_HOUR);
        if (s.tolerated !== null) s.tolerated = Math.min(s.tolerated, s.current);
      }
    }
    s.last = { date: l.date, comfort: l.comfort };
  }
  return s;
}

/** The highest rate the log shows as tolerated, g/h; null before a comfortable practice run. */
export function toleratedGPerHour(logs: FuelPractice[], asOf: string): number | null {
  return gutState(logs, asOf).tolerated;
}

/**
 * The most practice allows now, g/h: the starting rate before any practice run,
 * less after one that upset the stomach, also when none was comfortable yet.
 */
export function practiceLimitGPerHour(logs: FuelPractice[], asOf: string): number {
  return gutState(logs, asOf).current;
}

/**
 * Practice rates for the remaining long runs: start at 30 g/h, up 10 g/h at
 * most once a week after a comfortable run, hold after mild discomfort, back
 * 10 g/h after a bad one, never above the goal, and no step up in the last week
 * before the race. Only the first step is certain; log each run and rebuild.
 */
export function gutTrainingPlan(p: GutTrainingParams): GutTrainingPlan {
  checkNonNegative(p.goalGPerHour, 'Goal');
  const goal = Math.min(p.goalGPerHour, FUEL_MAX_G_PER_HOUR);
  const today = toDateKey(p.asOf);
  const raceDate = p.raceDate === undefined ? undefined : toDateKey(p.raceDate);
  const state = gutState(p.logs, today);
  let rate = Math.min(state.current, goal);
  let changedOn = state.last?.date;
  let canStepUp = state.last?.comfort === 'good';

  const runs = p.runs
    .map((r) => ({ ...r, date: toDateKey(r.date) }))
    .filter((r) => r.durationMin >= GUT_MIN_RUN_MIN && r.date >= today)
    .filter((r) => raceDate === undefined || r.date < raceDate)
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0));

  const steps = runs.map((r, i): GutStep => {
    let change: GutChange = 'hold';
    if (i === 0 && state.last === null) change = 'start';
    if (i === 0 && state.last?.comfort === 'bad') change = 'down';
    const spaced = changedOn === undefined || daysBetween(changedOn, r.date) >= GUT_STEP_MIN_DAYS;
    const early =
      raceDate === undefined || r.date <= addDays(raceDate, -GUT_LAST_STEP_DAYS_BEFORE_RACE);
    if (canStepUp && spaced && early && rate < goal) {
      rate = Math.min(goal, rate + GUT_STEP_G_PER_HOUR);
      change = 'up';
    }
    if (change !== 'hold') changedOn = r.date;
    canStepUp = true;
    return {
      key: r.key,
      date: r.date,
      durationMin: r.durationMin,
      gPerHour: rate,
      totalG: gramsFor(rate, r.durationMin),
      change,
    };
  });
  return { goalGPerHour: goal, toleratedGPerHour: state.tolerated, steps };
}

// --- Race day ---

export interface RaceFuel {
  range: CarbRange;
  /** What practice works toward: the runner's choice inside the range, else the low end. */
  goalGPerHour: number;
  /** What to take on the day: never above the goal or what practice showed is tolerated. */
  raceGPerHour: number;
  /** False with no comfortable practice run yet: the race rate is then at most the starting rate. */
  practised: boolean;
  /** Practice has not reached the goal, so the race rate is lower. */
  limitedByPractice: boolean;
}

/** The race's carbohydrate rate: "nothing new on race day" as a clamp. */
export function raceFuel(p: {
  raceDurationMin: number;
  chosenGPerHour?: number;
  toleratedGPerHour?: number;
  /** {@link practiceLimitGPerHour}: the race rate never goes above it. */
  practiceLimitGPerHour?: number;
}): RaceFuel {
  const range = carbRange(p.raceDurationMin);
  if (p.chosenGPerHour !== undefined) checkNonNegative(p.chosenGPerHour, 'Chosen rate');
  const goal = clamp(p.chosenGPerHour ?? range.lowGPerHour, 0, range.highGPerHour);
  const race = Math.min(
    goal,
    p.toleratedGPerHour ?? GUT_START_G_PER_HOUR,
    p.practiceLimitGPerHour ?? Number.POSITIVE_INFINITY,
  );
  return {
    range,
    goalGPerHour: goal,
    raceGPerHour: race,
    practised: p.toleratedGPerHour !== undefined,
    limitedByPractice: race < goal,
  };
}

// --- Schedule ---

/** The runner's own gel, drink or food: grams of carbohydrate in one serving, from its label. */
export interface FuelProduct {
  id: string;
  name: string;
  carbsG: number;
}

export const FUEL_PRODUCT_MIN_CARBS_G = 1;
export const FUEL_PRODUCT_MAX_CARBS_G = 120;
/** Engineering default: intakes are about this far apart or more. */
export const FUEL_MIN_INTERVAL_MIN = 15;
/** Engineering default: times are rounded to this, so they are easy to remember. */
export const FUEL_TIME_ROUND_MIN = 5;

export interface FuelIntake {
  /** Minutes from the start. */
  atMin: number;
  /** Where that is at an even pace, to 100 m; only with a distance. */
  atDistanceM?: number;
  productId: string;
  name: string;
  servings: number;
  carbsG: number;
  /** Grams taken so far, this intake included. */
  totalG: number;
}

export interface FuelSchedule {
  targetG: number;
  plannedG: number;
  /** `plannedG` as a rate, 1 decimal; never above the target rate. */
  plannedGPerHour: number;
  intakes: FuelIntake[];
  /** Fuel was wanted, but one serving of every product is already more than the target. */
  servingsTooLarge: boolean;
}

/** Can this product be saved and scheduled? */
export function isValidFuelProduct(p: Pick<FuelProduct, 'name' | 'carbsG'>): boolean {
  return (
    p.name.trim() !== '' &&
    p.carbsG >= FUEL_PRODUCT_MIN_CARBS_G &&
    p.carbsG <= FUEL_PRODUCT_MAX_CARBS_G
  );
}

/**
 * When to take how much. Whole servings, taking the products in turn, spread
 * evenly with nothing at the start or finish. The total never goes over
 * `gPerHour`: with large servings it stays a little under.
 */
export function fuelSchedule(p: {
  durationMin: number;
  gPerHour: number;
  products: FuelProduct[];
  /** For a race or a run with a known distance: adds where each intake falls. */
  distanceM?: number;
}): FuelSchedule {
  checkNonNegative(p.durationMin, 'Duration');
  checkNonNegative(p.gPerHour, 'Rate');
  const targetG = gramsFor(Math.min(p.gPerHour, FUEL_MAX_G_PER_HOUR), p.durationMin);
  const products = p.products.filter(isValidFuelProduct);

  const servings: FuelProduct[] = [];
  let left = targetG;
  for (let turn = 0; ; ) {
    let picked: FuelProduct | undefined;
    for (let i = 0; i < products.length && !picked; i++) {
      const c = products[(turn + i) % products.length] as FuelProduct;
      if (c.carbsG <= left + EPS) {
        picked = c;
        turn = turn + i + 1;
      }
    }
    if (!picked) break;
    servings.push(picked);
    left -= picked.carbsG;
  }

  const slots = Math.min(
    servings.length,
    Math.max(1, Math.floor(p.durationMin / FUEL_MIN_INTERVAL_MIN) - 1),
  );
  const intakes: FuelIntake[] = [];
  let total = 0;
  servings.forEach((s, i) => {
    const slot = Math.floor((i * slots) / servings.length);
    const exact = ((slot + 1) * p.durationMin) / (slots + 1);
    const atMin = Math.round(exact / FUEL_TIME_ROUND_MIN) * FUEL_TIME_ROUND_MIN;
    total += s.carbsG;
    const same = intakes.find((x) => x.atMin === atMin && x.productId === s.id);
    if (same) {
      same.servings += 1;
      same.carbsG += s.carbsG;
      // Later intakes at the same minute keep a running total that includes this one.
      for (const x of intakes.slice(intakes.indexOf(same))) x.totalG += s.carbsG;
      return;
    }
    intakes.push({
      atMin,
      ...(p.distanceM === undefined
        ? {}
        : { atDistanceM: Math.round((p.distanceM * atMin) / p.durationMin / 100) * 100 }),
      productId: s.id,
      name: s.name,
      servings: 1,
      carbsG: s.carbsG,
      totalG: total,
    });
  });
  return {
    targetG,
    plannedG: total,
    plannedGPerHour: total > 0 ? Number((total / (p.durationMin / 60)).toFixed(1)) : 0,
    intakes,
    servingsTooLarge: targetG > 0 && products.length > 0 && servings.length === 0,
  };
}

// --- Drinking ---

export interface SweatTest {
  /** Body weight just before and just after the run, kg. */
  beforeKg: number;
  afterKg: number;
  drunkMl: number;
  durationMin: number;
}

export interface SweatLoss {
  /** Sweat lost over the run, ml (never negative). */
  lossMl: number;
  /** Per hour, rounded down to 10 ml. */
  mlPerHour: number;
  /** Heavier after than before: more was drunk than lost. */
  drankTooMuch: boolean;
}

/**
 * Sweat loss from weighing before and after (ACSM 2007): weight lost plus what
 * was drunk. A toilet stop in between makes the loss look larger, so the
 * runner is asked to weigh after it.
 *
 * @throws RangeError for a non-positive weight or duration, or a negative volume.
 */
export function sweatLoss(t: SweatTest): SweatLoss {
  checkNonNegative(t.drunkMl, 'Fluid');
  for (const x of [t.beforeKg, t.afterKg, t.durationMin]) {
    if (!Number.isFinite(x) || x <= 0)
      throw new RangeError('Weight and duration must be positive.');
  }
  const lossMl = Math.max(0, Math.round((t.beforeKg - t.afterKg) * 1000) + t.drunkMl);
  return {
    lossMl,
    mlPerHour: Math.floor(lossMl / (t.durationMin / 60) / 10 + EPS) * 10,
    drankTooMuch: t.afterKg > t.beforeKg,
  };
}

export interface HydrationGuide {
  /** Always: there is no volume target. */
  mode: 'thirst';
  /** A ceiling, not a target: the lowest measured sweat loss. Null without a measurement. */
  ceilingMlPerHour: number | null;
  /** The over-drinking warning is shown every time. */
  warnOverdrinking: true;
}

/** Drink to thirst, and never more per hour than the lowest sweat loss measured. */
export function hydrationGuide(measuredMlPerHour: number[]): HydrationGuide {
  for (const x of measuredMlPerHour) checkNonNegative(x, 'Sweat loss');
  return {
    mode: 'thirst',
    ceilingMlPerHour: measuredMlPerHour.length === 0 ? null : Math.min(...measuredMlPerHour),
    warnOverdrinking: true,
  };
}
