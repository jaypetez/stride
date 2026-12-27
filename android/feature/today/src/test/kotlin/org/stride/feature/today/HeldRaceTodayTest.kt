package org.stride.feature.today

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.temporal.ChronoUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planSessions
import org.stride.core.testing.ScreenshotDefaults

/** #1271: around a race a check-in holds, Today does not count down to it or call the day race day. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class HeldRaceTodayTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun around(daysBefore: Long, answer: suspend DemoDataFixture.() -> Unit) = todayState(tmp.root) {
        openPlanDay { s -> s.any { it.type == WorkoutType.RACE } }
        clock.instant = clock.instant.minus(daysBefore, ChronoUnit.DAYS)
        answer()
    }

    private val fever: suspend DemoDataFixture.() -> Unit = { adaptation.checkIn(CheckInSymptom.SYSTEMIC) }
    private val pain: suspend DemoDataFixture.() -> Unit = {
        adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false, since = clock.today().toString()))
    }

    /** The race of the day opened, marked as run. */
    private val runTheRace: suspend DemoDataFixture.() -> Unit = {
        val race = planSessions(checkNotNull(plans.plan.first())).first { it.session.type == WorkoutType.RACE }
        planProgress.mark(race.key, PlanProgressAction.DONE)
    }

    private fun counts(state: TodayUiState, vararg words: String): List<Int> {
        var counts = emptyList<Int>()
        runComposeUiTest {
            setContent { StrideTheme { TodayScreen(state) } }
            counts = words.map { onAllNodes(hasText(it, substring = true)).fetchSemanticsNodes().size }
        }
        return counts
    }

    private fun assertRaceDay(answer: suspend DemoDataFixture.() -> Unit) {
        val (raceDay, none) = counts(around(0, answer), "Race day", "No racing today")
        assertEquals(0, raceDay)
        assertTrue(none > 0)
    }

    private fun assertDayBefore(answer: suspend DemoDataFixture.() -> Unit) =
        assertEquals(listOf(0), counts(around(1, answer), "day to race"))

    @Test
    fun aFeverOnRaceDay() = assertRaceDay(fever)

    @Test
    fun painOnRaceDay() = assertRaceDay(pain)

    @Test
    fun aFeverTheDayBefore() = assertDayBefore(fever)

    @Test
    fun painTheDayBefore() = assertDayBefore(pain)

    /** #1275: a race that was run is not held by what came after it. */
    private fun assertRaceRun(answer: suspend DemoDataFixture.() -> Unit) {
        val state = around(0) {
            runTheRace()
            answer()
        }
        assertEquals(false, state.content?.race?.held)
        assertEquals(listOf(0, 0), counts(state, "No racing today", "Do not race"))
    }

    @Test
    fun aFeverAfterTheRace() = assertRaceRun(fever)

    @Test
    fun painAfterTheRace() = assertRaceRun(pain)

    @Test
    fun aHealthyRunnerSeesTheSameAsBefore() {
        assertTrue(counts(around(0) {}, "Race day").single() > 0)
        assertTrue(counts(around(1) {}, "1 day to race").single() > 0)
    }
}
