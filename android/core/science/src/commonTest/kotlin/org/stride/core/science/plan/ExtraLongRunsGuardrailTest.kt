package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound

/** The limits of the longer marathon long runs (#1219). Mirrors packages/core/test/extra-long-runs.guardrail.test.ts. */
class ExtraLongRunsGuardrailTest {
    private val start = "2026-03-02"

    private fun build(km: Double, vdot: Double, weeks: Int = 18, runDays: Int = 5, on: Boolean = true) = buildDanielsPlan(
        DanielsPlanParams(
            goal = RaceGoal(distance = RaceDistance.MARATHON, date = DateKeys.addDays(start, weeks * 7 - 1)),
            preferences = PlanPreferences(runDaysPerWeek = runDays, longRunDay = 7, extraLongRuns = if (on) true else null),
            vdot = vdot,
            recentWeeklyKm = km,
            longestRecentRunM = 22_000.0,
            startDate = start,
            weeks = weeks,
            asOf = start,
            planId = "p"
        )
    )

    private fun longOf(week: PlanWeek) = week.days.flatMap { it.sessions }.firstOrNull { it.type == WorkoutType.LONG }
    private fun metres(week: PlanWeek) = week.days.flatMap { it.sessions }
        .filter { it.type != WorkoutType.REST && it.type != WorkoutType.RACE }.sumOf { it.targetDistanceM ?: 0.0 }

    @Test
    fun onlyMarkedLongRunsGrowAndInsideTheirOwnLimits() {
        val cases = listOf(55.0, 75.0, 120.0).flatMap { km ->
            listOf(38.0, 50.0).flatMap { vdot ->
                listOf(4, 5).flatMap { days -> listOf(12, 18).map { Case(km, vdot, days, it) } }
            }
        }
        assertTrue(cases.count { check(it) } > 0)
    }

    private data class Case(val km: Double, val vdot: Double, val days: Int, val weeks: Int)

    /** Checks the plan of [c] with and without the option; true when it has the longer runs. */
    private fun check(c: Case): Boolean {
        val today = build(c.km, c.vdot, c.weeks, c.days, on = false)
        val asked = build(c.km, c.vdot, c.weeks, c.days)
        val answer = assertNotNull(asked.extraLongRuns, "$c")
        assertNull(today.extraLongRuns, "$c")
        if (!answer.on) {
            assertEquals(today.plan, asked.plan, "$c")
            assertTrue(!answer.reason.isNullOrEmpty(), "$c")
            return false
        }
        assertTrue(validateDanielsPlan(asked.plan, asked.guardrailContext).valid, "$c")
        val (marked, others) = asked.plan.weeks.partition { it.extraLongRun == true }
        val real = marked.filter { (longOf(it)?.targetDistanceM ?: 0.0) >= EXTRA_LONG_RUN_MIN_M }
        assertTrue(real.size in 1..3, "$c")
        assertTrue(real.all { c.weeks - it.weekNumber + 1 in EXTRA_LONG_RUN_WEEKS_OUT }, "$c")
        for (w in marked) {
            val long = assertNotNull(longOf(w), "$c")
            val longM = assertNotNull(long.targetDistanceM, "$c")
            assertTrue(longM <= EXTRA_LONG_RUN_MAX_M, "$c")
            assertTrue(assertNotNull(long.targetDurationSec) <= EXTRA_LONG_RUN_MAX_SEC, "$c")
            assertTrue(longM <= metres(w) * EXTRA_LONG_RUN_FRACTION + CAP_TOLERANCE_M, "$c")
            assertTrue(metres(asked.plan.weeks[w.weekNumber]) <= metres(w) * EXTRA_LONG_RUN_NEXT_WEEK_FRACTION + 100, "$c")
        }
        for (w in others) {
            val cap = danielsVolumeCaps(metres(w)).longM + CAP_TOLERANCE_M
            assertTrue((longOf(w)?.targetDistanceM ?: 0.0) <= cap, "$c, week ${w.weekNumber}")
        }
        assertEquals(today.plan.weeks.takeLast(3), asked.plan.weeks.takeLast(3), "$c")
        return true
    }

