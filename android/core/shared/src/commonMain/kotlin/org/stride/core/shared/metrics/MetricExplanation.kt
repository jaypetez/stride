package org.stride.core.shared.metrics

import org.stride.core.model.UnitSystem
import org.stride.core.science.race.standardDistanceLabel
import org.stride.core.science.util.formatFixed
import org.stride.core.science.util.jsNumberString
import org.stride.core.science.util.jsToFixed
import org.stride.core.science.vdot.formatRaceTime

private const val METRES_PER_MILE = 1609.344
private const val METRES_PER_KM = 1000.0

/** "What it means" on [detail]'s page, distances and paces in [units]; null when the detail has none. */
fun metricExplanation(detail: MetricDetail, units: UnitSystem): String? =
    metricExplanation(detail.explanationKey, detail.explanationValues, units)

/** The template of [key] with [values] in [units]; null without a key or for an unknown one. Mirrors view.ts#metricExplanation. */
fun metricExplanation(key: String?, values: Map<String, Double>, units: UnitSystem): String? {
    val template = key?.let { METRIC_EXPLANATIONS[it] } ?: return null
    val unit = if (units == UnitSystem.IMPERIAL) "mi" else "km"
    val texts = values.mapValues { (name, value) -> explanationText(name, value, units, unit) }
    return fillMetricText(template, texts + mapOf("perUnit" to "/$unit", "distanceUnit" to unit))
}

/** One value as its template prints it: times and paces as a clock, distances in the runner's [unit]. */
private fun explanationText(name: String, value: Double, units: UnitSystem, unit: String): String = when {
    name.endsWith("SecPerKm") ->
        formatRaceTime(if (units == UnitSystem.IMPERIAL) value * METRES_PER_MILE / METRES_PER_KM else value)

    name == "medianSec" || name == "lowSec" || name == "highSec" -> formatRaceTime(value)

    name == "distanceM" -> standardDistanceLabel(value) ?: "${distance(value / METRES_PER_KM, units)} $unit"

    name == "km" || name == "previousKm" -> distance(value, units)

    else -> jsNumberString(value)
}

private fun distance(km: Double, units: UnitSystem): String =
    formatFixed(jsToFixed(if (units == UnitSystem.IMPERIAL) km * METRES_PER_KM / METRES_PER_MILE else km, 1), 1)
