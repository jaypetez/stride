package org.stride.feature.activities

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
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
import org.stride.core.data.sync.DetailsRetry
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.DataSource
import org.stride.core.model.RaceEntry
import org.stride.core.model.RaceVerdict
import org.stride.core.model.SportType
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.shared.today.RunNoteNotice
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
        val vm = main.closing(fx.listViewModel())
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
        val vm = main.closing(fx.detailViewModel(id))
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

    /** #1313: training stops first, then the page asks; "yes" keeps the stop and only "no" ends it. */
    @Test
    fun `a warning sign in the note is asked about with training stopped`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        val vm = main.closing(fx.detailViewModel(id))
        vm.uiState.test {
            awaitWhere { it.model != null }
            vm.saveFeel(7, "chest pain, nearly passed out")
            val asking = assertNotNull(awaitWhere { it.feel.asking != null }.feel.asking)
            assertTrue("chest pain" in asking.question)
            assertTrue(fx.adaptation.holdToday().stopped)
            vm.answerSign(had = true)
            assertNull(awaitWhere { it.feel.notice == RunNoteNotice.STOPPED }.feel.asking)
            assertTrue(fx.adaptation.holdToday().stopped)
            vm.closeFeel()
            assertTrue(fx.adaptation.confirmClearedByClinician())

            vm.saveFeel(7, "I fainted")
            awaitWhere { it.feel.asking != null }
            fx.checkInDisk.failures = 1
            vm.answerSign(had = false)
            assertNotNull(awaitWhere { it.feel.answerFailed }.feel.asking, "still open")
            assertTrue(fx.adaptation.holdToday().stopped)
            vm.answerSign(had = false)
            awaitWhere { it.feel == FeelState() }
            assertFalse(fx.adaptation.holdToday().stopped)

            vm.saveFeel(7, "I fainted, windy")
            awaitWhere { it.feel.asking != null }
            vm.closeFeel()
            awaitWhere { it.feel == FeelState() }
            vm.answerSign(had = false)
            assertTrue(fx.adaptation.holdToday().stopped, "closed without an answer")
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1313: two quick saves are kept in their order, and the second one leaves the question about the first open. */
    @Test
    fun `a second save waits for the first and leaves its question`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        val vm = main.closing(fx.detailViewModel(id))
        vm.uiState.test {
            awaitWhere { it.model != null }
            for (second in listOf("I fainted", "Windy")) {
                val disk = CompletableDeferred<Unit>()
                fx.checkInDisk.gate = disk
                vm.saveFeel(7, "I fainted")
                vm.saveFeel(8, second)
                fx.checkInDisk.gate = null
                disk.complete(Unit)
                val shown = awaitWhere { it.model?.feel?.effort == 8 && it.feel.asking != null }
                assertEquals(second, shown.model?.feel?.note)
                vm.answerSign(had = false)
                awaitWhere { it.feel == FeelState() }
                assertFalse(fx.adaptation.holdToday().stopped, second)
                vm.saveFeel(null, null)
                awaitWhere { it.model != null && it.model.feel == null }
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1313: "Training is stopped" is said only when it is, whatever happened while the question was open. */
    @Test
    fun `a yes stops training again when the stop was cleared meanwhile`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        val vm = main.closing(fx.detailViewModel(id))
        vm.uiState.test {
            awaitWhere { it.model != null }
            vm.saveFeel(7, "I fainted")
            awaitWhere { it.feel.asking != null }
            assertTrue(fx.adaptation.confirmClearedByClinician())
            vm.answerSign(had = true)
            awaitWhere { it.feel.notice == RunNoteNotice.STOPPED }
            assertTrue(fx.adaptation.holdToday().stopped)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1322: a stop that is in memory only ends when the app closes, and the page says so until one is saved. */
    @Test
    fun `a stop that could not be saved says that it ends when Stride is closed`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        val vm = main.closing(fx.detailViewModel(id))
        vm.uiState.test {
            awaitWhere { it.model != null }
            fx.checkInDisk.full = true
            repeat(2) {
                vm.saveFeel(7, "I fainted")
                awaitWhere { it.feel.notice == RunNoteNotice.STOPPED && it.feel.stopUnsaved && it.feel.unsaved != null }
                assertTrue(fx.adaptation.holdToday().stopped)
                vm.closeFeel()
                awaitWhere { it.feel.notice == null && !it.feel.stopUnsaved }
            }
            vm.saveFeel(7, "I fainted")
            awaitWhere { it.feel.notice == RunNoteNotice.STOPPED && it.feel.stopUnsaved && it.feel.unsaved != null }
            fx.checkInDisk.full = false
            vm.saveStop()
            val asking = awaitWhere { it.feel.asking != null }.feel
            assertFalse(asking.stopUnsaved || asking.savingStop, "saved now")
            assertNull(asking.unsaved, "the note too")

            // The stop was ended while the question was open, and the "yes" cannot be saved.
            assertTrue(fx.adaptation.confirmClearedByClinician())
            fx.checkInDisk.full = true
            vm.answerSign(had = true)
            val yes = awaitWhere { it.feel.notice == RunNoteNotice.STOPPED }.feel
            assertTrue(yes.stopUnsaved)
            assertNull(yes.unsaved, "the note was kept before")
            assertTrue(fx.adaptation.holdToday().stopped)

            // "Try again" saves the stop alone.
            fx.checkInDisk.full = false
            vm.saveStop()
            val saved = awaitWhere { !it.feel.stopUnsaved && !it.feel.savingStop }.feel
            assertEquals(RunNoteNotice.STOPPED, saved.notice, "what to do now stays on the page")
            assertFalse(fx.adaptation.stopUnsaved())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1322: a sync that deletes the run takes the note's place away, never the way to save its stop. */
    @Test
    fun `a stop is saved also when its run is gone`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        val vm = main.closing(fx.detailViewModel(id))
        vm.uiState.test {
            awaitWhere { it.model != null }
            fx.checkInDisk.full = true
            vm.saveFeel(7, "I fainted")
            awaitWhere { it.feel.stopUnsaved && it.feel.unsaved != null }
            fx.holder.db.activityDao().delete(id)
            fx.checkInDisk.full = false
            vm.saveStop()
            awaitWhere { !it.feel.stopUnsaved && !it.feel.savingStop }
            assertFalse(fx.adaptation.stopUnsaved())
            assertTrue(fx.adaptation.holdToday().stopped)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1313: a warning sign in an old run's note stops nothing, and the page says so only while nothing else does. */
    @Test
    fun `an old run's note does not say that training goes on while it is stopped`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val oldest = fx.activities.observeActivities().first().filter { it.activity.sport.isRun }.minBy { it.activity.startEpochSec }
        val vm = main.closing(fx.detailViewModel(oldest.activity.id))
        vm.uiState.test {
            awaitWhere { it.model != null }
            vm.saveFeel(7, "I fainted")
            awaitWhere { it.feel.notice == RunNoteNotice.OLDER }
            assertFalse(fx.adaptation.holdToday().stopped)
            vm.closeFeel()
            awaitWhere { it.feel == FeelState() }

            fx.adaptation.stopForRunNote("chest pain")
            vm.saveFeel(7, "I fainted, windy")
            awaitWhere { it.feel.notice == RunNoteNotice.STOPPED }
            assertTrue(fx.adaptation.holdToday().stopped)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1104: the log on a long run's own page keeps one entry, however often it is tapped. */
    @Test
    fun `fuel is logged once from the run's page`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val run = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity
        val long = run.copy(
            id = 4_242,
            startEpochSec = fx.clock.instant.epochSecond - 86_400,
            durationSec = 7200.0,
            movingTimeSec = 7200.0,
            distanceM = 20_000.0
        )
        fx.holder.db.activityDao().upsert(listOf(long.toEntity(fx.clock.zone())))
        val vm = main.closing(fx.detailViewModel(long.id))
        vm.uiState.test {
            assertEquals(long.id, awaitWhere { it.fuel?.draft != null }.fuel?.draft?.run?.activityId)
            vm.logFuel(StomachComfort.GOOD, 50.0)
            vm.logFuel(StomachComfort.MILD, 50.0)
            val logged = assertNotNull(awaitWhere { it.fuel?.logged?.comfort == StomachComfort.MILD }.fuel)
            assertNull(logged.draft)
            assertEquals(50.0, logged.logged?.takenG)
            assertEquals(1, fx.fuel.log.first().size)
            cancelAndIgnoreRemainingEvents()
        }

        // Back after a while: the card never goes away, so nothing typed in it is lost.
        testScheduler.advanceTimeBy(60_000)
        vm.uiState.test {
            vm.logFuel(StomachComfort.GOOD, 45.0)
            do {
                val fuel = assertNotNull(awaitItem().fuel, "the card was taken away")
            } while (fuel.logged?.takenG != 45.0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1074: a run whose file Garmin did not give says so, and asks again when told to. */
    @Test
    fun `missing detail is shown, asked for again and gone once it is here`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.prefs.setDemoMode(false)
        val run = fx.holder.db.activityDao().allChronological().last { it.sport == "RUN" }
        fx.holder.db.activityDao().upsert(listOf(run.copy(hasStreams = false)))
        val asked = CompletableDeferred<Unit>()
        var answer = CompletableDeferred(DetailsRetry.OFFLINE)
        val vm = main.closing(
            fx.detailViewModel(run.id, details = {
                asked.complete(Unit)
                answer.await()
            })
        )
        vm.uiState.test {
            assertNull(awaitWhere { it.model != null }.missing, "no failure is known: the next sync brings it")
            fx.prefs.syncMemory.noteFitFailure(run.id, 0)
            assertEquals(MissingDetails(), awaitWhere { it.missing != null }.missing)
            vm.retryDetails()
            asked.await()
            assertEquals(MissingDetails(failed = DetailsRetry.OFFLINE), awaitWhere { it.missing?.failed != null }.missing)

            answer = CompletableDeferred()
            vm.retryDetails()
            assertEquals(MissingDetails(loading = true), awaitWhere { it.missing?.loading == true }.missing)
            fx.holder.db.activityDao().markHasStreams(run.id)
            fx.prefs.syncMemory.clearFitFailure(run.id)
            answer.complete(DetailsRetry.LOADED)
            assertNull(awaitWhere { it.missing == null }.missing)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1074: a file Garmin never answered for is as missing as a broken one. */
    @Test
    fun `detail that got no answer offers a retry too`() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.prefs.setDemoMode(false)
        val run = fx.holder.db.activityDao().allChronological().last { it.sport == "RUN" }
        fx.holder.db.activityDao().upsert(listOf(run.copy(hasStreams = false)))
        fx.prefs.syncMemory.noteFitUnanswered(run.id, 0)
        main.closing(fx.detailViewModel(run.id)).uiState.test {
            assertEquals(MissingDetails(), awaitWhere { it.missing != null }.missing)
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
        main.closing(fx.detailViewModel(id, dispatcher = background)).uiState.test {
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
