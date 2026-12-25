package org.stride.core.science.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.applyHeatToWorkout
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/**
 * Held days stay held (packages/core/test/held-days.guardrail.test.ts). An illness check-in rests or eases days, and so
 * do the holds a plan carries (pain, time off); no later rule may put work back on them. A sweep over fevers and head
 * colds, breaks, low readiness on every earlier day of the week, pain holds, re-plans and heat: a held day has no hard
 * session and a rest day no run, a hard session never lands next to another one, and no week gets heavier.
 */
class HeldDaysTest {
    private enum class Variant { PLAIN, PAIN_MILD, PAIN_MODERATE, PAIN_SEVERE, REPLANNED }

    private enum class Ill(val note: String?) { FEVER("fever"), COLD("head cold"), NONE(null) }

    /** One day of one spell. */
    private data class Case(
        val ill: Ill,
        val answeredOn: String,
        val since: String,
        val asOf: String,
        val missed: Int,
        val low: Set<String>
    )

    private class Totals(var cases: Int = 0, var heldDays: Int = 0, var moved: Int = 0)

    private fun byDate(p: TrainingPlan) = p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it.sessions } }.toMap()

    private fun hard(ss: List<WorkoutSuggestion>?) = ss.orEmpty().any(::isPlannedQuality)

    private fun low(days: Set<String>) = days.associateWith { DayReadiness(ReadinessLevel.LOW, 40) }

    /** The plan as saved: untouched, with a pain check-in's holds, or rebuilt. */
    private fun saved(plan: TrainingPlan, variant: Variant): TrainingPlan {
        val lived = disruptionLived(plan, 40.0, PAIN_FROM, 0)
        val severity = when (variant) {
            Variant.PLAIN -> return plan

            Variant.REPLANNED -> return replan(
                plan,
                lived.progress,
                ReplanOptions(asOf = PAIN_FROM, profile = AthleteProfile(), runs = lived.runs, currentVdot = VDOT)
            ).plan

            Variant.PAIN_MILD -> PainSeverity.MILD

            Variant.PAIN_MODERATE -> PainSeverity.MODERATE

            Variant.PAIN_SEVERE -> PainSeverity.SEVERE
        }
        val report = PainReport(PainArea.KNEE, severity, changesStride = false)
        return assertNotNull(painCheckIn(plan, lived.progress, report, PlanEditOptions(PAIN_FROM, AthleteProfile(), lived.runs)).plan)
    }

    private fun today(plan: TrainingPlan, lived: DisruptionLived, c: Case) = adaptPlanForToday(
        TodayAdaptationInput(
            plan = plan,
            progress = lived.progress,
            gap = GapOptions(DisruptionOptions(c.asOf, lived.runs), AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE)),
            dailyLoads = lived.dailyLoads,
            note = c.ill.note,
            readiness = low(c.low),
            sickSince = c.since.takeIf { c.ill != Ill.NONE },
            symptomFreeSince = c.answeredOn.takeIf { c.ill != Ill.NONE }
        )
    )

    /** The last day the illness holds: a head cold's own day, or a fever's two rest days and then its easy days. */
    private fun easyUntil(c: Case): String {
        val sick = maxOf(2, DateKeys.daysBetween(c.since, c.answeredOn))
        return DateKeys.addDays(c.answeredOn, if (c.ill == Ill.FEVER) 1 + sick else 0)
    }

    /** Two hard days in a row only where the plan had both. */
    private fun checkNotStacked(
        date: String,
        before: Map<String, List<WorkoutSuggestion>>,
        days: Map<String, List<WorkoutSuggestion>>,
        label: String
    ) {
        val next = DateKeys.addDays(date, 1)
        if (hard(days[date]) && hard(days[next])) assertTrue(hard(before[date]) && hard(before[next]), "$date stacked $label")
    }

    private fun check(plan: TrainingPlan, c: Case, totals: Totals) {
        val lived = disruptionLived(plan, 40.0, c.asOf, c.missed)
        val out = assertNotNull(today(plan, lived, c).plan)
        val before = byDate(plan)
        val days = byDate(out)
        val label = "$c holds=${plan.holds?.map { "${it.kind} ${it.from}" }}"
        val until = easyUntil(c)
        val restUntil = DateKeys.addDays(c.answeredOn, if (c.ill == Ill.FEVER) 1 else -1)
        totals.cases++
        for ((date, sessions) in days) {
            if (date < c.asOf) continue
            val ill = c.ill != Ill.NONE && date <= until
            val own = plan.holds.orEmpty().filter { date >= it.from && date <= it.to }
            if (ill || own.isNotEmpty()) {
                totals.heldDays++
                assertFalse(hard(sessions) && (ill || !hard(before[date])), "$date $label")
                val rest = (ill && date <= restUntil) || own.any { it.kind == PlanHoldKind.REST }
                sessions.forEach { checkHeld(it, rest, ill && c.ill == Ill.COLD, "$date $label") }
            }
            if (hard(sessions) && !hard(before[date])) totals.moved++
            checkNotStacked(date, before, days, label)
        }
        assertTrue(neverAddsLoad(plan, out, lived.progress, c.asOf), label)
    }

    private fun checkHeld(s: WorkoutSuggestion, rest: Boolean, cold: Boolean, label: String) {
        if (rest) assertFalse(isAdaptableRun(s), "rests $label")
        if (cold && isAdaptableRun(s)) assertTrue((s.targetDurationSec ?: 0.0) <= ILLNESS_ABOVE_NECK_MAX_MIN * 60, label)
        for (heat in HOT) {
            val hot = applyHeatToWorkout(s, heat)
            assertFalse(isPlannedQuality(hot) && !isPlannedQuality(s), "heat $label")
            if (!isAdaptableRun(s)) assertEquals(s.type, hot.type, "heat $label")
        }
    }

    /** Every kind of day of every spell, a seeded share of them: with a random set of low days, and with all of them low. */
    private fun sweep(plan: TrainingPlan, seed: Int, totals: Totals) {
        val rnd = Random(seed)
        for (c in cases(rnd)) if (rnd.nextDouble() < SHARE) check(plan, c, totals)
    }

    private fun cases(rnd: Random): Sequence<Case> = sequence {
        for (ill in Ill.entries) {
            for (a in 7 until 14) {
                val answeredOn = DateKeys.addDays(D_START, a)
                for (sick in if (ill == Ill.FEVER) listOf(0, 2) else listOf(0)) {
                    for (k in 0..if (ill == Ill.FEVER) 5 else 1) {
                        val asOf = DateKeys.addDays(answeredOn, k)
                        val earlier = (0..(a + k) % 7).map { DateKeys.addDays(asOf, -it) }
                        for (missed in listOf(0, 2, 8)) {
                            val since = DateKeys.addDays(answeredOn, -sick)
                            yield(Case(ill, answeredOn, since, asOf, missed, earlier.toSet()))
                            yield(Case(ill, answeredOn, since, asOf, missed, earlier.filter { rnd.nextBoolean() }.toSet()))
                        }
                    }
                }
            }
        }
    }

    private fun sweepAll(variant: Variant): Totals {
        val totals = Totals()
        WEEKS.forEachIndexed { i, w -> sweep(saved(disruptionHandPlan(listOf(w, w, w, "REEEERX")), variant), 100 + i, totals) }
        sweep(saved(disruptionDanielsPlan(), variant), 7, totals)
        assertTrue(totals.cases > 400, "${totals.cases} cases")
        assertTrue(totals.heldDays > 500, "${totals.heldDays} held days")
        return totals
    }

    @Test
    fun noRulePutsWorkBackOnAnIllnessDay() {
        // The rules still move sessions on days that are free.
        assertTrue(sweepAll(Variant.PLAIN).moved > 0)
    }

    @Test
    fun norOnTheDaysAfterPain() {
        sweepAll(Variant.PAIN_MILD)
        sweepAll(Variant.PAIN_MODERATE)
        sweepAll(Variant.PAIN_SEVERE)
    }

    @Test
    fun norAfterARePlan() {
        sweepAll(Variant.REPLANNED)
    }

    @Test
    fun lowReadinessOnBothRestDaysOfAFeverMovesNothingOntoTheFirstEasyDay() {
        val plan = disruptionHandPlan(HAND)
        val c = Case(Ill.FEVER, "2026-03-10", "2026-03-10", "2026-03-11", 2, setOf("2026-03-10", "2026-03-11"))
        val out = assertNotNull(today(plan, disruptionLived(plan, 40.0, c.asOf, 2), c).plan)
        assertEquals(listOf(WorkoutType.EASY), byDate(out).getValue("2026-03-12").map { it.type })
    }

    @Test
    fun aMissedSessionNeverMovesOntoTheEasyDaysAfterPain() {
        val plan = saved(disruptionHandPlan(listOf("RQEEEEL", "RQEEEEL", "REEEERX")), Variant.PAIN_MILD)
        val until = plan.holds.orEmpty().last().to
        for ((missed, low) in listOf(1 to setOf(PAIN_FROM, DateKeys.addDays(PAIN_FROM, -1)), 2 to emptySet())) {
            val c = Case(Ill.NONE, PAIN_FROM, PAIN_FROM, PAIN_FROM, missed, low)
            val out = assertNotNull(today(plan, disruptionLived(plan, 40.0, PAIN_FROM, missed), c).plan)
            val held = byDate(out).filterKeys { it >= PAIN_FROM && it <= until }
            assertTrue(held.size > 1)
            assertTrue(held.values.none(::hard), "missed=$missed low=$low")
        }
    }

    @Test
    fun aDeferredSessionGoesPastTheHoldWhenItFitsElseItIsDropped() {
        val plan = disruptionHandPlan(listOf("RQEEEEL", "RQEEEEL", "REEEERX"))
        val asOf = "2026-03-10"
        fun hardDays(vararg held: HeldDays): List<String> {
            val opts = ReadinessPlanOptions(DisruptionOptions(asOf), low(setOf(asOf)), held = held.toList())
            val out = assertNotNull(applyReadinessToPlan(plan, disruptionLived(plan, 40.0, asOf, 0).progress, opts).result.plan)
            return byDate(out).filter { it.key.startsWith("2026-03-1") && hard(it.value) }.keys.toList()
        }
        assertEquals(listOf("2026-03-11"), hardDays())
        assertEquals(listOf("2026-03-12"), hardDays(HeldDays("2026-03-11", "2026-03-11")))
        assertEquals(emptyList(), hardDays(HeldDays("2026-03-11", "2026-03-12")))
    }

    @Test
    fun aCardiacStopHasNoPlanWhateverTheReadiness() {
        val plan = disruptionHandPlan(HAND)
        for (k in 7 until 14) {
            val asOf = DateKeys.addDays(D_START, k)
            val lived = disruptionLived(plan, 40.0, asOf, 2)
            val out = adaptPlanForToday(
                TodayAdaptationInput(
                    plan = plan,
                    progress = lived.progress,
                    gap = GapOptions(DisruptionOptions(asOf, lived.runs), AthleteProfile()),
                    dailyLoads = lived.dailyLoads,
                    note = "chest pain",
                    readiness = low((0..6).map { DateKeys.addDays(asOf, -it) }.toSet())
                )
            )
            assertTrue(out.halted)
            assertNull(out.plan)
            assertNull(out.today)
            assertTrue(out.changes.isEmpty())
        }
    }

    private companion object {
        const val SHARE = 0.15

        /** Wednesday of the second week: the hard session of the day before is still free to be moved. */
        val PAIN_FROM = DateKeys.addDays(D_START, 9)
        val WEEKS = listOf("RQEEERL", "REQEEEL", "RQEEQEL", "REEQEEL", "EQEEERL")
        val VDOT = GivenVdot(50.0, VdotSource.RACE)
        val HOT = listOf(heatAdjustmentPct(28.0, 18.0), heatAdjustmentPct(40.0, 30.0))
    }
}
