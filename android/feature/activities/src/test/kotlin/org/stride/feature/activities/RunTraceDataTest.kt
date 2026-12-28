package org.stride.feature.activities

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test
import org.stride.core.model.ActivityStreams
import org.stride.core.science.route.Polyline
import org.stride.core.shared.runs.MAX_CHART_POINTS
import org.stride.core.shared.runs.routePositions
import org.stride.core.shared.runs.routeWithTimes
import org.stride.core.shared.runs.streamCharts
import org.stride.core.shared.runs.traceRange
import org.stride.feature.activities.RouteMapTest.Companion.timedRoute

/** RVP-040: long streams become a few hundred points, and one index reads the charts and the route alike. */
class RunTraceDataTest {
    private fun streams(seconds: Int, mps: Double = 3.0) = ActivityStreams(
        activityId = 1,
        timeSec = DoubleArray(seconds) { it.toDouble() },
        heartRate = DoubleArray(seconds) { 150.0 },
        speedMps = DoubleArray(seconds) { mps },
        altitudeM = DoubleArray(seconds) { 100.0 + it % 40 },
        distanceM = DoubleArray(seconds) { it * mps }
    )

    @Test
    fun `eight hours of one-second samples draw as at most 240 points in every lane`() {
        val charts = assertNotNull(streamCharts(streams(8 * 3600)))
        val size = charts.timeSec.size
        assertTrue(size in 100..MAX_CHART_POINTS, "was $size")
        for (lane in listOf(charts.heartRate, charts.paceSecPerKm, charts.altitudeM, charts.distanceM)) {
            assertEquals(size, assertNotNull(lane).size, "one index must read every lane")
        }
        assertEquals(charts.timeSec.sorted(), charts.timeSec)
    }

    @Test
    fun `the scale ignores a stop but keeps a flat run flat`() {
        val pace = List(200) { 300.0 + it % 10 } + listOf(2_000.0, 3_000.0)
        val range = assertNotNull(traceRange(pace, minSpan = 40.0))
        assertTrue(range.endInclusive < 400, "a stop does not flatten the run")
        assertEquals(40.0, range.endInclusive - range.start, 1e-9)
        assertNull(traceRange(listOf(Double.NaN, 5.0), minSpan = 1.0))
    }

    @Test
    fun `a gap in the data stays a gap in the line`() {
        val pieces = listOf(1.0, 2.0, Double.NaN, 4.0).splitAtGaps { v -> v.takeIf { it.isFinite() } }
        assertEquals(listOf(listOf(1.0, 2.0), listOf(4.0)), pieces)
    }

    @Test
    fun `a line stored without times takes them from the run's own distance`() {
        val timed = timedRoute(1)
        assertSame(timed, routeWithTimes(timed, streams(3600)))
        val length = timed.distanceM!!.last()
        val line = timed.copy(timeSec = null, distanceM = null, size = timed.size)
        val steady = streams((length / 3).toInt() + 1)
        val filled = routeWithTimes(line, steady)
        val time = assertNotNull(filled.timeSec)
        assertEquals(0.0, time.first(), 1e-6)
        assertEquals(length / 3, time.last(), 2.0)
        assertTrue(time.toList().zipWithNext().all { (a, b) -> b >= a })
        assertEquals(length, assertNotNull(filled.distanceM).last(), 5.0)
        // Half the line's length is no longer this run's route, so nothing is guessed.
        assertSame(line, routeWithTimes(line, streams((length / 6).toInt())))
        assertSame(line, routeWithTimes(line, null))
    }

    @Test
    fun `the scrubbed point follows the line and never leaves the trimmed part`() {
        val route = timedRoute(1)
        val times = List(MAX_CHART_POINTS) { it * route.timeSec!!.last() / (MAX_CHART_POINTS - 1) }
        val all = routePositions(route, trimM = 0, timeSec = times)
        assertEquals(times.size, all.size)
        assertEquals(Polyline.decode(route.polyline).first(), all.first())
        assertTrue(all.all { it != null })
        val trimmed = routePositions(route, trimM = 1000, timeSec = times)
        assertNull(trimmed.first(), "hidden start")
        assertNull(trimmed.last(), "hidden finish")
        assertNotNull(trimmed[times.size / 2])
        val bounds = Polyline.trimmedRoute(Polyline.route(route.polyline)!!, 1000.0)!!.bounds
        trimmed.filterNotNull().forEach {
            assertTrue(it.lat in bounds.south - EDGE..bounds.north + EDGE && it.lng in bounds.west - EDGE..bounds.east + EDGE)
        }
        assertTrue(routePositions(route.copy(timeSec = null), 0, times).isEmpty())
    }

    private companion object {
        const val EDGE = 1e-4
    }
}
