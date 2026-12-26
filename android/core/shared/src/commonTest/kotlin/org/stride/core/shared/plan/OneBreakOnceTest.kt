package org.stride.core.shared.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.SportType
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.GAP_LOOKBACK_DAYS
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.RecentRun
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.gapReturnDays
import org.stride.core.science.plan.heldAfterGap
import org.stride.core.science.plan.neverAddsLoad
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.planTrainingVdot
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.science.vdot.detrainingFactor
import org.stride.core.shared.race.VdotUserInputs

/**
 * One break eases the saved plan once, however rest, rides and runs mix (RVP-051). The loop runs every day, as the app
 * does after a sync. A pattern is one letter a day from [BREAK]: `x` rest, `c` a ride, `R` a run,
 * `w` a ride first recorded as a run and put right the next day.
 */
class OneBreakOnceTest {
    private val history: List<Pair<String, Double>> = (1..42).filter { it % 7 != 0 && it % 7 != 3 }
        .map { DateKeys.addDays(START, -it) to (if (it % 7 == 1) WEEK_M * 0.3 else WEEK_M * 0.7 / 4) }

    /** A half marathon plan over 16 weeks from 50 km a week. */
    private val plan: TrainingPlan = buildAthletePlan(
        danielsPlanInputs(
            DanielsPlanInputsParams(
                profile = AthleteProfile(),
                runs = history.map { (date, metres) -> PlanHistoryRun(date, metres, "run") },
                asOf = DateKeys.addDays(START, -1),
                currentVdot = GivenVdot(50.0, VdotSource.RACE)
            )
        ),
        AthletePlanParams(
            goal = RaceGoal(distance = RaceDistance.HALF, name = "half", goalTimeSec = 5700.0, date = DateKeys.addDays(START, 111)),
            startDate = START,
            weeks = 16,
            asOf = START,
            planId = "p"
        )
    ).result.plan

    private class Saved(val date: String, val gap: TrainingGap, val plan: TrainingPlan, val progress: PlanProgress?)

    private class Lived(
        val saves: List<Saved>,
        /** The plans with a VDOT raise in them. */
        val raises: List<Saved>,
        val last: AdaptPlan,
        val inputs: AdaptInputs,
        val today: String
    )

    private fun activity(date: String, sport: SportType, metres: Double) = Activity(
        id = "$sport-$date",
        source = ActivitySource.MANUAL,
        sportType = sport,
        name = "",
        startDate = "${date}T07:00:00Z",
        startDateLocal = "${date}T07:00:00",
        distance = metres,
        movingTime = metres / 3,
        elapsedTime = metres / 3
    )

    private fun runsOf(plan: TrainingPlan) = planSessions(plan).filter { it.session.type != WorkoutType.REST }

    private fun metresOn(plan: TrainingPlan, date: String): Double =
        runsOf(plan).filter { it.date == date }.sumOf { it.session.targetDistanceM ?: 0.0 }

    private fun inputs(plan: TrainingPlan, activities: List<Activity>, today: String, trials: List<VdotTimeTrial>): AdaptInputs {
        val ran = activities.filter { it.sportType == SportType.RUN }.associateBy { it.startDate.take(DATE_LENGTH) }
        val entries = runsOf(plan).filter { it.date < today || (it.date == today && today in ran) }.map {
            val run = ran[it.date]
            PlanProgressEntry(
                key = it.key,
                date = it.date,
                index = it.index,
                status = if (run == null) PlanSessionStatus.MISSED else PlanSessionStatus.COMPLETED,
                activityId = run?.id,
                actualDistanceM = run?.distance,
                source = PlanProgressSource.MATCHER
            )
        }
        val sources = AdaptSources(
            profile = AthleteProfile(id = "t", vdot = 50.0, thresholdSpeedMps = 3.9),
            activities = activities.sortedBy { it.startDate },
            progress = PlanProgress(plan.id, today, entries),
            races = emptyList(),
            wellness = emptyList(),
            dailyLoads = emptyList(),
            vdotInputs = VdotUserInputs(trials.filter { it.date <= today })
        )
        return PlanAdapt.inputs(plan, sources, today, "$today$NOON")
    }

