package org.stride.feature.race

import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.today.planTodayView

/** Race week and Today say the same about today: both read the plan through the check-in and the day's rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RaceWeekTodayTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Both(val race: RaceHub.Ahead, val today: List<WorkoutSuggestion>, val saved: WorkoutSuggestion)

    /** Race week's hard day, after [checkIn]: the race hub, Today's sessions and the saved one. */
    private fun hardDay(checkIn: suspend RaceSeason.() -> Unit): Both = season(tmp.root) {
        marathon()
        until(HARD_DAY)
        checkIn()
        // The race page first: it must not need Today to have been opened.
        val race = assertIs<RaceHub.Ahead>(hub())
        val view = assertNotNull(data.adaptation.state.first { it?.today != null }?.today)
        val saved = planSessions(assertNotNull(data.plans.current()).plan).single { it.date == HARD_DAY }.session
        Both(race, planTodayView(view).todaySessions, saved)
    }

    private fun Both.agree() {
        val shown = race.sessions.getValue(HARD_DAY).filter { it.type != "rest" }
        assertEquals(today.map(PlanModels::titleOf), shown.map { it.title })
        val week = race.week.week.days.single { it.isToday }.sessions.filter { it.type != WorkoutType.REST }
        assertEquals(today.map { it.targetDurationSec to it.targetDistanceM }, week.map { it.targetDurationSec to it.targetDistanceM })
    }

    @Test
    fun aHealthyDayIsThePlansOwn() = hardDay { }.run {
        agree()
        assertEquals(WorkoutType.THRESHOLD, saved.type)
        assertEquals(listOf(saved.type), today.map { it.type })
        assertNull(race.todayWas)
    }

    @Test
    fun anEasedDayIsEasedInBoth() = hardDay { headCold() }.run {
        agree()
        assertEquals(listOf(WorkoutType.EASY), today.map { it.type })
        assertNotEquals(saved.targetDurationSec, today.single().targetDurationSec)
        assertTrue("min" in assertNotNull(race.sessions.getValue(HARD_DAY).single().totalsText), "the easy run with its minutes")
        assertTrue(assertNotNull(race.todayWas).startsWith(PlanModels.titleOf(saved)))
    }

    @Test
    fun aRuledOutDayIsRestInBothAndSoAreTheHeldDays() = hardDay { fever() }.run {
        agree()
        assertTrue(today.isEmpty())
        assertEquals(listOf("Rest day"), race.sessions.getValue(HARD_DAY).map { it.title }, "the day still says what it is")
        assertNotNull(race.todayWas)
        val hold = assertNotNull(race.hold)
        assertEquals(false, hold.coversRace)
        val rest = assertNotNull(hold.hold?.restUntil)
        val held = race.sessions.filterKeys { it in HARD_DAY..rest }.values.flatten()
        assertTrue(held.isNotEmpty() && held.all { it.type == "rest" }, "$held")
    }

    private companion object {
        const val HARD_DAY = "2027-01-26"
    }
}
