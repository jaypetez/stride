package org.stride.core.shared.coach

import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.model.UnitSystem
import org.stride.core.science.util.jsToFixed
import org.stride.core.shared.metrics.MetricChange
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricUnit
import org.stride.core.shared.metrics.metricDefinition
import org.stride.core.shared.metrics.metricExplanation
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.shared.metrics.paceIn

/*
 * NAV-022: the facts of one Progress metric, for "Ask the coach about this" on its page. Every value is the engine's
 * own (`metricDetail`: the headline tile, its change and the range's series), already rounded to the catalogue's
 * decimals; this file only converts km and s/km into the runner's unit and summarises the series (first, last, lowest,
 * highest), so the coach never sees a number the metric page did not compute.
 */

/** One metric's FACTS: the hub tile, its change, the page's explanation and a summary of the range's series. */
@Serializable
data class MetricFacts(
    /** The engine's metric id (`form`, `loadRatio`, …). */
    val metric: String,
    val group: String,
    /** The unit key of every number below: the catalogue's, with km / s per km in the runner's unit. */
    val unit: String,
    @SerialName("as_of") val asOf: String,
    val value: Double? = null,
    /** A time or pace value as the app prints it (m:ss, h:mm:ss), so the coach can quote it. */
    @SerialName("value_text") val valueText: String? = null,
    val status: String? = null,
    @SerialName("status_word") val statusWord: String? = null,
    val change: MetricChangeFacts? = null,
    /** Why the metric has no value (`noReadings`, …); null when it has one. */
    @SerialName("no_data_reason") val noDataReason: String? = null,
    /** "What it means" on the metric page, distances and paces in the runner's unit. */
    val explanation: String? = null,
    @SerialName("explanation_values") val explanationValues: Map<String, Double> = emptyMap(),
    val series: MetricSeriesFacts? = null
)

/** The tile's change: [from] [days] days ago to [to] today. */
@Serializable
data class MetricChangeFacts(val days: Int, val from: Double, val to: Double, val delta: Double, val direction: String)

/** The detail series over [range] (`3m`, …), [from]..[to]: its point count and first, last, lowest and highest values. */
@Serializable
data class MetricSeriesFacts(
    val range: String,
    val cadence: String,
    val from: String,
    val to: String,
    val points: Int,
    val first: Double? = null,
    val last: Double? = null,
    val lowest: Double? = null,
    val highest: Double? = null
)

private const val METRES_PER_MILE = 1609.344
private const val KM_PER_MILE = METRES_PER_MILE / 1000.0
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L

/** Facts about one metric's page ([detail], from `metricDetail`), with distances and paces in [units]. */
fun buildMetricFacts(detail: MetricDetail, units: UnitSystem): CoachFacts {
    val def = metricDefinition(detail.id)
    val tile = detail.headline
    val imperial = units == UnitSystem.IMPERIAL
    val unit = when {
        imperial && def.unit == MetricUnit.KM -> "mi"
        imperial && def.unit == MetricUnit.SEC_PER_KM -> "secPerMi"
        else -> def.unit.wire
    }
    val decimals = if (def.unit == MetricUnit.KM && imperial) maxOf(def.decimals, 1) else def.decimals

    /** An engine value in the runner's unit (the engine's own number for every other unit). */
    fun inUnits(v: Double): Double = when {
        imperial && def.unit == MetricUnit.KM -> jsToFixed(v / KM_PER_MILE, decimals) + 0.0
        def.unit == MetricUnit.SEC_PER_KM -> jsToFixed(if (imperial) v * KM_PER_MILE else v, 0) + 0.0
        else -> v
    }
    val value = tile.value?.let(::inUnits)
    val values = detail.series.mapNotNull { it.value?.let(::inUnits) }
    return CoachFacts(
        subject = CoachFacts.SUBJECT_METRIC,
        distanceUnit = unitLabel(units),
        metric = MetricFacts(
            metric = detail.id.wire,
            group = def.group.wire,
            unit = unit,
            asOf = detail.asOf,
            value = value,
            valueText = value?.let { if (def.unit == MetricUnit.SECONDS || def.unit == MetricUnit.SEC_PER_KM) clock(it) else null },
            status = tile.statusKey,
            statusWord = metricStatusWord(detail.id, tile.statusKey),
            change = tile.change?.let { changeFacts(it.shownIn(def.unit, units, ::inUnits), decimals) },
            noDataReason = tile.emptyReason?.wire,
            explanation = metricExplanation(detail, units),
            explanationValues = wholePaces(detail.explanationValues),
            series = detail.from?.let { from ->
                MetricSeriesFacts(
                    range = detail.range.wire,
                    cadence = detail.cadence.wire,
                    from = from,
                    to = detail.asOf,
                    points = values.size,
                    first = values.firstOrNull(),
                    last = values.lastOrNull(),
                    lowest = values.minOrNull(),
                    highest = values.maxOrNull()
                )
            }
        )
    )
}

/** This change in the runner's unit. A pace's is between the two paces as they are printed, its direction too. */
private fun MetricChange.shownIn(unit: MetricUnit, units: UnitSystem, inUnits: (Double) -> Double): MetricChange =
    if (unit == MetricUnit.SEC_PER_KM) paceIn(units) else copy(from = inUnits(from), to = inUnits(to))

private fun changeFacts(shown: MetricChange, decimals: Int) = MetricChangeFacts(
    days = shown.days,
    from = shown.from,
    to = shown.to,
    delta = jsToFixed(shown.to - shown.from, decimals) + 0.0,
    direction = shown.direction.name.lowercase()
)

/** [values] with the paces in whole seconds: they keep decimals only until they are printed. */
private fun wholePaces(values: Map<String, Double>): Map<String, Double> =
    values.mapValues { (name, v) -> if (name.endsWith("SecPerKm")) jsToFixed(v, 0) else v }

/** Seconds as m:ss, or h:mm:ss from an hour up. */
private fun clock(seconds: Double): String {
    val s = seconds.roundToLong()
    val mmss = "${(s % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE}:${(s % SECONDS_PER_MINUTE).toString().padStart(2, '0')}"
    if (s < SECONDS_PER_HOUR) return mmss
    return "${s / SECONDS_PER_HOUR}:${mmss.padStart(5, '0')}"
}
