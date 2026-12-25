package org.stride.feature.debug

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class DemoAndDebugScreenshotTest {
    private fun snap(name: String, state: DemoSwitchState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        captureScreenshot("src/test/screenshots/$name.png", variant = variant, accessibilityChecks = true) {
            StrideTheme(darkTheme = true) { DemoAndDebugScreen(state, onEnter = {}, onExit = {}, onBack = {}) }
        }

    @Test
    fun off() = snap("demo_and_debug_off", DemoSwitchState())

    @Test
    fun on() = snap("demo_and_debug_on", DemoSwitchState(active = DemoScenario.LOADED))

    @Test
    fun loadingLargeText() =
        snap("demo_and_debug_loading_font200", DemoSwitchState(loading = DemoScenario.RACE_WEEK), ScreenshotVariant.FONT_200)
}
