import { heatAdjustmentPct } from './heat';
import { predictRaceTimeSec, vdotFromEffort } from './vdot';

/**
 * Daniels adjustment tables (PLAN-002): VDOT after a break, the load on return,
 * easy days around races, and altitude. Pure functions; every number Stride
 * reports from these tables is computed here.
 *
 * Source: Jack Daniels, *Daniels' Running Formula*, 4th edition (DRF4).
 * Daniels table values cite chapter and table. Numbers that are not in the
 * book (how to fill gaps between or outside the tables) are named constants
 * whose comment says "engineering default".
 */

// ---------------------------------------------------------------------------
// Table 9.1: VDOT after a break (DRF4 ch. 9)
// ---------------------------------------------------------------------------

/** DRF4 ch. 9, Table 9.1: a break of up to this many days does not lower VDOT. */
export const DETRAINING_GRACE_DAYS = 5;
/** DRF4 ch. 9, Table 9.1 (FVDOT-1): VDOT lost per day off past the grace days, no cross-training. */
export const DETRAINING_RATE_PER_DAY = 0.003;
/** DRF4 ch. 9, Table 9.1 (FVDOT-2): VDOT lost per day off with leg-based aerobic cross-training. */
export const DETRAINING_RATE_PER_DAY_CROSS_TRAINING = 0.0015;
/** DRF4 ch. 9, Table 9.1 (FVDOT-1): the floor, reached at 72 days and beyond. */
export const DETRAINING_FLOOR = 0.8;
/** DRF4 ch. 9, Table 9.1 (FVDOT-2): the floor with cross-training, reached at 72 days and beyond. */
export const DETRAINING_FLOOR_CROSS_TRAINING = 0.9;

export interface DetrainingOptions {
  /** Leg-based aerobic cross-training during the break (FVDOT-2). Default false (FVDOT-1). */
  crossTraining?: boolean;
}

function wholeDays(days: number, what: string): number {
  if (!Number.isFinite(days) || days < 0) {
    throw new RangeError(`${what} must be a non-negative number of days.`);
  }
  // A partial day does not count as a day off.
  return Math.floor(days);
}

/**
 * The Table 9.1 factor to multiply VDOT by after `days` without running
 * (DRF4 ch. 9). Exact on every row of the book's table:
 *
 * - FVDOT-1: `d <= 5 ? 1 : max(0.800, 1 - 0.0030 * (d - 5))`
 * - FVDOT-2: `d <= 5 ? 1 : max(0.900, floor3(1 - 0.0015 * (d - 5)))`
 *
 * Computed in integer ten-thousandths so the floor never trips on float noise.
 * 42 days with cross-training is 0.944 (the book and its text; the V.O2 web
 * page's 0.994 is an erratum). Fractional days are floored. Non-increasing in
 * days.
 *
 * @throws RangeError for a negative or non-finite `days`.
 */
export function detrainingFactor(days: number, options: DetrainingOptions = {}): number {
  const d = wholeDays(days, 'Break length');
  if (d <= DETRAINING_GRACE_DAYS) return 1;
  const over = d - DETRAINING_GRACE_DAYS;
  if (options.crossTraining) {
    // 1 - 0.0015 * over, in ten-thousandths: exact integers, then floor to thousandths.
    const tenThousandths = 10_000 - 15 * over;
    const thousandths = Math.floor(tenThousandths / 10);
    return Math.max(DETRAINING_FLOOR_CROSS_TRAINING * 1000, thousandths) / 1000;
  }
  const thousandths = 1000 - 3 * over;
  return Math.max(DETRAINING_FLOOR * 1000, thousandths) / 1000;
}

/**
 * VDOT corrected for a body-weight change over a break, before the Table 9.1
 * factor is applied (DRF4 ch. 9, Figure 9.2): `vdot * preBreakKg / currentKg`.
 * Book example: 50 * 60 / 63.1 = 47.5.
 *
 * @throws RangeError for a non-positive VDOT or weight.
 */
