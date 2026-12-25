package org.stride.feature.session

import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionSource
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath
import org.stride.core.ui.watch.SEND_TO_WATCH_TAG

@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class SessionScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(screen: SessionScreenState, actions: SessionActions = SessionActions()) = compose.setContent {
        StrideTheme { SessionScreen(date = SessionSamples.DATE, index = 0, state = SessionUiState(screen = screen), actions = actions) }
    }

    @Test
    fun todaysSessionCanBeMarkedDoneOrSkipped() {
        val marks = mutableListOf<Pair<String, PlanProgressAction>>()
        show(SessionSamples.session(), SessionActions(onMark = { key, action -> marks += key to action }))
        compose.onNodeWithTag(DONE_TAG).performClick()
        compose.onNodeWithTag(SKIP_TAG).performClick()
        val key = "${SessionSamples.DATE}.0"
        assertEquals(listOf(key to PlanProgressAction.DONE, key to PlanProgressAction.SKIPPED), marks)
    }

    /** PLAN-069: a session with steps goes to the watch, on the page Today opens. */
    @Test
    fun aSessionWithStepsCanGoToTheWatch() {
        show(SessionSamples.session())
        compose.onNodeWithTag(SEND_TO_WATCH_TAG).performClick()
        compose.onNodeWithText("GARMIN/NewFiles", substring = true).assertIsDisplayed()
    }

    @Test
    fun aSessionWithoutStepsCannot() {
        show(SessionSamples.session { it.copy(steps = null) })
        compose.onAllNodesWithTag(SEND_TO_WATCH_TAG).assertCountEquals(0)
    }

    @Test
    fun aDoneSessionLinksItsRun() {
        val runs = mutableListOf<Long>()
        show(SessionSamples.done(), SessionActions(onOpenRun = { runs += it }))
        compose.onNodeWithTag("session.run").performClick()
        assertEquals(listOf(7L), runs)
        for (gone in listOf(DONE_TAG, SKIP_TAG, SEND_TO_WATCH_TAG)) compose.onAllNodesWithTag(gone).assertCountEquals(0)
        compose.onNodeWithTag(CLEAR_TAG).assertIsDisplayed()
    }

    @Test
    fun aSuggestionHasNoMarks() {
        show(
            SessionSamples.edit {
                it.copy(source = SessionSource.SUGGESTION, key = null, moveDays = emptyList(), shorterMinutes = emptyList())
            }
        )
        for (gone in listOf(DONE_TAG, SKIP_TAG, CLEAR_TAG)) compose.onAllNodesWithTag(gone).assertCountEquals(0)
    }

    /** The safety stop: the message, and no session, step, mark, watch file or coach. */
    @Test
    fun aStopShowsNothingElse() {
        show(SessionScreenState.Halted(listOf("Stop and see a clinician first.")))
        compose.onNodeWithText("Stop and see a clinician first.").assertIsDisplayed()
        val gone = listOf("session.hero", "session.steps", "session.why", "session.heat", "session.coach") +
            listOf(DONE_TAG, SKIP_TAG, SEND_TO_WATCH_TAG)
        gone.forEach { compose.onAllNodesWithTag(it).assertCountEquals(0) }
    }

    @Test
    fun heatOnlyEverSlowsThePace() {
        show(SessionSamples.session())
        compose.onNodeWithTag(SESSION_PAGE_TAG).performScrollToNode(hasTestTag("session.heat"))
        compose.onNodeWithTag(TEMP_TAG).performTextInput("26")
        compose.onNodeWithTag(DEW_TAG).performTextInput("18")
        compose.onNodeWithText("Slower in the heat").assertIsDisplayed()
        compose.onNodeWithText("becomes", substring = true).assertIsDisplayed()
    }
}

/** The session page in each of its states. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h1900dp-xxhdpi")
class SessionScreenshotTest {
    private fun snap(name: String, state: SessionUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) {
        for (dark in listOf(false, true)) {
            captureScreenshot(
                variantPath("src/test/screenshots/session_$name", variant, if (dark) "dark" else "light"),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { SessionScreen(date = SessionSamples.DATE, index = 0, state = state) }
            }
        }
    }

    private fun snap(name: String, screen: SessionScreenState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap(name, SessionUiState(screen = screen), variant)

    @Test
    fun today() = snap("today", SessionSamples.session())

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2800dp-xxhdpi")
    fun todayFont200() = snap("today", SessionSamples.session(), ScreenshotVariant.FONT_200)

    @Test
    fun todayRtl() = snap("today", SessionSamples.session(), ScreenshotVariant.RTL)

    @Test
    fun changed() = snap("changed", SessionSamples.changed())

    @Test
    fun held() = snap("held", SessionSamples.held())

    @Test
    fun done() = snap("done", SessionSamples.done())

    @Test
    fun skipped() = snap("skipped", SessionSamples.edit { it.copy(status = PlanSessionStatus.SKIPPED) })

    @Test
    fun longRunAhead() = snap("long_ahead", SessionSamples.longRun())

    private fun sheet(name: String, edit: SessionEditState) {
        for (dark in listOf(false, true)) {
            val path = "src/test/screenshots/session_edit_${name}_${if (dark) "dark" else "light"}.png"
            captureScreenshot(path, accessibilityChecks = !dark) {
                StrideTheme(darkTheme = dark) {
                    Surface { SessionEditContent(edit, SessionSamples.session().model, SessionEditActions()) }
                }
            }
        }
    }

    @Test
    fun move() = sheet("move", SessionEditState(SessionEditKind.MOVE))

    @Test
    fun shorten() = sheet("shorten", SessionEditState(SessionEditKind.SHORTEN))

    @Test
    fun previewOfAnAdjustedMove() = sheet("adjusted", SessionEditState(SessionEditKind.MOVE, preview = SessionSamples.adjusted))

    @Test
    fun previewAfterThePlanChanged() =
        sheet("plan_changed", SessionEditState(SessionEditKind.MOVE, preview = SessionSamples.adjusted, planChanged = true))

    @Test
    fun previewOfARefusedMove() = sheet("refused", SessionEditState(SessionEditKind.MOVE, preview = SessionSamples.refused))

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun halted() = snap("halted", SessionScreenState.Halted(listOf("Stop exercising and seek medical advice.")))

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun none() = snap("none", SessionScreenState.None(SessionSamples.DATE))

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun loading() = snap("loading", SessionUiState())

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun error() = snap("error", SessionUiState(loadFailed = true))
}
