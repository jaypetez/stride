package org.stride.feature.fitness

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import kotlin.math.abs
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.METRIC_CHANGE_SHORT_DAYS
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricChange
import org.stride.core.shared.metrics.MetricDirection
import org.stride.core.shared.metrics.MetricGroup
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.MetricUnit
import org.stride.core.shared.metrics.metricDefinition
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.shared.metrics.paceIn
import org.stride.core.shared.metrics.stopped
import org.stride.core.shared.today.PAUSED_FOR_NOW
import org.stride.core.ui.Format
import org.stride.core.ui.progress.metricNameRes

/*
 * NAV-020: the words around the engine's numbers. Every value, status, change and empty reason is the engine's
 * (core:shared `metricTiles` / `metricDetail`, already rounded to the catalogue's decimals); this file only prints them
 * with the app's formatters (units, durations, paces) and the metric's labels from strings.xml.
 */

/** A metric's display name. The race estimate names its distance (the goal race's, else 10K), a custom one in [units]. */
@Composable
internal fun metricName(id: MetricId, predictionDistanceM: Double?, units: UnitSystem): String = when (id) {
    MetricId.RACE_PREDICTION ->
        predictionDistanceM
            ?.let { stringResource(R.string.metric_race_prediction_at, raceLabel(it, units)) }
            ?: stringResource(metricNameRes(id))

    else -> stringResource(metricNameRes(id))
}

/** The group heading. */
@StringRes
internal fun groupTitleRes(group: MetricGroup): Int = when (group) {
    MetricGroup.FORM_LOAD -> R.string.progress_group_form_load
    MetricGroup.BODY -> R.string.progress_group_body
    MetricGroup.PERFORMANCE -> R.string.progress_group_performance
    MetricGroup.HISTORY -> R.string.progress_group_history
}

/** The range switch's label and its spoken form. */
internal fun rangeLabelRes(range: MetricRange): Pair<Int, Int> = when (range) {
    MetricRange.FOUR_WEEKS -> R.string.metric_range_4w to R.string.metric_range_4w_spoken
    MetricRange.THREE_MONTHS -> R.string.metric_range_3m to R.string.metric_range_3m_spoken
    MetricRange.ONE_YEAR -> R.string.metric_range_1y to R.string.metric_range_1y_spoken
    MetricRange.ALL -> R.string.metric_range_all to R.string.metric_range_all_spoken
}

/** A value as shown ([text] and [unit]) and as spoken ([spoken], the unit in full). */
internal data class MetricValueText(val text: String, val unit: String?, val spoken: String)

/** The engine's value [v] of metric [id] in [units]: the number as the engine rounded it, its unit, its spoken form. */
@Composable
internal fun metricValueText(id: MetricId, v: Double, units: UnitSystem): MetricValueText =
    LocalResources.current.metricValueText(id, v, units)

/** The same outside composition, for a chart that words each value as it is stepped to. Form is [signed]. */
internal fun Resources.metricValueText(
    id: MetricId,
    v: Double,
    units: UnitSystem,
    signed: Boolean = id == MetricId.FORM
): MetricValueText {
    val def = metricDefinition(id)
    val imperial = units == UnitSystem.IMPERIAL
    val number = if (signed) Format.signed(v, def.decimals) else Format.number(v, def.decimals)
    val spokenNumber = if (v < 0) getString(R.string.metric_spoken_minus, Format.number(abs(v), def.decimals)) else number
    return when (def.unit) {
        MetricUnit.TSS_PER_DAY, MetricUnit.RATIO, MetricUnit.VDOT -> MetricValueText(number, null, spokenNumber)

        MetricUnit.BPM -> MetricValueText(
            number,
            getString(R.string.metric_unit_bpm),
            getString(R.string.metric_spoken_bpm, number)
        )

        MetricUnit.MS -> MetricValueText(number, getString(R.string.metric_unit_ms), getString(R.string.metric_spoken_ms, number))

        MetricUnit.HOURS -> MetricValueText(
            number,
            getString(R.string.metric_unit_hours),
            getString(R.string.metric_spoken_hours, number)
        )

        MetricUnit.PERCENT -> MetricValueText(
            number,
            getString(R.string.metric_unit_percent),
            getString(R.string.metric_spoken_percent, number)
        )

        MetricUnit.SECONDS -> Format.duration(v).let { MetricValueText(it, null, it) }

        MetricUnit.SEC_PER_KM -> Format.paceFromSecPerKm(v, units).let { pace ->
            MetricValueText(
                pace,
                Format.paceUnit(units),
                getString(if (imperial) R.string.metric_spoken_per_mile else R.string.metric_spoken_per_km, pace)
            )
        }

        MetricUnit.KM -> Format.distance(v * METRES_PER_KM, units, def.decimals).let { d ->
            MetricValueText(
                d,
                Format.distanceUnit(units),
                getString(if (imperial) R.string.metric_spoken_miles else R.string.metric_spoken_km, d)
            )
        }

        MetricUnit.WEEKS -> v.toInt().let { weeks ->
            MetricValueText(
                number,
                getQuantityString(R.plurals.metric_unit_weeks, weeks),
                getQuantityString(R.plurals.metric_spoken_weeks, weeks, number)
            )
        }
    }
}