export function weightAdjustedVdot(vdot: number, preBreakKg: number, currentKg: number): number {
  for (const [name, v] of [
    ['VDOT', vdot],
    ['Pre-break weight', preBreakKg],
    ['Current weight', currentKg],
  ] as const) {
    if (!Number.isFinite(v) || v <= 0) throw new RangeError(`${name} must be a positive number.`);
  }
  return (vdot * preBreakKg) / currentKg;
}

// ---------------------------------------------------------------------------
// Table 9.2: load on return (DRF4 ch. 9)
// ---------------------------------------------------------------------------

/** DRF4 ch. 9, Table 9.2: every return phase lasts this many days for a break of up to 5 days. */
export const RETURN_SHORT_BREAK_DAYS = 5;
/** DRF4 ch. 9, Table 9.2: the longest break that returns in two halves (4 weeks). */
export const RETURN_HALVES_MAX_DAYS = 28;
/** DRF4 ch. 9, Table 9.2: the longest break that returns in thirds (8 weeks). */
export const RETURN_THIRDS_MAX_DAYS = 56;
/** DRF4 ch. 9, Table 9.2: past 8 weeks off, the return is five blocks of this many days (3 weeks). */
export const RETURN_LONG_BLOCK_DAYS = 21;

/**
 * DRF4 ch. 9, Table 9.2: the "33%" load is one third of the pre-break weekly
 * distance, which is what the book example uses (60 mi/week -> 20 mi/week).
 */
export const RETURN_ONE_THIRD = 1 / 3;

/** Quality allowed in a return phase on top of E running. */
export type ReturnQuality = 'strides' | 'R' | 'T';

/**
 * One Table 9.2 return phase. `weeklyKm` is the most to run per week in the
 * phase: `loadFraction * preBreakWeeklyKm`, capped by `weeklyKmCap` when the
 * phase has one.
 */
export interface ReturnPhase {
  /** First day of the phase, 1-based day of the return period. */
  startDay: number;
  days: number;
  /** Fraction of the pre-break weekly distance (all E running). */
  loadFraction: number;
  /** Weekly distance cap in km (only past 8 weeks off), else null. */
  weeklyKmCap: number | null;
  /** Weekly distance limit for the phase, km. */
  weeklyKm: number;
  /** Quality allowed on top of E running (empty = E only). */
  quality: ReturnQuality[];
}

export interface ReturnToRunPlan {
  breakDays: number;
  preBreakWeeklyKm: number;
  /** Total length of the return period, days. */
  returnDays: number;
  phases: ReturnPhase[];
  /** Load fraction for each day of the return period (length `returnDays`). */
  dailyLoadFractions: number[];
}

/** DRF4 ch. 9, Table 9.2: the five 3-week blocks after more than 8 weeks off. Caps are the book's 30/40/60/75/90 mi in km. */
export const RETURN_LONG_BLOCKS: ReadonlyArray<{
  loadFraction: number;
  weeklyKmCap: number;
  quality: readonly ReturnQuality[];
}> = [
  { loadFraction: RETURN_ONE_THIRD, weeklyKmCap: 48, quality: [] },
  { loadFraction: 0.5, weeklyKmCap: 64, quality: [] },
  { loadFraction: 0.7, weeklyKmCap: 97, quality: ['strides'] },
  { loadFraction: 0.85, weeklyKmCap: 121, quality: ['strides', 'R'] },
  { loadFraction: 1, weeklyKmCap: 145, quality: ['strides', 'T', 'R'] },
];

/**
 * The Table 9.2 return-to-running prescription (DRF4 ch. 9). All running is E;
 * loads are fractions of the pre-break weekly distance; the return lasts as
 * long as the break (except past 8 weeks: five 3-week blocks).
 *
 * - 0 days: nothing to return from (no phases).
 * - 1-5 days: 5 days at up to 100%.
 * - 6-28 days: first half at 50%, second half at 75% (`floor(d / 2)` days first).
 * - 29-56 days: thirds at 33%, 50%, 75% + strides (`a = floor(d / 3)`,
 *   `b = floor((d - a) / 2)`, `c = d - a - b`; 29 -> 9 + 10 + 10).
 * - more than 56 days: {@link RETURN_LONG_BLOCKS}.
 *
 * Strides go in the last third only (engineering reading of Table 9.2's
 * "75% + strides"). Fractional break days are floored.
 *
 * @throws RangeError for a negative or non-finite break or weekly distance.
 */
