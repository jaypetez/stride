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

    /** The easy runs took their share of the cut (#1223), so weeks 1 and 2 are told as a whole. */
    @Test
    fun aWeekWhereTheEasyRunsShareTheCutIsOneEntry() {
        val lines = PlanSafety.lines(soon.safety, soon.plan, imperial = false)
        assertEquals(listOf(1 to null, 2 to null, 3 to "2027-01-03"), lines.map { it.weekNumber to it.date })
        assertEquals(
            listOf(SafetyReason.BUILD_UP, SafetyReason.BUILD_UP, SafetyReason.LONG_JUMP),
            lines.map { it.reasons.single() }
        )
        assertTrue(lines.none { it.moved }, "$lines")
    }

    /** A change to another run of the week does not touch what the list says of the long run. */
    @Test
    fun anotherRunOfTheWeekChangedSinceKeepsTheEntry() {
        fun edited(day: Int) = soon.plan.copy(
            weeks = soon.plan.weeks.map { w ->
                if (w.weekNumber != 3) return@map w
                w.copy(
                    days = w.days.map { d ->
                        if (d.day == day) d.copy(sessions = d.sessions.map { it.copy(targetDistanceM = 2_000.0) }) else d
                    }
                )
            }
        )
        assertEquals(3, PlanSafety.lines(soon.safety, edited(day = 2), imperial = false).size)
        assertEquals(listOf(1, 2), PlanSafety.lines(soon.safety, edited(day = 7), imperial = false).map { it.weekNumber })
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

    private fun week(vararg runs: Pair<WorkoutType, Double>) = TrainingPlan(
        id = "p",
        createdAt = "2026-12-10T12:00:00Z",
        goal = RaceGoal(distance = RaceDistance.TEN_K),
        startDate = "2026-12-14",
        weeks = listOf(
            PlanWeek(
                weekNumber = 1,
                phase = PlanPhase.BASE,
                focus = "",
                days = runs.mapIndexed { i, (type, minutes) -> PlanDay(day = i + 1, sessions = listOf(makeSession(type, minutes, 3.5))) }
            )
        )
    )

    private fun plan(vararg types: WorkoutType) =
        week(*types.mapIndexed { i, t -> t to if (t == WorkoutType.REST) 0.0 else 40.0 + i }.toTypedArray())

    private fun repaired(plan: TrainingPlan, ctx: PlanGuardrailContext = PlanGuardrailContext()): List<SafetyLine> {
        val r = repairPlan(plan, ctx)
        return PlanSafety.lines(PlanSafety.changes(plan, r.plan, r.fixed), r.plan, imperial = false)
    }

    private val rest = WorkoutType.REST to 0.0
    private val untrained = PlanGuardrailContext(seedCtl = 0.0, seedAtl = 0.0)

    @Test
    fun aWeekWhereEveryRunWasCutIsOneEntry() {
        val hard = WorkoutType.THRESHOLD to 90.0
        val line = repaired(week(hard, rest, hard, rest, WorkoutType.LONG to 100.0, rest, rest), untrained).single()
        assertEquals(1 to null, line.weekNumber to line.date)
        assertEquals(listOf(SafetyReason.BUILD_UP), line.reasons)
        assertTrue(line.before!!.endsWith(" km") && line.before != line.after, "$line")
    }

    /** Only the long run was cut: the five easy runs stay, so it is not "all of" the week. */
    @Test
    fun aWeekWhereOnlyTheLongRunWasCutNamesThatRun() {
        val easy = WorkoutType.EASY to 45.0
        val line = repaired(week(easy, easy, rest, easy, easy, easy, WorkoutType.LONG to 130.0), untrained).single()
        assertEquals("2026-12-20", line.date)
        assertEquals(listOf(SafetyReason.BUILD_UP), line.reasons)
        assertEquals("Long run, 19.7 km" to "Long run, 12.1 km", line.before to line.after)
    }

    /** Most runs were cut, but not the easy one: "all of" the week would not be true, so each cut run is named. */
    @Test
    fun aWeekWhereMostRunsWereCutNamesEachOfThem() {
        val hard = WorkoutType.THRESHOLD to 90.0
        val easy = WorkoutType.EASY to 40.0
        val lines = repaired(week(hard, rest, hard, rest, WorkoutType.LONG to 100.0, easy, rest), untrained)
        assertEquals(listOf("2026-12-14", "2026-12-16", "2026-12-18"), lines.map { it.date })
        assertTrue(lines.all { it.reasons == listOf(SafetyReason.BUILD_UP) && !it.moved }, "$lines")
    }

    /** A race is never cut, so its week is never told as a whole. */
    @Test
    fun aWeekWithARaceIsNeverAllOfTheWeek() {
        val hard = WorkoutType.THRESHOLD to 90.0
        val lines = repaired(week(hard, rest, hard, rest, rest, rest, WorkoutType.RACE to 100.0), untrained)
        assertEquals(listOf("2026-12-14", "2026-12-16"), lines.map { it.date })
    }

    /** The long run was too big a part of its week, and the week still too much: one entry with both reasons. */
    @Test
    fun aRunCutByTwoRulesIsOneEntryWithBothReasons() {
        val easy = WorkoutType.EASY to 90.0
        val hard = WorkoutType.THRESHOLD to 120.0
        val lines = repaired(week(easy, rest, hard, rest, rest, rest, WorkoutType.LONG to 300.0), untrained)
        assertEquals(
            listOf(
                "2026-12-16" to listOf(SafetyReason.BUILD_UP),
                "2026-12-20" to listOf(SafetyReason.BUILD_UP, SafetyReason.WEEK_SHARE)
            ),
            lines.map { it.date to it.reasons }
        )
    }

    /** Every run was cut, one of them by a second rule too: that run needs its own entry, so the week is not told as well. */
    @Test
    fun aRunWithItsOwnEntryNeverCountsInAWholeWeekToo() {
        val hard = WorkoutType.THRESHOLD to 200.0
        val lines = repaired(week(hard, rest, rest, rest, rest, rest, WorkoutType.LONG to 300.0), untrained)
        assertEquals(listOf("2026-12-14", "2026-12-20"), lines.map { it.date })
        assertEquals(listOf(SafetyReason.BUILD_UP, SafetyReason.WEEK_SHARE), lines.last().reasons)
    }

    /** Should the engine cut every run of a week a little (#1223), the list says so without a change here. */
    @Test
    fun aWeekCutEvenlyIsOneEntry() {
        val before = plan(WorkoutType.EASY, WorkoutType.EASY, WorkoutType.REST, WorkoutType.LONG)
        val after = before.copy(
            weeks = before.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        d.copy(sessions = d.sessions.map { it.copy(targetDistanceM = it.targetDistanceM?.times(0.9)) })
                    }
                )
            }
        )
        val fix = GuardrailViolation("ramp", "Repaired: scaled week 1 down to keep the ramp within cap.", "error", 1)
        assertNull(PlanSafety.changes(before, after, listOf(fix)).single().date)
    }

    @Test
    fun aHardDayAfterAnotherAndAMissingRestDay() {
        val e = WorkoutType.EASY
        val t = WorkoutType.THRESHOLD
        val (off, easy) = repaired(plan(e, t, t, e, e, e, e))
        assertEquals("2026-12-14", off.date)
        assertNull(off.after, "a rest day")
        assertEquals(listOf(SafetyReason.REST_DAY), off.reasons)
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
