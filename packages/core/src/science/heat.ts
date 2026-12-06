import type { HeatAdjustment } from '@stride/schemas';

/**
 * Heat-adjusted pacing (RACE-022).
 *
 * Running in heat and humidity slows you down at the same effort. The widely
 * used runner's rule of thumb adds the air temperature and the dew point, both
 * in °F, and reads a pace slowdown off this table (popularised by Mark Hadley's
 * "temperature + dew point" chart, reproduced by many coaching sites):
 *
 *   temp °F + dew point °F | pace adjustment
 *   -----------------------+-----------------------------------
 *   100 or less            | no adjustment
 *   101 - 110              | 0% - 0.5%
 *   111 - 120              | 0.5% - 1.0%
 *   121 - 130              | 1.0% - 2.0%
 *   131 - 140              | 2.0% - 3.0%
 *   141 - 150              | 3.0% - 4.5%
 *   151 - 160              | 4.5% - 6.0%
 *   161 - 170              | 6.0% - 8.0%
 *   171 - 180              | 8.0% - 10.0%
 *   above 180              | hard running not recommended
 *
 * Stride turns the bands into one continuous, monotonic curve: linear
 * interpolation between the band edges in {@link HEAT_BANDS} (100 -> 0%,
 * 110 -> 0.5%, ..., 180 -> 10%). Above {@link HEAT_NOT_RECOMMENDED_ABOVE_F} there is
 * no pace: the result is `notRecommended`.
 *
 * The athlete supplies temperature and dew point (no weather API). Everything
 * is computed here; the coach only ever sees the resulting numbers.
 */

/** `[sumF, pct]` band edges of the temperature + dew point table, ascending. */
export const HEAT_BANDS: ReadonlyArray<readonly [number, number]> = [
  [100, 0],
  [110, 0.5],
  [120, 1],
  [130, 2],
  [140, 3],
  [150, 4.5],
  [160, 6],
  [170, 8],
  [180, 10],
];

/** Above this temperature + dew point (°F) hard running is not recommended. */
export const HEAT_NOT_RECOMMENDED_ABOVE_F = 180;
/** Accepted air temperature range, °C. */
export const HEAT_TEMP_MIN_C = -50;
export const HEAT_TEMP_MAX_C = 60;
/** Lowest accepted dew point, °C (the upper bound is the air temperature). */
export const HEAT_DEW_POINT_MIN_C = -60;

const r1 = (x: number): number => Number(x.toFixed(1));

/** °C -> °F. */
export function celsiusToFahrenheit(c: number): number {
  return (c * 9) / 5 + 32;
}

/**
 * Why `tempC` / `dewPointC` are not usable conditions, or `null` when they are.
 * The dew point can never exceed the air temperature (at 100% humidity they
 * are equal). Surfaces (CLI, API, web) show this message as-is.
 */
export function heatConditionsError(tempC: number, dewPointC: number): string | null {
  if (!Number.isFinite(tempC) || tempC < HEAT_TEMP_MIN_C || tempC > HEAT_TEMP_MAX_C) {
    return `Temperature must be a number between ${HEAT_TEMP_MIN_C} and ${HEAT_TEMP_MAX_C} °C.`;
  }
  if (!Number.isFinite(dewPointC) || dewPointC < HEAT_DEW_POINT_MIN_C) {
    return `Dew point must be a number of at least ${HEAT_DEW_POINT_MIN_C} °C.`;
  }
  if (dewPointC > tempC) {
    return 'Dew point cannot be higher than the temperature.';
  }
  return null;
}

/**
 * The heat adjustment for the given conditions: the °F sum (1 dp) and the pace
 * slowdown percent (1 dp), or `notRecommended` (pct `null`) above 180 °F.
 * The band lookup uses the 1-dp sum, so the reported sum always reproduces the
 * reported percent. Non-decreasing in both temperature and dew point.
 *
 * @throws RangeError when {@link heatConditionsError} rejects the inputs.
 */
export function heatAdjustmentPct(tempC: number, dewPointC: number): HeatAdjustment {
  const error = heatConditionsError(tempC, dewPointC);
  if (error) throw new RangeError(error);
  const sumF = r1(celsiusToFahrenheit(tempC) + celsiusToFahrenheit(dewPointC));
  const base = { tempC, dewPointC, sumF };
  if (sumF > HEAT_NOT_RECOMMENDED_ABOVE_F) return { ...base, pct: null, notRecommended: true };
  return { ...base, pct: r1(interpolatePct(sumF)), notRecommended: false };
}

function interpolatePct(sumF: number): number {
  const [firstF] = HEAT_BANDS[0];
  if (sumF <= firstF) return 0;
  for (let i = 1; i < HEAT_BANDS.length; i++) {
    const [hiF, hiPct] = HEAT_BANDS[i];
    if (sumF <= hiF) {
      const [loF, loPct] = HEAT_BANDS[i - 1];
      return loPct + ((sumF - loF) / (hiF - loF)) * (hiPct - loPct);
    }
  }
  return HEAT_BANDS[HEAT_BANDS.length - 1][1];
}

/** A heat-adjusted pace: the slower target, or no pace when hard running is not recommended. */
export interface HeatAdjustedPace extends HeatAdjustment {
  /** The adjusted pace, whole s/km (`round(pace * (1 + pct / 100))`); `null` when `notRecommended`. */
  paceSecPerKm: number | null;
}

/**
 * Slow `paceSecPerKm` (s/km) for the conditions. Above the top band there is
 * no pace (`paceSecPerKm: null`, `notRecommended: true`): run by effort, or not
 * hard at all.
 *
 * @throws RangeError for invalid conditions or a non-positive pace.
 */
export function heatAdjustPace(
  paceSecPerKm: number,
  tempC: number,
  dewPointC: number,
): HeatAdjustedPace {
  if (!Number.isFinite(paceSecPerKm) || paceSecPerKm <= 0) {
    throw new RangeError('Pace must be a positive number of seconds per km.');
  }
  const adj = heatAdjustmentPct(tempC, dewPointC);
  if (adj.pct === null) return { ...adj, paceSecPerKm: null };
  return { ...adj, paceSecPerKm: Math.round(paceSecPerKm * (1 + adj.pct / 100)) };
}
