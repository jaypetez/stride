package org.stride.feature.coach

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults

/** A check-in that cannot be read may hide a warning sign: the coach says when to call for help, once. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class UnreadableCheckInTest {
    @get:Rule
    val compose = createComposeRule()

    private fun assertCallsForHelpOnce() {
        compose.onNodeWithText("Please check in again").assertIsDisplayed()
        compose.onNodeWithText("If you have chest pain, dizziness, fainting or a racing heart now", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("emergency number", substring = true).assertCountEquals(1)
    }

    @Test
    fun theChatSaysWhenToCallForHelp() {
        val state = ChatUiState(loading = false, enabled = true, hold = ChatHold.UNREADABLE)
        compose.setContent { StrideTheme { ChatScreen(state, onEvent = {}, onBack = {}, onOpenSettings = {}, onOpenExplain = {}) } }
        assertCallsForHelpOnce()
    }

    @Test
    fun theExplanationsSayWhenToCallForHelp() {
        val state = CoachUiState(loading = false, enabled = true, safetyStop = UNREADABLE_STOP)
        compose.setContent { StrideTheme { CoachScreen(state, onEvent = {}, onBack = {}) } }
        assertCallsForHelpOnce()
    }
}
