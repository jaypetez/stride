package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance

class LongRunSwitchTest {
    private val marathon = PlanFormRequest(distance = RaceDistance.MARATHON, raceDate = "2027-04-18")

    /** Four weeks of [weekKm] km, a quarter of it in Sunday's run, before Monday 2026-12-14. */
    private fun context(weekKm: Double) = PlanBuildContext(
        today = "2026-12-13",
        createdAt = "2026-12-13T08:00:00Z",
        planId = "p",
        profile = AthleteProfile(vdot = 50.0),
        activities = (0..3).flatMap { week ->
            listOf(8 to 0.25, 10 to 0.25, 11 to 0.2, 13 to 0.3).map { (day, share) ->
                val date = "2026-${if (day - week * 7 > 0) 12 else 11}-" +
                    (if (day - week * 7 > 0) day - week * 7 else day - week * 7 + 30).toString().padStart(2, '0')
                val m = weekKm * share * 1000
                PlanActivityRow("$week-$day", date, "RUN", m, m / 3)
            }
        }
    )

    private fun switch(request: PlanFormRequest, weekKm: Double, imperial: Boolean = false) =
        LongRunSwitch.of(request, imperial) { PlanBuilder.build(it, context(weekKm)) }

    @Test
    fun readyRunnersMaySwitchItOn() {
        val off = assertNotNull(switch(marathon, 70.0))
        assertTrue(off.available, off.detail)
        assertEquals(false, off.on)
        assertEquals(
            "Up to 3 long runs of 28 to 32 km. They may end up a little shorter, depending on what you really run. " +
                "They cost more recovery, so the week after each one is easier.",
            off.detail
        )
        val on = assertNotNull(switch(marathon.copy(preferences = PlanPreferences(extraLongRuns = true)), 70.0, imperial = true))
        assertTrue(on.on)
        assertTrue("17.4 to 19.9 miles" in on.detail, on.detail)
    }

    @Test
    fun othersReadWhyNot() {
        val no = assertNotNull(switch(marathon.copy(preferences = PlanPreferences(extraLongRuns = true)), 40.0))
        assertEquals(false, no.available)
        assertEquals(false, no.on)
        assertEquals("Longer long runs need at least 55 km a week. You ran about 40 km a week lately.", no.detail)
    }

    @Test
    fun onlyMarathonsHaveTheSwitch() {
        assertNull(switch(marathon.copy(distance = RaceDistance.HALF), 70.0))
    }
}
