package org.stride.feature.plan

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.LocalDate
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
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.VisualZone
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatStatus
import org.stride.core.testing.MainDispatcherRule

/** The paces page: the engine's ladder at the plan's fitness, slowed for heat, and time trials. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanPacesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun ReceiveTurbine<PlanPacesUiState>.awaitWhere(predicate: (PlanPacesUiState) -> Boolean): PlanPacesUiState {
        var item = awaitItem()
        while (!predicate(item)) item = awaitItem()
        return item
    }

    private fun DemoDataFixture.viewModel() =
        PlanPacesViewModel(plans, RaceInputsRepository(holder, clock, dispatcher), prefs, clock)

    @Test
    fun thePlansPacesAndTheSamePacesInTheHeat() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
        val vm = fx.viewModel()
        vm.uiState.test {
            val cool = awaitWhere { it.rows.isNotEmpty() }
            assertEquals(VisualZone.entries, cool.rows.map { it.zone })
            assertEquals(
                cool.vdot,
                org.stride.core.ui.Format.number(assertNotNull(trainingVdot(fx.plans.current()!!.plan, "2026-11-01")), 1)
            )
            assertTrue(cool.rows.all { it.inHeat == null && it.range.isNotBlank() })

            vm.setHeatOn(true)
            val hot = awaitWhere { it.conditions != null }
            assertEquals(HeatStatus.SLOWER, hot.heat?.status)
            assertTrue(hot.rows.all { it.inHeat != null && it.inHeat != it.range }, "every pace is slower: ${hot.rows}")
            vm.setTemp(12.0)
            assertEquals(12.0, awaitWhere { it.conditions?.tempC == 12.0 }.conditions?.dewPointC, "never above the temperature")
            vm.setHeatOn(false)
            assertTrue(awaitWhere { it.conditions == null }.rows.all { it.inHeat == null })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun tooHotGivesNoPace() {
        val state = pacesFor(AdaptSamples.plan, AdaptSamples.TODAY, ExpectedConditions(40.0, 28.0))
        assertEquals(HeatStatus.TOO_HOT, state.heat?.status)
        assertTrue(state.rows.all { it.inHeat == null })
    }

    @Test
    fun aTimeTrialIsCheckedSavedRemovedAndRestored() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { !it.isLoading }
            vm.openTrial(true)
            vm.saveTrial()
            assertEquals(R.string.plan_trial_error_time, awaitWhere { it.trial?.error != null }.trial?.error?.res)
            vm.editTrial { it.copy(time = "0:30") }
            vm.saveTrial()
            assertEquals(R.string.plan_error_invalid, awaitWhere { it.trial?.error != null }.trial?.error?.res, "the engine's own reason")
            vm.editTrial { it.copy(time = "21:50") }
            vm.saveTrial()
            assertEquals(PlanPacesEffect.TrialSaved, vm.effects.first())
            val saved = awaitWhere { it.trials.isNotEmpty() && it.trial == null }.trials.single()
            assertEquals(5_000.0 to 1_310.0, saved.distanceM to saved.timeSec)

            vm.removeTrial(saved)
            assertEquals(saved, assertIs<PlanPacesEffect.TrialRemoved>(vm.effects.first()).trial)
            awaitWhere { it.trials.isEmpty() }
            vm.restoreTrial(saved)
            assertEquals(listOf(saved), awaitWhere { it.trials.isNotEmpty() }.trials)
            assertNull(vm.uiState.value.trial)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
