package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import org.stride.core.science.vdot.TrainingDay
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
        at: Double = 48.0,
        longRunDay: Int = 7,
        off: List<Int>? = null
    ): TrainingPlan? {
        val history = disruptionLived(disruptionHandPlan(listOf("RQEEERL")), km, D_START, 0).runs
        val vdot = GivenVdot(at, VdotSource.RACE)
        val inputs = DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(D_START, -1), currentVdot = vdot)
        val date = DateKeys.addDays(D_START, weeks * 7 - 1 + extra)
        val days = PlanPreferences(runDays, longRunDay = longRunDay, unavailableDays = off)
        val goal = RaceGoal(distance, name = "race", date = date, preferences = days)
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
        .filter { w -> w.days.any { d -> d.sessions.any { OWN_DAY in it.rationale } } }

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

    private fun fever(c: Case, sick: Int, free: Int): HeldDays? {
        val since = DateKeys.addDays(c.asOf, -sick)
        val well = DateKeys.addDays(c.asOf, -free)
        val base = DisruptionOptions(c.asOf, c.lived.runs)
        return illnessHeld(IllnessOptions(base, "I have a fever", sickSince = since, symptomFreeSince = well))
    }

    /** The runs put back in [next], a change of [plan]: each short, easy, on a day it had a run and nothing in [held]. */
    private fun putBack(plan: TrainingPlan, next: TrainingPlan, held: List<HeldDays>, label: String): Int {
        val saved = running(plan, plan.startDate)
        val holds = held + plan.holds.orEmpty().map { HeldDays(it.from, it.to, stop = false) }
        return refilled(next).sumOf { w ->
            val days = w.days.filter { d -> d.sessions.any(::isAdaptableRun) }
            val back = days.filter { d -> d.sessions.any { OWN_DAY in it.rationale } }
            for (d in back) {
                val date = planDayDate(next, w, d)
                assertTrue(holds.none { date in it.from..it.to }, "$label: $date is held")
                assertTrue((saved[date]?.first ?: 0.0) > 0, "$label: $date had no run")
                assertTrue(d.sessions.none(::hasHardWork), "$label: $date is hard")
                assertTrue(d.sessions.sumOf { it.targetDurationSec ?: 0.0 } <= FEW_RUNS_MAX_MIN * 60 + 1, "$label: $date is long")
                assertTrue(days.size <= FEW_RUNS_PER_WEEK, "$label: ${days.size} days")
            }
            back.size
        }
    }

    private fun putBackWith(severity: PainSeverity?, sick: Int = 0, free: Int = 0): Int {
        var back = 0
        for ((distance, metres) in goals) {
            for ((weeks, km) in listOf(8 to 25.0, 12 to 60.0)) {
                val plan = planFor(distance, weeks, km, 5) ?: continue
                for (c in (5 until newRaceMinDays(metres)).map { Case(plan, km, it) }) {
                    val held = if (severity == null) listOfNotNull(fever(c, sick, free)) else emptyList()
                    val opts = PlanEditOptions(
                        c.asOf,
                        AthleteProfile(),
                        c.lived.runs,
                        GivenVdot(48.0, VdotSource.RACE),
                        held = held
                    )
                    val sore = severity?.let {
                        painCheckIn(plan, c.lived.progress, PainReport(PainArea.KNEE, it, changesStride = false), opts).plan
                    }
                    if (severity != null && sore == null) continue
                    // With time for a new taper the plan is built again for the race.
                    val moved = listOf(-1, 2).filter { c.left + it < newRaceMinDays(metres) }
                        .map { PlanEditRequest.Goal(date = DateKeys.addDays(c.race, it)) }
                    for (q in moved + PlanEditRequest.Days(runDaysPerWeek = 4) + PlanEditRequest.Days(unavailableDays = listOf(3))) {
                        val next = editPlan(sore ?: plan, c.lived.progress, q, opts).plan ?: continue
                        back += putBack(sore ?: plan, next, held, "$distance $weeks weeks, ${c.left} left, $q")
                    }
                }
            }
        }
        return back
    }

    @Test
    fun aSoreRunnerKeepsAFewShortEasyRuns() {
        assertTrue(putBackWith(PainSeverity.MILD) > 0)
        assertTrue(putBackWith(PainSeverity.MODERATE) > 0)
    }

    @Test
    fun aRunnerOnTheEasyDaysAfterAFeverKeepsAFewShortEasyRuns() = assertTrue(putBackWith(null, sick = 3, free = 2) > 0)

    @Test
    fun noRunIsPutBackWithSeverePainOrAFever() {
        assertEquals(0, putBackWith(PainSeverity.SEVERE))
        assertEquals(0, putBackWith(null))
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

    private fun metres(p: TrainingPlan, date: String) = running(p, date)[date]?.first ?: 0.0

    /** A long rest here means the day limits took the rebuilt runs, or a run after the old race day its share of the week. */
    @Test
    fun noWeekIsLeftWithoutARunWhenAHealthyRunnerMovesTheRace() {
        val scenes = listOf(
            Case(assertNotNull(planFor(RaceDistance.HALF, 18, 25.0, 3, at = 50.0)), 25.0, 3) to 51.0,
            Case(assertNotNull(planFor(RaceDistance.HALF, 12, 10.0, 6, at = 50.0, longRunDay = 6)), 10.0, 8) to 50.0,
            Case(assertNotNull(planFor(RaceDistance.HALF, 10, 15.0, 6, extra = 4, at = 50.0)), 15.0, 4) to 51.0
        )
        for ((c, vdot) in scenes) {
            val next = assertNotNull(c.edit(PlanEditRequest.Goal(date = DateKeys.addDays(c.race, 4)), vdot))
            var row = 0
            for (k in 0 until c.left + 4) {
                val date = DateKeys.addDays(c.asOf, k)
                row = if (metres(next, date) > 0) 0 else row + 1
                assertTrue(row < 7, "$date: $row days without a run")
            }
            val ctx = guardCtx(DisruptionOptions(c.asOf, c.lived.runs), c.asOf)
            assertNotNull(acceptedFindings(next, c.lived.progress, c.asOf, ctx, rebuiltFrom = c.plan))
        }
    }

    @Test
    fun theDaysKeptAfterABreakAreHeldToWhatWasRun() {
        val plan = assertNotNull(planFor(RaceDistance.HALF, 18, 70.0, 5, extra = 6, at = 45.0))
        val c = Case(plan, 70.0, 4)
        val lived = without(c, 28, 1)
        val opts = PlanEditOptions(c.asOf, AthleteProfile(), lived.runs, GivenVdot(46.0, VdotSource.RACE))
        val q = PlanEditRequest.Goal(date = DateKeys.addDays(c.race, 1))
        val next = assertNotNull(editPlan(plan, lived.progress, q, opts).plan)
        fun ahead(p: TrainingPlan) = running(p, c.asOf).values.sumOf { it.first }
        assertTrue(ahead(plan) > 20_000)
        assertTrue(ahead(next) > 0 && ahead(next) <= 20_100, "${ahead(next)} m")
    }

    @Test
    fun runsStayWhenAWeekdayIsTakenOffAfterTheRaceMovedForward() {
        val plan = assertNotNull(planFor(RaceDistance.HALF, 10, 70.0, 3, extra = 4, at = 36.0, off = listOf(1)))
        val c = Case(plan, 70.0, DateKeys.daysBetween("2026-04-28", plan.goal.date!!))
        val opts = PlanEditOptions(c.asOf, AthleteProfile(), c.lived.runs, GivenVdot(37.0, VdotSource.RACE))
        val saved = assertNotNull(editPlan(plan, c.lived.progress, PlanEditRequest.Goal(date = "2026-05-11"), opts).plan)
        val next = assertNotNull(editPlan(saved, c.lived.progress, PlanEditRequest.Days(unavailableDays = listOf(5)), opts).plan)
        val was = running(saved, c.asOf)
        val runs = running(next, c.asOf).filterValues { it.first > 0 }
        assertTrue(was.values.count { it.first > 0 } >= 5, "$was")
        assertTrue(runs.size >= 3, "$runs")
        for ((date, run) in runs) {
            val (metres, seconds) = was.getValue(date)
            assertTrue(run.first <= metres + 1e-6 && run.second <= seconds + 1e-6, "$date: $run > ${was[date]}")
        }
    }

    @Test
    fun aRunnersOwnDaysAreHeldToWhatWasRunWhenTheRaceMovesBack() {
        val plan = assertNotNull(planFor(RaceDistance.HALF, 12, 25.0, 6, extra = 6, at = 41.0, longRunDay = 6))
        val c = Case(plan, 25.0, 9)
        val lived = without(c, 14, 4)
        val opts = PlanEditOptions(c.asOf, AthleteProfile(), lived.runs, GivenVdot(41.0, VdotSource.RACE))
        val now = listOf("2026-05-28", "2026-05-31").fold(plan) { p, date ->
            editPlan(p, lived.progress, PlanEditRequest.Goal(date = date), opts).plan ?: p
        }
        assertEquals("2026-05-31", now.goal.date)
        val ahead = running(now, c.asOf)
        for (k in 0 until 10) {
            val seven = (0 until 7).sumOf { b ->
                val date = DateKeys.addDays(c.asOf, k - b)
                if (date < c.asOf) lived.runs.filter { it.date == date }.sumOf { it.distanceM } else ahead[date]?.first ?: 0.0
            }
            assertTrue(seven <= 20_100, "$seven m in the 7 days to day $k")
        }
    }

    /** A raise weeks after a break is no return from it: only the return holds the days to less. */
    @Test
    fun aRealReturnHoldsTheDaysAndARaiseDoesNot() {
        var less = 0
        for ((distance, _) in goals.filter { (_, metres) -> newRaceMinDays(metres) > 13 }) {
            val plan = assertNotNull(planFor(distance, 12, 15.0, 6, at = 50.0, longRunDay = 6))
            val c = Case(plan, 15.0, 13)
            val lived = without(c, 7, 21)
            fun after(gap: ReplanGap): TrainingPlan {
                val vdot = GivenVdot(51.5, VdotSource.RACE)
                val opts = ReplanOptions(c.asOf, AthleteProfile(), lived.runs, currentVdot = vdot, gap = gap)
                return replan(plan, lived.progress, opts).plan
            }
            fun total(p: TrainingPlan) = running(p, c.asOf).values.sumOf { it.first }
            fun runs(p: TrainingPlan) = running(p, c.asOf).values.count { it.first > 0 }
            val back = after(ReplanGap(8, 1.0))
            val raise = after(ReplanGap(8, 1.0, raise = true))
            assertFalse(asksMore(plan, back, c.asOf), "$distance")
            assertTrue(total(raise) <= total(plan) + 1, "$distance")
            assertTrue(total(back) <= total(raise), "$distance")
            // A lost run finds no other day.
            if (runs(back) < runs(raise)) less++
        }
        assertTrue(less > 0)
    }

    @Test
    fun aDayThatEndsAsRestHasNoReasonOfAnEasyRun() {
        var rests = 0
        for ((distance, _) in goals) {
            val plan = assertNotNull(planFor(distance, 12, 15.0, 6, at = 50.0, longRunDay = 6))
            val c = Case(plan, 15.0, 13)
            val lived = without(c, 7, 21)
            val vdot = GivenVdot(51.5, VdotSource.RACE)
            val opts = ReplanOptions(c.asOf, AthleteProfile(), lived.runs, currentVdot = vdot, gap = ReplanGap(8, 1.0))
            val sessions = replan(plan, lived.progress, opts).plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }
            val rest = sessions.filter { it.type == WorkoutType.REST }
            assertTrue(rest.none { OWN_DAY in it.rationale }, "$distance")
            rests += rest.count { it.rationale == "Rest: no run fits on this day so close to the race." }
        }
        assertTrue(rests > 0)
    }

    @Test
    fun noRunLostToTheReturnFromABreakGoesToAnotherDay() {
        val plan = assertNotNull(planFor(RaceDistance.HALF, 12, 15.0, 6, at = 41.0))
        val c = Case(plan, 15.0, 13)
        val lived = without(c, 7, 21)
        val vdot = GivenVdot(41.8, VdotSource.RACE)
        val opts = ReplanOptions(c.asOf, AthleteProfile(), lived.runs, currentVdot = vdot, gap = ReplanGap(7, 1.0))
        val days = running(replan(plan, lived.progress, opts).plan, c.asOf).filterValues { it.first > 0 }.keys
        assertEquals(setOf("2026-05-12", "2026-05-13", "2026-05-17"), days)
    }

    @Test
    fun shortEasyRunsStayAfterABreakCloseToTheRace() {
        val plan = assertNotNull(planFor(RaceDistance.TEN_K, 8, 20.0, 4, extra = 4, at = 45.0, longRunDay = 6))
        val c = Case(plan, 20.0, 8)
        val lived = without(c, 10, 1)
        val loads = lived.runs.map { TrainingDay(it.date, 3600.0) }
        val opts = GapOptions(DisruptionOptions(c.asOf, lived.runs), AthleteProfile(), GapCurrentVdot(45.0, VdotSource.RACE))
        val next = assertNotNull(adaptForGap(plan, lived.progress, detectGap(lived.progress, loads, c.asOf), opts).result.plan)
        val runs = running(next, c.asOf).filterValues { it.first > 0 }
        assertTrue(runs.size >= 3, "$runs")
        for ((date, run) in runs) assertTrue(run.first <= metres(plan, date) + 1, "$date: ${run.first} m")
    }
}
