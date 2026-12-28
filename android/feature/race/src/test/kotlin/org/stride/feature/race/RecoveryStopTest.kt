package org.stride.feature.race

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.today.PAUSED_FOR_NOW

/** #1227: after a race, a stop leaves no day of the recovery block to run on, and no minutes for one. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h2500dp-hdpi")
class RecoveryStopTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun assertNoRuns(stop: suspend RaceSeason.() -> Unit) {
        val hub = assertIs<RaceHub.Passed>(
            season(tmp.root) {
                marathon()
                until("2027-02-08")
                data.racePlans.update(RACE_DATE) { it.copy(outcome = RaceOutcome.FINISHED) }
                stop()
                assertTrue(data.adaptation.holdToday().stopped)
                hub()
            }
        )
        val days = assertNotNull(hub.recovery).block.days
        assertTrue(days.any { it.maxMinutes > 0 }, "the block itself still has days to run")
        runComposeUiTest {
            setContent { RaceScreen(RaceUiState(isLoading = false, hub = hub), RaceActions(), onBack = {}) }
            onNodeWithTag(RaceTags.RECOVERY).assertExists()
            onNodeWithText(PAUSED_FOR_NOW).assertExists()
            onNodeWithText("Please see a doctor or physio", substring = true).assertExists()
            onNodeWithText("longest easy run", substring = true).assertDoesNotExist()
            assertEquals(0, onAllNodes(hasContentDescription("rest days in all", substring = true)).fetchSemanticsNodes().size)
            onNodeWithTag(RaceTags.NEXT_GOAL).assertDoesNotExist()
        }
    }

    @Test
    fun aHeartSymptom() = assertNoRuns { warningSign() }

    @Test
    fun aWarningSignWithPain() = assertNoRuns {
        val today = data.clock.today().toString()
        data.adaptation.checkInPain(
            PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, since = today, note = "severe pain")
        )
    }
}
