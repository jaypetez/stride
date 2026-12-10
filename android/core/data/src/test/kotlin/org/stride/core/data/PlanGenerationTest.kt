package org.stride.core.data

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test
import org.stride.core.data.plan.MAX_PLAN_WEEKS
import org.stride.core.data.plan.MIN_PLAN_WEEKS
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.earliestRaceDate
import org.stride.core.data.plan.generateLegacyPlan
import org.stride.core.data.plan.generatePlan
import org.stride.core.data.plan.planStartDate
import org.stride.core.data.plan.planWeeks
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.BUILD_MAX_WEEKS
import org.stride.core.science.plan.BUILD_MIN_WEEKS
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.validatePlan

class PlanGenerationTest {
    private val today = LocalDate.parse("2026-11-01") // a Sunday

    @Test
    fun startIsTheNextMonday() {
        assertEquals(LocalDate.parse("2026-11-02"), planStartDate(today))
        assertEquals(LocalDate.parse("2026-11-09"), planStartDate(LocalDate.parse("2026-11-02")))
        assertEquals(DayOfWeek.MONDAY, planStartDate(LocalDate.parse("2026-11-05")).dayOfWeek)
    }

    @Test
    fun weeksRunThroughTheRaceWeekAndAreClamped() {
        val start = LocalDate.parse("2026-11-02")
        assertEquals(12, planWeeks(start, start.plusWeeks(11).plusDays(6)))
        assertEquals(12, planWeeks(start, start.plusWeeks(11)))
        assertEquals(MIN_PLAN_WEEKS, planWeeks(start, start.plusDays(3)))
        assertEquals(MAX_PLAN_WEEKS, planWeeks(start, start.plusWeeks(60)))
    }

