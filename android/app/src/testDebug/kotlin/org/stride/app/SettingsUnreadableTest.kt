package org.stride.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults

/** The page shown while the settings cannot be read: what happened, "Try again", and what to do when that fails too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [ScreenshotDefaults.SDK], application = Application::class)
class SettingsUnreadableTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun saysWhatHappenedAndTriesAgain() {
        var again by mutableStateOf(false)
        compose.setContent { StrideTheme { SettingsUnreadable(again, onRetry = { again = true }) } }

        compose.onNodeWithText("Stride couldn't read its settings", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        compose.onNodeWithText("Restart your phone", substring = true).performScrollTo().assertIsDisplayed()
    }
}
