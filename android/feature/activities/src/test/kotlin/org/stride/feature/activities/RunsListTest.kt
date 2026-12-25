package org.stride.feature.activities

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.Activity
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.DataSource
import org.stride.core.model.RaceEntry
import org.stride.core.model.RaceVerdict
import org.stride.core.model.SportType
import org.stride.core.testing.MainDispatcherRule

/** RVP-041/042: filters, month totals, the post-run feel and the order of the Records page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RunsListTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun <T> ReceiveTurbine<T>.awaitWhere(predicate: (T) -> Boolean): T {
        var item = awaitItem()
        while (!predicate(item)) item = awaitItem()
        return item
    }

    private fun item(id: Long, sport: SportType, distanceM: Double = 10_000.0, moving: Double? = 3_000.0) = ActivityWithMetrics(
        Activity(
            id = id, name = sport.label, sport = sport, startEpochSec = 1_793_430_000 + id, timeZone = "UTC", durationSec = 3_600.0,
            movingTimeSec = moving, distanceM = distanceM, elevationGainM = null, avgHr = null, maxHr = null, avgSpeedMps = null,
            maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = DataSource.DEMO
        ),
        null
    )

    @Test
    fun `month totals count runs only, unless there are none`() {
        val mixed = listOf(item(1, SportType.RUN), item(2, SportType.TRAIL_RUN, 5_000.0, moving = null), item(3, SportType.CYCLE, 40_000.0))
        assertEquals(MonthTotals(count = 2, distanceM = 15_000.0, timeSec = 6_600.0, ofRuns = true), monthTotals(mixed))
        assertEquals(MonthTotals(1, 40_000.0, 3_000.0, ofRuns = false), monthTotals(mixed.drop(2)))
    }

    @Test
    fun `only filters that change the list are offered`() {
        val run = item(1, SportType.RUN)
        val swim = item(2, SportType.SWIM)
        assertEquals(listOf<RunsFilter>(RunsFilter.All), runsFilters(listOf(run), emptySet()))
        assertEquals(listOf(RunsFilter.All, RunsFilter.Races), runsFilters(listOf(run), setOf(1L)))
        assertEquals(
            listOf(RunsFilter.All, RunsFilter.Runs, RunsFilter.Sport(SportType.SWIM)),
            runsFilters(listOf(run, swim), emptySet())
        )
        assertEquals(listOf<RunsFilter>(RunsFilter.All), runsFilters(listOf(swim), emptySet()))
    }

    @Test
    fun `the races filter shows the races, and goes back to all when the last one is rejected`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val races = fx.races.observeRaceIds().first()
        val vm = fx.listViewModel()
        vm.uiState.test {
            val all = awaitWhere { !it.isLoading && it.raceIds.isNotEmpty() }
            vm.show(RunsFilter.Races)
            val shown = awaitWhere { it.filter == RunsFilter.Races }
            assertEquals(races, shown.months.flatMap { m -> m.activities.map { it.activity.id } }.toSet())
            races.forEach { fx.races.setVerdict(it, RaceVerdict.REJECTED) }
            val back = awaitWhere { it.filter == RunsFilter.All }
            assertEquals(all.months.map { it.key }, back.months.map { it.key })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `how a run felt is saved, shown and removed`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        val vm = fx.detailViewModel(id)
        vm.uiState.test {
            assertNull(assertNotNull(awaitWhere { it.model != null }.model).feel)
            vm.saveFeel(7, "Windy")
            val felt = assertNotNull(awaitWhere { it.model?.feel != null }.model?.feel)
            assertEquals(7, felt.effort)
            assertEquals("Windy", felt.note)
            vm.saveFeel(null, null)
            awaitWhere { it.model != null && it.model.feel == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** RVP-040: the streams are reduced on the injected background dispatcher, never on the main thread. */
    @Test
    fun `the run page is worked out on the background dispatcher`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val id = fx.activities.observeActivities().first().first { it.activity.hasStreams }.activity.id
        val background = CountingDispatcher(StandardTestDispatcher(testScheduler))
        fx.detailViewModel(id, dispatcher = background).uiState.test {
            assertNotNull(awaitWhere { !it.isLoading }.charts)
            assertTrue(background.dispatched > 0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private class CountingDispatcher(private val delegate: CoroutineDispatcher) : CoroutineDispatcher() {
        var dispatched = 0
            private set

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatched++
            delegate.dispatch(context, block)
        }
    }

    @Test
    fun `records asks about undecided runs only and keeps what was rejected`() {
        fun race(id: Long, isRace: Boolean, verdict: RaceVerdict? = null) = RaceEntry(
            activityId = id, name = "Run $id", date = LocalDate.of(2026, 10, 1).plusDays(id).toString(), startEpochSec = id,
            distanceM = 10_000.0, movingTimeSec = 2_500.0, elapsedTimeSec = 2_500.0, vdot = 48.0, score = 0.6, isRace = isRace,
            detectedIsRace = isRace, override = verdict
        )
        val state = RacesUiState(
            isLoading = false,
            races = listOf(
                race(1, isRace = true),
                race(2, isRace = false),
                race(3, isRace = true, RaceVerdict.CONFIRMED),
                race(4, isRace = false, RaceVerdict.REJECTED)
            )
        )
        assertEquals(listOf(2L), state.toConfirm.map { it.activityId })
        assertEquals(listOf(1L, 3L), state.history.map { it.activityId })
        assertEquals(listOf(4L), state.rejected.map { it.activityId })
    }
}
