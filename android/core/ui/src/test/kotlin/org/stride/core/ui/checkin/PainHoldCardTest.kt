package org.stride.core.ui.checkin

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.PainHold
import org.stride.core.ui.TestTags

/** What the card for a kept pain answer says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
class PainHoldCardTest {
    @get:Rule
    val compose = createComposeRule()

    private fun hold(phase: CheckInPhase, restUntil: String?, until: String?) = PainHold(
        phase = phase,
        answeredOn = "2026-12-24",
        restUntil = restUntil,
        until = until,
        recheckOn = "2026-12-25",
        recheckDue = false,
        inPlan = false,
        canApply = true
    )

    /** #1322: as the illness card. */
    @Test
    fun anAnswerThatIsNotSavedSaysSoAndCanBeSaved() {
        var saved = 0
        val stop = hold(CheckInPhase.STOPPED, null, null)
        compose.setContent {
            StrideTheme {
                Surface { Column { PainHoldCard(stop, unreadable = false, PainHoldActions(onSave = { saved++ }), unsaved = true) } }
            }
        }
        compose.onAllNodesWithText("Your answer is saved", substring = true).assertCountEquals(0)
        compose.onNodeWithTag(TestTags.CHECK_IN_UNSAVED).assertExists()
        compose.onNodeWithTag(TestTags.CHECK_IN_SAVE).performClick()
        assertEquals(1, saved)
    }

    /** Pain takes a share of each run and has no longest one: only an illness's card names minutes. */
    @Test
    fun noPhaseNamesAMinuteLimit() {
        val holds = listOf(
            hold(CheckInPhase.REST, "2026-12-25", "2027-01-01"),
            hold(CheckInPhase.EASY, null, "2026-12-26"),
            hold(CheckInPhase.STOPPED, null, null)
        )
        var shown by mutableStateOf(holds.first())
        compose.setContent {
            StrideTheme { Surface { Column { PainHoldCard(shown, unreadable = false, actions = PainHoldActions()) } } }
        }
        for (hold in holds) {
            compose.runOnIdle { shown = hold }
            compose.onNodeWithTag(TestTags.PAIN_HOLD).assertExists()
            compose.onAllNodesWithText("minute", substring = true, ignoreCase = true).assertCountEquals(0)
        }
    }
}
