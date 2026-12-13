package org.stride.core.shared.runs

import kotlin.math.ceil
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import org.stride.core.model.SportType
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.ProjectedRoute
import org.stride.core.science.route.Route

/*
 * What the Runs screens show besides formatted numbers (IOS-042): the month groups of the list, the race
 * medals, the downsampled HR and pace charts, the HR-zone bars and the offline route drawing. Each mirrors the
 * Android code that does the same for its screens (feature:activities `groupByMonth` and `streamCharts`,
 * core:data `zoneShares` and `paceSecPerKm`, core:designsystem `ChartMath.downsample`); Android's
 * `RunsParityTest` holds them to the same values on the demo season. The iOS app draws these values and does no
 * maths of its own (ADR 0012).
 */

/** An activity's start, for grouping the runs list by month. */
@Serializable
data class RunStart(val id: Long, val startEpochSec: Long, val timeZone: String? = null)

/** One month of the runs list: newest month first, activities newest first within it. */
data class RunMonth(val year: Int, val month: Int, val activityIds: List<Long>) {
    /** `yyyy-MM`, a stable key for the month. */
    val key: String get() = "$year-${month.toString().padStart(2, '0')}"
}

/** A scorer verdict for one activity (`race_result.is_race`). */
@Serializable
data class RaceFlag(val activityId: Long, val isRace: Boolean)

/** The user's verdict for one activity (`race_override.verdict`: "confirmed" or "rejected"). */
@Serializable
data class RaceVerdictRow(val activityId: Long, val verdict: String)

/** The smallest and largest finite value of a series. */
data class ChartRange(val min: Double, val max: Double)

/** A labelled point on the time axis: the drawn point's index and its elapsed time as text. */
data class AxisTick(val index: Int, val label: String)

/** Streams reduced to at most [RunsView.MAX_CHART_POINTS] points for drawing; NaN = gap. */
data class RunCharts(
    /** Elapsed seconds at the start of each drawn point. */
    val timeSec: List<Double>,
    val heartRate: List<Double>?,
    /** Seconds per km. */
    val paceSecPerKm: List<Double>?,
    /** Where to label the time axis (start, a third, two thirds, end). */
    val ticks: List<AxisTick>,
    val heartRateRange: ChartRange?,
    val paceRange: ChartRange?
)

/** One heart-rate zone bar: its share of the zone time (0..1), its length against the widest bar, its seconds. */
data class ZoneBar(val zoneNumber: Int, val share: Double, val fraction: Double, val seconds: Double)

object RunsView {
    /** The most points a chart draws. */
    const val MAX_CHART_POINTS = 240

    /** Below this a speed sample counts as standing still (a 33 min/km "pace" would wreck the chart scale). */
    const val MIN_MOVING_MPS = 0.5

    private const val METRES_PER_KM = 1000.0
    private const val TICK_PARTS = 3

    /** Whether [sport] (a `SportType` name) is a run: only runs show a pace in the list. */
    fun isRun(sport: String): Boolean = sportType(sport).isRun

    /** The sport's label ("Run", "Trail run", "Ride"...). */
    fun sportLabel(sport: String): String = sportType(sport).label

    private fun sportType(sport: String): SportType = SportType.entries.firstOrNull { it.name == sport } ?: SportType.OTHER

    /**
     * Groups by the month each activity happened in, in its own time zone ([fallbackZone] when it has none or
     * one that does not parse), newest first.
     */
    fun months(runs: List<RunStart>, fallbackZone: String): List<RunMonth> {
        val fallback = runCatching { TimeZone.of(fallbackZone) }.getOrDefault(TimeZone.UTC)
        return runs.sortedByDescending { it.startEpochSec }
            .groupBy { run ->
                val zone = run.timeZone?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: fallback
                val date = Instant.fromEpochSeconds(run.startEpochSec).toLocalDateTime(zone).date
                date.year to date.month.ordinal + 1
            }
            .map { (month, list) -> RunMonth(month.first, month.second, list.map { it.id }) }
    }

    /**
     * Ids of the runs that are races after the user's verdicts (the list's medal): an override always wins, an
     * override with no scored result is ignored, as `resolveRaceResults` does.
     */
    fun raceActivityIds(results: List<RaceFlag>, overrides: List<RaceVerdictRow>): Set<Long> {
        val verdicts = overrides.filter { it.verdict == CONFIRMED || it.verdict == REJECTED }
            .associate { it.activityId to it.verdict }
        return results.filter { r -> verdicts[r.activityId]?.let { it == CONFIRMED } ?: r.isRace }
            .map { it.activityId }
            .toSet()
    }

    private const val CONFIRMED = "confirmed"
    private const val REJECTED = "rejected"

