package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.insights.DATE_POLL_MS
import org.stride.core.data.insights.dates
import org.stride.core.database.toEntity
import org.stride.core.model.DailyWellness
import org.stride.core.testing.FakeStrideClock

/** AUD-031: the date ticker and demo data that follows the calendar. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DailyRefreshTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun tickerEmitsTheNewDateJustAfterLocalMidnight() = runTest {
        val clock = FakeStrideClock(Instant.parse("2026-11-01T22:59:00Z"), ZoneId.of("Europe/Berlin")) // 23:59 local
        val seen = mutableListOf<LocalDate>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { clock.dates().collect { seen += it } }
        assertEquals(listOf(LocalDate.parse("2026-11-01")), seen)

        testScheduler.advanceTimeBy(30_000)
        assertEquals(1, seen.size, "nothing before midnight")
        clock.instant = Instant.parse("2026-11-01T23:00:01Z") // 00:00:01 local
        testScheduler.advanceTimeBy(31_000)
        assertEquals(listOf(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-02")), seen)
        job.cancel()
    }

    @Test
    fun tickerRechecksAtLeastEveryPollInterval() = runTest {
        val clock = FakeStrideClock(Instant.parse("2026-11-01T07:00:00Z"))
        val seen = mutableListOf<LocalDate>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { clock.dates().collect { seen += it } }
        // The clock jumps (manual change or time-zone travel) long before the computed midnight.
        clock.instant = Instant.parse("2026-11-03T07:00:00Z")
        testScheduler.advanceTimeBy(DATE_POLL_MS + 1)
        assertEquals(LocalDate.parse("2026-11-03"), seen.last())
        job.cancel()
    }

    /** The phone lands across the date line: the same moment, another day. */
    @Test
    fun tickerFollowsThePhonesTimeZone() = runTest {
        val clock = FakeStrideClock(Instant.parse("2027-01-23T19:00:00Z"), ZoneId.of("Pacific/Auckland"))
        val seen = mutableListOf<LocalDate>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { clock.dates().collect { seen += it } }
        clock.zoneId = ZoneId.of("America/Los_Angeles")
        testScheduler.advanceTimeBy(DATE_POLL_MS + 1)
        assertEquals(listOf(LocalDate.parse("2027-01-24"), LocalDate.parse("2027-01-23")), seen)
        job.cancel()
    }

    /** #1187: every reader hears of it at once, not at its next check. */
    @Test
    fun aNewTimeZoneMovesTheDateAtOnceForEveryReader() = runTest {
        val clock = FakeStrideClock(Instant.parse("2027-01-23T19:00:00Z"), ZoneId.of("Pacific/Auckland"))
        val seen = List(2) { mutableListOf<LocalDate>() }
        val jobs = seen.map { days -> launch(UnconfinedTestDispatcher(testScheduler)) { clock.dates().collect { days += it } } }
        clock.moveTo(ZoneId.of("America/Los_Angeles"))
        testScheduler.runCurrent()
        assertEquals(List(2) { listOf(LocalDate.parse("2027-01-24"), LocalDate.parse("2027-01-23")) }, seen)
        assertEquals(0, testScheduler.currentTime, "nothing was waited for")
        jobs.forEach { it.cancel() }
    }

    @Test
    fun restoringStaleDemoRegeneratesItAnchoredToToday() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val demo = DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        env.prefs.setDemoMode(true)
        env.holder.switchTo(true)
        demo.load(env.db)
        env.db.wellnessDao().upsert(listOf(DailyWellness(date = "1999-01-01").toEntity()))

        // Same day: kept as is.
        demo.restore()
        assertTrue(env.db.wellnessDao().all().any { it.date == "1999-01-01" })

        // Three days later the demo is regenerated for the new today.
        env.clock.instant = Instant.parse("2026-11-04T07:00:00Z")
        demo.restore()
        assertTrue(env.db.wellnessDao().all().none { it.date == "1999-01-01" }, "old data is replaced")
        assertEquals("2026-11-04", env.db.metricsDao().allDailyLoads().last().date)
        val newestRun = env.db.activityDao().allChronological().maxOf { it.localDate }
        assertTrue(newestRun >= "2026-10-29", "activities follow the new anchor: newest $newestRun")
    }
}
