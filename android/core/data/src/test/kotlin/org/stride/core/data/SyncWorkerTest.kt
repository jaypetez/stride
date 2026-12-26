package org.stride.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import java.time.Instant
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.MorningReportSource
import org.stride.core.data.sync.MorningReportWorker
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncOutcome
import org.stride.core.data.sync.SyncWorker
import org.stride.core.garmin.GarminError
import org.stride.core.shared.morning.MorningReport

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncWorkerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun outcomesMapToWorkManagerResults() {
        assertEquals(ListenableWorker.Result.success(), SyncWorker.outcomeToResult(SyncOutcome.Success(3), 0))
        assertEquals(ListenableWorker.Result.retry(), SyncWorker.outcomeToResult(SyncOutcome.Retry(SyncFailure.OFFLINE), 0))
        assertEquals(ListenableWorker.Result.failure(), SyncWorker.outcomeToResult(SyncOutcome.Retry(SyncFailure.OFFLINE), 4))
        assertEquals(ListenableWorker.Result.failure(), SyncWorker.outcomeToResult(SyncOutcome.Stop(SyncFailure.KEY_INVALID), 0))
    }

    @Test
    fun workerRunsSyncerWithFakeClient() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val keyInvalid = FakeGarminClient(emptyList()).apply {
            failActivitiesOnCall = 1
            failWith = GarminError.KeyInvalid
        }
        val told = mutableListOf<Boolean>()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                        SyncWorker(appContext, workerParameters, env.sources(keyInvalid)) { told += it }
                }
            )
            .build()
        assertEquals(ListenableWorker.Result.failure(), worker.doWork())
        assertEquals(listOf(false), told, "a failed sync still tells about the key, but not about runs")
    }

    /** The morning's sync tells about runs only when it got as far as matching them to the plan. */
    @Test
    fun theMorningReportPassesOnWhetherItsSyncFinished() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.prefs.setMorningReportEnabled(true)
        env.secrets.saveGarminKey("key", null)
        val told = mutableListOf<Boolean>()
        val notifier = object : MorningReportNotifier {
            override fun canNotify() = true

            override fun notify(report: MorningReport) = Unit

            override fun cancel() = Unit
        }
        val scheduler = object : MorningReportScheduling {
            override fun schedule(minuteOfDay: Int) = Unit

            override fun ensureScheduled(minuteOfDay: Int) = Unit

            override fun scheduleNext(at: Instant, windowStart: Instant) = Unit

            override fun cancel() = Unit
        }
        val source = MorningReportSource { MorningReport(env.clock.today().toString(), sleepArrived = false, title = "", body = "") }

        suspend fun morning(client: FakeGarminClient) {
            val factory = object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    MorningReportWorker(
                        appContext,
                        workerParameters,
                        env.sources(client),
                        env.prefs,
                        source,
                        notifier,
                        scheduler,
                        env.clock,
                        env.holder
                    ) { told += it }
            }
            val context = ApplicationProvider.getApplicationContext<Context>()
            TestListenableWorkerBuilder<MorningReportWorker>(context).setWorkerFactory(factory).build().doWork()
        }
        morning(FakeGarminClient(emptyList()).apply { failActivitiesOnCall = 1 })
        morning(FakeGarminClient(emptyList()))
        assertEquals(listOf(false, true), told)
    }
}
