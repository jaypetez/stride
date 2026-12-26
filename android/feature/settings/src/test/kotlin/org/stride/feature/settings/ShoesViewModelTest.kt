package org.stride.feature.settings

import androidx.lifecycle.viewModelScope
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.testing.MainDispatcherRule

/** The Shoes page's changes and their undo (RVP-082). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShoesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun ShoesViewModel.message() = uiState.first { it.message != null }.message

    @Test
    fun aRetiredAndADeletedPairCanBeBroughtBack() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = ShoesViewModel(fx.shoes, fx.prefs)
        vm.save(ShoeEntry(name = "Daily pair", isDefault = true))
        // The pair and the default are two tables, each with its own update.
        val pair = vm.uiState.first { it.inUse.any { shoe -> shoe.mileage.primary } }.inUse.single().mileage

        vm.retire(pair.id)
        val retired = assertIs<ShoesMessage.Retired>(vm.message())
        assertEquals("Daily pair", vm.uiState.first { it.retired.isNotEmpty() }.retired.single().mileage.name)
        vm.messageShown(retired)
        vm.undo(retired.undo)
        vm.uiState.first { it.inUse.any { shoe -> shoe.mileage.primary } }

        vm.delete(pair.id)
        val deleted = assertIs<ShoesMessage.Deleted>(vm.message())
        vm.uiState.first { !it.isLoading && it.shoes.isEmpty() }
        vm.messageShown(deleted)
        vm.undo(deleted.undo)
        assertEquals(pair, vm.uiState.first { it.inUse.any { shoe -> shoe.mileage.primary } }.inUse.single().mileage)

        vm.save(ShoeEntry(name = " "))
        assertEquals(ShoesMessage.Failed, vm.message())
        // Nothing of it may still run on Room's threads when the next test swaps Main.
        vm.viewModelScope.coroutineContext.job.cancelAndJoin()
    }
}
