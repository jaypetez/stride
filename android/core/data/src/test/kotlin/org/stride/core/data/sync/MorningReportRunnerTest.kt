package org.stride.core.data.sync

import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.stride.core.datastore.UserSettings
import org.stride.core.shared.morning.MorningReport
import org.stride.core.testing.FakeStrideClock

/** One morning report run (MVP-028) with a fake clock, scheduler and notifier: retries, once a day, off and denied. */
class MorningReportRunnerTest {
    private val windowStart = Instant.parse("2026-12-20T06:30:00Z")
    private val clock = FakeStrideClock(windowStart, ZoneId.of("Europe/London"))
    private var settings = UserSettings(morningReportEnabled = true)
    private var unread: IOException? = null
    private var sleepArrived = false
    private var syncs = 0
    private var reads = 0
    private var demoDatabase = false
    private var onSync: () -> Unit = {}

    private val scheduler = object : MorningReportScheduling {
        val next = mutableListOf<Pair<Instant, Instant>>()
        var cancelled = 0

        override fun schedule(minuteOfDay: Int) = Unit

        override fun ensureScheduled(minuteOfDay: Int) = Unit

        override fun scheduleNext(at: Instant, windowStart: Instant) {
            next += at to windowStart
        }

        override fun cancel() {
            cancelled++
        }
    }

    private val notifier = object : MorningReportNotifier {
        var allowed = true
        val posted = mutableListOf<MorningReport>()

        override fun canNotify() = allowed

        override fun notify(report: MorningReport) {
            posted += report
        }

        override fun cancel() = posted.clear()
    }

    private val runner = MorningReportRunner(
        settings = { unread?.let { throw it } ?: settings },
        markNotified = { settings = settings.copy(morningReportLastDate = it) },
        sync = {
            syncs++
            onSync()
        },
        source = {
            reads++
            MorningReport(clock.today().toString(), sleepArrived, "Readiness 82 · High", "7h 12m sleep. Today: rest day.")
        },
        notifier = notifier,
        scheduler = scheduler,
        clock = clock,
        isDemo = { demoDatabase }
    )

    private val tomorrow0630 = Instant.parse("2026-12-21T06:30:00Z")

    @Test
    fun noSleepRetriesEvery30MinutesThenGivesUpWithoutNotifying() = runTest {
        var at = windowStart
        repeat(7) {
            clock.instant = at
            val result = runner.run(windowStart)
            if (it < 6) {
                assertEquals(MorningRunResult.RETRY, result)
                at = scheduler.next.last().first
                assertEquals(windowStart, scheduler.next.last().second, "retries keep the window")
            } else {
                assertEquals(MorningRunResult.WINDOW_OVER, result)
            }
        }
        assertEquals(Instant.parse("2026-12-20T09:30:00Z"), clock.instant, "the last try is three hours after the first")
        assertEquals(tomorrow0630 to tomorrow0630, scheduler.next.last(), "then the next morning, a new window")
        assertTrue(notifier.posted.isEmpty())
        assertEquals(7, syncs)
        assertNull(settings.morningReportLastDate)
    }

    @Test
    fun sleepInNotifiesOnceAndSchedulesTheNextMorning() = runTest {
        clock.instant = Instant.parse("2026-12-20T07:00:00Z")
        sleepArrived = true
        assertEquals(MorningRunResult.NOTIFIED, runner.run(windowStart))
        assertEquals(1, notifier.posted.size)
        assertEquals("2026-12-20", settings.morningReportLastDate)
        assertEquals(tomorrow0630 to tomorrow0630, scheduler.next.last())

        // A second run the same day (the time moved later) posts nothing and does not sync.
        clock.instant = Instant.parse("2026-12-20T08:00:00Z")
        assertEquals(MorningRunResult.ALREADY_NOTIFIED, runner.run(Instant.parse("2026-12-20T08:00:00Z")))
        assertEquals(1, notifier.posted.size)
        assertEquals(1, syncs)
        assertEquals(tomorrow0630 to tomorrow0630, scheduler.next.last())

        // The next day notifies again.
        clock.instant = tomorrow0630
        assertEquals(MorningRunResult.NOTIFIED, runner.run(tomorrow0630))
        assertEquals("2026-12-21", settings.morningReportLastDate)
        assertEquals(2, notifier.posted.size)
    }

