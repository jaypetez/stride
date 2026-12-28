package org.stride.feature.session

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.plan.PlanEditRequest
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

    private fun DemoDataFixture.viewModel(date: String, index: Int = 0) =
        main.closing(SessionViewModel(date, index, today, planProgress, planEditing))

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
            assertTrue(model.isToday && model.detail.steps.isNotEmpty())
            assertNull(model.status)
            val key = assertNotNull(model.key)
            vm.effects.test {
                vm.mark(key, PlanProgressAction.DONE)
                assertEquals(SessionEffect.Done, awaitItem())
                vm.mark("2020-01-01.0", PlanProgressAction.DONE)
                assertEquals(SessionEffect.Failed, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertTrue(awaitModel { it.status == PlanSessionStatus.COMPLETED }.session.done)
            vm.mark(key, PlanProgressAction.UNLINK)
            awaitModel { it.status == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Nothing changes before Apply; then the page follows the session to its new day, and Undo brings both back. */
    @Test
    fun movingPreviewsAppliesFollowsAndUndoes() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val date = fx.qualityDay()
        val vm = fx.viewModel(date)
        vm.uiState.test {
            val title = awaitModel().session.title
            var moved: String? = null
            for (day in awaitDays(vm)) {
                vm.openEdit(SessionEditKind.MOVE)
                vm.previewMove(day)
                var state = awaitItem()
                while (state.edit?.preview == null) state = awaitItem()
                val before = fx.plans.current()
                if (state.edit?.preview?.canApply == true) {
                    vm.applyEdit()
                    moved = day.date
                    break
                }
                assertEquals(before, fx.plans.current(), "a preview changes nothing")
                vm.closeEdit()
            }
            assertNotNull(moved, "the plan refuses every other day")
            awaitModel { it.date == moved && it.session.title == title }
            vm.undoEdit(assertIs<SessionEffect.Edited>(vm.effects.first()))
            awaitModel { it.date == date && it.session.title == title }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1336: an undo gives the revision number back, so the next change has the same one. The first Undo is not for it. */
    @Test
    fun theUndoOfAChangeAlreadyUndoneLeavesTheNextOneAlone() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel(fx.qualityDay())
        vm.uiState.test {
            val minutes = awaitModel().shorterMinutes
            val before = fx.plans.current()?.plan
            val first = shorten(vm, minutes.first())
            vm.undoEdit(first)
            assertEquals(SessionEffect.Undone, vm.effects.first())
            val second = shorten(vm, minutes.last())
            assertEquals(first.plan.revision, second.plan.revision)

            vm.undoEdit(first)
            assertEquals(SessionEffect.UndoRefused, vm.effects.first())
            assertEquals(second.plan, fx.plans.current()?.plan)

            vm.undoEdit(second)
            assertEquals(SessionEffect.Undone, vm.effects.first())
            assertEquals(before, fx.plans.current()?.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun ReceiveTurbine<SessionUiState>.shorten(vm: SessionViewModel, minutes: Int): SessionEffect.Edited {
        vm.openEdit(SessionEditKind.SHORTEN)
        vm.previewShorter(minutes)
        var state = awaitItem()
        while (state.edit?.preview == null) state = awaitItem()
        assertTrue(assertNotNull(state.edit?.preview).canApply)
        vm.applyEdit()
        while (state.edit != null) state = awaitItem()
        return assertIs<SessionEffect.Edited>(vm.effects.first())
    }

    /** The plan changed since the preview: nothing is saved, and the same change is shown on the plan as it is now. */
    @Test
    fun aPlanChangedMeanwhileShowsAFreshPreview() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val date = fx.qualityDay()
        val vm = fx.viewModel(date)
        vm.uiState.test {
            val minutes = awaitModel().shorterMinutes
            vm.openEdit(SessionEditKind.SHORTEN)
            vm.previewShorter(minutes.last())
            var state = awaitItem()
            while (state.edit?.preview == null) state = awaitItem()
            val other = assertNotNull(fx.planEditing.preview(PlanEditRequest.Shorten(date, minutes.first().toDouble())))
            assertIs<PlanSaveResult.Saved>(fx.planEditing.apply(other))
            val changed = fx.plans.current()
            vm.effects.test {
                vm.applyEdit()
                assertEquals(SessionEffect.PlanChanged, awaitItem())
            }
            while (state.edit?.planChanged != true || state.edit?.preview == null) state = awaitItem()
            assertEquals(changed, fx.plans.current(), "never saved without asking again")
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun awaitDays(vm: SessionViewModel) =
        assertIs<SessionScreenState.Session>(vm.uiState.value.screen).model.moveDays.also { assertTrue(it.isNotEmpty()) }

    @Test
    fun shorteningTakesTimeOff() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel(fx.qualityDay())
        vm.uiState.test {
            val model = awaitModel()
            val before = assertNotNull(model.session.session.targetDurationSec)
            vm.openEdit(SessionEditKind.SHORTEN)
            vm.previewShorter(model.shorterMinutes.last())
            var state = awaitItem()
            while (state.edit?.preview == null) state = awaitItem()
            assertTrue(assertNotNull(state.edit?.preview).canApply)
            vm.applyEdit()
            awaitModel { (it.session.session.targetDurationSec ?: before) < before }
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

    /** A cold eases the day: the open sheet closes, and does not come back when the answer is taken back. */
    @Test
    fun aHeldDayClosesTheOpenSheet() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel(fx.qualityDay())
        vm.uiState.test {
            awaitModel { m -> SessionEditKind.entries.all(m::allows) }
            for (kind in SessionEditKind.entries) {
                vm.openEdit(kind)
                var state = awaitItem()
                while (state.edit?.kind != kind) state = awaitItem()
                fx.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
                while (state.edit != null) state = awaitItem()
                val held = assertIs<SessionScreenState.Session>(state.screen).model
                assertTrue(!held.allows(kind), "$kind")
                assertTrue(fx.adaptation.takeBackCheckIn())
                while ((state.screen as? SessionScreenState.Session)?.model?.allows(kind) != true) state = awaitItem()
                assertNull(state.edit, "$kind")
            }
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
