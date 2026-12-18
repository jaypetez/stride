package org.stride.feature.fitness

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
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
import org.stride.core.ui.Format

/*
 * NAV-020: the words around the engine's numbers. Every value, status, change and empty reason is the engine's
 * (core:shared `metricTiles` / `metricDetail`, already rounded to the catalogue's decimals); this file only prints them
 * with the app's formatters (units, durations, paces) and the metric's labels from strings.xml.
 */

/** A metric's display name. The race estimate names its distance (the goal race's, else 10K). */
@Composable
internal fun metricName(id: MetricId, predictionDistanceM: Double? = null): String = when (id) {
    MetricId.FORM -> stringResource(R.string.metric_form)

    MetricId.FITNESS -> stringResource(R.string.metric_fitness)

    MetricId.FATIGUE -> stringResource(R.string.metric_fatigue)

    MetricId.LOAD_RATIO -> stringResource(R.string.metric_load_ratio)

    MetricId.RESTING_HR -> stringResource(R.string.metric_resting_hr)

    MetricId.HRV -> stringResource(R.string.metric_hrv)

    MetricId.SLEEP -> stringResource(R.string.metric_sleep)

    MetricId.VDOT -> stringResource(R.string.metric_vdot)

    MetricId.RACE_PREDICTION -> predictionDistanceM?.let { raceLabelRes(it) }
        ?.let { stringResource(R.string.metric_race_prediction_at, stringResource(it)) }
        ?: stringResource(R.string.metric_race_prediction)

    MetricId.TRAINING_PACES -> stringResource(R.string.metric_training_paces)

    MetricId.WEEKLY_VOLUME -> stringResource(R.string.metric_weekly_volume)

    MetricId.INTENSITY -> stringResource(R.string.metric_intensity)

    MetricId.STREAK -> stringResource(R.string.metric_streak)
}

/** The group heading. */
@StringRes
internal fun groupTitleRes(group: MetricGroup): Int = when (group) {
    MetricGroup.FORM_LOAD -> R.string.progress_group_form_load
    MetricGroup.BODY -> R.string.progress_group_body
    MetricGroup.PERFORMANCE -> R.string.progress_group_performance
    MetricGroup.HISTORY -> R.string.progress_group_history
}

/** How Stride works a metric out: one sentence, no numbers. */
@StringRes
internal fun methodRes(id: MetricId): Int = when (id) {
    MetricId.FORM -> R.string.metric_method_form
    MetricId.FITNESS -> R.string.metric_method_fitness
    MetricId.FATIGUE -> R.string.metric_method_fatigue
    MetricId.LOAD_RATIO -> R.string.metric_method_load_ratio
    MetricId.RESTING_HR -> R.string.metric_method_resting_hr
    MetricId.HRV -> R.string.metric_method_hrv
    MetricId.SLEEP -> R.string.metric_method_sleep
    MetricId.VDOT -> R.string.metric_method_vdot
    MetricId.RACE_PREDICTION -> R.string.metric_method_race_prediction
    MetricId.TRAINING_PACES -> R.string.metric_method_training_paces
    MetricId.WEEKLY_VOLUME -> R.string.metric_method_weekly_volume
    MetricId.INTENSITY -> R.string.metric_method_intensity
    MetricId.STREAK -> R.string.metric_method_streak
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
internal fun metricValueText(id: MetricId, v: Double, units: UnitSystem): MetricValueText {
    val def = metricDefinition(id)
    val imperial = units == UnitSystem.IMPERIAL
    val number = if (id == MetricId.FORM) Format.signed(v, def.decimals) else Format.number(v, def.decimals)
    val spokenNumber = if (v < 0) stringResource(R.string.metric_spoken_minus, Format.number(abs(v), def.decimals)) else number
    return when (def.unit) {
        MetricUnit.TSS_PER_DAY, MetricUnit.RATIO, MetricUnit.VDOT -> MetricValueText(number, null, spokenNumber)

        MetricUnit.BPM -> MetricValueText(
            number,
            stringResource(R.string.metric_unit_bpm),
            stringResource(R.string.metric_spoken_bpm, number)
        )

        MetricUnit.MS -> MetricValueText(number, stringResource(R.string.metric_unit_ms), stringResource(R.string.metric_spoken_ms, number))

        MetricUnit.HOURS -> MetricValueText(
            number,
            stringResource(R.string.metric_unit_hours),
            stringResource(R.string.metric_spoken_hours, number)
        )

        MetricUnit.PERCENT -> MetricValueText(
            number,
            stringResource(R.string.metric_unit_percent),
            stringResource(R.string.metric_spoken_percent, number)
        )

        MetricUnit.SECONDS -> Format.duration(v).let { MetricValueText(it, null, it) }

        MetricUnit.SEC_PER_KM -> Format.paceFromSecPerKm(v, units).let { pace ->
            MetricValueText(
                pace,
                Format.paceUnit(units),
                stringResource(if (imperial) R.string.metric_spoken_per_mile else R.string.metric_spoken_per_km, pace)
            )
        }

        MetricUnit.KM -> Format.distance(v * METRES_PER_KM, units, def.decimals).let { d ->
            MetricValueText(
                d,
                Format.distanceUnit(units),
                stringResource(if (imperial) R.string.metric_spoken_miles else R.string.metric_spoken_km, d)
            )
        }

        MetricUnit.WEEKS -> v.toInt().let { weeks ->
            MetricValueText(
                number,
                pluralStringResource(R.plurals.metric_unit_weeks, weeks),
                pluralStringResource(R.plurals.metric_spoken_weeks, weeks, number)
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

        MetricUnit.SEC_PER_KM -> Format.paceFromSecPerKm(size, units)

        MetricUnit.KM -> Format.distance(size * METRES_PER_KM, units, def.decimals)

        else -> {
            val v = metricValueText(id, size, units)
            listOfNotNull(v.text, v.unit).joinToString(" ")
        }
    }
}

/** The change line as shown (with an arrow) and as spoken (in words); null without a change. */
@Composable
internal fun metricChangeText(id: MetricId, change: MetricChange?, units: UnitSystem): Pair<String, String>? {
    if (change == null) return null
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
    /** The engine's empty reason, when the metric has no data. */
    val empty: String?
) {
    /** The one spoken label: name, value with its unit in full, status, change (or the empty reason). */
    fun spoken(noData: String): String = if (empty != null) {
        listOf(name, noData, empty).joinToString(", ")
    } else {
        listOfNotNull(name, value?.spoken, status, change?.second).joinToString(", ")
    }
}

@Composable
internal fun metricTileText(tile: MetricTile, units: UnitSystem, predictionDistanceM: Double?): MetricTileText = MetricTileText(
    name = metricName(tile.id, predictionDistanceM),
    value = tile.value?.let { metricValueText(tile.id, it, units) },
    status = metricStatusWord(tile.id, tile.statusKey),
    change = metricChangeText(tile.id, tile.change, units),
    empty = tile.emptyReason?.let { METRIC_EMPTY_TEXT[it] }
)

private const val METRES_PER_KM = 1000.0
