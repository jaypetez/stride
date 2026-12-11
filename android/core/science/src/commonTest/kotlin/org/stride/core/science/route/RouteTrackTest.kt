package org.stride.core.science.route

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.stride.core.science.model.Units
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.vdot.danielsPaces

/** MAP-002 property tests: the same properties as `packages/core/test/route-track.test.ts`. */
class RouteTrackTest {
    private val r = Polyline.EARTH_RADIUS_M
    private val deg = PI / 180

    private fun haversine(a: LatLng, b: LatLng): Double {
        val dLat = (b.lat - a.lat) * deg
        val dLng = (b.lng - a.lng) * deg
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(a.lat * deg) * cos(b.lat * deg) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * asin(sqrt(h))
    }

    private fun curve(n: Int, stepM: Double): List<LatLng> {
        val pts = ArrayList<LatLng>(n)
        var lat = 51.5
        var lng = -0.12
        for (i in 0 until n) {
            pts += LatLng(lat, lng)
            val heading = 0.4 + 0.8 * sin(i / 25.0)
            lat += stepM * cos(heading) / (r * deg)
            lng += stepM * sin(heading) / (r * deg * cos(lat * deg))
        }
        return pts
    }

    private fun track(points: List<LatLng>, pace: (Double) -> Double): RouteTrack {
        val d = arrayListOf(0.0)
        val t = arrayListOf(0.0)
        for (i in 1 until points.size) {
            val dd = haversine(points[i - 1], points[i])
            d += d.last() + dd
            t += t.last() + dd * pace(d[i - 1]) / 1000
        }
        return RouteTrack(points, d, t)
    }

    /** Inserts a stop after point [at]: [fixes] fixes [dtSec] apart, creeping [creepM] each. */
    private fun withPause(tr: RouteTrack, at: Int, fixes: Int, dtSec: Double, creepM: Double = 0.0): RouteTrack {
        val p = tr.points.take(at + 1).toMutableList()
        val d = tr.distanceM.take(at + 1).toMutableList()
        val t = tr.timeSec.take(at + 1).toMutableList()
        for (k in 1..fixes) {
            p += tr.points[at]
            d += tr.distanceM[at] + k * creepM
            t += tr.timeSec[at] + k * dtSec
        }
        for (i in at + 1 until tr.points.size) {
            p += tr.points[i]
            d += tr.distanceM[i] + fixes * creepM
            t += tr.timeSec[i] + fixes * dtSec
        }
        return RouteTrack(p, d, t)
    }

    @Test
    fun markersFallOnTheLineWithinOneMetreInKmAndMiles() {
        val pts = curve(180, 37.3)
        val tr = track(pts) { 300.0 }
        for ((unit, count) in listOf(RouteSplitUnit.KM to 6, RouteSplitUnit.MI to 4)) {
            val markers = RouteTracks.routeSplitMarkers(tr, unit)
            assertEquals((1..count).toList(), markers.map { it.n }, unit.id)
            for (m in markers) {
                val x = m.n * unit.metres
                val j = tr.distanceM.indexOfFirst { it >= x }
                val along = tr.distanceM[j - 1] + haversine(tr.points[j - 1], m.position)
                assertTrue(abs(along - x) < 1, "${unit.id} ${m.n}: ${abs(along - x)} m off")
                val legs = haversine(tr.points[j - 1], m.position) + haversine(m.position, tr.points[j])
                assertTrue(abs(legs - haversine(tr.points[j - 1], tr.points[j])) < 0.1, "on the segment")
            }
        }
        RouteTracks.routeSplitMarkers(tr, RouteSplitUnit.KM).forEach { assertEquals(300.0, it.splitSec, 0.5) }
    }

    @Test
    fun ladderPacesLandInTheirOwnZone() {
        for (vdot in listOf(25.0, 30.0, 38.0, 45.0, 50.0, 57.0, 66.0, 75.0, 85.0)) {
            val limits = RouteTracks.routePaceBandLimits(danielsPaces(vdot))
            val ladder = paceLadder(vdot, Units.METRIC)
            for (lane in ladder.lanes) {
                val band = RoutePaceBand.valueOf(lane.zone.name)
                assertEquals(band, RouteTracks.routePaceBand(lane.slowSec, limits), "VDOT $vdot ${lane.zone} slow")
                assertEquals(band, RouteTracks.routePaceBand(lane.fastSec, limits), "VDOT $vdot ${lane.zone} fast")
            }
            assertEquals(RoutePaceBand.SLOW, RouteTracks.routePaceBand(ladder.lanes.first().slowSec + 1, limits))
        }
    }

    @Test
    fun pausesCreateNoBand() {
        val paces = danielsPaces(50.0)
        val t = paceLadder(50.0, Units.METRIC).lanes.first { it.zone.name == "T" }.fastSec
        val steady = track(curve(120, 25.0)) { t }
        for (tr in listOf(steady, withPause(steady, 50, 12, 5.0), withPause(steady, 50, 30, 2.0, 0.6), withPause(steady, 0, 10, 3.0))) {
            val segs = RouteTracks.routePaceSegments(tr, paces)
            assertEquals(listOf(RoutePaceBand.T), segs.map { it.band })
            assertEquals(tr.points.size - 1, segs.single().endIndex)
        }
    }

    @Test
    fun anIntervalSessionIsCutAtTheChanges() {
        val ladder = paceLadder(50.0, Units.METRIC).lanes
        val e = ladder.first { it.zone.name == "E" }.fastSec
        val i = ladder.first { it.zone.name == "I" }.fastSec
        val tr = track(curve(120, 25.0)) { d -> if (d >= 1000 && d < 2000) i else e }
        val segs = RouteTracks.routePaceSegments(tr, danielsPaces(50.0))
        assertEquals(listOf(RoutePaceBand.E, RoutePaceBand.I, RoutePaceBand.E), segs.map { it.band })
        assertEquals(segs[0].endIndex, segs[1].startIndex)
        assertTrue(abs(tr.distanceM[segs[1].startIndex] - 1000) <= 25)
        assertTrue(abs(tr.distanceM[segs[1].endIndex] - 2000) <= 25)
    }

    @Test
    fun routeTrackOfNeedsAlignedArrays() {
        val pts = listOf(LatLng(1.0, 1.0), LatLng(1.001, 1.0))
        assertEquals(null, RouteTracks.routeTrackOf(pts, null, null))
        assertEquals(null, RouteTracks.routeTrackOf(pts, listOf(0.0), listOf(0.0, 30.0)))
        val d = listOf(0.0, 111.0)
        val t = listOf(0.0, 30.0)
        assertEquals(RouteTrack(pts, d, t), RouteTracks.routeTrackOf(pts, d, t))
    }

    @Test
    fun noMovementNoSegments() {
        val still = RouteTrack(List(3) { LatLng(1.0, 1.0) }, listOf(0.0, 0.0, 0.0), listOf(0.0, 10.0, 20.0))
        assertEquals(emptyList(), RouteTracks.routePaceSegments(still, danielsPaces(50.0)))
        assertEquals(emptyList(), RouteTracks.routeSplitMarkers(still, RouteSplitUnit.KM))
    }
}
