package org.stride.core.science.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/**
 * No run is a few metres long, or less (#1201, packages/core/test/small-runs.guardrail.test.ts): in what is left of a small
 * week the share of the long run shrank it to a few metres, or below zero. It is a rest day now.
 */
class SmallRunsTest {
    private val goals = listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)

    private fun sessions(p: TrainingPlan) = p.weeks.flatMap { w -> w.days.flatMap { d -> d.sessions.map { planDayDate(p, w, d) to it } } }

    private fun tooShort(p: TrainingPlan, label: String) = sessions(p)
        .filter { (_, s) -> isAdaptableRun(s) }
        .filter { (_, s) -> (s.targetDistanceM ?: 0.0) < REPLAN_GONE_RUN_M }
        .map { (date, s) -> "$label: $date ${s.title} ${s.targetDistanceM} m" }

    private fun build(distance: RaceDistance, weeks: Int, km: Double, vdot: GivenVdot, runDays: Int): TrainingPlan {
        val history = disruptionLived(disruptionHandPlan(listOf("RQEEERL")), km, D_START, 0).runs
        val inputs = DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(D_START, -1), currentVdot = vdot)
        val goal = RaceGoal(
            distance,
            name = "race",
            date = DateKeys.addDays(D_START, weeks * 7 - 1),
            preferences = PlanPreferences(runDaysPerWeek = runDays)
        )
        val params = AthletePlanParams(goal = goal, startDate = D_START, weeks = weeks, asOf = D_START, planId = "p")
        return buildAthletePlan(danielsPlanInputs(inputs), params).result.plan
    }

    /** [plan] re-planned and edited on a day of it. */
    private fun rebuilt(plan: TrainingPlan, km: Double, vdot: GivenVdot, asOf: String, rnd: Random): Map<String, TrainingPlan> {
        val lived = disruptionLived(plan, km, asOf, listOf(0, 3).random(rnd))
        val opts = PlanEditOptions(asOf, AthleteProfile(), lived.runs, vdot)
        val edits = listOf(-3, -1, 2, 3, 4, 7).map { PlanEditRequest.Goal(date = DateKeys.addDays(plan.goal.date!!, it)) } +
            PlanEditRequest.Days(runDaysPerWeek = (3..7).random(rnd))
        val again = replan(plan, lived.progress, ReplanOptions(asOf, AthleteProfile(), lived.runs, currentVdot = vdot)).plan
        return edits.mapNotNull { q -> editPlan(plan, lived.progress, q, opts).plan?.let { "$q" to it } }.toMap() + ("re-plan" to again)
    }

    @Test
    fun noRunIsAFewMetresLong() {
        val rnd = Random(1201)
        val short = mutableListOf<String>()
        for (distance in goals) {
            for (km in listOf(15.0, 18.0, 22.0, 26.0, 30.0)) {
                for (runDays in 3..7) {
                    val weeks = listOf(6, 10, 16).random(rnd)
                    val vdot = GivenVdot(listOf(32.0, 40.0, 48.0, 55.0).random(rnd), VdotSource.RACE)
                    val plan = build(distance, weeks, km, vdot, runDays)
                    val asOf = DateKeys.addDays(D_START, weeks * 7 - 2 - rnd.nextInt(weeks * 7 - 3))
                    val label = "$distance $weeks weeks $km km $runDays days ${vdot.vdot} as of $asOf"
                    short += tooShort(plan, label)
                    for ((words, p) in rebuilt(plan, km, vdot, asOf, rnd)) {
                        short += tooShort(p, "$label, $words")
                    }
                }
            }
        }
        assertEquals(emptyList(), short)
    }
}
