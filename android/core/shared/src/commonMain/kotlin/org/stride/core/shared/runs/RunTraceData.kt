package org.stride.core.shared.runs

import kotlin.math.abs
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.RouteTracks

/*
 * What links the run page's charts and its route on both apps (RVP-040, IOS-130): the streams reduced to a few hundred
 * points that one index reads, the scale each is drawn on, and where on the shown route each point was.
 */

/**
 * Streams reduced to at most [MAX_CHART_POINTS] points for drawing; NaN = gap. Every list has one value per drawn point,
 * so one index reads all of them: that is what links the charts and the route.
 */
data class StreamCharts(
    /** Elapsed seconds at the start of each drawn point. */
    val timeSec: List<Double>,
    val heartRate: List<Double>?,
    /** Seconds per km. */
    val paceSecPerKm: List<Double>?,
    val altitudeM: List<Double>? = null,
    /** Metres covered at the start of each drawn point. */
    val distanceM: List<Double>? = null
)

const val MAX_CHART_POINTS = 240

/** Smallest scales, so that small wobbles of a steady run do not fill its chart. */
const val MIN_PACE_SPAN_SEC = 40.0
const val MIN_HR_SPAN = 20.0
const val MIN_CLIMB_SPAN_M = 20.0

/** Downsamples streams for the charts (speed is averaged before it becomes pace); null: nothing to chart. */
fun streamCharts(streams: ActivityStreams): StreamCharts? {
    if (streams.size < 2) return null
    val stride = RunsView.downsampleStride(streams.size, MAX_CHART_POINTS)
    val starts = streams.timeSec.indices.step(stride)
    val hr = streams.heartRate?.charted()
    val pace = streams.speedMps?.charted()?.map(RunsView::paceSecPerKm)
    if (hr == null && pace == null) return null
    return StreamCharts(
        timeSec = starts.map { streams.timeSec[it] },
        heartRate = hr,
        paceSecPerKm = pace,
        altitudeM = streams.altitudeM?.charted(),
        distanceM = streams.distanceM?.takeIf { it.size == streams.size }?.let { d -> starts.map { d[it] } }
    )
}

private fun DoubleArray.charted(): List<Double>? =
    takeIf { arr -> arr.any { !it.isNaN() } }?.let { RunsView.downsample(it.toList(), MAX_CHART_POINTS) }

/** Outliers left off a chart's scale at each end: a stop at a crossing must not flatten the whole run. */
private const val TRACE_TRIM = 0.02

/** The values a trace is scaled to; what lies outside is drawn at the edge. Null without two different values. */
fun traceRange(values: List<Double>, minSpan: Double): ClosedFloatingPointRange<Double>? {
    val sorted = values.filter { it.isFinite() }.sorted()
    if (sorted.size < 2) return null
    val cut = (sorted.size * TRACE_TRIM).toInt()
    val low = sorted[cut]
    val high = sorted[sorted.lastIndex - cut]
    val missing = (minSpan - (high - low)).coerceAtLeast(0.0) / 2
    return low - missing..high + missing
}

/**
 * [route] with a distance and a time for every point. A route that was stored with them is returned as it is. One stored
 * as a line only (demo runs, older rows) takes them from the run's own [streams]: each point's share of the line's length
 * is the same share of the run, which holds only while line and run are about as long ([MAX_LENGTH_GAP]).
 */
fun routeWithTimes(route: ActivityRoute, streams: ActivityStreams?): ActivityRoute {
    if (route.timeSec != null && route.distanceM != null) return route
    val points = Polyline.route(route.polyline)?.points
    val run = streams?.distanceSamples().orEmpty()
    if (points == null || run.size < 2) return route
    val along = DoubleArray(points.size)
    for (i in 1 until points.size) along[i] = along[i - 1] + Polyline.gpsDistanceM(points[i - 1], points[i])
    val line = along.last()
    val total = run.last().distanceM
    if (line <= 0 || total <= 0 || abs(line / total - 1) > MAX_LENGTH_GAP) return route
    val time = DoubleArray(points.size)
    var next = 1
    for (i in points.indices) {
        along[i] = along[i] / line * total
        while (next < run.lastIndex && run[next].distanceM < along[i]) next++
        val from = run[next - 1]
        val to = run[next]
        val gap = to.distanceM - from.distanceM
        val share = if (gap > 0) ((along[i] - from.distanceM) / gap).coerceIn(0.0, 1.0) else 1.0
        time[i] = from.timeSec + (to.timeSec - from.timeSec) * share
    }
    return ActivityRoute(route.activityId, route.polyline, time, along)
}

private class DistanceSample(val timeSec: Double, val distanceM: Double)

private fun ActivityStreams.distanceSamples(): List<DistanceSample> = distanceM?.let { distance ->
    timeSec.zip(distance) { t, d -> DistanceSample(t, d) }.filter { it.timeSec.isFinite() && it.distanceM.isFinite() }
}.orEmpty()

private const val MAX_LENGTH_GAP = 0.15

/**
 * Where the runner was at each of [timeSec], on the drawn (trimmed) line: null before its start and after its finish, so
 * scrubbing never gives away a part "Hide start and finish" hides. Empty for a route without times.
 */
fun routePositions(route: ActivityRoute, trimM: Int?, timeSec: List<Double>): List<LatLng?> {
    val points = Polyline.route(route.polyline)?.points ?: return emptyList()
    val track = RouteTracks.routeTrackOf(points, route.distanceM?.toList(), route.timeSec?.toList()) ?: return emptyList()
    val shown = RouteTracks.trimRouteTrack(track, Polyline.routeTrimSetting(trimM).toDouble()) ?: return emptyList()
    val times = shown.timeSec
    var next = 1
    return timeSec.map { t ->
        if (times.size < 2 || t < times.first() || t > times.last()) return@map null
        while (next < times.lastIndex && times[next] < t) next++
        val a = shown.points[next - 1]
        val b = shown.points[next]
        val span = times[next] - times[next - 1]
        val share = if (span > 0) ((t - times[next - 1]) / span).coerceIn(0.0, 1.0) else 0.0
        LatLng(a.lat + (b.lat - a.lat) * share, a.lng + (b.lng - a.lng) * share)
    }
}

/** Steps between shown markers: numbers a runner counts in. */
private val MARKER_STEPS = listOf(1, 2, 5, 10, 20, 50, 100)

/** Every how many km (or miles) a marker is shown so that at most [max] of [count] are: a long run's would cover its line. */
fun markerStep(count: Int, max: Int): Int = MARKER_STEPS.firstOrNull { count / it <= max } ?: MARKER_STEPS.last()
