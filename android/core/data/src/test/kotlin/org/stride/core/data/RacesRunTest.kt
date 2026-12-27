package org.stride.core.data

import java.time.ZoneId
import kotlin.test.assertEquals
import org.junit.Test
import org.stride.core.data.plan.raceSessions
import org.stride.core.data.plan.racesRun
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.buildDanielsPlan

/** Whether the runner's word on a race is from its day, in the time zone they are in. */
class RacesRunTest {
    private val plan = buildDanielsPlan(
        DanielsPlanParams(
            goal = RaceGoal(distance = RaceDistance.FIVE_K, date = RACE),
            vdot = 45.0,
            recentWeeklyKm = 40.0,
            weeks = 12,
            startDate = "2026-11-02",
            asOf = "2026-11-01T07:00:00Z",
            planId = "races"
        )
    ).plan

    private fun ran(setAt: String, today: String, zone: String): Boolean {
        val race = plan.raceSessions().single { it.date == RACE }
        val entry = PlanProgressEntry(
            key = race.key,
            date = RACE,
            index = race.index,
            status = PlanSessionStatus.COMPLETED,
            source = PlanProgressSource.USER
        )
        val said = PlanProgressOverride(key = race.key, action = PlanProgressAction.DONE, setAt = setAt)
        val progress = PlanProgress(plan.id, "", listOf(entry), listOf(said))
        return progress.racesRun(plan, today, ZoneId.of(zone), startedOn = emptyMap()).entries.isNotEmpty()
    }

    @Test
    fun theDayIsTheRunnersOwn() {
        assertEquals(false, ran("2027-01-23T20:00:00Z", RACE, "UTC"))
        assertEquals(true, ran("2027-01-23T20:00:00Z", RACE, "Pacific/Auckland"))
        assertEquals(true, ran("2027-01-24T10:00:00Z", RACE, "UTC"))
    }

    @Test
    fun aRaceIsNotRunBeforeItsDay() = assertEquals(false, ran("2027-01-24T10:00:00Z", "2027-01-23", "UTC"))

    @Test
    fun aMarkWithoutATimeProvesNothing() = assertEquals(false, ran("", RACE, "UTC"))

    private companion object {
        const val RACE = "2027-01-24"
    }
}
