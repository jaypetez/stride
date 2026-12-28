package org.stride.core.science.plan

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.vdot.VdotSource

/**
 * Weeks that are over count as they are: a repair never cuts them first, so they do not pull the weeks ahead down
 * (#1306, #1315), and no limit on the real runs gets looser. An easy run takes no more than 150 min from a capped long
 * run (#1319). Mirrors packages/core/test/finished-weeks.guardrail.test.ts.
 */
class FinishedWeeksTest {
    /** The race moves by [move] days on [asOf]; the long run of [late] was done a day late. */
    private data class Case(
        val km: Double,
        val runDays: Int,
        val longDay: Int,
        val asOf: String,
        val move: Int,
        val late: String? = null,
        val vdot: Double = 50.0
    )

    private class Moved(val next: TrainingPlan, val runs: List<PlanHistoryRun>, val progress: PlanProgress)

    private val weeks = 16
    private val race = DateKeys.addDays(REPLAN_START, weeks * 7 - 1)

    /** The three plans of #1315. The rebuilt 7 weeks held 37, 34 and 41% of the saved ones. */
    private val light = listOf(
        Case(35.0, 4, 7, "2026-03-17", -3, late = "2026-03-15"),
        Case(35.0, 4, 7, "2026-04-07", -3),
        Case(90.0, 5, 7, "2026-03-20", 2, late = "2026-03-15")
    )

    /** The plan of #1319. */
    private val longEasy = Case(105.0, 4, 3, "2026-06-01", -1, vdot = 52.0)

    private fun build(c: Case, longer: Boolean = false): TrainingPlan {
        val inputs = danielsPlanInputs(
            DanielsPlanInputsParams(
                profile = AthleteProfile(),
                runs = replanHistory(c.km),
                asOf = DateKeys.addDays(REPLAN_START, -1),
                currentVdot = GivenVdot(c.vdot, VdotSource.RACE)
            )
        )
        val preferences = PlanPreferences(
            runDaysPerWeek = c.runDays,
            longRunDay = c.longDay,
            extraLongRuns = if (longer) true else null
        )
        val goal = RaceGoal(distance = RaceDistance.MARATHON, name = "marathon", date = race, preferences = preferences)
        val params = AthletePlanParams(goal = goal, startDate = REPLAN_START, weeks = weeks, asOf = REPLAN_START, planId = "p")
        return buildAthletePlan(inputs, params).result.plan
    }

    /** [plan] with its race moved. Of the last [missed] weeks only the share [f] was run. */
    private fun moved(c: Case, plan: TrainingPlan, missed: Int = 0, f: Double = 1.0): Moved {
        val from = DateKeys.addDays(c.asOf, -7 * missed)
        val done = planSessions(plan).filter { it.date < c.asOf }.map { s ->
            val date = if (s.date == c.late) DateKeys.addDays(s.date, 1) else s.date
            s to PlanHistoryRun(date, (s.session.targetDistanceM ?: 0.0) * (if (date >= from) f else 1.0), "run")
        }.filter { (_, run) -> run.distanceM > 0 }
        val entries = done.map { (s, run) ->
            PlanProgressEntry(
                s.key,
                s.date,
                s.index,
                PlanSessionStatus.COMPLETED,
                activityId = s.key,
                actualDistanceM = jsRound(run.distanceM),
                source = PlanProgressSource.MATCHER
            )
        }
        val runs = replanHistory(c.km) + done.map { it.second }
        val progress = PlanProgress("p", c.asOf, entries)
        val request = PlanEditRequest.Goal(date = DateKeys.addDays(race, c.move))
        val opts = PlanEditOptions(c.asOf, AthleteProfile(), runs, GivenVdot(c.vdot, VdotSource.RACE))
        return Moved(assertNotNull(editPlan(plan, progress, request, opts).plan, "$c"), runs, progress)
    }

