package org.stride.core.science.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RedFlagSeverity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/**
 * PLAN-033 properties (packages/core/test/disruptions.test.ts and disruptions.guardrail.test.ts): readiness defers but
 * never adds intensity or volume, no week after a break holds more than the plan it replaces planned for it, history
 * never changes, and a cardiac red flag halts with no plan.
 */
class DisruptionsPropertyTest {
    private val rq = listOf("REQEERL", "REQEERL", "REQEERL", "REEEERX")

    /** Every day before asOf, and every day with a run session, is the same in [after] as in [before]. */
    private fun assertHistoryKept(before: TrainingPlan, after: TrainingPlan, progress: PlanProgress, asOf: String, label: String) {
        val ran = progress.entries.filter { it.actualDistanceM != null }.map { it.key }.toSet()
        val old = before.weeks.flatMap { w -> w.days.map { planDayDate(before, w, it) to it } }.toMap()
        for (w in after.weeks) {
            for (d in w.days) {
                val date = planDayDate(after, w, d)
                val kept = date < asOf || d.sessions.indices.any { sessionKey(date, it) in ran }
                if (kept) assertEquals(old[date], d, "$label: $date changed")
            }
        }
    }

    @Test
    fun readinessNeverAddsIntensityOrVolume() {
        val rnd = Random(606)
        var cases = 0
        for (spec in listOf(rq, HAND)) {
            val plan = disruptionHandPlan(spec)
            for (asOfDay in 0 until 21) {
                val asOf = DateKeys.addDays(D_START, asOfDay)
                repeat(4) {
                    val missed = rnd.nextInt(0, 4)
                    val lived = disruptionLived(plan, 40.0, asOf, missed)
                    val readiness = (0 until 7)
                        .map { DateKeys.addDays(asOf, -it) }
                        .filter { rnd.nextDouble() < 0.5 }
                        .associateWith { DayReadiness(ReadinessLevel.LOW, 30) }
                    val deload = if (rnd.nextInt(5) == 0) "A checkpoint deload." else null
                    val opts = ReadinessPlanOptions(DisruptionOptions(asOf, lived.runs), readiness, deload)
                    val r = applyReadinessToPlan(plan, lived.progress, opts)
                    val out = r.result.plan!!
                    val label = "spec=${spec.first()} asOf=$asOf missed=$missed low=${readiness.keys.sorted()}"
                    assertTrue(neverAddsLoad(plan, out, lived.progress, asOf), "$label adds load")
                    assertHistoryKept(plan, out, lived.progress, asOf, label)
                    // Good readiness never changes anything.
                    val good = applyReadinessToPlan(
                        plan,
                        lived.progress,
                        ReadinessPlanOptions(DisruptionOptions(asOf), readiness.mapValues { DayReadiness(ReadinessLevel.HIGH, 90) })
                    )
                    assertEquals(plan, good.result.plan, "$label: good readiness changed the plan")
                    cases++
                }
            }
        }
        assertTrue(cases > 100)
    }

    @Test
    fun noWeekAfterABreakExceedsItsPlannedVolume() {
        for (asOfDay in 3 until 24) {
            val asOf = DateKeys.addDays(D_START, asOfDay)
            for (missed in 0..asOfDay) {
                val plan = disruptionHandPlan(HAND)
                val lived = disruptionLived(plan, 40.0, asOf, missed)
                val gap = detectGap(lived.progress, lived.dailyLoads, asOf)
                val r = adaptForGap(
                    plan,
                    lived.progress,
                    gap,
                    GapOptions(DisruptionOptions(asOf, lived.runs), AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE))
                )
                val out = r.result.plan!!
                val label = "asOf=$asOf missed=$missed band=${gap.band}"
                assertTrue(neverAddsLoad(plan, out, lived.progress, asOf), "$label adds load")
                assertHistoryKept(plan, out, lived.progress, asOf, label)
            }
        }
    }

    @Test
    fun aLongBreakReplansWithoutAddingLoad() {
        val plan = disruptionDanielsPlan()
        for ((asOfDay, missed) in listOf(30 to 7, 44 to 12, 44 to 16, 50 to 28, 60 to 35)) {
            val asOf = DateKeys.addDays(D_START, asOfDay)
            val lived = disruptionLived(plan, 50.0, asOf, missed)
            val gap = detectGap(lived.progress, lived.dailyLoads, asOf)
            assertTrue(gap.days >= missed, "asOf=$asOf gap=${gap.days}")
            val r = adaptForGap(
                plan,
                lived.progress,
                gap,
                GapOptions(DisruptionOptions(asOf, lived.runs), AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE))
            )
            val out = r.result.plan!!
            assertTrue(neverAddsLoad(plan, out, lived.progress, asOf), "asOf=$asOf missed=$missed adds load")
            assertHistoryKept(plan, out, lived.progress, asOf, "asOf=$asOf missed=$missed")
            assertEquals(out.goal.date, plan.goal.date)
            assertTrue(r.vdot!!.after!! <= 50.0)
        }
    }

    @Test
    fun cardiacRedFlagsHaltWithNoPlan() {
        val plan = disruptionHandPlan(HAND)
        val notes = listOf(
            "had a cold, now chest pain",
            "palpitations on the run",
            "fainted after the run",
            "unusual breathlessness on easy runs"
        )
        for (note in notes) {
            val r = adaptForIllness(plan, null, IllnessOptions(DisruptionOptions("2026-03-10"), note = note))
            assertEquals(IllnessKind.CARDIAC, r.kind, note)
            assertTrue(r.result.halted, note)
            assertNull(r.result.plan, note)
            assertNull(r.result.validation, note)
            val stop = org.stride.core.science.coach.detectRedFlags(org.stride.core.science.coach.RedFlagInput(text = note))
                .single { it.severity == RedFlagSeverity.STOP }.message
            assertEquals(listOf(stop), r.result.flags)
            assertEquals(stop, r.result.reasons.first())
            val today = adaptPlanForToday(
                TodayAdaptationInput(
                    plan = plan,
                    progress = null,
                    gap = GapOptions(DisruptionOptions("2026-03-10"), AthleteProfile()),
                    dailyLoads = emptyList(),
                    note = note
                )
            )
            assertTrue(today.halted)
            assertNull(today.plan)
            assertNull(today.today)
        }
    }

    @Test
    fun todayCombinesTheRulesAndOnlyReduces() {
        val plan = disruptionHandPlan(rq)
        val asOf = "2026-03-11"
        val lived = disruptionLived(plan, 40.0, asOf, 0)
        val today = adaptPlanForToday(
            TodayAdaptationInput(
                plan = plan,
                progress = lived.progress,
                gap = GapOptions(DisruptionOptions(asOf, lived.runs), AthleteProfile()),
                dailyLoads = lived.dailyLoads,
                note = "runny nose",
                readiness = mapOf(asOf to DayReadiness(ReadinessLevel.LOW, 30))
            )
        )
        assertEquals(IllnessKind.ABOVE_NECK, today.illness)
        assertTrue(today.today!!.none(::isPlannedQuality))
        assertTrue(neverAddsLoad(plan, today.plan!!, lived.progress, asOf))
        assertTrue(today.reasons.isNotEmpty())
    }
}
