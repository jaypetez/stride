package org.stride.feature.strength

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoTarget
import org.stride.core.data.strength.StrengthDemoRows
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.strength.StrengthState
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.science.strength.StrengthDropReason
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.testing.MainDispatcherRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StrengthOverviewViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun ReceiveTurbine<StrengthOverviewUiState>.awaitStrength(until: (StrengthState) -> Boolean): StrengthState {
        while (true) awaitItem().strength?.takeIf(until)?.let { return it }
    }

    @Test
    fun turningOnSchedulesTwoSessionsAndEveryPreferenceIsKept() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val viewModel = main.closing(StrengthOverviewViewModel(fx.strength()))
        viewModel.uiState.test {
            assertFalse(awaitStrength { true }.isOn)
            viewModel.turnOn()
            val on = awaitStrength { it.isOn }
            assertEquals(2, on.preferences.sessionsPerWeek)
            assertNotNull(on.outlook.next)

            viewModel.setEquipment(StrengthEquipment.GYM)
            viewModel.setMinutes(35)
            viewModel.setSessions(1)
            viewModel.setDayAllowed(1, allowed = false)
            viewModel.setDayAllowed(4, allowed = false)
            viewModel.setDayAllowed(4, allowed = true)
            val changed = awaitStrength { it.preferences.sessionsPerWeek == 1 && it.preferences.avoidDays == listOf(1) }
            assertEquals(StrengthEquipment.GYM, changed.preferences.equipment)
            assertEquals(35, changed.preferences.minutes)
            assertTrue(changed.outlook.week.days.none { it.day == 1 })

            viewModel.setSessions(0)
            assertTrue(awaitStrength { !it.isOn }.outlook.week.days.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aLoggedPainReportCanBeCorrectedOrDeletedLater() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val repository = fx.strength()
        repository.updatePreferences { it.copy(sessionsPerWeek = 2) }
        fx.clock.instant = fx.clock.instant.plusSeconds(86_400)
        val id = repository.log("mobility.hips", 60, completed = false, feel = StrengthFeel.HURT)
        val viewModel = main.closing(StrengthOverviewViewModel(repository))
        fun paused(state: StrengthState) = state.outlook.week.days.any { it.dropReason == StrengthDropReason.PAIN }
        viewModel.uiState.test {
            assertEquals(id, awaitStrength(::paused).log.single().id)
            viewModel.setFeel(id, StrengthFeel.EASY)
            assertEquals(StrengthFeel.EASY, awaitStrength { !paused(it) }.log.single().feel)
            viewModel.setFeel(id, StrengthFeel.HURT)
            awaitStrength(::paused)
            viewModel.deleteLog(id)
            assertTrue(awaitStrength { !paused(it) }.log.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun demoShowsAnEstablishedWeek() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        StrengthDemoRows().load(DemoTarget(fx.holder.db, fx.clock.today(), scenario = null))
        main.closing(StrengthOverviewViewModel(fx.strength())).uiState.test {
            val state = awaitStrength { true }
            assertTrue(state.isOn)
            assertNotNull(state.outlook.next)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
