package org.stride.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.LeanTagTextStyle
import org.stride.core.designsystem.component.StatItem
import org.stride.core.designsystem.component.StatRow
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.TabularNumber
import org.stride.core.designsystem.component.WIDEST_DIGITS
import org.stride.core.designsystem.component.shrinkToFit
import org.stride.core.designsystem.theme.InterFontFamily
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot

/** RVP-011: how far numbers keep their columns in every weight and slant, and a long one fits the narrowest phone. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w320dp-h900dp-xxhdpi")
class NumeralsTest {
    @get:Rule val compose = createComposeRule()

    /** Every text style a number is drawn in; the body styles are prose and stay proportional. */
    @Composable
    private fun numberStyles(): Map<String, TextStyle> {
        val numerals = StrideTheme.numerals
        val type = MaterialTheme.typography
        return mapOf(
            "hero" to numerals.hero,
            "display" to numerals.display,
            "metric" to numerals.metric,
            "stat" to numerals.stat,
            "row" to numerals.row,
            "displayLarge" to type.displayLarge,
            "displayMedium" to type.displayMedium,
            "displaySmall" to type.displaySmall,
            "headlineLarge" to type.headlineLarge,
            "headlineMedium" to type.headlineMedium,
            "headlineSmall" to type.headlineSmall,
            "titleLarge" to type.titleLarge,
            "titleMedium" to type.titleMedium,
            "titleSmall" to type.titleSmall,
            "labelLarge" to type.labelLarge,
            "labelMedium" to type.labelMedium,
            "labelSmall" to type.labelSmall,
            "bold label" to type.labelLarge.copy(fontWeight = FontWeight.Bold),
            "regular label" to type.labelLarge.copy(fontWeight = FontWeight.Normal),
            "tag" to LeanTagTextStyle
        )
    }

    @Test
    fun figuresAreTabularAsFarAsTheirFontAllows() {
        lateinit var measurer: TextMeasurer
        lateinit var styles: Map<String, TextStyle>
        compose.setContent {
            StrideTheme {
                measurer = rememberTextMeasurer()
                styles = numberStyles()
            }
        }
        compose.waitForIdle()
        fun width(digit: Int, style: TextStyle) = measurer.measure("$digit".repeat(20), style, softWrap = false).size.width
        fun widths(style: TextStyle) = (0..9).map { width(it, style) }
        val (inter, barlow) = styles.entries.partition { it.value.fontFamily == InterFontFamily }
        assertTrue(inter.size >= 11 && barlow.size >= 9 && barlow.any { it.value.fontStyle == FontStyle.Italic })
        for ((name, style) in inter) assertEquals(1, widths(style).toSet().size, "$name: ${widths(style)}")
        // Barlow Condensed's own tabular figures are not all as wide: "1" is 14% narrower than "4" (412 and 481 units of
        // 1000 in Bold), so TabularNumber gives each the room of the widest. A fixed font fails here: then drop both.
        for ((name, style) in barlow) {
            val spread = widths(style).let { it.min().toDouble() / it.max() }
            assertTrue(spread in 0.84..0.89, "$name: ${widths(style)}")
            val plain = widths(style.copy(fontFeatureSettings = null)).let { it.min().toDouble() / it.max() }
            assertTrue(plain < 0.65, "$name: tnum evens the figures out, from $plain to $spread")
            assertEquals(widths(style).max(), WIDEST_DIGITS.maxOf { width(it.digitToInt(), style) }, "$name: the widest")
        }
        // The check itself can tell: Inter's own figures are not all as wide.
        val prose = styles.getValue("labelLarge").copy(fontFeatureSettings = null)
        assertTrue((0..9).map { width(it, prose) }.toSet().size > 1, "Inter without tnum is proportional")
    }

    /** The same number of digits is always as wide, whichever they are, at any size, and is still read as one number. */
    @Test
    fun everyDigitOfATabularNumberIsAsWide() {
        var still by mutableStateOf(true)
        compose.setContent {
            for (fontScale in listOf(1f, 2f)) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    StrideTheme(reduceMotion = still) {
                        val styles = numberStyles().filterValues { it.fontFamily != InterFontFamily }
                        Column {
                            for (value in TIMES) {
                                styles.forEach { (name, style) ->
                                    // As wide as it likes: the biggest ones would shrink to the screen.
                                    Box(Modifier.requiredWidth(2000.dp)) {
                                        TabularNumber(value, style, Modifier.testTag("$name $fontScale $value"))
                                    }
                                }
                                Box(Modifier.requiredWidth(2000.dp)) { HeroNumber(value, Modifier.testTag("rolling $fontScale $value")) }
                            }
                        }
                    }
                }
            }
        }
        fun widths(name: String) = TIMES.map { compose.onNodeWithTag("$name $it").getUnclippedBoundsInRoot().width.value }
        for (scale in listOf("1.0", "2.0")) {
            for (name in listOf("hero", "display", "metric", "stat", "row", "displayLarge", "displaySmall", "tag", "rolling")) {
                assertEquals(1, widths("$name $scale").toSet().size, "$name: ${widths("$name $scale")}")
            }
            val swapped = widths("rolling $scale")
            still = false
            compose.waitForIdle()
            assertEquals(swapped, widths("rolling $scale"), "a digit rolls in the cell it rests in")
            still = true
            compose.waitForIdle()
        }
        assertTrue(compose.onAllNodesWithText("1:11:11").fetchSemanticsNodes().size >= 20)
    }

    /** Numbers under each other, as in a table of splits, and in the hero's sizes. */
    @Composable
    private fun StackedValues() {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (size in HeroNumberSize.entries) TIMES.take(2).forEach { HeroNumber(value = it, size = size) }
                TIMES.forEach { TabularNumber(it, StrideTheme.numerals.row) }
                Text("Run easy 11 km", style = StrideTheme.numerals.row)
                TabularNumber("Run easy 11 km", StrideTheme.numerals.row)
            }
        }
    }

    @Test
    fun stackedValuesLineUp() {
        for (dark in listOf(false, true)) {
            captureScreenshot("src/test/screenshots/numerals_stacked_${if (dark) "dark" else "light"}.png") {
                StrideTheme(darkTheme = dark) { StackedValues() }
            }
        }
    }

    /** A marathon time in each size, on a hero and off it, as wide as the narrowest phone allows. */
    @Composable
    private fun LongValues() {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                StrideHero(tag = "Race", title = "Predicted", number = { HeroNumber(value = LONG, unit = "h") })
                HeroNumberSize.entries.forEach { HeroNumber(value = LONG, size = it, modifier = Modifier.testTag(it.name)) }
                Text(LONG, modifier = Modifier.shrinkToFit(), style = StrideTheme.numerals.stat)
                StatRow(listOf(StatItem("Time", LONG), StatItem("Pace", "12:59", "/mi"), StatItem("Distance", "42.2", "km")))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("Marathon", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(LONG, style = StrideTheme.numerals.row)
                }
            }
        }
    }

    @Test
    fun longValuesAtTheLargestFont() {
        for (dark in listOf(false, true)) {
            val path = "src/test/screenshots/numerals_long_320dp_${if (dark) "dark" else "light"}_font200.png"
            captureScreenshot(path, variant = ScreenshotVariant.FONT_200) { StrideTheme(darkTheme = dark) { LongValues() } }
        }
    }

    /** Nothing is cut off: each number stays inside the page, and its ink inside its own box. */
    @Test
    fun aLongValueIsNotCutOff() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                StrideTheme(reduceMotion = true) { LongValues() }
            }
        }
        for (size in HeroNumberSize.entries) {
            val node = compose.onNodeWithTag(size.name)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(bounds.left >= 16.dp && bounds.right <= 304.5.dp, "$size: $bounds")
            val map = node.captureToImage().toPixelMap()
            val columns = (0 until map.width).filter { x -> (0 until map.height).any { y -> map[x, y] != map[0, 0] } }
            val last = columns.lastOrNull() ?: map.width
            assertTrue(last < map.width - 1, "$size: ink to column $last of ${map.width}")
        }
    }

    private companion object {
        const val LONG = "3:29:59"
        val TIMES = listOf("1:11:11", "4:44:44", "2:37:09", "5:08:16")
    }
}
