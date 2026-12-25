package org.stride.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.chart.ChartShowcase
import org.stride.core.designsystem.component.ComponentShowcase
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot

/** The whole gallery at Android's largest font, light and dark (RVP-011), on a window tall enough to show all of each page. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xhdpi")
class DesignSystemLargestFontTest {
    @After
    fun normalFont() = RuntimeEnvironment.setFontScale(1f)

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

    @Test fun lineCharts() = snap("pmc") { ChartShowcase.Pmc() }

    @Test fun ratioChart() = snap("acwr") { ChartShowcase.Acwr() }

    @Test fun paceChart() = snap("pace") { ChartShowcase.Pace() }

    @Test fun barCharts() = snap("zones") { ChartShowcase.Zones() }

    @Test fun scrubbedCharts() = snap("scrub") { ChartShowcase.Scrub() }

    private fun snap(name: String, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            val path = "src/test/screenshots/designsystem_${name}_${if (dark) "dark" else "light"}_font200.png"
            captureScreenshot(path, variant = ScreenshotVariant.FONT_200) { StrideTheme(darkTheme = dark) { content() } }
        }
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun datePicker() = window("date_picker") { ComponentShowcase.DatePickerDialog() }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun timePicker() = window("time_picker") { ComponentShowcase.TimePickerDialog(typed = false) }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun timeInput() = window("time_input") { ComponentShowcase.TimePickerDialog(typed = true) }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun sheet() = window("sheet") { ComponentShowcase.Sheet() }

    /** A dialog or sheet, which is a window of its own, at the normal and the largest font. */
    @OptIn(ExperimentalTestApi::class)
    private fun window(name: String, content: @Composable () -> Unit) {
        for (variant in listOf(ScreenshotVariant.DEFAULT, ScreenshotVariant.FONT_200)) {
            for (dark in listOf(false, true)) {
                runComposeUiTest {
                    mainClock.autoAdvance = false
                    // The font size has to be the device's: the window does not take the page's.
                    RuntimeEnvironment.setFontScale(variant.fontScale)
                    setContent { StrideTheme(darkTheme = dark) { content() } }
                    repeat(WINDOW_FRAMES) {
                        mainClock.advanceTimeByFrame()
                        waitForIdle()
                    }
                    mainClock.advanceTimeBy(1_000)
                    // The page's own root, and the window over it.
                    val roots = onAllNodes(isRoot()).assertCountEquals(2)
                    val theme = if (dark) "dark" else "light"
                    roots.onLast().captureRoboImage("src/test/screenshots/designsystem_${name}_$theme${variant.suffix}.png")
                }
            }
        }
    }

    private companion object {
        const val WINDOW_FRAMES = 8
    }
}
