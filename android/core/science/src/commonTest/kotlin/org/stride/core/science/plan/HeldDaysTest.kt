package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/**
 * Held days stay held (#1142, packages/core/test/held-days.guardrail.test.ts). An illness rests or eases days, and so
 * does a return from a break; low readiness on an earlier day of the week may never move a hard session onto them.
 */
class HeldDaysTest {
    /** One adapted day of the sweep; [afterBreak] is the plan after the break step alone. */
    private class Case(
        val label: String,
        val asOf: String,
        val out: TodayAdaptation,
        val days: Map<String, List<WorkoutSuggestion>>,
        val afterBreak: Map<String, List<WorkoutSuggestion>>
    )

    private fun byDate(p: TrainingPlan) = p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it.sessions } }.toMap()

    private fun hard(ss: List<WorkoutSuggestion>?) = ss.orEmpty().any(::isPlannedQuality)

    private fun low(days: List<String>) = days.associateWith { DayReadiness(ReadinessLevel.LOW, 40) }

    /** Every day of week 2, for each break length, with some and with all earlier days of the week low. */
    private fun sweep(notes: List<String?>, breaks: List<Int>, settled: Boolean = false): Sequence<Case> = sequence {
        for (week in WEEKS) {
            val plan = disruptionHandPlan(List(5) { week } + "REEEERX")
            for (a in 7 until 14) {
                val asOf = DateKeys.addDays(D_START, a)
                for (missed in breaks) {
                    val lived = disruptionLived(plan, 40.0, asOf, missed)
                    val gapOptions = GapOptions(
                        DisruptionOptions(asOf, lived.runs),
                        AthleteProfile(),
                        GapCurrentVdot(50.0, VdotSource.RACE)
                    )
                    val gap = detectGap(lived.progress, lived.dailyLoads, asOf)
                    val saved = assertNotNull(adaptForGap(plan, lived.progress, gap, gapOptions).result.plan)
                    for (back in listOf(listOf(1), listOf(0, 1), listOf(1, 2), (0..6).toList())) {
                        val lowDays = back.filter { it <= a % 7 }.map { DateKeys.addDays(asOf, -it) }
                        for (note in notes) {
                            val out = adaptPlanForToday(
                                TodayAdaptationInput(
                                    plan = if (settled) saved else plan,
                                    progress = lived.progress,
                                    gap = gapOptions,
                                    dailyLoads = lived.dailyLoads,
                                    note = note,
                                    readiness = low(lowDays),
                                    settledGaps = if (settled) listOf(gap) else emptyList()
                                )
                            )
                            val label = "$week $asOf missed=$missed low=$lowDays $note settled=$settled"
                            val adapted = assertNotNull(out.plan, label)
                            assertTrue(neverAddsLoad(plan, adapted, lived.progress, asOf), label)
                            yield(Case(label, asOf, out, byDate(adapted), byDate(saved)))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun noHardSessionLandsOnADayAnIllnessRestsOrEases() {
        var cases = 0
        for (c in sweep(listOf("fever", "head cold"), listOf(0, 1, 2, 4, 8))) {
            cases++
            for (k in 0..1) assertFalse(hard(c.days[DateKeys.addDays(c.asOf, k)]), c.label)
        }
        assertTrue(cases > 1000, "$cases cases")
    }

    @Test
    fun anInjuryNoteLeavesNoRunTodayWhateverTheOtherRulesMoved() {
        for (c in sweep(listOf("sharp knee pain, injured"), listOf(0, 1, 4, 8))) {
            assertEquals(listOf(WorkoutType.REST), c.days[c.asOf]?.map { it.type }, c.label)
        }
    }

    private fun checkReturnDays(settled: Boolean) {
        var heldDays = 0
        for (c in sweep(listOf(null), listOf(3, 4, 5, 8, 14), settled)) {
            val held = assertNotNull(heldAfterGap(c.out.gap), c.label)
            for ((date, sessions) in c.days) {
                if (date < c.asOf || date < held.from || date > held.to) continue
                heldDays++
                assertFalse(hard(sessions) && !hard(c.afterBreak[date]), "$date ${c.label}")
            }
        }
        assertTrue(heldDays > 500, "$heldDays held days")
    }

    @Test
    fun norOnTheEasyDaysOfAReturnFromABreak() = checkReturnDays(settled = false)

    @Test
    fun norWhenTheSavedPlanAlreadyHoldsTheReturn() = checkReturnDays(settled = true)

    @Test
    fun eachKindOfBreakHoldsItsEasyDays() {
        fun held(days: Int, band: GapBand) =
            heldAfterGap(TrainingGap(days, band, "2026-03-01", "2026-03-10", ongoing = true, missedKeys = emptyList()))
        assertNull(held(0, GapBand.NONE))
        assertNull(held(2, GapBand.CARRY_ON))
        assertEquals(HeldDays("2026-03-11", "2026-03-12"), held(4, GapBand.RESUME))
        val end = DateKeys.addDays("2026-03-10", gapReturnDays(9))
        assertEquals(HeldDays("2026-03-11", end), held(9, GapBand.RETURN_SHORT))
    }

    @Test
    fun aDeferredSessionGoesPastTheHeldDaysWhenItFitsElseItIsDropped() {
        val plan = disruptionHandPlan(listOf("RQEEEEL", "RQEEEEL", "REEEERX"))
        val asOf = "2026-03-10"
        fun hardDays(vararg held: HeldDays): List<String> {
            val opts = ReadinessPlanOptions(DisruptionOptions(asOf), low(listOf(asOf)), held = held.toList())
            val out = assertNotNull(applyReadinessToPlan(plan, disruptionLived(plan, 40.0, asOf, 0).progress, opts).result.plan)
            return byDate(out).filter { it.key.startsWith("2026-03-1") && hard(it.value) }.keys.toList()
        }
        assertEquals(listOf("2026-03-11"), hardDays())
        assertEquals(listOf("2026-03-12"), hardDays(HeldDays("2026-03-11", "2026-03-11")))
        assertEquals(emptyList(), hardDays(HeldDays("2026-03-11", "2026-03-12")))
    }

    private companion object {
        val WEEKS = listOf("RQEEERL", "REQEEEL", "RQEEQEL", "REEQEEL", "EQEEERL")
    }
}