    /** Lives [pattern] day by day; [log] is what the loop had done before it, [trials] the time trials run. */
    private fun live(pattern: String, log: AdaptationLog? = null, trials: List<VdotTimeTrial> = emptyList()): Lived {
        val recent = history.map { (date, metres) -> RecentRun(date, metres) }
        var stored = AdaptPlan(plan, PlanGuardrailContext(recentRuns = recent), log)
        val activities = history.map { (date, metres) -> activity(date, SportType.RUN, metres) }.toMutableList()
        activities += runsOf(plan).filter { it.date < BREAK }.map { activity(it.date, SportType.RUN, it.session.targetDistanceM ?: RUN_M) }
        val saves = mutableListOf<Saved>()
        val raises = mutableListOf<Saved>()
        var today = BREAK
        lateinit var read: AdaptInputs
        pattern.forEachIndexed { i, c ->
            today = DateKeys.addDays(BREAK, i)
            if (i > 0 && pattern[i - 1] == 'w') {
                activities.removeAt(activities.lastIndex)
                activities += activity(DateKeys.addDays(today, -1), SportType.OTHER, 40_000.0)
            }
            if (c == 'c') activities += activity(today, SportType.OTHER, 40_000.0)
            if (c == 'R' || c == 'w') activities += activity(today, SportType.RUN, metresOn(stored.plan, today).takeIf { it > 0 } ?: RUN_M)
            read = inputs(stored.plan, activities, today, trials)
            val d = PlanAdapt.decide(stored, read, null, today)
            val next = d.next
            if (next != null && d.applied?.kind == AdaptationKind.GAP) saves += Saved(today, d.gap, next.plan, read.progress)
            if (next != null && d.applied?.kind == AdaptationKind.CHECKPOINT_RAISE) raises += Saved(today, d.gap, next.plan, read.progress)
            stored = next ?: stored.copy(log = d.log)
        }
        return Lived(saves, raises, stored, inputs(stored.plan, activities, today, trials), today)
    }

    private fun assertEasedOnce(pattern: String) {
        val lived = live(pattern + "R".repeat(AFTER))
        val save = assertNotNull(lived.saves.singleOrNull(), "$pattern: ${lived.saves.map { "${it.date} ${gapKey(it.gap)}" }}")
        assertEquals(DateKeys.addDays(BREAK, pattern.indexOf('R')), save.date, "$pattern: saved on the first day back running")
        assertTrue(neverAddsLoad(plan, save.plan, save.progress, save.date), pattern)
        // Today's page does not ease the saved plan again either.
        val view = PlanAdapt.view(lived.last, lived.inputs, null, lived.today, "${lived.today}$NOON")
        assertTrue(view.reasons.none { "without running" in it }, "$pattern: ${view.reasons}")
    }

    @Test
    fun restThenARun() {
        assertEasedOnce("xxxxR")
        assertEasedOnce("xxxxxxxxxR")
    }

    @Test
    fun restThenARideThenARun() {
        assertEasedOnce("xxxxcR")
        assertEasedOnce("xxcccR")
        assertEasedOnce("xxxxxxxxcccR")
    }

    @Test
    fun restThenARideThenRestThenARun() {
        assertEasedOnce("xxxcxxR")
        assertEasedOnce("xxxxxxxxcxxxR")
    }

    @Test
    fun ridesThenARun() {
        assertEasedOnce("ccccR")
        assertEasedOnce("cccccccccR")
    }

    /** The saved plan holds two weeks to what was run lately, and then grows by at most 1.3 times a week. */
    @Test
    fun theSavedPlanClimbsFromWhatWasRunLately() {
        for (off in listOf(7, 10, 14, 21, 28)) {
            for (run in listOf("R", "xR", "cR")) {
                val pattern = "x".repeat(off) + run
                val lived = live(pattern)
                assertClimbsFromLately(lived, assertNotNull(lived.saves.singleOrNull(), pattern), pattern)
            }
        }
    }

    private fun assertClimbsFromLately(lived: Lived, save: Saved, pattern: String) {
        val ran = lived.inputs.runs.filter { it.date < save.date && it.sportType == "run" }.groupBy { it.date }
            .mapValues { (_, runs) -> runs.sumOf { it.distanceM } }
        fun on(day: String) = if (day < save.date) ran[day] ?: 0.0 else metresOn(save.plan, day)
        fun seven(end: String) = (0..6).sumOf { on(DateKeys.addDays(end, -it)) }
        fun most(ends: Int) = (1..ends).maxOf { seven(DateKeys.addDays(save.date, -it)) }
        val limit = minOf(most(42), maxOf(20_000.0, most(8) * 1.3))
        for (k in 0 until 28) {
            val now = seven(DateKeys.addDays(save.date, k))
            val allowed = (2..k / 7).fold(limit) { a, _ -> a * 1.3 }
            assertTrue(now <= allowed + 2 * ROUNDING_M, "$pattern: $now m in the 7 days to day $k, at most $allowed")
        }
    }

    @Test
    fun nothingIsSavedWhileOnlyRiding() {
        for (pattern in listOf("cccccccccccc", "xxxxcccccccc", "xcxcxcxcxcxc")) {
            val lived = live(pattern)
            assertTrue(lived.saves.isEmpty(), pattern)
            assertEquals(plan, lived.last.plan, pattern)
            // Today's page still shows the easier days.
            val view = PlanAdapt.view(lived.last, lived.inputs, null, lived.today, "${lived.today}$NOON")
            assertTrue(view.gap.ongoing && view.changes.isNotEmpty(), "$pattern: ${view.gap}")
        }
    }

