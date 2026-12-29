package org.stride.feature.plan

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.DayPain
import org.stride.core.data.plan.PainToday
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.plan.change
import org.stride.core.testing.ScreenshotDefaults

/** #1271: the Plan tab's top card around a race that a check-in holds, and after the plan. The race is on 24 January. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2500dp-hdpi")
class HeldRaceDayTest {
    /** The top card's words on [today] with [hold]. */
    private fun hero(today: String, hold: CheckInHoldState = CheckInHoldState(), progress: PlanProgress? = null): String {
        var text = ""
        runComposeUiTest {
            setContent {
                StrideTheme {
                    PlanScreen(
                        screenState(AdaptSamples.plan, today, progress, hold = hold),
                        PlanPacesUiState(today = LocalDate.parse(today)),
                        PlanActions(),
                        PaceActions()
                    )
                }
            }
            val words = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(hasTestTag("plan.hero"))
            text = onAllNodes(words, useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { it.config[SemanticsProperties.Text] }.joinToString(" | ") { it.text }
        }
        return text
    }

    /** What each check-in given on [day] leaves: a fever, a head cold, bad pain and mild pain. */
    private fun holds(day: String): Map<String, CheckInHoldState> = mapOf(
        "fever" to holdOn(IllnessKind.SYSTEMIC, day),
        "cold" to holdOn(IllnessKind.ABOVE_NECK, day),
        "severe" to painOn(PainSeverity.SEVERE, day),
        "mild" to painOn(PainSeverity.MILD, day)
    )

    private fun painOn(severity: PainSeverity, day: String) =
        CheckInHoldState(pain = PainToday(DayPain(day, PainReport(PainArea.KNEE, severity, changesStride = false)), day))

    private fun assertNone(text: String, vararg words: String) =
        words.forEach { assertTrue(!text.contains(it, ignoreCase = true), "\"$it\" in: $text") }

    private val reasons = arrayOf("fever", "illness", "cold", "sick", "pain", "knee", "hurt")

    @Test
    fun aHeldRaceDayWishesNobodyLuck() = holds(RACE).forEach { (why, hold) ->
        val text = hero(RACE, hold)
        assertNone(text, "Good luck", "Start easier", "The training is done", "Race day", *reasons)
        assertTrue("No racing today" in text && "Do not race while you are recovering." in text, "$why: $text")
        assertEquals(why in setOf("severe", "mild"), "Ask a professional before you race." in text, "$why: $text")
    }

    @Test
    fun theDayBeforeAHeldRaceNamesNoStart() = holds(BEFORE).forEach { (why, hold) ->
        val covered = checkNotNull(screenState(AdaptSamples.plan, BEFORE, hold = hold).held).holds(RACE)
        val text = hero(BEFORE, hold)
        assertNone(text, *reasons)
        if (covered) {
            assertNone(text, "Race week", "so you start fresh")
            assertTrue("No racing for now" in text && "Do not race while you are recovering." in text, "$why: $text")
        } else {
            assertEquals(hero(BEFORE), text, "$why does not reach the race")
        }
    }

    /** As on the session page: a race ahead or held is not marked done; any other session, and a race of today or past, can be. */
    @Test
    fun onlyARaceThatMayBeRunIsMarkedDone() {
        fun marked(today: String, hold: CheckInHoldState = CheckInHoldState()): Boolean {
            val state = screenState(AdaptSamples.plan, today, hold = hold)
            val day = state.weeks.flatMap { it.days }.first { it.date == RACE }
            val index = day.sessions.indexOfFirst { it.type == "race" }
            return day.canBeDone(day.sessions[index], state.held?.days?.get(RACE)?.change(index))
        }
        assertEquals(listOf(false, true, true), listOf(BEFORE, RACE, "2027-01-25").map { marked(it) })
        for ((why, hold) in holds(RACE)) assertEquals(false, marked(RACE, hold), why)
        val state = screenState(AdaptSamples.plan, BEFORE, hold = holds(BEFORE).getValue("fever"))
        val others = state.weeks.flatMap { w -> w.days.flatMap { d -> d.sessions.map { d to it } } }.filter { it.second.type != "race" }
        assertTrue(others.isNotEmpty() && others.all { (d, s) -> d.canBeDone(s, null) })
    }

    /** The line under the page's title gives a held race no time to chase. */
    @Test
    fun aHeldRaceHasNoGoalTime() {
        for ((hold, shown) in listOf(holdOn(IllnessKind.SYSTEMIC, RACE) to 0, CheckInHoldState() to 1)) {
            runComposeUiTest {
                setContent {
                    val state = screenState(AdaptSamples.plan, RACE, hold = hold)
                    StrideTheme { PlanScreen(state, PlanPacesUiState(today = LocalDate.parse(RACE)), PlanActions(), PaceActions()) }
                }
                assertEquals(shown, onAllNodes(hasText("Goal 1:45:00", substring = true)).fetchSemanticsNodes().size)
            }
        }
    }

    @Test
    fun aFeverTheDayBeforeReachesTheRace() {
        assertTrue(checkNotNull(screenState(AdaptSamples.plan, BEFORE, hold = holds(BEFORE).getValue("fever")).held).holds(RACE))
    }

    @Test
    fun afterThePlanARestingDayGetsNoAdviceToRun() {
        for (why in listOf("fever", "severe")) {
            val text = hero(AFTER, holds(AFTER).getValue(why))
            assertNone(text, "easy days", *reasons)
            assertTrue("You reached the end of this plan" in text && "Rest for now" in text, "$why: $text")
        }
    }

    /** #1275: the race was run, and only then came the fever or the pain: it is not held, and nothing sends the runner out again. */
    @Test
    fun aRaceThatWasRunIsNotHeld() {
        val run = raceRun(AdaptSamples.plan, RACE)
        for ((why, hold) in holds(RACE) + ("healthy" to CheckInHoldState())) {
            val state = screenState(AdaptSamples.plan, RACE, run, hold = hold)
            assertEquals(false, state.countdown?.held, why)
            assertEquals("1:45:00", state.countdown?.goalTimeText, why)
            val text = hero(RACE, hold, run)
            assertNone(text, "racing", "Do not race", "Good luck", "Start easier", "Race day", "easy", "start fresh", *reasons)
            assertTrue("You ran your race" in text && "Finished" in text, "$why: $text")
        }
    }

    /** The progress has a run on the race, but it was not the race: the day before is as without it. */
    @Test
    fun aRunOfTheDayBeforeIsNotTheRace() {
        val matched = raceRun(AdaptSamples.plan, RACE)
        val none = matched.copy(entries = emptyList())
        for (why in listOf("fever", "severe", "healthy")) {
            val hold = holds(BEFORE)[why] ?: CheckInHoldState()
            val state = screenState(AdaptSamples.plan, BEFORE, matched, hold = hold, ran = none)
            assertEquals(false, state.raceRun, why)
            assertEquals(why != "healthy", state.countdown?.held, why)
        }
    }

    /** A warm-up is not the race: it is still ahead, and still held. */
    @Test
    fun aRaceBarelyStartedIsStillHeld() {
        val text = hero(RACE, holds(RACE).getValue("fever"), raceRun(AdaptSamples.plan, RACE, share = 0.1))
        assertTrue("No racing today" in text, text)
    }

    @Test
    fun aHealthyRunnerSeesTheSameAsBefore() {
        val race = hero(RACE)
        for (words in listOf(
            "Race day",
            "Good luck",
            "The training is done. Start easier than you want to."
        )) {
            assertTrue(words in race, race)
        }
        val before = hero(BEFORE)
        for (words in listOf("day to go", "Race week", "Trust the work you did.")) assertTrue(words in before, before)
        val after = hero(AFTER)
        assertTrue("Take some easy days, then build the next one." in after, after)
    }

    private companion object {
        const val BEFORE = "2027-01-23"
        const val RACE = "2027-01-24"
        const val AFTER = "2027-01-25"
    }
}