export function returnToRunPlan(breakDays: number, preBreakWeeklyKm: number): ReturnToRunPlan {
  const d = wholeDays(breakDays, 'Break length');
  if (!Number.isFinite(preBreakWeeklyKm) || preBreakWeeklyKm < 0) {
    throw new RangeError('Pre-break weekly distance must be a non-negative number of km.');
  }
  type Spec = {
    days: number;
    loadFraction: number;
    weeklyKmCap: number | null;
    quality: readonly ReturnQuality[];
  };
  let specs: Spec[];
  if (d === 0) {
    specs = [];
  } else if (d <= DETRAINING_GRACE_DAYS) {
    specs = [{ days: RETURN_SHORT_BREAK_DAYS, loadFraction: 1, weeklyKmCap: null, quality: [] }];
  } else if (d <= RETURN_HALVES_MAX_DAYS) {
    const first = Math.floor(d / 2);
    specs = [
      { days: first, loadFraction: 0.5, weeklyKmCap: null, quality: [] },
      { days: d - first, loadFraction: 0.75, weeklyKmCap: null, quality: [] },
    ];
  } else if (d <= RETURN_THIRDS_MAX_DAYS) {
    const a = Math.floor(d / 3);
    const b = Math.floor((d - a) / 2);
    specs = [
      { days: a, loadFraction: RETURN_ONE_THIRD, weeklyKmCap: null, quality: [] },
      { days: b, loadFraction: 0.5, weeklyKmCap: null, quality: [] },
      { days: d - a - b, loadFraction: 0.75, weeklyKmCap: null, quality: ['strides'] },
    ];
  } else {
    specs = RETURN_LONG_BLOCKS.map((b) => ({ days: RETURN_LONG_BLOCK_DAYS, ...b }));
  }

  const phases: ReturnPhase[] = [];
  const dailyLoadFractions: number[] = [];
  let startDay = 1;
  for (const s of specs) {
    const load = s.loadFraction * preBreakWeeklyKm;
    phases.push({
      startDay,
      days: s.days,
      loadFraction: s.loadFraction,
      weeklyKmCap: s.weeklyKmCap,
      weeklyKm: s.weeklyKmCap === null ? load : Math.min(load, s.weeklyKmCap),
      quality: [...s.quality],
    });
    for (let i = 0; i < s.days; i++) dailyLoadFractions.push(s.loadFraction);
    startDay += s.days;
  }
  return {
    breakDays: d,
    preBreakWeeklyKm,
    returnDays: dailyLoadFractions.length,
    phases,
    dailyLoadFractions,
  };
}

// ---------------------------------------------------------------------------
// Easy days around races (DRF4 ch. 8, 11, 13, 15, 16)
// ---------------------------------------------------------------------------

/** DRF4 ch. 8, 13, 15, 16: one easy day after a race per this many metres raced. */
export const RACE_RECOVERY_METERS_PER_EASY_DAY = 3000;
/** DRF4 ch. 11, 13, 16: easy days before an ordinary race. */
export const EASY_DAYS_BEFORE_RACE = 2;
/** DRF4 ch. 11, 13, 16: easy days before an important race. */
export const EASY_DAYS_BEFORE_IMPORTANT_RACE = 3;

/**
 * Easy days after a race: `round(distanceM / 3000)` (DRF4 ch. 8, 13, 15, 16):
 * 5k 2, 10k 3, 15k 5, half 7, marathon 14.
 *
 * @throws RangeError for a negative or non-finite distance.
 */
export function easyDaysAfterRace(distanceM: number): number {
  if (!Number.isFinite(distanceM) || distanceM < 0) {
    throw new RangeError('Race distance must be a non-negative number of metres.');
  }
  return Math.round(distanceM / RACE_RECOVERY_METERS_PER_EASY_DAY);
}

/** Easy days before a race (DRF4 ch. 11, 13, 16): 2 ordinary, 3 important. */
export function easyDaysBeforeRace(options: { important?: boolean } = {}): number {
  return options.important ? EASY_DAYS_BEFORE_IMPORTANT_RACE : EASY_DAYS_BEFORE_RACE;
}

