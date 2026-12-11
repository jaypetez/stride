package org.stride.core.science.route

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Same fixtures as `packages/core/test/polyline.test.ts` (RACE-006). */
class PolylineTest {
    private val googleEncoded = "_p~iF~ps|U_ulLnnqC_mqNvxq`@"
    private val googlePoints = listOf(LatLng(38.5, -120.2), LatLng(40.7, -120.95), LatLng(43.252, -126.453))

    @Test
    fun `decodes and encodes the reference fixture`() {
        assertEquals(googlePoints, Polyline.decode(googleEncoded))
        assertEquals(googleEncoded, Polyline.encode(googlePoints))
        assertEquals(emptyList(), Polyline.decode(""))
    }

    @Test
    fun `round-trips across hemispheres and at precision 6`() {
        val pts = listOf(LatLng(-1.23456, 36.81234), LatLng(-1.23001, 36.82), LatLng(0.00001, -0.00001))
        assertEquals(pts, Polyline.decode(Polyline.encode(pts)))
        val p6 = listOf(LatLng(51.477928, -0.001545), LatLng(51.478001, -0.0015))
        assertEquals(p6, Polyline.decode(Polyline.encode(p6, 6), 6))
    }

    @Test
    fun `rejects malformed input`() {
        assertFailsWith<IllegalArgumentException> { Polyline.decode("_p~iF~ps|") }
        assertFailsWith<IllegalArgumentException> { Polyline.decode("_p~iF ~ps|U") }
    }

    @Test
    fun `route has bounds and both ends or is null when there is nothing to draw`() {
        val route = Polyline.route(googleEncoded)!!
        assertEquals(RouteBounds(south = 38.5, west = -126.453, north = 43.252, east = -120.2), route.bounds)
        assertEquals(LatLng(38.5, -120.2), route.start)
        assertEquals(LatLng(43.252, -126.453), route.finish)
        assertNull(Polyline.route(null as String?))
        assertNull(Polyline.route(""))
        assertNull(Polyline.route("??"))
        assertNull(Polyline.route("_p~iF~ps|"))
        assertNull(Polyline.route(listOf(LatLng(0.0, 0.0), LatLng(95.0, 0.0))))
    }

    @Test
    fun `projection fits the padded box with north up`() {
        val p = Polyline.project(Polyline.route(googleEncoded)!!, 200f, 100f, 10f)
        p.xs.forEach { assertTrue(it in 9.99f..190.01f) }
        p.ys.forEach { assertTrue(it in 9.99f..90.01f) }
        assertEquals(90f, p.ys[0], 0.01f) // southernmost start sits on the bottom edge
        assertEquals(p.xs.min(), p.xs[2]) // westernmost finish is leftmost
    }

    @Test
    fun `degenerate route is centred`() {
        val r = Route(listOf(LatLng(1.0, 1.0), LatLng(1.0, 1.0)), RouteBounds(1.0, 1.0, 1.0, 1.0))
        val p = Polyline.project(r, 100f, 50f)
        assertEquals(listOf(50f, 50f), p.xs)
        assertEquals(listOf(25f, 25f), p.ys)
    }
}
