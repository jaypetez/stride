package org.stride.core.shared.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.stride.core.model.SportType
import org.stride.core.science.route.Polyline

/** MAP-004: every outdoor demo run has a synthetic route, rides and indoor runs have none. */
class DemoRoutesTest {
    private val today = LocalDate.parse("2026-11-01")

    @Test
    fun everyOutdoorRunHasARouteAndRidesHaveNone() {
        val data = DemoDataGenerator.generate(today)
        val runs = data.activities.filter { it.activity.sport == SportType.RUN }
        assertTrue(runs.isNotEmpty())
        runs.forEach { assertNotNull(Polyline.route(it.route), "route for ${it.activity.id}") }
        data.activities.filter { it.activity.sport == SportType.CYCLE }.forEach { assertNull(it.route) }
    }

    @Test
    fun treadmillRunsAndOtherSportsAreIndoorOrNotRuns() {
        assertTrue(DemoRoutes.isOutdoorRun(SportType.RUN))
        assertTrue(DemoRoutes.isOutdoorRun(SportType.TRAIL_RUN))
        assertFalse(DemoRoutes.isOutdoorRun(SportType.TREADMILL_RUN))
        assertFalse(DemoRoutes.isOutdoorRun(SportType.CYCLE))
    }

    @Test
    fun routesAreDeterministicAndStartAtTheParkGate() {
        assertEquals(DemoRoutes.polyline(3, 8000.0), DemoRoutes.polyline(3, 8000.0))
        assertNotEquals(DemoRoutes.polyline(3, 8000.0), DemoRoutes.polyline(4, 8000.0))
        val route = assertNotNull(Polyline.route(DemoRoutes.polyline(5, 12_000.0)))
        assertTrue(kotlin.math.abs(route.start.lat - DemoRoutes.PARK_GATE.lat) < 1e-4)
        assertTrue(kotlin.math.abs(route.start.lng - DemoRoutes.PARK_GATE.lng) < 1e-4)
        assertTrue(route.points.size <= Polyline.ROUTE_MAX_POINTS)
    }

    @Test
    fun longRunsTakeTheRiverOrTheLakeAndShortRunsGetNoRoute() {
        assertEquals("River path out-and-back", DemoRoutes.PATHS[DemoRoutes.pathIndex(0, DemoRoutes.LONG_RUN_M)].name)
        assertEquals("Lake loop", DemoRoutes.PATHS[DemoRoutes.pathIndex(1, DemoRoutes.LONG_RUN_M)].name)
        assertNull(DemoRoutes.polyline(0, 50.0))
        assertNull(DemoRoutes.polyline(0, Double.NaN))
    }
}
