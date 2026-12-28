package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.EXTRA_LONG_RUNS_PAUSED
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.LivedPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.ReplanPast
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.ScenarioGoal
import org.stride.core.science.plan.livedPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.export.DataExport
import org.stride.core.shared.export.ExportedPlan

/** The loop takes the longer marathon long runs (#1219) out of the saved plan when the runner should not or cannot do them. */
class LongerLongRunsAdaptTest {
    private fun lived(past: ReplanPast): LivedPlan {
        val goal = RaceGoal(
            distance = RaceDistance.MARATHON,
            name = "marathon",
            preferences = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, extraLongRuns = true)
        )
        return livedPlan(ReplanScenario(ScenarioGoal(goal), 18, 75.0, 50.0, 61, past, seeded = false, todayDone = false))
    }

    private fun decide(p: LivedPlan, note: String? = null, log: AdaptationLog? = null): AdaptDecision =
        PlanAdapt.decide(AdaptPlan(p.plan, PlanGuardrailContext(), log), inputs(p), note, p.asOf)

    private fun undo(p: LivedPlan, now: AdaptPlan): UndoDecision =
        PlanAdapt.undo(now, AdaptPlan(p.plan, PlanGuardrailContext()), inputs(p), p.asOf, emptyList(), pain = null)

    private fun inputs(p: LivedPlan): AdaptInputs {
        val ran = p.progress.entries.filter { it.status in RAN }.map { TrainingDay(it.date, 3600.0) }
        return AdaptInputs(
            profile = AthleteProfile(),
            runs = p.runs,
            progress = p.progress,
            training = ran,
            resolved = VdotResolution(null, null, null, null, null, null, false, emptyList(), emptyList(), emptyList()),
            wellness = emptyList(),
            flags = emptyList(),
            readiness = emptyMap(),
            rampLoads = emptyList()
        )
    }

    private fun marksAhead(plan: TrainingPlan) = plan.weeks.filter { it.weekNumber >= 9 && it.extraLongRun == true }.size

    @Test
    fun aRunnerWhoDidThemKeepsThem() {
        val p = lived(ReplanPast.DONE)
        assertTrue(marksAhead(p.plan) > 0)
        assertNull(decide(p).next)
    }

    @Test
    fun longRunsCutShortTakeThemOutOnce() {
        val p = lived(ReplanPast.PARTIAL)
        val d = decide(p)
        val saved = assertNotNull(d.next)
        assertEquals(0, marksAhead(saved.plan))
        val change = assertNotNull(d.applied)
        assertEquals(AdaptationKind.EASED, change.kind)
        // The limits still hold, so an undo changes nothing and says why.
        val undone = undo(p, saved)
        assertNull(undone.next)
        assertEquals(change.reasons.take(1), undone.reasons)
        // Nor does one from before keep them out of the plan.
        assertNotNull(decide(p, log = AdaptationLog(dismissed = listOf(change.key))).next)
    }

    @Test
    fun anIllnessTakesThemOut() {
        val d = decide(lived(ReplanPast.DONE), note = "fever")
        assertEquals(0, marksAhead(assertNotNull(d.next).plan))
    }

    /** "Re-plan now" says why the longer long runs went, and nothing about them while they stay or were never asked for. */
    @Test
    fun rePlanNowSaysWhyTheyWent() {
        fun reasons(p: LivedPlan, held: List<HeldDays> = emptyList()): List<String> {
            val r = PlanAdapt.replanNow(AdaptPlan(p.plan, PlanGuardrailContext()), inputs(p), null, p.asOf, held)
            return assertIs<ManualReplan.Replanned>(r).change.reasons
        }
        val p = lived(ReplanPast.DONE)
        assertEquals(emptyList(), reasons(p))
        val ill = listOf(HeldDays(DateKeys.addDays(p.asOf, -1), p.asOf, stop = true))
        assertEquals(listOf(EXTRA_LONG_RUNS_PAUSED), reasons(p, ill))
        val off = p.plan.goal.copy(preferences = p.plan.goal.preferences?.copy(extraLongRuns = null))
        assertEquals(emptyList(), reasons(p.copy(plan = p.plan.copy(goal = off)), ill))
    }

    /** What leaves the app says neither that the runner was ill nor until when, whatever is deleted (#1219). */
    @Test
    fun nothingThatLeavesTheAppTellsOfTheIllness() {
        val p = lived(ReplanPast.DONE)
        val d = decide(p, note = "fever")
        val ill = assertNotNull(d.next)
        val stored = ill.copy(plan = ill.plan.copy(longRunsNotUntil = DateKeys.addDays(p.asOf, 14)))
        assertNotNull(d.log.easedUntil)
        assertTrue(EXTRA_LONG_RUNS_PAUSED in stored.toString(), "the runner's own plan says why")
        val export = ExportedPlan(stored.plan, stored.context, adaptation = d.log).withoutHealthWords()
        val calendar = PlanCalendar.ics(stored.plan, "UTC", "2026-11-01T07:00:00Z", false).replace("\r\n ", "")
        val out = mapOf(
            "export" to DataExport.JSON.encodeToString(ExportedPlan.serializer(), export),
            "calendar" to calendar,
            "events" to PlanCalendar.events(stored.plan, false).toString(),
            "coach" to buildPlanFacts(stored.plan, p.asOf, UnitSystem.METRIC).toJson()
        )
        for ((where, text) in out) {
            for (word in listOf("illness", "longRunsNotUntil", "easedUntil")) assertFalse(word in text, "$where: $word")
        }
        assertTrue(LONG_RUNS_FOR_NOW in out.getValue("export"))
        assertTrue(LONG_RUNS_FOR_NOW in out.getValue("coach"))
    }

    @Test
    fun anUndoKeepsWhatIsTooSoonAfterAnIllnessOut() {
        val p = lived(ReplanPast.DONE)
        // The answer is deleted: only the log still knows its last day.
        val log =
            AdaptationLog(
                easedUntil = DateKeys.addDays(p.asOf, -2),
                lastChange = AppliedAdaptation("manual", AdaptationKind.MANUAL, p.asOf, 2, listOf("why"))
            )
        val back =
            undo(
                p,
                AdaptPlan(
                    p.plan.copy(
                        revision = 2,
                        weeks = p.plan.weeks.map {
                            it.copy(extraLongRun = null)
                        }
                    ),
                    PlanGuardrailContext(),
                    log
                )
            )
        val next = assertNotNull(back.next)
        assertEquals(1, back.reasons.size)
        assertTrue(marksAhead(next.plan) < marksAhead(p.plan))
        assertNotNull(next.plan.longRunsNotUntil)
        assertEquals(log.easedUntil, next.log?.easedUntil)
        // Nothing knows it: the plan as it was.
        assertEquals(p.plan, undo(p, AdaptPlan(p.plan.copy(revision = 2), PlanGuardrailContext(), AdaptationLog())).next?.plan)
    }

    /** A deleted plan comes back whole, but with no longer long run too soon after an illness its log or an answer tells of. */
    @Test
    fun aPlanBroughtBackKeepsWhatIsTooSoonOut() {
        val p = lived(ReplanPast.DONE)
        val change = AppliedAdaptation("long-runs", AdaptationKind.EASED, p.asOf, 2, listOf("why"))
        fun back(log: AdaptationLog?, held: List<HeldDays> = emptyList()): AdaptPlan {
            val stored = AdaptPlan(p.plan, PlanGuardrailContext(), log)
            return PlanAdapt.broughtBack(stored, inputs(p), p.asOf, held).also { assertEquals(log, it.log) }
        }
        assertEquals(p.plan, back(null).plan)
        assertEquals(p.plan, back(AdaptationLog(lastChange = change)).plan)
        val sick = AdaptationLog(easedUntil = DateKeys.addDays(p.asOf, -2), lastChange = change)
        val held = listOf(HeldDays(DateKeys.addDays(p.asOf, -1), p.asOf, stop = true))
        for (plan in listOf(back(sick).plan, back(null, held).plan)) {
            assertTrue(marksAhead(plan) < marksAhead(p.plan))
            assertNotNull(plan.longRunsNotUntil)
        }
    }

    @Test
    fun aNewPlanKeepsTheWaitOfTheOneItReplaces() {
        val p = lived(ReplanPast.DONE)
        val (plan, off) = p.plan.withoutEarlyLongRuns(null, emptyList(), p.asOf, easedUntil = DateKeys.addDays(p.asOf, -2))
        assertTrue(marksAhead(plan) < marksAhead(p.plan))
        assertNull(off)
        val start = p.plan.startDate
        val held = listOf(HeldDays(start, start, stop = true))
        assertEquals(false, p.plan.withoutEarlyLongRuns(null, held, start).second?.on)
        assertEquals(p.plan to null, p.plan.withoutEarlyLongRuns(null, emptyList(), p.asOf))
    }

    /** The form's new plan reads the old plan's missed runs, its own wait and the last day an illness held (#1219). */
    @Test
    fun aNewPlanReadsWhatTheOldOneKnows() {
        val p = lived(ReplanPast.DONE)
        val today = kotlinx.datetime.LocalDate.parse(p.asOf)
        val request = PlanFormRequest(
            distance = RaceDistance.MARATHON,
            raceDate = DateKeys.addDays(p.asOf, 11 * 7 + 1),
            preferences = p.plan.goal.preferences
        )
        fun build(replaces: ReplacedPlan?) = PlanBuilder.buildDaniels(
            request,
            AthleteProfile(),
            today,
            PlanGuardrailContext(),
            "new",
            "${p.asOf}T08:00:00Z",
            runs = p.runs,
            currentVdot = p.vdot,
            replaces = replaces
        ) as PlanBuildOutcome.Built
        assertNull(build(null).plan.longRunsNotUntil)
        // The old plan's longer long run is tomorrow, before the new plan starts.
        assertEquals(DateKeys.addDays(p.asOf, 9), build(ReplacedPlan(p.plan, p.progress)).plan.longRunsNotUntil)
        val until = DateKeys.addDays(p.asOf, 30)
        for (old in listOf(
            ReplacedPlan(p.plan.copy(longRunsNotUntil = until), p.progress),
            ReplacedPlan(p.plan, p.progress, easedUntil = DateKeys.addDays(until, -14))
        )) {
            val plan = build(old).plan
            assertEquals(until, plan.longRunsNotUntil)
            val runs = plan.weeks.filter { it.extraLongRun == true }.flatMap { w -> w.days.mapNotNull { it.date } }
            assertTrue(runs.none { it <= until && DateKeys.isoWeekday(it) == 7 })
        }
        val gone = p.progress.entries.sortedBy { it.date }.takeLast(3).map { it.key }
        val missed = p.progress.copy(
            entries = p.progress.entries.map { if (it.key in gone) it.copy(status = PlanSessionStatus.MISSED, activityId = null) else it }
        )
        val days = p.progress.entries.filter { it.key in gone }.map { it.date }
        val plan = (
            PlanBuilder.buildDaniels(
                request,
                AthleteProfile(),
                today,
                PlanGuardrailContext(),
                "new",
                "${p.asOf}T08:00:00Z",
                runs = p.runs.filter { it.date !in days },
                currentVdot = p.vdot,
                replaces = ReplacedPlan(p.plan, missed)
            ) as PlanBuildOutcome.Built
            ).plan
        assertTrue(assertNotNull(plan.longRunsNotUntil) >= DateKeys.addDays(days.max(), 14))
    }

    /** The easier week after the old plan's last longer long run stays, also when only that is left of a deleted plan (#1219). */
    @Test
    fun aNewPlanHasNoLongerLongRunBesideOneOfTheOldPlan() {
        val p = lived(ReplanPast.DONE)
        val sunday = DateKeys.addDays(p.asOf, 1)
        fun build(replaces: ReplacedPlan?) = PlanBuilder.buildDaniels(
            PlanFormRequest(
                distance = RaceDistance.MARATHON,
                raceDate = DateKeys.addDays(sunday, 10 * 7),
                preferences = p.plan.goal.preferences
            ),
            AthleteProfile(),
            kotlinx.datetime.LocalDate.parse(p.asOf),
            PlanGuardrailContext(),
            "new",
            "${p.asOf}T08:00:00Z",
            runs = p.runs,
            currentVdot = p.vdot,
            replaces = replaces
        ) as PlanBuildOutcome.Built
        assertEquals(1, build(null).plan.weeks.first { it.extraLongRun == true }.weekNumber)
        val left = assertNotNull(p.plan.longerLongRunsOnly())
        assertEquals(p.plan.weeks.filter { it.extraLongRun == true }.map { it.weekNumber }, left.weeks.map { it.weekNumber })
        val wide = assertNotNull(p.plan.weeks.first { it.weekNumber == 9 }.targetDistanceKm)
        for (old in listOf(ReplacedPlan(p.plan, p.progress), ReplacedPlan(null, longRuns = left))) {
            val plan = build(old).plan
            assertTrue(plan.weeks.filter { it.extraLongRun == true }.all { it.weekNumber > 1 })
            assertTrue(assertNotNull(plan.weeks.first().targetDistanceKm) <= wide * 0.905)
            assertEquals(DateKeys.addDays(sunday, 8), plan.longRunsNotUntil)
        }
        assertNull(p.plan.copy(weeks = p.plan.weeks.map { it.copy(extraLongRun = null) }).longerLongRunsOnly())
    }

    /** What is kept of a deleted plan says nothing of the runner's health. */
    @Test
    fun whatIsLeftOfADeletedPlanNamesNoHealth() {
        val p = lived(ReplanPast.DONE)
        val hurt = p.plan.copy(
            longRunsNotUntil = p.asOf,
            replanReason = "knee pain",
            summary = "knee pain",
            weeks = p.plan.weeks.map { w ->
                w.copy(
                    focus = "knee pain",
                    days = w.days.map { d -> d.copy(sessions = d.sessions.map { it.copy(title = "knee pain", rationale = "knee pain") }) }
                )
            }
        )
        val text = kotlinx.serialization.json.Json.encodeToString(TrainingPlan.serializer(), assertNotNull(hurt.longerLongRunsOnly()))
        assertFalse("pain" in text, text)
        assertFalse("longRunsNotUntil" in text, text)
    }

    private companion object {
        val RAN = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL)
    }
}
