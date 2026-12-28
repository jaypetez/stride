package org.stride.core.science.plan

import kotlin.test.Test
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
 * A rest day the plan had in the 7 days after a long run stays one when the race moves, unless the runner chose other days
 * (#1314). Mirrors packages/core/test/rest-after-long-run.guardrail.test.ts.
 */
class RestAfterLongRunTest {
    private data class Case(val km: Double, val runDays: Int, val longDay: Int, val longer: Boolean)

    private val vdot = GivenVdot(50.0, VdotSource.RACE)
    private val weeks = 16
    private val race = DateKeys.addDays(REPLAN_START, weeks * 7 - 1)
    private val cases = listOf(
        Case(45.0, 4, 7, false),
        Case(65.0, 5, 7, false),
        Case(65.0, 5, 6, true),
        Case(90.0, 4, 3, true)
    )

    private fun build(c: Case): TrainingPlan {
        val inputs = danielsPlanInputs(
            DanielsPlanInputsParams(
                profile = AthleteProfile(),
                runs = replanHistory(c.km),
                asOf = DateKeys.addDays(REPLAN_START, -1),
                currentVdot = vdot
            )
        )
        val preferences = PlanPreferences(
            runDaysPerWeek = c.runDays,
            longRunDay = c.longDay,
            extraLongRuns = if (c.longer) true else null
        )
        val goal = RaceGoal(distance = RaceDistance.MARATHON, name = "marathon", date = race, preferences = preferences)
        val params = AthletePlanParams(goal = goal, startDate = REPLAN_START, weeks = weeks, asOf = REPLAN_START, planId = "p")
        return buildAthletePlan(inputs, params).result.plan
    }

    /** [plan] run up to [asOf], with its long run of [long] done [late] days after its day. */
    private fun lived(plan: TrainingPlan, km: Double, asOf: String, long: String, late: Int): Pair<List<PlanHistoryRun>, PlanProgress> {
        val past = planSessions(plan).filter { it.date < asOf && (it.session.targetDistanceM ?: 0.0) > 0 }
        val runs = replanHistory(km) + past.map {
            val date = if (it.date == long) DateKeys.addDays(long, late) else it.date
            PlanHistoryRun(date, it.session.targetDistanceM ?: 0.0, "run")
        }
        val entries = past.map {
            PlanProgressEntry(
                it.key,
                it.date,
                it.index,
                PlanSessionStatus.COMPLETED,
                activityId = it.key,
                actualDistanceM = jsRound(it.session.targetDistanceM ?: 0.0),
                source = PlanProgressSource.MATCHER
            )
        }
        return runs to PlanProgress("p", asOf, entries)
    }

    /** The days of [p] with a run, and all its days. */
    private fun runDays(p: TrainingPlan): Map<String, Boolean> = p.weeks.flatMap { w ->
        w.days.map { d -> planDayDate(p, w, d) to d.sessions.any { it.type != WorkoutType.REST && it.type != WorkoutType.RACE } }
    }.toMap()

    /** How many rest days there were after the long runs of [c], and how many of them [request] made a run day. */
    private fun taken(c: Case, request: PlanEditRequest): Pair<Int, Int> {
        val plan = build(c)
        val saved = runDays(plan)
        val longs = planSessions(plan).filter { it.session.type == WorkoutType.LONG }.map { it.date }.filterIndexed { i, _ -> i % 3 == 1 }
        var all = 0
        var taken = 0
        for (long in longs) {
            for (late in 0..1) {
                for (k in listOf(1, 2, 4)) {
                    val ran = DateKeys.addDays(long, late)
                    val asOf = DateKeys.addDays(ran, k)
                    val (runs, progress) = lived(plan, c.km, asOf, long, late)
                    val far = DateKeys.daysBetween(asOf, race) >= 28
                    val opts = PlanEditOptions(asOf, AthleteProfile(), runs, vdot)
                    val next = (if (far) editPlan(plan, progress, request, opts).plan else null) ?: continue
                    val ctx = PlanGuardrailContext(recentRuns = runs.map { RecentRun(it.date, jsRound(it.distanceM)) })
                    assertNotNull(acceptedFindings(next, progress, asOf, ctx, plan), "$c long $long + $late, on $asOf, $request")
                    val days = runDays(next)
                    val rests = (1..REPLAN_REST_AFTER_LONG_DAYS).map { DateKeys.addDays(ran, it) }
                        .filter { it >= asOf && saved[it] == false }
                    all += rests.size
                    // A day keeps its run for two reasons only.
                    for (day in rests.filter { days[it] == true }) {
                        val stays = restOneDay(next, day, progress, asOf, ctx)?.stays
                        val named = stays == RunStays.WEEK_WITHOUT_RUN || stays == RunStays.OTHER_RUNS
                        assertTrue(named || request !is PlanEditRequest.Goal, "$day $stays: $c long $long + $late, on $asOf, $request")
                        taken++
                    }
                }
            }
        }
        return all to taken
    }

    @Test
    fun aRestDayStaysOneWhenTheRaceMoves() {
        val counts = cases.flatMap { c ->
            listOf(-6, -3, 1, 2).map { taken(c, PlanEditRequest.Goal(date = DateKeys.addDays(race, it))) }
        }
        val all = counts.sumOf { it.first }
        assertTrue(all > 200, "$all")
        assertTrue(counts.sumOf { it.second } < all / 2, "$counts")
    }

    @Test
    fun itMayBecomeARunWhenTheRunnerChoseOtherDays() {
        val counts = cases.take(2).flatMap { c ->
            listOf(PlanEditRequest.Days(runDaysPerWeek = 6), PlanEditRequest.Days(longRunDay = 1)).map { taken(c, it) }
        }
        assertTrue(counts.sumOf { it.second } > 20, "$counts")
    }
}