// ---------------------------------------------------------------------------
// Altitude (DRF4 ch. 6, Table 6.1)
// ---------------------------------------------------------------------------

/**
 * DRF4 ch. 6, Table 6.1 (acclimatised runners): seconds added to a sea-level
 * race of 5 min (`at5Sec`), and the linear rate above 5 min in seconds per race
 * minute, so the cells for 5 / 10 / 20 / 30 min are `at5Sec + rate * (t - 5)`.
 * 1000 m: 1.5 / 4.25 / 9.75 / 15.25; 1500 m: 3.75 / 12.5 / 30 / 47.5;
 * 2000 m: 6 / 21 / 51 / 81; 2250 m: 7.75 / 25.5 / 61 / 96.5.
 */
export const ALTITUDE_RACE_TABLE: ReadonlyArray<{
  altitudeM: number;
  at5Sec: number;
  rateSecPerMin: number;
}> = [
  { altitudeM: 1000, at5Sec: 1.5, rateSecPerMin: 0.55 },
  { altitudeM: 1500, at5Sec: 3.75, rateSecPerMin: 1.75 },
  { altitudeM: 2000, at5Sec: 6.0, rateSecPerMin: 3.0 },
  { altitudeM: 2250, at5Sec: 7.75, rateSecPerMin: 3.55 },
];

/** DRF4 ch. 6, Table 6.1: the shortest and longest sea-level race times in the table, minutes. */
export const ALTITUDE_TABLE_MIN_RACE_MIN = 5;
export const ALTITUDE_TABLE_MAX_RACE_MIN = 30;

/**
 * Engineering default: no altitude cost at or below 750 m; the cost rises
 * linearly from 0 here to the 1000 m row. Table 6.1 starts at 1000 m and
 * DRF4 ch. 6 treats low altitude as negligible.
 */
export const ALTITUDE_THRESHOLD_M = 750;

/** DRF4 ch. 6: races of this distance or shorter are not slowed by altitude (they are mostly anaerobic). */
export const ALTITUDE_NO_EFFECT_MAX_DISTANCE_M = 800;

/** The highest altitude Table 6.1 covers; above it Stride clamps and flags `outsideSource`. */
export const ALTITUDE_TABLE_MAX_M = 2250;

export interface AltitudeRaceAdjustment {
  /** Sea-level race time, seconds (as given). */
  raceSec: number;
  altitudeM: number;
  /** Seconds added at altitude. */
  addedSec: number;
  /** `raceSec + addedSec`. */
  adjustedSec: number;
  /** Altitude above {@link ALTITUDE_TABLE_MAX_M}: clamped to the top row. */
  outsideSource: boolean;
  /**
   * Race time outside Table 6.1's 5-30 min: extended linearly beyond 30 min
   * (each row is linear in time), and scaled linearly from 0 s at 0 min to the
   * 5 min cell below 5 min (engineering default).
   */
  extrapolated: boolean;
}

/** Seconds a row adds to a sea-level race of `tMin` minutes. */
function rowAddedSec(row: (typeof ALTITUDE_RACE_TABLE)[number], tMin: number): number {
  if (tMin < ALTITUDE_TABLE_MIN_RACE_MIN) return (row.at5Sec * tMin) / ALTITUDE_TABLE_MIN_RACE_MIN;
  return row.at5Sec + row.rateSecPerMin * (tMin - ALTITUDE_TABLE_MIN_RACE_MIN);
}

/**
 * Seconds altitude adds to a race run in `raceSec` at sea level (DRF4 ch. 6,
 * Table 6.1, acclimatised runners). Bilinear: linear in race time within each
 * altitude row (the table is exactly linear above 5 min), linear between rows.
 * 0 at or below {@link ALTITUDE_THRESHOLD_M} and from there linear to the
 * 1000 m row (engineering default). Above 2250 m it clamps to the 2250 m row
 * with `outsideSource: true`. Races of 800 m or shorter (`options.distanceM`)
 * are not slowed.
 *
 * @throws RangeError for a non-positive race time or a non-finite altitude.
 */