    /** An undone change stays undone: the same break is not eased again under another first or last day. */
    @Test
    fun anUndoneBreakStaysUndone() {
        val change = assertNotNull(live("xxxxcR").last.log)
        val again = live("xxxxcRRRR", change.afterUndo().copy(checkedOn = null, lastAppliedOn = null))
        assertTrue(again.saves.isEmpty(), again.saves.map { gapKey(it.gap) }.toString())
    }

    /** A break saved when a ride still ended it, or before a late sync moved its last day. */
    @Test
    fun aBreakSavedWithAnotherLastDayIsTheSameBreak() {
        val saved = AdaptationLog(applied = listOf("gap:$BREAK:${DateKeys.addDays(BREAK, 3)}"))
        assertTrue(live("xxxxcRRR", saved).saves.isEmpty())
        // Two days off were carried on with, which eased nothing: the longer break that followed still counts.
        val carriedOn = AdaptationLog(applied = listOf("gap:$BREAK:${DateKeys.addDays(BREAK, 1)}"))
        assertEquals(1, live("xxccccRRR", carriedOn).saves.size)
    }

    /** A saved break that grew into a longer one gets the return of the longer one, once. */
    @Test
    fun aBreakThatGrewIsEasedOnceMore() {
        val saved = AdaptationLog(applied = listOf("gap:$BREAK:${DateKeys.addDays(BREAK, 3)}"))
        val upgraded = live("xxxx" + "c".repeat(10) + "R".repeat(AFTER), saved).saves
        assertEquals(listOf("gap:$BREAK:${DateKeys.addDays(BREAK, 13)}"), upgraded.map { gapKey(it.gap) })
        assertEquals(GapBand.RETURN_LONG, upgraded.single().gap.band)
        for ((before, after) in listOf(4 to 14, 8 to 14, 7 to 13, 14 to 27, 28 to 60)) {
            val pattern = grown(before, after)
            val saves = live(pattern + "R".repeat(AFTER)).saves
            assertEquals(2, saves.size, "$before to $after: ${saves.map { gapKey(it.gap) }}")
            val (first, second) = saves
            assertEquals(before, first.gap.days, pattern)
            // Breaks are looked for in the last 56 days.
            assertEquals(minOf(after, GAP_LOOKBACK_DAYS), second.gap.days, pattern)
            assertTrue(neverAddsLoad(first.plan, second.plan, second.progress, second.date), pattern)
            assertNoRunningBack(first, second, pattern)
            // One factor for the whole break, but for rounding.
            val once = assertNotNull(planTrainingVdot(plan, BREAK)) * detrainingFactor(second.gap.days.toDouble())
            // From the next week on: a run already done keeps the VDOT it was planned with.
            val rebuilt = assertNotNull(planTrainingVdot(second.plan, DateKeys.addDays(second.date, 7)))
            assertEquals(once, rebuilt, VDOT_ROUNDING, pattern)
        }
    }

    /** [before] days off, a ride recorded as a run, then rides until a run ends the break after [after] days. */
    private fun grown(before: Int, after: Int) = "x".repeat(before) + "w" + "c".repeat(after - before - 1) + "R"

    /** A day or two more is the same break: not eased again. */
    @Test
    fun aBreakThatMovedADayOrTwoIsNotEasedAgain() {
        for ((before, after) in listOf(14 to 15, 14 to 16, 7 to 8, 6 to 7, 28 to 30)) {
            val saves = live(grown(before, after) + "R".repeat(AFTER)).saves
            assertEquals(listOf(before), saves.map { it.gap.days }, "$before to $after")
        }
    }

    /** [later] gives the easy days after [before] no more running than [before] left them. */
    private fun assertNoRunningBack(before: Saved, later: Saved, pattern: String) {
        val held = heldAfterGap(before.gap) ?: return
        var day = maxOf(held.from, later.date)
        while (day <= held.to) {
            val metres = metresOn(later.plan, day)
            assertTrue(metres <= metresOn(before.plan, day) + ROUNDING_M, "$pattern: $day has $metres m")
            day = DateKeys.addDays(day, 1)
        }
    }

    /** The easy-only days after [off] days off. */
    private fun easyDays(off: Int): Int = if (off < 7) 2 else gapReturnDays(off)

    /** The first day after the easy-only days that follow [gap]. */
    private fun returned(gap: TrainingGap): String = DateKeys.addDays(gap.lastDay!!, easyDays(gap.days) + 1)

