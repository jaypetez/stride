package org.stride.feature.today

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.watch.SEND_TO_WATCH_TAG

/** PLAN-069: Today's next workout offers "Send to watch" only when it has steps. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class TodaySendToWatchTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val withSteps = WorkoutSuggestion(
        type = WorkoutType.EASY,
        title = "Easy 45 min",
        description = "Relaxed.",
        rationale = "Recover.",
        steps = listOf(SimpleStep(StepKind.STEADY, StepIntensity.E, durationSec = 2700.0))
    )

    private fun state(next: WorkoutSuggestion): TodayUiState {
        lateinit var state: TodayUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            val content = todayContent(fx.insights.today(), fx.activities.observeActivities().first(), fx.wellness.observeLatest().first())
            state = TodayUiState(isLoading = false, content = checkNotNull(content).copy(nextWorkout = next), demoMode = true)
        }
        return state
    }

    private fun show(next: WorkoutSuggestion) {
        val s = state(next)
        compose.setContent { StrideTheme { TodayScreen(state = s, onRefresh = {}, onOpenActivity = {}) } }
    }

    @Test
    fun aNextWorkoutWithStepsCanGoToTheWatch() {
        show(withSteps)
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(SEND_TO_WATCH_TAG))
        compose.onNodeWithTag(SEND_TO_WATCH_TAG).performClick()
        compose.onNodeWithText("GARMIN/NewFiles", substring = true).assertIsDisplayed()
    }

    @Test
    fun aNextWorkoutWithoutStepsCannot() {
        show(withSteps.copy(steps = null))
        compose.onAllNodesWithTag(SEND_TO_WATCH_TAG).assertCountEquals(0)
    }
}