export function altitudeRaceAdjustmentSec(
  raceSec: number,
  altitudeM: number,
  options: { distanceM?: number } = {},
): AltitudeRaceAdjustment {
  if (!Number.isFinite(raceSec) || raceSec <= 0) {
    throw new RangeError('Race time must be a positive number of seconds.');
  }
  if (!Number.isFinite(altitudeM)) throw new RangeError('Altitude must be a number of metres.');
  const tMin = raceSec / 60;
  const outsideSource = altitudeM > ALTITUDE_TABLE_MAX_M;
  const extrapolated = tMin < ALTITUDE_TABLE_MIN_RACE_MIN || tMin > ALTITUDE_TABLE_MAX_RACE_MIN;
  const base = { raceSec, altitudeM, outsideSource, extrapolated };
  const short =
    options.distanceM !== undefined && options.distanceM <= ALTITUDE_NO_EFFECT_MAX_DISTANCE_M;
  if (short || altitudeM <= ALTITUDE_THRESHOLD_M) {
    return { ...base, addedSec: 0, adjustedSec: raceSec };
  }
  const alt = Math.min(altitudeM, ALTITUDE_TABLE_MAX_M);
  const rows = ALTITUDE_RACE_TABLE;
  let addedSec: number;
  if (alt <= rows[0].altitudeM) {
    const f = (alt - ALTITUDE_THRESHOLD_M) / (rows[0].altitudeM - ALTITUDE_THRESHOLD_M);
    addedSec = f * rowAddedSec(rows[0], tMin);
  } else {
    let i = 1;
    while (rows[i].altitudeM < alt) i++;
    const lo = rows[i - 1];
    const hi = rows[i];
    const f = (alt - lo.altitudeM) / (hi.altitudeM - lo.altitudeM);
    const a = rowAddedSec(lo, tMin);
    addedSec = a + f * (rowAddedSec(hi, tMin) - a);
  }
  return { ...base, addedSec, adjustedSec: raceSec + addedSec };
}

/**
 * DRF4 ch. 6 gives training-pace advice for about 2100-2250 m. Stride applies
 * the full adjustment from the bottom of that band, 2100 m, and scales it
 * linearly from 0 at {@link ALTITUDE_THRESHOLD_M} (engineering default: the
 * lower edge is the more cautious choice).
 */
export const ALTITUDE_TRAINING_REFERENCE_M = 2100;
/**
 * DRF4 ch. 6: I pace slows 3-4 s per 400 m at about 2100-2250 m. Stride uses the
 * midpoint, 3.5 s/400 m = 8.75 s/km (engineering default: midpoint of the range).
 */
export const ALTITUDE_I_PACE_SEC_PER_KM = 3.5 * 2.5;
/**
 * DRF4 ch. 6: T pace slows 8-10 s/km at about 2100-2250 m. Stride uses the
 * midpoint, 9 s/km (engineering default: midpoint of the range).
 */
export const ALTITUDE_T_PACE_SEC_PER_KM = 9;

/** Training paces in s/km by Daniels intensity (L = long run). Any subset. */
export type AltitudePaceInput = Partial<Record<'E' | 'L' | 'M' | 'T' | 'I' | 'R', number>>;

export interface AltitudeTrainingPaces {
  altitudeM: number;
  /** 0 at or below 750 m, 1 at 2100 m and above. */
  scale: number;
  /** The adjusted paces, s/km (same keys as the input). */
  paces: AltitudePaceInput;
  /** Seconds per km added to I and T (E, L, M and R are unchanged). */
  addedSecPerKm: { I: number; T: number };
  /** Altitude above {@link ALTITUDE_TABLE_MAX_M}: held at the full adjustment. */
  outsideSource: boolean;
}

/**
 * Training paces at altitude (DRF4 ch. 6): E and L by feel (unchanged), R
 * unchanged (lengthen the recoveries instead), I +3-4 s/400 m, T +8-10 s/km at
 * about 2100-2250 m. Daniels gives no M adjustment, so M is unchanged (run it
 * by feel). The adjustment scales linearly from 0 at 750 m to the full amount
 * at 2100 m (engineering default) and is held there above.
 *
 * @throws RangeError for a non-finite altitude or a non-positive pace.
 */
