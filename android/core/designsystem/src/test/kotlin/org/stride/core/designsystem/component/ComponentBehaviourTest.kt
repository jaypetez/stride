package org.stride.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.theme.LocalStrideAnimatedScope
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.strideSharedElement
import org.stride.core.testing.ScreenshotDefaults

/** Large fonts, right to left, reduced motion and the digit roll (Floodlit components). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class ComponentBehaviourTest {
    @get:Rule val compose = createComposeRule()

    @Composable
    private fun Setting(fontScale: Float = 1f, rtl: Boolean = false, still: Boolean = false, content: @Composable () -> Unit) {
        val density = LocalDensity.current.density
        CompositionLocalProvider(
            LocalDensity provides Density(density, fontScale),
            LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        ) { StrideTheme(reduceMotion = still, content = content) }
    }

    @Test
    fun aHeroNumberShrinksToItsSpaceAtTheLargestFont() {
        compose.setContent {
            Setting(fontScale = 2f) {
                Box(Modifier.width(150.dp)) { HeroNumber(value = "3:26:00", unit = "h", modifier = Modifier.testTag("number")) }
            }
        }
        compose.onNodeWithText("3:26:00 h").assertExists()
        val width = compose.onNodeWithTag("number").getUnclippedBoundsInRoot().width
        assertTrue(width <= 150.dp, "$width")
        assertTrue(width > 140.dp, "it uses the space it has: $width")
    }

    /** In a row as high as its tallest item, whether the number fits or shrinks. */
    @Test
    fun aHeroNumberKeepsItsHeightInARowOfEqualHeights() {
        compose.setContent {
            Setting {
                for (width in listOf(300, 100)) {
                    Box(Modifier.width(width.dp)) { HeroNumber(value = "3:26:00", modifier = Modifier.testTag("free $width")) }
                    Row(Modifier.width(width.dp).height(IntrinsicSize.Min)) {
                        HeroNumber(value = "3:26:00", modifier = Modifier.testTag("row $width"))
                    }
                }
            }
        }
        for (width in listOf(300, 100)) {
            val (free, row) = listOf("free", "row").map { compose.onNodeWithTag("$it $width").getUnclippedBoundsInRoot().height }
            assertTrue(row >= free, "$width dp: $row in the row, $free alone")
        }
    }

    @Test
    fun aHeroNumberIsNotMoreThanAThirdTallerAtTheLargestFont() {
        compose.setContent {
            Setting { HeroNumber(value = "26", modifier = Modifier.testTag("normal")) }
            Setting(fontScale = 2f) { HeroNumber(value = "26", modifier = Modifier.testTag("large")) }
        }
        val normal = compose.onNodeWithTag("normal").getUnclippedBoundsInRoot().height
        assertTrue(normal < 90.dp, "the line height is tighter than the font's own: $normal")
        val large = compose.onNodeWithTag("large").getUnclippedBoundsInRoot().height
        assertTrue(large >= normal && large < normal * 1.35f, "$normal then $large")
    }

    private fun frames(still: Boolean): Pair<Boolean, Boolean> {
        var value by mutableStateOf("25")
        compose.mainClock.autoAdvance = false
        compose.setContent { Setting(still = still) { HeroNumber(value = value, modifier = Modifier.testTag("number")) } }
        compose.mainClock.advanceTimeBy(1_000)
        val before = pixels()
        value = "26"
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithText("26").assertExists()
        val during = pixels()
        compose.mainClock.advanceTimeBy(2_000)
        val after = pixels()
        assertTrue(!before.contentEquals(after), "the number changed")
        return !during.contentEquals(before) to during.contentEquals(after)
    }

    private fun pixels(): IntArray = compose.onNodeWithTag("number").captureToImage().toPixelMap().buffer

    @Test
    fun digitsRollWhenTheValueChanges() {
        val (_, settled) = frames(still = false)
        assertTrue(!settled, "still rolling after 64 ms")
    }

    @Test
    fun digitsSwapAtOnceWithReducedMotion() {
        assertEquals(true to true, frames(still = true))
    }

    /** The box is trimmed to the numerals, but the unit's "g" and the digits' tops keep room inside it. */
    @Test
    fun theTrimmedNumberIsNotClipped() {
        compose.setContent {
            Column {
                Setting { HeroNumber(value = "26", unit = "kg", modifier = Modifier.testTag("normal")) }
                Setting(fontScale = 2f) { HeroNumber(value = "26", unit = "kg", modifier = Modifier.testTag("large")) }
            }
        }
        for (tag in listOf("normal", "large")) {
            val map = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
            val inked = (0 until map.height).filter { y -> (0 until map.width).any { x -> map[x, y] != map[0, 0] } }
            assertTrue(inked.isNotEmpty(), "$tag draws")
            assertTrue(inked.first() > 0 && inked.last() < map.height - 1, "$tag: ink in rows $inked of ${map.height}")
        }
    }

    @Test
    fun textThatStartsWithANumberKeepsItsOrderRightToLeft() {
        val words = "16 km at 4:58 /km"
        compose.setContent { Setting(rtl = true) { StrideHero(title = "26 km easy", supporting = words) } }
        for (shown in listOf(words, "26 km easy")) {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(shown, substring = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            val start = layout.layoutInput.text.text.indexOf(shown)
            val first = layout.getBoundingBox(start)
            val last = layout.getBoundingBox(start + shown.length - 1)
            assertTrue(first.left < last.left, "$shown: $first then $last")
        }
    }

    @Test
    fun textIsLeftAloneLeftToRight() {
        compose.setContent { Setting { StrideHero(supporting = "16 km at 4:58 /km") } }
        compose.onNodeWithText("16 km at 4:58 /km").assertExists()
    }

    @Test
    fun theNumberStaysAtTheStartRightToLeft() {
        compose.setContent {
            Setting(rtl = true) {
                Box(Modifier.width(300.dp).testTag("box")) { HeroNumber(value = "26", unit = "km", modifier = Modifier.testTag("number")) }
            }
        }
        val box = compose.onNodeWithTag("box").getUnclippedBoundsInRoot()
        val number = compose.onNodeWithTag("number").getUnclippedBoundsInRoot()
        assertEquals(box.right.value, number.right.value, 0.5f)
        compose.onNodeWithText("26 km").assertExists()
    }

    @Test
    fun aRangeLaneStacksAndKeepsEveryWordAtTheLargestFont() {
        compose.setContent {
            Setting(fontScale = 2f) {
                RangeLane("Resting HR", "46", "Lower than usual", RangeLaneScale(40.0, 44.0, 49.0), Modifier.testTag("lane"))
            }
        }
        for (word in listOf("Resting HR", "Lower than usual", "46")) compose.onNodeWithText(word, substring = true).assertExists()
        compose.onNodeWithTag("lane").assertHeightIsAtLeast(100.dp)
    }

    @Test
    fun rangeLanePositionsStayOnTheLane() {
        val scale = RangeLaneScale(null, 44.0, 49.0)
        assertEquals(0.3f, scale.position(44.0), 1e-3f)
        assertEquals(0.7f, scale.position(49.0), 1e-3f)
        assertEquals(0f, scale.position(-500.0))
        assertEquals(1f, scale.position(500.0))
        assertEquals(0.5f, RangeLaneScale(null, 5.0, 5.0).position(5.0))
    }

    @Test
    fun aChecklistRowIsOneCheckbox() {
        var checked by mutableStateOf(false)
        compose.setContent {
            Setting { ChecklistRow("Pin the bib", checked, { checked = it }, Modifier.testTag("bib"), supporting = "The night before") }
        }
        compose.onNodeWithTag("bib")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertHeightIsAtLeast(48.dp)
            .assertIsOff()
            .performClick()
        compose.onNodeWithTag("bib").assertIsOn()
    }

    @Test
    fun aTagIsReadAsWrittenNotInCapitals() {
        compose.setContent { Setting { LeanTag("Today") } }
        compose.onNodeWithText("Today").assertExists()
    }

    @Test
    fun sharedElementsDoNothingWithoutANavigationHost() {
        compose.setContent {
            Setting {
                assertEquals(null, LocalStrideAnimatedScope.current)
                Box(Modifier.testTag("thumb").strideSharedElement("run/1/route")) { LeanTag("Long") }
            }
        }
        compose.onNodeWithTag("thumb").assertExists()
    }
}
