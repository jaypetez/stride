package org.stride.core.shared.fuel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFixtures

/** "4 of 6 runs" and the two-tap log's draft. */
class FuelLogsTest {
    private val plan = PlanFixtures.requests.first { it.first.startsWith("marathon") }.second.let {
        assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(it, PlanFixtures.context())).plan
    }
    private val before = FuelInputs(PlanFixtures.TODAY, plan, listOf(FuelProduct("gel", "Gel", 25.0)))
    private val step = assertNotNull(FuelScreens.build(before).nextRun).step
    private val after = before.copy(today = DateKeys.addDays(step.date, 1))
    private val run = FuelledRun(step.date, step.durationMin, activityId = 7, sessionKey = step.key)

    private fun count(inputs: FuelInputs) = assertNotNull(FuelLogs.practice(inputs, FuelScreens.build(inputs)))

    @Test
    fun theDraftHoldsWhatWasPlannedThatMorning() {
        val draft = assertNotNull(FuelLogs.draft(after, listOf(run)))
        assertEquals(FuelScreens.build(before).nextRun?.schedule?.plannedG, draft.plannedG)
        val entry = draft.toEntry(StomachComfort.GOOD)
        assertEquals(draft.plannedG, entry.takenG)
        assertEquals(step.key, entry.sessionKey)
    }

    @Test
    fun aLoggedShortOrOldRunIsNotOffered() {
        val logged = after.copy(logs = listOf(FuelLogDraft(run, 25.0).toEntry(StomachComfort.GOOD)))
        assertNull(FuelLogs.draft(logged, listOf(run)))
        assertNull(FuelLogs.draft(after, listOf(run.copy(durationMin = 60.0))))
        assertNull(FuelLogs.draft(after.copy(today = DateKeys.addDays(step.date, 8)), listOf(run)))
        assertNull(FuelLogs.draft(after.copy(hasHealthFlags = true), listOf(run)), "no amounts with a health flag")
    }

    /** The run's own page asks about that run, not the newest one. */
    @Test
    fun oneRunGetsItsOwnDraft() {
        val later = run.copy(date = after.today, activityId = 8, sessionKey = null)
        val runs = listOf(run, later)
        assertEquals(8, FuelLogs.draft(after, runs)?.run?.activityId)
        val own = assertNotNull(FuelLogs.draftFor(after, runs, 7))
        assertEquals(FuelLogs.draft(after, listOf(run)), own)
        assertEquals(12.0 to own.plannedG, own.toEntry(StomachComfort.BAD, 12.0).let { it.takenG to it.plannedG })
        assertNull(FuelLogs.draftFor(after, runs, 9))
        assertNull(FuelLogs.draftFor(after.copy(logs = listOf(own.toEntry(StomachComfort.GOOD))), runs, 7))
        assertNull(FuelLogs.draftFor(after.copy(halted = true), runs, 7), "no amounts while coaching is stopped")
    }

    @Test
    fun practiceCountsLoggedRunsOnly() {
        val none = count(after)
        assertEquals(0, none.done)
        val entry = FuelLogDraft(run, 25.0).toEntry(StomachComfort.GOOD)
        val one = count(after.copy(logs = listOf(entry)))
        assertEquals(1 to none.total + 1, one.done to one.total)
        assertEquals(0, count(after.copy(logs = listOf(entry.copy(takenG = 0.0)))).done, "nothing taken is no practice")
        assertNull(FuelLogs.practice(after.copy(plan = null), FuelScreens.build(after.copy(plan = null))))
    }
}
