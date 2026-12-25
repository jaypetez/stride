package org.stride.core.science.heat

import kotlinx.serialization.Serializable
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * Heat-adjusted pacing (RACE-022): temperature + dew point (°F) read off a pace-slowdown table, interpolated
 * linearly between the band edges. Mirrors packages/core/src/science/heat.ts (heatConditionsError,
 * heatAdjustmentPct and heatAdjustPace). The adjustment only ever slows a pace.
 */

/** `[sumF, pct]` band edges of the temperature + dew point table, ascending. Mirrors heat.ts#HEAT_BANDS. */
val HEAT_BANDS: List<Pair<Double, Double>> = listOf(
    100.0 to 0.0,
    110.0 to 0.5,
    120.0 to 1.0,
    130.0 to 2.0,
    140.0 to 3.0,
    150.0 to 4.5,
    160.0 to 6.0,
    170.0 to 8.0,
    180.0 to 10.0
)

/** Above this temperature + dew point (°F) hard running is not recommended. */
const val HEAT_NOT_RECOMMENDED_ABOVE_F = 180.0
const val HEAT_TEMP_MIN_C = -50.0
const val HEAT_TEMP_MAX_C = 60.0
const val HEAT_DEW_POINT_MIN_C = -60.0

/** °C -> °F. */
fun celsiusToFahrenheit(c: Double): Double = c * 9 / 5 + 32

/** Why the conditions are unusable, or null when they are fine. Mirrors heat.ts#heatConditionsError. */
fun heatConditionsError(tempC: Double, dewPointC: Double): String? = when {
    !tempC.isFinite() || tempC < HEAT_TEMP_MIN_C || tempC > HEAT_TEMP_MAX_C -> "Temperature must be a number between -50 and 60 °C."
    !dewPointC.isFinite() || dewPointC < HEAT_DEW_POINT_MIN_C -> "Dew point must be a number of at least -60 °C."
    dewPointC > tempC -> "Dew point cannot be higher than the temperature."
    else -> null
}

/**
 * The heat adjustment for the conditions: the 1-dp °F sum and the 1-dp slowdown percent, or `notRecommended` (pct null)
 * above 180 °F. Throws [IllegalArgumentException] when [heatConditionsError] rejects the inputs. Mirrors
 * heat.ts#heatAdjustmentPct.
 */
fun heatAdjustmentPct(tempC: Double, dewPointC: Double): HeatAdjustment {
    heatConditionsError(tempC, dewPointC)?.let { throw IllegalArgumentException(it) }
    val sumF = toFixed(celsiusToFahrenheit(tempC) + celsiusToFahrenheit(dewPointC), 1)
    if (sumF > HEAT_NOT_RECOMMENDED_ABOVE_F) return HeatAdjustment(tempC, dewPointC, sumF, pct = null, notRecommended = true)
    return HeatAdjustment(tempC, dewPointC, sumF, pct = toFixed(interpolatePct(sumF), 1), notRecommended = false)
}

private fun interpolatePct(sumF: Double): Double {
    if (sumF <= HEAT_BANDS.first().first) return 0.0
    for (i in 1 until HEAT_BANDS.size) {
        val (hiF, hiPct) = HEAT_BANDS[i]
        if (sumF <= hiF) {
            val (loF, loPct) = HEAT_BANDS[i - 1]
            return loPct + ((sumF - loF) / (hiF - loF)) * (hiPct - loPct)
        }
    }
    return HEAT_BANDS.last().second
}

/**
 * A heat-adjusted pace: the slower target in whole s/km, or no pace when hard running is not recommended. Mirrors
 * heat.ts#HeatAdjustedPace.
 */
@Serializable
data class HeatAdjustedPace(
    val tempC: Double,
    val dewPointC: Double,
    val sumF: Double,
    val pct: Double?,
    val notRecommended: Boolean,
    val paceSecPerKm: Double?
)

/**
 * Slows [paceSecPerKm] for the conditions (`round(pace * (1 + pct / 100))`); null pace above the table (run by effort).
 * Throws [IllegalArgumentException] for bad conditions or a non-positive pace. Mirrors heat.ts#heatAdjustPace.
 */
fun heatAdjustPace(paceSecPerKm: Double, tempC: Double, dewPointC: Double): HeatAdjustedPace {
    require(paceSecPerKm.isFinite() && paceSecPerKm > 0) { "Pace must be a positive number of seconds per km." }
    val adj = heatAdjustmentPct(tempC, dewPointC)
    val pace = adj.pct?.let { jsRound(paceSecPerKm * (1 + it / 100)) }
    return HeatAdjustedPace(adj.tempC, adj.dewPointC, adj.sumF, adj.pct, adj.notRecommended, pace)
}
