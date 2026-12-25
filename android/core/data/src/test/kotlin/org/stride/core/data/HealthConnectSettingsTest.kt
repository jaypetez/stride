package org.stride.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectController
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.data.healthconnect.HealthConnectScheduler
import org.stride.core.data.healthconnect.HealthConnectSettings
import org.stride.core.data.healthconnect.HealthConnectWorker
import org.stride.core.data.healthconnect.HealthSyncOutcome
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncProgress
import org.stride.core.datastore.HealthConnectCursor
import org.stride.core.datastore.HealthConnectData

/** Turning Health Connect on and off, what is allowed, and its jobs (INTEG-015). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HealthConnectSettingsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val jobs = FakeHealthScheduling()

    private fun test(block: suspend TestScope.(TestEnv, HealthConnectController) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        block(env, HealthConnectSettings(env.health, env.prefs, jobs, env.status, env.lock, env.clock))
    }

    @Test
    fun itIsOffUntilTurnedOn() = test { env, controller ->
        assertFalse(env.prefs.current().healthConnectEnabled)
        controller.onAppOpened()
        assertEquals(0, jobs.now + jobs.periodic)

        env.prefs.setLastSyncFailure(SyncFailure.KEY_MISSING.name)
        env.status.update(SyncProgress.Failed(SyncFailure.KEY_MISSING))
        controller.turnOn()
        assertTrue(env.prefs.current().healthConnectEnabled)
        assertEquals(1 to 1, jobs.now to jobs.periodic)
        assertNull(env.prefs.current().lastSyncFailure, "no Garmin key is needed any more")
        assertEquals(SyncProgress.Idle, env.status.progress.value)
    }

    @Test
    fun turningItOffCancelsItsJobsAndForgetsTheTokens() = test { env, controller ->
        controller.turnOn()
        env.prefs.setHealthConnectCursor(HealthConnectData.RUNS, HealthConnectCursor("t", "RUNS", "2026-05-06"))
        env.prefs.setHealthConnectFailure(HealthConnectFailure.UNEXPECTED.name)
        controller.turnOff()
        assertFalse(env.prefs.current().healthConnectEnabled)
        assertNull(env.prefs.current().healthConnectFailure)
        assertNull(env.prefs.healthConnectCursor(HealthConnectData.RUNS).token)
        assertEquals(1, jobs.cancelled)
    }

    @Test
    fun demoModeNeverTurnsItOnOrReads() = test { env, controller ->
        env.prefs.setDemoMode(true)
        controller.turnOn()
        assertFalse(env.prefs.current().healthConnectEnabled)
        env.prefs.setHealthConnectEnabled(true)
        controller.onAppOpened()
        assertEquals(0, jobs.now + jobs.periodic)
    }

    @Test
    fun openingTheAppReadsAtMostEveryQuarterOfAnHour() = test { env, controller ->
        env.prefs.setHealthConnectEnabled(true)
        controller.onAppOpened()
        assertEquals(1, jobs.now)
        env.prefs.setHealthConnectSynced(env.clock.now().epochSecond - 60)
        controller.onAppOpened()
        assertEquals(1, jobs.now)
        env.prefs.setHealthConnectSynced(env.clock.now().epochSecond - HealthConnectController.SYNC_ON_OPEN_SEC)
        controller.onAppOpened()
        assertEquals(2, jobs.now)
    }

    @Test
    fun accessListsWhatThisPhoneCanGrantAndWhatIsAllowed() = test { env, controller ->
        val client = env.health.client
        client.granted -= setOf(HealthConnectPermission.SLEEP, HealthConnectPermission.HISTORY)
        val access = controller.access()
        assertEquals(HealthConnectPermission.entries.toSet(), access.requested)
        assertEquals(setOf(HealthConnectPermission.SLEEP, HealthConnectPermission.HISTORY), access.missing)
        assertTrue(access.canRead)

        // An older Health Connect has no past-data or background permission to ask for.
        client.featuresAvailable = false
        val extras = setOf(HealthConnectPermission.HISTORY, HealthConnectPermission.BACKGROUND)
        assertEquals(HealthConnectPermission.entries.toSet() - extras, controller.access().requested)

        // Heart rate alone is nothing to read.
        client.granted.clear()
        client.granted += HealthConnectPermission.HEART_RATE
        assertFalse(controller.access().canRead)

        env.health.availability = HealthConnectAvailability.UPDATE_REQUIRED
        assertEquals(HealthConnectAvailability.UPDATE_REQUIRED, controller.access().availability)
        assertTrue(controller.access().requested.isEmpty())
    }

    /** Acceptance: only the record types that are read, and nothing to write. */
    @Test
    fun onlyReadPermissionsAreAskedFor() {
        val prefix = "android.permission.health."
        assertEquals(
            listOf(
                "READ_EXERCISE",
                "READ_DISTANCE",
                "READ_HEART_RATE",
                "READ_SPEED",
                "READ_RESTING_HEART_RATE",
                "READ_HEART_RATE_VARIABILITY",
                "READ_SLEEP",
                "READ_HEALTH_DATA_HISTORY",
                "READ_HEALTH_DATA_IN_BACKGROUND"
            ).map { prefix + it },
            HealthConnectPermission.entries.map { it.id }
        )
    }

    @Test
    fun onlyUnexpectedFailuresAreRetried() {
        fun result(outcome: HealthSyncOutcome, attempt: Int = 0) = HealthConnectWorker.outcomeToResult(outcome, attempt)
        assertEquals(ListenableWorker.Result.success(), result(HealthSyncOutcome.Success(1)))
        assertEquals(ListenableWorker.Result.success(), result(HealthSyncOutcome.Off))
        assertEquals(ListenableWorker.Result.success(), result(HealthSyncOutcome.NotNow))
        assertEquals(ListenableWorker.Result.retry(), result(HealthSyncOutcome.Failed(HealthConnectFailure.UNEXPECTED)))
        assertEquals(ListenableWorker.Result.failure(), result(HealthSyncOutcome.Failed(HealthConnectFailure.UNEXPECTED), attempt = 4))
        assertEquals(ListenableWorker.Result.failure(), result(HealthSyncOutcome.Failed(HealthConnectFailure.NO_PERMISSION)))
    }

    @Test
    fun itsJobsNeedNoNetworkAndAreItsOwn() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).setTaskExecutor(SynchronousExecutor()).build()
        )
        val workManager = WorkManager.getInstance(context)
        fun info(name: String): WorkInfo = workManager.getWorkInfosForUniqueWork(name).get().single()
        val scheduler = HealthConnectScheduler(context)
        scheduler.schedulePeriodic()
        val daily = info(HealthConnectScheduler.PERIODIC)
        assertEquals(NetworkType.NOT_REQUIRED, daily.constraints.requiredNetworkType)
        assertEquals(TimeUnit.DAYS.toMillis(1), assertNotNull(daily.periodicityInfo).repeatIntervalMillis)
        scheduler.schedulePeriodic()
        assertEquals(daily.id, info(HealthConnectScheduler.PERIODIC).id, "keeps the schedule")
        scheduler.syncNow()
        assertEquals(NetworkType.NOT_REQUIRED, info(HealthConnectScheduler.NOW).constraints.requiredNetworkType)
        scheduler.cancelAll()
        assertEquals(WorkInfo.State.CANCELLED, info(HealthConnectScheduler.PERIODIC).state)
    }
}