    /** Downsamples streams for the HR and pace charts (speed is averaged before it becomes pace); null: no chart. */
    fun charts(timeSec: List<Double>, heartRate: List<Double>?, speedMps: List<Double>?): RunCharts? {
        if (timeSec.size < 2) return null
        val stride = downsampleStride(timeSec.size, MAX_CHART_POINTS)
        val time = timeSec.indices.step(stride).map { timeSec[it] }
        val hr = heartRate?.takeIf { arr -> arr.any { !it.isNaN() } }?.let { downsample(it, MAX_CHART_POINTS) }
        val pace = speedMps?.takeIf { arr -> arr.any { !it.isNaN() } }
            ?.let { downsample(it, MAX_CHART_POINTS).map(::paceSecPerKm) }
        if (hr == null && pace == null) return null
        return RunCharts(time, hr, pace, ticks(time), hr?.let(::range), pace?.let(::range))
    }

    /** Pace (seconds per km) for a speed sample; NaN for gaps and standing still. */
    fun paceSecPerKm(speedMps: Double): Double =
        if (speedMps.isNaN() || speedMps < MIN_MOVING_MPS) Double.NaN else METRES_PER_KM / speedMps

    /** The smallest and largest finite value, or null when there is none. */
    fun range(values: List<Double>): ChartRange? {
        val finite = values.filter { it.isFinite() }
        return if (finite.isEmpty()) null else ChartRange(finite.min(), finite.max())
    }

    /** Number of source points per drawn point so at most [maxPoints] are drawn. */
    fun downsampleStride(size: Int, maxPoints: Int): Int =
        if (size <= maxPoints || maxPoints <= 0) 1 else ceil(size.toDouble() / maxPoints).toInt()

    /** Bucket-averages [values] down to at most [maxPoints] points, ignoring NaN samples; an all-NaN bucket stays NaN. */
    fun downsample(values: List<Double>, maxPoints: Int): List<Double> {
        val stride = downsampleStride(values.size, maxPoints)
        if (stride == 1) return values.toList()
        return (values.indices step stride).map { start ->
            var sum = 0.0
            var n = 0
            for (i in start until minOf(start + stride, values.size)) {
                val v = values[i]
                if (!v.isNaN()) {
                    sum += v
                    n++
                }
            }
            if (n == 0) Double.NaN else sum / n
        }
    }

    private fun ticks(timeSec: List<Double>): List<AxisTick> {
        if (timeSec.size < 2) return emptyList()
        val last = timeSec.lastIndex
        return listOf(0, last / TICK_PARTS, 2 * last / TICK_PARTS, last).distinct()
            .map { AxisTick(it, RunsFormat.duration(timeSec[it])) }
    }

    /** Share of each HR zone in [zoneSeconds] (0..1, sums to 1), or empty when there is no time. */
    fun zoneShares(zoneSeconds: List<Double>): List<Double> {
        val total = zoneSeconds.sum()
        return if (total <= 0) emptyList() else zoneSeconds.map { it / total }
    }

    /**
     * The HR-zone bars from the stored `hr_zone_seconds` column (comma-separated seconds per zone, as Android
     * stores them); each bar's length is its share against the widest. Empty without heart rate.
     */
    fun zoneBars(storedZoneSeconds: String?): List<ZoneBar> {
        val seconds = storedZoneSeconds?.split(',')?.mapNotNull { it.toDoubleOrNull() }.orEmpty()
        val shares = zoneShares(seconds)
        val widest = shares.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        return shares.mapIndexed { i, share -> ZoneBar(i + 1, share, share / widest, seconds.getOrElse(i) { 0.0 }) }
    }

    /**
     * The offline route drawing (RACE-006, Android's `RouteCard`): the stored line decoded, the "Hide start and
     * finish" trim ([trimMetres], MAP-003) applied, projected into a [width] x [height] box with [padding]. Null
     * when there is no route or the trim leaves nothing to draw.
     */
    fun routeDrawing(polyline: String?, trimMetres: Int, width: Float, height: Float, padding: Float): ProjectedRoute? =
        routeMap(polyline, trimMetres)?.let { Polyline.project(it, width, height, padding) }

    /** Whether a stored route still has something to draw after the trim (the card is hidden otherwise). */
    fun hasRouteDrawing(polyline: String?, trimMetres: Int): Boolean = routeMap(polyline, trimMetres) != null

    /**
     * The tiled route map (MAP-021, Android's `RouteTileMap`): the stored line decoded and the "Hide start and
     * finish" trim ([trimMetres], MAP-003) applied, with the bounds of what is left. The map strokes its points,
     * marks its start and finish and fits the camera to its bounds. Null when there is no route or the trim
     * leaves nothing to draw.
     */
    fun routeMap(polyline: String?, trimMetres: Int): Route? {
        val route = Polyline.route(polyline) ?: return null
        return Polyline.trimmedRoute(route, Polyline.routeTrimSetting(trimMetres).toDouble())
    }
}
