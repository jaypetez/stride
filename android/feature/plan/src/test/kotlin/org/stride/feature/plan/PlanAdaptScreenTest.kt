package org.stride.feature.plan

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.shared.plan.SessionState
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.Format
import org.stride.core.ui.TestTags

/** PLAN-064: TalkBack labels, 48 dp targets and the actions of the adaptive plan screen (the check-in sheet is tested in core:ui). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class PlanAdaptScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val state = screenState(AdaptSamples.plan, AdaptSamples.TODAY, AdaptSamples.progress, AdaptSamples.adaptation)

    private fun show(actions: PlanActions, state: PlanUiState = this.state) = compose.setContent {
        StrideTheme {
            PlanScreen(
                state = state,
                paces = pacesFor(AdaptSamples.plan, AdaptSamples.TODAY),
                actions = actions,
                paceActions = PaceActions()
            )
        }
    }

    @Test
    fun everyStatusIsAWordAndEverySessionHasNamedActions() {
        val marks = mutableListOf<Pair<String, PlanProgressAction>>()
        var replans = 0
        var undos = 0
        var checkIns = 0
        show(
            PlanActions(
                onMark = { k, a -> marks += k to a },
                onReplan = { replans++ },
                onUndo = { undos++ },
                onCheckInOpen = { if (it) checkIns++ }
            )
        )
        // The notice: what changed and why, and the change waiting for tomorrow, each with its undo in reach.
        compose.onNodeWithText("Made easier after your break").assertIsDisplayed()
        compose.onNodeWithText("Tomorrow: ", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("plan.notice.undo").assertHeightIsAtLeast(48.dp).performClick()
        for (tag in listOf(TestTags.PLAN_REPLAN, TestTags.PLAN_UNDO, TestTags.PLAN_CHECK_IN)) {
            compose.onNodeWithTag(tag).performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(listOf(1, 2, 1), listOf(replans, undos, checkIns))

        // Each status is a word (the glyph only repeats it).
        for (word in listOf("Done", "Partly done", "Missed", "Skipped")) {
            compose.onAllNodesWithText(word).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty(), "no \"$word\" mark") }
        }

        // The first completed session's actions: a 48 dp button TalkBack names with the session and its day.
        val done = AdaptSamples.progress.entries.first()
        compose.onNodeWithContentDescription("Actions for ${title(done.key)} on ${Format.day(done.date)}")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithText("Not this run").assertIsDisplayed()
        compose.onNodeWithText("Skip it").performClick()
        assertEquals(listOf(done.key to PlanProgressAction.SKIPPED), marks)
    }

    private fun title(key: String) = state.weeks.flatMap { it.days }.flatMap { it.sessions }.first { it.key == key }.title

    @Test
    fun aPendingSessionCannotBeUnlinked() {
        show(PlanActions())
        val pending = state.weeks.flatMap { it.days }.flatMap { it.sessions }
            .first { it.key > AdaptSamples.TODAY && it.state == SessionState.PLANNED }
        val date = pending.key.substringBefore('.')
        compose.onNodeWithContentDescription("Actions for ${pending.title} on ${Format.day(date)}").performScrollTo().performClick()
        compose.onNodeWithText("Mark done").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Not this run").fetchSemanticsNodes().isEmpty())
    }

    /** Before a sync a past session has no status: it is not "Planned" any more, and the runner can say what happened. */
    @Test
    fun aPastSessionWithoutARunIsNotMatchedYetUntilTheSyncDecides() {
        val marks = mutableListOf<Pair<String, PlanProgressAction>>()
        val unsynced = screenState(AdaptSamples.plan, AdaptSamples.TODAY)
        show(PlanActions(onMark = { k, a -> marks += k to a }), unsynced)
        val runs = unsynced.weeks.first { it.isCurrent }.days.flatMap { d -> d.sessions.map { d to it } }
            .filter { it.second.state == SessionState.PLANNED }
        val past = runs.filter { it.first.isPast }
        assertTrue(past.isNotEmpty() && past.size < runs.size, "the week needs past sessions and sessions to come")
        assertEquals(past.size, compose.onAllNodesWithText("Not matched yet").fetchSemanticsNodes().size)
        assertEquals(runs.size - past.size, compose.onAllNodesWithText("Planned").fetchSemanticsNodes().size)

        val (day, session) = past.first()
        val menu = "Actions for ${session.title} on ${Format.day(day.date)}"
        for (choice in listOf("Mark done", "Skip it")) {
            compose.onNodeWithContentDescription(menu).performScrollTo().performClick()
            compose.onNodeWithText(choice).performClick()
        }
        assertEquals(listOf(session.key to PlanProgressAction.DONE, session.key to PlanProgressAction.SKIPPED), marks)
    }

    /** An old change is not shown first and offers no Undo, neither on a notice nor among the changes. */
    @Test
    fun anOldChangeLeavesTheWeek() {
        show(PlanActions(), screenState(AdaptSamples.plan, "2026-12-25", adaptation = AdaptSamples.settled))
        compose.onNodeWithTag("plan.notice").assertDoesNotExist()
        compose.onNodeWithText("Made easier after your break").assertDoesNotExist()
        compose.onNodeWithTag(TestTags.PLAN_UNDO).assertDoesNotExist()
        compose.onNodeWithTag("plan.segment.season").performClick()
        compose.onNodeWithTag("plan.season").performScrollToNode(hasTestTag("plan.history"))
        compose.onNodeWithText("Made easier after your break").assertIsDisplayed()
    }

    @Test
    fun aSyncedPastSessionSaysMissed() {
        show(PlanActions())
        assertEquals(1, compose.onAllNodesWithText("Missed").fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodesWithText("Not matched yet").fetchSemanticsNodes().isEmpty())
    }

    /** #1320: a run cut short in a week nothing is known of any more has no mark, not even "Not matched yet". */
    @Test
    fun aRunOfAWeekLongAgoHasNoMark() {
        val done = AdaptSamples.progress.entries.map {
            if (it.status == PlanSessionStatus.PARTIAL) it.copy(activityId = "7", unmarked = true) else it
        }
        val marks = mutableListOf<Pair<String, PlanProgressAction>>()
        val screen = screenState(AdaptSamples.plan, AdaptSamples.TODAY, AdaptSamples.progress.copy(entries = done))
        show(PlanActions(onMark = { k, a -> marks += k to a }), screen)
        for (word in listOf("Partly done", "Not matched yet")) {
            assertTrue(compose.onAllNodesWithText(word).fetchSemanticsNodes().isEmpty(), word)
        }
        assertEquals(1, compose.onAllNodesWithText("Done").fetchSemanticsNodes().size)
        // The run may be the wrong one all the same.
        val old = done.first { it.unmarked }
        compose.onNodeWithTag(TestTags.sessionActions(old.date)).performScrollTo().performClick()
        compose.onNodeWithText("Not this run").performClick()
        assertEquals(listOf(old.key to PlanProgressAction.UNLINK), marks)
    }

    /** A rebuild does not keep moved runs, so it asks first when there are some. */
    @Test
    fun rebuildingAsksFirstWhenRunsWereMoved() {
        var replans = 0
        val moved = state.copy(adaptation = AdaptSamples.adaptation.copy(movedDays = listOf("2026-11-25")))
        compose.setContent {
            StrideTheme {
                PlanScreen(
                    state = moved,
                    paces = pacesFor(AdaptSamples.plan, AdaptSamples.TODAY),
                    actions = PlanActions(onReplan = { replans++ }),
                    paceActions = PaceActions()
                )
            }
        }
        compose.onNodeWithTag(TestTags.PLAN_REPLAN).performScrollTo().performClick()
        assertEquals(0, replans)
        compose.onNodeWithText("The runs you moved go back", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("plan.replan.confirm").performClick()
        assertEquals(1, replans)
    }

    @Test
    fun aRowOpensItsSessionAndTheArrowsTurnTheWeek() {
        val opened = mutableListOf<Pair<String, Int>>()
        show(PlanActions(onOpenSession = { d, i -> opened += d to i }))
        val done = AdaptSamples.progress.entries.first()
        compose.onNodeWithTag("plan.session.${done.key}").performScrollTo().performClick()
        assertEquals(listOf(done.date to done.index), opened)

        compose.onNodeWithTag(TestTags.planWeek(3)).assertIsDisplayed()
        compose.onNodeWithTag("plan.week.next").performClick()
        compose.onNodeWithTag(TestTags.planWeek(4)).assertIsDisplayed()
        compose.onNodeWithTag("plan.week.previous").performClick()
        compose.onNodeWithTag("plan.hero").performTouchInput { swipeLeft() }
        compose.onNodeWithTag(TestTags.planWeek(4)).assertIsDisplayed()
    }

    @Test
    fun aWeekOfTheSeasonOpens() {
        show(PlanActions())
        compose.onNodeWithTag("plan.segment.season").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("plan.season.week.7"))
        compose.onNodeWithTag("plan.season.week.7").performClick()
        compose.onNodeWithTag(TestTags.planWeek(7)).assertIsDisplayed()
    }
}
