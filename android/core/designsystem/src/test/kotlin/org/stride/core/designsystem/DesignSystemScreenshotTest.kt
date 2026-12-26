package org.stride.core.designsystem

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.chart.ChartShowcase
import org.stride.core.designsystem.component.ComponentShowcase
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot

/** Every design-system component in light and dark (ANDF-002 / ANDF-008). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class DesignSystemScreenshotTest {
    @Test fun buttons() = snap("buttons") { ComponentShowcase.Buttons() }

    @Test fun cards() = snap("cards") { ComponentShowcase.Cards() }

    @Test fun states() = snap("states") { ComponentShowcase.States() }

    @Test fun chrome() = snap("chrome") { ComponentShowcase.Chrome() }

    @Test fun iconography() = snap("iconography") { ComponentShowcase.Iconography() }

    @Test fun hero() = snap("hero") { ComponentShowcase.Hero() }

    @Test fun quietHeroes() = snap("quiet_heroes") { ComponentShowcase.QuietHeroes() }

    @Test fun body() = snap("body") { ComponentShowcase.Body() }

    @Test fun controls() = snap("controls") { ComponentShowcase.Controls() }

    @Test fun groups() = snap("groups") { ComponentShowcase.Groups() }

    @Test fun brand() = snap("brand") { ComponentShowcase.Brand() }

    @Test fun loading() = snap("loading") { ComponentShowcase.Loading() }

    /** A mirrored layout, dark only: these are about layout, not colour. */
    @Test
    fun rightToLeft() {
        val screens = listOf<Pair<String, @Composable () -> Unit>>(
            "hero" to { ComponentShowcase.Hero() },
            "body" to { ComponentShowcase.Body() },
            "controls" to { ComponentShowcase.Controls() },
            "groups" to { ComponentShowcase.Groups() },
            "scrub" to { ChartShowcase.Scrub() }
        )
        for ((name, content) in screens) {
            captureScreenshot("src/test/screenshots/designsystem_${name}_dark_rtl.png", variant = ScreenshotVariant.RTL) {
                StrideTheme(darkTheme = true) { content() }
            }
        }
    }

    private fun snap(name: String, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot("src/test/screenshots/designsystem_${name}_$theme.png") {
                StrideTheme(darkTheme = dark) { content() }
            }
        }
    }
}
