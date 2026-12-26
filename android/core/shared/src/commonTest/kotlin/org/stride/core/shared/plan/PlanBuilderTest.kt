package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.validateDanielsPlan

class PlanBuilderTest {
    private fun day(key: String) = LocalDate.parse(key)

    @Test
    fun plansStartOnTheNextMondayAndRacesNeedAFullWeek() {
        assertEquals(day("2026-12-14"), PlanBuilder.planStartDate(day("2026-12-10")))
        assertEquals(day("2026-12-21"), PlanBuilder.planStartDate(day("2026-12-14")))
        assertEquals(day("2026-12-14"), PlanBuilder.planStartDate(day("2026-12-13")))
        assertEquals(day("2026-12-20"), PlanBuilder.earliestRaceDate(day("2026-12-10")))
        assertEquals(day("2027-03-04"), PlanBuilder.defaultRaceDate(day("2026-12-10")))
    }

    @Test
    fun planWeeksIsClampedTo4Through24() {
        val start = day("2026-12-14")
        assertEquals(4, PlanBuilder.planWeeks(start, day("2026-12-20")))
        assertEquals(12, PlanBuilder.planWeeks(start, day("2027-03-07")))
        assertEquals(24, PlanBuilder.planWeeks(start, day("2028-01-01")))
    }

    @Test
    fun goalTimesParseAndPrint() {
        assertEquals(6_300.0, PlanBuilder.parseGoalTime("1:45:00"))
        assertEquals(2_730.0, PlanBuilder.parseGoalTime(" 45:30 "))
        assertEquals(2_700.0, PlanBuilder.parseGoalTime("45"))
        for (bad in listOf("", "1:60", "abc", "0", "1:2:3:4", "-5")) assertNull(PlanBuilder.parseGoalTime(bad), bad)
        assertEquals("1:45:00", PlanBuilder.formatGoalTime(6_300.0))
        assertEquals("0:45:30", PlanBuilder.formatGoalTime(2_730.0))
    }

    @Test
    fun customDistancesParseInTheDisplayUnits() {
        assertEquals(15_000.0, PlanBuilder.parseCustomDistance("15", imperial = false))
        assertEquals(15_500.0, PlanBuilder.parseCustomDistance("15,5", imperial = false))
        assertEquals(16_093.44, PlanBuilder.parseCustomDistance("10", imperial = true))
        for (bad in listOf("", "abc", "0.5", "101", "NaN")) assertNull(PlanBuilder.parseCustomDistance(bad, false), bad)
        assertEquals("15.0", PlanBuilder.formatCustomDistance(15_000.0, imperial = false))
        assertEquals("9.3", PlanBuilder.formatCustomDistance(15_000.0, imperial = true))
    }

    @Test
    fun storedDistancesMatchTheStandardRaces() {
        assertEquals(RaceDistance.HALF, PlanBuilder.raceDistanceFor(21_097.5))
        assertEquals(RaceDistance.FIVE_K, PlanBuilder.raceDistanceFor(5_050.0))
        assertNull(PlanBuilder.raceDistanceFor(15_000.0))
        assertEquals(15_000.0, PlanBuilder.raceDistanceM(RaceDistance.CUSTOM, 15_000.0))
    }

    @Test
    fun unusableRequestsAreRefusedWithAReason() {
        val today = day(PlanFixtures.TODAY)
        assertNotNull(PlanBuilder.requestProblem(PlanFormRequest(kind = PlanKind.BUILD, weeks = 3), today))
        assertNotNull(PlanBuilder.requestProblem(PlanFormRequest(raceDate = "2026-12-19"), today))
        assertNotNull(PlanBuilder.requestProblem(PlanFormRequest(raceDate = null), today))
        assertNotNull(PlanBuilder.requestProblem(PlanFormRequest(raceDate = "2027-03-07", goalTimeSec = -1.0), today))
        assertNotNull(PlanBuilder.requestProblem(PlanFormRequest(distance = RaceDistance.CUSTOM, raceDate = "2027-03-07"), today))
        assertNull(PlanBuilder.requestProblem(PlanFormRequest(raceDate = "2026-12-20"), today))
        val refused = PlanBuilder.build(PlanFormRequest(raceDate = "2026-12-13"), PlanFixtures.context())
        assertIs<PlanBuildOutcome.Invalid>(refused)
    }

