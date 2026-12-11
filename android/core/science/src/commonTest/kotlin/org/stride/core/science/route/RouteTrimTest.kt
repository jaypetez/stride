package org.stride.core.science.route

import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** MAP-003 property tests: same properties as `packages/core/test/route-trim.test.ts`. */
class RouteTrimTest {
    /** A straight line due north from the equator, one point every [stepM] metres, at 5 decimals. */
    private fun northLine(count: Int, stepM: Double): List<LatLng> {
        val degPerM = 180 / (PI * Polyline.EARTH_RADIUS_M)
        return List(count) { LatLng(kotlin.math.round(it * stepM * degPerM * 1e5) / 1e5, 0.0) }
    }

    private fun lengthM(points: List<LatLng>): Double = points.zipWithNext { a, b -> Polyline.gpsDistanceM(a, b) }.sum()

    @Test
    fun offReturnsThePointsUnchanged() {
        val line = northLine(31, 100.0)
        assertEquals(line, Polyline.trimRoute(line, 0.0))
        assertEquals(line, Polyline.trimRoute(line, -5.0))
        assertEquals(line, Polyline.trimRoute(line, Double.NaN))
    }

    @Test
    fun removesTheFirstAndLastMetresAlongTheLine() {
        val line = northLine(31, 100.0)
        val out = Polyline.trimRoute(line, 500.0)
        assertTrue(abs(Polyline.gpsDistanceM(line.first(), out.first()) - 500) < 1.2)
        assertTrue(abs(Polyline.gpsDistanceM(line.last(), out.last()) - 500) < 1.2)
        assertTrue(abs(lengthM(out) - (lengthM(line) - 1000)) < 2.4)
        out.drop(1).dropLast(1).forEach { assertTrue(it in line) }
    }

    @Test
    fun aRouteNoLongerThanTwiceTheTrimLeavesNothing() {
        assertEquals(emptyList(), Polyline.trimRoute(northLine(10, 100.0), 500.0))
        assertEquals(emptyList(), Polyline.trimRoute(listOf(LatLng(1.0, 1.0)), 200.0))
        assertEquals(emptyList(), Polyline.trimRoute(emptyList(), 200.0))
    }

    @Test
    fun trimmedRouteHasFreshEndsAndBounds() {
        val route = assertNotNull(Polyline.route("_p~iF~ps|U_ulLnnqC_mqNvxq`@"))
        assertSame(route, Polyline.trimmedRoute(route, 0.0))
        val out = assertNotNull(Polyline.trimmedRoute(route, 1000.0))
        assertEquals(out.points.first(), out.start)
        assertTrue(out.start != route.start)
        assertEquals(out.start.lat, out.bounds.south)
        assertNull(Polyline.trimmedRoute(assertNotNull(Polyline.route("??_@?")), 200.0))
    }

    @Test
    fun theSettingOffersFourChoicesDefaultingToOff() {
        assertEquals("Hide start and finish", Polyline.ROUTE_TRIM_SETTING_LABEL)
        assertEquals(listOf(0, 200, 500, 1000), Polyline.ROUTE_TRIM_OPTIONS.map { it.metres })
        assertEquals(listOf("Off", "200 m", "500 m", "1 km"), Polyline.ROUTE_TRIM_OPTIONS.map { it.label })
        assertEquals(500, Polyline.routeTrimSetting(500))
        assertEquals(0, Polyline.routeTrimSetting(300))
        assertEquals(0, Polyline.routeTrimSetting(null))
    }
}
