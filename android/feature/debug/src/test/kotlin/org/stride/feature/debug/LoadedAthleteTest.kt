package org.stride.feature.debug

import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import org.junit.Test
import org.stride.core.model.Activity
import org.stride.core.model.SportType
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.plan.MatchPlanOptions
import org.stride.core.science.plan.matchPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.route.Polyline
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.toScience

/** The loaded athlete is deterministic, plausible and complete, on every day of the week. */
class LoadedAthleteTest {
    private val today = LocalDate.parse("2026-11-01")
    private val loaded by lazy { LoadedAthlete.season(today, DemoScenario.LOADED) }

    private fun LoadedSeason.list(): List<Activity> = data.activities.map { it.activity }

    private fun Activity.day() = LocalDate.parse(localDate(TimeZone.UTC))

    private fun statuses(season: LoadedSeason, asOf: LocalDate): Map<PlanSessionStatus, Int> {
        val plan = assertNotNull(season.plan).plan
        val profile = resolveAthleteProfile(season.profile, season.list(), asOf, TimeZone.UTC)
        val runs = season.data.activities.map { it.activity.toScience(it.streams, TimeZone.UTC) }
        return matchPlan(plan, runs, emptyList(), "${asOf}T12:00:00Z", MatchPlanOptions(profile = profile)).entries
            .groupingBy { it.status }.eachCount()
    }

    @Test
    fun theSameDayAndScenarioGiveTheSameData() {
        for (scenario in DemoScenario.entries) {
            val a = LoadedAthlete.season(today, scenario)
            val b = LoadedAthlete.season(today, scenario)
            assertEquals(a.data, b.data, scenario.id)
            assertEquals(a.routes, b.routes, scenario.id)
            assertEquals(a.plan, b.plan, scenario.id)
            assertEquals(a.profile, b.profile, scenario.id)
        }
        assertNotEquals(loaded.data, LoadedAthlete.season(today.plusDays(1), DemoScenario.LOADED).data)
    }

    @Test
    fun anyDayGivesAValidAdaptedPlanInWeekTwelve() {
        for (offset in 0..13) {
            val day = LocalDate.parse("2027-02-22").plusDays(offset)
            val season = LoadedAthlete.season(day, DemoScenario.LOADED)
            val stored = assertNotNull(season.plan, "no plan on $day")
            assertTrue(validatePlan(stored.plan, stored.context).valid, "the plan of $day breaks the guardrails")
            assertEquals(LoadedAthlete.PLAN_WEEKS, stored.plan.weeks.size, "$day")
            val week = LocalDate.parse(stored.plan.startDate).daysUntil(day) / 7 + 1
            assertEquals(12, week, "$day")
            assertTrue(day.daysUntil(LocalDate.parse(stored.plan.goal.date!!)) in 42..48, "$day")
            assertNotNull(stored.adaptation?.lastChange, "no adaptation on $day")
            assertNotNull(stored.previous, "nothing to undo on $day")
        }
    }

    @Test
    fun raceScenariosHaveAValidPlanOnEveryWeekday() {
        for (scenario in listOf(DemoScenario.RACE_WEEK, DemoScenario.RACE_DAY, DemoScenario.PLAN_FINISHED)) {
            for (offset in 0..6) {
                val day = today.plusDays(offset)
                val stored = assertNotNull(LoadedAthlete.season(day, scenario).plan, "${scenario.id} on $day")
                assertTrue(validatePlan(stored.plan, stored.context).valid, "${scenario.id} on $day")
                val toRace = day.daysUntil(LocalDate.parse(stored.plan.goal.date!!))
                assertEquals(mapOf(DemoScenario.RACE_WEEK to 3, DemoScenario.RACE_DAY to 0).getOrDefault(scenario, -5), toRace)
            }
        }
    }

    @Test
    fun thePlanHasCompletedPartialMissedAndUpcomingSessions() {
        val counts = statuses(loaded, today)
        assertTrue((counts[PlanSessionStatus.COMPLETED] ?: 0) >= 30, "$counts")
        assertTrue((counts[PlanSessionStatus.PARTIAL] ?: 0) in 1..10, "$counts")
        assertTrue((counts[PlanSessionStatus.MISSED] ?: 0) in 3..9, "$counts")
        assertTrue(planSessions(loaded.plan!!.plan).count { it.date > today.toString() } >= 20)
    }

    @Test
    fun theHistoryIsLongVariedAndNeverInTheFuture() {
        val all = loaded.list()
        assertTrue(all.minOf { it.day() }.daysUntil(today) in 530..560, "about 18 months")
        assertTrue(all.size in 450..800, "${all.size} activities")
        assertEquals(all.size, all.map { it.id }.toSet().size, "ids are unique")
        assertEquals(all.sortedBy { it.startEpochSec }, all)
        assertTrue(all.all { it.day() < today })
        assertEquals(SportType.entries.toSet(), all.map { it.sport }.toSet(), "every sport is there")
        assertEquals(6, all.count { it.isRaceFlagged })
        // Overlapping activities would be nonsense.
        all.zipWithNext().forEach { (a, b) ->
            assertTrue(a.startEpochSec + a.durationSec <= b.startEpochSec, "${a.name} overlaps ${b.name}")
        }
    }

