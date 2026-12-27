package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.EXTRA_LONG_RUNS_PAUSED
import org.stride.core.science.plan.ExtraLongRunRefusal
import org.stride.core.science.plan.ExtraLongRuns

class LongRunSwitchTest {
    private val marathon = LongerLongRuns.marathon

    private fun switch(request: PlanFormRequest, weekKm: Double, imperial: Boolean = false) =
        LongRunSwitch.of(request, imperial) { PlanBuilder.build(it, LongerLongRuns.context(weekKm)) }

    @Test
    fun readyRunnersMaySwitchItOn() {
        val off = assertNotNull(switch(marathon, 70.0))
        assertTrue(off.available, off.detail)
        assertEquals(false, off.on)
        assertEquals(
            "Up to 3 long runs of 28 to 32 km, and up to 2 shorter ones that build up to them. They may end up a little " +
                "shorter, depending on what you really run. They cost more recovery, so the week after each one is easier.",
            off.detail
        )
        assertEquals(
            "Only if you run at least 55 km a week on 4 days or more, with no break in the last 2 weeks. " +
                "Stop each one after 3 hours.",
            off.needs
        )
        val on = assertNotNull(switch(marathon.copy(preferences = PlanPreferences(extraLongRuns = true)), 70.0, imperial = true))
        assertTrue(on.on)
        assertTrue("17.4 to 19.9 miles" in on.detail, on.detail)
        assertTrue("34.2 miles a week" in on.needs, on.needs)
    }

    /** Others may see the form: after an illness or pain it says to wait, and not what for. */
    @Test
    fun theWaitAfterDaysOffNamesNoIllness() {
        val paused = ExtraLongRuns(on = false, ExtraLongRunRefusal.PAUSED, EXTRA_LONG_RUNS_PAUSED)
        val no = assertNotNull(LongRunSwitch.of(paused, PlanPreferences(extraLongRuns = true), imperial = false))
        assertEquals(false, no.available)
        assertEquals("Not now. Longer long runs wait until you have run normally for 2 weeks.", no.detail)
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
