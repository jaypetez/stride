package org.stride.core.science

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DanielsAllocationOptions
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.plan.taperDistanceClass
import org.stride.core.science.plan.taperLengthDays
import org.stride.core.science.plan.validateDanielsCaps
import org.stride.core.science.plan.validateDanielsPlan
import org.stride.core.science.plan.validateDanielsTaper
import org.stride.core.science.plan.validatePlan

/**
 * Guardrail test for the Kotlin Daniels builder (PLAN-049, AGENTS.md rule 2): the TS property grid of
 * packages/core/test/daniels-plan.guardrail.test.ts (every corner of distance x weeks 4-24 x run days 3-7 x VDOT 30-70 x
 * 20-100 km, plus the same seeded mulberry32 sample of the interior) and a few marathon 2Q plans all validate with zero
 * errors, taper correctly and keep a rest day every week.
 */
class DanielsPlanGuardrailTest {
    private data class Case(
        val distance: RaceDistance,
        val weeks: Int,
        val runDays: Int,
        val vdot: Int,
        val km: Int,
        val kind: PlanKind,
        val longRunDay: Int? = null,
        val unavailable: List<Int>? = null,
        val entry: DanielsAllocationOptions? = null
    )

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

    @Suppress("NestedBlockDepth") // the TS grid loops
    private fun grid(): List<Case> {
        val out = mutableListOf<Case>()
        val distances = listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF)
        for (distance in distances) {
            for (weeks in listOf(4, 24)) {
                for (runDays in listOf(3, 7)) {
                    for (vdot in listOf(
                        30,
                        70
                    )) {
                        for (km in listOf(20, 100)) out.add(Case(distance, weeks, runDays, vdot, km, PlanKind.RACE))
                    }
                }
            }
        }
        val rnd = Prng(598)
        fun pick(lo: Int, hi: Int) = lo + floor(rnd.next() * (hi - lo + 1)).toInt()
        repeat(120) {
            val distance = distances[pick(0, 2)]
            val weeks = pick(4, 24)
            val runDays = pick(3, 7)
            val vdot = pick(30, 70)
            val km = pick(20, 100)
            val kind = if (rnd.next() < 0.2) PlanKind.BUILD else PlanKind.RACE
            val longRunDay = pick(1, 7)
            val unavailable = if (rnd.next() < 0.3) listOf(pick(1, 7)) else null
            out.add(Case(distance, weeks, runDays, vdot, km, kind, longRunDay, unavailable))
        }
        // Marathon 2Q plans (PLAN-024): trained and untrained runners, short and full blocks.
        out.add(Case(RaceDistance.MARATHON, 18, 5, 50, 60, PlanKind.RACE, 7, entry = DanielsAllocationOptions(skipPhaseI = true)))
        out.add(Case(RaceDistance.MARATHON, 12, 6, 45, 50, PlanKind.RACE))
        out.add(Case(RaceDistance.MARATHON, 24, 4, 55, 80, PlanKind.RACE, 6, entry = DanielsAllocationOptions(skipPhaseI = true)))
        return out
    }

    private fun params(c: Case) = DanielsPlanParams(
        goal = RaceGoal(distance = c.distance),
        preferences = PlanPreferences(runDaysPerWeek = c.runDays, longRunDay = c.longRunDay ?: 7, unavailableDays = c.unavailable),
        vdot = c.vdot.toDouble(),
        recentWeeklyKm = c.km.toDouble(),
        startDate = "2027-01-04",
        weeks = c.weeks,
        asOf = "2026-12-09T00:00:00Z",
        planId = "grid",
        kind = c.kind,
        entry = c.entry
    )

    private fun errors(vs: List<GuardrailViolation>) = vs.filter { it.severity == "error" }.map { "${it.rule}: ${it.message}" }

    @Test
    fun everyGridPlanValidatesAndTapers() {
        val cases = grid()
        assertTrue(cases.size > 150)
        val failures = cases.mapNotNull { c ->
            val label = "$c"
            val (plan, ctx) = runCatching { buildDanielsPlan(params(c)) }.getOrElse { return@mapNotNull "$label: threw $it" }
            val problems = buildList {
                if (plan.methodology != PlanMethodology.DANIELS) add("methodology ${plan.methodology}")
                addAll(errors(validatePlan(plan, ctx).violations))
                addAll(errors(validateDanielsPlan(plan, ctx).violations))
                addAll(errors(validateDanielsCaps(plan)))
                val taperWeeks = plan.weeks.count { it.phase == PlanPhase.TAPER }
                if (c.kind == PlanKind.BUILD) {
                    if (taperWeeks != 0) add("build plan has $taperWeeks taper weeks")
                } else {
                    val expected =
                        min(plan.weeks.size, ceil(taperLengthDays(taperDistanceClass(c.distance), plan.weeks.size) / 7.0).toInt())
                    if (taperWeeks != expected) add("taper weeks $taperWeeks, expected $expected")
                    addAll(errors(validateDanielsTaper(plan)))
                    if (plan.weeks.last().days.last().sessions.first().type != WorkoutType.RACE) add("no race on the last day")
                }
                plan.weeks.forEach { w ->
                    val runs = w.days.count { d -> d.sessions.any { it.type != WorkoutType.REST } }
                    if (runs > 6) add("week ${w.weekNumber} has $runs runs")
                }
            }
            problems.takeIf { it.isNotEmpty() }?.let { "$label: ${it.joinToString("; ")}" }
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }
}
