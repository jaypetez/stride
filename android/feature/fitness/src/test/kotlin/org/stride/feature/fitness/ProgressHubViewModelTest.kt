package org.stride.feature.fitness

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.database.entity.SyncStateEntity
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.shared.metrics.METRIC_CATALOGUE
import org.stride.core.shared.metrics.MetricEmptyReason
import org.stride.core.shared.metrics.MetricGroup
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.testing.MainDispatcherRule

/** NAV-020: the Progress hub and a metric page read the engine's tiles over the stored rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProgressHubViewModelTest {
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
    fun demoShowsEveryGroupAndTileInCatalogueOrder() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val expected = fx.insights.metrics().tiles.tiles
        ProgressHubViewModel(fx.insights, fx.prefs).uiState.test {
            val state = awaitWhere { !it.isLoading }
            assertEquals(MetricGroup.entries, state.groups.map { it.group })
            assertEquals(METRIC_CATALOGUE.map { it.id }, state.groups.flatMap { g -> g.tiles.map { it.id } })
            assertEquals(expected, state.groups.flatMap { it.tiles }, "the tiles are the engine's, untouched")
            assertEquals(listOf(4, 3, 3, 3), state.groups.map { it.tiles.size })
            assertTrue(state.groups.flatMap { it.tiles }.none { it.emptyReason != null }, "the demo has data for every metric")
            assertEquals(10_000.0, state.predictionDistanceM, "no goal race: the estimate is for 10K")
            assertFalse(state.isCalculating)
            assertFalse(state.showImportingNote)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun noDataShowsEveryTileWithItsEmptyReason() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        ProgressHubViewModel(fx.insights, fx.prefs).uiState.test {
            val state = awaitWhere { !it.isLoading }
            val tiles = state.groups.flatMap { it.tiles }
            assertEquals(METRIC_CATALOGUE.size, tiles.size, "groups and tiles never hide")
            assertTrue(tiles.all { it.emptyReason != null && it.value == null })
            assertEquals(MetricEmptyReason.NO_READINGS, tiles.first { it.id == MetricId.HRV }.emptyReason)
            assertEquals(MetricEmptyReason.NO_ACTIVITIES, tiles.first { it.id == MetricId.FORM }.emptyReason)
            assertFalse(state.isCalculating)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** MVP-024: runs stored but no daily loads yet (sync before its first recompute) is "calculating", not empty tiles. */
    @Test
    fun runsWithoutDailyLoadsAreCalculating() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val run = Activity(
            id = 1,
            name = "Run",
            sport = SportType.RUN,
            startEpochSec = 1_793_000_000,
            timeZone = "UTC",
            durationSec = 3000.0,
            movingTimeSec = 3000.0,
            distanceM = 9000.0,
            elevationGainM = null,
            avgHr = 145.0,
            maxHr = null,
            avgSpeedMps = 3.0,
            maxSpeedMps = null,
            avgCadenceSpm = null,
            calories = null,
            source = DataSource.GARMIN
        )
        fx.holder.db.activityDao().upsert(listOf(run.toEntity()))
        ProgressHubViewModel(fx.insights, fx.prefs).uiState.test {
            assertTrue(awaitWhere { !it.isLoading && it.isCalculating }.isCalculating)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** MVP-024: while the backfill runs, the tiles so far are shown with an "importing history" note. */
    @Test
    fun incompleteBackfillShowsTheImportingNote() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        ProgressHubViewModel(fx.insights, fx.prefs).uiState.test {
            assertFalse(awaitWhere { !it.isLoading }.showImportingNote)
            fx.holder.db.syncStateDao().upsert(
                SyncStateEntity(
                    backfillTargetDate = "2026-05-06",
                    backfillCursorDate = "2026-09-01",
                    backfillComplete = false,
                    lastSuccessEpochSec = null
                )
            )
            val importing = awaitWhere { it.importingHistory }
            assertTrue(importing.showImportingNote)
            assertTrue(importing.groups.isNotEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: a read error is the error state, and "Try again" reloads. */
    @Test
    fun loadErrorShowsErrorStateAndRetryRecovers() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val (flaky, _) = fx.flakyPrefs()
        val vm = ProgressHubViewModel(fx.insights, flaky)
        vm.uiState.test {
            assertTrue(awaitWhere { it.loadFailed }.groups.isEmpty())
            vm.retry()
            assertTrue(awaitWhere { !it.loadFailed && !it.isLoading }.groups.isNotEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun theRangeSwitchChangesTheSeriesAndIsKeptForTheSession() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val ranges = MetricRangeStore()
        val vm = MetricDetailViewModel("form", fx.insights, fx.prefs, ranges)
        vm.uiState.test {
            val opened = awaitWhere { !it.isLoading }
            assertEquals(MetricRange.THREE_MONTHS, opened.range, "pages open on 3 months")
            val detail = assertNotNull(opened.detail)
            assertEquals(MetricRange.THREE_MONTHS.days, detail.series.size)
            assertEquals(fx.insights.metrics().detail(MetricId.FORM, MetricRange.THREE_MONTHS), detail)
            assertEquals(listOf(MetricId.FITNESS, MetricId.FATIGUE, MetricId.LOAD_RATIO), opened.related.map { it.id })
            assertNotNull(opened.explanation)
            assertNotNull(opened.fitness, "form reuses the PMC card")

            vm.selectRange(MetricRange.FOUR_WEEKS)
            val month = awaitWhere { it.range == MetricRange.FOUR_WEEKS && it.detail?.range == MetricRange.FOUR_WEEKS }
            assertEquals(MetricRange.FOUR_WEEKS.days, month.detail?.series?.size)
            assertEquals(detail.headline, month.detail?.headline, "the headline stays now")
            cancelAndIgnoreRemainingEvents()
        }
        // Reopening the page keeps its range; another metric opens on the default.
        MetricDetailViewModel("form", fx.insights, fx.prefs, ranges).uiState.test {
            assertEquals(MetricRange.FOUR_WEEKS, awaitWhere { !it.isLoading }.range)
            cancelAndIgnoreRemainingEvents()
        }
        MetricDetailViewModel("hrv", fx.insights, fx.prefs, ranges).uiState.test {
            val hrv = awaitWhere { !it.isLoading }
            assertEquals(MetricRange.THREE_MONTHS, hrv.range)
            assertNull(hrv.fitness, "HRV reuses no Fitness card")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anUnknownMetricIsNotFound() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        MetricDetailViewModel("nope", fx.insights, fx.prefs, MetricRangeStore()).uiState.test {
            val state = awaitWhere { !it.isLoading }
            assertNull(state.metric)
            assertNull(state.detail)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
