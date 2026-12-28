package org.stride.feature.race

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import java.time.Instant
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceStopSigns

/** #1328: what to stop the race for is one tap away on race day, before the start, on the way and after the clock stopped. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h891dp-hdpi")
class RaceSignsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Every way race day could change something. */
    private val done = mutableListOf<String>()
    private val actions = RaceDayActions(
        onTick = { _, _ -> done += "tick" },
        onEdit = { _, _, _ -> done += "edit" },
        onAdd = { _, _ -> done += "add" },
        onRemove = { _, _ -> done += "remove" },
        onStartTime = { _: LocalTime -> done += "time" },
        onStart = { done += "start" },
        onUndoStart = { done += "undo" },
        onFinish = { done += "finish" }
    )

    private fun raceDay(checkIn: suspend RaceSeason.() -> Unit = {}): RaceHub.Ahead = assertIs(
        season(tmp.newFolder()) {
            marathon()
            until(RACE_DATE)
            data.racePlans.update(RACE_DATE) { it.copy(startTime = "09:30") }
            checkIn()
            hub()
        }
    )

    private fun at(hub: RaceHub.Ahead, time: String): RaceDayUiState {
        val gun = Instant.parse("${RACE_DATE}T09:30:00Z").epochSecond
        val now = Instant.parse("${RACE_DATE}T$time:00Z").epochSecond
        return RaceDayUiState(RaceUiState(isLoading = false, hub = hub), RaceClocks.at(gun, now, hub.pacing, hub.week.fuel))
    }

    private fun ComposeUiTest.open() {
        onNodeWithTag(RaceTags.DAY_SIGNS).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
    }

    @Test
    fun theSignsAreOneTapAwayAndRecordNothing() {
        val hub = raceDay()
        var state by mutableStateOf(at(hub, "08:18"))
        runComposeUiTest {
            setContent { StrideTheme { RaceDayScreen(state, actions, onBack = {}) } }
            for (time in listOf("08:18", "10:41", "19:00")) {
                state = at(hub, time)
                waitForIdle()
                // Still there at the end of the page.
                onNodeWithTag(RaceTags.DAY_SCREEN_ON).performScrollTo()
                onNodeWithTag(RaceTags.DAY_SIGNS).assertIsDisplayed()
                open()
                for (sign in RaceStopSigns.list) onNodeWithText(sign).assertExists()
                onNodeWithText("Stop and get help if you have any of these.").assertExists()
                onNodeWithText("If you have these symptoms now, call your local emergency number.").assertExists()
                onNodeWithText("If something feels seriously wrong, stop and get help, even if it is not listed.").assertExists()
                onNodeWithText("Close").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                onNodeWithTag(RaceTags.DAY_SIGN_LIST).assertDoesNotExist()
            }
        }
        assertEquals(emptyList(), done)
    }

    @Test
    fun atTheLargestTextTheButtonShowsAndEveryLineCanBeReached() {
        RuntimeEnvironment.setFontScale(2f)
        val state = at(raceDay(), "10:41")
        runComposeUiTest {
            setContent { StrideTheme { RaceDayScreen(state, actions, onBack = {}) } }
            onNodeWithTag(RaceTags.DAY_SIGNS).assertIsDisplayed()
            open()
            val more = "If something feels seriously wrong, stop and get help, even if it is not listed."
            for (line in RaceStopSigns.list + more + "Close") {
                onNodeWithText(line).performScrollTo().assertIsDisplayed()
            }
        }
    }

    /** Over a stop, or a hold that reaches race day, only that is shown: the open list goes too, and does not come back. */
    @Test
    fun aStopOrAHoldTakesTheListAway() {
        val before = at(raceDay(), "10:41")
        val stops = listOf(at(raceDay { warningSign() }, "10:41"), at(raceDay { fever() }, "10:41"))
        for (stop in stops) {
            var state by mutableStateOf(before)
            runComposeUiTest {
                setContent { StrideTheme { RaceDayScreen(state, actions, onBack = {}) } }
                open()
                onNodeWithTag(RaceTags.DAY_SIGN_LIST).assertExists()
                state = stop
                waitForIdle()
                onNodeWithTag(RaceTags.DAY_SIGN_LIST).assertDoesNotExist()
                onNodeWithTag(RaceTags.DAY_SIGNS).assertDoesNotExist()
                state = before
                waitForIdle()
                onNodeWithTag(RaceTags.DAY_SIGN_LIST).assertDoesNotExist()
                onNodeWithTag(RaceTags.DAY_SIGNS).assertExists()
            }
        }
    }
}
