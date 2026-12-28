package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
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
 * Guardrail test (#1323): a rebuilt plan without findings that is much heavier than what was run lately is cut in its
 * first days, or gives way to a lighter one. Mirrors packages/core/test/lighter-rebuild.guardrail.test.ts.
 */
class LighterRebuildTest {
    /** The race moves by [by] days on [asOf]; one run in [oneIn] was done, and with [longLate] the last long run a day late. */
    private data class Case(
        val km: Double,
        val weeks: Int,
        val vdot: Double,
        val distance: RaceDistance,
        val runDays: Int,
        val longDay: Int,
        val asOf: String,
        val by: Int,
        val oneIn: Int = 1,
        val longLate: Boolean = false,
        /** Half of every run was done. */
        val half: Boolean = false,
        /** Time off planned before the move: days from [asOf] to its first day, and its length. */
        val off: Pair<Int, Int>? = null,
        /** A check-in holds this many days from [asOf]. */
        val held: Int = 0,
        /** A 10 km tune-up race planned before the move, this many days after [asOf]. It moves by [by], not the goal. */
        val tuneUp: Int = 0
    )

    private class Moved(val edit: PlanEditResult, val next: TrainingPlan, val runs: List<PlanHistoryRun>)

    private val missed = Case(60.0, 14, 55.0, RaceDistance.HALF, 5, 7, "2026-04-17", 2, oneIn = 2)
    private val done = Case(65.0, 14, 55.0, RaceDistance.MARATHON, 4, 3, "2026-04-27", 3)
    private val threeDays = Case(45.0, 18, 48.0, RaceDistance.HALF, 3, 7, "2026-05-08", 3)

    /** With these first days cut, the taper would no longer step down from them: the lighter rebuild is taken. */
    private val beforeTaper = Case(45.0, 14, 48.0, RaceDistance.HALF, 5, 7, "2026-05-11", -3, oneIn = 2)

    /** The plan as it will be saved: over the limit because of what comes after the rebuild (true), or no longer over it. */
    private val asSaved = listOf(
        // Time off, still too much; time off that makes it light enough.
        Case(45.0, 18, 55.0, RaceDistance.HALF, 4, 3, "2026-04-24", 3, off = 4 to 3) to true,
        Case(105.0, 18, 55.0, RaceDistance.TEN_K, 5, 3, "2026-06-11", -1, oneIn = 2, off = 7 to 5) to false,
        // The same with held days.
        Case(105.0, 18, 55.0, RaceDistance.TEN_K, 4, 7, "2026-06-20", 3, oneIn = 2, held = 5) to true,
        Case(90.0, 16, 40.0, RaceDistance.TEN_K, 4, 3, "2026-05-26", -2, longLate = true, held = 7) to false,
        // A run put back on a day.
        Case(60.0, 16, 48.0, RaceDistance.HALF, 3, 7, "2026-06-09", 1, half = true) to true,
        Case(65.0, 14, 48.0, RaceDistance.HALF, 6, 6, "2026-04-30", 3, oneIn = 2) to true
    )

    /** Easy running ahead was left longer than a long run that the cut had shortened. */
    private val longRun = listOf(
        Case(105.0, 16, 55.0, RaceDistance.TEN_K, 4, 7, "2026-05-02", -1, oneIn = 2),
        Case(45.0, 18, 40.0, RaceDistance.HALF, 4, 7, "2026-05-30", 5, oneIn = 2),
        Case(65.0, 14, 48.0, RaceDistance.MARATHON, 4, 7, "2026-04-17", -3)
    )

    /**
     * The cut was refused, so nothing held these days back (1.46 and 1.31 times): a limit had no room for the long run as the
     * longest of its week, or left a run just under 30 minutes.
     */
    private val refused = listOf(
        Case(90.0, 14, 48.0, RaceDistance.MARATHON, 4, 7, "2026-04-05", -3, longLate = true),
        Case(45.0, 14, 48.0, RaceDistance.HALF, 6, 7, "2026-05-10", -1, oneIn = 2)
    )
    private val tuneUp = Case(75.0, 14, 40.0, RaceDistance.HALF, 6, 6, "2026-05-09", -2, oneIn = 2, tuneUp = 22)

    private fun moved(c: Case): Moved {
        val race = DateKeys.addDays(REPLAN_START, c.weeks * 7 - 1)
        val vdot = GivenVdot(c.vdot, VdotSource.RACE)
        val history = replanHistory(c.km)
        val inputs = danielsPlanInputs(
            DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(REPLAN_START, -1), currentVdot = vdot)
        )
        val preferences = PlanPreferences(runDaysPerWeek = c.runDays, longRunDay = c.longDay)
        val goal = RaceGoal(distance = c.distance, name = "race", date = race, preferences = preferences)
        val params = AthletePlanParams(goal = goal, startDate = REPLAN_START, weeks = c.weeks, asOf = REPLAN_START, planId = "p")
        val built = buildAthletePlan(inputs, params).result.plan
        val planned = planSessions(built).filter { it.date < c.asOf && (it.session.targetDistanceM ?: 0.0) > 0 }
        val lastLong = planned.last { it.session.type == WorkoutType.LONG && it.date < DateKeys.addDays(c.asOf, -1) }
        val ran = planned.filterIndexed { i, _ -> i % c.oneIn == 0 }
        val share = if (c.half) 0.5 else 1.0
        val whole = if (c.half) PlanSessionStatus.PARTIAL else PlanSessionStatus.COMPLETED
        val entries = planned.map { s ->
            val metres = s.session.targetDistanceM?.takeIf { s in ran }?.times(share)
            PlanProgressEntry(
                key = s.key,
                date = s.date,
                index = s.index,
                status = if (metres == null) PlanSessionStatus.MISSED else whole,
                activityId = s.key.takeIf { metres != null },
                actualDistanceM = metres?.let { jsRound(it) },
                source = PlanProgressSource.MATCHER
            )
        }
        val runs = history + ran.map {
            val date = if (c.longLate && it == lastLong) DateKeys.addDays(it.date, 1) else it.date
            PlanHistoryRun(date, (it.session.targetDistanceM ?: 0.0) * share, "run")
        }
        val progress = PlanProgress("p", c.asOf, entries)
        val opts = PlanEditOptions(c.asOf, AthleteProfile(), runs, vdot)
        val raceDay = DateKeys.addDays(c.asOf, c.tuneUp)
        val before = c.off?.let { (start, days) ->
            PlanEditRequest.TimeOff(DateKeys.addDays(c.asOf, start), DateKeys.addDays(c.asOf, start + days - 1))
        } ?: PlanEditRequest.AddTuneUp(raceDay, 10_000.0).takeIf { c.tuneUp > 0 }
        val plan = before?.let { assertNotNull(editPlan(built, progress, it, opts).plan, "$c") } ?: built
        val request = if (c.tuneUp > 0) {
            PlanEditRequest.MoveTuneUp(raceDay, DateKeys.addDays(raceDay, c.by))
        } else {
            PlanEditRequest.Goal(date = DateKeys.addDays(race, c.by))
        }
        val held = listOf(HeldDays(c.asOf, DateKeys.addDays(c.asOf, c.held - 1), stop = false)).filter { c.held > 0 }
        val edit = editPlan(plan, progress, request, opts.copy(held = held))
        return Moved(edit, assertNotNull(edit.plan, "$c"), runs)
    }

    /** The most of any 7 days ending in the 14 days from the move, against the most run in any 7 of the 28 days before. */
    private fun share(m: Moved, asOf: String): Double {
        val ran = m.runs.groupBy { it.date }.mapValues { (_, r) -> r.sumOf { it.distanceM } }
        val ahead = planSessions(m.next).groupBy { it.date }.mapValues { (_, d) -> d.sumOf { it.session.targetDistanceM ?: 0.0 } }
        fun seven(end: String) = (0..6).map { DateKeys.addDays(end, -it) }.sumOf { (if (it < asOf) ran[it] else ahead[it]) ?: 0.0 }
        return (0..13).maxOf { seven(DateKeys.addDays(asOf, it)) } / (1..28).maxOf { seven(DateKeys.addDays(asOf, -it)) }
    }

    /** The weeks whose long run ahead has an easy run ahead that is longer. */
    private fun longerThanLong(p: TrainingPlan, asOf: String) = p.weeks.filter { w ->
        val runs = w.days.filter { planDayDate(p, w, it) >= asOf }.flatMap { it.sessions }
        fun secs(vararg types: WorkoutType) =
            runs.filter { it.type in types }.maxOfOrNull { it.targetDurationSec ?: 0.0 } ?: 0.0
        val long = secs(WorkoutType.LONG)
        long > 0 && secs(WorkoutType.EASY, WorkoutType.RECOVERY) > long + 10
    }.map { it.weekNumber }

    @Test
    fun theFirstDaysHoldAtMost12TimesWhatWasRun() {
        for ((c, atLeast) in listOf(missed to 0.7, done to 1.0, threeDays to 1.0)) {
            val m = moved(c)
            val now = share(m, c.asOf)
            assertTrue(now <= REPLAN_HEAVY_OVER + 0.005, "$c: $now")
            assertTrue(now > atLeast, "$c: $now")
            val first = planSessions(m.next).filter { it.date >= c.asOf && it.date < DateKeys.addDays(c.asOf, 14) }
            for (s in first.filter { (it.session.targetDistanceM ?: 0.0) > 0 }) {
                assertTrue((s.session.targetDurationSec ?: 0.0) >= 1790, "$c: ${s.date}")
            }
        }
    }

    @Test
    fun noDayGetsMoreThanWithoutTheCut() {
        // The 60 km runner's plan is the lighter rebuild, which is not cut.
        for (c in listOf(done, threeDays) + refused) {
            val m = moved(c)
            val was = planSessions(assertNotNull(m.edit.untrimmed, "$c")).associate { it.key to it.session }
            for (s in planSessions(m.next).filter { it.date >= c.asOf }) {
                val old = was[s.key]
                assertTrue((s.session.targetDistanceM ?: 0.0) <= (old?.targetDistanceM ?: 0.0) + 100, "$c: ${s.key}")
                assertTrue((s.session.targetTss ?: 0.0) <= (old?.targetTss ?: 0.0) + 1, "$c: ${s.key}")
            }
        }
    }

    @Test
    fun theRunnerIsTold() {
        val edit = moved(done).edit
        assertTrue(TRIMMED_NOTE in edit.notes)
        assertTrue(edit.changes.any { it.reason == "Held close to what you have been running." })
    }

    @Test
    fun thePlanIsJudgedAsItWillBeSaved() {
        for ((c, cut) in asSaved) {
            val m = moved(c)
            assertTrue(share(m, c.asOf) <= REPLAN_HEAVY_OVER + 0.005, "$c")
            assertEquals(cut, m.edit.untrimmed != null, "$c")
            assertEquals(cut, TRIMMED_NOTE in m.edit.notes, "$c")
        }
    }

    @Test
    fun theLongRunStaysTheLongestOfItsWeek() {
        for (c in longRun) {
            val m = moved(c)
            val was = longerThanLong(assertNotNull(m.edit.untrimmed, "$c"), c.asOf)
            assertEquals(emptyList(), longerThanLong(m.next, c.asOf) - was.toSet(), "$c")
        }
    }

    @Test
    fun the12TimesHoldWhereARunCannotKeepItsPlaceOrIts30Minutes() {
        for (c in refused) {
            val m = moved(c)
            assertNotNull(m.edit.untrimmed, "$c")
            assertTrue(share(m, c.asOf) <= REPLAN_HEAVY_OVER + 0.005, "$c")
        }
    }

    @Test
    fun theRunnerIsToldWhenATuneUpRaceMoves() {
        val edit = moved(tuneUp).edit
        assertNotNull(edit.untrimmed)
        assertTrue(TRIMMED_NOTE in edit.notes)
        assertTrue(edit.changes.any { it.reason == "Held close to what you have been running." })
    }

    @Test
    fun theTaperStillStepsDown() {
        val m = moved(beforeTaper)
        assertEquals(emptyList(), validateDanielsTaper(m.next))
        assertEquals(null, m.edit.untrimmed)
        assertTrue(share(m, beforeTaper.asOf) <= REPLAN_HEAVY_OVER)
    }
}
