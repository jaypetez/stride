package org.stride.feature.plan

import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.Format
import org.stride.core.ui.checkin.CheckInContent
import org.stride.core.ui.checkin.CheckInState

/** PLAN-064: TalkBack labels, 48 dp targets and the actions of the adaptive plan screen and the check-in. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class PlanAdaptScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val state = PlanUiState(
        isLoading = false,
        today = AdaptSamples.TODAY,
        plan = AdaptSamples.plan,
        currentWeekIndex = 2,
        form = PlanForm(distance = RaceDistance.HALF, raceDate = LocalDate.parse("2027-01-24")),
        earliestRaceDate = LocalDate.parse("2026-11-08"),
        progress = AdaptSamples.progress,
        adaptation = AdaptSamples.adaptation
    )

    @Test
    fun everyStatusIsAWordAndEverySessionHasNamedActions() {
        val marks = mutableListOf<Pair<String, PlanProgressAction>>()
        var replans = 0
        var undos = 0
        var checkIns = 0
        compose.setContent {
            StrideTheme {
                PlanScreen(
                    state = state,
                    actions = PlanActions(
                        onMark = { k, a -> marks += k to a },
                        onReplan = { replans++ },
                        onUndo = { undos++ },
                        onCheckInOpen = { if (it) checkIns++ }
                    )
                )
            }
        }
        // The banner: what changed and why, the change waiting for tomorrow, and its three actions.
        compose.onNodeWithText("Adapted after a break", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Tomorrow: ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Re-plan now").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Undo").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("How do you feel?").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf(1, 1, 1), listOf(replans, undos, checkIns))

        // Each status is a word (the glyph only repeats it).
        for (word in listOf("Done", "Partly done", "Missed", "Skipped")) {
            compose.onAllNodesWithText(word).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty(), "no \"$word\" mark") }
        }

        // The first completed session's actions: a 48 dp button TalkBack names with the session and its day.
        val done = AdaptSamples.progress.entries.first()
        val title = AdaptSamples.plan.weeks.flatMap { it.days }.first { it.date == done.date }.sessions[done.index].title
        compose.onNodeWithContentDescription("Actions for $title on ${Format.day(done.date)}")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithText("Unlink the run").assertIsDisplayed()
        compose.onNodeWithText("Mark skipped").performClick()
        assertEquals(listOf(done.key to PlanProgressAction.SKIPPED), marks)
    }

    @Test
    fun aPendingSessionCannotBeUnlinked() {
        compose.setContent { StrideTheme { PlanScreen(state = state, actions = PlanActions()) } }
        val pending = AdaptSamples.plan.weeks.flatMap { it.days }
            .first { d -> d.date!! > AdaptSamples.TODAY && d.sessions.any { it.type != WorkoutType.REST } }
        val title = pending.sessions.first { it.type != WorkoutType.REST }.title
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Pending"))
        compose.onNodeWithContentDescription("Actions for $title on ${Format.day(pending.date!!)}").performClick()
        compose.onNodeWithText("Mark done").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Unlink the run").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theCheckInIsOneRadioGroupWith48dpRows() {
        var picked: CheckInSymptom? = null
        compose.setContent {
            StrideTheme { Surface { CheckInContent(state = CheckInState(open = true), onCheckIn = { picked = it }, onClose = {}) } }
        }
        compose.onNodeWithText("Head cold", substring = true).assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        compose.onNodeWithText("Check in").performClick()
        assertEquals(CheckInSymptom.ABOVE_NECK, picked)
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
        compose.setContent {
            StrideTheme {
                Surface {
                    CheckInContent(
                        state = CheckInState(open = true, selected = CheckInSymptom.CARDIAC, outcome = stop),
                        onCheckIn = {},
                        onClose = { closed = true }
                    )
                }
            }
        }
        compose.onNodeWithText("Stop and see a clinician").assertIsDisplayed()
        compose.onNodeWithText("No return-to-running plan", substring = true).assertIsDisplayed()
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
}
