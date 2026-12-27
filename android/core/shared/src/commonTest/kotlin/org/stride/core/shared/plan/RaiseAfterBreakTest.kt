package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.PlanEditOptions
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.editPlan
import org.stride.core.science.plan.newRaceMinDays
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.science.vdot.resolveCurrentVdot

/**
 * A VDOT raise three weeks after 7 days off, close to the race: the runner is well again, so their runs until the race stay
 * (packages/core/test/checkpoints.test.ts, "a raise three weeks after a break"). The daily loop leaves the VDOT alone in the
 * taper, so here the athlete taps "Re-plan now".
 */
class RaiseAfterBreakTest {
    private class Scene(
        val km: Double,
        val vdot: Double,
        val trialSec: Double,
        val days: PlanPreferences,
        val race: String,
        val today: String,
        val moved: String? = null
    )

    private fun history(km: Double) = (1..42).filter { it % 7 != 0 && it % 7 != 3 }
        .map { PlanHistoryRun(DateKeys.addDays(START, -it), (if (it % 7 == 1) km * 0.3 else km * 0.7 / 4) * 1000, "run") }

    private fun planOf(distance: RaceDistance, s: Scene): TrainingPlan {
        val vdot = GivenVdot(s.vdot, VdotSource.RACE)
        val inputs = DanielsPlanInputsParams(AthleteProfile(), history(s.km), DateKeys.addDays(START, -1), currentVdot = vdot)
        val goal = RaceGoal(distance, name = "race", date = s.race, preferences = s.days)
        val params = AthletePlanParams(goal = goal, startDate = START, weeks = 12, asOf = START, planId = "p")
        return buildAthletePlan(danielsPlanInputs(inputs), params).result.plan
    }

    private fun metres(p: TrainingPlan, from: String): Map<String, Double> = planSessions(p)
        .filter { it.date >= from && it.session.type != WorkoutType.RACE }
        .groupBy { it.date }
        .mapValues { (_, on) -> on.sumOf { it.session.targetDistanceM ?: 0.0 } }
        .filterValues { it > 0 }

    private fun check(distance: RaceDistance, s: Scene) {
        val built = planOf(distance, s)
        fun off(d: String) = d >= DateKeys.addDays(s.today, -28) && d < DateKeys.addDays(s.today, -21)
        val before = planSessions(built).filter { it.date < s.today }
        val ran = before.filter { !off(it.date) && (it.session.targetDistanceM ?: 0.0) > 0 }
        val runs = history(s.km) + ran.map { PlanHistoryRun(it.date, it.session.targetDistanceM!!, "run") }
        val entries = before.map {
            val done = it in ran
            PlanProgressEntry(
                key = it.key,
                date = it.date,
                index = it.index,
                status = if (done) PlanSessionStatus.COMPLETED else PlanSessionStatus.MISSED,
                activityId = if (done) "a-${it.key}" else null,
                actualDistanceM = if (done) it.session.targetDistanceM else null,
                source = PlanProgressSource.MATCHER
            )
        }
        val progress = PlanProgress(built.id, s.today, entries)
        val opts = PlanEditOptions(s.today, AthleteProfile(), runs, GivenVdot(s.vdot, VdotSource.RACE))
        val plan = s.moved?.let { assertNotNull(editPlan(built, progress, PlanEditRequest.Goal(date = it), opts).plan) } ?: built
        val trial = VdotTimeTrial("tt1", DateKeys.addDays(s.today, -1), 5000.0, s.trialSec)
        val known = VdotProfileInput(s.vdot, DateKeys.addDays(START, -1))
        val inputs = AdaptInputs(
            profile = AthleteProfile(),
            runs = runs,
            progress = progress,
            training = runs.map { TrainingDay(it.date, it.distanceM / 3) },
            resolved = resolveCurrentVdot(ResolveVdotInput(asOf = s.today, timeTrials = listOf(trial), profile = known)),
            wellness = emptyList(),
            flags = emptyList(),
            readiness = emptyMap(),
            rampLoads = emptyList()
        )
        val r = PlanAdapt.replanNow(AdaptPlan(plan, PlanGuardrailContext()), inputs, null, s.today)
        val next = assertIs<ManualReplan.Replanned>(r, "$distance").next.plan
        assertNotNull(next.checkpoints, "$distance: no raise")
        val was = metres(plan, s.today)
        val now = metres(next, s.today)
        assertTrue(was.size > 2, "$distance: $was")
        assertEquals(was.keys, now.keys, "$distance")
        for ((date, m) in now) assertTrue(m <= was.getValue(date) + 1, "$distance $date: $m m, had ${was[date]}")
    }

    /** Further away than a taper is long, the days are planned anew. */
    private fun checkAll(s: Scene) {
        val left = DateKeys.daysBetween(s.today, s.moved ?: s.race)
        val close = distances.filter { (_, metres) -> left < newRaceMinDays(metres) }.keys
        assertTrue(close.isNotEmpty())
        close.forEach { check(it, s) }
    }

    @Test
    fun theRunsBeforeAMovedRaceStay() = checkAll(
        Scene(35.0, 36.0, 1524.0, PlanPreferences(5, longRunDay = 7), "2026-05-29", "2026-05-26", moved = "2026-06-02")
    )

    @Test
    fun theRunsBeforeTheRaceStay() = checkAll(
        Scene(15.0, 50.0, 1149.0, PlanPreferences(6, longRunDay = 6), "2026-05-24", "2026-05-11")
    )

    private val distances = mapOf(RaceDistance.FIVE_K to 5000.0, RaceDistance.TEN_K to 10_000.0) +
        mapOf(RaceDistance.HALF to 21_097.5, RaceDistance.MARATHON to 42_195.0)

    private companion object {
        const val START = "2026-03-02"
    }
}
