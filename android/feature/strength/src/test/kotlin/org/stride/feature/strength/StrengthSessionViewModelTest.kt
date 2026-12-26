package org.stride.feature.strength

import androidx.lifecycle.SavedStateHandle
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.science.strength.StrengthDropReason
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.strength.StrengthStepKind
import org.stride.core.testing.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StrengthSessionViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var fx: DemoDataFixture

    private fun TestScope.viewModel(id: String = SESSION, saved: SavedStateHandle = SavedStateHandle()): StrengthSessionViewModel {
        if (!::fx.isInitialized) fx = DemoDataFixture(this, tmp.root)
        return main.closing(StrengthSessionViewModel(id, fx.strength(), fx.clock, saved)).also { it.timeSource = testScheduler.timeSource }
    }

    private fun TestScope.passSeconds(seconds: Int) {
        advanceTimeBy(seconds * 1_000L)
        runCurrent()
    }

    private val StrengthSessionViewModel.now get() = uiState.value

    /** Skips to the first set counted in reps. */
    private fun StrengthSessionViewModel.skipToReps() {
        while (now.step?.reps == null) skip()
    }

    /** Room writes on its own threads, outside virtual time. */
    private suspend fun StrengthSessionViewModel.awaitStage(stage: SessionStage) = uiState.first { it.stage == stage }

    private suspend fun StrengthSessionViewModel.awaitClosed() = awaitStage(SessionStage.CLOSED)

    private suspend fun logs() = fx.holder.db.strengthDao().allLogs()

    @Test
    fun aTimedSetGetsReadyCountsDownAndMovesOn() = runTest {
        val vm = viewModel()
        assertEquals(SessionStage.PREVIEW, vm.now.stage)
        vm.start()
        val seconds = vm.now.step!!.seconds!!
        assertTrue(vm.now.preparing)
        assertEquals(StrengthSessionViewModel.GET_READY_SEC, vm.now.remainingSec)
        passSeconds(2)
        assertEquals(StrengthSessionViewModel.GET_READY_SEC - 2, vm.now.remainingSec)
        passSeconds(StrengthSessionViewModel.GET_READY_SEC - 2)
        assertFalse(vm.now.preparing)
        assertEquals(seconds, vm.now.remainingSec)
        passSeconds(seconds - 1)
        assertEquals(1, vm.now.remainingSec)
        assertEquals(0, vm.now.index)
        passSeconds(1)
        assertEquals(1, vm.now.index)
        assertEquals(setOf(0), vm.now.done)
        vm.stop()
    }

    @Test
    fun pauseHoldsTheTimer() = runTest {
        val vm = viewModel()
        vm.start()
        passSeconds(1)
        vm.pauseOrResume()
        val left = vm.now.remainingSec
        passSeconds(60)
        assertTrue(vm.now.paused)
        assertEquals(left, vm.now.remainingSec)
        vm.pauseOrResume()
        passSeconds(1)
        assertEquals(left!! - 1, vm.now.remainingSec)
        vm.stop()
    }

    @Test
    fun aSetInRepsWaitsForATapThenRestsByItself() = runTest {
        val vm = viewModel()
        vm.start()
        vm.skipToReps()
        val index = vm.now.index
        assertNull(vm.now.remainingSec)
        passSeconds(600)
        assertEquals(index, vm.now.index)
        vm.setDone()
        assertEquals(StrengthStepKind.REST, vm.now.step?.kind)
        assertEquals(setOf(index), vm.now.done, "skipped warm-ups do not count")
        passSeconds(vm.now.step!!.seconds!!)
        assertEquals(index + 2, vm.now.index)
        assertEquals(setOf(index), vm.now.done, "a rest is not a set")
        vm.previous()
        assertEquals(index, vm.now.index)
        assertTrue(vm.now.done.isEmpty(), "going back opens the set again")
    }

    @Test
    fun aFinishedSessionIsLoggedOnceWithHowItFelt() = runTest {
        val vm = viewModel("mobility.hips")
        vm.start()
        fx.clock.instant = fx.clock.instant.plusSeconds(300)
        passSeconds(1_000)
        assertEquals(SessionStage.FEEL, vm.now.stage)
        assertTrue(vm.now.finished)
        assertEquals(vm.now.totalSets, vm.now.done.size)
        vm.keepGoing()
        assertEquals(SessionStage.FEEL, vm.now.stage, "nothing is left to go on with")
        vm.setFeel(StrengthFeel.RIGHT)
        vm.save()
        vm.save()
        vm.awaitClosed()
        val log = logs().single()
        assertEquals("mobility.hips", log.sessionId)
        assertEquals(300, log.durationSec)
        assertEquals("right", log.feel)
        assertTrue(log.completed)
    }

    @Test
    fun hurtingStopsEarlyAndDoesNotCountAsDone() = runTest {
        val vm = viewModel()
        vm.start()
        vm.stop(hurts = true)
        assertEquals(StrengthFeel.HURT, vm.now.feel)
        assertTrue(logs().isEmpty(), "nothing is saved until it is confirmed")
        vm.keepGoing()
        assertEquals(SessionStage.ACTIVE, vm.now.stage)
        assertTrue(vm.now.paused)
        assertNull(vm.now.feel)
        vm.stop(hurts = true)
        vm.save()
        vm.awaitStage(SessionStage.REPORTED)
        val log = logs().single()
        assertEquals("hurt", log.feel)
        assertFalse(log.completed)
    }

    @Test
    fun aMistakenPainReportCanBeUndoneAtOnce() = runTest {
        val vm = viewModel()
        val repository = fx.strength()
        repository.updatePreferences { it.copy(sessionsPerWeek = 2) }
        // Monday 2 November: a scheduled day.
        fx.clock.instant = fx.clock.instant.plusSeconds(86_400)
        vm.start()
        vm.stop(hurts = true)
        vm.save()
        vm.awaitStage(SessionStage.REPORTED)
        assertEquals(StrengthDropReason.PAIN, repository.observeToday().first()?.day?.dropReason)

        vm.undoReport()
        vm.awaitStage(SessionStage.FEEL)
        assertNull(vm.now.feel)
        assertTrue(logs().isEmpty())
        assertEquals(StrengthStatus.PLANNED, repository.observeToday().first()?.day?.status, "the pause is gone")

        vm.setFeel(StrengthFeel.HARD)
        vm.save()
        vm.awaitClosed()
        assertEquals("hard", logs().single().feel)
    }

    @Test
    fun leavingWithoutSavingLogsNothing() = runTest {
        val vm = viewModel()
        vm.start()
        vm.stop()
        vm.discard()
        assertEquals(SessionStage.CLOSED, vm.now.stage)
        assertTrue(logs().isEmpty())
    }

    @Test
    fun thePlaceIsKeptWhenTheSystemClosesTheApp() = runTest {
        val saved = SavedStateHandle()
        val vm = viewModel(saved = saved)
        vm.start()
        vm.skipToReps()
        vm.setDone()
        val before = vm.now
        vm.stop()

        val restored = viewModel(saved = saved).now
        assertEquals(SessionStage.ACTIVE, restored.stage)
        assertEquals(before.index, restored.index)
        assertEquals(before.done, restored.done)
        assertTrue(restored.paused)
    }

    @Test
    fun anUnknownSessionHasNothingToStart() = runTest {
        val vm = viewModel("strength.nope")
        assertNull(vm.now.session)
        vm.start()
        assertEquals(SessionStage.PREVIEW, vm.now.stage)
    }

    private companion object {
        const val SESSION = "strength.build.none.20.a"
    }
}
