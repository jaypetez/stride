package org.stride.feature.today

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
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

    /** Shows Today with a real plan's view for the check-in [note] and [next] as the suggestion; [rule] is on the plan card. */
    private fun show(note: String, rule: String, next: WorkoutSuggestion) {
        lateinit var state: TodayUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
            fx.clock.instant = Instant.parse("2026-11-18T07:00:00Z")
            val content = todayContent(
                fx.insights.today(),
                fx.activities.observeActivities().first(),
                fx.wellness.observeLatest().first()
            )
            state = TodayUiState(
                isLoading = false,
                content = assertNotNull(content).copy(nextWorkout = next),
                hasPlan = true,
                planToday = planToday(assertNotNull(fx.planAdaptation().todayView(note)))
            )
        }
        compose.setContent { StrideTheme { TodayScreen(state = state, onRefresh = {}, onOpenActivity = {}) } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(rule, substring = true))
    }

    private fun assertSuggested(shown: Boolean) {
        compose.onAllNodesWithText("Suggested session").assertCountEquals(if (shown) 1 else 0)
    }

    @Test
    fun aFeverHidesEvenAnEasyRun() {
        show("fever", rule = "no running until", next = workout(WorkoutType.EASY, 30))
        assertSuggested(false)
    }

    @Test
    fun aHeadColdHidesAHardSession() {
        show("head cold", rule = "easy running only", next = workout(WorkoutType.TEMPO, 40))
        assertSuggested(false)
    }

    @Test
    fun aHeadColdHidesAnEasyRunOverTheCap() {
        show("head cold", rule = "easy running only", next = workout(WorkoutType.EASY, 60))
        assertSuggested(false)
    }

    @Test
    fun aHeadColdKeepsAnEasyRunWithinTheCap() {
        show("head cold", rule = "easy running only", next = workout(WorkoutType.EASY, 40))
        assertSuggested(true)
    }

    @Test
    fun aFeverKeepsARestDay() {
        show("fever", rule = "no running until", next = workout(WorkoutType.REST, 0))
        assertSuggested(true)
    }
}