/** The size of a change (no sign: the arrow and the words carry the direction), in the metric's unit. */
@Composable
private fun deltaText(id: MetricId, delta: Double, units: UnitSystem): String {
    val def = metricDefinition(id)
    val size = abs(delta)
    return when (def.unit) {
        MetricUnit.SECONDS -> Format.duration(size)

        // The delta is in the runner's unit already ([paceIn]).
        MetricUnit.SEC_PER_KM -> Format.duration(size)

        MetricUnit.KM -> Format.distance(size * METRES_PER_KM, units, def.decimals)

        else -> {
            val v = LocalResources.current.metricValueText(id, size, units, signed = false)
            listOfNotNull(v.text, v.unit).joinToString(" ")
        }
    }
}

/** The change line as shown (with an arrow) and as spoken (in words); null without a change. */
@Composable
internal fun metricChangeText(id: MetricId, stored: MetricChange?, units: UnitSystem): Pair<String, String>? {
    if (stored == null) return null
    val change = if (metricDefinition(id).unit == MetricUnit.SEC_PER_KM) stored.paceIn(units) else stored
    val week = change.days == METRIC_CHANGE_SHORT_DAYS
    val size = deltaText(id, change.delta, units)
    return when (change.direction) {
        MetricDirection.UP -> stringResource(if (week) R.string.metric_change_up_week else R.string.metric_change_up_month, size) to
            stringResource(if (week) R.string.metric_spoken_up_week else R.string.metric_spoken_up_month, size)

        MetricDirection.DOWN -> stringResource(if (week) R.string.metric_change_down_week else R.string.metric_change_down_month, size) to
            stringResource(if (week) R.string.metric_spoken_down_week else R.string.metric_spoken_down_month, size)

        MetricDirection.FLAT -> stringResource(if (week) R.string.metric_change_flat_week else R.string.metric_change_flat_month).let {
            it to it
        }
    }
}

/** Everything a tile or headline shows, in words. */
internal data class MetricTileText(
    val name: String,
    val value: MetricValueText?,
    val status: String?,
    val change: Pair<String, String>?,
    /** Why there is no value: the engine's empty reason, or that training is stopped. */
    val empty: String?,
    /** There is a number, but not while training is [stopped]. */
    val stopped: Boolean = false
) {
    /** The one spoken label: name, value with its unit in full, status, change (or the empty reason). */
    fun spoken(noData: String): String = if (empty != null) {
        listOfNotNull(name, noData.takeUnless { stopped }, empty).joinToString(", ")
    } else {
        listOfNotNull(name, value?.spoken, status, change?.second).joinToString(", ")
    }
}

@Composable
internal fun metricTileText(tile: MetricTile, units: UnitSystem, predictionDistanceM: Double?): MetricTileText = MetricTileText(
    name = metricName(tile.id, predictionDistanceM, units),
    value = tile.value?.let { metricValueText(tile.id, it, units) },
    status = metricStatusWord(tile.id, tile.statusKey),
    change = metricChangeText(tile.id, tile.change, units),
    empty = if (tile.stopped) PAUSED_FOR_NOW else tile.emptyReason?.let { METRIC_EMPTY_TEXT[it] },
    stopped = tile.stopped
)

private const val METRES_PER_KM = 1000.0
