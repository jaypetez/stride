package org.stride.feature.activities

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.SessionRoute
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags

/** RVP-040/041: what the run page does when it is touched. Offline, over sample data. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class RunPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val charts = ActivitySamples.detail.charts!!

    @Test
    fun `the steps that mattered come first and the rest wait behind a button`() {
        compose.setContent { StrideTheme { ExecutionCard(DEMO_EXECUTION) } }
        compose.onNodeWithText("Did you hit it?").assertIsDisplayed()
        compose.onNodeWithText("Rep 2 of 3", substring = true).assertExists()
        compose.onNodeWithText("Warm-up", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Show all 5 steps").performClick()
        compose.onNodeWithText("Warm-up", substring = true).assertExists()
        compose.onNodeWithText("Not found", substring = true).assertExists()
    }

    @Test
    fun `dragging across the charts and TalkBack's slider both pick a moment`() {
        val picked = mutableListOf<Int>()
        compose.setContent { StrideTheme { RunTraces(charts, selected = null, onSelect = { picked += it }) } }
        val lanes = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        lanes.performTouchInput { swipe(centerLeft, centerRight, durationMillis = 400) }
        assertTrue(picked.size > 5, "a drag follows the finger")
        assertEquals(picked.sorted(), picked, "left to right is forward in time")
        assertTrue(picked.all { it in charts.timeSec.indices })
        picked.clear()
        lanes.performSemanticsAction(SemanticsActions.SetProgress) { it(10f) }
        assertEquals(listOf(10), picked)
        val spoken = assertNotNull(lanes.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)).single()
        assertTrue("Pace from" in spoken && "Heart rate from" in spoken, spoken)
    }

    @Test
    fun `effort and note are saved together, and nothing entered cannot be saved`() {
        val saved = mutableListOf<Pair<Int?, String?>>()
        compose.setContent { StrideTheme { FeelForm(feel = null, onSave = { effort, note -> saved += effort to note }) } }
        compose.onNodeWithTag(RUN_FEEL_SAVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(runFeelEffortTag(7)).performClick()
        compose.onNodeWithText("7 of 10 · Hard").assertIsDisplayed()
        compose.onNodeWithTag(RUN_FEEL_NOTE_TAG).performTextInput("Windy")
        compose.onNodeWithTag(RUN_FEEL_SAVE_TAG).assertIsEnabled().performClick()
        assertEquals(listOf<Pair<Int?, String?>>(7 to "Windy"), saved)
        compose.onNodeWithTag(RUN_FEEL_REMOVE_TAG).assertDoesNotExist()
    }

    @Test
    fun `the planned session opens its page, and the coach is one tap away`() {
        assertEquals(SessionRoute("2026-10-28", 0), DEMO_SESSION.route())
        var coach = 0
        compose.setContent {
            StrideTheme { ActivityDetailScreen(ActivitySamples.detail, RunDetailActions(onAskCoach = { coach++ })) }
        }
        compose.onNodeWithTag(RUN_COACH_TAG).performClick()
        assertEquals(1, coach)
    }

    @Test
    fun `the page keeps the tags the journeys look for`() {
        compose.setContent { StrideTheme { ActivityDetailScreen(ActivitySamples.detail, RunDetailActions()) } }
        compose.onNodeWithTag(TestTags.RUN_DETAIL).assertExists()
        compose.onNodeWithTag(TestTags.RUN_LOAD).assertExists()
        compose.onNodeWithTag(TestTags.RUN_SPLITS).performScrollTo().assertIsDisplayed()
    }
}
