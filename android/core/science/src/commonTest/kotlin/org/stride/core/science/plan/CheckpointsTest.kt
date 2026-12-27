package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.PlanCheckpoint
import org.stride.core.science.model.PlanCheckpointSource
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.resolveCurrentVdot

/** PLAN-032 checkpoint rules beyond the golden cases (packages/core/test/checkpoints.test.ts). */
class CheckpointsTest {
    private val start = "2026-06-01"

    private fun day(n: Int) = DateKeys.addDays(start, n)

    private fun plan(vdot: Double?, checkpoints: List<PlanCheckpoint>? = null): TrainingPlan = TrainingPlan(
        id = "cp",
        createdAt = "2026-05-31T00:00:00Z",
        goal = RaceGoal(distance = RaceDistance.TEN_K, name = "10k", date = day(41)),
        startDate = start,
        checkpoints = checkpoints,
        weeks = (0 until 6).map { w ->
            PlanWeek(
                w + 1,
                PlanPhase.BUILD,
                "",
                days = listOf(2 to WorkoutType.THRESHOLD, 6 to WorkoutType.LONG).map { (d, type) ->
                    val s = WorkoutSuggestion(type, title = "", description = "", rationale = "", date = day(w * 7 + d - 1), vdot = vdot)
                    PlanDay(d, sessions = listOf(s))
                }
            )
        }
    )

    private fun resolved(asOf: String, vararg races: Pair<String, Double>) = resolveCurrentVdot(
        ResolveVdotInput(
            asOf = asOf,
            races = races.mapIndexed { i, (date, v) -> VdotRaceInput("r$i", date, 10_000.0, 2400.0, v, true) },
            profile = VdotProfileInput(50.0, "2026-05-31")
        )
    )

    @Test
    fun legacyPlanHasNoCheckpoint() {
        val e = evaluateCheckpoint(plan(null), null, resolved(day(14)), day(14))
        assertEquals(CheckpointAction.NONE, e.action)
        assertNull(e.from)
        assertNull(checkpointFor(e, day(14)))
    }

    @Test
    fun aFasterRaceRaisesByTheCapAndASlowerOneNeverLowers() {
        val up = evaluateCheckpoint(plan(50.0), null, resolved(day(14), day(13) to 55.0), day(14))
        assertEquals(CheckpointAction.RAISE, up.action)
        assertEquals(51.5, up.to)
        val down = evaluateCheckpoint(plan(50.0), null, resolved(day(14), day(13) to 45.0), day(14))
        assertEquals(CheckpointAction.NONE, down.action)
        assertNull(down.to)
        val flagged = evaluateCheckpoint(
            plan(50.0),
            null,
            resolved(day(14), day(13) to 45.0),
            day(14),
            listOf(CheckpointFlag(day(12), CheckpointFlagKind.ILLNESS))
        )
        assertEquals(CheckpointAction.DELOAD, flagged.action)
        assertNull(checkpointFor(flagged, day(14)))
    }

    @Test
    fun checkpointVdotKeepsThePlanVdotBetweenCheckpoints() {
        val res = resolved(day(14), day(13) to 50.9)
        val e = evaluateCheckpoint(plan(50.0), null, res, day(14))
        assertEquals(CheckpointVdot(50.0, VdotSource.RACE), checkpointVdot(e, res))
    }

    /** One threshold session a week: after 4 weeks at the level a raise without a race still needs 4 of them completed. */
    @Test
    fun aRaiseWithoutARaceNeedsFourCompletedQualitySessions() {
        val full = plan(50.0).let { it.copy(goal = it.goal.copy(date = day(55))) }
        fun after(easyWeeks: Int): CheckpointEvaluation {
            val weeks = full.weeks.mapIndexed { i, w ->
                val days = w.days.map { d -> d.copy(sessions = d.sessions.map { it.copy(type = WorkoutType.EASY) }) }
                if (i < easyWeeks) w.copy(days = days) else w
            }
            val p = full.copy(weeks = weeks)
            val entries = planSessions(p).filter { it.date < day(28) }.map {
                PlanProgressEntry(it.key, it.date, it.index, PlanSessionStatus.COMPLETED, source = PlanProgressSource.MATCHER)
            }
            return evaluateCheckpoint(p, PlanProgress(p.id, day(28), entries), resolved(day(28)), day(28))
        }
        for (easy in 1..3) {
            val e = after(easy)
            assertEquals(CheckpointAction.NONE, e.action, e.reason)
            assertTrue("${4 - easy} of ${4 - easy} quality" in e.reason && "so $easy more to go." in e.reason, e.reason)
        }
        assertEquals(CheckpointAction.NONE, after(4).action)
        assertEquals(CheckpointAction.RAISE, after(0).action)
    }

