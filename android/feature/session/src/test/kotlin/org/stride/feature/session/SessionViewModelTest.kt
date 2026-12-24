package org.stride.feature.session

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionSource
import org.stride.core.testing.MainDispatcherRule

/** RVP-022: the session page repeats Today's answer, marks the plan and never outlives a safety stop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SessionViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun DemoDataFixture.viewModel(date: String, index: Int = 0) = SessionViewModel(date, index, today, planProgress)

    private suspend fun DemoDataFixture.qualityDay() = openPlanDay { day -> day.any { it.type in QUALITY_TYPES } }

    private suspend fun ReceiveTurbine<SessionUiState>.awaitModel(ok: (SessionScreenModel) -> Boolean = { true }): SessionScreenModel {
        while (true) {
            val screen = awaitItem().screen
            if (screen is SessionScreenState.Session && ok(screen.model)) return screen.model
        }
    }

    @Test
    fun marksTheSessionDoneThenClearsIt() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel(fx.qualityDay())
        vm.uiState.test {
            val model = awaitModel()
            assertTrue(model.isToday && model.blocks.isNotEmpty())
            assertNull(model.status)
            val key = assertNotNull(model.key)
            vm.effects.test {
                vm.mark(key, PlanProgressAction.DONE)
                assertEquals(SessionEffect.DONE, awaitItem())
                vm.mark("2020-01-01.0", PlanProgressAction.DONE)
                assertEquals(SessionEffect.FAILED, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertTrue(awaitModel { it.status == PlanSessionStatus.COMPLETED }.session.done)
            vm.mark(key, PlanProgressAction.UNLINK)
            awaitModel { it.status == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** An eased day shows the eased session here too, not the plan's stored one. */
    @Test
    fun readinessChangesShowHereAsOnToday() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val date = fx.qualityDay()
        fx.elevateRestingHr()
        fx.viewModel(date).uiState.test {
            var state = awaitItem()
            while (state.screen == null || state.screen is SessionScreenState.Waiting) state = awaitItem()
            when (val screen = state.screen) {
                is SessionScreenState.Session -> {
                    assertNotNull(screen.model.change)
                    assertTrue(!screen.model.session.isHard)
                }

                else -> assertIs<SessionScreenState.None>(screen)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aSafetyStopHidesTheSession() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel(fx.qualityDay())
        vm.uiState.test {
            awaitModel()
            fx.adaptation.checkIn(CheckInSymptom.CARDIAC)
            var state = awaitItem()
            while (state.screen !is SessionScreenState.Halted) state = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun withoutAPlanTheSuggestionHasNothingToMark() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.viewModel("2026-11-01").uiState.test {
            val model = awaitModel()
            assertEquals(SessionSource.SUGGESTION, model.source)
            assertNull(model.key)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
