package org.stride.feature.race

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #1252: what a stop leaves of the Fuel page. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB")
class FuelStopTest {
    @get:Rule
    val tmp = TemporaryFolder()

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
