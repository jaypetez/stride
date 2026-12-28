package org.stride.core.shared.metrics

import kotlinx.serialization.Serializable
import org.stride.core.model.UnitSystem
import org.stride.core.shared.coach.FRESH_MIN_TSB
import org.stride.core.shared.coach.NEUTRAL_MIN_TSB
import org.stride.core.shared.coach.PRODUCTIVE_MIN_TSB
import org.stride.core.shared.fitness.ACWR_SPIKE
import org.stride.core.shared.fitness.AxisTick
import org.stride.core.shared.fitness.FitnessFormat
import org.stride.core.shared.runs.RunsFormat
import org.stride.core.shared.today.CheckInPhase

/*
 * What the Progress hub and the metric pages draw around the engine's tiles and details (#1244), so the screens only lay
 * it out (ADR 0012). Both apps take the hold, the bands and the dashed values from here; the words stay in the app, so a
 * band or a dashed value travels as a key. Only iOS reads [MetricChart.ticks]: Android's LineChart picks its own.
 */

/** What a check-in leaves of today, for the screens that show numbers. */
data class ProgressHold(
    /** Training is stopped: no training pace and no race time is shown. */
    val stopped: Boolean = false,
    /** No running today: no page says what to do with its numbers. */
    val resting: Boolean = false
) {
    companion object {
        fun of(phase: CheckInPhase?) = ProgressHold(
            stopped = phase == CheckInPhase.STOPPED,
            resting = phase == CheckInPhase.STOPPED || phase == CheckInPhase.REST
        )
    }
}

/** A tile's small line, over the normal range [normalLow]..[normalHigh] when there is one. */
@Serializable
data class MetricLine(val id: MetricId, val values: List<Double?>, val normalLow: Double? = null, val normalHigh: Double? = null)

/** The hub: every tile with its line, and the hero's days (about three months, oldest first; empty without load). */
@Serializable
data class ProgressHub(
    val asOf: String,
    val stopped: Boolean,
    val resting: Boolean,
    val tiles: List<MetricTile>,
    val lines: List<MetricLine>,
    val season: List<SeasonPoint>
)

/**
 * A shaded lane of a chart. [key] is `normal`, or for form a status key of the metric. [lowText] and [highText] are its
 * edges in words; null for form, whose lanes are cut to the axis.
 */
@Serializable
data class MetricChartBand(
    val key: String,
    val low: Double,
    val high: Double,
    val lowText: String? = null,
    val highText: String? = null
)

/** A dashed value across a chart: [key] is `spike`, `baseline` or `target`. */
@Serializable
data class MetricChartLimit(val key: String, val value: Double, val text: String)

/** A metric page's chart, beside the page's own series. */
@Serializable
data class MetricChart(
    /** The 7-day trend, one value a day of the series; null for a metric that is not noisy, which draws its series. */
    val trend: List<Double?>? = null,
    /** The last day of the series with a value: the headline's. */
    val latest: Int,
    /** Bars instead of a line. */
    val bars: Boolean = false,
    /** Smaller is better and drawn higher: a time or a pace. */
    val inverted: Boolean = false,
    val zeroLine: Boolean = false,
    val bands: List<MetricChartBand> = emptyList(),
    val limits: List<MetricChartLimit> = emptyList(),
    val ticks: List<AxisTick> = emptyList()
)

/** One metric's page. */
@Serializable
data class MetricPage(
    val detail: MetricDetail,
    /** "What it means"; null without one, and on a day a check-in rests, for some of them say when to race or test. */
    val explanation: String? = null,
    val method: String,
    /** Null when there is nothing to draw. */
    val chart: MetricChart? = null
)

/** The hub of [this] session under [hold]. */
fun MetricTilesSession.progressHub(hold: ProgressHold): ProgressHub {
    val pages = MetricId.entries.associateWith { heldDetail(it, MetricRange.THREE_MONTHS, hold) }
    val all = tiles().under(hold)
    val shown = all.tiles
    return ProgressHub(
        asOf = all.asOf,
        stopped = hold.stopped,
        resting = hold.resting,
        tiles = shown,
        lines = shown.map { tile ->
            val spark = metricSpark(tile, pages.getValue(tile.id))
            MetricLine(tile.id, spark.values, spark.normal?.start, spark.normal?.endInclusive)
        },
        season = progressSeason(
            fitness = pages.getValue(MetricId.FITNESS),
            fatigue = pages.getValue(MetricId.FATIGUE),
            form = pages.getValue(MetricId.FORM)
        )
    )
}

/** The page of [id] over [range] under [hold], with its axis and words in miles when [imperial]. */
fun MetricTilesSession.progressPage(id: MetricId, range: MetricRange, hold: ProgressHold, imperial: Boolean): MetricPage {
    val detail = heldDetail(id, range, hold)
    return MetricPage(
        detail = detail,
        explanation = pageExplanation(detail, hold, if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC),
        method = metricMethod(detail),
        chart = metricChart(detail, imperial)
    )
}

private fun MetricTilesSession.heldDetail(id: MetricId, range: MetricRange, hold: ProgressHold): MetricDetail =
    detail(id, range).under(hold)

