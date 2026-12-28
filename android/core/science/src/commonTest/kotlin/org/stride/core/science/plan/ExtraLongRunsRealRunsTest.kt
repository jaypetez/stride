package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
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
 * Only real, regular running opens and keeps the longer marathon long runs (#1219), a break takes them away for good, and none
 * comes soon after pain. Mirrors packages/core/test/extra-long-runs-real-runs.guardrail.test.ts.
 */
class ExtraLongRunsRealRunsTest {
    private val start = "2026-03-02"
    private val vdot = GivenVdot(50.0, VdotSource.RACE)

    /** Six weeks of [km] (by weeks ago) before the plan, 30% of it on Sundays. */
    private fun history(km: (Int) -> Double) = (1..42).filter { it % 7 != 0 && it % 7 != 3 }.map { k ->
        PlanHistoryRun(DateKeys.addDays(start, -k), (if (k % 7 == 1) 0.3 else 0.175) * km((k - 1) / 7) * 1000, "run")
    }

    private fun build(runs: List<PlanHistoryRun>, off: List<Int>? = null, weeks: Int = 18): DanielsPlanResult {
        val inputs = danielsPlanInputs(DanielsPlanInputsParams(AthleteProfile(), runs, DateKeys.addDays(start, -1), vdot))
        val goal = RaceGoal(
            distance = RaceDistance.MARATHON,
            name = "marathon",
            date = DateKeys.addDays(start, weeks * 7 - 1),
            preferences = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, unavailableDays = off, extraLongRuns = true)
        )
        return buildAthletePlan(inputs, AthletePlanParams(goal = goal, startDate = start, weeks = weeks, asOf = start, planId = "p")).result
    }

    private class Long(val date: String, val m: Double, val rationale: String)

    private fun ahead(plan: TrainingPlan, asOf: String = start) = plan.weeks.filter { isExtraLongRunWeek(plan, it) }.flatMap { w ->
        w.days.flatMap { d ->
            d.sessions.filter { it.type == WorkoutType.LONG }
                .map { Long(planDayDate(plan, w, d), it.targetDistanceM ?: 0.0, it.rationale) }
        }
    }.filter { it.date >= asOf }

    private class Past(val runs: List<PlanHistoryRun>, val progress: PlanProgress)

    /** [plan] up to [asOf]: [share] of each run by its date and whether it is a longer long run, 0 for a day without one. */
    private fun live(plan: TrainingPlan, km: Double, asOf: String, share: (String, Boolean) -> Double): Past {
        val longs = ahead(plan).map { it.date }.toSet()
        val past = planSessions(plan).filter { it.date < asOf && (it.session.targetDistanceM ?: 0.0) > 0 }
        val ran = past.associateWith { it.session.targetDistanceM!! * share(it.date, it.date in longs) }
        val entries = ran.map { (s, m) ->
            val planned = s.session.targetDistanceM!!
            PlanProgressEntry(
                s.key,
                s.date,
                s.index,
                when {
                    m <= 0 -> PlanSessionStatus.MISSED
                    m < planned * 0.8 -> PlanSessionStatus.PARTIAL
                    else -> PlanSessionStatus.COMPLETED
                },
                activityId = s.key.takeIf { m > 0 },
                actualDistanceM = jsRound(m).takeIf { m > 0 },
                source = PlanProgressSource.MATCHER
            )
        }
        val runs = history { km } + ran.filter { it.value > 0 }.map { (s, m) -> PlanHistoryRun(s.date, m, "run") }
        return Past(runs, PlanProgress("p", asOf, entries))
    }

    private fun run(daysAgo: Int, km: Double, race: Boolean? = null) =
        PlanHistoryRun(DateKeys.addDays(start, -daysAgo), km * 1000, "run", race)

    @Test
    fun oneActivityNeverOpensTheOption() {
        val low = history { 45.0 }
        for (one in listOf(run(6, 60.0), run(20, 90.0), run(10, 100.0), run(3, 42.2, race = true))) {
            assertEquals(ExtraLongRunRefusal.WEEKLY_KM, build(low + one).extraLongRuns?.refusal, "$one")
        }
        assertEquals(true, build(history { if (it < 3) 70.0 else 45.0 }).extraLongRuns?.on)
        assertEquals(ExtraLongRunRefusal.WEEKLY_KM, build(history { if (it < 2) 70.0 else 45.0 }).extraLongRuns?.refusal)
    }

    @Test
    fun aRaceOrARunFarAboveAllOthersIsNoBase() {
        fun counted(last: RecentRun) = countedRuns(
            listOf(RecentRun("2026-02-10", 20_000.0), RecentRun("2026-02-17", 20_000.0), last),
            "2026-03-01"
        ).size
        val most = 20_000 * EXTRA_LONG_RUN_FAR_ABOVE
        assertEquals(3, counted(RecentRun("2026-02-24", most)))
        assertEquals(2, counted(RecentRun("2026-02-24", most + 100)))
        assertEquals(2, counted(RecentRun("2026-02-24", 21_000.0, race = true)))
    }

    @Test
    fun fewEasyRunsTakeThemAwayAndEachSaysToStop() {
        for (km in listOf(60.0, 75.0, 90.0)) {
            val plan = build(history { km }).plan
            val longs = ahead(plan)
            assertTrue(longs.size >= 5 && longs.all { EXTRA_LONG_RUN_STOP in it.rationale })
            for (easy in listOf(0.3, 0.5, 0.7, 0.85)) {
                for (asOf in longs.map { it.date }) {
                    val past = live(plan, km, asOf) { _, long -> if (long) 1.0 else easy }
                    val next = adaptForMissedLongRuns(plan, past.progress, DisruptionOptions(asOf, past.runs)).plan ?: plan
                    assertTrue(neverAddsLoad(plan, next, past.progress, asOf))
                    val run = ahead(next, asOf).firstOrNull { it.date == asOf } ?: continue
                    val total = past.runs.filter { DateKeys.daysBetween(it.date, asOf) <= 28 }.sumOf { it.distanceM }
                    assertTrue(total / 4 >= EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000 * EXTRA_LONG_RUN_REAL_SHARE, "$km $easy $asOf")
                    assertTrue(run.m <= total / 4 * EXTRA_LONG_RUN_FRACTION + 1, "$km $easy $asOf")
                }
            }
            val asOf = DateKeys.addDays(longs.last().date, -3)
            val past = live(plan, km, asOf) { _, long -> if (long) 1.0 else 0.3 }
            val r = adaptForMissedLongRuns(plan, past.progress, DisruptionOptions(asOf, past.runs))
            assertEquals(emptyList(), ahead(r.plan!!, asOf))
            assertEquals(listOf(EXTRA_LONG_RUN_LOW_WEEKS), r.reasons)
        }
    }

    @Test
    fun aBreakTakesThemAwayUntilAReplanWithNothingSaved() {
        val plan = build(history { 75.0 }).plan
        for (length in listOf(3, 8)) {
            for (after in listOf(1, 2, 5, 13, 20, 40)) {
                val asOf = DateKeys.addDays(start, 42 + length + after)
                val past = live(plan, 75.0, asOf) { date, _ -> if (DateKeys.daysBetween(start, date) - 42 in 0 until length) 0.0 else 1.0 }
                val base = DisruptionOptions(asOf, past.runs)
                val r = adaptForMissedLongRuns(plan, past.progress, base)
                assertEquals(emptyList(), ahead(r.plan!!, asOf))
                assertEquals(listOf(EXTRA_LONG_RUNS_PAUSED), r.reasons)
                val view = adaptPlanForToday(
                    TodayAdaptationInput(
                        plan = plan,
                        progress = past.progress,
                        gap = GapOptions(base, AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE)),
                        dailyLoads = past.runs.map { TrainingDay(it.date, 3600.0) }
                    )
                )
                assertEquals(emptyList(), ahead(view.plan!!, asOf), "$length days off, $after on")
            }
        }
    }

    @Test
    fun stillOffAWeekBeforeOneAllGo() {
        val plan = build(history { 75.0 }).plan
        var seen = 0
        for (long in ahead(plan)) {
            for (before in listOf(1, 4, 7)) {
                val asOf = DateKeys.addDays(long.date, -before)
                val from = DateKeys.addDays(asOf, -10)
                if (from <= start) continue
                val past = live(plan, 75.0, asOf) { date, _ -> if (date >= from) 0.0 else 1.0 }
                val r = adaptForMissedLongRuns(plan, past.progress, DisruptionOptions(asOf, past.runs))
                assertEquals(emptyList(), ahead(r.plan!!, asOf), asOf)
                seen++
            }
        }
        assertTrue(seen > 5)
    }

    @Test
    fun afterOneOrTwoDaysOffTheRunOfThatDayIsStillFitted() {
        val plan = build(history { 75.0 }).plan
        var shorter = 0
        for (long in ahead(plan)) {
            for (length in 1..2) {
                val asOf = long.date
                val from = DateKeys.addDays(asOf, -length)
                val past = live(plan, 75.0, asOf) { date, _ -> if (date >= from) 0.0 else 0.8 }
                val gap = detectGap(past.progress, past.runs.map { TrainingDay(it.date, 3600.0) }, asOf)
                if (gap.band != GapBand.CARRY_ON) continue
                val opts = GapOptions(DisruptionOptions(asOf, past.runs), AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE))
                val next = adaptForGap(plan, past.progress, gap, opts).result.plan!!
                val longest = past.runs.filter { DateKeys.daysBetween(it.date, asOf) <= 30 }.maxOf { it.distanceM }
                val run = ahead(next, asOf).firstOrNull { it.date == asOf }
                if (run != null) assertTrue(run.m <= longest * 1.1 + 2, asOf)
                if (run == null || run.m < long.m - 1) shorter++
            }
        }
        assertTrue(shorter > 0)
    }

    @Test
    fun oneMissedRunBetweenRestDaysIsNoBreak() {
        // Mondays and Wednesdays off: a missed Tuesday is 3 days without a run.
        val plan = build(history { 75.0 }, off = listOf(1, 3)).plan
        val tuesday = DateKeys.addDays(start, 43)
        val asOf = DateKeys.addDays(tuesday, 2)
        val one = live(plan, 75.0, asOf) { date, _ -> if (date == tuesday) 0.0 else 1.0 }
        val gap = detectGap(one.progress, one.runs.map { TrainingDay(it.date, 3600.0) }, asOf)
        assertEquals(listOf<Any>(3, GapBand.RESUME, 1), listOf(gap.days, gap.band, gap.missedKeys.size))
        val opts = GapOptions(DisruptionOptions(asOf, one.runs), AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE))
        val back = adaptForGap(plan, one.progress, gap, opts).result.plan!!
        assertTrue(neverAddsLoad(plan, back, one.progress, asOf))
        assertTrue(ahead(plan, asOf).isNotEmpty())
        assertEquals(ahead(plan, asOf).map { it.date }, ahead(back, asOf).map { it.date })

        val sunday = DateKeys.addDays(start, 41)
        val friday = DateKeys.addDays(asOf, 1)
        val two = live(plan, 75.0, friday) { date, _ -> if (date == tuesday || date == sunday) 0.0 else 1.0 }
        val r = adaptForMissedLongRuns(plan, two.progress, DisruptionOptions(friday, two.runs))
        assertEquals(emptyList(), ahead(r.plan!!, friday))
        assertEquals(listOf(EXTRA_LONG_RUNS_PAUSED), r.reasons)
    }

    @Test
    fun fiveDaysWithoutARunAreABreakAlsoWithOneRunMissed() {
        val plan = build(history { 75.0 }).plan
        val from = DateKeys.addDays(start, 42)
        for ((length, gone) in listOf(EXTRA_LONG_RUN_BREAK_DAYS - 1 to false, EXTRA_LONG_RUN_BREAK_DAYS to true)) {
            val asOf = DateKeys.addDays(from, length + 1)
            val past = live(plan, 75.0, asOf) { date, _ -> if (date >= from && date < DateKeys.addDays(from, length)) 0.0 else 1.0 }
            // The day after them has a run, also where the plan rests.
            val runs = past.runs + PlanHistoryRun(DateKeys.addDays(asOf, -1), 8000.0, "run")
            val first = past.progress.entries.first { it.status == PlanSessionStatus.MISSED }
            val entries = past.progress.entries.filter { it.status != PlanSessionStatus.MISSED || it === first }
            val known = past.progress.copy(entries = entries)
            val r = adaptForMissedLongRuns(plan, known, DisruptionOptions(asOf, runs))
            assertEquals(gone, ahead(r.plan ?: plan, asOf).isEmpty(), "$length days")
        }
    }

    @Test
    fun aNewPlanWaitsAfterABreakLikeARePlan() {
        var given = 0
        val cases = listOf(80.0, 110.0).flatMap { km ->
            listOf(10, 13, 16).flatMap { weeks ->
                listOf(5, 7, 9).flatMap { length -> listOf(1, 4, 8, 12).map { last -> listOf(km.toInt(), weeks, length, last) } }
            }
        }
        for ((km, weeks, length, last) in cases) {
            val runs = history { km.toDouble() }.filter { DateKeys.daysBetween(it.date, start) !in last until last + length }
            val plan = build(runs, weeks = weeks).plan
            val lastDay = DateKeys.addDays(start, -last)
            fun tooSoon(p: TrainingPlan) = ahead(p).filter { DateKeys.daysBetween(lastDay, it.date) <= EXTRA_LONG_RUN_WAIT_DAYS }
            val label = "$km km, $weeks weeks, $length days off up to $lastDay"
            assertEquals(emptyList(), tooSoon(plan), label)
            given += ahead(plan).size
            val next = DateKeys.addDays(start, 1)
            val opts = ReplanOptions(next, AthleteProfile(), runs, currentVdot = vdot)
            assertEquals(emptyList(), tooSoon(replan(plan, PlanProgress("p", next, emptyList()), opts).plan), "$label, re-planned")
        }
        assertTrue(given > 0)
        // Days off after the plan was made and before its first day: the daily check sees them.
        val made = build(history { 80.0 }, weeks = 10).plan
        assertEquals(DateKeys.addDays(start, 6), ahead(made).first().date)
        val off = history { 80.0 }.filter { DateKeys.daysBetween(it.date, start) > 5 }
        val r = adaptForMissedLongRuns(made, null, DisruptionOptions(start, off))
        assertTrue(ahead(r.plan!!).all { it.date > DateKeys.addDays(start, 13) })
        assertEquals(listOf(EXTRA_LONG_RUNS_PAUSED), r.reasons)
    }

    @Test
    fun anUndoOfPainNeverBringsThemBackTooSoon() {
        val plan = build(history { 90.0 }).plan
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            for (day in listOf(44, 58, 72, 79)) {
                val asOf = DateKeys.addDays(start, day)
                val past = live(plan, 90.0, asOf) { _, _ -> 1.0 }
                val report = PainReport(PainArea.KNEE, severity, changesStride = false)
                val eased = painCheckIn(plan, past.progress, report, PlanEditOptions(asOf, AthleteProfile(), past.runs, vdot)).plan!!
                val to = eased.holds.orEmpty().maxOf { it.to }
                fun tooSoon(p: TrainingPlan, from: String) =
                    ahead(p, from).filter { DateKeys.daysBetween(to, it.date) <= EXTRA_LONG_RUN_WAIT_DAYS }.map { it.date }
                for (after in listOf(0, 3, 10)) {
                    val at = DateKeys.addDays(asOf, after)
                    val now = live(plan, 90.0, at) { _, _ -> 1.0 }
                    val back = restoreLongRuns(plan, eased, now.progress, ReplanOptions(at, AthleteProfile(), now.runs))
                    assertTrue(neverAddsLoad(plan, back.plan, now.progress, at))
                    assertEquals(emptyList(), tooSoon(back.plan, at), "$severity $day $after")
                    if (tooSoon(plan, at).isNotEmpty()) assertEquals(listOf(EXTRA_LONG_RUNS_PAUSED), back.reasons)
                    // Nor does a re-plan the day after it, or an undo of that.
                    val next = DateKeys.addDays(at, 1)
                    val later = live(back.plan, 90.0, next) { _, _ -> 1.0 }
                    val opts = ReplanOptions(next, AthleteProfile(), later.runs, currentVdot = vdot)
                    assertEquals(emptyList(), tooSoon(replan(back.plan, later.progress, opts).plan, next))
                    assertEquals(emptyList(), tooSoon(restoreLongRuns(back.plan, plan, later.progress, opts).plan, next))
                }
            }
        }
    }

    @Test
    fun anUndoKnowsAnIllnessByItsLastDayAlone() {
        val plan = build(history { 90.0 }).plan
        val asOf = DateKeys.addDays(start, 58)
        val past = live(plan, 90.0, asOf) { _, _ -> 1.0 }
        val known = ReplanOptions(asOf, AthleteProfile(), past.runs)
        val day = DateKeys.addDays(asOf, -3)
        val back = restoreLongRuns(plan, plan, past.progress, known.copy(easedUntil = day))
        assertEquals(listOf(EXTRA_LONG_RUNS_PAUSED), back.reasons)
        val dates = ahead(plan, asOf).map { it.date }
        val late = dates.filter { DateKeys.daysBetween(day, it) > EXTRA_LONG_RUN_WAIT_DAYS }
        assertTrue(dates.size > late.size)
        assertEquals(late, ahead(back.plan, asOf).map { it.date })
        // While it still holds, none comes back.
        val held = listOf(HeldDays(asOf, DateKeys.addDays(asOf, 2), stop = false))
        assertEquals(emptyList(), ahead(restoreLongRuns(plan, plan, past.progress, known.copy(held = held)).plan, asOf))
        // Known by nothing any more, or planned time off taken back: the plan as it was.
        assertEquals(RestoredPlan(plan), restoreLongRuns(plan, plan, past.progress, known))
        val off = PlanHold(asOf, DateKeys.addDays(asOf, 9), PlanHoldKind.EASY, cause = PlanHoldCause.TIME_OFF)
        assertEquals(plan, restoreLongRuns(plan, plan.copy(holds = listOf(off)), past.progress, known).plan)
    }

    @Test
    fun aRunMadeShorterStaysShorterAfterAnUndo() {
        for (km in listOf(60.0, 75.0, 90.0)) {
            val plan = build(history { km }).plan
            var seen = 0
            for (asOf in ahead(plan).map { it.date }) {
                val past = live(plan, km, asOf) { _, _ -> 0.88 }
                val less = adaptForMissedLongRuns(plan, past.progress, DisruptionOptions(asOf, past.runs))
                val shorter = less.plan?.takeIf { less.changed } ?: continue
                seen++
                val back = restoreLongRuns(plan, shorter, past.progress, ReplanOptions(asOf, AthleteProfile(), past.runs))
                assertEquals(less.reasons, back.reasons)
                assertEquals(ahead(shorter, asOf).map { it.date to it.m }, ahead(back.plan, asOf).map { it.date to it.m })
            }
            assertTrue(seen > 0, "$km")
        }
    }

    @Test
    fun noneWithin14DaysAfterAnEasyDayAlsoAfterAReplan() {
        val plan = build(history { 90.0 }).plan
        for (day in listOf(37, 44, 51, 58, 65, 72, 79)) {
            val asOf = DateKeys.addDays(start, day)
            val past = live(plan, 90.0, asOf) { _, _ -> 1.0 }
            val report = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false)
            val eased = painCheckIn(plan, past.progress, report, PlanEditOptions(asOf, AthleteProfile(), past.runs, vdot)).plan!!
            val to = eased.holds.orEmpty().maxOf { it.to }
            val at = DateKeys.addDays(to, 1)
            val later = live(eased, 90.0, at) { _, _ -> 1.0 }
            val r = replan(eased, later.progress, ReplanOptions(at, AthleteProfile(), later.runs, currentVdot = vdot))
            for (x in ahead(r.plan, at)) assertTrue(DateKeys.daysBetween(to, x.date) > EXTRA_LONG_RUN_WAIT_DAYS, "$day ${x.date}")
        }
        val asOf = DateKeys.addDays(start, 58)
        val past = live(plan, 90.0, asOf) { _, _ -> 1.0 }
        val opts = ReplanOptions(asOf, AthleteProfile(), past.runs, currentVdot = vdot)
        fun first(o: ReplanOptions) = ahead(replan(plan, past.progress, o).plan, asOf).first().date
        assertEquals(DateKeys.addDays(start, 62), first(opts))
        assertTrue(first(opts.copy(easedUntil = DateKeys.addDays(asOf, -1))) > DateKeys.addDays(start, 71))
    }
}
