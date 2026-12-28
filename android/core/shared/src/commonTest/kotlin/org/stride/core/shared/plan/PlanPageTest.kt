package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.holdsRace
import org.stride.core.shared.widget.RaceCountdowns

/** The Plan tab's This week view: which week it opens on, what its card says, and what a check-in leaves of the weeks. */
class PlanPageTest {
    private val plan = Samples.danielsPlan
    private val days = plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it.sessions } }
    private val first = days.first().first
    private val last = days.last().first
    private val hard = days.first { (_, sessions) -> sessions.any(::isPlannedQuality) }.first
    private val race = assertNotNull(plan.goal.date)

    private fun page(today: String, hold: CheckInHoldState = CheckInHoldState(), raceRun: Boolean = false): PlanPage? {
        val held = heldPlan(plan, null, hold.hold, hold.stopped, today)
        val countdown = RaceCountdowns.build(today, held.plan, null, imperial = false, halted = false) {
            hold.holdsRace(plan, null, it, today)
        }
        return PlanPage.build(held, hold, null, today, imperial = false, countdown = countdown, raceRun = raceRun, log = null)
    }

    private fun ill(kind: IllnessKind, day: String) = CheckInHoldState(hold = checkInHold(CheckInAnswer(kind, day, day), day))

    @Test
    fun itOpensOnTheWeekHoldingTodayElseTheNearestOne() {
        for ((date, _) in days) {
            val shown = assertNotNull(page(date))
            val week = shown.weeks.first { it.week.weekNumber == shown.openWeek }.week
            assertTrue(week.isCurrent && date in week.startDate..week.endDate, date)
        }
        val before = assertNotNull(page(DateKeys.addDays(first, -10)))
        assertEquals(plan.weeks.first().weekNumber, before.openWeek)
        assertEquals(first, before.hero.startsOn)
        val after = assertNotNull(page(DateKeys.addDays(last, 10)))
        assertEquals(plan.weeks.last().weekNumber, after.openWeek)
        assertEquals(PlanHeroSubject.OVER, after.hero.subject)
        assertNull(after.hero.startsOn)
        assertEquals(1, openWeek(emptyList(), first))
    }

    @Test
    fun aStopLeavesNothingOfThePage() {
        for (state in listOf(ill(IllnessKind.CARDIAC, hard), CheckInHoldState(unreadable = true))) {
            assertNull(page(hard, state))
        }
    }

    @Test
    fun aHeldRaceIsNeverCheeredOn() {
        assertEquals(PlanHeroSubject.RACE_DAY, page(race)?.hero?.subject)
        assertFalse(assertNotNull(page(race)).hero.calm)
        val held = assertNotNull(page(race, ill(IllnessKind.SYSTEMIC, race))).hero
        assertEquals(PlanHeroSubject.HELD_RACE, held.subject)
        assertTrue(held.calm && held.rests)
        assertEquals(PlanHeroSubject.RACE_RUN, page(race, raceRun = true)?.hero?.subject)
        val over = assertNotNull(page(race, ill(IllnessKind.SYSTEMIC, race), raceRun = true)).hero
        assertTrue(over.calm, "a plan that is over gives no advice to run on a day that rests")
    }

    @Test
    fun aHeldWeekSaysWhatChangedAndHasNoLimits() {
        val normal = assertNotNull(page(hard))
        assertTrue(normal.weeks.all { it.held.isEmpty() && !it.showsHold && it.caps != null })
        val held = assertNotNull(page(hard, ill(IllnessKind.SYSTEMIC, hard)))
        val open = held.weeks.first { it.week.weekNumber == held.openWeek }
        assertTrue(open.showsHold)
        assertNull(open.caps)
        val index = days.first { it.first == hard }.second.indexOfFirst(::isPlannedQuality)
        val planned = PlanModels.titleOf(days.first { it.first == hard }.second[index])
        assertEquals(HeldChange(HeldChangeKind.REST, planned), open.held["$hard.$index"])
        assertTrue(held.weeks.last().held.isEmpty() && held.weeks.last().caps != null)
    }

    @Test
    fun aRaceIsOnlyHeldByACheckIn() {
        val was = makeSession(WorkoutType.RACE, 45.0, 4.0, date = race, rationale = "Race day.")
        val now = was.copy(rationale = "Slower after your break.")
        assertNull(HeldDay(race, listOf(was), listOf(now), byCheckIn = false).change(0))
        assertEquals(HeldChangeKind.RACE, HeldDay(race, listOf(was), listOf(now)).change(0)?.kind)
        assertNull(HeldDay(race, listOf(was), listOf(was)).change(0))
        assertNull(HeldDay(race, listOf(was), listOf(now)).change(1))
    }
}
