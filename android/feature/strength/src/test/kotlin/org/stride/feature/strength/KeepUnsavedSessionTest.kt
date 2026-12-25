package org.stride.feature.strength

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation3.runtime.NavKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.StrideNavigator
import org.stride.core.testing.ScreenshotDefaults

/** What was done stays until it is saved or discarded: neither back nor the tab closes the page. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class KeepUnsavedSessionTest {
    @get:Rule
    val compose = createComposeRule()

    private class Navigator : StrideNavigator {
        var guard: (() -> Unit)? = null

        override fun navigate(key: NavKey) = Unit

        override fun goBack(): Boolean = false

        override fun resetTo(key: NavKey) = Unit

        override fun guardReselect(onReselect: () -> Unit): () -> Unit {
            guard = onReselect
            return { guard = null }
        }
    }

    @Test
    fun nothingLeavesAnUnsavedSession() {
        val navigator = Navigator()
        var stage by mutableStateOf(SessionStage.ACTIVE)
        val calls = mutableListOf<String>()
        var dispatcher: OnBackPressedDispatcher? = null
        compose.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            BackHandler { calls += "left" }
            CompositionLocalProvider(LocalNavigator provides navigator) {
                KeepUnsavedSession(stage, onStop = { calls += "stop" }, onKeepGoing = { calls += "keep going" })
            }
        }

        fun at(next: SessionStage, block: () -> Unit): List<String> {
            compose.runOnUiThread { stage = next }
            compose.waitForIdle()
            calls.clear()
            compose.runOnUiThread(block)
            return calls.toList()
        }

        fun back() = assertNotNull(dispatcher).onBackPressed()

        assertEquals(listOf("stop"), at(SessionStage.ACTIVE) { back() })
        assertEquals(listOf("stop"), at(SessionStage.ACTIVE) { assertNotNull(navigator.guard)() })
        // Also after the last set, when there is no set to go back to.
        assertEquals(listOf("keep going"), at(SessionStage.FEEL) { back() })
        assertEquals(emptyList(), at(SessionStage.FEEL) { assertNotNull(navigator.guard)() })

        for (saved in listOf(SessionStage.PREVIEW, SessionStage.REPORTED)) {
            assertEquals(listOf("left"), at(saved) { back() }, "$saved")
            assertNull(navigator.guard, "$saved")
        }
    }
}
