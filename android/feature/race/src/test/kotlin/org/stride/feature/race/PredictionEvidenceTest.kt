package org.stride.feature.race

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.race.RaceHub

/** The race page says plainly when its prediction rests on little evidence (#1083), to TalkBack too. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class PredictionEvidenceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun thePageSaysWhyItIsARoughGuess() {
        val hub = season(tmp.root) {
            marathon()
            muchLater()
            hub()
        }
        val prediction = assertNotNull(assertIs<RaceHub.Ahead>(hub).cockpit.prediction)
        val why = assertNotNull(prediction.evidenceText)
        assertTrue("weeks old" in why, why)
        runComposeUiTest {
            setContent { StrideTheme { PredictionRange(hub.cockpit.goal, prediction) } }
            onNodeWithContentDescription(why, substring = true).assertExists()
        }
        runComposeUiTest {
            setContent { StrideTheme { PredictionRange(hub.cockpit.goal, prediction.copy(evidenceText = null)) } }
            onAllNodesWithContentDescription("rough guess", substring = true).assertCountEquals(0)
        }
    }
}
