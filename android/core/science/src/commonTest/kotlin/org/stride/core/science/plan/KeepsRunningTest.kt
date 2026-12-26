package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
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

    private fun planFor(distance: RaceDistance, weeks: Int, km: Double, runDays: Int): TrainingPlan? {
        val history = disruptionLived(disruptionHandPlan(listOf("RQEEERL")), km, D_START, 0).runs
        val vdot = GivenVdot(48.0, VdotSource.RACE)
        val inputs = DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(D_START, -1), currentVdot = vdot)
        val date = DateKeys.addDays(D_START, weeks * 7 - 1)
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
}
