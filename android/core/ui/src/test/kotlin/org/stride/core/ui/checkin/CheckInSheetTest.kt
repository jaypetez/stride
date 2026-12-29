package org.stride.core.ui.checkin

import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.signQuestion
import org.stride.core.ui.TestTags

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
        compose.onNodeWithText("Your answers are kept on this phone only", substring = true).assertIsDisplayed()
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

    /** A red flag in the pain note leaves only the message: no tabs, no questions, no advice to run. */
    @Test
    fun aPainRedFlagShowsOnlyTheSafetyMessage() {
        val halt = PlanEditor.painWithoutPlan(
            PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = "chest pain when I run"),
            "2026-12-24"
        )
        val body = BodyCheckIn(pain = PainState(advice = halt))
        compose.setContent { StrideTheme { Surface { CheckInContent(CheckInState(open = true), {}, {}, body = body) } } }
        compose.onNodeWithTag(TestTags.CHECK_IN_STOP).assertIsDisplayed()
        for (gone in listOf("checkin.tab.pain", "checkin.pain.submit", "checkin.pain.advice", TestTags.CHECK_IN_SUBMIT)) {
            assertTrue(compose.onAllNodesWithTag(gone).fetchSemanticsNodes().isEmpty(), "$gone is shown")
        }
    }

    /** The question stands alone, is read before its answers, and "yes" comes first. */
    @Test
    fun aSignInTheNoteIsAskedAboutAlone() {
        val answers = mutableListOf<Boolean>()
        val question = assertNotNull(signQuestion("I fainted on Tuesday", SignSource.NOTE))
        val body = BodyCheckIn(pain = PainState(asking = question), onSign = { answers += it })
        compose.setContent { StrideTheme { Surface { CheckInContent(CheckInState(open = true), {}, {}, body = body) } } }
        val asked = compose.onNodeWithText(question.question).assertIsDisplayed().fetchSemanticsNode()
        assertTrue(SemanticsProperties.LiveRegion in asked.config, "it is announced")
        val yes = compose.onNodeWithTag(TestTags.CHECK_IN_SIGN_YES).fetchSemanticsNode().positionInRoot.y
        val no = compose.onNodeWithTag(TestTags.CHECK_IN_SIGN_NO).fetchSemanticsNode().positionInRoot.y
        assertTrue(asked.positionInRoot.y < yes && yes < no)
        for (gone in listOf("checkin.tab.pain", "checkin.pain.submit", TestTags.CHECK_IN_SUBMIT, TestTags.CHECK_IN_STOP)) {
            assertTrue(compose.onAllNodesWithTag(gone).fetchSemanticsNodes().isEmpty(), "$gone is shown")
        }
        compose.mainClock.advanceTimeBy(SIGN_NO_WAIT_MS + FRAME_MS)
        compose.onNodeWithTag(TestTags.CHECK_IN_SIGN_NO).performClick()
        compose.onNodeWithTag(TestTags.CHECK_IN_SIGN_YES).performClick()
        assertEquals(listOf(false, true), answers)
    }

    /** The second tap of a quick double tap on "Check in" is no answer; the button is there and enabled all the while. */
    @Test
    fun aQuickSecondTapDoesNotSayNo() {
        compose.mainClock.autoAdvance = false
        val answers = mutableListOf<Boolean>()
        val question = assertNotNull(signQuestion("I fainted on Tuesday", SignSource.NOTE))
        compose.setContent { StrideTheme { Surface { SignQuestionCard(question, { answers += it }) } } }
        compose.mainClock.advanceTimeBy(FRAME_MS)
        val no = compose.onNodeWithTag(TestTags.CHECK_IN_SIGN_NO)
        no.assertIsEnabled().performClick()
        compose.mainClock.advanceTimeBy(SIGN_NO_WAIT_MS - 5 * FRAME_MS)
        no.assertIsEnabled().performClick()
        assertEquals(emptyList(), answers)
        compose.mainClock.advanceTimeBy(10 * FRAME_MS)
        no.performClick()
        compose.mainClock.advanceTimeBy(FRAME_MS)
        assertEquals(listOf(false), answers)
    }

    /** A rotation keeps the typed note, through its [PainNote] alone: the system's saved state has none of it. */
    @Test
    fun theNoteIsKeptInMemoryOnly() {
        val note = PainNote()
        val restoration = StateRestorationTester(compose)
        var body by mutableStateOf(BodyCheckIn(start = CheckInTopic.PAIN, startPain = PainSeverity.MILD, note = note))
        restoration.setContent { StrideTheme { Surface { CheckInContent(CheckInState(open = true), {}, {}, body = body) } } }
        compose.onNodeWithTag("checkin.pain.note").performTextInput("sore knee")
        assertEquals("sore knee", note.text)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("sore knee").assertExists()
        // After a process death the holder is new.
        body = BodyCheckIn(start = CheckInTopic.PAIN, startPain = PainSeverity.MILD)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("sore knee").assertDoesNotExist()
    }

    @Test
    fun painAsksWhereOnlyWhenItHurtsAndReportsTheAnswers() {
        var asked: Pair<PainReport, PainDuration>? = null
        val body = BodyCheckIn(onPain = { report, since -> asked = report to since })
        compose.setContent { StrideTheme { Surface { CheckInContent(CheckInState(open = true), {}, {}, body = body) } } }
        compose.onNodeWithTag("checkin.tab.pain").performClick()
        compose.onNodeWithTag("checkin.pain.submit").assertIsNotEnabled()
        compose.onNodeWithTag("checkin.pain.severity.mild").performClick()
        compose.onNodeWithTag("checkin.pain.submit").assertIsNotEnabled()
        compose.onNodeWithTag("checkin.pain.area.knee").performClick()
        compose.onNodeWithTag("checkin.pain.since.week").performClick()
        compose.onNodeWithTag("checkin.pain.stride").performClick()
        compose.onNodeWithTag("checkin.pain.submit").performClick()
        assertEquals(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = true) to PainDuration.WEEK, asked)
    }

    /** #1322: a pain answer the phone did not save says so where it was given, and is saved from there. */
    @Test
    fun aPainAnswerThatIsNotSavedSaysSo() {
        var saves = 0
        var body by mutableStateOf(
            BodyCheckIn(
                pain = PainState(failed = true),
                start = CheckInTopic.PAIN,
                startPain = PainSeverity.MILD,
                painUnsaved = true,
                onSaveAnswers = { saves++ }
            )
        )
        compose.setContent { StrideTheme { Surface { CheckInContent(CheckInState(open = true), {}, {}, body = body) } } }
        compose.onNodeWithTag(TestTags.CHECK_IN_UNSAVED).assertTextContains("If you close Stride now, it is lost", substring = true)
        compose.onNodeWithText("The check-in could not be worked out. Try again.").assertDoesNotExist()
        compose.onNodeWithTag(TestTags.CHECK_IN_SAVE).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, saves)
        body = BodyCheckIn(pain = PainState(failed = true), start = CheckInTopic.PAIN, startPain = PainSeverity.MILD)
        compose.onNodeWithTag(TestTags.CHECK_IN_UNSAVED).assertDoesNotExist()
        compose.onNodeWithText("The check-in could not be worked out. Try again.").assertExists()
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

    /** While a cardiac stop holds the sheet offers no answer that could seem to end it. */
    @Test
    fun aHeldStopLeavesNoAnswers() {
        compose.setContent {
            StrideTheme {
                Surface { CheckInContent(CheckInState(open = true), {}, {}, hold = CheckInHeld(stopped = true) { Text("held") }) }
            }
        }
        compose.onNodeWithText("held").assertIsDisplayed()
        compose.onAllNodesWithTag(TestTags.CHECK_IN_SUBMIT).assertCountEquals(0)
        compose.onAllNodesWithTag(TestTags.checkInOption(CheckInSymptom.NONE.name)).assertCountEquals(0)
    }

    /** A milder hold is explained above the question. */
    @Test
    fun aMilderHoldKeepsTheQuestion() {
        compose.setContent {
            StrideTheme {
                Surface { CheckInContent(CheckInState(open = true), {}, {}, hold = CheckInHeld(stopped = false) { Text("held") }) }
            }
        }
        compose.onNodeWithText("held").assertIsDisplayed()
        compose.onAllNodesWithTag(TestTags.CHECK_IN_SUBMIT).assertCountEquals(1)
    }
}

private const val FRAME_MS = 16L
