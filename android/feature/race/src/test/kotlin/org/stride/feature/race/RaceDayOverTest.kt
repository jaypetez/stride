package org.stride.feature.race

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.shared.race.RaceClock
import org.stride.core.shared.race.RaceClockPhase
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceHub

/** Race day long after the start: the race can still be finished, and one tap never replaces the real start. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h1500dp-hdpi")
class RaceDayOverTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val gun = Instant.parse("${RACE_DATE}T09:30:00Z")

    @Test
    fun afterTwiceTheTargetTheRaceCanStillBeFinished() {
        val hub = assertIs<RaceHub.Ahead>(
            season(tmp.root) {
                marathon()
                until(RACE_DATE)
                data.racePlans.update(RACE_DATE) { it.copy(startedAt = gun.toString()) }
                hub()
            }
        )
        val late = RaceClocks.at(gun.epochSecond, gun.epochSecond + 9 * 3_600, hub.pacing, hub.week.fuel)
        assertEquals(RaceClockPhase.OVER, late.phase)
        var clock by mutableStateOf<RaceClock>(late)
        var finished = 0
        var started = 0
        runComposeUiTest {
            setContent {
                RaceDayScreen(
                    RaceDayUiState(RaceUiState(isLoading = false, hub = hub), clock),
                    RaceDayActions(onFinish = { finished++ }, onStart = { started++ }),
                    onBack = {}
                )
            }
            onAllNodesWithTag(RaceTags.DAY_START).fetchSemanticsNodes().let { assertEquals(0, it.size, "no new start") }
            onNodeWithTag(RaceTags.DAY_CORRECT).assertExists()
            onAllNodesWithTag(RaceTags.DAY_FINISH).onFirst().performSemanticsAction(SemanticsActions.OnClick)
            assertEquals(1 to 0, finished to started)
            // Before the start it is the start that is offered, as ever.
            clock = RaceClocks.at(gun.epochSecond, gun.epochSecond - 60, hub.pacing, hub.week.fuel)
            waitForIdle()
            onNodeWithTag(RaceTags.DAY_START).assertExists()
            onNodeWithTag(RaceTags.DAY_FINISH).assertDoesNotExist()
        }
    }
}
