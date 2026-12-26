package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/**
 * Close to the race an edit only ever takes running away, but not all of it: a healthy runner still runs on the days they
 * had (packages/core/test/plan-edit.guardrail.test.ts, "a healthy runner keeps running until the race").
 */
class KeepsRunningTest {
    private class Case(val plan: TrainingPlan, val km: Double, val left: Int) {
        val race = plan.goal.date!!
        val asOf = DateKeys.addDays(race, -left)
        val lived = disruptionLived(plan, km, asOf, 0)

        fun edit(q: PlanEditRequest, vdot: Double) =
            editPlan(plan, lived.progress, q, PlanEditOptions(asOf, AthleteProfile(), lived.runs, GivenVdot(vdot, VdotSource.RACE))).plan
    }

    private val goals = listOf(RaceDistance.FIVE_K to 5000.0, RaceDistance.TEN_K to 10_000.0) +
        listOf(RaceDistance.HALF to 21_097.5, RaceDistance.MARATHON to 42_195.0)

    @Suppress("LongParameterList") // the scene, named at the calls that differ
    private fun planFor(
        distance: RaceDistance,
        weeks: Int,
        km: Double,
        runDays: Int,
        extra: Int = 0,
        at: Double = 48.0
    ): TrainingPlan? {
        val history = disruptionLived(disruptionHandPlan(listOf("RQEEERL")), km, D_START, 0).runs
        val vdot = GivenVdot(at, VdotSource.RACE)
        val inputs = DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(D_START, -1), currentVdot = vdot)
        val date = DateKeys.addDays(D_START, weeks * 7 - 1 + extra)
        val goal = RaceGoal(distance, name = "race", date = date, preferences = PlanPreferences(runDaysPerWeek = runDays))
        val params = AthletePlanParams(goal = goal, startDate = D_START, weeks = weeks, asOf = D_START, planId = "p")
        return runCatching { buildAthletePlan(danielsPlanInputs(inputs), params).result.plan }.getOrNull()
    }

    /** Metres and minutes run on each day of [p] from [from] until its race. */
    private fun running(p: TrainingPlan, from: String): Map<String, Pair<Double, Double>> = p.weeks
        .flatMap { w -> w.days.map { planDayDate(p, w, it) to it.sessions.filter { s -> s.type != WorkoutType.RACE } } }
        .filter { (date, _) -> date >= from && date < p.goal.date!! }
        .associate { (date, ss) -> date to (ss.sumOf { it.targetDistanceM ?: 0.0 } to ss.sumOf { it.targetDurationSec ?: 0.0 }) }

    private fun check(c: Case, q: PlanEditRequest, vdot: Double, off: Int?, words: String): Int {
        val saved = running(c.plan, c.asOf)
        val own = saved.filter { (date, run) -> run.first > 0 && DateKeys.isoWeekday(date) != off }
        val next = c.edit(q, vdot).takeIf { own.isNotEmpty() } ?: return 0
        val label = "$words, ${c.left} left, $q at $vdot"
        val now = running(next, c.asOf)
        assertTrue(now.values.any { it.first > 0 }, "$label: no run is left")
        for ((date, run) in now.filterKeys { it < c.race }) {
            val was = saved[date] ?: (0.0 to 0.0)
            assertTrue(run.first <= was.first + 1e-6 && run.second <= was.second + 1e-6, "$label: $date $run > $was")
        }
        val ctx = guardCtx(DisruptionOptions(c.asOf, c.lived.runs), c.asOf)
        val accepted = assertNotNull(acceptedFindings(next, c.lived.progress, c.asOf, ctx, rebuiltFrom = c.plan), "$label: not stored")
        assertTrue(validatePlan(next, ctx.copy(accepted = accepted)).valid, label)
        return 1
    }

    @Test
    fun aHealthyRunnerKeepsRunningUntilTheRace() {
        var edits = 0
        for ((distance, metres) in goals) {
            for ((weeks, km, runDays) in listOf(Triple(6, 25.0, 3), Triple(12, 60.0, 3), Triple(16, 80.0, 6))) {
                val plan = planFor(distance, weeks, km, runDays) ?: continue
                val words = "$distance $weeks weeks $km km"
                val min = newRaceMinDays(metres)
                for (c in (4 until min).map { Case(plan, km, it) }) {
                    // Later, but still too close for a new taper.
                    edits +=
                        (1..4).filter {
                            c.left + it < min
                        }.sumOf { check(c, PlanEditRequest.Goal(date = DateKeys.addDays(c.race, it)), 48.0, null, words) }
                    edits += (1..5).sumOf { check(c, PlanEditRequest.Days(unavailableDays = listOf(it)), 48.0, it, words) }
                    edits += (1..5).sumOf { check(c, PlanEditRequest.Days(unavailableDays = listOf(it)), 50.0, it, words) }
                }
            }
        }
        assertTrue(edits > 200, "$edits")
    }

    private fun refilled(p: TrainingPlan?) = p?.weeks.orEmpty()
        .filter { w -> w.days.any { d -> d.sessions.any { "Easy running on a day you already had" in it.rationale } } }

    @Test
    fun noMoreDaysAreFilledThanTheRunnerAsksFor() {
        var weeks = 0
        for ((distance, _) in goals) {
            val plan = assertNotNull(planFor(distance, 8, 25.0, 6))
            for (c in (3..13).map { Case(plan, 25.0, it) }) {
                for (asked in 3..5) {
                    for (w in refilled(c.edit(PlanEditRequest.Days(runDaysPerWeek = asked), 48.0))) {
                        weeks++
                        val running = w.days.count { d -> d.sessions.any(::isAdaptableRun) }
                        assertTrue(running <= asked, "$distance, ${c.left} left: $running days, $asked asked")
                    }
                }
            }
        }
        assertTrue(weeks > 0)
    }

    @Test
    fun noRunIsPutBackWhilePainHoldsDays() {
        var healthy = 0
        for ((distance, _) in goals) {
            val plan = assertNotNull(planFor(distance, 12, 60.0, 5))
            for (c in (5..11).map { Case(plan, 60.0, it) }) {
                val opts = PlanEditOptions(c.asOf, AthleteProfile(), c.lived.runs, GivenVdot(48.0, VdotSource.RACE))
                val report = PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false)
                val sore = painCheckIn(plan, c.lived.progress, report, opts).plan ?: continue
                for (q in (1..3).map { PlanEditRequest.Goal(date = DateKeys.addDays(c.race, it)) }) {
                    healthy += refilled(c.edit(q, 48.0)).size
                    assertTrue(refilled(editPlan(sore, c.lived.progress, q, opts).plan).isEmpty(), "$distance, ${c.left} left, $q")
                }
            }
        }
        assertTrue(healthy > 0)
    }

    @Test
    fun aWeekdayTakenOffIsARestDayThisWeekToo() {
        val plan = assertNotNull(planFor(RaceDistance.FIVE_K, 12, 60.0, 6))
        val c = Case(plan, 60.0, DateKeys.daysBetween("2026-05-15", plan.goal.date!!))
        fun saturday(p: TrainingPlan) = running(p, c.asOf).getValue("2026-05-16").first
        assertTrue(saturday(plan) > 0)
        assertEquals(0.0, saturday(assertNotNull(c.edit(PlanEditRequest.Days(unavailableDays = listOf(6)), 48.0))))
    }

    /** [c] without the runs of the [off] days that ended [back] days before the re-plan. */
    private fun without(c: Case, off: Int, back: Int): DisruptionLived {
        fun lost(d: String) = d >= DateKeys.addDays(c.asOf, -back - off) && d < DateKeys.addDays(c.asOf, -back)
        val entries = c.lived.progress.entries.map {
            if (lost(it.date)) it.copy(status = PlanSessionStatus.MISSED, activityId = null, actualDistanceM = null) else it
        }
        return c.lived.copy(runs = c.lived.runs.filterNot { lost(it.date) }, progress = c.lived.progress.copy(entries = entries))
    }

    private fun answered(c: Case, lived: DisruptionLived) {
        val vdot = GivenVdot(41.0, VdotSource.RACE)
        val opts = PlanEditOptions(c.asOf, AthleteProfile(), lived.runs, vdot)
        // Any exception but the refusal fails the test.
        for (later in listOf(0, 1, 3)) {
            editPlan(c.plan, lived.progress, PlanEditRequest.Goal(date = DateKeys.addDays(c.race, later)), opts)
        }
        try {
            replan(c.plan, lived.progress, ReplanOptions(c.asOf, AthleteProfile(), lived.runs, currentVdot = vdot))
        } catch (e: ReplanException) {
            assertTrue(e.message.orEmpty().isNotEmpty())
        }
    }

    @Test
    fun everyRePlanAndEditAfterABreakIsAPlanOrARefusal() {
        for ((distance, _) in goals) {
            val plan = assertNotNull(planFor(distance, 16, 25.0, 3, extra = 1, at = 41.0))
            for (c in listOf(1, 2, 4, 6, 8).map { Case(plan, 25.0, it) }) {
                for ((off, back) in listOf(14 to 4, 28 to 1)) answered(c, without(c, off, back))
            }
        }
    }
}
