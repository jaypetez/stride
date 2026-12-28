package org.stride.feature.race

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.runComposeUiTest
import java.time.LocalDate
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
import org.stride.core.shared.race.RaceHold
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.today.CheckInPhase

/** The race page's notice of a fever, whose sentences have the longest easy run in them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB")
class HoldNoticeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** The hold race week shows [easyDay]: on the first day after the fever's rest, else on the day it was answered. */
    private fun hold(easyDay: Boolean): RaceHold = season(tmp.root) {
        marathon()
        until("2027-01-19")
        fever()
        if (easyDay) {
            val rest = assertNotNull(data.adaptation.holdToday().hold?.restUntil)
            until(LocalDate.parse(rest).plusDays(1).toString())
        }
        assertNotNull(assertIs<RaceHub.Ahead>(hub()).hold)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun assertSaysTheMinutes(hold: RaceHold, says: Boolean = true) = runComposeUiTest {
        setContent { HoldNotice(hold) }
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        assertEquals(says, texts.any { "minute" in it }, "$texts")
        if (says) assertTrue(texts.any { "up to 45 minutes" in it }, "$texts")
        assertTrue(texts.none { "%" in it }, "$texts")
    }

    @Test
    fun aRestDaySaysHowLongTheEasyRunsAfterItAre() {
        val hold = hold(easyDay = false)
        assertEquals(CheckInPhase.REST, hold.hold?.phase)
        assertSaysTheMinutes(hold)
    }

    /** Pain on the same day shortens the run further, so the fever's minutes would be the wrong ones. */
    @Test
    fun withPainTooARestDayNamesNoMinutes() = assertSaysTheMinutes(hold(easyDay = false).copy(painToo = true), says = false)

    @Test
    fun withPainTooAnEasyDayNamesNoMinutes() = assertSaysTheMinutes(hold(easyDay = true).copy(painToo = true), says = false)

    @Test
    fun anEasyDaySaysHowLongARunMayBe() {
        val hold = hold(easyDay = true)
        assertEquals(CheckInPhase.EASY, hold.hold?.phase)
        assertSaysTheMinutes(hold)
    }
}
