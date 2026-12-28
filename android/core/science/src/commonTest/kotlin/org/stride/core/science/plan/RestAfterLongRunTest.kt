package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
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
 * A run on a rest day the plan had in the 7 days after a long run goes when it makes some 7 days too heavy, unless the runner
 * chose other days (#1314). Mirrors packages/core/test/rest-after-long-run.guardrail.test.ts.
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

    /** A share [f] of [plan] run up to [asOf], with its long run of [long] done [late] days after its day. */
    @Suppress("LongParameterList") // the state of the runner
    private fun lived(
        plan: TrainingPlan,
        km: Double,
        asOf: String,
        long: String,
        late: Int,
        f: Double = 1.0
    ): Pair<List<PlanHistoryRun>, PlanProgress> {
        // A long run done early is over before its day.
        val past = planSessions(plan)
            .filter { (it.date < asOf || (late < 0 && it.date == long)) && (it.session.targetDistanceM ?: 0.0) > 0 }
        val runs = replanHistory(km) + past.map {
            val date = if (it.date == long) DateKeys.addDays(long, late) else it.date
            PlanHistoryRun(date, (it.session.targetDistanceM ?: 0.0) * f, "run")
        }
        val entries = past.map {
            PlanProgressEntry(
                it.key,
                it.date,
                it.index,
                PlanSessionStatus.COMPLETED,
                activityId = it.key,
                actualDistanceM = jsRound((it.session.targetDistanceM ?: 0.0) * f),
                source = PlanProgressSource.MATCHER
            )
        }
        return runs to PlanProgress("p", asOf, entries)
    }

    /** The days of [p] with a run, and all its days. */
    private fun runDays(p: TrainingPlan): Map<String, Boolean> = p.weeks.flatMap { w ->
        w.days.map { d -> planDayDate(p, w, d) to d.sessions.any { it.type != WorkoutType.REST && it.type != WorkoutType.RACE } }
    }.toMap()

    private fun metres(d: PlanDay?): Double =
        d?.sessions.orEmpty().filter { it.type != WorkoutType.RACE }.sumOf { it.targetDistanceM ?: 0.0 }

    private fun byDate(p: TrainingPlan) = p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it } }.toMap()

    /** The biggest 7 days up to one of the 7 days from [from], against the biggest of the last 28 days. */
    private fun load(p: TrainingPlan, runs: List<PlanHistoryRun>, asOf: String, from: String = asOf): Double {
        val days = byDate(p)
        val ran = runs.groupBy { it.date }.mapValues { (_, r) -> r.sumOf { it.distanceM } }
        fun seven(last: String) = (0..6).map { DateKeys.addDays(last, -it) }
            .sumOf { if (it < asOf) ran[it] ?: 0.0 else metres(days[it]) }
        return (0..6).maxOf { seven(DateKeys.addDays(from, it)) } / (1..28).maxOf { seven(DateKeys.addDays(asOf, -it)) }
    }

    /** The dates of the weeks without [day] on which [next] has less running than [plan]. */
    private fun shorterElsewhere(plan: TrainingPlan, next: TrainingPlan, day: String): List<String> {
        val now = byDate(next)
        return plan.weeks.map { w -> w.days.map { planDayDate(plan, w, it) to it } }
            .filter { days -> days.none { it.first == day } }
            .flatMap { days -> days.filter { (date, d) -> metres(now[date]) < metres(d) - 1 }.map { it.first } }
    }

    private class Changed(
        val plan: TrainingPlan,
        val next: TrainingPlan,
        val progress: PlanProgress,
        val asOf: String,
        val runs: List<PlanHistoryRun>,
        val late: Int,
        val rests: List<String>,
        val how: String
    ) {
        val ctx = PlanGuardrailContext(recentRuns = runs.map { RecentRun(it.date, jsRound(it.distanceM)) })
    }

    /** The plan of [c] with a long run just done, on its day or a day late, changed by [request]. */
    private fun changed(c: Case, request: PlanEditRequest): List<Changed> {
        val plan = build(c)
        val saved = runDays(plan)
        val longs = planSessions(plan).filter { it.session.type == WorkoutType.LONG }.map { it.date }.filterIndexed { i, _ -> i % 3 == 1 }
        return longs.flatMap { long -> (0..1).flatMap { late -> listOf(1, 2, 4).map { Triple(long, late, it) } } }
            .mapNotNull { (long, late, k) ->
                val ran = DateKeys.addDays(long, late)
                val asOf = DateKeys.addDays(ran, k)
                val (runs, progress) = lived(plan, c.km, asOf, long, late)
                val far = DateKeys.daysBetween(asOf, race) >= 28
                val opts = PlanEditOptions(asOf, AthleteProfile(), runs, vdot)
                val next = if (far) editPlan(plan, progress, request, opts).plan else null
                val rests = (1..REPLAN_REST_AFTER_LONG_DAYS).map { DateKeys.addDays(ran, it) }
                    .filter { it >= asOf && saved[it] == false }
                next?.let { Changed(plan, it, progress, asOf, runs, late, rests, "$c long $long + $late, on $asOf, $request") }
            }
    }

    /** Why the run of [day] stays in [r]; fails when that is not so. */
    private fun reason(r: Changed, day: String): RunStays? {
        val rested = assertNotNull(restOneDay(r.next, day, r.progress, r.asOf, r.ctx), "$day: ${r.how}")
        val at = "$day ${rested.stays}: ${r.how}"
        when (rested.stays) {
            RunStays.NOT_HEAVY -> assertTrue(load(r.next, r.runs, r.asOf, day) < REPLAN_REST_OVER + 1e-4, at)
            RunStays.LONG_RUN -> assertTrue(byDate(r.next)[day]?.sessions.orEmpty().any { it.type == WorkoutType.LONG }, at)
            RunStays.OTHER_WEEK -> assertTrue(shorterElsewhere(r.next, rested.plan, day).isNotEmpty(), at)
            else -> assertEquals(RunStays.WEEK_WITHOUT_RUN, rested.stays, at)
        }
        return rested.stays
    }

    @Test
    fun aRestDayStaysOneWhenItsRunMakesSevenDaysTooHeavy() {
        val all = cases.flatMap { c ->
            listOf(-6, -3, 1, 2).flatMap { changed(c, PlanEditRequest.Goal(date = DateKeys.addDays(race, it))) }
        }
        for (r in all) assertNotNull(acceptedFindings(r.next, r.progress, r.asOf, r.ctx, r.plan), r.how)
        // Every run that stays has one of the named reasons, and the reason is true.
        val stays = all.map { r ->
            val days = runDays(r.next)
            r.rests.filter { days[it] == true }.map { reason(r, it) }
        }
        assertTrue(all.sumOf { it.rests.size } > 200)
        assertTrue(stays.flatten().count { it == RunStays.NOT_HEAVY } > 20, "${stays.flatten().groupingBy { it }.eachCount()}")
        assertTrue(all.count { it.late == 1 } > 100)
        // As much as the plan had already is not the change's.
        val tooHeavy = all.zip(stays).filter { (r, _) ->
            val now = load(r.next, r.runs, r.asOf)
            r.late == 1 && now > 1.2 && now > load(r.plan, r.runs, r.asOf) + 0.02
        }
        // Only where a day has to keep its run, or where the runs lie after the 7 days.
        for ((r, kept) in tooHeavy) {
            assertTrue(kept.isEmpty() || RunStays.OTHER_WEEK in kept || RunStays.WEEK_WITHOUT_RUN in kept, "$kept: ${r.how}")
        }
        // 45 without the rule.
        assertTrue(tooHeavy.size <= 11, "${tooHeavy.size}")
    }

    /** What [restOneDay] does with [day] of [plan], a plan of [c], when half of it was run: the days ahead are heavy. */
    private fun halfRun(c: Case, plan: TrainingPlan, day: String): RunStays? {
        val asOf = DateKeys.addDays(day, -2)
        val (runs, progress) = lived(plan, c.km / 2, asOf, "", 0, 0.5)
        val ctx = PlanGuardrailContext(recentRuns = runs.map { RecentRun(it.date, jsRound(it.distanceM)) })
        val next = assertNotNull(restOneDay(plan, day, progress, asOf, ctx))
        val at = "$c $day ${next.stays}"
        val long = byDate(plan)[day]?.sessions.orEmpty().any { it.type == WorkoutType.LONG }
        if (DateKeys.daysBetween(day, race) <= 7) {
            assertEquals(RunStays.RACE_WEEK, next.stays, at)
        } else if (long) {
            assertEquals(RunStays.LONG_RUN, next.stays, at)
        }
        if (next.stays == null) {
            assertTrue(load(plan, runs, asOf, day) > REPLAN_REST_OVER, at)
            assertEquals(emptyList(), shorterElsewhere(plan, next.plan, day), at)
        }
        return next.stays
    }

    @Test
    fun itTakesNothingFromAnotherWeekNoLongRunAndNothingCloseToTheRace() {
        val from = DateKeys.addDays(REPLAN_START, 30)
        val seen = cases.flatMap { c ->
            val plan = build(c)
            runDays(plan).filter { (day, run) -> run && day >= from }.keys.map { halfRun(c, plan, it) }
        }
        assertTrue(seen.count { it == null } > 20, "${seen.groupingBy { it }.eachCount()}")
    }

    /** The days after the long run of [long], run a day early, that are too heavy only when it counts on both days. */
    private fun heavyWhenTwice(c: Case, plan: TrainingPlan, long: String): Int {
        val (runs, progress) = lived(plan, c.km, long, long, -1)
        val ctx = PlanGuardrailContext(recentRuns = runs.map { RecentRun(it.date, jsRound(it.distanceM)) })
        // The plan as it is still ahead: the long run of today is done.
        val ahead = plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(days = w.days.map { if (planDayDate(plan, w, it) == long) it.copy(sessions = emptyList()) else it })
            }
        )
        val saved = byDate(plan)
        val days = (1..7).map { DateKeys.addDays(long, it) }
            .filter { day -> runDays(plan)[day] == true && saved[day]?.sessions.orEmpty().none { it.type == WorkoutType.LONG } }
            .filter { load(ahead, runs, long, it) <= REPLAN_REST_OVER - 1e-3 }
        for (day in days) {
            assertEquals(RunStays.NOT_HEAVY, restOneDay(plan, day, progress, long, ctx)?.stays, "$c long $long, $day")
        }
        return days.count { load(plan, runs, long, it) > REPLAN_REST_OVER }
    }

    @Test
    fun aLongRunDoneADayEarlyCountsOnceOnTheDayItWasPlannedFor() {
        val from = DateKeys.addDays(REPLAN_START, 28)
        val twice = cases.sumOf { c ->
            val plan = build(c)
            planSessions(plan).filter { it.session.type == WorkoutType.LONG && it.date >= from }.map { it.date }
                .filter { DateKeys.daysBetween(it, race) >= 28 }
                .sumOf { heavyWhenTwice(c, plan, it) }
        }
        assertTrue(twice > 5, "$twice")
    }

    @Test
    fun itMayBecomeARunWhenTheRunnerChoseOtherDays() {
        val requests = listOf(PlanEditRequest.Days(runDaysPerWeek = 6), PlanEditRequest.Days(longRunDay = 1))
        val taken = cases.take(2).flatMap { c -> requests.flatMap { changed(c, it) } }.sumOf { r ->
            val days = runDays(r.next)
            r.rests.count { days[it] == true }
        }
        assertTrue(taken > 20, "$taken")
    }
}
