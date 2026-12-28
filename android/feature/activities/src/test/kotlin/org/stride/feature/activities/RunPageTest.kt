package org.stride.feature.activities

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.sync.DetailsRetry
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.SportType
import org.stride.core.navigation.SessionRoute
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.plan.StepStatus
import org.stride.core.shared.fuel.RunFuel
import org.stride.core.shared.today.RunNoteNotice
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.signQuestion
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
    fun `a run that could not be compared says so and never that it failed`() {
        compose.setContent {
            StrideTheme {
                Column {
                    ExecutionCard(TOTALS_EXECUTION)
                    ExecutionCard(GAP_EXECUTION)
                }
            }
        }
        compose.onAllNodesWithText("Could not compare", substring = true).assertCountEquals(4)
        for (word in listOf("Not found", "Cut short", "fail", "missed")) {
            compose.onAllNodesWithText(word, substring = true, ignoreCase = true).assertCountEquals(0)
        }
        assertNotEquals(StepStatus.NOT_FOUND.text, StepStatus.COULD_NOT_COMPARE.text)
    }

    @Test
    fun `planned fuel is logged in two taps, and then shown`() {
        val saved = mutableListOf<Pair<StomachComfort, Double>>()
        var fuel by mutableStateOf(RunFuel(logged = null, draft = FUEL_DRAFT))
        var opened = 0
        compose.setContent {
            StrideTheme {
                RunFuelCard(
                    fuel = fuel,
                    onLog = { comfort, taken ->
                        saved += comfort to taken
                        fuel = RunFuel(FUEL_DRAFT.toEntry(comfort, taken), draft = null)
                    },
                    onOpenFuel = { opened++ }
                )
            }
        }
        compose.onNodeWithText("60 g planned").assertIsDisplayed()
        compose.onNodeWithTag(RUN_FUEL_LOG_TAG).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag(runFuelComfortTag(StomachComfort.MILD)).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf(StomachComfort.MILD to 60.0), saved)
        compose.onNodeWithText("60 g of carbs. Your stomach: A bit off.").assertIsDisplayed()
        compose.onNodeWithTag(RUN_FUEL_OPEN_TAG).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `another amount can be typed, and is asked for when nothing was planned`() {
        val saved = mutableListOf<Double>()
        compose.setContent {
            StrideTheme {
                RunFuelCard(RunFuel(null, FUEL_DRAFT.copy(plannedG = 0.0)), onLog = { _, taken -> saved += taken }, onOpenFuel = {})
            }
        }
        compose.onNodeWithTag(RUN_FUEL_LOG_TAG).performClick()
        val fine = compose.onNodeWithTag(runFuelComfortTag(StomachComfort.GOOD))
        fine.assertIsNotEnabled()
        compose.onNodeWithTag(RUN_FUEL_AMOUNT_TAG).performTextInput("45 g")
        fine.assertIsEnabled().performClick()
        assertEquals(listOf(45.0), saved)
    }

    /** #1252: while a check-in holds the race, what was planned for the run is not shown and not logged without being typed. */
    @Test
    fun `a planned amount that is hidden is asked for`() {
        val saved = mutableListOf<Double>()
        compose.setContent {
            StrideTheme {
                RunFuelCard(RunFuel(null, FUEL_DRAFT.copy(plannedHidden = true)), onLog = { _, taken -> saved += taken }, onOpenFuel = {})
            }
        }
        compose.onNodeWithText("60 g", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(RUN_FUEL_LOG_TAG).performClick()
        compose.onNodeWithText("60", substring = true).assertDoesNotExist()
        val fine = compose.onNodeWithTag(runFuelComfortTag(StomachComfort.GOOD))
        fine.assertIsNotEnabled()
        compose.onNodeWithTag(RUN_FUEL_AMOUNT_TAG).performTextInput("20")
        fine.assertIsEnabled().performClick()
        assertEquals(listOf(20.0), saved)
    }

    @Test
    fun `a run with nothing to log has no fuel card`() {
        compose.setContent { StrideTheme { RunFuelCard(RunFuel(null, null), onLog = { _, _ -> }, onOpenFuel = {}) } }
        compose.onNodeWithTag(RUN_FUEL_TAG).assertDoesNotExist()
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

    /** #1313: with the emergency line, and one way on. */
    @Test
    fun `an older run's note leads to the check-in and a stop to Today`() {
        val opened = mutableListOf<String>()
        val actions = RunDetailActions(
            onCloseFeel = { opened += "close" },
            onOpenToday = { opened += "today" },
            onOpenCheckIn = { opened += "check-in" }
        )
        var state by mutableStateOf(FeelState(notice = RunNoteNotice.OLDER))
        compose.setContent { StrideTheme { RunNoteContent(state, actions) } }
        compose.onNodeWithText("call your local emergency number", substring = true).assertExists()
        compose.onNodeWithText("your training does not change", substring = true).assertExists()
        compose.onNodeWithTag(RUN_NOTE_ACTION_TAG).assertHeightIsAtLeast(48.dp).assertTextContains("Open the check-in").performClick()
        state = FeelState(notice = RunNoteNotice.STOPPED)
        compose.onNodeWithText("call your local emergency number", substring = true).assertExists()
        compose.onNodeWithTag(RUN_NOTE_ACTION_TAG).assertTextContains("Open Today").performClick()
        assertEquals(listOf("close", "check-in", "close", "today"), opened)
    }

    /** #1322: under the question and with the notice; an older run's note stopped nothing. */
    @Test
    fun `a stop that is not saved says so`() {
        val asking = signQuestion("I fainted", SignSource.NOTE)
        var tries = 0
        var state by mutableStateOf(FeelState(asking = asking, stopUnsaved = true))
        compose.setContent { StrideTheme { RunNoteContent(state, RunDetailActions(onSaveStop = { tries++ })) } }
        val unsaved = compose.onNodeWithTag(TestTags.CHECK_IN_UNSAVED, useUnmergedTree = true)
        unsaved.assertTextContains("not saved yet", substring = true)
        compose.onNodeWithTag(TestTags.CHECK_IN_SAVE).performScrollTo().performClick()
        state = FeelState(notice = RunNoteNotice.STOPPED, stopUnsaved = true)
        unsaved.assertTextContains("If you close Stride now, it is lost", substring = true)
        compose.onAllNodesWithText("check in again", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.onNodeWithTag(TestTags.CHECK_IN_SAVE).performScrollTo().performClick()
        assertEquals(2, tries)
        for (other in listOf(
            FeelState(asking = asking),
            FeelState(notice = RunNoteNotice.STOPPED),
            FeelState(notice = RunNoteNotice.OLDER, stopUnsaved = true)
        )) {
            state = other
            unsaved.assertDoesNotExist()
            compose.onNodeWithTag(TestTags.CHECK_IN_SAVE).assertDoesNotExist()
        }
    }

    @Test
    fun `a note that could not be saved is there to try again`() {
        val saved = mutableListOf<Pair<Int?, String?>>()
        val state = FeelState(unsaved = FeelDraft(7, "Windy"))
        compose.setContent { StrideTheme { FeelCard(null, { effort, note -> saved += effort to note }, state = state) } }
        compose.onNodeWithTag(RUN_FEEL_FAILED_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(RUN_FEEL_TAG).performClick()
        compose.onNodeWithText("Windy").assertExists()
        compose.onNodeWithTag(RUN_FEEL_SAVE_TAG).performClick()
        assertEquals(listOf<Pair<Int?, String?>>(7 to "Windy"), saved)
    }

    @Test
    fun `one tap changes the shoes of a run`() {
        val chosen = mutableListOf<ShoeChoice>()
        var shoe by mutableStateOf(demoShoes(picked = false))
        compose.setContent {
            StrideTheme {
                Column {
                    RunShoeCard(shoe, isRun = true, onChoose = {})
                    RunShoeChoices(shoe, isRun = true, onChoose = { chosen += it })
                }
            }
        }
        compose.onNodeWithTag(RUN_SHOE_TAG).assertTextContains("655 km", substring = true)
        val options = compose.onAllNodesWithTag(RUN_SHOE_OPTION_TAG)
        options[0].assertIsSelected()
        compose.onNodeWithTag(RUN_SHOE_DEFAULT_TAG).assertDoesNotExist()
        options[1].assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag(RUN_SHOE_NONE_TAG).performClick()
        shoe = shoe.copy(shoe = null, picked = true)
        compose.onNodeWithTag(RUN_SHOE_TAG).assertTextContains("None chosen")
        compose.onNodeWithTag(RUN_SHOE_NONE_TAG).assertIsSelected()
        compose.onNodeWithTag(RUN_SHOE_DEFAULT_TAG).performClick()
        assertEquals(listOf(ShoeChoice.Pick("b"), ShoeChoice.Pick(null), ShoeChoice.Default), chosen)
    }

    @Test
    fun `a walk is not asked about running, nor offered a default it never gets`() {
        val detail = ActivitySamples.detail.detail!!
        val walk = ActivitySamples.detail.copy(
            detail = detail.copy(activity = detail.activity.copy(sport = SportType.WALK)),
            shoe = demoShoes(picked = true)
        )
        compose.setContent { StrideTheme { ActivityDetailScreen(walk, RunDetailActions()) } }
        compose.onNodeWithTag(RUN_SHOE_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(RUN_SHOE_NONE_TAG).assertExists()
        compose.onNodeWithText("Which shoes did you wear?").assertExists()
        compose.onNodeWithTag(RUN_SHOE_DEFAULT_TAG).assertDoesNotExist()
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

    @Test
    fun `missing details offer a retry that says how it went`() {
        var retries = 0
        var missing by mutableStateOf(MissingDetails())
        compose.setContent {
            StrideTheme {
                ActivityDetailScreen(ActivitySamples.detail.copy(missing = missing), RunDetailActions(onRetryDetails = { retries++ }))
            }
        }
        compose.onNodeWithTag(RUN_MISSING_RETRY_TAG).performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, retries)
        missing = MissingDetails(loading = true)
        compose.onNodeWithTag(RUN_MISSING_RETRY_TAG).assertIsNotEnabled()
        missing = MissingDetails(failed = DetailsRetry.OFFLINE)
        compose.onNodeWithText("Stride couldn't reach Garmin. Check your connection.").assertExists()
    }
}
