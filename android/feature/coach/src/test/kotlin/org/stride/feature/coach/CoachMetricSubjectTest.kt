package org.stride.feature.coach

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.MetricChangeFacts
import org.stride.core.shared.coach.MetricFacts
import org.stride.core.shared.metrics.MetricId
import org.stride.core.testing.ScreenshotDefaults

/** NAV-022: opened from a metric page, the coach names the metric and shows the facts it sends about it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class CoachMetricSubjectTest {
    @get:Rule
    val compose = createComposeRule()

    private val facts = CoachFacts(
        subject = CoachFacts.SUBJECT_METRIC,
        distanceUnit = "km",
        metric = MetricFacts(
            metric = "loadRatio",
            group = "formLoad",
            unit = "ratio",
            asOf = "2026-12-14",
            value = 1.12,
            status = "ok",
            statusWord = "In range",
            change = MetricChangeFacts(7, 0.95, 1.12, 0.17, "up")
        )
    )

    /** The old note did not name readiness: the page says what would be sent and keeps working beside the question. */
    @Test
    fun readinessIsAskedForBesideTheExplanations() {
        val events = mutableListOf<CoachEvent>()
        compose.setContent {
            StrideTheme {
                CoachScreen(
                    state = CoachUiState(loading = false, enabled = true, askNote = true, facts = facts),
                    onEvent = { events += it },
                    onBack = {}
                )
            }
        }
        compose.onNodeWithTag(COACH_NOTE_ACCEPT_TAG).performScrollTo().performClick()
        compose.onNodeWithText("Explain my fitness trend").performScrollTo().performClick()
        compose.onNodeWithText("Turn off coach and delete key").performScrollTo().performClick()
        assertEquals(listOf(CoachEvent.AcceptNote, CoachEvent.Ask, CoachEvent.Disable), events)
    }

    /** Opened from "Explain" on a metric the old note did not name: the question is the way on, not "nothing to explain". */
    @Test
    fun aMetricThatWaitsForTheRunnersYesIsNotCalledMissing() {
        compose.setContent {
            StrideTheme {
                CoachScreen(
                    state = CoachUiState(
                        loading = false,
                        enabled = true,
                        askNote = true,
                        metric = MetricId.HRV,
                        subject = CoachSubject.METRIC,
                        noData = true
                    ),
                    onEvent = {},
                    onBack = {}
                )
            }
        }
        compose.onNodeWithTag(COACH_NOTE_ACCEPT_TAG).assertExists()
        compose.onNodeWithText("Nothing to explain yet").assertDoesNotExist()
    }

    /** The chat's own question can be declined too, and the conversation it kept deleted, without agreeing first. */
    @Test
    fun theChatThatAsksAgainCanStayOff() {
        val events = mutableListOf<ChatEvent>()
        val kept = ChatTurn(id = 1, day = CHAT_TODAY, question = "q", answer = "a", kind = ReplyKind.COACH)
        compose.setContent {
            StrideTheme {
                ChatOptIn(
                    state = ChatUiState(loading = false, hasKey = true, askAgain = true, turns = listOf(kept)),
                    onEvent = { events += it },
                    onOpenExplain = {}
                )
            }
        }
        compose.onNodeWithTag("coach.history.delete").performScrollTo().performClick()
        compose.onNodeWithTag("coach.history.confirm").performClick()
        compose.onNodeWithText("Keep the chat off").performScrollTo().performClick()
        assertEquals(listOf<ChatEvent>(ChatEvent.DeleteConversation, ChatEvent.TurnOff), events)
    }

    /** Both ways to turn the chat off say that the key goes, and only when it does. */
    @Test
    fun turningTheChatOffSaysWhenItDeletesTheKey() {
        val asked = ChatUiState(loading = false, hasKey = true, askAgain = true)
        var state by mutableStateOf(asked)
        compose.setContent {
            StrideTheme {
                if (state.askAgain) {
                    ChatOptIn(state = state, onEvent = {}, onOpenExplain = {})
                } else {
                    ChatSettingsScreen(state = state, onEvent = {}, onBack = {}, onOpenExplain = {})
                }
            }
        }
        val pages = listOf(
            asked to "Keeping the chat off deletes your saved key.",
            asked.copy(askAgain = false, enabled = true) to "Turning off the chat deletes your saved key."
        )
        for ((page, line) in pages) {
            state = page.copy(offDeletesKey = true)
            compose.onNodeWithText(line).performScrollTo().assertIsDisplayed()
            state = page
            compose.onNodeWithTag("coach.keyDeleted").assertDoesNotExist()
        }
    }

    @Test
    fun theMetricChipNamesTheMetricAndTheFactsCardShowsItsNumbers() {
        val events = mutableListOf<CoachEvent>()
        compose.setContent {
            StrideTheme {
                CoachScreen(
                    state = CoachUiState(
                        loading = false,
                        enabled = true,
                        metric = MetricId.LOAD_RATIO,
                        subject = CoachSubject.METRIC,
                        facts = facts
                    ),
                    onEvent = { events += it },
                    onBack = {}
                )
            }
        }
        compose.onNodeWithTag(COACH_METRIC_CHIP_TAG).assertIsDisplayed()
        compose.onNodeWithText("About Load ratio").assertIsDisplayed()
        compose.onNodeWithText("1.12 ratio").assertExists()
        compose.onNodeWithText("In range").assertExists()
        compose.onNodeWithText("Explain this metric").performClick()
        assertEquals(listOf<CoachEvent>(CoachEvent.Ask), events)
    }
}