    /** The guardrail test (AGENTS.md rule 2): every plan the form makes passes the Daniels guardrails it was built with. */
    @Test
    fun everyKindOfPlanPassesTheGuardrails() {
        val context = PlanFixtures.context()
        for ((name, request) in PlanFixtures.requests) {
            val b = assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, context), name)
            assertTrue(b.validation.valid, name)
            assertTrue(validateDanielsPlan(b.plan, b.context).valid, name)
            assertEquals(PlanMethodology.DANIELS, b.plan.methodology, name)
            assertEquals(PlanFixtures.PLAN_ID, b.plan.id, name)
            assertNotNull(b.seed, "$name: the demo season seeds the plan")
            val sessions = b.plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }
            if (request.kind == PlanKind.BUILD) {
                assertEquals(PlanKind.BUILD, b.plan.kind, name)
                assertEquals(8, b.plan.weeks.size, name)
                assertTrue(sessions.none { it.type == WorkoutType.RACE }, name)
            } else {
                assertEquals(request.raceDate, b.plan.goal.date, name)
                assertEquals(1, sessions.count { it.type == WorkoutType.RACE }, name)
            }
        }
    }

    @Test
    fun aCustomRaceKeepsItsDistance() {
        val custom = PlanFixtures.requests.toMap().getValue("custom 15 km race")
        val b = assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(custom, PlanFixtures.context()))
        assertEquals(RaceDistance.CUSTOM, b.plan.goal.distance)
        assertEquals(15_000.0, b.plan.goal.customDistanceM)
    }

    @Test
    fun theSeedSummarisesRecentRunning() {
        val seed = assertNotNull(PlanBuilder.fitnessSeed(PlanFixtures.demoRows(), PlanFixtures.TODAY))
        val (hours, longest) = PlanBuilder.seedText(seed)
        assertTrue(hours.matches(Regex("\\d+\\.\\d")), hours)
        assertTrue(longest.matches(Regex("\\d+")), longest)
        assertNull(PlanBuilder.fitnessSeed(emptyList(), PlanFixtures.TODAY))
    }

    @Test
    fun identityAndCreatedAtFollowAndroid() {
        assertEquals("plan-1796904000", PlanBuilder.planId(1_796_904_000))
        assertEquals("2026-12-10T12:00:00Z", PlanBuilder.createdAt(1_796_904_000))
    }

    @Test
    fun aPlanIsMadeOnTheRunnersOwnDay() {
        // 02:00 on 2 November in UTC.
        val evening = 1_793_584_800L
        val losAngeles = TimeZone.of("America/Los_Angeles")
        assertEquals("2026-11-01T18:00:00-08:00", PlanBuilder.createdAt(evening, losAngeles))
        assertEquals("2026-11-02T15:00:00+13:00", PlanBuilder.createdAt(evening, TimeZone.of("Pacific/Auckland")))
        assertEquals("2026-11-02T02:00:00Z", PlanBuilder.createdAt(evening, TimeZone.of("Europe/London")))
    }

    @Test
    fun aPlanStoredInUtcIsDatedOnlyEarlier() {
        val request = PlanFixtures.requests.toMap().getValue("10K race with a goal time")
        val plan = assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context())).plan
        val evening = plan.copy(createdAt = "2026-11-02T02:00:00Z")
        assertEquals("2026-11-01T18:00:00-08:00", evening.datedIn(TimeZone.of("America/Los_Angeles")).createdAt)
        // 20:00 on 1 November in UTC is the 2nd in Auckland: dating it later could only take a result away.
        val morning = plan.copy(createdAt = "2026-11-01T20:00:00Z")
        assertEquals(morning, morning.datedIn(TimeZone.of("Pacific/Auckland")))
    }

    @Test
    fun theViewOfAPlanBeforeItStarts() {
        val request = PlanFixtures.requests.toMap().getValue("10K race with a goal time")
        val plan = assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context())).plan
        val view = PlanViews.build(plan, PlanFixtures.TODAY, imperial = false)
        assertNull(view.currentWeekIndex)
        assertNull(view.strip.todayIndex)
        assertEquals(plan.weeks.size, view.strip.columns.size)
        assertEquals(plan.weeks.size - 1, view.strip.raceIndex)
        assertEquals("45:00", view.goalTimeText)
        assertEquals("10k", view.distance)
        assertEquals(false, view.legacy)
        assertEquals("km", view.distanceUnit)
        assertEquals(1, view.caps?.weekNumber)
        assertNotNull(view.ladder)
        val runs = view.weeks.flatMap { w -> w.days.flatMap { it.sessions } }.filterNot { it.rest }
        assertTrue(runs.isNotEmpty())
        assertTrue(runs.all { it.status == "pending" && it.progressKey != null })
        // Quality sessions carry structured steps: a glyph, the steps in words and their paces.
        val quality = runs.filter { it.quality != null }
        assertTrue(quality.isNotEmpty())
        assertTrue(quality.all { it.stepsText != null && it.glyph != null && it.paces.isNotEmpty() })
        assertTrue(view.strip.columns.all { it.plannedFraction in 0.0..1.0 && it.completedFraction == 0.0 })
    }

    @Test
    fun theViewDuringThePlanMarksTodayAndProgress() {
        val request = PlanFixtures.requests.toMap().getValue("8-week fitness build")
        val plan = assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context())).plan
        val today = "2026-12-23"
        val firstRun = plan.weeks.first().days.first { d -> d.sessions.any { it.type != WorkoutType.REST } }
        val date = assertNotNull(firstRun.date)
        val progress = PlanProgress(
            planId = plan.id,
            updatedAt = "2026-12-23T00:00:00Z",
            entries = listOf(
                PlanProgressEntry(
                    key = "$date.0",
                    date = date,
                    index = 0,
                    status = PlanSessionStatus.COMPLETED,
                    actualDistanceM = 8_000.0,
                    source = PlanProgressSource.MATCHER
                )
            )
        )
        val view = PlanViews.build(plan, today, imperial = true, progress = progress)
        assertEquals(1, view.currentWeekIndex)
        assertEquals(1, view.strip.todayIndex)
        assertTrue(view.weeks[1].isCurrent)
        assertTrue(view.weeks[1].days.any { it.isToday })
        assertTrue(view.isBuild)
        assertEquals("mi", view.distanceUnit)
        assertTrue(view.strip.columns[0].completedFraction > 0)
        assertEquals("completed", view.weeks[0].days.first { it.date == date }.sessions[0].status)
        // Progress of another plan is ignored.
        val other = PlanViews.build(plan, today, imperial = true, progress = progress.copy(planId = "other"))
        assertEquals(0.0, other.strip.columns[0].completedFraction)
    }

    @Test
    fun numbersPrintAsAndroidPrintsThem() {
        assertEquals("10.23 km", PlanViews.distanceWithUnit(10_234.0, imperial = false, decimals = 2))
        assertEquals("6.4 mi", PlanViews.distanceWithUnit(10_234.0, imperial = true, decimals = 1))
        assertEquals("1:02:03", PlanViews.duration(3_723.0))
        assertEquals("54:12", PlanViews.duration(3_252.0))
        assertEquals("5h 20m", PlanViews.durationShort(19_200.0))
        assertEquals("42m", PlanViews.durationShort(2_520.0))
    }
}
