package org.stride.feature.fitness

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.run.DurabilityDirection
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

    private fun hub(fx: DemoDataFixture, prefs: UserPreferences = fx.prefs) =
        main.closing(ProgressHubViewModel(fx.insights, fx.progress, fx.runReviews, prefs, fx.clock))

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
        hub(fx).uiState.test {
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
        hub(fx).uiState.test {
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
        hub(fx).uiState.test {
            assertTrue(awaitWhere { !it.isLoading && it.isCalculating }.isCalculating)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** MVP-024: while the backfill runs, the tiles so far are shown with an "importing history" note. */
    @Test
    fun incompleteBackfillShowsTheImportingNote() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        hub(fx).uiState.test {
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
        val vm = hub(fx, flaky)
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
        val vm = main.closing(MetricDetailViewModel("form", fx.insights, fx.progress, fx.prefs, ranges))
        vm.uiState.test {
            val opened = awaitWhere { !it.isLoading }
            assertEquals(MetricRange.THREE_MONTHS, opened.range, "pages open on 3 months")
            val detail = assertNotNull(opened.detail)
            assertEquals(MetricRange.THREE_MONTHS.days, detail.series.size)
            assertEquals(fx.insights.metrics().detail(MetricId.FORM, MetricRange.THREE_MONTHS), detail)
            assertEquals(listOf(MetricId.FITNESS, MetricId.FATIGUE, MetricId.LOAD_RATIO), opened.related.map { it.id })
            assertNotNull(opened.explanation)
            assertNull(opened.fitness, "form has one chart and no second one under it")
            assertEquals(detail.series.size, opened.trend?.size, "a noisy metric has its trend")
            assertEquals(opened.related.map { it.id }.toSet(), opened.sparks.keys)

            vm.selectRange(MetricRange.FOUR_WEEKS)
            val month = awaitWhere { it.range == MetricRange.FOUR_WEEKS && it.detail?.range == MetricRange.FOUR_WEEKS }
            assertEquals(MetricRange.FOUR_WEEKS.days, month.detail?.series?.size)
            assertEquals(detail.headline, month.detail?.headline, "the headline stays now")
            cancelAndIgnoreRemainingEvents()
        }
        // Reopening the page keeps its range; another metric opens on the default.
        main.closing(MetricDetailViewModel("form", fx.insights, fx.progress, fx.prefs, ranges)).uiState.test {
            assertEquals(MetricRange.FOUR_WEEKS, awaitWhere { !it.isLoading }.range)
            cancelAndIgnoreRemainingEvents()
        }
        main.closing(MetricDetailViewModel("hrv", fx.insights, fx.progress, fx.prefs, ranges)).uiState.test {
            val hrv = awaitWhere { !it.isLoading }
            assertEquals(MetricRange.THREE_MONTHS, hrv.range)
            assertNull(hrv.fitness, "HRV reuses no Fitness card")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anUnknownMetricIsNotFound() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        main.closing(MetricDetailViewModel("nope", fx.insights, fx.progress, fx.prefs, MetricRangeStore())).uiState.test {
            val state = awaitWhere { !it.isLoading }
            assertNull(state.metric)
            assertNull(state.detail)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The hub does not wait for the long runs or the week; they arrive on their own. */
    @Test
    fun theHeroTheLoadAndTheWeekComeFromTheEngine() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        hub(fx).uiState.test {
            val state = awaitWhere { it.durability != null && it.week != null }
            assertEquals("2026-11-01", state.season.last().date)
            assertEquals(state.tiles.getValue(MetricId.FITNESS).value, state.season.last().fitness)
            assertEquals(METRIC_CATALOGUE.map { it.id }.toSet(), state.sparks.keys)
            assertNotNull(state.sparks.getValue(MetricId.RESTING_HR).normal, "the demo has enough mornings for a normal range")
            val load = assertNotNull(state.load)
            assertEquals(load.total7, load.running7 + load.other7, 0.11)
            assertEquals(load.running7, state.loadWeeks.last().running, 0.11)
            assertEquals("2026-10-26", state.week?.weekStart)
            assertTrue(assertNotNull(state.calendar).activeDays > 0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun theRunningLoadPageFollowsItsRange() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = main.closing(RunningLoadViewModel(fx.progress))
        vm.uiState.test {
            assertEquals(13, awaitWhere { !it.isLoading }.load?.weeks?.size)
            vm.selectRange(MetricRange.FOUR_WEEKS)
            val month = awaitWhere { it.range == MetricRange.FOUR_WEEKS && it.load?.weeks?.size == 4 }
            assertTrue(assertNotNull(month.load).weeks.all { it.running <= it.total })
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1227: a jump in distance is still told on a rest day, without "keep the next days easy". */
    @Test
    fun aRestDayKeepsTheFactsOfTheLoadAndTheHero() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val dao = fx.holder.db.activityDao()
        val last = dao.allChronological().last { it.toModel().sport == SportType.RUN }
        dao.upsert(listOf(last.copy(distanceM = 40_000.0)))
        suspend fun jump() = assertNotNull(fx.progress.observeRunningLoad(flowOf(MetricRange.FOUR_WEEKS)).first().spike)
        val before = jump()
        assertTrue(before.sentence.endsWith("in a large study, so keep the next days easy."), before.sentence)
        assertFalse(hubState(fx.progress.observeOverview().first()).resting)

        fx.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val now = jump()
        assertTrue(now.sentence.endsWith("in a large study."), now.sentence)
        assertEquals(before.copy(sentence = ""), now.copy(sentence = ""))
        assertTrue(hubState(fx.progress.observeOverview().first()).resting)
    }

    @Test
    fun durabilityWithoutLongRunsSaysThereIsNotEnough() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        main.closing(DurabilityViewModel(fx.progress)).uiState.test {
            val trend = assertNotNull(awaitWhere { !it.isLoading }.trend)
            assertEquals(DurabilityDirection.NOT_ENOUGH, trend.direction)
            assertTrue(trend.points.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
