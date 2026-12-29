package org.stride.feature.today

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.testing.ScreenshotDefaults

/** #1126: while an illness check-in changes the plan, Today suggests no workout that its rules forbid. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class TodayCheckInIllnessTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun workout(type: WorkoutType, minutes: Int) = WorkoutSuggestion(
        type = type,
        title = "Suggested session",
        description = "From the training data.",
        rationale = "Form is fine.",
        targetDurationSec = minutes * 60.0
    )

    /**
     * Shows Today with a real plan's view for the check-in [symptom], on a day the plan leaves to the suggestion, and
     * [next] as that suggestion. [rule] is on the hero.
     */
    private fun show(symptom: CheckInSymptom, rule: String, next: WorkoutSuggestion) {
        val state = todayState(tmp.root) {
            loadDemo()
            plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
            clock.instant = Instant.parse("2026-11-18T07:00:00Z")
            today.checkIn(symptom)
        }.answerWith { it.copy(nextWorkout = next, plan = assertNotNull(it.plan).copy(scheduled = false)) }
        compose.setContent { StrideTheme { TodayScreen(state = state) } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(rule, substring = true))
    }

    /** [title] is the hero's one session, with its button; else no session at all, and what was ruled out is not named. */
    private fun assertSuggested(title: String?) {
        compose.onAllNodesWithTag(OPEN_SESSION_TAG).assertCountEquals(if (title != null) 1 else 0)
        title?.let { compose.onAllNodesWithText(it).assertCountEquals(1) }
        if (title == null) {
            for (gone in listOf("Suggested session", "Easy run", "Tempo run")) compose.onAllNodesWithText(gone).assertCountEquals(0)
            compose.onAllNodesWithText("No run today").assertCountEquals(1)
        }
    }

    @Test
    fun aFeverHidesEvenAnEasyRun() {
        show(CheckInSymptom.SYSTEMIC, rule = "no running until", next = workout(WorkoutType.EASY, 30))
        assertSuggested(null)
    }

    @Test
    fun aHeadColdHidesAHardSession() {
        show(CheckInSymptom.ABOVE_NECK, rule = "easy running only", next = workout(WorkoutType.TEMPO, 40))
        assertSuggested(null)
    }

    @Test
    fun aHeadColdHidesAnEasyRunOverTheCap() {
        show(CheckInSymptom.ABOVE_NECK, rule = "easy running only", next = workout(WorkoutType.EASY, 60))
        assertSuggested(null)
    }

    @Test
    fun aHeadColdKeepsAnEasyRunWithinTheCap() {
        show(CheckInSymptom.ABOVE_NECK, rule = "easy running only", next = workout(WorkoutType.EASY, 40))
        assertSuggested("Easy run")
    }

    @Test
    fun aFeverKeepsARestDay() {
        show(CheckInSymptom.SYSTEMIC, rule = "no running until", next = workout(WorkoutType.REST, 0))
        // Once on the hero, and once on the readiness card, which agrees with it.
        compose.onAllNodes(hasText("Rest today") and !hasTestTag(READINESS_TAG)).assertCountEquals(1)
        compose.onAllNodes(hasText("Rest today") and hasTestTag(READINESS_TAG)).assertCountEquals(1)
        compose.onAllNodesWithText("No run today").assertCountEquals(0)
    }
}
