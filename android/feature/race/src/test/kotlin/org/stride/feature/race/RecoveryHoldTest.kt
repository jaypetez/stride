package org.stride.feature.race

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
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
import org.stride.core.data.race.RaceHub
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.shared.race.RaceOutcome

/** #1271: after a race, the recovery card offers no run on a day ahead that a check-in rests, and no longer one on its easy days. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h2500dp-hdpi")
class RecoveryHoldTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun RaceSeason.finished(day: String) {
        marathon()
        until(day)
        data.racePlans.update(RACE_DATE) { it.copy(outcome = RaceOutcome.FINISHED) }
    }

    private suspend fun RaceSeason.pain(severity: PainSeverity) {
        val today = data.clock.today().toString()
        data.adaptation.checkInPain(PainReport(PainArea.KNEE, severity, changesStride = false, since = today))
    }

    private suspend fun RaceSeason.days(): Map<String, RecoveryDay> =
        assertNotNull(assertIs<RaceHub.Passed>(hub()).recovery).block.days.associateBy { it.date }

    /** The block's days on [TODAY] before and after [answer]. */
    private fun around(answer: suspend RaceSeason.() -> Unit): Pair<Map<String, RecoveryDay>, Map<String, RecoveryDay>> = season(tmp.root) {
        finished(TODAY)
        val before = days()
        answer()
        assertTrue(!data.adaptation.holdToday().stopped)
        before to days()
    }

    @Test
    fun aFeverLeavesNoMinutesOnTheRestDayAhead() {
        val (before, after) = around { fever() }
        assertTrue(before.getValue(TOMORROW).maxMinutes > 0, "a day to run without the fever: $before")
        assertEquals(WorkoutType.REST to 0, after.getValue(TOMORROW).let { it.type to it.maxMinutes })
        for (easy in listOf("2027-02-11", "2027-02-12")) {
            assertTrue(after.getValue(easy).maxMinutes <= FEVER_EASY_MAX_MIN, "$easy: ${after[easy]}")
        }
    }

    @Test
    fun badPainLeavesNoMinutesOnItsRestDays() {
        val (before, after) = around { pain(PainSeverity.SEVERE) }
        val rest = listOf(TOMORROW, "2027-02-11", "2027-02-12", "2027-02-13", "2027-02-14", "2027-02-15")
        assertTrue(rest.any { before.getValue(it).maxMinutes > 0 })
        rest.forEach { assertEquals(WorkoutType.REST to 0, after.getValue(it).let { d -> d.type to d.maxMinutes }, it) }
    }

    /** A hold only ever takes away, and the days behind it are as they were. */
    @Test
    fun noDayGetsMoreThanBefore() {
        for (answer in listOf<suspend RaceSeason.() -> Unit>({ fever() }, { headCold() }, { pain(PainSeverity.MILD) })) {
            val (before, after) = around(answer)
            // A rest day today moves the block on by a day: its lengths are compared with the longest of the block.
            val longest = before.values.maxOf { it.maxMinutes }
            assertTrue(after.values.all { it.maxMinutes <= longest })
            assertEquals(before.filterKeys { it < TODAY }, after.filterKeys { it < TODAY })
        }
    }

    /** Race day itself, already run, with the next day resting too: no easy day is promised for tomorrow. */
    private fun raceDayCard(answer: suspend RaceSeason.() -> Unit, check: ComposeUiTest.() -> Unit) {
        val hub = season(tmp.root) {
            finished(RACE_DATE)
            answer()
            hub()
        }
        assertIs<RaceHub.Passed>(hub)
        runComposeUiTest {
            setContent { RaceScreen(RaceUiState(isLoading = false, hub = hub), RaceActions(), onBack = {}) }
            check()
        }
    }

    @Test
    fun aFeverOnRaceDayPromisesNoEasyDays() = raceDayCard({ fever() }) {
        onNodeWithText("Rest today").assertExists()
        onNodeWithText("easy days start tomorrow", substring = true).assertDoesNotExist()
        onNodeWithTag(RaceTags.NEXT_GOAL).assertExists()
    }

    @Test
    fun badPainOnRaceDayPromisesNoEasyDays() = raceDayCard({ pain(PainSeverity.SEVERE) }) {
        onNodeWithText("Rest today").assertExists()
        onNodeWithText("easy days start tomorrow", substring = true).assertDoesNotExist()
    }

    @Test
    fun aRestingRunnerIsNotOfferedEasyDays() = raceDayCard({
        data.racePlans.update(RACE_DATE) { it.copy(outcome = RaceOutcome.NOT_FINISHED) }
        data.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
    }) {
        onNodeWithText("Take some easy days?").assertDoesNotExist()
        onNodeWithText("Rest today").assertExists()
    }

    @Test
    fun aHealthyRunnerSeesTheSameAsBefore() = raceDayCard({}) {
        onNodeWithText("Rest today. Your easy days start tomorrow.").assertExists()
    }

    private companion object {
        const val TODAY = "2027-02-09"
        const val TOMORROW = "2027-02-10"
        const val FEVER_EASY_MAX_MIN = 45
    }
}
