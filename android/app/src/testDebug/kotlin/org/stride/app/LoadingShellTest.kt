package org.stride.app

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults

/** Settings that never load: "Loading" follows the splash screen, never a blank page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [ScreenshotDefaults.SDK], application = Application::class)
class LoadingShellTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun saysLoadingOnceTheSplashHasGivenUp() {
        compose.mainClock.autoAdvance = false
        compose.setContent { StrideTheme { LoadingShell() } }

        compose.mainClock.advanceTimeBy(SPLASH_LIMIT_MS / 2)
        compose.onNodeWithContentDescription("Loading").assertDoesNotExist()

        compose.mainClock.advanceTimeBy(SPLASH_LIMIT_MS)
        compose.onNodeWithContentDescription("Loading").assertExists()
    }
}
