package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.isExtraLongRunWeek
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.race.RaceCockpitRequest
import org.stride.core.shared.race.RaceCockpits

/** A longer long run (#1219) is called one wherever a screen names it, and says when to stop. */
class LongerLongRunsShownTest {
    private val plan = LongerLongRuns.built().plan
    private val today = "2026-12-14"
    private val longer = planSessions(plan).filter { PlanModels.isLongerLongRun(it.session) }

    private fun weekOf(date: String) =
        plan.weeks.single { w -> w.days.any { planDayDate(plan, w, it) == date } }.weekNumber

    @Test
    fun exactlyTheMarkedWeeksHaveOne() {
        assertTrue(longer.isNotEmpty())
        assertEquals(plan.weeks.filter { isExtraLongRunWeek(plan, it) }.map { it.weekNumber }, longer.map { weekOf(it.date) })
        assertTrue(longer.all { PlanModels.titleOf(it.session) == "Longer long run" })
    }

    @Test
    fun theWeekSaysWhenToStop() {
        val at = longer.first()
        fun rows(today: String, progress: PlanProgress? = null) =
            assertNotNull(PlanModels.week(plan, progress, today, imperial = false, weekOf(at.date))).days.flatMap { it.sessions }
        val row = rows(today).single { it.stopText != null }
        assertEquals(at.key to "Longer long run", row.key to row.title)
        assertTrue(rows("2027-04-01").all { it.stopText == null }, "over")
        assertTrue(rows(at.date, ran(at.key, at.date)).all { it.stopText == null }, "run already")
    }

    @Test
    fun theRacePageCountsThoseStillToCome() {
        fun text(plan: TrainingPlan, today: String, progress: PlanProgress? = null) =
            assertNotNull(RaceCockpits.build(RaceCockpitRequest(plan, today, imperial = false, progress = progress))).longRuns.longerText
        assertEquals("${longer.size} still to come", text(plan, today))
        val first = longer.first()
        assertEquals("${longer.size - 1} still to come", text(plan, first.date, ran(first.key, first.date)))
        assertNull(text(plan, "2027-04-10"))
        assertNull(text(LongerLongRuns.built(asks = false).plan, today))
    }

    @Test
    fun withoutTheOptionNothingIsCalledOne() {
        assertTrue(planSessions(LongerLongRuns.built(asks = false).plan).none { PlanModels.titleOf(it.session) == "Longer long run" })
    }

    private fun ran(key: String, date: String) = PlanProgress(
        planId = plan.id,
        updatedAt = "",
        entries = listOf(
            PlanProgressEntry(key, date, 0, PlanSessionStatus.COMPLETED, activityId = "7", source = PlanProgressSource.MATCHER)
        ),
        overrides = emptyList()
    )
}
