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
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/**
 * Held days stay held (#1142, packages/core/test/held-days.guardrail.test.ts). An illness check-in rests or eases days,
 * and so do a return from a break and the holds a plan carries (pain, time off); no later rule may put work back on them.
 * A sweep over fevers and head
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

    private fun today(plan: TrainingPlan, lived: DisruptionLived, c: Case, note: String? = c.ill.note) = adaptPlanForToday(
        TodayAdaptationInput(
            plan = plan,
            progress = lived.progress,
            gap = GapOptions(DisruptionOptions(c.asOf, lived.runs), AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE)),
            dailyLoads = lived.dailyLoads,
            note = note,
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
        // A share of the cases: each one runs every rule again.
        if (totals.cases % INJURED_EVERY == 0) {
            val injured = assertNotNull(today(plan, lived, c, listOfNotNull(c.ill.note, INJURED).joinToString(", ")).plan, label)
            checkInjury(out, injured, c.asOf, lived, label)
        }
        totals.cases++
        for ((date, sessions) in days) {
            if (date < c.asOf) continue
            val ill = c.ill != Ill.NONE && date <= until
            val own = plan.holds.orEmpty().filter { date >= it.from && date <= it.to }
            if (ill || own.isNotEmpty()) {
                totals.heldDays++
                assertFalse(hard(sessions) && (ill || !hard(before[date])), "$date $label")
                val rest = (ill && date <= restUntil) || own.any { it.kind == PlanHoldKind.REST }
                sessions.forEach { checkHeld(it, rest, ill, "$date $label") }
            }
            if (hard(sessions) && !hard(before[date])) totals.moved++
            checkNotStacked(date, before, days, label)
        }
        assertTrue(neverAddsLoad(plan, out, lived.progress, c.asOf), label)
    }

    /** With an injury in the note, [asOf] has no run and no other day, held or not, gets another session or a longer one. */
    private fun checkInjury(without: TrainingPlan, injured: TrainingPlan, asOf: String, lived: DisruptionLived, label: String) {
        val ran = lived.progress.entries.any {
            it.date == asOf && (it.status == PlanSessionStatus.COMPLETED || it.status == PlanSessionStatus.PARTIAL)
        }
        val other = byDate(without)
        for ((date, sessions) in byDate(injured)) {
            val was = other[date].orEmpty()
            if (date == asOf && !ran) {
                assertFalse(sessions.any(::isAdaptableRun), "$date rests injured $label")
                assertEquals(was.filter { it.type == WorkoutType.RACE }, sessions.filter { it.type == WorkoutType.RACE }, "$date $label")
            } else {
                assertEquals(was.size, sessions.size, "$date injured $label")
                // The week is lighter by today's run, so the weekly guardrails can shorten or drop another easy one.
                sessions.zip(was).forEach { (s, w) ->
                    assertTrue(s.type == w.type || s.type == WorkoutType.REST, "$date injured $label")
                    assertTrue((s.targetDurationSec ?: 0.0) <= (w.targetDurationSec ?: 0.0), "$date injured $label")
                }
            }
        }
    }

    private fun checkHeld(s: WorkoutSuggestion, rest: Boolean, ill: Boolean, label: String) {
        if (rest) assertFalse(isAdaptableRun(s), "rests $label")
        // A head cold and the easy days after a fever have the same limit.
        if (ill && isAdaptableRun(s)) assertTrue((s.targetDurationSec ?: 0.0) <= ILLNESS_SYSTEMIC_EASY_MAX_MIN * 60, label)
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

    /** How a break meets the readiness rule: new, on a plan that a pain check-in holds too, or in the saved plan already. */
    private enum class Break { NEW, WITH_A_SAVED_HOLD, SETTLED }

    /** One day of week 2 after a break; [low] are the days with low readiness. */
    private class BreakDay(val plan: TrainingPlan, val asOf: String, val missed: Int, val kind: Break, val low: Set<String>) {
        val label = "$kind $asOf missed=$missed low=$low"
    }

    private fun breakDays(kind: Break): Sequence<BreakDay> = sequence {
        for (week in WEEKS) {
            val hand = disruptionHandPlan(List(5) { week } + "REEEERX")
            val plan = if (kind == Break.WITH_A_SAVED_HOLD) saved(hand, Variant.PAIN_MILD) else hand
            for (a in 7 until 14) {
                val asOf = DateKeys.addDays(D_START, a)
                for (missed in 3..14) {
                    for (back in listOf(listOf(1), listOf(0, 1), listOf(1, 2), (0..6).toList())) {
                        val low = back.filter { it <= a % 7 }.map { DateKeys.addDays(asOf, -it) }.toSet()
                        yield(BreakDay(plan, asOf, missed, kind, low))
                    }
                }
            }
        }
    }

    /** The days the break holds, and those of them with a hard session that the break step alone did not leave there. */
    private fun landed(d: BreakDay): Pair<Int, List<String>> {
        val lived = disruptionLived(d.plan, 40.0, d.asOf, d.missed)
        val options = GapOptions(DisruptionOptions(d.asOf, lived.runs), AthleteProfile(), GapCurrentVdot(50.0, VdotSource.RACE))
        val gap = detectGap(lived.progress, lived.dailyLoads, d.asOf)
        val eased = assertNotNull(adaptForGap(d.plan, lived.progress, gap, options).result.plan, d.label)
        val settled = d.kind == Break.SETTLED
        val input = TodayAdaptationInput(
            plan = if (settled) eased else d.plan,
            progress = lived.progress,
            gap = options,
            dailyLoads = lived.dailyLoads,
            readiness = low(d.low),
            settledGaps = if (settled) listOf(gap) else emptyList()
        )
        val out = adaptPlanForToday(input)
        val adapted = assertNotNull(out.plan, d.label)
        if (d.low.size == 1) {
            val injured = assertNotNull(adaptPlanForToday(input.copy(note = INJURED)).plan, d.label)
            checkInjury(adapted, injured, d.asOf, lived, d.label)
        }
        assertTrue(neverAddsLoad(d.plan, adapted, lived.progress, d.asOf), d.label)
        val held = assertNotNull(heldAfterGap(out.gap), d.label)
        val afterBreak = byDate(eased)
        val days = byDate(adapted).filterKeys { it >= maxOf(d.asOf, held.from) && it <= held.to }
        return days.size to days.filter { (date, ss) -> hard(ss) && !hard(afterBreak[date]) }.keys.map { "$it ${d.label}" }
    }

    private fun checkBreaks(kind: Break) {
        val days = breakDays(kind).map(::landed).toList()
        assertEquals(emptyList(), days.flatMap { it.second })
        assertTrue(days.sumOf { it.first } > 500, "${days.sumOf { it.first }} held days")
    }

    @Test
    fun norOnTheEasyDaysOfAReturnFromABreak() = checkBreaks(Break.NEW)

    @Test
    fun norOnThemWithASavedHoldToo() = checkBreaks(Break.WITH_A_SAVED_HOLD)

    @Test
    fun norWhenTheSavedPlanAlreadyHoldsTheReturn() = checkBreaks(Break.SETTLED)

    @Test
    fun eachKindOfBreakHoldsItsEasyDays() {
        fun held(days: Int, band: GapBand) =
            heldAfterGap(TrainingGap(days, band, "2026-03-01", "2026-03-10", ongoing = true, missedKeys = emptyList()))
        assertNull(held(0, GapBand.NONE))
        assertNull(held(2, GapBand.CARRY_ON))
        assertEquals(HeldDays("2026-03-11", "2026-03-12", stop = false), held(4, GapBand.RESUME))
        val end = DateKeys.addDays("2026-03-10", gapReturnDays(9))
        assertEquals(HeldDays("2026-03-11", end, stop = false), held(9, GapBand.RETURN_SHORT))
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
        assertEquals(listOf("2026-03-12"), hardDays(HeldDays("2026-03-11", "2026-03-11", stop = false)))
        assertEquals(emptyList(), hardDays(HeldDays("2026-03-11", "2026-03-12", stop = false)))
    }

    /** Each day of a fever or a head cold in the second week, after 1 to 16 missed days: from 7 on the plan is rebuilt. */
    private fun missedWhileIll(): List<Case> = listOf(Ill.FEVER to 3, Ill.COLD to 0).flatMap { (ill, last) ->
        (7 until 14).flatMap { a ->
            val answeredOn = DateKeys.addDays(D_START, a)
            (0..last).flatMap { k ->
                listOf(1, 2, 4, 8, 16).map { Case(ill, answeredOn, answeredOn, DateKeys.addDays(answeredOn, k), it, emptySet()) }
            }
        }
    }

    /** Easy runs shorter than an illness day allows: a hard session moved there and then eased would be longer than saved. */
    @Test
    fun noHeldDayIsLongerThanInTheSavedPlan() {
        var heldDays = 0
        var moved = 0
        for (week in WEEKS + listOf("QEEEREL", "EQEEREL", "EEQEEEL")) {
            val plan = disruptionHandPlan(listOf(week, week, week, "REEEERX"), easyMin = 30.0)
            val before = byDate(plan)
            for (c in missedWhileIll()) {
                val out = assertNotNull(today(plan, disruptionLived(plan, 40.0, c.asOf, c.missed), c).plan)
                val ahead = byDate(out).filterKeys { it >= c.asOf }
                moved += ahead.count { hard(it.value) && !hard(before[it.key]) }
                for ((date, sessions) in ahead.filterKeys { it <= easyUntil(c) }) {
                    heldDays++
                    assertTrue(runSeconds(sessions) <= runSeconds(before[date]) + 1e-6, "$week $date $c")
                }
            }
        }
        assertTrue(heldDays > 500, "$heldDays held days")
        assertTrue(moved > 0, "missed sessions still move to free days")
    }

    /** The long run as the first easy day after a fever, the last one, and the day after the hold, on every weekday. */
    @Test
    fun aLongRunAfterAFeverIsAShortEasyRunOnTheEasyDays() {
        for (i in 0 until 7) {
            val week = "EEEEEEE".replaceRange(i, i + 1, "L")
            val plan = disruptionHandPlan(listOf(week, week, week, "REEEERX"))
            val long = DateKeys.addDays(D_START, 7 + i)
            for (offset in 2..4) {
                val answeredOn = DateKeys.addDays(long, -offset)
                for (k in 0..offset) {
                    val asOf = DateKeys.addDays(answeredOn, k)
                    checkLongRun(plan, long, held = offset < 4, Case(Ill.FEVER, answeredOn, answeredOn, asOf, 0, emptySet()))
                }
            }
        }
    }

    private fun checkLongRun(plan: TrainingPlan, long: String, held: Boolean, c: Case) {
        val max = ILLNESS_SYSTEMIC_EASY_MAX_MIN * 60
        val lived = disruptionLived(plan, 40.0, c.asOf, 0)
        val out = assertNotNull(today(plan, lived, c).plan)
        val before = byDate(plan)
        val days = byDate(out)
        val run = days.getValue(long).single()
        val seconds = run.targetDurationSec ?: 0.0
        if (held) {
            assertEquals(WorkoutType.EASY, run.type, "$c")
            assertTrue(seconds <= max && seconds > max - 60, "$c: $seconds s")
        } else if (c.asOf == long) {
            assertEquals(before[long], days[long], "$c")
        }
        // Nothing gets longer: the minutes taken off are not made up on another day.
        for ((date, sessions) in days) assertTrue(runSeconds(sessions) <= runSeconds(before[date]) + 1e-6, "$date $c")
        assertTrue(neverAddsLoad(plan, out, lived.progress, c.asOf), "$c")
    }

    private fun runSeconds(ss: List<WorkoutSuggestion>?) = ss.orEmpty().filter(::isAdaptableRun).sumOf { it.targetDurationSec ?: 0.0 }

    /** The days of [plan] on [from] to [to] that [rebuilt] made hard or longer. */
    private fun worse(plan: TrainingPlan, rebuilt: TrainingPlan, from: String, to: String): List<String> {
        val before = byDate(plan)
        return byDate(rebuilt).filter { (date, sessions) ->
            date in from..to && (hard(sessions) || runSeconds(sessions) > runSeconds(before[date]) + 1e-6)
        }.keys.toList()
    }

    @Test
    fun noRebuildAddsToAHeldDayOrPutsAHardSessionOnIt() {
        var withoutHold = 0
        for (week in listOf("QEEEREE", "EEREEEE")) {
            val plan = disruptionHandPlan(List(5) { week } + "REEEERX")
            for (day in listOf(8, 10, 16, 20)) {
                val asOf = DateKeys.addDays(D_START, day)
                val lived = disruptionLived(plan, 40.0, asOf, 0)
                for (last in listOf(3, 13)) {
                    val to = DateKeys.addDays(asOf, last)
                    fun rebuilt(held: List<HeldDays>) = replan(
                        plan,
                        lived.progress,
                        ReplanOptions(asOf = asOf, profile = AthleteProfile(), runs = lived.runs, currentVdot = VDOT, held = held)
                    ).also { assertTrue(it.validation.valid, "$week $asOf") }.plan
                    withoutHold += worse(plan, rebuilt(emptyList()), asOf, to).size
                    val held = listOf(HeldDays(DateKeys.addDays(asOf, -2), to, stop = false))
                    assertEquals(emptyList(), worse(plan, rebuilt(held), asOf, to), "$week as of $asOf, held to $to")
                }
            }
        }
        assertTrue(withoutHold > 0, "without a hold a rebuild does both")
    }

    /** Judged by type and steps, not by the rule under test. */
    private fun anyHard(s: WorkoutSuggestion): Boolean {
        val leaves = s.steps.orEmpty().flatMap { if (it is RepeatStep) it.steps else listOf(it as SimpleStep) }
        // Strides are at most 30 s.
        val steps = leaves.any {
            it.intensity in listOf(StepIntensity.M, StepIntensity.T, StepIntensity.I, StepIntensity.R) &&
                (it.distanceM != null || (it.durationSec ?: 0.0) > 30)
        }
        val types = listOf(WorkoutType.TEMPO, WorkoutType.THRESHOLD, WorkoutType.INTERVAL, WorkoutType.REPETITION)
        return s.type in types || (isAdaptableRun(s) && steps)
    }

    /** A long warm-up and cool-down hide intervals from isPlannedQuality; no held day keeps them (#1197). */
    @Test
    fun noHeldDayKeepsHardWorkInsideALongEasyRun() {
        val rnd = Random(1197)
        val wrong = mutableListOf<String>()
        var hidden = 0
        repeat(150) {
            val weeks = listOf(8, 10, 12, 16).random(rnd)
            val preferences = PlanPreferences(runDaysPerWeek = listOf(3, 3, 4, 5).random(rnd), longRunDay = listOf(6, 7).random(rnd))
            val distance = listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON).random(rnd)
            val scenario = ReplanScenario(
                goal = ScenarioGoal(RaceGoal(distance = distance, name = "race", preferences = preferences)),
                weeks = weeks,
                km = listOf(25.0, 40.0, 55.0, 75.0).random(rnd),
                vdot = listOf(38.0, 45.0, 52.0).random(rnd),
                asOfDay = 8 + rnd.nextInt(weeks * 7 - 12),
                past = ReplanPast.DONE,
                seeded = false,
                todayDone = false,
                extra = rnd.nextInt(7)
            )
            val lived = livedPlan(scenario)
            val held = HeldDays(lived.asOf, DateKeys.addDays(lived.asOf, 5), stop = false)
            val opts = scenarioOptions(scenario, lived)
            fun onHeld(p: TrainingPlan) = byDate(p).filterKeys { it >= held.from && it <= held.to }
            hidden += onHeld(lived.plan).count { (_, ss) -> ss.any { anyHard(it) && !isPlannedQuality(it) } }
            val rebuilt = replan(lived.plan, lived.progress, opts.copy(held = listOf(held))).plan
            wrong += onHeld(rebuilt).filterValues { it.any(::anyHard) }.keys.map { "$scenario: $it" }
            // The days a pain check-in saved in the plan, before and after a re-plan.
            val severity = listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE).random(rnd)
            val report = PainReport(PainArea.KNEE, severity, changesStride = false)
            val eased = painCheckIn(lived.plan, lived.progress, report, PlanEditOptions(lived.asOf, AthleteProfile(), lived.runs)).plan
            for (p in listOfNotNull(eased, eased?.let { replan(it, lived.progress, opts).plan })) {
                val sore = byDate(p).filter { (d, ss) -> d >= lived.asOf && holdOn(eased?.holds, d) != null && ss.any(::anyHard) }
                wrong += sore.keys.map { "$scenario $severity: $it" }
            }
        }
        assertEquals(emptyList(), wrong)
        assertTrue(hidden > 5, "$hidden")
    }

    /** The pain days of a saved plan are its own ceiling: nothing has to be passed for a rebuild to keep them. */
    @Test
    fun noRebuildAddsToAPainDaySavedInThePlan() {
        var checked = 0
        for (weeks in listOf(12, 18)) {
            for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
                val scenario = ReplanScenario(
                    goal = ScenarioGoal(RaceGoal(distance = RaceDistance.MARATHON, name = "marathon")),
                    weeks = weeks,
                    km = 40.0,
                    vdot = 45.0,
                    asOfDay = 57,
                    past = ReplanPast.DONE,
                    seeded = false,
                    todayDone = false,
                    pain = severity
                )
                val lived = livedPlan(scenario)
                val holds = lived.plan.holds.orEmpty()
                assertTrue(painHoldAhead(lived.plan, lived.asOf), "$severity")
                for (vdot in listOf(45.0, 46.0)) {
                    val opts = scenarioOptions(scenario, lived).copy(currentVdot = GivenVdot(vdot, VdotSource.RACE))
                    val rebuilt = replan(lived.plan, lived.progress, opts)
                    assertTrue(rebuilt.validation.valid, "$severity, $weeks weeks")
                    val worse = worse(lived.plan, rebuilt.plan, lived.asOf, holds.maxOf { it.to })
                    assertEquals(emptyList(), worse, "$severity, $weeks weeks, VDOT $vdot")
                    checked++
                }
                assertFalse(painHoldAhead(lived.plan, DateKeys.addDays(holds.maxOf { it.to }, 1)), "$severity")
            }
        }
        assertEquals(12, checked)
    }

    /** Only real days are a ceiling: neither the old race day nor the dates a later race adds. */
    @Test
    fun aMovedRaceLeavesNoHeldWeekEmptyThatTheHoldDoesNotEmpty() {
        for ((weeks, left, later) in listOf(Triple(16, 10, 28), Triple(16, 10, 56), Triple(8, 24, 10))) {
            val race = DateKeys.addDays(REPLAN_START, weeks * 7 - 1)
            val scenario = ReplanScenario(
                goal = ScenarioGoal(RaceGoal(distance = RaceDistance.TEN_K, name = "10k")),
                weeks = weeks,
                km = 40.0,
                vdot = 45.0,
                asOfDay = weeks * 7 - 1 - left,
                past = ReplanPast.DONE,
                seeded = false,
                todayDone = false
            )
            val lived = livedPlan(scenario)
            val last = DateKeys.addDays(lived.asOf, if (left < 14) 13 else 2)
            fun moved(from: LivedPlan, held: List<HeldDays>) = assertNotNull(
                editPlan(
                    from.plan,
                    from.progress,
                    PlanEditRequest.Goal(date = DateKeys.addDays(race, later)),
                    PlanEditOptions(from.asOf, AthleteProfile(), from.runs, currentVdot = from.vdot, held = held)
                ).plan,
                "$weeks weeks, $later days later"
            )
            val now = moved(lived, listOf(HeldDays(lived.asOf, last, stop = false)))
            assertTrue(plannedWeekLoads(now).all { it.km > 0 }, "$weeks weeks, $later days later")
            assertEquals(emptyList(), worse(lived.plan, now, lived.asOf, minOf(last, DateKeys.addDays(race, -1))))
            if (left >= 14) continue
            val after = moved(livedPlan(scenario.copy(pain = PainSeverity.SEVERE)), emptyList())
            assertTrue(plannedWeekLoads(after).drop(weeks).all { it.km > 0 }, "$weeks weeks, $later days later, severe pain")
        }
    }

    /** The finished long run is the longest of its week, but the new run on the old race day has to fit it too. */
    @Test
    fun aMovedRaceInAHeldWeekWithAFinishedLongRunCanBeSaved() {
        val half = RaceGoal(distance = RaceDistance.HALF, name = "Half marathon")
        val fiveK = RaceGoal(distance = RaceDistance.FIVE_K, name = "5k")
        for ((goal, size, later) in listOf(Triple(half, 8 to 60.0, 14), Triple(fiveK, 12 to 25.0, 7))) {
            val (weeks, km) = size
            val race = DateKeys.addDays(REPLAN_START, weeks * 7 - 1)
            val lived = livedPlan(
                ReplanScenario(
                    goal = ScenarioGoal(goal),
                    weeks = weeks,
                    km = km,
                    vdot = 45.0,
                    asOfDay = weeks * 7 - 5,
                    past = ReplanPast.DONE,
                    seeded = false,
                    todayDone = false,
                    pain = PainSeverity.MODERATE
                )
            )
            val request = PlanEditRequest.Goal(date = DateKeys.addDays(race, later))
            val options = PlanEditOptions(lived.asOf, AthleteProfile(), lived.runs, currentVdot = lived.vdot)
            val moved = assertNotNull(editPlan(lived.plan, lived.progress, request, options).plan, goal.name)
            assertNotNull(acceptedFindings(moved, lived.progress, lived.asOf, PlanGuardrailContext()), goal.name)
        }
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
        const val INJURED = "sharp knee pain, injured"
        const val INJURED_EVERY = 4

        /** Wednesday of the second week: the hard session of the day before is still free to be moved. */
        val PAIN_FROM = DateKeys.addDays(D_START, 9)
        val WEEKS = listOf("RQEEERL", "REQEEEL", "RQEEQEL", "REEQEEL", "EQEEERL")
        val VDOT = GivenVdot(50.0, VdotSource.RACE)
        val HOT = listOf(heatAdjustmentPct(28.0, 18.0), heatAdjustmentPct(40.0, 30.0))
    }
}
