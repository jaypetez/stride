package org.stride.feature.activities

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.YearMonth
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
import org.stride.core.designsystem.chart.ChartMath
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.testing.MainDispatcherRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ActivitiesViewModelTest {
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
    fun listIsNewestFirstAndGroupedByMonth() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val total = fx.activities.observeActivities().first().size
        ActivitiesViewModel(fx.activities, fx.races, fx.prefs).uiState.test {
            val state = awaitWhere { !it.isLoading }
            val flat = state.months.flatMap { it.activities }
            assertEquals(total, flat.size)
            assertEquals(flat.sortedByDescending { it.activity.startEpochSec }, flat)
            assertEquals(state.months.map { it.key }.sortedDescending(), state.months.map { it.key })
            assertTrue(state.months.first().month in setOf(YearMonth.of(2026, 11), YearMonth.of(2026, 10)))
            assertTrue(flat.all { it.metrics != null })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun detailCarriesMetricsLapsChartsAndZoneShares() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val run = fx.activities.observeActivities().first().first { it.activity.hasStreams && it.activity.sport.isRun }
        ActivityDetailViewModel(run.activity.id, fx.activities, fx.prefs).uiState.test {
            val state = awaitWhere { !it.isLoading }
            val detail = assertNotNull(state.detail)
            assertEquals(run.activity.id, detail.activity.id)
            assertTrue(detail.laps.isNotEmpty())
            val charts = assertNotNull(state.charts)
            assertTrue(charts.timeSec.size <= MAX_CHART_POINTS)
            assertEquals(charts.timeSec.size, assertNotNull(charts.heartRate).size)
            assertEquals(charts.timeSec.size, assertNotNull(charts.paceSecPerKm).size)
            assertEquals(5, state.zoneShares.size)
            assertEquals(1.0, state.zoneShares.sum(), 1e-9)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** MAP-010: a stored route reaches the RouteCard; a run without one shows no card. */
    @Test
    fun detailDecodesTheStoredRoute() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val runs = fx.activities.observeActivities().first().filter { it.activity.sport.isRun }
        val withGps = runs[0].activity.id
        val withoutGps = runs[1].activity.id
        val pointCount = Polyline.decode(DEMO_ROUTE_POLYLINE).size
        val stored = ActivityRoute(withGps, DEMO_ROUTE_POLYLINE, DoubleArray(pointCount) { it * 10.0 }, null)
        fx.holder.db.routeDao().upsert(stored.toEntity())
        // Demo mode stores MAP-004's synthetic route for every outdoor run; drop one to stand in for a run without GPS.
        fx.holder.db.routeDao().delete(withoutGps)
        ActivityDetailViewModel(withGps, fx.activities, fx.prefs).uiState.test {
            val state = awaitWhere { !it.isLoading }
            assertEquals(stored, assertNotNull(state.detail).route)
            val route = assertNotNull(state.route)
            assertEquals(pointCount, route.points.size)
            cancelAndIgnoreRemainingEvents()
        }
        ActivityDetailViewModel(withoutGps, fx.activities, fx.prefs).uiState.test {
            assertNull(awaitWhere { !it.isLoading }.route)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** MAP-003: "Hide start and finish" trims the drawn route, never the stored one; a short run shows no map. */
    @Test
    fun detailAppliesThePrivacyTrim() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val runs = fx.activities.observeActivities().first().filter { it.activity.sport.isRun }
        val long = runs[0].activity.id
        val short = runs[1].activity.id
        val pointCount = Polyline.decode(DEMO_ROUTE_POLYLINE).size
        val stored = ActivityRoute(long, DEMO_ROUTE_POLYLINE, DoubleArray(pointCount) { it * 10.0 }, null)
        fx.holder.db.routeDao().upsert(stored.toEntity())
        // ~670 m: shorter than twice a 500 m trim.
        val shortLine = Polyline.encode(listOf(LatLng(47.6, -122.3), LatLng(47.603, -122.3), LatLng(47.606, -122.3)))
        fx.holder.db.routeDao().upsert(ActivityRoute(short, shortLine, null, null).toEntity())
        val full = assertNotNull(Polyline.route(DEMO_ROUTE_POLYLINE))

        ActivityDetailViewModel(long, fx.activities, fx.prefs).uiState.test {
            assertEquals(full, awaitWhere { !it.isLoading }.route, "Off draws the whole route")
            fx.prefs.setRouteTrimM(500)
            val trimmed = awaitWhere { it.route != full }
            assertEquals(Polyline.trimmedRoute(full, 500.0), trimmed.route)
            assertTrue(assertNotNull(trimmed.route).start != full.start)
            assertEquals(stored, assertNotNull(trimmed.detail).route, "the stored route is untouched")
            cancelAndIgnoreRemainingEvents()
        }
        ActivityDetailViewModel(short, fx.activities, fx.prefs).uiState.test {
            assertNull(awaitWhere { !it.isLoading }.route, "shorter than twice the trim: no map")
            fx.prefs.setRouteTrimM(0)
            assertNotNull(awaitWhere { it.route != null }.route)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: a read error is the error state, and "Try again" reloads. */
    @Test
    fun listErrorShowsErrorStateAndRetryRecovers() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val (flaky, _) = fx.flakyPrefs()
        val vm = ActivitiesViewModel(fx.activities, fx.races, flaky)
        vm.uiState.test {
            assertTrue(awaitWhere { it.loadFailed }.months.isEmpty())
            vm.retry()
            assertTrue(awaitWhere { !it.loadFailed && !it.isLoading }.months.isNotEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun detailErrorShowsErrorStateAndRetryRecovers() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val run = fx.activities.observeActivities().first().first()
        val (flaky, _) = fx.flakyPrefs()
        val vm = ActivityDetailViewModel(run.activity.id, fx.activities, flaky)
        vm.uiState.test {
            assertNull(awaitWhere { it.loadFailed }.detail)
            vm.retry()
            assertNotNull(awaitWhere { !it.loadFailed && !it.isLoading }.detail)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun unknownActivityIsNotFound() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        ActivityDetailViewModel(424_242L, fx.activities, fx.prefs).uiState.test {
            assertNull(awaitWhere { !it.isLoading }.detail)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun streamChartsDownsampleAndConvertSpeedToPace() {
        val n = 3_000
        val streams = ActivityStreams(
            activityId = 1,
            timeSec = DoubleArray(n) { it.toDouble() },
            heartRate = DoubleArray(n) { if (it in 100..199) Double.NaN else 150.0 },
            speedMps = DoubleArray(n) { 4.0 }
        )
        val charts = assertNotNull(streamCharts(streams))
        val stride = ChartMath.downsampleStride(n, MAX_CHART_POINTS)
        assertEquals(0.0, charts.timeSec[0])
        assertEquals(stride.toDouble(), charts.timeSec[1])
        assertTrue(charts.paceSecPerKm!!.all { it == 250.0 })
        assertTrue(charts.heartRate!!.any { it.isNaN() }, "an all-gap bucket stays a gap")
        assertNull(streamCharts(ActivityStreams(1, DoubleArray(10) { it.toDouble() })))
    }
}
