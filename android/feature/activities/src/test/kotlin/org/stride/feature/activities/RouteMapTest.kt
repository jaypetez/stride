package org.stride.feature.activities

import androidx.compose.ui.geometry.Offset
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.database.toEntity
import org.stride.core.model.ActivityRoute
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.RoutePaceBand
import org.stride.core.science.route.RouteSplitUnit
import org.stride.core.science.route.RouteTrack
import org.stride.core.science.route.RouteTracks
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.testing.MainDispatcherRule
import org.stride.core.testing.ScreenshotDefaults

/**
 * MAP-012: the full-screen route map's layers (markers, pace colours, privacy trim, all from core:science), its
 * view model, and the runs-list thumbnails. Offline: no tiles, no network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class RouteMapTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun <T> ReceiveTurbine<T>.awaitWhere(predicate: (T) -> Boolean): T {
        var item = awaitItem()
        while (!predicate(item)) item = awaitItem()
        return item
    }

    @Test
    fun `layers carry core's markers and pace segments for the whole route when the trim is off`() {
        val stored = timedRoute(1L)
        val layers = assertNotNull(routeMapLayers(stored, 0, UnitSystem.METRIC, 50.0))
        val track = track(stored)
        assertEquals(Polyline.route(DEMO_ROUTE_POLYLINE), layers.route)
        assertEquals(RouteTracks.routeSplitMarkers(track, RouteSplitUnit.KM), layers.markers)
        assertEquals(RouteTracks.routePaceSegments(track, danielsPaces(50.0)), layers.segments)
        assertTrue(layers.markers.size >= 9, "a ~10 km loop has a marker per km")
        assertTrue(layers.bands.size >= 2, "easy and tempo stretches are two bands")
        assertEquals(RoutePaceBand.entries.filter { it in layers.bands }, layers.bands, "the legend runs slow to fast")
    }

    @Test
    fun `the privacy trim applies to the line, the markers and the pace colours`() {
        val stored = timedRoute(1L)
        val off = assertNotNull(routeMapLayers(stored, 0, UnitSystem.METRIC, 50.0))
        val trimmed = assertNotNull(routeMapLayers(stored, 1000, UnitSystem.METRIC, 50.0))
        val track = track(stored)
        assertEquals(Polyline.trimmedRoute(off.route, 1000.0), trimmed.route)
        assertEquals(RouteTracks.trimmedRouteSplitMarkers(track, RouteSplitUnit.KM, 1000.0), trimmed.markers)
        assertTrue(trimmed.markers.size < off.markers.size)
        val kept = assertNotNull(RouteTracks.trimRouteTrack(track, 1000.0))
        assertEquals(RouteTracks.routePaceSegments(kept, danielsPaces(50.0)), trimmed.segments)
        assertEquals(trimmed.route.start, trimmed.segments.first().points.first(), "colours start at the trimmed start")
        assertEquals(trimmed.route.finish, trimmed.segments.last().points.last(), "and stop at the trimmed finish")
    }

    @Test
    fun `markers follow the unit setting, pace colours need a VDOT, and an untimed route is a plain line`() {
        val stored = timedRoute(1L)
        val miles = assertNotNull(routeMapLayers(stored, 0, UnitSystem.IMPERIAL, 50.0))
        assertTrue(miles.markers.isNotEmpty() && miles.markers.all { it.unit == RouteSplitUnit.MI })
        val noVdot = assertNotNull(routeMapLayers(stored, 0, UnitSystem.METRIC, null))
        assertTrue(noVdot.segments.isEmpty())
        assertTrue(noVdot.markers.isNotEmpty())
        val untimed = assertNotNull(routeMapLayers(stored.copy(timeSec = null), 0, UnitSystem.METRIC, 50.0))
        assertTrue(untimed.segments.isEmpty() && untimed.markers.isEmpty())
        val short = ActivityRoute(1L, SHORT_LINE, null, null, size = 3)
        assertNull(routeMapLayers(short, 500, UnitSystem.METRIC, 50.0), "shorter than twice the trim: no map")
    }

    @Test
    fun `marks that would cover another mark or the finish are left out`() {
        val circles = listOf(0f, 100f, 105f, 200f).map { Offset(it, 0f) to 10f }
        assertEquals(listOf(1, 3), clearMarks(circles, taken = listOf(Offset(4f, 0f) to 6f)))
        assertEquals(listOf(0, 1, 3), clearMarks(circles, taken = emptyList()))
    }

    @Test
    fun `a long run shows every second or fifth marker, so they never cover the line`() {
        val layers = assertNotNull(routeMapLayers(timedRoute(1L), 0, UnitSystem.METRIC, 50.0))
        assertEquals(1, layers.markerStep(12))
        assertEquals(layers, layers.withMarkersEvery(1))
        val step = layers.markerStep(5)
        assertEquals(2, step)
        assertEquals(listOf(2, 4, 6, 8, 10), layers.withMarkersEvery(step).markers.map { it.n })
    }

    @Test
    fun `thumbnails are core's trimmed route simplified to a few points`() {
        val full = Polyline.route(DEMO_ROUTE_POLYLINE)!!
        val thumb = assertNotNull(thumbnailRoute(DEMO_ROUTE_POLYLINE, 0))
        assertTrue(thumb.points.size <= THUMBNAIL_MAX_POINTS)
        assertEquals(full.start, thumb.start)
        val trimmed = assertNotNull(thumbnailRoute(DEMO_ROUTE_POLYLINE, 500))
        assertEquals(Polyline.trimmedRoute(full, 500.0)!!.start, trimmed.start)
        assertNull(thumbnailRoute(SHORT_LINE, 500))
    }

    @Test
    fun `the view model loads the layers, applies the trim and toggles pace colours`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val run = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity
        val stored = timedRoute(run.id)
        fx.holder.db.routeDao().upsert(stored.toEntity())
        val vm = main.closing(RouteMapViewModel(run.id, fx.activities, fx.insights, fx.prefs, fx.dispatcher))
        vm.uiState.test {
            val loaded = awaitWhere { it.layers?.segments?.isNotEmpty() == true }
            assertEquals(run.name, loaded.name)
            assertTrue(loaded.paceColours)
            val layers = assertNotNull(loaded.layers)
            assertTrue(layers.markers.isNotEmpty())
            vm.setPaceColours(false)
            assertEquals(layers, awaitWhere { !it.paceColours }.layers, "the toggle changes how, not what, is drawn")
            fx.prefs.setRouteTrimM(1000)
            val trimmed = awaitWhere { it.layers?.route != layers.route }
            assertEquals(Polyline.trimmedRoute(layers.route, 1000.0), trimmed.layers?.route)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the runs list gets a thumbnail per GPS run, trimmed with the setting`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val runs = fx.activities.observeActivities().first()
        val withGps = runs.first { it.activity.sport.isRun }.activity.id
        val withoutGps = runs.filter { it.activity.sport.isRun }[1].activity.id
        fx.holder.db.routeDao().upsert(ActivityRoute(withGps, DEMO_ROUTE_POLYLINE, null, null, size = 121).toEntity())
        fx.holder.db.routeDao().delete(withoutGps)
        main.closing(fx.listViewModel()).uiState.test {
            val state = awaitWhere { !it.isLoading && withGps in it.thumbnails }
            assertEquals(thumbnailRoute(DEMO_ROUTE_POLYLINE, 0), state.thumbnails[withGps])
            assertTrue(withoutGps !in state.thumbnails, "a run without GPS has no thumbnail")
            assertTrue(state.thumbnails.keys.all { id -> runs.any { it.activity.id == id } })
            fx.prefs.setRouteTrimM(500)
            val trimmed = awaitWhere { it.thumbnails[withGps] != state.thumbnails[withGps] }
            assertEquals(thumbnailRoute(DEMO_ROUTE_POLYLINE, 500), trimmed.thumbnails[withGps])
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun track(stored: ActivityRoute): RouteTrack = RouteTracks.routeTrackOf(
        Polyline.decode(stored.polyline),
        stored.distanceM?.toList(),
        stored.timeSec?.toList()
    )!!

    companion object {
        /** ~670 m: shorter than twice a 500 m trim. */
        val SHORT_LINE: String = Polyline.encode(listOf(LatLng(47.6, -122.3), LatLng(47.603, -122.3), LatLng(47.606, -122.3)))

        /**
         * The demo loop as a stored FIT route: cumulative distance along the line and elapsed time at 5:30 /km,
         * with a tempo at 4:10 /km from 4 to 7 km, so the line has an easy and a threshold band at VDOT 50.
         */
        fun timedRoute(activityId: Long): ActivityRoute {
            val points = Polyline.decode(DEMO_ROUTE_POLYLINE)
            val distance = DoubleArray(points.size)
            val time = DoubleArray(points.size)
            for (i in 1 until points.size) {
                val d = Polyline.gpsDistanceM(points[i - 1], points[i])
                val pace = if (distance[i - 1] in 4_000.0..7_000.0) 250.0 else 330.0
                distance[i] = distance[i - 1] + d
                time[i] = time[i - 1] + d * pace / 1000
            }
            return ActivityRoute(activityId, DEMO_ROUTE_POLYLINE, timeSec = time, distanceM = distance)
        }
    }
}
