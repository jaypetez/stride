package org.stride.feature.today

import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.science.wellness.ReadinessSignalId
import org.stride.core.testing.MainDispatcherRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReadinessViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun showsEverySignalAndSavesTheSelfReport() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = main.closing(ReadinessViewModel(fx.readiness))
        vm.uiState.test {
            var state = awaitItem()
            while (state.model == null) state = awaitItem()
            assertEquals(ReadinessSignalId.entries.toSet(), state.model?.signals?.map { it.id }?.toSet())
            assertNull(state.model?.selfReport)
            vm.saveSelfReport(energy = 4, soreness = 2, stress = 1)
            while (state.model?.selfReport == null) state = awaitItem()
            assertEquals(4, assertNotNull(state.model?.selfReport).energy)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** An answer the engine refuses is reported, not swallowed and not a crash. */
    @Test
    fun aRefusedSelfReportSaysSo() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = main.closing(ReadinessViewModel(fx.readiness))
        vm.uiState.test {
            var state = awaitItem()
            while (state.model == null) state = awaitItem()
            vm.saveSelfReport(energy = 9, soreness = 2, stress = 1)
            while (!state.selfReportFailed) state = awaitItem()
            assertNull(state.model?.selfReport)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
