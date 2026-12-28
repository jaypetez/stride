package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.EXTRA_LONG_RUNS_PAUSED
import org.stride.core.science.plan.EXTRA_LONG_RUN_MAX_SEC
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

    /** Waiting is only the answer when it helps: not when the race is too close by then, or the wait takes none of them. */
    @Test
    fun aWaitThatDoesNotHelpIsNotTheReason() {
        // 18 weeks to Sunday 18 April: the first of them is in the week of 28 December.
        val plan = LongerLongRuns.built().plan
        val found = ExtraLongRuns(on = false, ExtraLongRunRefusal.CANNOT_REACH, "Too far.")
        fun detail(until: String?, why: ExtraLongRuns = found) =
            assertNotNull(LongRunSwitch.of(why, null, imperial = false, plan.copy(longRunsNotUntil = until))).detail
        assertEquals("Too far.", detail(null))
        assertEquals("Too far.", detail("2026-12-27"))
        assertEquals(LongRunSwitch.WAITS, detail("2026-12-28"))
        assertEquals(LongRunSwitch.WAITS, detail("2027-03-21"), "a plan of 4 weeks can start on the Monday after")
        val tooClose = "The race is too close. The last of these long runs comes 3 weeks before race day."
        assertEquals(tooClose, detail("2027-03-22"))
        val paused = ExtraLongRuns(on = false, ExtraLongRunRefusal.PAUSED, EXTRA_LONG_RUNS_PAUSED)
        assertEquals(LongRunSwitch.WAITS, detail("2026-12-20", paused))
        assertEquals(tooClose, detail("2027-03-22", paused))
    }

    /** No watch shows "stop after 3 hours": there is no Garmin file of such a run, and the Apple Watch ends it by time. */
    @Test
    fun aWatchEndsALongerLongRunWithinThreeHours() {
        val longer = LongerLongRuns.built().plan.weeks.filter { it.extraLongRun == true }
            .flatMap { it.days }.flatMap { it.sessions }.filter(PlanModels::isLongerLongRun)
        assertTrue(longer.isNotEmpty())
        for (run in longer) {
            assertEquals(false, FitWorkout.hasWorkout(run))
            val step = assertNotNull(WatchWorkouts.workout(run)).blocks.single().steps.single().step
            assertEquals(WatchGoal.TIME, step.goal)
            assertTrue(assertNotNull(step.durationSec) <= EXTRA_LONG_RUN_MAX_SEC, "${step.durationSec}")
        }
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
