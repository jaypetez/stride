package org.stride.core.shared.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.stride.core.model.RaceGoal as ProfileGoal
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.SyncRecomputeGolden

class RaceCountdownTest {
    private val plan = SyncRecomputeGolden.plan
    private val raceDay = checkNotNull(plan.goal.date)
    private val halfInMay = ProfileGoal(distanceM = 21_097.5, date = "2027-05-16", targetTimeSec = 6_300.0)

    private fun build(
        today: String,
        plan: TrainingPlan? = null,
        profileGoal: ProfileGoal? = null,
        halted: Boolean = false,
        imperial: Boolean = false
    ) = RaceCountdowns.build(today, plan, profileGoal, imperial, halted)

    @Test
    fun countsToThePlansRace() {
        val today = checkNotNull(plan.weeks[1].days.first().date)
        val race = assertNotNull(build(today, plan, halfInMay))
        assertEquals(raceDay, race.raceDate)
        assertEquals(DateKeys.daysBetween(today, raceDay), race.daysToGo)
        assertEquals(plan.goal.distance.wire, race.distance)
        assertEquals(2, race.weekNumber)
        assertEquals(plan.weeks.size, race.weekCount)
    }

    @Test
    fun raceDayIsZeroAndTheDayAfterIsOver() {
        assertEquals(0, build(raceDay, plan)?.daysToGo)
        assertEquals(1, build(DateKeys.addDays(raceDay, -1), plan)?.daysToGo)
        assertNull(build(DateKeys.addDays(raceDay, 1), plan))
    }

    @Test
    fun onceThePlansRaceIsOverTheProfilesNextOneCounts() {
        assertEquals(true, build(raceDay, plan, halfInMay)?.fromPlan)
        val next = assertNotNull(build(DateKeys.addDays(raceDay, 1), plan, halfInMay))
        assertEquals("2027-05-16", next.raceDate)
        assertEquals("half", next.distance)
        assertEquals(false, next.fromPlan)
        assertNull(next.weekNumber, "the old plan's week is not a week towards this race")
        assertNull(build("2027-05-17", plan, halfInMay), "both are over")
    }

    @Test
    fun withoutAPlanTheProfilesGoalCounts() {
        val race = assertNotNull(build("2027-03-07", profileGoal = halfInMay))
        assertEquals(70, race.daysToGo)
        assertEquals("half", race.distance)
        assertEquals("1:45:00", race.goalTimeText)
        assertNull(race.weekNumber)
        assertNull(race.weekCount)
    }

    @Test
    fun aHeldRaceIsCountedWithoutItsGoal() {
        val asked = mutableListOf<String>()
        val race = assertNotNull(RaceCountdowns.build("2027-05-16", null, halfInMay, imperial = false, halted = false) { asked.add(it) })
        assertEquals(true to 0, race.held to race.daysToGo)
        assertNull(race.goalTimeText)
        assertEquals(listOf("2027-05-16"), asked, "for the race it shows")
        assertEquals(false, build("2027-05-16", profileGoal = halfInMay)?.held)
    }

    @Test
    fun aBuildPlanHasNoRaceOfItsOwn() {
        val build = plan.copy(kind = PlanKind.BUILD)
        assertNull(build(plan.startDate, build))
        val race = assertNotNull(build(plan.startDate, build, halfInMay))
        assertEquals("2027-05-16", race.raceDate)
        assertNull(race.weekNumber, "the build plan's week is not a week towards this race")
    }

    @Test
    fun customDistancesAreWordedInTheUsersUnits() {
        val custom = plan.copy(goal = plan.goal.copy(distance = RaceDistance.CUSTOM, customDistanceM = 15_000.0, name = "Bay run"))
        assertEquals("15.0 km", build(raceDay, custom)?.customDistanceText)
        assertEquals("9.3 mi", build(raceDay, custom, imperial = true)?.customDistanceText)
        assertEquals("Bay run", build(raceDay, custom)?.name)
        val odd = build("2027-03-07", profileGoal = halfInMay.copy(distanceM = 15_000.0))
        assertEquals("custom" to "15.0 km", odd?.distance to odd?.customDistanceText)
    }

    @Test
    fun aSafetyStopKeepsTheCountOnly() {
        val withGoal = plan.copy(goal = plan.goal.copy(goalTimeSec = 2_460.0))
        val race = assertNotNull(build(plan.startDate, withGoal, halted = true))
        assertEquals(true, race.halted)
        assertNull(race.goalTimeText)
        assertNull(race.weekNumber)
        assertNull(race.weekCount)
    }

    @Test
    fun noRaceNoCountdown() {
        assertNull(build("2027-03-07"))
        assertNull(build("2027-03-07", plan.copy(goal = plan.goal.copy(date = null))))
    }
}
