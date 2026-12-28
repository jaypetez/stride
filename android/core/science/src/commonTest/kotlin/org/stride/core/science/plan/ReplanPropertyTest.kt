package org.stride.core.science.plan

import kotlin.math.floor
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
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotSource

/**
 * Guardrail test for the Kotlin re-plan (PLAN-060, AGENTS.md rule 2): the TS property grid of
 * packages/core/test/replan.guardrail.test.ts (distance x weeks x weekly km x VDOT x a random asOf inside the plan x
 * how the past went x with or without the CTL seed, the same seeded mulberry32 sample). Every case asserts that the
 * history survives, the season keeps its shape, the result validates against the real runs, and no regenerated run
 * is a single-run spike over the real history.
 */
class ReplanPropertyTest {
    /** mulberry32, as the TS test seeds it. */
    private class Prng(seed: Int) {
        private var a = seed

        fun next(): Double {
            a += 0x6d2b79f5
            var t = a
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            return ((t xor (t ushr 14)).toLong() and 0xffffffffL).toDouble() / 4294967296.0
        }
    }

    private val goals: List<ScenarioGoal> = listOf(
        ScenarioGoal(RaceGoal(distance = RaceDistance.FIVE_K, name = "5k")),
        ScenarioGoal(RaceGoal(distance = RaceDistance.TEN_K, name = "10k")),
        ScenarioGoal(RaceGoal(distance = RaceDistance.HALF, name = "half")),
        ScenarioGoal(RaceGoal(distance = RaceDistance.MARATHON, name = "marathon")),
        ScenarioGoal(RaceGoal(distance = RaceDistance.CUSTOM, name = "50k", customDistanceM = 50_000.0)),
        ScenarioGoal(null)
    )

    /** The pasts of the TS grid, so both draw the same sample. */
    private val pasts = ReplanPast.entries -
        setOf(ReplanPast.THIRD_RUN, ReplanPast.LAST14_MISSED, ReplanPast.LAST21_MISSED, ReplanPast.SUNDAYS_MISSED)

    private fun grid(): List<ReplanScenario> {
        val rnd = Prng(604)
        val out = mutableListOf<ReplanScenario>()
        for (goal in goals) {
            for (past in pasts) {
                repeat(6) {
                    val weeks = if (goal.isBuild) {
                        4 + floor(rnd.next() * 13).toInt()
                    } else {
                        2 + floor(rnd.next() * (if (goal.race?.distance == RaceDistance.MARATHON) 19 else 17)).toInt()
                    }
                    out += ReplanScenario(
                        goal = goal,
                        weeks = weeks,
                        km = listOf(20.0, 35.0, 55.0, 77.0, 100.0)[floor(rnd.next() * 5).toInt()],
                        vdot = 32.0 + floor(rnd.next() * 36),
                        asOfDay = floor(rnd.next() * weeks * 7).toInt(),
                        past = past,
                        seeded = rnd.next() < 0.5,
                        todayDone = rnd.next() < 0.3
                    )
                }
            }
        }
        return out
    }

