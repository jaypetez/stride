package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.repairPlan
import org.stride.core.science.util.DateKeys

/** #1088: what was changed to keep a new plan safe, from the engine's own repairs. */
class PlanSafetyTest {
    private fun run(daysAgo: Int, km: Double) = PlanActivityRow(
        id = "$daysAgo",
        localDate = DateKeys.addDays(PlanFixtures.TODAY, -daysAgo),
        sport = "RUN",
        distanceM = km * 1_000,
        durationSec = km * 360,
        movingTimeSec = km * 360
    )

    private fun built(request: PlanFormRequest, runs: List<PlanActivityRow>, ctl: Double? = null) = assertIs<PlanBuildOutcome.Built>(
        PlanBuilder.build(
            request,
            PlanFixtures.context().copy(
                profile = AthleteProfile(vdot = 45.0),
                guardrail = PlanGuardrailContext(seedCtl = ctl, seedAtl = ctl),
                activities = runs
            )
        )
    )

    /** A marathon soon on three days a week: one long run is too big a part of its week. */
    private val marathon = built(
        PlanFormRequest(
            distance = RaceDistance.MARATHON,
            raceDate = "2027-02-07",
            preferences = PlanPreferences(runDaysPerWeek = 3, longRunDay = 7)
        ),
        listOf(2, 4, 6, 9, 11, 13, 16, 18, 20, 23, 25, 27).mapIndexed { i, d -> run(d, if (i % 3 == 2) 14.0 else 8.0) }
    )

    /** Much running at a low fitness score: the first weeks and a later long run are too much. */
    private val soon = built(
        PlanFormRequest(
            distance = RaceDistance.FIVE_K,
            raceDate = "2027-01-10",
            preferences = PlanPreferences(runDaysPerWeek = 6, longRunDay = 7)
        ),
        (1..26).map { run(it, 12.0) },
        ctl = 10.0
    )

    @Test
    fun aPlanWithoutRepairsHasNoList() {
        PlanFixtures.requests.forEach { (name, request) ->
            val plan = assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context()))
            assertTrue(plan.repairs.isEmpty(), name)
            assertEquals(emptyList(), plan.safety, name)
        }
    }

    @Test
    fun aLongRunOverItsShareSaysWhatItWasAndWhereTheRestWent() {
        val line = PlanSafety.lines(marathon.safety, marathon.plan, imperial = false).single()
        assertEquals("2027-01-10", line.date)
        assertEquals(4, line.weekNumber)
        assertEquals("Long run, 9.4 km", line.before)
        assertEquals("Long run, 8.6 km", line.after)
        assertEquals(listOf(SafetyReason.WEEK_SHARE), line.reasons)
        assertTrue(line.moved, "the easy run took over the rest")
        val miles = PlanSafety.lines(marathon.safety, marathon.plan, imperial = true).single()
        assertEquals("Long run, 5.8 mi" to "Long run, 5.3 mi", miles.before to miles.after)
    }

    @Test
    fun wholeWeeksAndSingleRunsAreListedInOrder() {
        val lines = PlanSafety.lines(soon.safety, soon.plan, imperial = false)
        assertEquals(listOf(1 to null, 2 to null, 3 to "2027-01-03"), lines.map { it.weekNumber to it.date })
        assertEquals(
            listOf(SafetyReason.BUILD_UP, SafetyReason.BUILD_UP, SafetyReason.LONG_JUMP),
            lines.map { it.reasons.single() }
        )
        val week = lines.first()
        assertTrue(week.before!!.endsWith(" km") && week.before != week.after, "$week")
        assertTrue(lines.last().after!!.startsWith("Long run, "), "${lines.last()}")
    }

    /** What the runner, a check-in or a rebuild changed since is not what the list says any more. */
    @Test
    fun aRunChangedSinceDropsOutAndComesBackWithTheUndo() {
        val day = marathon.safety.single().date
        val edited = marathon.plan.copy(
            weeks = marathon.plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        if (planDayDate(marathon.plan, w, d) != day) return@map d
                        d.copy(sessions = d.sessions.map { it.copy(targetDistanceM = 5_000.0) })
                    }
                )
            }
        )
        assertEquals(emptyList(), PlanSafety.lines(marathon.safety, edited, imperial = false))
        assertEquals(1, PlanSafety.lines(marathon.safety, marathon.plan, imperial = false).size)
    }

    private fun plan(vararg types: WorkoutType) = TrainingPlan(
        id = "p",
        createdAt = "2026-12-10T12:00:00Z",
        goal = RaceGoal(distance = RaceDistance.TEN_K),
        startDate = "2026-12-14",
        weeks = listOf(
            PlanWeek(
                weekNumber = 1,
                phase = PlanPhase.BASE,
                focus = "",
                days = types.mapIndexed { i, t ->
                    val minutes = if (t == WorkoutType.REST) 0.0 else 40.0 + i
                    PlanDay(day = i + 1, sessions = listOf(makeSession(t, minutes, 3.5)))
                }
            )
        )
    )

    private fun repaired(plan: TrainingPlan): List<SafetyLine> {
        val r = repairPlan(plan)
        return PlanSafety.lines(PlanSafety.changes(plan, r.plan, r.fixed), r.plan, imperial = false)
    }

    @Test
    fun aHardDayAfterAnotherAndAMissingRestDay() {
        val e = WorkoutType.EASY
        val t = WorkoutType.THRESHOLD
        val (rest, easy) = repaired(plan(e, t, t, e, e, e, e))
        assertEquals("2026-12-14", rest.date)
        assertNull(rest.after, "a rest day")
        assertEquals(listOf(SafetyReason.REST_DAY), rest.reasons)
        assertEquals("2026-12-16", easy.date)
        assertTrue(easy.before!!.startsWith("Threshold run, ") && easy.after!!.startsWith("Easy run, "), "$easy")
        assertEquals(listOf(SafetyReason.SPACING), easy.reasons)
    }

    /** The old planner's long-run cap names no day: it is the week's longest run. */
    @Test
    fun theLongestRunIsFoundWithoutADay() {
        val r = WorkoutType.REST
        val e = WorkoutType.EASY
        val base = plan(r, e, r, e, r, r, WorkoutType.LONG)
        val long = base.copy(
            weeks = base.weeks.map { w ->
                w.copy(days = w.days.map { if (it.day == 7) it.copy(sessions = listOf(makeSession(WorkoutType.LONG, 150.0, 3.5))) else it })
            }
        )
        val line = repaired(long).single()
        assertEquals("2026-12-20", line.date)
        assertEquals(listOf(SafetyReason.WEEK_SHARE), line.reasons)
    }

    /** A repair that leaves a run as it was, or longer, is nothing to tell. */
    @Test
    fun aRunThatDidNotShrinkIsNotListed() {
        val p = plan(WorkoutType.EASY, WorkoutType.REST)
        val fix = GuardrailViolation("load.single_run_spike", "Repaired: capped the week 1 day 1 run at 8.0 km (limit 8.0 km).", "error", 1)
        assertEquals(emptyList(), PlanSafety.changes(p, p, listOf(fix)))
    }
}
