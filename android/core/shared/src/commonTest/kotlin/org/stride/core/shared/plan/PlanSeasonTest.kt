package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.checkInHold

/** The Plan tab's Season view: its parts, what a check-in leaves of the weeks, and when it may say that nothing was changed. */
class PlanSeasonTest {
    private val plan = Samples.danielsPlan
    private val hard = plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it } }
        .first { (_, day) -> day.sessions.any(::isPlannedQuality) }.first

    private fun season(hold: CheckInHoldState = CheckInHoldState(), changes: List<SafetyChange>? = null): PlanSeason? =
        PlanSeason.build(heldPlan(plan, null, hold.hold, hold.stopped, hard), hold, null, hard, imperial = false, changes = changes)

    private fun ill(kind: IllnessKind) = CheckInHoldState(hold = checkInHold(CheckInAnswer(kind, hard, hard), hard))

    @Test
    fun everyWeekIsInOnePartAndHasABar() {
        val shown = assertNotNull(season())
        val numbers = plan.weeks.map { it.weekNumber }
        assertEquals(numbers, shown.bars.map { it.weekNumber })
        assertEquals(numbers, shown.parts.flatMap { it.weekNumbers })
        assertEquals(1, shown.bars.count { it.kind == SeasonWeekKind.RACE })
        assertEquals(shown.race?.weekNumber, shown.bars.single { it.kind == SeasonWeekKind.RACE }.weekNumber)
        assertFalse(shown.parts.any { it.name == "Race week" }, "a part is named after what it is for")
    }

    @Test
    fun aLighterWeekStaysInThePartAroundIt() {
        val models = plan.weeks.mapNotNull { PlanModels.week(plan, null, hard, imperial = false, weekNumber = it.weekNumber) }
        val phases = listOf("base", "recovery", "base", "build", "recovery")
        val blocks = seasonBlocks(models.take(phases.size).zip(phases) { week, phase -> week.copy(phase = phase) })
        assertEquals(listOf(PlanPhase.BASE to 3, PlanPhase.BUILD to 2), blocks.map { it.phase to it.weeks.size })
    }

    @Test
    fun theWeeksAreThoseACheckInLeaves() {
        val normal = assertNotNull(season())
        val held = assertNotNull(season(ill(IllnessKind.SYSTEMIC)))
        val planned = normal.bars.zip(held.bars)
        assertTrue(planned.any { (was, now) -> now.plannedKm < was.plannedKm })
        assertTrue(planned.none { (was, now) -> now.plannedKm > was.plannedKm })
        assertNull(season(ill(IllnessKind.CARDIAC)))
        assertNull(season(CheckInHoldState(unreadable = true)))
    }

    @Test
    fun onlyAPlanKnownToBeUnchangedSaysSo() {
        assertFalse(assertNotNull(season()).nothingChanged, "an older version did not keep what it changed")
        assertTrue(assertNotNull(season(changes = emptyList())).nothingChanged)
        // Edited since: the list is empty, but something had to change when the plan was made.
        val gone = SafetyChange(1, hard, listOf(SafetyReason.LONG_JUMP), "Long run", "Long run", beforeM = 9_000.0, afterM = 1.0)
        val edited = assertNotNull(season(changes = listOf(gone)))
        assertTrue(edited.safety.isEmpty() && !edited.nothingChanged)
    }

    @Test
    fun aRevisionOfThePlanKeepsItsSafetyList() {
        val saved = AdaptPlan(plan, PlanGuardrailContext(), safety = emptyList())
        assertEquals(emptyList(), AdaptPlan(plan, saved.context).stateOver(saved).safety)
        assertNull(AdaptPlan(plan.copy(id = "another"), saved.context).stateOver(saved).safety)
    }
}
