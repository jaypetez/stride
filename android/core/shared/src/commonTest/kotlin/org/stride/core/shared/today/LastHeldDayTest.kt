package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.plan.AdaptPlan

/** The day longer long runs count their 14 days from (#1219), the same on both phones. */
class LastHeldDayTest {
    private val none = CheckInAnswers()

    private fun CheckInAnswers.knee(severity: PainSeverity, today: String) = sore(PainReport(PainArea.KNEE, severity, false), today)

    @Test
    fun nothingKeptHoldsNothing() = assertNull(none.lastHeldDay("2026-12-13"))

    @Test
    fun painCountsWhileItIsKeptAndAfterItEnded() {
        val sore = none.knee(PainSeverity.MODERATE, "2026-12-10")
        assertEquals(sore.pain.answer?.stages?.maxOf { it.to }, sore.lastHeldDay("2026-12-13"))
        val fine = sore.knee(PainSeverity.NONE, "2026-12-12")
        assertNull(fine.pain.answer)
        assertEquals("2026-12-10", fine.lastHeldDay("2026-12-13"))
        assertEquals("2026-12-13", CheckInAnswers.read("damaged").lastHeldDay("2026-12-13"), "one that cannot be read is a stop")
    }

    @Test
    fun theLaterOfIllnessAndPainCounts() {
        val sore = none.knee(PainSeverity.MODERATE, "2026-12-01").knee(PainSeverity.NONE, "2026-12-03")
        val ill = sore.ill(IllnessKind.CARDIAC, "2026-12-09", at = 0)
        assertEquals("2026-12-13", ill.lastHeldDay("2026-12-13"), "a stop holds until today")
        val feverish = sore.ill(IllnessKind.SYSTEMIC, "2026-12-04", at = 0)
        assertEquals(checkInHold(feverish.illness.answer, "2026-12-04")?.until, feverish.lastHeldDay("2026-12-30"))
    }

    @Test
    fun onlyAPlanWithLongerLongRunsKeepsTheDay() {
        val plan = Samples.danielsPlan
        val other = AdaptPlan(plan, PlanGuardrailContext())
        assertNull(other.heldTo("2026-12-10").log)
        val asked = plan.copy(goal = plan.goal.copy(preferences = PlanPreferences(extraLongRuns = true)))
        val held = AdaptPlan(asked, PlanGuardrailContext()).heldTo("2026-12-10")
        assertEquals("2026-12-10", held.log?.easedUntil)
        assertEquals("2026-12-10", held.heldTo("2026-12-02").log?.easedUntil, "an earlier day changes nothing")
        assertNull(AdaptPlan(asked, PlanGuardrailContext()).heldTo(null).log)
    }
}
