package org.stride.core.science.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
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
