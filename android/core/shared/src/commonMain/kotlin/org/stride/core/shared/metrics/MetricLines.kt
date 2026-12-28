package org.stride.core.shared.metrics

import kotlinx.serialization.Serializable
import org.stride.core.shared.fitness.ACWR_SWEET_SPOT_MAX
import org.stride.core.shared.fitness.ACWR_SWEET_SPOT_MIN

/*
 * Which lines the Progress screens of both apps draw: the 7-day trend where a metric jumps from day to day, the runner's
 * normal range behind it, and the three months of fitness, fatigue and form in the hub's hero.
 */

/** Daily points in a tile's trend line. */
private const val TREND_TILE_DAYS = 28

/** Metrics that jump from day to day: their charts draw the engine's 7-day trend over the raw days. */
val DAILY_NOISY_METRICS: Set<MetricId> =
    setOf(MetricId.FORM, MetricId.FATIGUE, MetricId.LOAD_RATIO, MetricId.RESTING_HR, MetricId.HRV, MetricId.SLEEP)

/** The trend line of [this] page's series; null for a metric that is already smooth or changes in steps. */
fun MetricDetail.trend(): List<MetricSeriesPoint>? = if (id in DAILY_NOISY_METRICS) metricTrend(series) else null

/** The runner's normal range on this page, from the engine; null when the metric has none or has too few readings. */
fun MetricDetail.normalRange(): ClosedFloatingPointRange<Double>? {
    val low = explanationValues["bandLow"]
    val high = explanationValues["bandHigh"]
    return when {
        id == MetricId.LOAD_RATIO -> ACWR_SWEET_SPOT_MIN..ACWR_SWEET_SPOT_MAX
        low != null && high != null && low <= high -> low..high
        else -> null
    }
}

/** A tile's small line: the trend where the metric is noisy, with the normal range to draw behind it. */
data class MetricSpark(val values: List<Double?>, val normal: ClosedFloatingPointRange<Double>? = null)

/** The line of [tile]; [page] is the metric's page over three months. */
fun metricSpark(tile: MetricTile, page: MetricDetail): MetricSpark {
    // Fitness is smooth over months, but over a tile's four weeks its daily steps look like a saw.
    val trend = page.trend() ?: if (page.id == MetricId.FITNESS) metricTrend(page.series) else null
    val line = trend?.takeLast(TREND_TILE_DAYS) ?: tile.sparkline
    return MetricSpark(line.map { it.value }, page.normalRange())
}

/** One day of the hero chart: the day's numbers, and the 7-day averages its lines are drawn from. */
@Serializable
data class SeasonPoint(
    val date: String,
    val fitness: Double,
    val fatigue: Double,
    val form: Double,
    val fitnessTrend: Double,
    val fatigueTrend: Double
)

/** The days of the hero chart, oldest first, from the three pages over the same range; empty without load. */
fun progressSeason(fitness: MetricDetail, fatigue: MetricDetail, form: MetricDetail): List<SeasonPoint> {
    fun List<MetricSeriesPoint>.byDate() = associate { it.date to it.value }
    val tiredness = fatigue.series.byDate()
    val freshness = form.series.byDate()
    val fitnessTrend = metricTrend(fitness.series).byDate()
    val fatigueTrend = metricTrend(fatigue.series).byDate()
    return fitness.series.mapNotNull { (date, fit) ->
        val tired = tiredness[date]
        val fresh = freshness[date]
        // The first days have no average yet, so the chart starts after them.
        val steady = fitnessTrend[date] ?: return@mapNotNull null
        val heavy = fatigueTrend[date] ?: return@mapNotNull null
        if (fit == null || tired == null || fresh == null) null else SeasonPoint(date, fit, tired, fresh, steady, heavy)
    }
}