    @Test
    fun whoMayHaveThem() {
        val ready = ExtraLongRunCheck(
            marathon = true, weeks = 18, runDays = 4, recentWeeklyKm = 55.0, peakKm = 70.0, minRunSec = 10_800.0,
            longestRecentM = 18_000.0, underWay = false, imperial = false
        )
        assertNull(extraLongRunRefusal(ready))
        val no = mapOf(
            ready.copy(recentWeeklyKm = 54.9) to ExtraLongRunRefusal.WEEKLY_KM,
            ready.copy(runDays = 3) to ExtraLongRunRefusal.RUN_DAYS,
            ready.copy(minRunSec = 10_801.0) to ExtraLongRunRefusal.OVER_TIME,
            ready.copy(peakKm = 69.9) to ExtraLongRunRefusal.OVER_SHARE,
            ready.copy(longestRecentM = 17_999.0) to ExtraLongRunRefusal.LONGEST_RUN,
            ready.copy(weeks = 3) to ExtraLongRunRefusal.RACE_TOO_CLOSE,
            ready.copy(marathon = false) to ExtraLongRunRefusal.NOT_MARATHON
        )
        for ((check, want) in no) assertEquals(want, extraLongRunRefusal(check))
    }

    @Test
    fun theLimitsOfAMarkedWeek() {
        assertEquals(28_000.0, longRunLimits(70_000.0, true).maxM)
        assertEquals(32_000.0, longRunLimits(100_000.0, true).maxM)
        assertEquals(17_500.0, longRunLimits(70_000.0, false).maxM)
    }

    private fun run(type: WorkoutType, m: Double) =
        makeSession(type, m / 180, 3.8).copy(targetDistanceM = m, targetDurationSec = jsRound(m / 3))

    /** A week of four runs of [type] over [km] and, when it is not 0, a long run of [longKm]. */
    private fun week(n: Int, type: WorkoutType, km: Double, longKm: Double) = PlanWeek(
        weekNumber = n,
        phase = PlanPhase.BUILD,
        focus = "",
        days = listOf(2, 3, 5, 6).map { PlanDay(day = it, sessions = listOf(run(type, km * 250))) } +
            PlanDay(day = 7, sessions = listOf(run(WorkoutType.LONG, longKm * 1000)))
    )

    /** 70 km with a 28 km run, then [next]. */
    private fun two(next: PlanWeek) = TrainingPlan(
        id = "p",
        createdAt = start,
        methodology = PlanMethodology.DANIELS,
        goal = RaceGoal(distance = RaceDistance.MARATHON),
        startDate = start,
        weeks = listOf(week(1, WorkoutType.EASY, 42.0, 28.0).copy(extraLongRun = true), next)
    )

    private fun recoveryErrors(p: TrainingPlan) = validateDanielsCaps(p).count { it.rule == CapRules.LONG_RECOVERY }

    @Test
    fun theWeekAfterALongerLongRunIsEasier() {
        assertEquals(0, recoveryErrors(two(week(2, WorkoutType.EASY, 48.3, 15.0))))
        val over = two(week(2, WorkoutType.EASY, 48.4, 15.0))
        assertEquals(1, recoveryErrors(over))
        assertEquals(0, recoveryErrors(two(over.weeks[1].copy(phase = PlanPhase.TAPER))))

        val eased = easeWeeksAfterLongRuns(over).plan
        assertEquals(0, recoveryErrors(eased))
        assertTrue(metres(eased.weeks[1]) <= 63_001.0)
        assertEquals(over.weeks[0], eased.weeks[0])
    }

    /** No easy running to take: the long run loses its extra, or when it is already run the hard work gives. */
    @Test
    fun theLongRunGivesWhenTheEasyRunsCannot() {
        val heavy = two(week(2, WorkoutType.TEMPO, 55.0, 15.0))
        val back = easeWeeksAfterLongRuns(heavy).plan
        assertNull(back.weeks[0].extraLongRun)
        assertTrue(assertNotNull(longOf(back.weeks[0])?.targetDistanceM) <= longRunLimits(metres(back.weeks[0])).maxM)
        assertEquals(heavy.weeks[1], back.weeks[1])

        val done = easeWeeksAfterLongRuns(heavy) { w, _ -> w.weekNumber == 2 }.plan
        assertEquals(heavy.weeks[0], done.weeks[0])
        assertTrue(metres(done.weeks[1]) <= 63_001.0)
        assertTrue(done.weeks[1].days.flatMap { it.sessions }.none { it.type == WorkoutType.TEMPO })
    }
}
