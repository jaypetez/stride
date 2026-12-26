package org.stride.feature.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.SportType
import org.stride.core.science.shoes.Shoe
import org.stride.core.science.shoes.ShoePick
import org.stride.core.science.shoes.ShoeRun
import org.stride.core.science.shoes.Shoes
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath

/** Four pairs: the default near its limit, one past it, one for races and one retired; the engine worked out the numbers. */
private val PAIRS: List<OwnedShoe> = run {
    val shoes = listOf(
        Shoe("a", "Blue everyday pair", primary = true, startKm = 640.0),
        Shoe("b", "Old trail pair", retireLimitKm = 600.0, startKm = 596.0),
        Shoe("c", "Light race pair", retireLimitKm = 400.0, startKm = 96.0),
        Shoe("d", "First pair", retired = true, startKm = 702.0)
    )
    val runs = List(8) { ShoeRun("$it", it.toLong(), SportType.RUN, 5_000.0) }
    val worn = listOf("a", "a", "a", "a", "b", "c", "c", "d")
    val picks = worn.mapIndexed { i, id -> ShoePick("$i", id) }
    val km = shoes.associateBy { it.id }
    Shoes.report(shoes, runs, picks, emptyList()).map { OwnedShoe(it, km.getValue(it.id).startKm, forRaces = it.id == "c") }
}

/** RVP-082: what the Shoes page says and saves. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class ShoesPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val saved = mutableListOf<ShoeEntry>()

    private fun form(shoe: OwnedShoe?, units: UnitSystem = UnitSystem.METRIC, actions: ShoesActions = ShoesActions()) =
        compose.setContent {
            StrideTheme { ShoeForm(shoe, units, firstDefault = true, actions = actions.copy(onSave = { saved += it })) }
        }

    private fun type(tag: String, text: String) = compose.onNodeWithTag(tag).performScrollTo().performTextReplacement(text)

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun everyPairSaysHowFarItHasGoneInWords() {
        compose.enableAccessibilityChecks()
        compose.setContent { StrideTheme { ShoesScreen(ShoesUiState(isLoading = false, shoes = PAIRS), ShoesActions()) } }
        val rows = compose.onAllNodesWithTag(ShoesTags.ROW)
        rows.assertCountEquals(4)
        rows.onFirst().assertTextContains("Blue everyday pair", substring = true)
        rows.onFirst().assertTextContains("660 of 700 km")
        rows.onFirst().assertTextContains("Near its limit", substring = true)
        rows.onFirst().assertTextContains("4 activities · 40 km left")
        rows[1].assertTextContains("Limit reached", substring = true)
        rows[3].assertTextContains("707 km · 1 activity")
    }

    @Test
    fun aNewPairIsSavedInTheRunnersUnit() {
        form(shoe = null, units = UnitSystem.IMPERIAL)
        compose.onNodeWithTag(ShoesTags.SAVE).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(ShoesTags.DEFAULT).performScrollTo().assertIsOn()
        compose.onNodeWithTag(ShoesTags.DELETE).assertDoesNotExist()
        type(ShoesTags.NAME, "Daily pair")
        type(ShoesTags.START, "far")
        compose.onNodeWithTag(ShoesTags.SAVE).performScrollTo().assertIsNotEnabled()
        type(ShoesTags.START, "100")
        compose.onNodeWithTag(ShoesTags.SAVE).performScrollTo().assertIsEnabled()
        tap(ShoesTags.SAVE)
        // The limit was not touched: 700 km itself, not the 435 miles it is shown as.
        assertEquals(ShoeEntry(null, "Daily pair", 160.9344, 700.0, isDefault = true, forRaces = false), saved.single())
    }

    @Test
    fun aRetiredPairCanBeUsedAgainButIsNoDefault() {
        val again = mutableListOf<String>()
        form(PAIRS.last(), actions = ShoesActions(onUseAgain = { again += it }))
        compose.onNodeWithTag(ShoesTags.DEFAULT).assertDoesNotExist()
        compose.onNodeWithTag(ShoesTags.RETIRE).assertDoesNotExist()
        compose.onNodeWithTag(ShoesTags.RACES).performScrollTo().assertIsOff()
        tap(ShoesTags.USE_AGAIN)
        assertEquals(listOf("d"), again)
        tap(ShoesTags.SAVE)
        assertEquals(ShoeEntry("d", "First pair", 702.0, 700.0), saved.single())
    }
}

/** The page and its sheet: light, dark, 200% text and right to left. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h1100dp-hdpi")
class ShoesScreenshotTest {
    private fun snap(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            captureScreenshot(
                variantPath("src/test/screenshots/shoes_$name", variant, if (dark) "dark" else "light"),
                variant = variant,
                accessibilityChecks = !dark
            ) { StrideTheme(darkTheme = dark) { content() } }
        }
    }

    private fun page(name: String, shoes: List<OwnedShoe>, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap(name, variant) { ShoesScreen(ShoesUiState(isLoading = false, shoes = shoes), ShoesActions()) }

    private fun form(name: String, shoe: OwnedShoe?, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) = snap(name, variant) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) { ShoeForm(shoe, UnitSystem.METRIC, true, ShoesActions()) }
    }

    @Test fun list() = page("list", PAIRS)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-hdpi")
    fun listFont200() = page("list", PAIRS, ScreenshotVariant.FONT_200)

    @Test fun listRtl() = page("list", PAIRS, ScreenshotVariant.RTL)

    @Test fun empty() = page("empty", emptyList())

    @Test fun form() = form("form", PAIRS.first())

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2200dp-hdpi")
    fun formFont200() = form("form", null, ScreenshotVariant.FONT_200)

    @Test fun formRtl() = form("form", PAIRS.first(), ScreenshotVariant.RTL)
}
