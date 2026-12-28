package org.stride.core.science.plan

import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.vdot.VdotSource

/**
 * A run done a day early or late counts once, on the day it was run, so the days around a re-plan stay within 1.3 times
 * what was run (#1219). Mirrors packages/core/test/replan-run-on-another-day.guardrail.test.ts.
 */
class RunOnAnotherDayTest {
    private data class Case(
        val km: Double,
        val weeks: Int,
        val shift: Int,
        val runDays: Int,
        val longDay: Int,
        val vdot: Double,
        val share: Double,
        val asOf: String,
        val race: String
    ) {
        val start = DateKeys.addDays(REPLAN_START, shift)
        val before = replanHistory(km).map { it.copy(date = DateKeys.addDays(it.date, shift)) }

        fun plan(): TrainingPlan {
            val inputs = danielsPlanInputs(
                DanielsPlanInputsParams(
                    profile = AthleteProfile(),
                    runs = before,
                    asOf = DateKeys.addDays(start, -1),
                    currentVdot = GivenVdot(vdot, VdotSource.RACE)
                )
            )
            val goal = RaceGoal(
                distance = RaceDistance.MARATHON,
                name = "m",
                date = DateKeys.addDays(start, weeks * 7 - 1),
                preferences = PlanPreferences(runDaysPerWeek = runDays, longRunDay = longDay, extraLongRuns = true)
            )
            return buildAthletePlan(inputs, AthletePlanParams(goal = goal, startDate = start, weeks = weeks, asOf = start, planId = "p"))
                .result.plan
        }
    }

    private val cases = listOf(
        Case(65.0, 16, 0, 5, 6, 48.0, 1.0, "2026-04-23", "2026-06-15"),
        Case(75.0, 20, 6, 4, 6, 58.0, 0.95, "2026-06-16", "2026-07-15"),
        Case(75.0, 18, 6, 4, 3, 48.0, 0.85, "2026-03-29", "2026-07-12")
    )

    private fun done(s: PlannedSession, metres: Double) = PlanProgressEntry(
        s.key,
        s.date,
        s.index,
        PlanSessionStatus.COMPLETED,
        source = PlanProgressSource.MATCHER,
        activityId = s.key,
        actualDistanceM = metres
    )

    @Test
    fun aRunADayOffCountsOnceOnTheDayItWasRun() {
        val plan = cases.first().plan()
        val s = planSessions(plan).first { (it.session.targetDistanceM ?: 0.0) > 0 }
        val ran = PlanProgress("p", s.date, listOf(done(s, 12_000.0)))
        for (shift in -1..1) {
            val day = DateKeys.addDays(s.date, shift)
            val r = metresRunByDay(plan, ran, listOf(RecentRun(day, 12_000.0)))
            assertEquals(mapOf(day to 12_000.0), r.byDay, "$shift")
            assertEquals(if (shift == 0) emptyMap() else mapOf(s.key to day), r.doneElsewhere, "$shift")
        }
        assertEquals(mapOf(s.date to 12_000.0), metresRunByDay(plan, ran, emptyList()).byDay)
    }

    private fun planned(p: TrainingPlan): Map<String, Double> = p.weeks.flatMap { w ->
        w.days.map { d ->
            planDayDate(p, w, d) to d.sessions.filter { it.type != WorkoutType.RACE }.sumOf { it.targetDistanceM ?: 0.0 }
        }
    }.toMap()

    @Test
    fun aRaceMovedAfterALateLongRunKeepsTheLimit() = cases.forEach(::check)

    private fun check(c: Case) {
        val plan = c.plan()
        val runs = c.before.toMutableList()
        val entries = mutableListOf<PlanProgressEntry>()
        var late = 0
        for (s in planSessions(plan)) {
            val target = s.session.targetDistanceM ?: 0.0
            if (s.date >= c.asOf || target <= 0) continue
            val long = s.session.type == WorkoutType.LONG
            val metres = target * if (long) max(c.share, 0.97) else c.share
            val off = if (long && target > 24_000 && DateKeys.addDays(s.date, 1) < c.asOf) 1 else 0
            late += off
            runs += PlanHistoryRun(DateKeys.addDays(s.date, off), metres, "run")
            entries += done(s, jsRound(metres))
        }
        assertTrue(late > 0, "$c")
        val opts = PlanEditOptions(c.asOf, AthleteProfile(), runs, GivenVdot(c.vdot, VdotSource.RACE))
        val next = assertNotNull(
            editPlan(plan, PlanProgress("p", c.asOf, entries), PlanEditRequest.Goal(date = c.race), opts).plan,
            "$c"
        )
        fun seven(days: Map<String, Double>, end: String) = (0..6).sumOf { k ->
            val date = DateKeys.addDays(end, -k)
            if (date < c.asOf) runs.filter { it.date == date }.sumOf { it.distanceM } else days[date] ?: 0.0
        }
        fun most(days: Int) = (1..days).maxOf { seven(emptyMap(), DateKeys.addDays(c.asOf, -it)) }
        val lately = most(8)
        val limit = if (lately < 0.75 * most(42)) min(1.3 * lately, most(42)) else 1.3 * most(42)
        val (now, saved) = planned(next) to planned(plan)
        for (k in 0 until 14) {
            val end = DateKeys.addDays(c.asOf, k)
            assertTrue(seven(now, end) <= max(limit, seven(saved, end)) + 200, "$c, 7 days to $end")
        }
    }
}
