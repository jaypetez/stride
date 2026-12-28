package org.stride.feature.session

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.coach.IllnessKind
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

    private fun show(screen: SessionScreenState, actions: SessionActions = SessionActions(), index: Int = 0) = compose.setContent {
        StrideTheme { SessionScreen(date = SessionSamples.DATE, index = index, state = SessionUiState(screen = screen), actions = actions) }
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

    /** #1219: a longer long run is called one, and the page says when to stop before it is run. */
    @Test
    fun aLongerLongRunSaysWhenToStop() {
        val run = SessionSamples.longerLongRun()
        assertEquals("Longer long run", run.model.detail.title)
        show(run)
        compose.onNodeWithText("Stop after 3 hours, even if you have not reached the distance.", substring = true).assertIsDisplayed()
    }

    /** RVP-022: each session of a day has its own page, before the day and on it, and marks only itself. */
    @Test
    fun aDayWithTwoSessionsHasAPageForEach() {
        for (isToday in listOf(false, true)) {
            val (first, second) = listOf(0, 1).map { SessionSamples.ofTwo(it, isToday).model }
            assertEquals("${SessionSamples.DATE}.0" to "${SessionSamples.DATE}.1", first.key to second.key)
            assertTrue(first.session.isHard && !second.session.isHard, "the morning's quality, then the easy run")
            assertEquals(listOf(isToday, isToday), listOf(first.isToday, second.isToday))
        }
        val marks = mutableListOf<String>()
        val second = SessionSamples.ofTwo(1, isToday = true)
        show(second, SessionActions(onMark = { key, _ -> marks += key }), index = 1)
        compose.onAllNodesWithText(second.model.session.title, substring = true).onFirst().assertIsDisplayed()
        compose.onNodeWithTag(DONE_TAG).performClick()
        assertEquals(listOf("${SessionSamples.DATE}.1"), marks)
    }

    /** A rest day, a day outside the plan and a session that is not there say so, and lead to the plan. */
    @Test
    fun aDayWithoutASessionSaysSoAndOpensThePlan() {
        val days = listOf(SessionSamples.REST_DATE, SessionSamples.BEFORE_PLAN, SessionSamples.AFTER_PLAN).map { SessionSamples.page(it) } +
            SessionSamples.page(SessionSamples.REST_DATE, today = SessionSamples.REST_DATE) +
            SessionSamples.page(SessionSamples.DATE, index = 5, today = SessionSamples.BEFORE_PLAN)
        days.forEach { assertIs<SessionScreenState.None>(it) }
        var shown by mutableStateOf(days.first())
        var opened = 0
        compose.setContent {
            StrideTheme {
                SessionScreen(SessionSamples.DATE, 0, SessionUiState(screen = shown), actions = SessionActions(onOpenPlan = { opened++ }))
            }
        }
        for (day in days) {
            shown = day
            compose.waitForIdle()
            compose.onNodeWithText("No session here").assertIsDisplayed()
            for (gone in listOf("session.hero", "session.coach", DONE_TAG, SKIP_TAG)) compose.onAllNodesWithTag(gone).assertCountEquals(0)
            compose.onNodeWithText("See the plan").performClick()
        }
        assertEquals(days.size, opened)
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

    /** #1271: a held race says so, and nothing says how to start it or what to eat on the way. */
    @Test
    fun aHeldRaceDoesNotSayHowToRunIt() {
        var shown by mutableStateOf(SessionSamples.race(0, IllnessKind.SYSTEMIC))
        compose.setContent {
            StrideTheme { SessionScreen(SessionSamples.RACE_DATE, 0, SessionUiState(screen = shown)) }
        }
        for (daysBefore in 0..1) {
            shown = SessionSamples.race(daysBefore, IllnessKind.SYSTEMIC)
            compose.waitForIdle()
            compose.onAllNodesWithText("Do not race while you are recovering.").assertCountEquals(1)
            // Its name once, not again struck through (#1275).
            compose.onAllNodesWithText("Race", useUnmergedTree = true).assertCountEquals(1)
            for (words in listOf("Start controlled", "run your pace", "Why this session", "Plan your fuel")) {
                compose.onAllNodesWithText(words, substring = true).assertCountEquals(0)
            }
        }
        shown = SessionSamples.race(1, null)
        compose.waitForIdle()
        for (words in listOf("Race day. Start controlled and run your pace.", "Plan your fuel")) {
            compose.onAllNodesWithText(words).assertCountEquals(1)
        }
    }

    /** As on Today: a day without the race, with no distance and no mark. */
    @Test
    fun aHeldRaceIsADayOfRest() {
        show(SessionSamples.race(0, IllnessKind.SYSTEMIC))
        compose.onNodeWithText("No racing today").assertIsDisplayed()
        compose.onAllNodesWithText("21.1", substring = true).assertCountEquals(0)
        for (gone in listOf(DONE_TAG, SKIP_TAG, CLEAR_TAG, SEND_TO_WATCH_TAG)) compose.onAllNodesWithTag(gone).assertCountEquals(0)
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

    /** #1320: cut short in a week too long ago to know more. It was run, so it is not "Planned", and its run can be taken off. */
    @Test
    fun aRunWithoutAVerdictIsARunAndCanBeUnlinked() {
        val marks = mutableListOf<PlanProgressAction>()
        show(
            SessionSamples.edit {
                it.copy(
                    status = null,
                    session = it.session.copy(done = true, runId = 7),
                    isToday = false,
                    isPast = true,
                    moveDays = emptyList(),
                    shorterMinutes = emptyList()
                )
            },
            SessionActions(onMark = { _, action -> marks += action })
        )
        compose.onNodeWithText("Run").assertIsDisplayed()
        compose.onAllNodesWithText("Planned").assertCountEquals(0)
        compose.onNodeWithTag("session.run").assertIsDisplayed()
        compose.onNodeWithTag(CLEAR_TAG).performClick()
        assertEquals(listOf(PlanProgressAction.UNLINK), marks)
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
    private fun snap(
        name: String,
        state: SessionUiState,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT,
        date: String = SessionSamples.DATE
    ) {
        for (dark in listOf(false, true)) {
            captureScreenshot(
                variantPath("src/test/screenshots/session_$name", variant, if (dark) "dark" else "light"),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { SessionScreen(date = date, index = 0, state = state) }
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

    private fun heldRace(variant: ScreenshotVariant) =
        snap("held_race", SessionUiState(screen = SessionSamples.race(0, IllnessKind.SYSTEMIC)), variant, SessionSamples.RACE_DATE)

    @Test
    fun heldRace() = heldRace(ScreenshotVariant.DEFAULT)

    @Test
    fun heldRaceFont200() = heldRace(ScreenshotVariant.FONT_200)

    @Test
    fun done() = snap("done", SessionSamples.done())

    @Test
    fun skipped() = snap("skipped", SessionSamples.edit { it.copy(status = PlanSessionStatus.SKIPPED) })

    @Test
    fun secondOfTwoToday() = snap("second_of_two", SessionSamples.ofTwo(1, isToday = true))

    @Test
    fun longRunAhead() = snap("long_ahead", SessionSamples.longRun())

    /** #1219 */
    @Test
    fun longerLongRun() = longerLongRun(ScreenshotVariant.DEFAULT)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2800dp-xxhdpi")
    fun longerLongRunFont200() = longerLongRun(ScreenshotVariant.FONT_200)

    private fun longerLongRun(variant: ScreenshotVariant) {
        val run = SessionSamples.longerLongRun()
        snap("longer_long_run", SessionUiState(screen = run), variant, run.model.date)
    }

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
