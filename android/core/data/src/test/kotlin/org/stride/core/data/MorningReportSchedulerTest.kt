package org.stride.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.sync.MorningReportScheduler
import org.stride.core.data.sync.MorningReportWorker
import org.stride.core.data.sync.SyncManager
import org.stride.core.testing.FakeStrideClock

/** The morning report's unique WorkManager chain (MVP-028): time, network, replace, keep, append and cancel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MorningReportSchedulerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = FakeStrideClock(Instant.parse("2026-12-20T05:00:00Z"), ZoneId.of("Europe/London"))
    private val scheduler = MorningReportScheduler(context, clock)
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        workManager = WorkManager.getInstance(context)
    }

    @Test
    fun schedulingAgainInANewZoneMovesTheRunToThatZonesMorning() {
        scheduler.schedule(390)
        // 05:00 in London is midnight in New York: the next 06:30 there is 6.5 hours away, not 1.5.
        val abroad = MorningReportScheduler(context, FakeStrideClock(clock.instant, ZoneId.of("America/New_York")))
        abroad.schedule(390)
        assertEquals(TimeUnit.MINUTES.toMillis(390), spec(pending().single()).initialDelay)
    }

    private fun infos(): List<WorkInfo> = workManager.getWorkInfosForUniqueWork(MorningReportScheduler.NAME).get()

    private fun pending(): List<WorkInfo> = infos().filter { !it.state.isFinished }

    private fun markRunning(info: WorkInfo) {
        WorkManagerImpl.getInstance(context).workDatabase.workSpecDao().setState(WorkInfo.State.RUNNING, info.id.toString())
    }

    private fun spec(info: WorkInfo) =
        assertNotNull(WorkManagerImpl.getInstance(context).workDatabase.workSpecDao().getWorkSpec(info.id.toString()))

    @Test
    fun turningItOnSchedulesTheNextOccurrenceWithTheNetwork() {
        scheduler.schedule(390)
        val info = pending().single()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        val spec = spec(info)
        assertEquals(MorningReportWorker::class.java.name, spec.workerClassName)
        // 05:00 → 06:30 the same morning.
        assertEquals(TimeUnit.MINUTES.toMillis(90), spec.initialDelay)
        assertEquals(
            Instant.parse("2026-12-20T06:30:00Z").toEpochMilli(),
            spec.input.getLong(MorningReportScheduler.KEY_WINDOW_START, 0)
        )
    }

    @Test
    fun changingTheTimeReplacesAndAppStartKeeps() {
        scheduler.schedule(390)
        val first = pending().single()
        scheduler.ensureScheduled(390)
        assertEquals(first.id, pending().single().id, "app start keeps the scheduled run")

        scheduler.schedule(7 * 60)
        val moved = pending().single()
        assertNotEquals(first.id, moved.id)
        assertEquals(TimeUnit.MINUTES.toMillis(120), spec(moved).initialDelay)
    }

    @Test
    fun aRunAppendsTheNextOneAndOffCancelsTheChain() {
        scheduler.schedule(390)
        markRunning(pending().single())
        val retry = Instant.parse("2026-12-20T07:00:00Z")
        scheduler.scheduleNext(retry, Instant.parse("2026-12-20T06:30:00Z"))
        // The appended try waits for the scheduled one: one chain, never two runs at once.
        val states = pending().map { it.state }.sorted()
        assertEquals(listOf(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED), states)

        // The run is killed before it finishes and WorkManager starts it again: still only one next run.
        scheduler.scheduleNext(retry, Instant.parse("2026-12-20T06:30:00Z"))
        assertEquals(1, pending().count { it.state == WorkInfo.State.BLOCKED })

        scheduler.cancel()
        assertTrue(pending().isEmpty())
        assertTrue(infos().all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun aRunReplacedByANewTimeAddsNothingToTheChain() {
        scheduler.schedule(7 * 60)
        val moved = pending().single()
        scheduler.scheduleNext(Instant.parse("2026-12-20T06:30:00Z"), Instant.parse("2026-12-20T06:30:00Z"))
        assertEquals(moved.id, pending().single().id)
    }

    @Test
    fun theDailySyncIsLeftAlone() {
        val sync = SyncManager(context, org.stride.core.data.sync.SyncStatus(), FakeHealthScheduling())
        sync.schedulePeriodic()
        scheduler.schedule(390)
        scheduler.cancel()
        assertEquals(WorkInfo.State.ENQUEUED, workManager.getWorkInfosForUniqueWork(SyncManager.PERIODIC).get().single().state)
    }
}