    @Test
    fun noRaiseWithoutARaceInTheLast14DaysBeforeTheRace() {
        fun at(left: Int, vararg races: Pair<String, Double>, kind: PlanKind? = null): CheckpointEvaluation {
            val p = plan(50.0).let { it.copy(kind = kind, goal = it.goal.copy(date = day(28 + left))) }
            val entries = planSessions(p).filter { it.date < day(28) }.map {
                PlanProgressEntry(it.key, it.date, it.index, PlanSessionStatus.COMPLETED, source = PlanProgressSource.MATCHER)
            }
            return evaluateCheckpoint(p, PlanProgress(p.id, day(28), entries), resolved(day(28), *races), day(28))
        }
        assertEquals(CheckpointAction.RAISE, at(15).action)
        assertEquals("4 of 4 quality sessions completed since $start", at(15).reason.substringBefore(" with"))
        assertEquals(CheckpointAction.NONE, at(14).action)
        assertTrue("Your race on ${day(42)} is 14 days away or less" in at(14).reason, at(14).reason)
        assertEquals(PlanCheckpointSource.RACE, at(14, day(27) to 52.0).source)
        assertEquals(CheckpointAction.RAISE, at(14, kind = PlanKind.BUILD).action)
    }

    @Test
    fun withCheckpointKeepsTheRecordOldestFirst() {
        val a = PlanCheckpoint(day(30), 51.5, 53.0, PlanCheckpointSource.RACE, reason = "b")
        val b = PlanCheckpoint(day(10), 50.0, 51.5, PlanCheckpointSource.RACE, reason = "a")
        assertEquals(listOf(day(10), day(30)), withCheckpoint(withCheckpoint(plan(50.0), a), b).checkpoints!!.map { it.date })
    }

    @Test
    fun applyCheckpointRepacesTheRestAndRecordsTheRaise() {
        val scenario = ReplanScenario(
            goal = ScenarioGoal(RaceGoal(distance = RaceDistance.TEN_K, name = "10k")),
            weeks = 10,
            km = 40.0,
            vdot = 45.0,
            asOfDay = 30,
            past = ReplanPast.DONE,
            seeded = false,
            todayDone = false
        )
        val lived = livedPlan(scenario)
        val e = CheckpointEvaluation(CheckpointAction.RAISE, 45.0, 46.0, PlanCheckpointSource.UNPROVEN, reason = "unproven")
        val applied = applyCheckpoint(lived.plan, lived.progress, e, scenarioOptions(scenario, lived))
        val recorded = assertNotNull(applied.result.plan.checkpoints).single()
        assertEquals(PlanCheckpoint(lived.asOf, 45.0, 46.0, PlanCheckpointSource.UNPROVEN, reason = "unproven"), recorded)
        // History keeps its paces byte for byte.
        val before = lived.plan.weeks.flatMap { w -> w.days.map { planDayDate(lived.plan, w, it) to it } }.toMap()
        for (w in applied.result.plan.weeks) {
            for (d in w.days) {
                val date = planDayDate(applied.result.plan, w, d)
                if (date < lived.asOf) assertEquals(before[date], d, date)
            }
        }
        assertTrue(applied.result.plan.weeks.flatMap { it.days }.flatMap { it.sessions }.any { it.vdot == 46.0 })
        assertFailsWith<IllegalArgumentException> {
            applyCheckpoint(lived.plan, lived.progress, e.copy(action = CheckpointAction.NONE), scenarioOptions(scenario, lived))
        }
    }

    /** A break of [off] days, every second one with a missed session; [day] days after the first day back. */
    private fun <T> after(off: Int, day: Int, read: (PlanProgress, List<TrainingDay>, String) -> T): T {
        val asOf = day(1 + off + day)
        val ran = (listOf(0) + (1 + off..1 + off + day)).map { TrainingDay(day(it), 1800.0) }
        val missed = (0 until off step 2).map {
            PlanProgressEntry(
                key = "${day(1 + it)}.0",
                date = day(1 + it),
                index = 0,
                status = PlanSessionStatus.MISSED,
                source = PlanProgressSource.MATCHER
            )
        }
        return read(PlanProgress("cp", asOf, missed), ran, asOf)
    }

    private fun waits(off: Int, day: Int, saved: List<TrainingGap> = emptyList()): Boolean =
        after(off, day) { progress, ran, asOf -> raiseWaitsForReturn(progress, ran, asOf, saved) }

    /** The same table as disruptions.test.ts. */
    @Test
    fun aRaiseWaitsToTheLastEasyOnlyDay() {
        for (off in listOf(3, 6, 7, 13, 14, 27, 28, 56, 70)) {
            assertTrue(waits(off, 0), "$off days, first day back")
            val easy = if (off < 7) 2 else gapReturnDays(off)
            assertTrue(waits(off, easy - 1), "$off days, last day")
            assertFalse(waits(off, easy), "$off days, the day after")
        }
        assertFalse(waits(2, 0))
        // The plan is still eased for a break that a late run has hidden since.
        val eased = TrainingGap(9, gapBand(9), day(-8), day(0), ongoing = false, missedKeys = emptyList())
        assertTrue(waits(0, 0, listOf(eased)))
        assertFalse(waits(0, 9, listOf(eased)))
    }

    /** The same table as disruptions.test.ts. */
    @Test
    fun theRePlanOfARaiseIsToldOfSevenDaysOffOrMore() {
        assertNull(after(6, 7, ::breakBeforeRaise))
        assertEquals(ReplanGap(7, 1.0, raise = true), after(7, 7, ::breakBeforeRaise))
        assertEquals(7, after(13, 35, ::breakBeforeRaise)?.days)
        assertNull(after(13, 36, ::breakBeforeRaise))
    }
}