    private fun dayMap(p: TrainingPlan): Map<String, PlanDay> = p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it } }.toMap()

    @Test
    fun coversTheGrid() {
        assertEquals(goals.size * pasts.size * 6, grid().size)
    }

    @Test
    fun everyReplannedPlanValidatesAndKeepsItsHistory() {
        val failures = mutableListOf<String>()
        var checked = 0
        grid().forEachIndexed { i, c ->
            val plan = try {
                scenarioPlan(c)
            } catch (_: IllegalArgumentException) {
                return@forEachIndexed // the builder's own corners: not a re-plan case
            } catch (_: IllegalStateException) {
                return@forEachIndexed
            }
            try {
                checkCase(c, plan)
                checked++
            } catch (e: AssertionError) {
                failures += "case $i $c: ${e.message}"
            } catch (e: ReplanException) {
                failures += "case $i $c: threw ${e.code} ${e.message}"
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size} re-plan cases failed:\n" + failures.take(10).joinToString("\n"))
        assertTrue(checked > grid().size / 2, "only $checked cases built a plan")
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod") // the five TS assertions
    private fun checkCase(c: ReplanScenario, plan: TrainingPlan) {
        val lived = livedPlan(c, plan)
        val asOf = lived.asOf
        val entries = lived.progress.entries
        val ranStatuses = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL)
        val ran = entries.filter { it.status in ranStatuses }.map { it.date }.toSet()
        val realRuns = lived.runs.filter { it.date < asOf }.map { RecentRun(it.date, jsRound(it.distanceM)) }

        val r = replan(plan, lived.progress, scenarioOptions(c, lived))

        // 1. History is unchanged: days before asOf, and completed or partial days of the current week.
        val now = dayMap(r.plan)
        for ((date, d) in dayMap(plan)) {
            if (date < asOf || date in ran) assertEquals(d, now[date], "day $date changed")
        }
        // 2. Progress of kept days is unchanged; none on a regenerated day.
        val regenerated = r.regeneratedDays.toSet()
        assertEquals(entries.filter { it.date !in regenerated }, r.progress?.entries)
        assertTrue(ran.none { it in regenerated }, "a run day was regenerated")
        assertTrue(r.regeneratedDays.all { it >= asOf }, "a past day was regenerated")
        // 3. Same season.
        assertEquals(plan.weeks.size, r.plan.weeks.size)
        assertEquals(plan.startDate, r.plan.startDate)
        assertEquals(plan.endDate, r.plan.endDate)
        assertEquals(plan.goal, r.plan.goal)
        assertEquals(plan.kind, r.plan.kind)
        assertEquals((plan.revision ?: 1) + 1, r.plan.revision)
        if (!c.goal.isBuild) {
            val raceDay = r.plan.weeks.last().days.find { it.date == plan.goal.date }
            assertTrue(raceDay?.sessions?.any { it.type == WorkoutType.RACE } == true, "no race on race day")
        }
        // 4. Valid against the real runs. The one allowance: a kept session's week-relative cap in the current week,
        // reported as a warning.
        assertTrue(r.validation.valid, "not valid: ${r.validation.violations}")
        val v = validatePlan(r.plan, PlanGuardrailContext(recentRuns = realRuns))
        for (e in v.violations.filter { it.severity == "error" }) {
            val at = assertNotNull(Regex("""^Week (\d+) day (\d)\b""").find(e.message), e.message)
            val week = r.plan.weeks[at.groupValues[1].toInt() - 1]
            val day = week.days.first { it.day == at.groupValues[2].toInt() }
            assertTrue(planDayDate(r.plan, week, day) !in regenerated, e.message)
            assertTrue(week.days.any { planDayDate(r.plan, week, it) in regenerated }, e.message)
            assertTrue(e.rule.startsWith("daniels."), e.message)
            assertTrue(r.validation.violations.any { it.severity == "warning" && it.message.startsWith(e.message) }, e.message)
        }
        // 5. No regenerated run spikes over the real history (missed sessions are rest).
        val real = r.plan.copy(
            weeks = r.plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        val date = planDayDate(r.plan, w, d)
                        if (date < asOf && date !in ran) d.copy(sessions = emptyList()) else d
                    }
                )
            }
        )
        val spikes = singleRunSpikes(real, LoadGuardrailContext(realRuns)).filter { s ->
            val week = r.plan.weeks.getOrNull(s.weekNumber - 1)
            val day = week?.days?.find { it.day == s.day }
            week != null && day != null && planDayDate(r.plan, week, day) in regenerated
        }
        assertEquals(emptyList(), spikes)
    }

    /** The most any 7 days ending in the [ends] days before [asOf] held (km). */
    private fun most(km: Map<String, Double>, asOf: String, ends: Int) = (1..ends).maxOf { seven(km, DateKeys.addDays(asOf, -it)) }

    private fun seven(km: Map<String, Double>, end: String) = (0..6).sumOf { km[DateKeys.addDays(end, -it)] ?: 0.0 }

    @Test
    fun noSevenDaysJumpInTheFirstFourWeeksAfterMissedTraining() {
        val missed = ReplanPast.entries.filter { it.name.endsWith("MISSED") } + ReplanPast.THIRD_RUN + ReplanPast.NOTHING
        val races = goals.take(4)
        val cases = missed.flatMap { past ->
            races.flatMap { goal ->
                listOf(20.0, 35.0).flatMap { km ->
                    listOf(0, 1, 4).flatMap { later ->
                        listOf(38, 43, 48, 52).map { day ->
                            ReplanScenario(goal, 10, km, 45.0, day, past, seeded = false, todayDone = false, raceLater = later)
                        }
                    }
                }
            }
        }
        for (c in cases) {
            val lived = livedPlan(c)
            val asOf = lived.asOf
            val ran = HashMap<String, Double>()
            for (r in lived.runs) ran[r.date] = (ran[r.date] ?: 0.0) + r.distanceM / 1000
            val before = most(ran, asOf, 42)
            val recent = most(ran, asOf, 8)
            val limit = if (recent < before * 0.75) minOf(before, maxOf(20.0, recent * 1.3)) else maxOf(20.0, before * 1.3)
            for ((how, plan) in plansAfter(c, lived)) {
                val ahead = dayMap(plan).filterKeys { it >= asOf }.mapValues { (_, d) -> d.sessions.filter { it.type != WorkoutType.RACE } }
                val km = ran + ahead.mapValues { (_, ss) -> ss.sumOf { it.targetDistanceM ?: 0.0 } / 1000 }
                for (k in 0 until 28) {
                    val end = DateKeys.addDays(asOf, k)
                    // Two weeks at the limit, then up to 1.3 times more every week.
                    val most = (2..k / 7).fold(limit) { a, _ -> a * 1.3 }
                    if (seven(km, end) <= most + 0.2) continue
                    // A runner on very little: no run gets shorter than 11 minutes, and only such easy runs are left.
                    val left = (0..6).flatMap { ahead[DateKeys.addDays(end, -it)].orEmpty() }
                    val at = "$c, $how: ${seven(km, end)} km in the 7 days to $end, at most $most"
                    assertTrue(left.all { (it.targetDurationSec ?: 0.0) < 700 }, at)
                }
            }
        }
    }

    /** A runner without a break: at the plan's own VDOT or one more, a re-plan never takes the running away. */
    @Test
    fun aRunnerWithoutABreakKeepsTheirRunning() {
        val known = listOf(Triple(15.0, 56.0, 4) to 74, Triple(20.0, 50.0, 5) to 88, Triple(25.0, 50.0, 6) to 102)
        val grid = listOf(15.0, 25.0, 50.0).flatMap { km ->
            listOf(41.0, 56.0).flatMap { vdot ->
                listOf(4, 6).flatMap { days -> listOf(24, 45, 74, 95).map { Triple(km, vdot, days) to it } }
            }
        }
        for ((runner, left) in known + grid) {
            for (faster in listOf(0.0, 1.0)) {
                val at = "$runner, $left days left, +$faster"
                val (saved, now) = steady(runner, left, faster)
                assertTrue(now.longestRest < 7, "$at: ${now.longestRest} days without a run")
                assertTrue(now.km > saved.km * 0.75, "$at: ${now.km} of ${saved.km} km")
            }
        }
    }

    /** Saving a plan checks it again: a finding about a run done may stay, one about a run ahead may not. */
    @Test
    fun aPlanCanBeSavedAfterItsRunningDaysChange() {
        val dates = 21..41
        var changed = 0
        for (goal in goals.take(4)) {
            for (km in listOf(15.0, 25.0, 50.0)) {
                for ((was, now) in listOf(3 to 5, 4 to 6, 5 to 3)) {
                    val race = goal.race?.copy(preferences = PlanPreferences(runDaysPerWeek = was, longRunDay = 7))
                    val c = ReplanScenario(ScenarioGoal(race), 8, km, 45.0, dates.first, ReplanPast.DONE, seeded = false, todayDone = false)
                    val plan = scenarioPlan(c)
                    for (day in dates) {
                        val lived = livedPlan(c.copy(asOfDay = day), plan)
                        val opts = PlanEditOptions(lived.asOf, AthleteProfile(), lived.runs, lived.vdot)
                        val next = editPlan(plan, lived.progress, PlanEditRequest.Days(runDaysPerWeek = now), opts).plan ?: continue
                        changed++
                        val ctx = guardCtx(opts.disruption, lived.asOf)
                        val at = "${race?.name}, $km km, $was to $now days, ${lived.asOf}"
                        assertNotNull(acceptedFindings(next, lived.progress, lived.asOf, ctx), "$at cannot be saved")
                    }
                }
            }
        }
        assertTrue(changed > 200, "only $changed")
    }

    private inner class Ahead(plan: TrainingPlan, asOf: String, race: String) {
        private val days = dayMap(plan).filterKeys { it >= asOf && it < race }.entries.sortedBy { it.key }
            .map { (_, d) -> d.sessions.sumOf { it.targetDistanceM ?: 0.0 } / 1000 }
        val km = days.sum()
        val longestRest = days.runningFold(0) { rest, km -> if (km > 0) 0 else rest + 1 }.max()
    }

    /** An 18-week marathon plan lived as planned, and its re-plan (the saved one when it is refused), from asOf to the race. */
    private fun steady(runner: Triple<Double, Double, Int>, left: Int, faster: Double): Pair<Ahead, Ahead> {
        val (km, vdot, runDays) = runner
        val start = REPLAN_START
        val race = DateKeys.addDays(start, 18 * 7 - 1)
        val given = GivenVdot(vdot, VdotSource.RACE)
        val inputs = danielsPlanInputs(
            DanielsPlanInputsParams(
                profile = AthleteProfile(),
                runs = replanHistory(km),
                asOf = start,
                currentVdot = given
            )
        )
        val goal = RaceGoal(
            distance = RaceDistance.MARATHON,
            date = race,
            preferences = PlanPreferences(runDaysPerWeek = runDays, longRunDay = 7)
        )
        val plan = buildAthletePlan(
            inputs,
            AthletePlanParams(goal = goal, startDate = start, weeks = 18, asOf = start, planId = "p")
        ).result.plan
        val asOf = DateKeys.addDays(race, -left)
        val done = planSessions(plan).filter { it.date < asOf && (it.session.targetDistanceM ?: 0.0) > 0 }
        val runs = replanHistory(km) + done.map { PlanHistoryRun(it.date, it.session.targetDistanceM!!, "run") }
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
        val opts = ReplanOptions(asOf = asOf, profile = AthleteProfile(), runs = runs, currentVdot = given.copy(vdot = vdot + faster))
        val after = try {
            replan(plan, PlanProgress("p", asOf, entries), opts).plan
        } catch (e: ReplanException) {
            assertEquals(ReplanErrorCode.GUARDRAIL_FAILED, e.code)
            plan
        }
        return Ahead(plan, asOf, race) to Ahead(after, asOf, race)
    }

    /** The plan the athlete ends up with, whether the re-plan was refused or not: after "re-plan now", and after a break. */
    private fun plansAfter(c: ReplanScenario, lived: LivedPlan): Map<String, TrainingPlan> {
        val opts = scenarioOptions(c, lived)
        val replanned = try {
            replan(lived.plan, lived.progress, opts).plan
        } catch (e: ReplanException) {
            assertEquals(ReplanErrorCode.GUARDRAIL_FAILED, e.code)
            lived.plan
        }
        val gap = detectGap(lived.progress, lived.runs.map { TrainingDay(it.date, 3600.0) }, lived.asOf)
        if (gap.days < 7) return mapOf("re-plan" to replanned)
        val vdot = lived.vdot.let { GapCurrentVdot(it.vdot, it.source) }
        val back = adaptForGap(
            lived.plan,
            lived.progress,
            gap,
            GapOptions(DisruptionOptions(lived.asOf, lived.runs), opts.profile, vdot)
        )
        assertEquals(true, back.result.validation?.valid, "$c")
        return mapOf("re-plan" to replanned, "break" to assertNotNull(back.result.plan))
    }

    @Test
    fun aPlanThatIsOverIsRefused() {
        val c = ReplanScenario(goals[1], 6, 40.0, 48.0, 43, ReplanPast.DONE, seeded = false, todayDone = false)
        val lived = livedPlan(c)
        val e = runCatching { replan(lived.plan, lived.progress, scenarioOptions(c, lived)) }.exceptionOrNull()
        assertEquals(ReplanErrorCode.PLAN_FINISHED, (e as? ReplanException)?.code)
    }

    @Test
    fun aBreakScalesTheCurrentVdotOnlyWithAFactorBelowOne() {
        val v = GivenVdot(48.0, VdotSource.RACE)
        assertEquals(46.1, gapVdot(v, ReplanGap(12, 0.96))?.vdot)
        assertEquals(v, gapVdot(v, ReplanGap(3, 1.0)))
        assertEquals(v, gapVdot(v, ReplanGap(3, 0.0)))
        assertEquals(v, gapVdot(v, null))
        assertEquals(null, gapVdot(null, ReplanGap(12, 0.96)))
    }

    @Test
    fun theReasonIsTrimmedAndCapped() {
        val reason = " " + "x".repeat(600)
        val c = ReplanScenario(goals[1], 8, 40.0, 48.0, 20, ReplanPast.DONE, seeded = false, todayDone = false, reason = reason)
        val lived = livedPlan(c)
        val r = replan(lived.plan, lived.progress, scenarioOptions(c, lived))
        assertEquals(REPLAN_REASON_MAX, r.plan.replanReason?.length)
        assertEquals(DateKeys.addDays(REPLAN_START, 20), r.plan.replannedFrom)
    }
}