    @Test
    fun theNumbersArePlausible() {
        val runs = loaded.list().filter { it.sport.isRun }
        runs.forEach { run ->
            val pace = 1000 / run.avgSpeedMps!!
            assertTrue(pace in 230.0..480.0, "${run.name} at $pace s/km")
            assertTrue(run.distanceM in 3_000.0..43_000.0, "${run.name}: ${run.distanceM} m")
            assertTrue(run.avgHr!! in 110.0..182.0 && run.maxHr!! < RunSimulator.MAX_HR, "${run.name}: ${run.avgHr} / ${run.maxHr}")
            assertTrue(run.elevationGainM!! / run.distanceM * 1000 <= 40, "${run.name} climbs too much")
        }
        val weekly = runs.groupBy { it.day().monday() }.mapValues { (_, week) -> week.sumOf { it.distanceM } / 1000 }
        assertTrue(weekly.values.all { it <= 95 }, "biggest week ${weekly.values.max()} km")
        assertTrue(weekly.values.average() in 28.0..65.0, "average week ${weekly.values.average()} km")
        val fiveKs = loaded.list().filter { it.name == "Brindlecote 5K" }
        assertTrue(fiveKs[1].durationSec < fiveKs[0].durationSec - 30, "the second 5K is a record")
    }

    @Test
    fun recentRunsHaveSamplesAndTimedRoutes() {
        val cutoff = today.plusDays(-LoadedAthlete.DETAILED_DAYS)
        val recent = loaded.data.activities.filter { it.activity.sport.isRun && it.activity.day() >= cutoff }
        assertTrue(recent.size > 90, "${recent.size}")
        recent.forEach { run ->
            val streams = assertNotNull(run.streams, run.activity.name)
            assertTrue(run.laps.isNotEmpty())
            assertTrue(abs(run.laps.sumOf { it.distanceM } - run.activity.distanceM) < 40, run.activity.name)
            val inside = run.activity.sport == SportType.TREADMILL_RUN
            assertEquals(inside, streams.altitudeM == null)
            val route = loaded.routes[run.activity.id]
            assertEquals(inside, route == null, run.activity.name)
            route?.let { r ->
                assertEquals(r.size, Polyline.decode(r.polyline).size)
                val times = r.timeSec!!
                assertTrue((1 until times.size).all { times[it] >= times[it - 1] }, "times go forward")
                assertTrue(abs(times.last() - run.activity.durationSec) < 15, "${times.last()} of ${run.activity.durationSec}")
            }
        }
        assertTrue(loaded.data.activities.any { it.activity.sport.isRun && it.streams == null }, "old runs are summaries")
    }

    @Test
    fun wellnessIsCompleteBoundedAndDipsWhenIll() {
        val days = loaded.data.wellness
        assertEquals(today.toString(), days.last().date)
        assertTrue(days.zipWithNext().all { (a, b) -> LocalDate.parse(a.date).plusDays(1).toString() == b.date })
        days.forEach { d ->
            assertTrue(d.restingHr!! in 44..68, "${d.date} resting HR ${d.restingHr}")
            assertTrue((d.hrvLastNightMs ?: 50.0) in 18.0..75.0, "${d.date} HRV ${d.hrvLastNightMs}")
            assertTrue((d.sleepSec ?: 25_000) in 3 * 3600..10 * 3600)
            assertTrue(d.bodyBatteryLow!! < d.bodyBatteryHigh!!)
            assertTrue(d.weightKg!! in 69.0..75.0)
        }
        val planStart = LocalDate.parse(loaded.plan!!.plan.startDate)
        val sick = days.filter { planStart.daysUntil(LocalDate.parse(it.date)) in 37..41 }.map { it.restingHr!! }.average()
        val before = days.filter { planStart.daysUntil(LocalDate.parse(it.date)) in 20..34 }.map { it.restingHr!! }.average()
        assertTrue(sick > before + 5, "$sick against $before")
    }

    @Test
    fun scenariosDiffer() {
        val justRan = LoadedAthlete.season(today, DemoScenario.JUST_RAN).list()
        assertEquals(today, justRan.last().day())
        assertTrue(justRan.last().sport.isRun)

        fun level(scenario: DemoScenario): ReadinessLevel {
            val mornings = LoadedAthlete.season(today, scenario).data.wellness.map { WellnessDay(it.date, it.restingHr!!.toDouble()) }
            return readiness(restingHrTrend(mornings, today.toString())).level
        }
        assertEquals(ReadinessLevel.LOW, level(DemoScenario.LOW_READINESS))
        assertNotEquals(ReadinessLevel.LOW, level(DemoScenario.LOADED))

        val finished = LoadedAthlete.season(today, DemoScenario.PLAN_FINISHED)
        val marathon = finished.list().single { it.name == LoadedAthlete.MARATHON }
        assertEquals(today.plusDays(-5), marathon.day())
        assertTrue(abs(marathon.durationSec - LoadedAthlete.GOAL_TIME_SEC) < 600, "${marathon.durationSec} s")

        val new = LoadedAthlete.season(today, DemoScenario.NEW_USER)
        assertNull(new.plan)
        assertEquals(6, new.list().count { it.sport.isRun })
        assertEquals(10, new.data.wellness.size)
    }
}
