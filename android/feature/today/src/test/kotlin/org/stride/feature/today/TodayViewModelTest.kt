package org.stride.feature.today

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import org.stride.core.data.insights.deltaFrom
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.WorkoutType
import org.stride.core.testing.MainDispatcherRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TodayViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun DemoDataFixture.viewModel() = TodayViewModel(insights, activities, wellness, prefs, sync, planAdaptation())

    private suspend fun ReceiveTurbine<TodayUiState>.awaitLoaded(): TodayUiState {
        var state = awaitItem()
        while (state.isLoading) state = awaitItem()
        return state
    }

    @Test
    fun demoDataShowsFormLastRunWeekAndNextWorkout() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val expected = fx.insights.today()
        val newestRun = fx.activities.observeActivities().first().filter { it.activity.sport.isRun }.maxBy { it.activity.startEpochSec }

        fx.viewModel().uiState.test {
            val state = awaitLoaded()
            val content = assertNotNull(state.content)
            assertTrue(state.demoMode)
            assertEquals(expected.form, content.form)
            assertEquals(expected.band, content.band)
            assertEquals(newestRun.activity.id, content.lastRun?.activity?.id)
            assertEquals(expected.thisWeek.deltaFrom(expected.lastWeek), content.weekDelta)
            assertEquals(expected.nextWorkout, assertNotNull(content.nextWorkout))
            assertNotNull(content.wellness?.restingHr)
            assertEquals(expected.readiness, assertNotNull(content.readiness))
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** RACE-024: an elevated Garmin resting HR shows low readiness with reasons and downgrades the next workout. */
    @Test
    fun elevatedRestingHrShowsLowReadinessAndAnEasierNextWorkout() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.elevateRestingHr()

        fx.viewModel().uiState.test {
            var state = awaitLoaded()
            while (state.content?.readiness?.reasons?.first()?.startsWith("Resting HR ${DemoDataFixture.ELEVATED_RESTING_HR} ") != true) {
                state = awaitItem()
            }
            assertEquals(ReadinessLevel.LOW, state.content?.readiness?.level)
            val content = assertNotNull(state.content)
            val readiness = assertNotNull(content.readiness)
            assertTrue(readiness.score < 60)
            assertTrue(readiness.reasons.first().startsWith("Resting HR ${DemoDataFixture.ELEVATED_RESTING_HR} bpm"))
            val next = assertNotNull(content.nextWorkout)
            assertTrue(next.type == WorkoutType.EASY || next.type == WorkoutType.RECOVERY, "got ${next.type}")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun noDataIsTheEmptyState() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.viewModel().uiState.test {
            val state = awaitLoaded()
            assertNull(state.content)
            assertFalse(state.demoMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: a repository error becomes the error state instead of crashing; "Try again" reloads. */
    @Test
    fun loadErrorShowsErrorStateAndRetryRecovers() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val (flaky, store) = fx.flakyPrefs(failures = 1)
        val vm = TodayViewModel(fx.insights, fx.activities, fx.wellness, flaky, fx.sync, fx.planAdaptation())
        vm.uiState.test {
            var state = awaitItem()
            while (!state.loadFailed) state = awaitItem()
            assertNull(state.content)
            vm.retry()
            state = awaitItem()
            while (state.loadFailed || state.content == null) state = awaitItem()
            assertTrue(state.demoMode)
            assertEquals(0, store.failures)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: after process death the in-memory status is Idle; the persisted failure still shows. */
    @Test
    fun persistedSyncFailureShowsAfterProcessDeath() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.setLastSyncFailure(SyncFailure.OFFLINE.name)
        fx.viewModel().uiState.test {
            assertEquals(SyncProgress.Failed(SyncFailure.OFFLINE), awaitLoaded().sync)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: demo mode never syncs, so a failure persisted by a real sync is not shown there. */
    @Test
    fun persistedSyncFailureIsHiddenInDemoMode() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.setLastSyncFailure(SyncFailure.KEY_INVALID.name)
        fx.prefs.setDemoMode(true)
        fx.viewModel().uiState.test {
            var state = awaitLoaded()
            while (!state.demoMode) state = awaitItem()
            assertEquals(SyncProgress.Idle, state.sync)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun pullToRefreshRequestsASyncAndShowsProgress() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = fx.viewModel()
        vm.uiState.test {
            assertFalse(awaitLoaded().isRefreshing)
            vm.refresh()
            assertEquals(1, fx.sync.syncRequests)
            fx.sync.state.value = SyncProgress.Running(SyncPhase.IMPORTING, 3, 10)
            assertTrue(awaitItem().isRefreshing)
            fx.sync.state.value = SyncProgress.Succeeded(atEpochSec = 1L, newActivities = 2)
            assertFalse(awaitItem().isRefreshing)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-031: Today left open past midnight moves to the new day without user action. */
    @Test
    fun crossingMidnightUpdatesToday() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.clock.instant = java.time.Instant.parse("2026-11-01T23:59:00Z")
        val scheduler = testScheduler
        fx.viewModel().uiState.test {
            var state = awaitLoaded()
            while (state.content?.today != "2026-11-01") state = awaitItem()
            fx.clock.instant = java.time.Instant.parse("2026-11-02T00:00:05Z")
            scheduler.advanceTimeBy(61_000)
            while (state.content?.today != "2026-11-02") state = awaitItem()
            assertEquals("2026-11-02", state.content?.today)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** PLAN-064: with a plan, Today shows today's adapted session; a cardiac check-in shows only the safety message. */
    @Test
    fun withAPlanTodayShowsTheAdaptedSessionAndTheCheckInHalts() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.viewModel().uiState.test {
            assertFalse(awaitLoaded().hasPlan, "no plan, no plan card")
            cancelAndIgnoreRemainingEvents()
        }
        fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            var state = awaitLoaded()
            while (state.planToday == null) state = awaitItem()
            assertTrue(state.hasPlan)
            assertEquals("2026-11-18", state.planToday?.date)
            assertFalse(assertNotNull(state.planToday).halted)

            vm.setCheckInOpen(true)
            vm.checkIn(CheckInSymptom.CARDIAC)
            while (state.checkIn.outcome == null || state.planToday?.halted != true) state = awaitItem()
            assertTrue(assertNotNull(state.checkIn.outcome).halted)
            val today = assertNotNull(state.planToday)
            assertTrue(today.sessions.isEmpty() && today.planned.isEmpty(), "no plan once halted")
            assertTrue(today.reasons.any { it.contains("clinician") })
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * #910: a plan created while Today is open shows today's session instead of the loading text, and a new day moves
     * the session on without a sync or a restart.
     */
    @Test
    fun aPlanCreatedWhileTodayIsOpenShowsTodaysSessionAndANewDayMovesItOn() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val scheduler = testScheduler
        fx.viewModel().uiState.test {
            assertFalse(awaitLoaded().hasPlan, "no plan, no plan card")
            fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
            var state = awaitItem()
            while (state.planToday == null) state = awaitItem()
            assertTrue(state.hasPlan)
            assertEquals("2026-11-01", state.planToday?.date)

            fx.clock.instant = java.time.Instant.parse("2026-11-02T00:00:05Z")
            scheduler.advanceTimeBy(16 * 60_000L)
            while (state.planToday?.date != "2026-11-02") state = awaitItem()
            assertTrue(state.hasPlan)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
