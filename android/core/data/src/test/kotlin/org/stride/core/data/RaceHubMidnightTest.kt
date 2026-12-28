package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RaceHubRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.database.toEntity
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.RACE_WEEK_DAYS
import org.stride.core.science.plan.RaceWeekParams
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.raceWeekView
import org.stride.core.shared.fuel.RaceWeekScreens
import org.stride.core.shared.race.RaceHub
import org.stride.core.testing.FakeStrideClock

/** Midnight reaches the parts of the race page one at a time. Here one part is kept a day behind on purpose. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RaceHubMidnightTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Setup(val env: TestEnv, val hub: RaceHubRepository) {
        suspend fun ahead() = assertIs<RaceHub.Ahead>(hub.observe().first())
    }

    /** A marathon season. With a [viewClock] the plan's view of today goes by that clock; with a [pageClock] only the page does. */
    private suspend fun TestScope.season(viewClock: FakeStrideClock? = null, pageClock: FakeStrideClock? = null): Setup {
        val d = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, d, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, d).load(env.db)
        env.plans.create(PlanRequest(RaceDistance.MARATHON, LocalDate.parse(RACE), goalTimeSec = 12_600.0))
        val racePlans = RacePlanRepository(env.holder, d)
        val fuel = FuelRepository(env.holder, env.clock, d)
        val cockpits = RaceCockpitRepository(env.holder, env.prefs, env.clock, env.recomputer, env.plans, env.progress, d)
        val adaptation = viewClock?.let { PlanAdaptation(env.plans, env.progress, env.holder, it, env.recomputer, d) } ?: env.adaptation
        val fuelHub =
            FuelHubRepository(env.holder, env.prefs, env.clock, env.plans, env.progress, fuel, racePlans, cockpits, env.adaptation, d)
        val hub = RaceHubRepository(
            env.prefs,
            pageClock ?: env.clock,
            env.plans,
            env.progress,
            cockpits,
            racePlans,
            fuel,
            fuelHub,
            adaptation,
            env.recoveries(d = d),
            env.today(adaptation),
            d
        )
        return Setup(env, hub)
    }

    /** Two days of race week in a row, each with a saved session that could be mixed up with the other's. */
    private suspend fun Setup.twoRunDays(): Pair<String, String> {
        val first = LocalDate.parse(RACE).minusDays(RACE_WEEK_DAYS.toLong()).toString()
        val runs = planSessions(assertNotNull(env.plans.current()).plan).map { it.date }.filter { it in first..<RACE }
        val day = runs.first { LocalDate.parse(it).minusDays(1).toString() in runs }
        return LocalDate.parse(day).minusDays(1).toString() to day
    }

    /** The runs of the plan up to a break that still goes on [yesterday]: it eases the days ahead, and is never saved. */
    private suspend fun Setup.breakBefore(yesterday: String): TrainingPlan {
        val plan = assertNotNull(env.plans.current()).plan
        val runs = planRuns(plan, LocalDate.parse(yesterday).minusDays(BREAK_DAYS))
        env.db.activityDao().upsert(runs.map { it.toEntity(env.clock.zone()) })
        env.progress.refresh()
        return plan
    }

    /** What the page says of each running day between [day] and the race. */
    private fun RaceHub.Ahead.later(day: String): Map<String, List<String?>> =
        sessions.filterKeys { it > day && it < RACE }.mapValues { (_, s) -> s.map { it.totalsText } }

    /** The same for the [plan] as saved. */
    private suspend fun Setup.savedLater(plan: TrainingPlan, page: RaceHub.Ahead, day: String): Map<String, List<String?>> {
        val imperial = env.prefs.settings.first().unitSystem == UnitSystem.IMPERIAL
        return RaceWeekScreens.sessions(plan, null, raceWeekView(RaceWeekParams(RACE, day, plan)), day, imperial)
            .filterKeys { it in page.later(day) }.mapValues { (_, s) -> s.map { it.totalsText } }
    }

    private fun assertWaitsForToday(page: RaceHub.Ahead, day: String) {
        assertEquals(day, page.week.week.days.single { it.isToday }.date, "the page itself is of the new day")
        assertTrue(day !in page.sessions, "today's rules have not seen this session yet")
        assertNull(page.todayWas)
    }

    /** Yesterday's view says nothing of the new day's session, however settled it is. */
    @Test
    fun theSavedSessionOfANewDayWaitsForTodaysView() = runTest(UnconfinedTestDispatcher()) {
        val page = FakeStrideClock()
        val s = season(pageClock = page)
        val (yesterday, day) = s.twoRunDays()
        s.env.clock.instant = Instant.parse("${yesterday}T23:59:00Z")
        page.instant = s.env.clock.instant
        assertTrue(yesterday in s.ahead().sessions)
        page.instant = Instant.parse("${day}T00:00:05Z")
        val mixed = s.ahead()
        assertWaitsForToday(mixed, day)
        assertTrue(RACE in mixed.sessions, "the other days are there")
        s.env.clock.instant = page.instant
        assertTrue(day in s.ahead().sessions)
    }

    /** A view that stays behind does not keep the page from showing. */
    @Test
    fun aViewOfYesterdayDoesNotHoldThePageBack() = runTest(UnconfinedTestDispatcher()) {
        val view = FakeStrideClock()
        val s = season(viewClock = view)
        val (yesterday, day) = s.twoRunDays()
        view.instant = Instant.parse("${yesterday}T23:59:00Z")
        s.env.clock.instant = Instant.parse("${day}T00:00:05Z")
        val mixed = s.ahead()
        assertWaitsForToday(mixed, day)
        assertEquals(setOf(yesterday), mixed.sessions.keys.filter { it >= yesterday }.toSet(), "only the days behind us are known")
    }

    /** After a break the days ahead are eased only in today's view, so the saved plan's harder ones never show meanwhile. */
    @Test
    fun anEasedWeekNeverShowsAsSavedAtMidnight() = runTest(UnconfinedTestDispatcher()) {
        val view = FakeStrideClock()
        val s = season(viewClock = view)
        val (yesterday, day) = s.twoRunDays()
        s.env.clock.instant = Instant.parse("${yesterday}T23:59:00Z")
        view.instant = s.env.clock.instant
        val saved = s.breakBefore(yesterday)
        assertEased(s, saved, s.ahead(), day)

        s.env.clock.instant = Instant.parse("${day}T00:00:05Z")
        val mixed = s.ahead()
        assertWaitsForToday(mixed, day)
        assertEquals(emptyMap(), mixed.later(day), "the saved sessions are harder than the eased ones")
        assertTrue(yesterday in mixed.sessions)

        view.instant = s.env.clock.instant
        assertEased(s, saved, s.ahead(), day)
    }

    /** When only the page has reached the new day, the later days stay as eased as they were. */
    @Test
    fun theLaterDaysStayEasedWhileTodayWaits() = runTest(UnconfinedTestDispatcher()) {
        val page = FakeStrideClock()
        val s = season(pageClock = page)
        val (yesterday, day) = s.twoRunDays()
        s.env.clock.instant = Instant.parse("${yesterday}T23:59:00Z")
        page.instant = s.env.clock.instant
        val saved = s.breakBefore(yesterday)
        val before = s.ahead()
        page.instant = Instant.parse("${day}T00:00:05Z")
        val mixed = s.ahead()
        assertWaitsForToday(mixed, day)
        assertEased(s, saved, mixed, day)
        assertEquals(before.later(day), mixed.later(day))
    }

    private suspend fun assertEased(s: Setup, saved: TrainingPlan, page: RaceHub.Ahead, day: String) {
        val shown = page.later(day)
        val asSaved = s.savedLater(saved, page, day)
        assertEquals(asSaved.keys, shown.keys)
        val runs = asSaved.filterValues { texts -> texts.any { it != null } }
        assertTrue(runs.isNotEmpty(), "there is a run between today and the race")
        for ((date, text) in runs) assertNotEquals(text, shown[date], "$date is eased")
    }

    private companion object {
        const val RACE = "2027-01-31"
        const val BREAK_DAYS = 4L
    }
}
