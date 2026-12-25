package org.stride.feature.coach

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
                    state = CoachUiState(loading = false, enabled = true, askReadiness = true, facts = facts),
                    onEvent = { events += it },
                    onBack = {}
                )
            }
        }
        compose.onNodeWithTag(COACH_READINESS_ACCEPT_TAG).performScrollTo().performClick()
        compose.onNodeWithText("Explain my fitness trend").performScrollTo().performClick()
        assertEquals(listOf(CoachEvent.AcceptReadiness, CoachEvent.Ask), events)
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
                        askReadiness = true,
                        metric = MetricId.HRV,
                        subject = CoachSubject.METRIC,
                        noData = true
                    ),
                    onEvent = {},
                    onBack = {}
                )
            }
        }
        compose.onNodeWithTag(COACH_READINESS_ACCEPT_TAG).assertExists()
        compose.onNodeWithText("Nothing to explain yet").assertDoesNotExist()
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
