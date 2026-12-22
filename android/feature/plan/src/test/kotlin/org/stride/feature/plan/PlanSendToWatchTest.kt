package org.stride.feature.plan

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.Format
import org.stride.core.ui.watch.SEND_TO_WATCH_SHARE_TAG
import org.stride.core.ui.watch.SEND_TO_WATCH_TAG
import org.stride.core.ui.watch.workoutShare

/** PLAN-069: a plan session with steps can be sent to the watch from its actions; one without steps cannot. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
class PlanSendToWatchTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun forgetFileProviderRoots() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private val tempo = WorkoutSuggestion(
        type = WorkoutType.THRESHOLD,
        title = "Tempo 20 min T",
        description = "",
        rationale = "",
        steps = listOf(SimpleStep(StepKind.WORK, StepIntensity.T, durationSec = 1200.0, paceRange = StepPaceRange(250.0, 256.0)))
    )
    private val easy = tempo.copy(type = WorkoutType.EASY, title = "Easy 40 min", steps = null)
    private val date = "2026-07-14"

    private fun show(session: WorkoutSuggestion) {
        compose.setContent {
            StrideTheme {
                Surface {
                    DayLane(
                        weekNumber = 1,
                        day = PlanDay(day = 2, date = date, sessions = listOf(session)),
                        isToday = false,
                        visuals = null
                    )
                }
            }
        }
    }

    @Test
    fun aSessionWithStepsSendsItsFitFile() {
        show(tempo)
        compose.onNodeWithContentDescription("Actions for ${tempo.title} on ${Format.day(date)}").performClick()
        compose.onNodeWithTag(SEND_TO_WATCH_TAG).performClick()
        compose.onNodeWithText("GARMIN/NewFiles", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(SEND_TO_WATCH_SHARE_TAG).performClick()
        val failure = "The file couldn’t be shared"
        compose.waitUntil(5_000) {
            shadowOf(compose.activity).peekNextStartedActivity() != null ||
                compose.onAllNodesWithText(failure, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText(failure, substring = true).assertCountEquals(0)
        val chooser = assertNotNull(shadowOf(compose.activity).nextStartedActivity)

        @Suppress("DEPRECATION")
        val send = assertNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals("application/vnd.ant.fit", send.type)
    }

    @Test
    fun theFileProviderSharesThePlanSession() {
        val chooser = assertNotNull(workoutShare(compose.activity, tempo, date, "Send"))

        @Suppress("DEPRECATION")
        val send = assertNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals("application/vnd.ant.fit", send.type)
    }

    @Test
    fun aSessionWithoutStepsHasNoSendToWatch() {
        show(easy)
        // No progress actions are wired here, so a session without a workout has no actions at all.
        compose.onAllNodesWithContentDescription("Actions for ${easy.title} on ${Format.day(date)}").assertCountEquals(0)
        compose.onAllNodesWithTag(SEND_TO_WATCH_TAG).assertCountEquals(0)
    }
}
