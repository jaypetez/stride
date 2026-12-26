package org.stride.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.NoOpNavigator
import org.stride.core.testing.MainDispatcherRule
import org.stride.core.testing.ScreenshotDefaults

/** RVP-082: Undo is still offered, and still works, after the phone is turned. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class ShoesUndoTest {
    @get:Rule(order = 0)
    val main = MainDispatcherRule()

    @get:Rule(order = 1)
    val tmp = TemporaryFolder()

    @get:Rule(order = 2)
    val compose = createComposeRule()

    private fun waitForText(text: String) = compose.waitUntil(TIMEOUT_MS) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun undoAfterDeleteSurvivesTurningThePhone() {
        val fx = DemoDataFixture(TestScope(UnconfinedTestDispatcher()), tmp.root)
        val pair = runBlocking {
            fx.shoes.save(ShoeEntry(name = "Daily pair", isDefault = true))
            fx.shoes.shoes.first().single().mileage
        }
        val vm = ShoesViewModel(fx.shoes, fx.prefs)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalNavigator provides NoOpNavigator) { StrideTheme { ShoesFlow(viewModel = vm) } }
        }
        waitForText("Daily pair")
        vm.delete(pair.id)
        waitForText("Daily pair deleted")

        restoration.emulateSavedInstanceStateRestore()

        waitForText("Daily pair deleted")
        compose.onAllNodesWithTag(ShoesTags.ROW).assertCountEquals(0)
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithTag(ShoesTags.ROW).fetchSemanticsNodes().size == 1 }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Daily pair deleted").fetchSemanticsNodes().isEmpty() }

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onAllNodesWithText("Daily pair deleted").assertCountEquals(0)
        runBlocking { vm.viewModelScope.coroutineContext.job.cancelAndJoin() }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
