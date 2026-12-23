package org.stride.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.captureScreenshot

/** The page Health Connect opens to explain Stride's use of health data (INTEG-015). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class PermissionsRationaleScreenshotTest {
    @Test
    fun rationale() = captureScreenshot("src/test/screenshots/health_rationale.png") {
        StrideTheme(darkTheme = false) { PermissionsRationaleScreen(onBack = {}) }
    }
}