    /** A raise rebuilds the plan: it comes the day after the return is over, and the result that earned it is not lost. */
    @Test
    fun aRaiseWaitsUntilTheReturnIsOver() {
        for (off in listOf(3, 6, 7, 10, 13)) {
            val back = DateKeys.addDays(BREAK, off)
            val trial = VdotTimeTrial("tt", back, 5000.0, 1130.0)
            val pattern = "x".repeat(off) + "R".repeat(easyDays(off) + 3)
            val plain = live(pattern).saves.single()
            val lived = live(pattern, trials = listOf(trial))
            val eased = lived.saves.single()
            assertEquals(back, eased.date, pattern)
            assertEquals(planTrainingVdot(plain.plan, back), planTrainingVdot(eased.plan, back), "$pattern: raised with the easing")
            assertEquals(listOf(returned(eased.gap)), lived.raises.map { it.date }, pattern)
            // After a week off or more, the raise climbs from what was run lately too.
            if (off >= 7) assertClimbsFromLately(lived, lived.raises.single(), pattern)
            // Asked for by the runner on the last day of the return, the re-plan does not take the raise either.
            val waiting = live(pattern.dropLast(3), trials = listOf(trial))
            val now = PlanAdapt.replanNow(waiting.last, waiting.inputs, null, waiting.today)
            assertNull(assertIs<ManualReplan.Replanned>(now, pattern).next.plan.checkpoints, pattern)
        }
    }

    /** The same days missed every week are a gap every week: a result still counts, on the Monday after it. */
    @Test
    fun aGapEveryWeekStillGetsARaise() {
        val trial = VdotTimeTrial("tt", DateKeys.addDays(BREAK, 5), 5000.0, 1130.0)
        assertEquals(DateKeys.addDays(BREAK, 7), live("RRxxxRx".repeat(3), trials = listOf(trial)).raises.firstOrNull()?.date)
    }

    /** Any mix of rest, rides and runs, with a time trial or without: no raise falls into a break or the return from it. */
    @Test
    fun noRaiseUndoesAnEasedReturnOnAnyMix() {
        val random = Random(1207)
        var raised = 0
        repeat(CASES) { case ->
            val pattern = buildString {
                while (length < RAISE_DAYS) append("xRRcRR"[random.nextInt(6)].toString().repeat(1 + random.nextInt(6)))
            }.take(RAISE_DAYS)
            val day = DateKeys.addDays(BREAK, random.nextInt(RAISE_DAYS / 2))
            val trials = if (case % 2 == 0) listOf(VdotTimeTrial("tt", day, 5000.0, 1130.0)) else emptyList()
            val lived = live(pattern, trials = trials)
            raised += lived.raises.size
            for (raise in lived.raises) {
                for (save in lived.saves.filter { it.date <= raise.date && it.gap.days > 2 }) {
                    assertTrue(raise.date >= returned(save.gap), "$pattern: raised on ${raise.date}, back since ${save.date}")
                }
            }
        }
        assertTrue(raised > CASES / 4, "$raised raises")
    }

    /** Any mix of rest, rides and runs: no day belongs to two saved breaks, and a later break puts no running back. */
    @Test
    fun noBreakIsEasedTwiceOnAnyMix() {
        val random = Random(1102)
        var saved = 0
        repeat(CASES) {
            val pattern = buildString {
                while (length < DAYS) append("xcxcxR"[random.nextInt(6)].toString().repeat(1 + random.nextInt(5)))
            }.take(DAYS)
            val saves = live(pattern).saves
            saved += saves.size
            for ((i, later) in saves.withIndex()) {
                assertFalse(later.gap.ongoing, pattern)
                for (earlier in saves.take(i)) {
                    val apart = earlier.gap.lastDay!! < later.gap.firstDay!! || later.gap.lastDay!! < earlier.gap.firstDay!!
                    assertTrue(apart, "$pattern: ${gapKey(earlier.gap)} and ${gapKey(later.gap)}")
                }
                saves.getOrNull(i - 1)?.let { assertNoRunningBack(it, later, pattern) }
            }
        }
        assertTrue(saved > CASES / 2, "$saved saves")
    }

    private companion object {
        const val START = "2026-03-02"

        /** A Monday, two weeks in: before four weeks of quality work can raise the plan's VDOT. */
        const val BREAK = "2026-03-16"
        const val NOON = "T12:00:00Z"
        const val WEEK_M = 50_000.0
        const val RUN_M = 5000.0
        const val DATE_LENGTH = 10
        const val AFTER = 9
        const val CASES = 60
        const val DAYS = 24
        const val RAISE_DAYS = 40
        const val ROUNDING_M = 100.0
        const val VDOT_ROUNDING = 0.11
    }
}
