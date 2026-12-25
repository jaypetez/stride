package org.stride.feature.race

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.shared.fuel.FuelLogEntry

/** Turning the phone keeps an open dialog and what was typed in it. The forms are drawn in the page ([LocalFormWindow]). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h2600dp-hdpi")
class RaceRestorationTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val inPage = FormWindow { title, _, confirm, form ->
        Column {
            Text(title)
            form()
            confirm()
        }
    }

    private fun show(content: @Composable () -> Unit) = StateRestorationTester(compose).also { tester ->
        tester.setContent { StrideTheme { CompositionLocalProvider(LocalFormWindow provides inPage, content = content) } }
    }

    private fun tag(tag: String) = compose.onAllNodesWithTag(tag).onFirst()

    private fun SemanticsNodeInteraction.press() = performSemanticsAction(SemanticsActions.OnClick)

    private fun fuel() = FuelUiState(
        isLoading = false,
        hub = season(tmp.newFolder()) {
            marathon()
            data.fuelHub.observe().first()
        }
    )

    @Test
    fun aNewProductSurvives() {
        val state = fuel()
        var saved: Triple<String, Double, String?>? = null
        val restoration = show { FuelScreen(state, FuelActions(onSaveProduct = { n, g, id -> saved = Triple(n, g, id) }), onBack = {}) }
        tag(RaceTags.FUEL_ADD_PRODUCT).press()
        compose.onNodeWithTag("fuel.product.name").performTextReplacement("Citrus gel")
        compose.onNodeWithTag("fuel.product.carbs").performTextReplacement("25")

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("fuel.product.name").assertTextContains("Citrus gel")
        tag("fuel.product.save").press()
        assertEquals(Triple("Citrus gel", 25.0, null), saved)
    }

    @Test
    fun aFuelEntrySurvivesWithItsAmount() {
        val state = fuel()
        var saved: FuelLogEntry? = null
        val restoration = show { FuelScreen(state, FuelActions(onSaveEntry = { saved = it }), onBack = {}) }
        tag("fuel.log.manual").press()
        repeat(3) { tag("fuel.entry.taken.more").press() }

        restoration.emulateSavedInstanceStateRestore()

        assertNull(saved)
        tag(RaceTags.FUEL_SAVE_AMOUNT).press()
        val entry = checkNotNull(saved)
        assertEquals(15.0 to StomachComfort.GOOD, entry.takenG to entry.comfort)
        assertEquals("" to state.hub?.today, entry.id to entry.date)
    }

    @Test
    fun aChecklistItemSurvivesWithItsWords() {
        val hub = season(tmp.newFolder()) {
            marathon()
            until("2027-01-26")
            hub()
        }
        var edited: String? = null
        val state = RaceDayUiState(RaceUiState(isLoading = false, hub = hub))
        val restoration = show { RaceDayScreen(state, RaceDayActions(onEdit = { _, text, _ -> edited = text }), onBack = {}) }
        tag(RaceTags.DAY_EDIT).press()
        compose.onNodeWithTag("raceday.item.text").performTextReplacement("Ask Sam for a lift")

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("raceday.item.text").assertTextContains("Ask Sam for a lift")
        tag("raceday.item.save").press()
        assertEquals("Ask Sam for a lift", edited)
    }
}
