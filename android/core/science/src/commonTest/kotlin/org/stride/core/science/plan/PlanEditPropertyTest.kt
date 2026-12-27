package org.stride.core.science.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.easyDaysAfterRace

/**
 * The guardrails of editing a plan (packages/core/test/plan-edit.guardrail.test.ts): no edit, tune-up race or pain
 * check-in changes the past or adds load, and a later re-plan keeps races, days off and easy days.
 */
class PlanEditPropertyTest {
    private class Scene(val plan: TrainingPlan, val asOf: String) {
        val lived = disruptionLived(plan, 50.0, asOf, 0)
        val opts = PlanEditOptions(asOf, AthleteProfile(), lived.runs, GivenVdot(50.0, VdotSource.RACE))
        fun edit(q: PlanEditRequest) = editPlan(plan, lived.progress, q, opts)
    }

    private val plan = disruptionDanielsPlan()

    private fun day(n: Int) = DateKeys.addDays(D_START, n)

    private fun dayMap(p: TrainingPlan): Map<String, PlanDay> =
        p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it } }.toMap()

    private fun assertPastKept(before: TrainingPlan, after: TrainingPlan, asOf: String, label: String) {
        val now = dayMap(after)
        for ((date, d) in dayMap(before)) {
            if (date < asOf) assertEquals(d.sessions, now[date]?.sessions, "$label: $date changed")
        }
    }

    @Test
    fun editsKeepThePastAndNeverAddLoad() {
        val rnd = Random(11)
        var saved = 0
        repeat(40) {
            val asOfDay = rnd.nextInt(1, 70)
            val s = Scene(plan, day(asOfDay))
            val a = day(asOfDay + rnd.nextInt(12))
            val b = DateKeys.addDays(a, rnd.nextInt(7))
            val requests = listOf(
                PlanEditRequest.Move(a, b),
                PlanEditRequest.Swap(a, b),
                PlanEditRequest.Shorten(a, rnd.nextInt(10, 70).toDouble()),
                PlanEditRequest.Skip(a),
                PlanEditRequest.TimeOff(a, DateKeys.addDays(a, rnd.nextInt(16))),
                PlanEditRequest.AddTuneUp(a, listOf(5000.0, 10_000.0)[rnd.nextInt(2)])
            )
            for (q in requests) {
                val r = s.edit(q)
                val label = "asOf=${s.asOf} $q"
                val next = r.plan
                if (next == null) {
                    assertEquals(PlanEditStatus.REFUSED, r.status, label)
                    assertTrue(!r.reason.isNullOrEmpty(), label)
                } else {
                    saved++
                    assertEquals(2, next.revision, label)
                    assertTrue(neverAddsLoad(plan, next, s.lived.progress, s.asOf), "$label adds load")
                    assertPastKept(plan, next, s.asOf, label)
                    assertStorable(s, next, label)
                }
                r.nearest?.let { assertNotEquals(PlanEditStatus.REFUSED, s.edit(it).status, "$label -> $it") }
            }
        }
        assertTrue(saved > 100, "only $saved edits were allowed")
    }

    @Test
    fun aNewRaceDateKeepsThePastAndEndsOnTheRace() {
        for (shift in listOf(-7, -3, 1, 6, 7, 16)) {
            val s = Scene(plan, day(24))
            val date = DateKeys.addDays(plan.goal.date!!, shift)
            val r = s.edit(PlanEditRequest.Goal(date = date))
            assertEquals(PlanEditStatus.READY, r.status, "$shift: ${r.reason}")
            val next = r.plan!!
            assertPastKept(plan, next, s.asOf, "$shift")
            assertEquals(date, next.endDate)
            val races = dayMap(next).filterValues { d -> d.sessions.any { it.type == WorkoutType.RACE } }
            assertEquals(setOf(date), races.keys, "$shift")
        }
    }

    @Test
    fun aNewDistanceDropsTheOldGoalTime() {
        val r = Scene(plan, day(10)).edit(PlanEditRequest.Goal(distance = RaceDistance.HALF))
        assertEquals(null, r.plan!!.goal.goalTimeSec)
    }

    @Test
    fun noQualityLandsInsideTheEasyDaysOfATuneUpRace() {
        for (n in 24..70 step 3) {
            val s = Scene(plan, day(22))
            val first = s.edit(PlanEditRequest.AddTuneUp(day(n), 5000.0))
            val next = first.plan ?: continue
            // As added, and after a later re-plan.
            val later =
                replan(next, s.lived.progress, ReplanOptions(s.asOf, AthleteProfile(), s.lived.runs, currentVdot = s.opts.currentVdot))
            for (p in listOf(next, later.plan)) {
                val days = dayMap(p)
                assertEquals(listOf(WorkoutType.RACE), days.getValue(day(n)).sessions.map { it.type }, day(n))
                for (k in -2..easyDaysAfterRace(5000.0)) {
                    val d = days[day(n + k)]
                    if (k == 0 || d == null) continue
                    assertTrue(d.sessions.none { isPlannedQuality(it) || it.type == WorkoutType.LONG }, "race ${day(n)}, ${d.date}")
                }
            }
        }
    }

    /** plan-edit.test.ts: the reason names the rule, and one day before the last three weeks it does not apply. */
    @Test
    fun aSecondRaceInTheLastThreeWeeksIsRefusedWithThatReason() {
        val race = assertNotNull(plan.goal.date)
        val s = Scene(plan, day(16))
        fun second(firstDaysOut: Int): PlanEditResult {
            val first = assertNotNull(s.edit(PlanEditRequest.AddTuneUp(DateKeys.addDays(race, -firstDaysOut), 5000.0)).plan)
            return editPlan(first, s.lived.progress, PlanEditRequest.AddTuneUp(DateKeys.addDays(race, -9), 5000.0), s.opts)
        }
        val refused = second(TUNE_UP_FINAL_DAYS)
        assertEquals(PlanEditStatus.REFUSED, refused.status)
        assertEquals("One race in the last three weeks before your goal race is enough.", refused.reason)
        assertFalse("One race in the last three weeks" in second(TUNE_UP_FINAL_DAYS + 1).reason.orEmpty())
    }

    @Test
    fun movingOrRemovingATuneUpRaceKeepsThePastAndTheHeldDays() {
        val rnd = Random(131)
        var moved = 0
        repeat(30) {
            val n = rnd.nextInt(2, 45)
            val base = Scene(plan, day(n))
            val held = HeldDays(day(n), day(n + rnd.nextInt(2, 9)), stop = false)
            val from = day(n + rnd.nextInt(12, 26))
            val added = base.edit(PlanEditRequest.AddTuneUp(from, 5000.0)).plan ?: return@repeat
            val opts = base.opts.copy(held = listOf(held))
            for (q in listOf(PlanEditRequest.MoveTuneUp(from, day(n + rnd.nextInt(1, 35))), PlanEditRequest.RemoveTuneUp(from))) {
                val label = "asOf=${base.asOf} $q"
                val r = editPlan(added, base.lived.progress, q, opts)
                val next = r.plan ?: continue
                moved++
                assertEquals((added.revision ?: 1) + 1, next.revision, label)
                assertPastKept(added, next, base.asOf, label)
                val ctx = guardCtx(opts.disruption, base.asOf)
                val accepted = assertNotNull(acceptedFindings(next, base.lived.progress, base.asOf, ctx), "$label cannot be stored")
                assertTrue(validatePlan(next, ctx.copy(accepted = accepted)).valid, label)
                val old = dayMap(added)
                for ((date, d) in dayMap(next).filterKeys { it in held.from..held.to }) {
                    fun sec(x: PlanDay?) = x?.sessions.orEmpty().sumOf { it.targetDurationSec ?: 0.0 }
                    assertTrue(d.sessions.none { it.type == WorkoutType.RACE || isPlannedQuality(it) }, "$label $date")
                    assertTrue(sec(d) <= sec(old[date]) + 1, "$label $date is longer")
                }
            }
        }
        assertTrue(moved > 25, "only $moved")
    }

    @Test
    fun aRaceDateWithNoTimeToEaseOffIsRefused() {
        val s = Scene(plan, day(24))
        val close = s.edit(PlanEditRequest.Goal(date = day(33)))
        assertEquals(PlanEditStatus.REFUSED, close.status)
        assertTrue(close.reason.orEmpty().startsWith("That is too close: leave at least 10 days"), close.reason)
        assertEquals(PlanEditRequest.Goal(date = day(34)), close.nearest)
        assertEquals(PlanEditStatus.READY, s.edit(PlanEditRequest.Goal(date = day(34))).status)
    }

    /** Up to three days earlier, to a date inside the minimum taper, is a correction, and it only ever eases the plan. */
    @Test
    fun correctingTheDateOfARaceThatIsAlmostHereOnlyEases() {
        val race = plan.goal.date!!
        var held = 0
        val min = newRaceMinDays(10_000.0)
        for (left in 2 until min + RACE_CORRECTION_MAX_DAYS) {
            val s = Scene(plan, DateKeys.addDays(race, -left))
            val hold = HeldDays(s.asOf, DateKeys.addDays(s.asOf, 2), stop = false)
            for (days in listOf(emptyList(), listOf(hold))) {
                for (back in 1..RACE_CORRECTION_MAX_DAYS) {
                    val date = DateKeys.addDays(race, -back)
                    // From the minimum on it is a new date, and the plan is rebuilt.
                    if (date <= s.asOf || left - back >= min) continue
                    val label = "$left days left, $back earlier, held $days"
                    val r = editPlan(plan, s.lived.progress, PlanEditRequest.Goal(date = date), s.opts.copy(held = days))
                    if (days.any { date <= it.to }) {
                        assertEquals(PlanEditStatus.REFUSED, r.status, label)
                        held++
                    } else {
                        assertEased(s, assertNotNull(r.plan, "$label: ${r.reason}"), date, label)
                        assertTrue(r.weeks.all { it.afterKm!! <= it.beforeKm!! }, "$label ${r.weeks}")
                    }
                }
            }
            val far = s.edit(PlanEditRequest.Goal(date = DateKeys.addDays(race, -RACE_CORRECTION_MAX_DAYS - 1)))
            assertEquals(PlanEditStatus.REFUSED, far.status)
            (far.nearest as? PlanEditRequest.Goal)?.let { assertTrue(it.date!! < race, "$left: $it") }
        }
        assertTrue(held > 0)
    }

    /** A second correction leaves the race as it was, and both together stay within the limit. */
    @Test
    fun aSecondCorrectionLeavesTheRaceAndStaysWithinTheLimit() {
        val race = plan.goal.date!!
        fun raceOf(p: TrainingPlan) = dayMap(p).getValue(p.goal.date!!).sessions.single().copy(date = null)
        val days = 1..RACE_CORRECTION_MAX_DAYS + 2
        val scenes = (4 until newRaceMinDays(10_000.0)).flatMap { left ->
            days.flatMap { one -> days.filter { it > one }.map { two -> Triple(left, one, two) } }
        }.filter { (left, one, two) -> one <= RACE_CORRECTION_MAX_DAYS && two < left - 1 }
        for ((left, one, two) in scenes) {
            val label = "$left days left, $one then $two earlier"
            val asOf = DateKeys.addDays(race, -left)
            val first = assertNotNull(Scene(plan, asOf).edit(PlanEditRequest.Goal(date = DateKeys.addDays(race, -one))).plan, label)
            val r = Scene(first, DateKeys.addDays(asOf, 1)).edit(PlanEditRequest.Goal(date = DateKeys.addDays(race, -two)))
            val next = r.plan
            if (two <= RACE_CORRECTION_MAX_DAYS) {
                assertEquals(raceOf(plan), raceOf(assertNotNull(next, "$label: ${r.reason}")), label)
                assertEquals(race, next?.raceBuiltFor, label)
            } else {
                assertEquals(PlanEditStatus.REFUSED, r.status, label)
                val near = (r.nearest as? PlanEditRequest.Goal)?.date ?: race
                assertTrue(DateKeys.daysBetween(near, race) <= RACE_CORRECTION_MAX_DAYS, "$label: $near")
            }
        }
        assertTrue(scenes.size > 20, "${scenes.size}")
    }

    /** Nothing between two corrections resets their limit or adds training before the race. */
    @Test
    fun aReplanOfACorrectedPlanKeepsTheLimitAndOnlyEases() {
        val race = plan.goal.date!!
        val steps = mapOf<String, (Scene) -> TrainingPlan?>(
            "rename" to { it.edit(PlanEditRequest.Goal(name = "City 10k")).plan },
            "goal time" to { it.edit(PlanEditRequest.Goal(goalTimeSec = 2700.0)).plan },
            "running days" to { it.edit(PlanEditRequest.Days(runDaysPerWeek = 4)).plan },
            "a day later" to { it.edit(PlanEditRequest.Goal(date = DateKeys.addDays(race, -2))).plan },
            "re-plan" to ::replanned
        )
        for (left in 6 until newRaceMinDays(10_000.0)) {
            val asOf = DateKeys.addDays(race, -left)
            val first = assertNotNull(Scene(plan, asOf).edit(PlanEditRequest.Goal(date = DateKeys.addDays(race, -3))).plan)
            for ((name, step) in steps) {
                val label = "$name, $left days left"
                val next = assertNotNull(step(Scene(first, asOf)), label)
                assertEquals(race, next.raceBuiltFor, label)
                val over = Scene(next, asOf).edit(PlanEditRequest.Goal(date = DateKeys.addDays(race, -4)))
                assertEquals(PlanEditStatus.REFUSED, over.status, label)
                val old = dayMap(first)
                for ((date, d) in dayMap(next).filterKeys { it >= asOf && it < first.goal.date!! }) {
                    val was = old.getValue(date).sessions
                    assertTrue(d.sessions.count(::isPlannedQuality) <= was.count(::isPlannedQuality), "$label $date is hard")
                    assertTrue(
                        d.sessions.sumOf { it.targetDistanceM ?: 0.0 } <= was.sumOf { it.targetDistanceM ?: 0.0 },
                        "$label $date is longer"
                    )
                }
            }
        }
    }

    /**
     * A race moved later is counted from its new day, and from the first correction on every date change and re-plan only
     * eases: no walk gets past the limit, and no day gets more running or a hard session.
     */
    @Test
    fun aWalkOfDateChangesNeitherPassesTheLimitNorAddsTraining() {
        val race = plan.goal.date!!
        val min = newRaceMinDays(10_000.0)
        val walks = (4..6).flatMap { left ->
            (1..4).flatMap { up -> listOf(-1, -3, 2).flatMap { a -> listOf(-2, 0, 3).map { b -> listOf(left, up, -1, a, b, 0) } } }
        }
        var eased = 0
        for (walk in walks) {
            val asOf = DateKeys.addDays(race, -walk.first())
            var now = plan
            var built = race
            for (step in walk.drop(1)) {
                val s = Scene(now, asOf)
                val old = now.goal.date!!
                val date = DateKeys.addDays(old, step)
                val label = "$walk: $old by $step"
                val next = if (step == 0) replanned(s) else s.edit(PlanEditRequest.Goal(date = date)).plan
                val room = DateKeys.daysBetween(asOf, date) >= min
                if (next == null) continue
                if (now.raceBuiltFor != null && !room) {
                    eased++
                    assertNoMore(now, next, asOf, label)
                } else if (room || step > 0) {
                    built = date
                }
                assertTrue(DateKeys.daysBetween(date, built) <= RACE_CORRECTION_MAX_DAYS, label)
                assertEquals(listOf(WorkoutType.RACE), dayMap(next).getValue(date).sessions.map { it.type }, label)
                now = next
            }
        }
        assertTrue(eased > 50, "$eased")
    }

    /** Built as the replays of the golden are: VDOT 48. Null when there is no such plan. */
    private fun planFor(distance: RaceDistance, weeks: Int, km: Double): TrainingPlan? {
        val history = disruptionLived(disruptionHandPlan(listOf("RQEEERL")), km, D_START, 0).runs
        val inputs = DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(D_START, -1), currentVdot = VDOT_48)
        val goal = RaceGoal(distance, name = "race", date = DateKeys.addDays(D_START, weeks * 7 - 1))
        val params = AthletePlanParams(goal = goal, startDate = D_START, weeks = weeks, asOf = D_START, planId = "p")
        return runCatching { buildAthletePlan(danielsPlanInputs(inputs), params).result.plan }.getOrNull()
    }

    private fun work(d: PlanDay?): List<Double> {
        val runs = d?.sessions.orEmpty().filter { it.type != WorkoutType.RACE && it.type != WorkoutType.REST }
        return listOf(
            runs.sumOf { it.targetDistanceM ?: 0.0 },
            runs.sumOf { it.targetDurationSec ?: 0.0 },
            runs.sumOf { it.targetTss ?: 0.0 },
            runs.count(::isPlannedQuality).toDouble()
        )
    }

    /** The plans of an edit or a re-plan on [asOf], which leave the race day where it is. */
    private fun rebuilt(plan: TrainingPlan, km: Double, metres: Double, asOf: String): Map<String, TrainingPlan?> {
        val lived = disruptionLived(plan, km, asOf, 0)
        val opts = PlanEditOptions(asOf, AthleteProfile(), lived.runs, VDOT_48)
        val replans = listOf(48.0, 49.4, 46.0).associate { v ->
            val at = ReplanOptions(asOf, AthleteProfile(), lived.runs, currentVdot = GivenVdot(v, VdotSource.RACE))
            "re-plan at $v" to replan(plan, lived.progress, at).plan
        }
        val edits = listOf(
            PlanEditRequest.Goal(goalTimeSec = metres * 0.3),
            PlanEditRequest.Days(runDaysPerWeek = 4),
            PlanEditRequest.Days(runDaysPerWeek = 7)
        ).associate { "$it" to editPlan(plan, lived.progress, it, opts).plan }
        return replans + edits
    }

    /** The days before the race of [next] that were compared with [plan]. */
    private fun assertNothingAdded(plan: TrainingPlan, next: TrainingPlan, asOf: String, label: String): Int {
        val old = dayMap(plan)
        val days = dayMap(next).filterKeys { it >= asOf && it < plan.goal.date!! }
        for ((date, d) in days) {
            work(d).zip(work(old[date])).forEach { (now, was) -> assertTrue(now <= was + 1e-6, "$label: $date $now > $was") }
        }
        return days.size
    }

    /** With no time left for a new taper no re-plan makes a day before the race longer or harder, for any goal (#1184). */
    @Test
    fun aReplanCloseToTheRaceAddsNothing() {
        var days = 0
        val goals = listOf(RaceDistance.FIVE_K to 5000.0, RaceDistance.TEN_K to 10_000.0) +
            listOf(RaceDistance.HALF to 21_097.5, RaceDistance.MARATHON to 42_195.0)
        for ((distance, metres) in goals) {
            for ((weeks, km) in listOf(6 to 25.0, 12 to 40.0, 16 to 60.0)) {
                val plan = planFor(distance, weeks, km) ?: continue
                for (left in 1 until newRaceMinDays(metres)) {
                    val asOf = DateKeys.addDays(plan.goal.date!!, -left)
                    days += rebuilt(plan, km, metres, asOf).entries.sumOf { (words, next) ->
                        next?.let { assertNothingAdded(plan, it, asOf, "$distance $weeks weeks $km km, $left left, $words") } ?: 0
                    }
                }
            }
        }
        assertTrue(days > 1000, "$days")
    }

    /** Moves the race of [plan] three days forward and back again a day at a time; how often it moved back. */
    private fun moveBack(plan: TrainingPlan, km: Double, left: Int, runDays: Int?, words: String): Int {
        val first = plan.goal.date!!
        val asOf = DateKeys.addDays(first, -left)
        val lived = disruptionLived(plan, km, asOf, 0)
        val opts = PlanEditOptions(asOf, AthleteProfile(), lived.runs, VDOT_48)
        fun edit(p: TrainingPlan, q: PlanEditRequest) = editPlan(p, lived.progress, q, opts)
        val start = runDays?.let { edit(plan, PlanEditRequest.Days(runDaysPerWeek = it)).plan } ?: plan
        var now = edit(start, PlanEditRequest.Goal(date = DateKeys.addDays(first, -3))).plan ?: return 0
        for (back in listOf(2, 1, 0)) {
            val label = "$words, $left left, $runDays days, $back before"
            val r = edit(now, PlanEditRequest.Goal(date = DateKeys.addDays(first, -back)))
            val next = assertNotNull(r.plan, "$label: ${r.reason}")
            assertNoMore(now, next, asOf, label)
            now = next
        }
        return 3
    }

    /** A corrected race can go back to any day up to its first one, and nothing is added on the way (#1188). */
    @Test
    fun aCorrectedRaceCanGoBackPartOfTheWay() {
        var moved = 0
        for (distance in listOf(RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)) {
            for ((weeks, km) in listOf(6 to 20.0, 12 to 40.0, 16 to 60.0)) {
                val plan = planFor(distance, weeks, km) ?: continue
                val words = "$distance $weeks weeks $km km"
                moved += (5..9).sumOf { left -> listOf(null, 3).sumOf { moveBack(plan, km, left, it, words) } }
            }
        }
        assertTrue(moved > 100, "$moved")
    }

    private fun replanned(s: Scene): TrainingPlan {
        val opts = ReplanOptions(s.asOf, AthleteProfile(), s.lived.runs, currentVdot = s.opts.currentVdot)
        return replan(s.plan, s.lived.progress, opts).plan
    }

    /** Until the race no day of [next] has more than in [before], and nothing hard is on the days after the old race. */
    private fun assertNoMore(before: TrainingPlan, next: TrainingPlan, asOf: String, label: String) {
        val old = dayMap(before)
        fun metres(ss: List<WorkoutSuggestion>) = ss.sumOf { it.targetDistanceM ?: 0.0 }
        for ((date, d) in dayMap(next).filterKeys { it >= asOf && it < next.goal.date!! }) {
            val was = old[date]?.sessions.orEmpty().takeIf { date < before.goal.date!! }
            val hard = was?.count(::isPlannedQuality) ?: 0
            assertTrue(d.sessions.count(::isPlannedQuality) <= hard, "$label: $date is hard")
            if (was != null) assertTrue(metres(d.sessions) <= metres(was), "$label: $date is longer")
        }
    }

    private fun assertEased(s: Scene, next: TrainingPlan, date: String, label: String) {
        assertPastKept(plan, next, s.asOf, label)
        assertStorable(s, next, label)
        assertEquals(date, next.endDate, label)
        val old = dayMap(plan)
        for ((on, d) in dayMap(next).filterKeys { it >= s.asOf }) {
            if (on == date) {
                assertEquals(listOf(WorkoutType.RACE), d.sessions.map { it.type }, label)
                continue
            }
            val was = old[on]?.sessions.orEmpty()
            assertTrue(d.sessions.sumOf { it.targetDistanceM ?: 0.0 } <= was.sumOf { it.targetDistanceM ?: 0.0 }, "$label $on is longer")
            assertTrue(d.sessions.sumOf { it.targetTss ?: 0.0 } <= was.sumOf { it.targetTss ?: 0.0 }, "$label $on is harder")
            assertTrue(d.sessions.count(::isPlannedQuality) <= was.count(::isPlannedQuality), "$label $on is hard")
        }
    }

    /** A store that re-checks the plan on read can keep it. */
    private fun assertStorable(s: Scene, next: TrainingPlan, label: String) {
        val ctx = guardCtx(s.opts.disruption, s.asOf)
        val accepted = assertNotNull(acceptedFindings(next, s.lived.progress, s.asOf, ctx, s.plan), "$label cannot be stored")
        assertTrue(validatePlan(next, ctx.copy(accepted = accepted)).valid, label)
    }

    private fun assertReplanKeepsTheRest(s: Scene, next: TrainingPlan, label: String) {
        val rest = assertNotNull(next.holds, label).first()
        val opts = ReplanOptions(s.asOf, AthleteProfile(), s.lived.runs, currentVdot = s.opts.currentVdot)
        val later = dayMap(replan(next, s.lived.progress, opts).plan).filterKeys { it >= rest.from && it <= rest.to }
        for ((date, d) in later) {
            assertTrue(d.sessions.all { it.type == WorkoutType.REST || it.type == WorkoutType.RACE }, "$label $date")
        }
    }

    private fun checkPain(s: Scene, severity: PainSeverity, stride: Boolean) {
        val r = painCheckIn(plan, s.lived.progress, PainReport(PainArea.KNEE, severity, stride), s.opts)
        val label = "asOf=${s.asOf} $severity stride=$stride"
        if (stride || severity == PainSeverity.SEVERE) assertEquals(PainLevel.STOP, r.level, label)
        val next = r.plan ?: return
        assertTrue(neverAddsLoad(plan, next, s.lived.progress, s.asOf), "$label adds load")
        assertPastKept(plan, next, s.asOf, label)
        assertStorable(s, next, label)
        if (r.level != PainLevel.EASE) assertReplanKeepsTheRest(s, next, label)
    }

    @Test
    fun painOnlyEverReducesAndAReplanKeepsTheRest() {
        for (asOfDay in 1..70 step 6) {
            val s = Scene(plan, day(asOfDay))
            for (severity in PainSeverity.entries) {
                checkPain(s, severity, stride = false)
                checkPain(s, severity, stride = true)
            }
        }
    }
}

private val VDOT_48 = GivenVdot(48.0, VdotSource.RACE)