    @Test
    fun everyCreatedPlanPassesTheGuardrails() {
        val contexts =
            listOf(
                PlanGuardrailContext(),
                PlanGuardrailContext(seedCtl = 45.0, seedAtl = 50.0),
                PlanGuardrailContext(seedCtl = 5.0, seedAtl = 5.0)
            )
        for (ctx in contexts) {
            for (distance in listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)) {
                for (weeksOut in listOf(2L, 8L, 16L, 30L)) {
                    val race = today.plusWeeks(weeksOut)
                    val request = PlanRequest(distance, race, goalTimeSec = null)
                    when (val result = generatePlan(request, AthleteProfile(), today, ctx, "p", "2026-11-01T07:00:00Z")) {
                        is PlanResult.Created -> {
                            assertTrue(validatePlan(result.plan, result.context).valid, "$distance $weeksOut $ctx")
                            assertEquals(PlanMethodology.DANIELS, result.plan.methodology)
                            assertEquals(ctx.seedCtl, result.context.seedCtl)
                            // Sunday races: the plan starts on a Monday (the next one, or later when the race
                            // is more than MAX_PLAN_WEEKS away) and ends on race day.
                            val start = LocalDate.parse(result.plan.startDate)
                            assertEquals(DayOfWeek.MONDAY, start.dayOfWeek)
                            assertTrue(start >= LocalDate.parse("2026-11-02"))
                            assertEquals(race.toString(), result.plan.endDate)
                            assertTrue(result.plan.weeks.size in 1..MAX_PLAN_WEEKS)
                        }

                        is PlanResult.Rejected -> assertTrue(result.violations.isNotEmpty())

                        is PlanResult.Invalid -> error("unexpected: ${result.message}")
                    }
                }
            }
        }
    }

    @Test
    fun aMidweekRaceEndsTheLastWeekOnRaceDayWithARaceSession() {
        val race = LocalDate.parse("2027-01-13") // a Wednesday
        val plan = assertIs<PlanResult.Created>(
            generatePlan(PlanRequest(RaceDistance.TEN_K, race), AthleteProfile(), today, PlanGuardrailContext(), "p", "t")
        ).plan
        assertEquals(race.toString(), plan.endDate)
        val raceDay = plan.weeks.last().days.first { it.day == 7 }
        assertEquals(race.toString(), raceDay.date)
        assertEquals(WorkoutType.RACE, raceDay.sessions.first().type)
        assertTrue(plan.startDate >= "2026-11-02")
    }

    @Test
    fun aRaceInsideTheFirstWeekIsInvalid() {
        assertEquals(LocalDate.parse("2026-11-08"), earliestRaceDate(today))
        val result = generatePlan(
            PlanRequest(RaceDistance.FIVE_K, LocalDate.parse("2026-11-05")),
            AthleteProfile(),
            today,
            PlanGuardrailContext(),
            "p",
            "t"
        )
        assertIs<PlanResult.Invalid>(result)
    }

    @Test
    fun aRaceBeforeThePlanStartIsInvalid() {
        val result = generatePlan(PlanRequest(RaceDistance.TEN_K, today), AthleteProfile(), today, PlanGuardrailContext(), "p", "t")
        assertIs<PlanResult.Invalid>(result)
    }

    @Test
    fun goalTimeIsCarriedOnThePlan() {
        val result = generatePlan(
            PlanRequest(RaceDistance.HALF, today.plusWeeks(12), goalTimeSec = 5400.0),
            AthleteProfile(),
            today,
            PlanGuardrailContext(),
            "p",
            "t"
        )
        val plan = assertIs<PlanResult.Created>(result).plan
        assertEquals(5400.0, plan.goal.goalTimeSec)
        assertEquals(RaceDistance.HALF, plan.goal.distance)
        assertEquals(12, plan.weeks.size)
    }

    /** MVP-026: a build plan needs no race date and has no peak, taper or race session. */
    @Test
    fun buildPlansNeedNoRaceDateAndHaveNoRace() {
        val contexts = listOf(PlanGuardrailContext(), PlanGuardrailContext(seedCtl = 45.0, seedAtl = 50.0))
        val seeds = listOf(null, FitnessSeed(75.0, 30.0, null, 9), FitnessSeed(240.0, 70.0, 48.0, 14))
        for (ctx in contexts) {
            for (seed in seeds) {
                for (weeks in BUILD_MIN_WEEKS..BUILD_MAX_WEEKS) {
                    val result = generatePlan(PlanRequest.build(weeks), AthleteProfile(), today, ctx, "p", "t", seed)
                    val created = assertIs<PlanResult.Created>(result, "$ctx $seed ${weeks}w")
                    val plan = created.plan
                    assertEquals(PlanKind.BUILD, plan.kind)
                    assertEquals(weeks, plan.weeks.size)
                    assertEquals(planStartDate(today).toString(), plan.startDate)
                    assertTrue(plan.weeks.none { it.phase == PlanPhase.PEAK || it.phase == PlanPhase.TAPER })
                    assertTrue(plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }.none { it.type == WorkoutType.RACE })
                    assertTrue(validatePlan(plan, created.context).valid)
                    assertEquals(PlanMethodology.DANIELS, plan.methodology)
                }
            }
        }
    }

    @Test
    fun buildPlanWeeksOutsideFourToSixteenAreInvalid() {
        for (weeks in listOf(0, 3, 17, 24)) {
            val result = generatePlan(PlanRequest.build(weeks), AthleteProfile(), today, PlanGuardrailContext(), "p", "t")
            assertIs<PlanResult.Invalid>(result)
        }
    }

    /** PLAN-049: Android plans come from the Daniels builder, with its phases, library sessions and anchors. */
    @Test
    fun racePlansAreDanielsPlansWithPhasesStepsAndAnchors() {
        val race = today.plusWeeks(12)
        val profile = AthleteProfile(vdot = 50.0)
        val created = assertIs<PlanResult.Created>(
            generatePlan(PlanRequest(RaceDistance.TEN_K, race, goalTimeSec = 2_520.0), profile, today, PlanGuardrailContext(), "p", "t")
        )
        val plan = created.plan
        assertEquals(PlanMethodology.DANIELS, plan.methodology)
        assertTrue(plan.summary!!.startsWith("A 12-week Daniels 10k plan: phases"))
        assertTrue(plan.weeks.filter { it.phase != PlanPhase.TAPER }.all { it.danielsPhase != null })
        val sessions = plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }
        assertTrue(sessions.any { it.libraryId != null && it.steps != null }, "quality comes from the workout library")
        assertTrue(sessions.all { it.vdot == 50.0 && it.thresholdSpeedMps != null })
        // The goal time sets race-day pace: 10 km in 42:00.
        val raceSession = plan.weeks.last().days.last().sessions.single()
        assertEquals(WorkoutType.RACE, raceSession.type)
        assertEquals(2_520.0, raceSession.targetDurationSec)
        // The stored context carries the single-run spike baseline the plan was validated with.
        assertTrue(created.context.recentRuns!!.isNotEmpty())
        assertTrue(validatePlan(plan, created.context).valid)
    }

    /** PLAN-049: recent runs set week 1's volume and the spike baseline (PLAN-026 inputs). */
    @Test
    fun recentRunsSetTheStartingVolume() {
        val runs = (0 until 28).map { PlanHistoryRun(today.minusDays(it.toLong()).toString(), 10_000.0, "run") }
        val created = assertIs<PlanResult.Created>(
            generatePlan(
                PlanRequest(RaceDistance.HALF, today.plusWeeks(16)),
                AthleteProfile(vdot = 48.0),
                today,
                PlanGuardrailContext(),
                "p",
                "t",
                runs = runs
            )
        )
        // 70 km a week measured; the first week holds that level (within the builder's caps).
        val week1 = created.plan.weeks.first().targetDistanceKm!!
        assertTrue(week1 > 50.0, "week 1 is $week1 km")
        assertEquals(runs.filter { it.date >= today.minusDays(30).toString() }.size, created.context.recentRuns!!.size)
        assertTrue(validatePlan(created.plan, created.context).valid)
    }

    /** The legacy skeleton stays available as the builder's fallback. */
    @Test
    fun theLegacySkeletonIsStillAFallback() {
        val result =
            generateLegacyPlan(
                PlanRequest(RaceDistance.TEN_K, today.plusWeeks(10)),
                AthleteProfile(),
                today,
                PlanGuardrailContext(),
                "p",
                "t"
            )
        val created = assertIs<PlanResult.Created>(result)
        assertEquals(null, created.plan.methodology)
        assertTrue(validatePlan(created.plan, created.context).valid)
    }

    @Test
    fun aRacePlanWithoutADateIsInvalid() {
        val result = generatePlan(PlanRequest(RaceDistance.TEN_K, null), AthleteProfile(), today, PlanGuardrailContext(), "p", "t")
        assertIs<PlanResult.Invalid>(result)
    }
}
