package org.stride.core.science.route

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** MAP-001 property tests: same properties as `packages/core/test/polyline.test.ts` (simplifyRoute). */
class RouteSimplifyTest {
    private val r = Polyline.EARTH_RADIUS_M

    /** A seeded 1 Hz random-walk run: ~3 m steps with a drifting heading. */
    private fun randomWalk(seed: Int, n: Int): List<LatLng> {
        val rnd = Random(seed)
        val pts = ArrayList<LatLng>(n)
        var lat = 47.6
        var lng = -122.3
        var heading = rnd.nextDouble() * 2 * PI
        repeat(n) {
            pts += LatLng(lat, lng)
            heading += (rnd.nextDouble() - 0.5) * 0.6
            val step = 2 + rnd.nextDouble() * 2
            lat += step * cos(heading) / r * (180 / PI)
            lng += step * sin(heading) / (r * cos(lat * PI / 180)) * (180 / PI)
        }
        return pts
    }

    /** Max distance (m) of every cleaned fix from the simplified line, in the engine's projection. */
    private fun maxDeviationM(clean: List<LatLng>, simplified: List<LatLng>): Double {
        val meanLat = clean.sumOf { it.lat } / clean.size
        val k = PI / 180 * r
        val kx = cos(meanLat * PI / 180) * k
        var worst = 0.0
        var j = 0
        for (s in 0 until simplified.size - 1) {
            var end = j + 1
            while (clean[end] != simplified[s + 1]) end++
            val ax = clean[j].lng * kx
            val ay = clean[j].lat * k
            val dx = clean[end].lng * kx - ax
            val dy = clean[end].lat * k - ay
            val len2 = dx * dx + dy * dy
            for (i in j + 1 until end) {
                var px = clean[i].lng * kx - ax
                var py = clean[i].lat * k - ay
                if (len2 > 0) {
                    val t = min(1.0, max(0.0, (px * dx + py * dy) / len2))
                    px -= t * dx
                    py -= t * dy
                }
                worst = max(worst, sqrt(px * px + py * py))
            }
            j = end
        }
        return worst
    }

    @Test
    fun simplifiedRoutesKeepEndsStayBoundedAndWithinTolerance() {
        for (seed in 1..25) {
            val n = 200 + Random(seed * 7).nextInt(3800)
            val pts = randomWalk(seed, n)
            val clean = Polyline.cleanGpsFixes(pts)
            for ((tol, maxPoints) in listOf(2.0 to 5000, 5.0 to 500, 10.0 to 50, 5.0 to 2)) {
                val out = Polyline.simplifyRoute(pts, tol, maxPoints)
                assertTrue(out.size in 2..maxPoints, "seed $seed: ${out.size} points for max $maxPoints")
                assertEquals(clean.first(), out.first())
                assertEquals(clean.last(), out.last())
                if (out.size < maxPoints) {
                    val dev = maxDeviationM(clean, out)
                    assertTrue(dev <= tol + 1e-9, "seed $seed tol $tol: deviation $dev")
                }
                assertEquals(out, Polyline.decode(Polyline.encode(out)), "seed $seed: round-trip at precision 5")
            }
        }
    }

    @Test
    fun anHourOfFixesIsBoundedByDefault() {
        val out = Polyline.simplifyRoute(randomWalk(42, 3600))
        assertTrue(out.size in 3..Polyline.ROUTE_MAX_POINTS)
    }

    @Test
    fun dropsBadFixesAndSpikes() {
        val pts = listOf(
            LatLng(0.0, 0.0),
            LatLng(47.6, -122.3),
            LatLng(47.60003, -122.3),
            LatLng(91.0, 0.0),
            LatLng(47.7, -122.3),
            LatLng(47.60006, -122.3),
            LatLng(Double.NaN, 1.0),
            LatLng(47.60009, -122.3)
        )
        val times = listOf(0.0, 0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0)
        assertEquals(
            listOf(LatLng(47.6, -122.3), LatLng(47.60003, -122.3), LatLng(47.60006, -122.3), LatLng(47.60009, -122.3)),
            Polyline.cleanGpsFixes(pts, times)
        )
        assertEquals(5, Polyline.cleanGpsFixes(pts).size)
        val lead = listOf(LatLng(48.0, -122.3), LatLng(47.6, -122.3), LatLng(47.60003, -122.3), LatLng(47.60006, -122.3))
        assertEquals(lead.drop(1), Polyline.cleanGpsFixes(lead, listOf(0.0, 1.0, 2.0, 3.0)))
    }

    @Test
    fun routeFromPointsIsNullWithoutTwoUsableFixes() {
        assertNull(Polyline.routeFromPoints(emptyList()))
        assertNull(Polyline.routeFromPoints(listOf(LatLng(0.0, 0.0), LatLng(47.6, -122.3))))
        val route = Polyline.routeFromPoints(randomWalk(7, 1800), maxPoints = 100)!!
        assertTrue(route.points.size <= 100)
        assertEquals(Polyline.bounds(route.points), route.bounds)
        assertEquals(route.points, Polyline.route(Polyline.encode(route.points))!!.points)
    }
}
