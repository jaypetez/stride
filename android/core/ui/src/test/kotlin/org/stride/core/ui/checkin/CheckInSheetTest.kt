package org.stride.core.ui.checkin

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInChange
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom

/** PLAN-064: the illness check-in sheet: one radio group of 48 dp rows, what changed and why, and the cardiac stop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
class CheckInSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: CheckInState, onCheckIn: (CheckInSymptom) -> Unit = {}, onClose: () -> Unit = {}) {
        compose.setContent { StrideTheme { Surface { CheckInContent(state = state, onCheckIn = onCheckIn, onClose = onClose) } } }
    }

    @Test
    fun theAnswersAreOneRadioGroupOf48dpRows() {
        var picked: CheckInSymptom? = null
        show(CheckInState(open = true), onCheckIn = { picked = it })
        compose.onNodeWithText("Check in").assertIsNotEnabled()
        compose.onNodeWithText("Head cold", substring = true).assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        compose.onNodeWithText("I feel fine").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Check in").performClick()
        assertEquals(CheckInSymptom.ABOVE_NECK, picked)
    }

    @Test
    fun theResultSaysWhatChangedAndWhy() {
        val outcome = CheckInOutcome(
            symptom = CheckInSymptom.SYSTEMIC,
            halted = false,
            reasons = listOf("Fever: no running until symptom-free for 72 hours."),
            changes = listOf(CheckInChange("2026-11-18", "Threshold 3 × 8 min", "Rest", "Rest while ill.")),
            today = emptyList()
        )
        show(CheckInState(open = true, selected = CheckInSymptom.SYSTEMIC, outcome = outcome))
        compose.onNodeWithText("What changed and why").assertIsDisplayed()
        compose.onNodeWithText("Today: rest").assertIsDisplayed()
        compose.onNodeWithText("Was Threshold 3 × 8 min, now Rest").assertIsDisplayed()
        compose.onNodeWithText("Fever: no running", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Your answer is saved on this phone only", substring = true).assertIsDisplayed()
    }

    @Test
    fun feelingFineSaysThePlanStands() {
        val fine = CheckInOutcome(
            CheckInSymptom.NONE,
            halted = false,
            reasons = emptyList(),
            changes = emptyList(),
            today = listOf("Easy run")
        )
        show(CheckInState(open = true, selected = CheckInSymptom.NONE, outcome = fine))
        compose.onNodeWithText("Today: Easy run").assertIsDisplayed()
        compose.onNodeWithText("No change: the plan stands.").assertIsDisplayed()
    }

    @Test
    fun aFailedCheckInSaysSo() {
        show(CheckInState(open = true, failed = true))
        compose.onNodeWithText("The check-in could not be worked out", substring = true).assertIsDisplayed()
    }

    /** A cardiac red flag shows only the safety message: no plan, no answers, nothing to carry on with. */
    @Test
    fun aCardiacRedFlagShowsOnlyTheSafetyMessage() {
        var closed = false
        val stop = CheckInOutcome(
            symptom = CheckInSymptom.CARDIAC,
            halted = true,
            reasons = listOf(
                "Stop exercising and seek medical advice.",
                "No return-to-running plan is made until a clinician has cleared you."
            ),
            changes = emptyList(),
            today = emptyList()
        )
        show(CheckInState(open = true, selected = CheckInSymptom.CARDIAC, outcome = stop), onClose = { closed = true })
        compose.onNodeWithText("Stop and see a clinician").assertIsDisplayed()
        compose.onNodeWithText("No return-to-running plan", substring = true).assertIsDisplayed()
        val texts = compose.onNodeWithText("call your local emergency number", substring = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertTrue(texts.indexOfFirst { "emergency number" in it } < texts.indexOfFirst { it.startsWith("Stop exercising") }, "$texts")
        for (gone in listOf("Check in", "Continue", "I feel fine", "What changed and why")) {
            assertTrue(compose.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty(), "\"$gone\" is shown")
        }
        assertTrue(
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes().isNotEmpty(),
            "the stop is announced"
        )
        compose.onNodeWithText("Close").performClick()
        assertTrue(closed)
    }

    @Test
    fun theSheetShowsOnlyWhenOpen() {
        var open by mutableStateOf(false)
        compose.setContent {
            StrideTheme { CheckInSheet(state = CheckInState(open = open), onCheckIn = {}, onDismiss = { open = false }) }
        }
        assertTrue(compose.onAllNodesWithText("How do you feel today?").fetchSemanticsNodes().isEmpty())
        open = true
        compose.waitForIdle()
        compose.onNodeWithText("How do you feel today?").assertIsDisplayed()
    }
}
