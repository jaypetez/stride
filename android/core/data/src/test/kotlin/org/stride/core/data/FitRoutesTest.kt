package org.stride.core.data

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.stride.core.data.sync.FitRoutes
import org.stride.core.model.ActivityStreams
import org.stride.core.science.route.Polyline
import org.stride.core.shared.fit.FitActivity
import org.stride.core.shared.fit.FitActivityMapper
import org.stride.core.shared.fit.FitPositions

/** MAP-010: the stored route keeps each kept point's own record time and distance. */
class FitRoutesTest {
    /** A 1 Hz run at 3 m/s around a ~400 m-radius circle; [gaps] have no fix; [spikes] are 5 km off course. */
    private fun fit(
        n: Int,
        gaps: Set<Int> = emptySet(),
        spikes: Set<Int> = emptySet(),
        withDistance: Boolean = true,
        withGps: Boolean = true
    ): FitActivity {
        val lat = DoubleArray(n)
        val lng = DoubleArray(n)
        for (i in 0 until n) {
            val theta = i * 3.0 / 400.0
            lat[i] = if (i in gaps) Double.NaN else 51.5 + 0.0036 * sin(theta) + (if (i in spikes) 0.045 else 0.0)
            lng[i] = if (i in gaps) Double.NaN else -0.12 + 0.0058 * (1 - cos(theta))
        }
        return FitActivity(
            startEpochSec = 1_793_772_300L,
            laps = emptyList(),
            streams = ActivityStreams(
                activityId = 42,
                timeSec = DoubleArray(n) { it.toDouble() },
                distanceM = if (withDistance) DoubleArray(n) { it * 3.0 } else null
            ),
            sport = FitActivityMapper.SPORT_RUNNING,
            positions = if (withGps) FitPositions(lat, lng) else null
        )
    }

    @Test
    fun noPositionsMeansNoRoute() {
        assertNull(FitRoutes.from(fit(300, withGps = false)))
    }

    @Test
    fun underTwoFixesMeansNoRoute() {
        assertNull(FitRoutes.from(fit(300, gaps = (1 until 300).toSet())))
    }

    @Test
    fun eachPointCarriesItsOwnRecordsTimeAndDistance() {
        val gaps = setOf(0, 10, 11, 12, 500)
        val spikes = setOf(200)
        val activity = fit(1200, gaps = gaps, spikes = spikes)
        val route = assertNotNull(FitRoutes.from(activity))
        assertEquals(42, route.activityId)
        val points = Polyline.decode(route.polyline)
        assertEquals(points.size, route.size)
        assertTrue(points.size in 3..Polyline.ROUTE_MAX_POINTS)
        val positions = activity.positions!!
        val distance = assertNotNull(route.distanceM)
        points.forEachIndexed { k, p ->
            // Time is the record index here, so each point must sit on that record's own fix.
            val i = route.timeSec!![k].toInt()
            assertTrue(i !in gaps && i !in spikes, "point $k came from a dropped record $i")
            assertTrue(abs(p.lat - positions.latDeg[i]) <= 5e-6 && abs(p.lng - positions.lngDeg[i]) <= 5e-6, "point $k vs record $i")
            assertEquals(i * 3.0, distance[k])
        }
        assertEquals(route.timeSec!!.sorted(), route.timeSec!!.toList(), "points stay in time order")
        assertEquals(1.0, route.timeSec!!.first(), "the first fix after the leading gap")
        assertEquals(1199.0, route.timeSec!!.last())
    }

    @Test
    fun noDistanceChannelStoresNoDistances() {
        val route = assertNotNull(FitRoutes.from(fit(300, withDistance = false)))
        assertNull(route.distanceM)
        assertEquals(Polyline.decode(route.polyline).size, route.timeSec!!.size)
    }
}
