package org.stride.feature.race

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #1252: what a check-in leaves of fuelling, on the Fuel page and on a run's own page. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB")
class FuelHoldTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun aHeldRaceHidesWhatWasPlannedForARunToLog() = season(tmp.root) {
        marathon()
        products()
        until("2027-01-28")
        val planned = assertNotNull(data.fuelHub.observe().first().draft, "no long run to log")
        assertTrue(planned.plannedG > 0)
        assertEquals(planned, data.fuelHub.observeRun(planned.run.activityId).first().draft)
        fever()
        assertEquals(true, data.fuelHub.observe().first().hold?.coversRace)
        assertEquals(planned.copy(plannedHidden = true), data.fuelHub.observeRun(planned.run.activityId).first().draft)
    }

    /** What is said to be kept is there: a race. */
    @Test
    fun aStopSpeaksOfTheRaceOnlyWithOne() {
        for (withRace in listOf(true, false)) {
            val hub = season(tmp.newFolder()) {
                if (withRace) marathon()
                warningSign()
                data.fuelHub.observe().first()
            }
            assertEquals(withRace, hub.hasRace)
            runComposeUiTest {
                setContent { FuelScreen(FuelUiState(isLoading = false, hub = hub), FuelActions(), onBack = {}) }
                onNodeWithTag(RaceTags.STOP).assertExists()
                val kept = onNodeWithText("Everything you set up for your race is kept.")
                if (withRace) kept.assertExists() else kept.assertDoesNotExist()
            }
        }
    }
}