    @Test
    fun unreadableSettingsSkipTheRunAndKeepTheChain() = runTest {
        sleepArrived = true
        unread = IOException("preferences unreadable")
        val before = settings
        assertEquals(MorningRunResult.UNREAD, runner.run(windowStart))
        assertEquals(Instant.parse("2026-12-20T07:00:00Z") to windowStart, scheduler.next.last(), "another try in this window")

        clock.instant = Instant.parse("2026-12-20T09:30:00Z")
        assertEquals(MorningRunResult.UNREAD, runner.run(windowStart))
        assertEquals(tomorrow0630 to tomorrow0630, scheduler.next.last(), "then tomorrow at the time this window had")
        assertEquals(0, syncs + reads, "nothing synced or read")
        assertTrue(notifier.posted.isEmpty())
        assertEquals(before, settings, "nothing stored")

        unread = null
        clock.instant = tomorrow0630
        assertEquals(MorningRunResult.NOTIFIED, runner.run(tomorrow0630))
    }

    @Test
    fun deniedNotificationsPostNothing() = runTest {
        sleepArrived = true
        notifier.allowed = false
        assertEquals(MorningRunResult.NOT_ALLOWED, runner.run(windowStart))
        assertTrue(notifier.posted.isEmpty())
        assertNull(settings.morningReportLastDate)
        assertEquals(tomorrow0630 to tomorrow0630, scheduler.next.last())
    }

    @Test
    fun turnedOffRunsNothingAndSchedulesNothing() = runTest {
        settings = settings.copy(morningReportEnabled = false)
        sleepArrived = true
        assertEquals(MorningRunResult.OFF, runner.run(windowStart))
        assertEquals(0, syncs)
        assertTrue(scheduler.next.isEmpty())
        assertTrue(notifier.posted.isEmpty())
    }

    @Test
    fun turnedOffDuringTheSyncPostsNothing() = runTest {
        sleepArrived = true
        val switchedOff = MorningReportRunner(
            settings = { settings },
            markNotified = { settings = settings.copy(morningReportLastDate = it) },
            sync = { settings = settings.copy(morningReportEnabled = false) },
            source = { MorningReport("2026-12-20", true, "t", "b") },
            notifier = notifier,
            scheduler = scheduler,
            clock = clock,
            isDemo = { demoDatabase }
        )
        assertEquals(MorningRunResult.OFF, switchedOff.run(windowStart))
        assertTrue(notifier.posted.isEmpty())
        assertTrue(scheduler.next.isEmpty())
    }

    @Test
    fun demoModeIsNeverReadPostedOrMarkedAndKeepsTheChain() = runTest {
        sleepArrived = true
        settings = settings.copy(demoMode = true)
        assertEquals(MorningRunResult.DEMO, runner.run(windowStart))
        settings = settings.copy(demoMode = false)
        demoDatabase = true
        assertEquals(MorningRunResult.DEMO, runner.run(windowStart))
        assertEquals(0, syncs)

        // Entered while the sync ran.
        demoDatabase = false
        onSync = { settings = settings.copy(demoMode = true) }
        assertEquals(MorningRunResult.DEMO, runner.run(windowStart))
        assertEquals(1, syncs)

        assertEquals(0, reads, "the demo database is not read")
        assertTrue(notifier.posted.isEmpty())
        assertNull(settings.morningReportLastDate, "the real report of the day can still be posted")
        assertEquals(List(3) { tomorrow0630 to tomorrow0630 }, scheduler.next)
    }

    @Test
    fun theNextMorningFollowsTheChosenTime() = runTest {
        settings = settings.copy(morningReportMinute = 7 * 60 + 15)
        sleepArrived = true
        runner.run(windowStart)
        assertEquals(Instant.parse("2026-12-20T07:15:00Z"), scheduler.next.last().first, "07:15 today is still ahead")
    }
}
