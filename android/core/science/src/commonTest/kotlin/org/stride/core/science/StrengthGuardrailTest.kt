package org.stride.core.science

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.stride.core.science.coach.isHardOrLong
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.strength.StrengthInput
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.strength.strengthOutlook
import org.stride.core.science.strength.strengthWeek
import org.stride.core.science.strength.validateStrengthWeek
import org.stride.core.science.util.DateKeys

/**
 * Guardrail test for the strength scheduler (AGENTS.md rule 2), as packages/core/test/strength.guardrail.test.ts: on
 * every plan, strength stays off the day before hard running, off rest and long days and out of race week.
 */
class StrengthGuardrailTest {
    private val start = "2026-03-02"

    private fun plan(distance: RaceDistance, weeks: Int, runDays: Int, kind: PlanKind = PlanKind.RACE): TrainingPlan = buildDanielsPlan(
        DanielsPlanParams(
            goal = RaceGoal(distance = distance, date = DateKeys.addDays(start, weeks * 7 - 1).takeIf { kind == PlanKind.RACE }),
            preferences = PlanPreferences(runDaysPerWeek = runDays),
            vdot = 48.0,
            recentWeeklyKm = 50.0,
            startDate = start,
            weeks = weeks,
            asOf = "${start}T08:00:00Z",
            planId = "plan-strength",
            kind = kind
        )
    ).plan

    private val plans = listOf(RaceDistance.FIVE_K, RaceDistance.HALF, RaceDistance.MARATHON)
        .flatMap { d -> listOf(3, 4, 5, 6, 7).map { plan(d, weeks = 16, runDays = it) } } +
        plan(RaceDistance.TEN_K, weeks = 8, runDays = 5, kind = PlanKind.BUILD)

    private fun input(plan: TrainingPlan, asOf: String, sessions: Int = 3) = StrengthInput(
        asOf = asOf,
        preferences = StrengthPreferences(sessionsPerWeek = sessions, startedOn = "2026-01-05"),
        plan = plan
    )

    private fun TrainingPlan.types(date: String): List<WorkoutType> =
        weeks.flatMap { it.days }.filter { it.date == date }.flatMap { d -> d.sessions.map { it.type } }

    private fun check(plan: TrainingPlan, sessions: Int): Int {
        val end = DateKeys.addDays(start, plan.weeks.size * 7 - 1)
        val dates = (0..plan.weeks.size + 1).flatMap { w ->
            val input = input(plan, DateKeys.addDays(start, w * 7), sessions)
            val week = strengthWeek(input)
            assertEquals(emptyList(), validateStrengthWeek(week, input))
            // Two a week at most, also for a stored preference of three.
            assertTrue(week.days.size <= minOf(2, sessions))
            week.days.map { it.date }
        }
        dates.forEach { date ->
            val today = plan.types(date)
            assertTrue(date > end || today.any { it != WorkoutType.REST }, "rest day $date")
            assertTrue(WorkoutType.LONG !in today, "long day $date")
            assertTrue(plan.types(DateKeys.addDays(date, 1)).none(::isHardOrLong), "before hard running $date")
            if (plan.kind != PlanKind.BUILD) assertTrue(DateKeys.daysBetween(date, end) !in -7..6, "race $date")
        }
        assertTrue(dates.zipWithNext().all { (a, b) -> DateKeys.daysBetween(a, b) >= 2 })
        return dates.size
    }

    @Test
    fun staysClearOfHardRunningRestDaysAndRaces() {
        val scheduled = plans.sumOf { plan -> (0..3).sumOf { check(plan, it) } }
        assertTrue(scheduled > 300, "only $scheduled sessions scheduled")
    }

    @Test
    fun signalsOnlyTakeSessionsAway() {
        val plan = plans[2]
        (0 until 28).forEach { i ->
            val base = input(plan, DateKeys.addDays(start, i))
            val normal = strengthOutlook(base).week.days
            listOf(base.copy(lowReadiness = true), base.copy(ill = true), base.copy(halted = true), base.copy(painOn = base.asOf)).forEach {
                val eased = strengthOutlook(it)
                assertEquals(emptyList(), validateStrengthWeek(eased.week, it))
                assertEquals(normal.map { d -> d.date to d.sessionId }, eased.week.days.map { d -> d.date to d.sessionId })
                assertTrue((eased.today?.status ?: StrengthStatus.DROPPED) == StrengthStatus.DROPPED)
            }
        }
    }
}
