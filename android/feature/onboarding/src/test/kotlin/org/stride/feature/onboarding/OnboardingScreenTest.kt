package org.stride.feature.onboarding

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.science.coach.PARQ_QUESTIONS
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags
import org.stride.core.ui.profile.ProfileFormState
import org.stride.core.ui.profile.RaceDistance

/** Golden text: the PAR-Q questions and the disclaimer are shown verbatim from core:science (MVP-013). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class OnboardingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun accessibility() = compose.enableAccessibilityChecks()

    @Test
    fun parqQuestionsAreShownVerbatim() {
        compose.setContent { StrideTheme { OnboardingScreen(OnboardingUiState(step = OnboardingStep.PARQ), onEvent = {}) } }
        assertEquals(7, PARQ_QUESTIONS.size)
        PARQ_QUESTIONS.forEach { question ->
            // Exact, whole-string match: any edit to the wording fails here.
            compose.onNodeWithText(question, substring = false).performScrollTo().assertIsDisplayed()
        }
    }

    /** A missed question may be out of sight, so the page says why Continue waits. */
    @Test
    fun theHealthCheckSaysHowManyQuestionsAreLeft() {
        var state by mutableStateOf(
            OnboardingUiState(step = OnboardingStep.PARQ, parqAnswers = List(PARQ_QUESTIONS.size) { if (it == 2) null else false })
        )
        compose.setContent { StrideTheme { OnboardingScreen(state, onEvent = {}) } }
        compose.onNodeWithText("1 question left to answer").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.ONBOARDING_NEXT).assertIsNotEnabled()
        state = state.copy(parqAnswers = List(PARQ_QUESTIONS.size) { false })
        compose.onNodeWithText("1 question left to answer").assertDoesNotExist()
        compose.onNodeWithTag(TestTags.ONBOARDING_NEXT).assertIsEnabled()
    }

    @Test
    fun anyYesShowsProfessionalGuidance() {
        val answers = List(PARQ_QUESTIONS.size) { if (it == 0) true else false }
        compose.setContent {
            StrideTheme { OnboardingScreen(OnboardingUiState(step = OnboardingStep.PARQ, parqAnswers = answers), onEvent = {}) }
        }
        val guidance = ApplicationProvider.getApplicationContext<Context>().getString(R.string.onboarding_parq_guidance)
        compose.onNodeWithText(guidance).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("You flagged: heart condition.").performScrollTo().assertIsDisplayed()
    }

    /** AUD-035: TalkBack reads each answer together with its question, as a radio button. */
    @Test
    fun parqAnswersCarryTheirQuestion() {
        compose.setContent { StrideTheme { OnboardingScreen(OnboardingUiState(step = OnboardingStep.PARQ), onEvent = {}) } }
        PARQ_QUESTIONS.forEachIndexed { index, question ->
            compose.onNodeWithTag("parq_yes_$index").performScrollTo()
                .assertContentDescriptionEquals("Yes: $question")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            compose.onNodeWithTag("parq_no_$index").assertContentDescriptionEquals("No: $question")
        }
    }

    /** AUD-033: rememberSaveable UI state in the profile form (the open race-date picker) survives recreation. */
    @Test
    fun profileDatePickerSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            StrideTheme {
                OnboardingScreen(
                    OnboardingUiState(step = OnboardingStep.GOAL, profile = ProfileFormState(raceDistance = RaceDistance.TEN_K)),
                    onEvent = {}
                )
            }
        }
        compose.onNodeWithText("Pick race date").performScrollTo().performClick()
        compose.onNodeWithText("OK").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("OK").assertIsDisplayed()
    }

    /** RVP-045: someone who should see a professional first is told so again at the end, and not led into a plan. */
    @Test
    fun aFlaggedAnswerOffersNoPlanAtTheEnd() {
        val done = OnboardingUiState(
            step = OnboardingStep.FINISH,
            source = OnboardingSource.GARMIN,
            parqAnswers = List(PARQ_QUESTIONS.size) { false },
            import = ImportState.Done(ImportFound(runs = 3))
        )
        var state by mutableStateOf(done)
        compose.setContent { StrideTheme { OnboardingScreen(state, onEvent = {}) } }
        compose.onNodeWithTag(TestTags.ONBOARDING_PLAN).assertIsDisplayed()
        state = done.copy(parqAnswers = List(PARQ_QUESTIONS.size) { it == 0 })
        compose.onNodeWithTag(TestTags.ONBOARDING_PLAN).assertDoesNotExist()
        compose.onNodeWithTag(TestTags.ONBOARDING_TODAY).assertIsDisplayed()
        val guidance = ApplicationProvider.getApplicationContext<Context>().getString(R.string.onboarding_parq_guidance)
        compose.onNodeWithText(guidance).performScrollTo().assertIsDisplayed()
    }

    /** The same at the end without a source: the words don't suggest a plan right above "see a professional first". */
    @Test
    fun aFlaggedAnswerIsNotToldToMakeAPlan() {
        val done = OnboardingUiState(
            step = OnboardingStep.FINISH,
            source = OnboardingSource.NONE,
            parqAnswers = List(PARQ_QUESTIONS.size) { false }
        )
        var state by mutableStateOf(done)
        compose.setContent { StrideTheme { OnboardingScreen(state, onEvent = {}) } }
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.onboarding_finish_none)).assertIsDisplayed()
        state = done.copy(parqAnswers = List(PARQ_QUESTIONS.size) { it == 0 })
        compose.onNodeWithText(context.getString(R.string.onboarding_finish_none)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.onboarding_finish_none_flagged)).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.ONBOARDING_PLAN).assertDoesNotExist()
    }

    @Test
    fun disclaimerIsShownVerbatim() {
        compose.setContent { StrideTheme { OnboardingScreen(OnboardingUiState(step = OnboardingStep.DISCLAIMER), onEvent = {}) } }
        compose.onNodeWithText(DISCLAIMER, substring = false).assertIsDisplayed()
    }
}