/** These tiles under [hold]: no training pace and no race time while training is stopped. */
fun MetricTiles.under(hold: ProgressHold): MetricTiles = if (hold.stopped) copy(tiles = tiles.map { it.whileStopped() }) else this

/** This page under [hold], as [MetricTiles.under]. */
fun MetricDetail.under(hold: ProgressHold): MetricDetail = if (hold.stopped) whileStopped() else this

/**
 * "What it means" for [detail] (already under [hold]) in [units]. None on a day a check-in rests, for some of them say when to race or
 * test, and none without readings, for then the headline already says why.
 */
fun pageExplanation(detail: MetricDetail, hold: ProgressHold, units: UnitSystem): String? =
    metricExplanation(detail, units).takeUnless { hold.resting || it == METRIC_EMPTY_TEXT[detail.headline.emptyReason] }

/** The chart of [detail]; null without a value. */
fun metricChart(detail: MetricDetail, imperial: Boolean): MetricChart? {
    val latest = detail.series.indexOfLast { it.value != null }
    if (latest < 0) return null
    val unit = metricDefinition(detail.id).unit
    val trend = detail.trend()?.map { it.value }
    val limits = limits(detail)
    val normal = detail.normalRange()
    val bars = detail.id == MetricId.WEEKLY_VOLUME
    val form = detail.id == MetricId.FORM
    val drawn = detail.series.mapNotNull { it.value } + trend.orEmpty().filterNotNull() + limits.map { it.value } +
        listOfNotNull(normal?.start, normal?.endInclusive, 0.0.takeIf { bars || form })
    val ticks = MetricAxis.of(unit, imperial).ticks(drawn.min(), drawn.max())
    return MetricChart(
        trend = trend,
        latest = latest,
        bars = bars,
        inverted = unit == MetricUnit.SECONDS || unit == MetricUnit.SEC_PER_KM,
        zeroLine = form,
        bands = if (form) formBands(ticks) else listOfNotNull(normal?.let { normalBand(detail.id, it) }),
        limits = limits,
        ticks = ticks
    )
}

private fun number(id: MetricId, value: Double): String = FitnessFormat.number(value, metricDefinition(id).decimals)

private fun normalBand(id: MetricId, normal: ClosedFloatingPointRange<Double>) =
    MetricChartBand("normal", normal.start, normal.endInclusive, number(id, normal.start), number(id, normal.endInclusive))

/** Form's lanes, each cut to the axis, so none stops half way. */
private fun formBands(ticks: List<AxisTick>): List<MetricChartBand> {
    val low = ticks.first().value
    val high = ticks.last().value
    return listOf(
        MetricChartBand("fresh", FRESH_MIN_TSB, high),
        MetricChartBand("neutral", NEUTRAL_MIN_TSB, FRESH_MIN_TSB),
        MetricChartBand("optimal", PRODUCTIVE_MIN_TSB, NEUTRAL_MIN_TSB),
        MetricChartBand("overreaching", low, PRODUCTIVE_MIN_TSB)
    ).map { it.copy(low = maxOf(it.low, low), high = minOf(it.high, high)) }.filter { it.low < it.high }
}

/** The values the metric aims at or stays under. */
private fun limits(detail: MetricDetail): List<MetricChartLimit> {
    val (key, value) = when (detail.id) {
        MetricId.LOAD_RATIO -> "spike" to ACWR_SPIKE
        MetricId.RESTING_HR -> "baseline" to detail.explanationValues["baseline"]
        MetricId.SLEEP -> "target" to detail.explanationValues["target"]
        MetricId.INTENSITY -> "target" to detail.explanationValues["targetPct"]
        else -> return emptyList()
    }
    return listOfNotNull(value?.let { MetricChartLimit(key, it, number(detail.id, it)) })
}

/**
 * An axis in the unit the runner reads: a value times [scale] is what the round steps are picked for (miles, or minutes
 * for a time), and [clock] prints it as a time.
 */
private class MetricAxis(private val scale: Double, private val clock: Boolean) {
    fun ticks(min: Double, max: Double): List<AxisTick> = FitnessFormat.ticks(min * scale, max * scale, AXIS_STEPS).map { tick ->
        AxisTick(tick.value / scale, if (clock) RunsFormat.duration(tick.value * SECONDS_PER_MINUTE) else tick.label)
    }

    companion object {
        private const val AXIS_STEPS = 3
        private const val SECONDS_PER_MINUTE = 60.0
        private const val KM_PER_MILE = 1.609344

        fun of(unit: MetricUnit, imperial: Boolean): MetricAxis = when (unit) {
            MetricUnit.SECONDS -> MetricAxis(1 / SECONDS_PER_MINUTE, clock = true)
            MetricUnit.SEC_PER_KM -> MetricAxis((if (imperial) KM_PER_MILE else 1.0) / SECONDS_PER_MINUTE, clock = true)
            MetricUnit.KM -> MetricAxis(if (imperial) 1 / KM_PER_MILE else 1.0, clock = false)
            else -> MetricAxis(1.0, clock = false)
        }
    }
}