export function altitudeTrainingPaceAdjust(
  paces: AltitudePaceInput,
  altitudeM: number,
): AltitudeTrainingPaces {
  if (!Number.isFinite(altitudeM)) throw new RangeError('Altitude must be a number of metres.');
  for (const [k, v] of Object.entries(paces)) {
    if (v !== undefined && (!Number.isFinite(v) || v <= 0)) {
      throw new RangeError(`${k} pace must be a positive number of s/km.`);
    }
  }
  const raw =
    (altitudeM - ALTITUDE_THRESHOLD_M) / (ALTITUDE_TRAINING_REFERENCE_M - ALTITUDE_THRESHOLD_M);
  const scale = Math.min(1, Math.max(0, raw));
  const added = { I: ALTITUDE_I_PACE_SEC_PER_KM * scale, T: ALTITUDE_T_PACE_SEC_PER_KM * scale };
  const out: AltitudePaceInput = { ...paces };
  if (out.I !== undefined) out.I += added.I;
  if (out.T !== undefined) out.T += added.T;
  return {
    altitudeM,
    scale,
    paces: out,
    addedSecPerKm: added,
    outsideSource: altitudeM > ALTITUDE_TABLE_MAX_M,
  };
}

// ---------------------------------------------------------------------------
// Heat cross-check (DRF4 ch. 6, Table 6.2)
// ---------------------------------------------------------------------------

/** DRF4 ch. 6, Table 6.2: marathon time rises from this temperature, °C (55 °F). */
export const DANIELS_HEAT_THRESHOLD_C = 12.8;
/** DRF4 ch. 6, Table 6.2: the table's top temperature, °C (90 °F); Stride clamps here. */
export const DANIELS_HEAT_MAX_C = 32.2;
/** DRF4 ch. 6, Table 6.2: fraction of marathon time added per °C above the threshold (0.278%). */
export const DANIELS_HEAT_PER_DEG_C = 0.00278;

/**
 * Daniels' marathon heat factor (DRF4 ch. 6, Table 6.2): multiply a marathon
 * time by `1 + 0.00278 * (tempC - 12.8)` above 12.8 °C (clamped at 32.2 °C).
 *
 * **Cross-check only.** Stride's temperature + dew point model
 * (`heatAdjustmentPct` in `heat.ts`, RACE-022) is primary; tests compare the
 * two, and no code path applies this factor (or applies both).
 */
export function danielsMarathonHeatFactor(tempC: number): number {
  if (!Number.isFinite(tempC)) throw new RangeError('Temperature must be a number.');
  const over = Math.min(tempC, DANIELS_HEAT_MAX_C) - DANIELS_HEAT_THRESHOLD_C;
  return 1 + DANIELS_HEAT_PER_DEG_C * Math.max(0, over);
}

// ---------------------------------------------------------------------------
// Conditions normalisation (DRF4 ch. 5)
// ---------------------------------------------------------------------------

/**
 * Engineering default: the race distance assumed when normalising a VDOT whose
 * race distance is not given (10 km, a common VDOT source). Table 6.1 needs a
 * race time, which comes from the VDOT and this distance.
 */
export const NORMALIZE_DEFAULT_DISTANCE_M = 10_000;

export interface VdotConditions {
  /** Race altitude, metres. */
  altitudeM?: number;
  /** Air temperature, °C. Heat is only normalised together with `dewPointC`. */
  tempC?: number;
  /** Dew point, °C (Stride's heat model needs both). */
  dewPointC?: number;
  /** The race distance the VDOT came from, m. Default {@link NORMALIZE_DEFAULT_DISTANCE_M}. */
  distanceM?: number;
}

export interface VdotConditionAdjustment {
  kind: 'altitude' | 'heat';
  /** Whether this adjustment changed the normalised VDOT. */
  applied: boolean;
  /** Seconds the condition added to the race (0 when not applied). */
  addedSec: number;
  outsideSource: boolean;
  extrapolated: boolean;
  /** Why, in plain words. Part of the contract. */
  note: string;
}

