package org.stride.feature.activities

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.RaceVerdict
import org.stride.core.science.model.RaceDistance
import org.stride.core.testing.MainDispatcherRule

/** Races & records (RACE-016) over the real demo pipeline: the scorer proposes, the user's verdict wins. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RacesViewModelTest {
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
    fun showsTheDemoRacesAndRecordsAndTheUsersVerdictWins() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = main.closing(RacesViewModel(fx.races, fx.prefs, fx.clock))
        vm.uiState.test {
            val state = awaitWhere { !it.isLoading }
            assertTrue(state.demo)
            assertEquals(setOf("Riverside Half Marathon", "Harbour 10K race"), state.races.filter { it.isRace }.map { it.name }.toSet())
            assertTrue(state.records.records.isNotEmpty(), "demo runs carry GPS streams, so they set PRs")

            val race = state.races.first { it.isRace }
            vm.reject(race.activityId)
            val rejected = awaitWhere { s -> s.races.any { it.activityId == race.activityId && it.override == RaceVerdict.REJECTED } }
            assertFalse(rejected.races.single { it.activityId == race.activityId }.isRace)

            vm.undo(race.activityId)
            val undone = awaitWhere { s -> s.races.single { it.activityId == race.activityId }.override == null }
            assertTrue(undone.races.single { it.activityId == race.activityId }.isRace)

            val candidate = undone.races.firstOrNull { !it.isRace }
            if (candidate != null) {
                vm.confirm(candidate.activityId)
                awaitWhere { s -> s.races.single { it.activityId == candidate.activityId }.isRace }
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** While training is stopped both pages say what was run and nothing else: no target, no estimate, nothing less. */
    @Test
    fun aStopChangesNothingOnTheListOrTheRecords() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.plans.create(PlanRequest(RaceDistance.TEN_K, fx.clock.today().plusWeeks(10), null))
        val runs = main.closing(fx.listViewModel())
        val records = main.closing(RacesViewModel(fx.races, fx.prefs, fx.clock))
        suspend fun runs() = runs.uiState.first { !it.isLoading && it.raceIds.isNotEmpty() && it.thumbnails.isNotEmpty() }
        suspend fun records() = records.uiState.first { !it.isLoading }
        val before = runs() to records()
        assertEquals(true, fx.adaptation.checkIn(CheckInSymptom.CARDIAC)?.halted, "training is stopped")
        assertEquals(before, runs() to records())
    }

    @Test
    fun runsListBadgesTheRaces() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val raceIds = fx.races.observeRaces().first().filter { it.isRace }.map { it.activityId }.toSet()
        main.closing(fx.listViewModel()).uiState.test {
            assertEquals(raceIds, awaitWhere { !it.isLoading && it.raceIds.isNotEmpty() }.raceIds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: a read error is the error state, and "Try again" reloads. */
    @Test
    fun errorShowsErrorStateAndRetryRecovers() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val (flaky, _) = fx.flakyPrefs()
        val vm = main.closing(RacesViewModel(fx.races, flaky, fx.clock))
        vm.uiState.test {
            assertTrue(awaitWhere { it.loadFailed }.races.isEmpty())
            vm.retry()
            assertTrue(awaitWhere { !it.loadFailed && !it.isLoading }.races.isNotEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
