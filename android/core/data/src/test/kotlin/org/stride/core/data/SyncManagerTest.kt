package org.stride.core.data

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.stride.core.data.sync.SyncManager
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.SyncStatus
import org.stride.core.data.sync.SyncWorker

/** Unique-work names, policies and constraints of the Garmin sync schedule (AUD-038). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncManagerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val status = SyncStatus()
    private val health = FakeHealthScheduling()
    private val manager = SyncManager(context, status, health)
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .setTaskExecutor(SynchronousExecutor())
                .setMinimumLoggingLevel(android.util.Log.DEBUG)
                .build()
        )
        workManager = WorkManager.getInstance(context)
    }

    private fun infos(name: String): List<WorkInfo> = workManager.getWorkInfosForUniqueWork(name).get()

    private fun spec(info: WorkInfo) = assertNotNull(
        WorkManagerImpl.getInstance(context).workDatabase.workSpecDao().getWorkSpec(info.id.toString())
    )

    @Test
    fun periodicSyncIsDailyNeedsNetworkAndKeepsAnExistingSchedule() {
        manager.schedulePeriodic()
        val first = infos(SyncManager.PERIODIC).single()
        assertEquals(WorkInfo.State.ENQUEUED, first.state)
        assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)
        assertEquals(TimeUnit.DAYS.toMillis(1), assertNotNull(first.periodicityInfo).repeatIntervalMillis)
        val spec = spec(first)
        assertEquals(SyncWorker::class.java.name, spec.workerClassName)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.SECONDS.toMillis(60), spec.backoffDelayDuration)

        // ExistingPeriodicWorkPolicy.KEEP: a second call does not replace the schedule.
        manager.schedulePeriodic()
        assertEquals(first.id, infos(SyncManager.PERIODIC).single().id)
    }

    @Test
    fun syncNowIsExpeditedNeedsNetworkAndDoesNotStackRequests() {
        manager.syncNow()
        val first = infos(SyncManager.NOW).single()
        assertEquals(WorkInfo.State.ENQUEUED, first.state, "waits for the network constraint")
        assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)
        val spec = spec(first)
        assertTrue(spec.expedited)
        assertEquals(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, spec.outOfQuotaPolicy)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)

        // Kept: pull-to-refresh while one is pending does not queue another.
        manager.syncNow()
        assertEquals(first.id, infos(SyncManager.NOW).single().id)
        assertTrue(infos(SyncManager.PERIODIC).isEmpty(), "sync now does not create the daily schedule")
        assertEquals(2, health.now, "Health Connect is read too, as its own job")
    }

    @Test
    fun syncNowRunsOnAndroid11AndOlder() {
        // Before Android 12 WorkManager starts expedited work as a foreground service, which needs a notification from the
        // worker: without one the work failed before the sync began.
        val runs = AtomicInteger()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .setTaskExecutor(SynchronousExecutor())
                .setWorkerFactory(object : WorkerFactory() {
                    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                        CountingWorker(appContext, workerParameters, runs)
                })
                .build()
        )
        workManager = WorkManager.getInstance(context)
        val sdk = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.R)
        try {
            manager.syncNow()
            val id = infos(SyncManager.NOW).single().id
            assertNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(id)
            assertEquals(WorkInfo.State.SUCCEEDED, infos(SyncManager.NOW).single().state)
            assertEquals(1, runs.get())
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }
    }

    @Test
    fun syncNowReplacesASyncWaitingToRetry() {
        val runs = AtomicInteger()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .setTaskExecutor(SynchronousExecutor())
                .setWorkerFactory(object : WorkerFactory() {
                    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                        FailsFirstWorker(appContext, workerParameters, runs)
                })
                .build()
        )
        workManager = WorkManager.getInstance(context)
        val driver = assertNotNull(WorkManagerTestInitHelper.getTestDriver(context))
        manager.syncNow()
        val failed = infos(SyncManager.NOW).single()
        driver.setAllConstraintsMet(failed.id)
        val waiting = infos(SyncManager.NOW).single()
        assertEquals(WorkInfo.State.ENQUEUED, waiting.state, "waits for its backoff")
        assertEquals(1, waiting.runAttemptCount)

        manager.syncNow()
        val fresh = infos(SyncManager.NOW).single()
        assertNotEquals(failed.id, fresh.id)
        driver.setAllConstraintsMet(fresh.id)
        assertEquals(WorkInfo.State.SUCCEEDED, infos(SyncManager.NOW).single().state)
        assertEquals(2, runs.get())
    }

    /** Asks for a retry the first time, as [SyncWorker] does without a connection. */
    private class FailsFirstWorker(context: Context, params: WorkerParameters, private val runs: AtomicInteger) : Worker(context, params) {
        override fun doWork(): Result = if (runs.incrementAndGet() == 1) Result.retry() else Result.success()
    }

    /** Stands in for [SyncWorker], which has no foreground notification either. */
    private class CountingWorker(context: Context, params: WorkerParameters, private val runs: AtomicInteger) : Worker(context, params) {
        override fun doWork(): Result {
            runs.incrementAndGet()
            return Result.success()
        }
    }

    @Test
    fun cancelAllCancelsBothJobsAndResetsProgress() {
        manager.schedulePeriodic()
        manager.syncNow()
        status.update(SyncProgress.Running(SyncPhase.IMPORTING, 1, 2))
        manager.cancelAll()
        assertEquals(WorkInfo.State.CANCELLED, infos(SyncManager.PERIODIC).single().state)
        assertEquals(WorkInfo.State.CANCELLED, infos(SyncManager.NOW).single().state)
        assertEquals(SyncProgress.Idle, manager.progress.value)
        assertEquals(0, health.cancelled, "disconnecting Garmin leaves the Health Connect read scheduled")
    }

    @Test
    fun progressIsTheSharedSyncStatus() {
        status.update(SyncProgress.Succeeded(1, 2))
        assertEquals(SyncProgress.Succeeded(1, 2), manager.progress.value)
    }
}