export interface NormalizedVdot {
  /** The VDOT as raced. Never replaced. */
  raw: number;
  /** The sea-level, neutral-weather equivalent (equal to `raw` when nothing applies). */
  normalized: number;
  adjustments: VdotConditionAdjustment[];
}

/**
 * A VDOT normalised to sea level and neutral weather, next to the raw value
 * (DRF4 ch. 5: compare like with like). The race time is predicted from the
 * raw VDOT and `distanceM`; altitude (Table 6.1) and heat (Stride's
 * temperature + dew point model, RACE-022) each remove their added seconds,
 * and the VDOT of the faster equivalent time is `normalized`.
 *
 * Heat needs both `tempC` and `dewPointC`; a temperature alone is recorded but
 * not applied (Daniels' temperature-only Table 6.2 is a cross-check, never
 * applied). The raw value is always returned unchanged.
 *
 * @throws RangeError for a non-positive VDOT or invalid conditions.
 */
export function normalizeVdotForConditions(
  raw: number,
  conditions: VdotConditions = {},
): NormalizedVdot {
  if (!Number.isFinite(raw) || raw <= 0) throw new RangeError('VDOT must be a positive number.');
  const distanceM = conditions.distanceM ?? NORMALIZE_DEFAULT_DISTANCE_M;
  if (!Number.isFinite(distanceM) || distanceM <= 0) {
    throw new RangeError('Race distance must be a positive number of metres.');
  }
  const raceSec = predictRaceTimeSec(raw, distanceM);
  const adjustments: VdotConditionAdjustment[] = [];
  let seaLevelSec = raceSec;

  if (conditions.altitudeM !== undefined) {
    // Table 6.1 is indexed by the sea-level time; invert by fixed point (it converges in a few steps).
    let guess = raceSec;
    let adj = altitudeRaceAdjustmentSec(guess, conditions.altitudeM, { distanceM });
    for (let i = 0; i < 50; i++) {
      const next = raceSec - adj.addedSec;
      if (Math.abs(next - guess) < 1e-9) break;
      guess = next;
      adj = altitudeRaceAdjustmentSec(guess, conditions.altitudeM, { distanceM });
    }
    const applied = adj.addedSec > 0;
    seaLevelSec = raceSec - adj.addedSec;
    adjustments.push({
      kind: 'altitude',
      applied,
      addedSec: adj.addedSec,
      outsideSource: adj.outsideSource,
      extrapolated: adj.extrapolated,
      note: applied
        ? `Altitude ${conditions.altitudeM} m added ${adj.addedSec.toFixed(1)} s (Daniels Table 6.1).`
        : `No altitude cost at ${conditions.altitudeM} m for this race.`,
    });
  }

  if (conditions.tempC !== undefined) {
    if (conditions.dewPointC === undefined) {
      adjustments.push({
        kind: 'heat',
        applied: false,
        addedSec: 0,
        outsideSource: false,
        extrapolated: false,
        note: 'Heat needs both temperature and dew point; not applied.',
      });
    } else {
      const heat = heatAdjustmentPct(conditions.tempC, conditions.dewPointC);
      if (heat.notRecommended || heat.pct === null) {
        adjustments.push({
          kind: 'heat',
          applied: false,
          addedSec: 0,
          outsideSource: true,
          extrapolated: false,
          note: `Temperature + dew point ${heat.sumF} °F is beyond the heat table; not applied.`,
        });
      } else {
        const neutralSec = seaLevelSec / (1 + heat.pct / 100);
        const addedSec = seaLevelSec - neutralSec;
        seaLevelSec = neutralSec;
        adjustments.push({
          kind: 'heat',
          applied: heat.pct > 0,
          addedSec,
          outsideSource: false,
          extrapolated: false,
          note:
            heat.pct > 0
              ? `Heat (${heat.sumF} °F temperature + dew point) added ${heat.pct}%.`
              : `No heat cost at ${heat.sumF} °F temperature + dew point.`,
        });
      }
    }
  }

  const changed = adjustments.some((a) => a.applied);
  return {
    raw,
    normalized: changed ? vdotFromEffort(distanceM, seaLevelSec) : raw,
    adjustments,
  };
}
