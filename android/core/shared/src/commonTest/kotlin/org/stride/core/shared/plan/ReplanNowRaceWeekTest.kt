package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertIs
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
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotSource

/**
 * "Re-plan now" in race week: a run already done can be more than its share of a week that got lighter. No re-plan can
 * change that, so the new plan is saved with it.
 */
class ReplanNowRaceWeekTest {
    private fun history(km: Double) = (1..42).filter { it % 7 !in listOf(0, 3) }
        .map { PlanHistoryRun(DateKeys.addDays(START, -it), (if (it % 7 == 1) km * 0.3 else km * 0.7 / 4) * 1000, "run") }

    private fun plan(distance: RaceDistance, weeks: Int, km: Double, runDays: Int): TrainingPlan {
        val inputs = DanielsPlanInputsParams(AthleteProfile(), history(km), DateKeys.addDays(START, -1), currentVdot = VDOT)
        val date = DateKeys.addDays(START, weeks * 7 - 1)
        val goal = RaceGoal(distance, name = "race", date = date, preferences = PlanPreferences(runDaysPerWeek = runDays))
        val params = AthletePlanParams(goal = goal, startDate = START, weeks = weeks, asOf = START, planId = "p")
        return buildAthletePlan(danielsPlanInputs(inputs), params).result.plan
    }

    /** Every session before [today] run as planned. */
    private fun inputs(plan: TrainingPlan, km: Double, today: String): AdaptInputs {
        val done = planSessions(plan).filter { it.date < today && it.session.type != WorkoutType.REST }
        val entries = done.map {
            PlanProgressEntry(
                key = it.key,
                date = it.date,
                index = it.index,
                status = PlanSessionStatus.COMPLETED,
                activityId = "a-${it.key}",
                actualDistanceM = it.session.targetDistanceM,
                source = PlanProgressSource.MATCHER
            )
        }
        return AdaptInputs(
            profile = AthleteProfile(),
            runs = history(km) + done.map { PlanHistoryRun(it.date, it.session.targetDistanceM ?: 0.0, "run") },
            progress = PlanProgress(plan.id, today, entries),
            training = done.map { TrainingDay(it.date, 1800.0) },
            resolved = VdotResolution(48.0, null, VdotSource.RACE, null, null, null, false, emptyList(), emptyList(), emptyList()),
            wellness = emptyList(),
            flags = emptyList(),
            readiness = emptyMap(),
            rampLoads = emptyList()
        )
    }

    @Test
    fun aRunAlreadyDoneIsNoReasonToRefuse() {
        var kept = 0
        for (distance in listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)) {
            for ((weeks, km, runDays) in listOf(Triple(6, 25.0, 3), Triple(8, 25.0, 4), Triple(12, 40.0, 5), Triple(16, 80.0, 3))) {
                val plan = plan(distance, weeks, km, runDays)
                for (left in 1..6) {
                    val today = DateKeys.addDays(plan.goal.date!!, -left)
                    val stored = AdaptPlan(plan, PlanGuardrailContext())
                    val result = PlanAdapt.replanNow(stored, inputs(plan, km, today), null, today)
                    val label = "$distance $weeks weeks $km km, $runDays days, $left left"
                    val next = assertIs<ManualReplan.Replanned>(result, label).next
                    assertTrue(validatePlan(next.plan, next.context).valid, label)
                    if (!next.context.accepted.isNullOrEmpty()) kept++
                }
            }
        }
        assertTrue(kept > 0, "no run was over its share of the week")
    }

    private companion object {
        const val START = "2026-03-02"
        val VDOT = GivenVdot(48.0, VdotSource.RACE)
    }
}