    private fun byDate(p: TrainingPlan) = p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it } }.toMap()

    private fun metres(d: PlanDay?): Double =
        d?.sessions.orEmpty().filter { it.type != WorkoutType.RACE }.sumOf { it.targetDistanceM ?: 0.0 }

    private fun sevenWeeks(p: TrainingPlan, asOf: String): Double {
        val days = byDate(p)
        return (0..48).sumOf { metres(days[DateKeys.addDays(asOf, it)]) }
    }

    /** The most 7 days may hold now after the runs really done, and the 7 days of the first 4 weeks over that limit. */
    private fun overRealRuns(m: Moved, asOf: String): Pair<Double, List<String>> {
        val ran = m.runs.groupBy { it.date }.mapValues { (_, r) -> r.sumOf { it.distanceM } }
        val days = byDate(m.next)
        fun seven(end: String) = (0..6).map { DateKeys.addDays(end, -it) }
            .sumOf { if (it < asOf) ran[it] ?: 0.0 else metres(days[it]) }
        fun most(n: Int) = (1..n).maxOf { seven(DateKeys.addDays(asOf, -it)) }
        val before = most(42)
        val recent = most(8)
        // After a break only the last 14 days count, and never more than before it.
        val cap = if (recent < 0.75 * before) min(max(1.3 * recent, 20_000.0), before) else max(1.3 * before, 20_000.0)
        val over = (0..27).filter { k ->
            val steps = if (k < 14) 0 else (k - 14) / 7 + 1
            seven(DateKeys.addDays(asOf, k)) > cap * 1.3.pow(steps) + 100
        }
        return cap to over.map { DateKeys.addDays(asOf, it) }
    }

    @Test
    fun finishedWeeksDoNotPullTheWeeksAheadDown() {
        for (c in light) {
            val plan = build(c)
            val m = moved(c, plan)
            val share = sevenWeeks(m.next, c.asOf) / sevenWeeks(plan, c.asOf)
            assertTrue(share > 0.85, "$c: $share")
            assertEquals(emptyList(), overRealRuns(m, c.asOf).second, "$c")
            val ctx = PlanGuardrailContext(recentRuns = m.runs.map { RecentRun(it.date, jsRound(it.distanceM)) })
            assertNotNull(acceptedFindings(m.next, m.progress, c.asOf, ctx, plan), "$c")
            // What is over stays as it was.
            val now = byDate(m.next)
            for ((date, d) in byDate(plan).filterKeys { it < c.asOf }) assertEquals(d.sessions, now[date]?.sessions, "$c $date")
        }
    }

    private fun tss(w: PlanWeek): Double = w.days.sumOf { d -> d.sessions.sumOf { it.targetTss ?: 0.0 } }

    /** [w] with its sessions of [only] made [f] times as long. */
    private fun times(w: PlanWeek, f: Double, only: (WorkoutType) -> Boolean): PlanWeek {
        val days = w.days.map { d ->
            d.copy(
                sessions = d.sessions.map { s ->
                    if (only(s.type)) {
                        s.copy(
                            targetDistanceM = (s.targetDistanceM ?: 0.0) * f,
                            targetDurationSec = (s.targetDurationSec ?: 0.0) * f,
                            targetTss = (s.targetTss ?: 0.0) * f
                        )
                    } else {
                        s
                    }
                }
            )
        }
        val next = w.copy(days = days)
        return next.copy(targetTss = tss(next))
    }

    @Test
    fun aRepairNeitherChangesFinishedWeeksNorCountsThemAsLess() {
        val plan = build(light[0])
        // A long run done in week 2 that was far over its share, and a week 3, ahead, that jumps.
        val bent = plan.copy(
            weeks = plan.weeks.map { w ->
                when (w.weekNumber) {
                    2 -> times(w, 2.0) { it == WorkoutType.LONG }
                    3 -> times(w, 1.8) { true }
                    else -> w
                }
            }
        )
        fun over(p: TrainingPlan) = p.weeks.filter { it.weekNumber < 3 }
        fun week(p: TrainingPlan, n: Int) = p.weeks.first { it.weekNumber == n }
        val most = tss(week(bent, 2)) * 1.35
        assertTrue(tss(week(bent, 3)) > most)

        val repaired = repairPlan(bent, free = { w, _ -> w.weekNumber >= 3 }).plan
        assertEquals(over(bent), over(repaired))
        val now = tss(week(repaired, 3))
        assertTrue(now <= most + 1 && now > most * 0.8, "$now, at most $most")
        // Without the days that are over the repair may cut week 2.
        assertNotEquals(over(bent), over(repairPlan(bent).plan))
    }

    @Test
    fun missedWeeksBringNoLoadBackThatWasNotRun() {
        for (c in light) {
            val plan = build(c)
            val all = moved(c, plan)
            for ((missed, f) in listOf(1 to 0.0, 2 to 0.0, 3 to 0.5)) {
                val less = moved(c, plan, missed, f)
                val label = "$c, $missed weeks at $f"
                val (cap, over) = overRealRuns(less, c.asOf)
                assertEquals(emptyList(), over, label)
                assertTrue(cap <= overRealRuns(all, c.asOf).first + 1, label)
                assertTrue(sevenWeeks(less.next, c.asOf) < sevenWeeks(all.next, c.asOf), label)
            }
        }
    }

    /** The runs of [p] from [from] on, but the long ones, of over 150 min. */
    private fun tooLong(p: TrainingPlan, from: String): List<String> = planSessions(p)
        .filter { it.date >= from && it.session.type !in setOf(WorkoutType.LONG, WorkoutType.RACE, WorkoutType.REST) }
        .filter { (it.session.targetDurationSec ?: 0.0) > 150 * 60 }
        .map { "${it.date} ${it.session.type} ${it.session.targetDurationSec} s" }

    @Test
    fun anEasyRunBesideACappedLongRunStaysWithin150Minutes() {
        for (longer in listOf(false, true)) {
            val next = moved(longEasy, build(longEasy, longer)).next
            assertEquals(emptyList(), tooLong(next, longEasy.asOf), "longer long runs: $longer")
        }
        // New plans: slow runners with few days had one of 155 min.
        for (longDay in listOf(3, 7)) {
            val plan = build(longEasy.copy(km = 60.0, runDays = 3, vdot = 35.0, longDay = longDay))
            assertEquals(emptyList(), tooLong(plan, REPLAN_START), "long run on day $longDay")
        }
    }
}
