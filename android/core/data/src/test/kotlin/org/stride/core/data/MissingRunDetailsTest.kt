package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.sync.DetailsRetry
import org.stride.core.data.sync.FitRetry
import org.stride.core.data.sync.GarminSyncer
import org.stride.core.data.sync.SyncOutcome
import org.stride.core.datastore.FitFailure
import org.stride.core.datastore.FitUnanswered
import org.stride.core.garmin.GarminError
import org.stride.core.model.Activity
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** #1074: runs whose FIT file could not be fetched. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MissingRunDetailsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val today = LocalDate.parse("2026-11-01")

    /** One easy run every 3 days for a month. */
    private val history: List<Activity> = (0 until 30 step 3).map { back ->
        val date = today.minusDays(back.toLong())
        Activity(
            id = 1000L + back,
            name = "Run $back",
            sport = SportType.RUN,
            startEpochSec = date.atTime(7, 0).toEpochSecond(ZoneOffset.UTC),
            timeZone = "UTC",
            durationSec = 3000.0,
            movingTimeSec = 3000.0,
            distanceM = 9000.0,
            elevationGainM = 30.0,
            avgHr = 145.0,
            maxHr = 165.0,
            avgSpeedMps = 3.0,
            maxSpeedMps = 3.6,
            avgCadenceSpm = 170.0,
            calories = 500.0,
            source = DataSource.GARMIN
        )
    }
    private val wellness = (0 until 365).map { DailyWellness(date = today.minusDays(it.toLong()).toString(), restingHr = 50) }

    @Test
    fun anUnreadableFitFileIsNotDownloadedOnEverySync() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val (broken, good) = history.filter { it.sport.isRun }.take(2)
        val client = FakeGarminClient(listOf(broken, good), wellness).apply {
            fitFiles = mapOf(broken.id to ByteArray(64) { 7 }, good.id to garminFit("easy-run-30min.fit"))
        }
        fun tries() = client.fitRequests.count { it == broken.id }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(FitFailure(1, env.clock.now().epochSecond), env.prefs.syncMemory.fitFailures.first()[broken.id])
        // The wait doubles after each failure: half a day, a day, two, four.
        for ((failures, hours) in listOf(12L, 24L, 48L, 96L).withIndex()) {
            val failedAt = env.clock.instant
            env.clock.instant = failedAt.plusSeconds(hours * 3600 - 1)
            assertIs<SyncOutcome.Success>(env.syncer(client).sync())
            assertEquals(failures + 1, tries(), "still waiting")
            env.clock.instant = failedAt.plusSeconds(hours * 3600)
            assertIs<SyncOutcome.Success>(env.syncer(client).sync())
            assertEquals(failures + 2, tries(), "due again")
        }
        env.clock.instant = env.clock.instant.plusSeconds(60L * 86_400)
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(FitRetry.MAX_TRIES, tries(), "given up")
        assertEquals(1, client.fitRequests.count { it == good.id })
        assertNotNull(env.db.metricsDao().activityMetricsFor(listOf(broken.id)).singleOrNull(), "summary metrics still work")

        // Clearing the synced data starts over.
        env.eraser().clearSyncedData()
        env.syncer(client).sync()
        assertEquals(FitRetry.MAX_TRIES + 1, tries())
    }

    /** #1074: a download Garmin refuses counts like a file that cannot be read, and never holds up the runs that never failed. */
    @Test
    fun aFailedDownloadIsNotedAndWaitsBehindTheRunsThatNeverFailed() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val (newest, middle, oldest) = history.filter { it.sport.isRun }.take(3)
        val client = FakeGarminClient(listOf(newest, oldest), wellness).apply {
            fitFiles =
                mapOf(oldest.id to garminFit("easy-run-30min.fit"))
        }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(setOf(newest.id), env.prefs.syncMemory.fitFailures.first().keys)

        val later = FakeGarminClient(listOf(newest, middle, oldest), wellness).apply {
            fitFiles = history.associate { it.id to garminFit("easy-run-30min.fit") }
        }
        env.clock.instant = env.clock.instant.plusSeconds(86_400)
        assertIs<SyncOutcome.Success>(env.syncer(later).sync())
        assertEquals(listOf(middle.id, newest.id), later.fitRequests.toList(), "the newest failed before, so it comes last")
        assertEquals(emptyMap(), env.prefs.syncMemory.fitFailures.first(), "a file that arrived is forgotten")
    }

    /** Requests stay bounded, and no run's file is blamed for the lost signal. */
    @Test
    fun aLostConnectionStopsTheDownloadsAndCountsAgainstNoRun() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history.take(6), wellness).apply { fitError = GarminError.Network("down") }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(GarminSyncer.MAX_OUTAGES, client.fitRequests.size)
        assertEquals(emptyMap(), env.prefs.syncMemory.fitFailures.first())
    }

    @Test
    fun afterALostSignalTheNextSyncFetchesTheFileAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val run = history.first()
        val client = FakeGarminClient(listOf(run), wellness).apply {
            fitError = GarminError.Network("down")
            fitFiles = mapOf(run.id to garminFit("easy-run-30min.fit"))
        }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertFalse(env.db.activityDao().get(run.id)!!.hasStreams)

        client.fitError = null
        env.clock.instant = env.clock.instant.plusSeconds(120)
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertTrue(env.db.activityDao().get(run.id)!!.hasStreams)
    }

    /** Files too slow to ever arrive step back, at no cost to their tries, so an older run gets its turn. */
    @Test
    fun filesThatAlwaysTimeOutDoNotHoldUpAnOlderRun() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val runs = history.take(4)
        val good = runs.last().id
        val client = FakeGarminClient(runs, wellness).apply {
            fitErrors = runs.take(3).associate { it.id to GarminError.Network("timeout") }
            fitFiles = mapOf(good to garminFit("easy-run-30min.fit"))
        }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertFalse(env.db.activityDao().get(good)!!.hasStreams)
        env.clock.instant = env.clock.instant.plusSeconds(120)
        client.fitRequests.clear()
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertTrue(env.db.activityDao().get(good)!!.hasStreams)
        assertEquals(listOf(good) + runs.take(3).map { it.id }, client.fitRequests.toList(), "each asked for once, the slow ones last")
        assertEquals(emptyMap(), env.prefs.syncMemory.fitFailures.first())
    }

    /** #1074: a file that never gets an answer is given up on as well, until the user asks for it. */
    @Test
    fun aFileThatNeverGetsAnAnswerIsGivenUpAndCountedAgainWhenTheUserAsks() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val run = history.first()
        val client = FakeGarminClient(listOf(run), wellness).apply { fitError = GarminError.Network("timeout") }
        suspend fun daysAskedOn(days: Int) = (0 until days).filter {
            val before = client.fitRequests.size
            assertIs<SyncOutcome.Success>(env.syncer(client).sync())
            env.clock.instant = env.clock.instant.plusSeconds(86_400)
            client.fitRequests.size > before
        }
        assertEquals(listOf(0, 1, 2, 3, 5, 9, 16), daysAskedOn(40))
        assertEquals(emptyMap(), env.prefs.syncMemory.fitFailures.first(), "no broken file")

        assertEquals(DetailsRetry.OFFLINE, env.syncer(client).retryDetails(run.id))
        assertEquals(FitUnanswered(1, env.clock.now().epochSecond), env.prefs.syncMemory.fitUnanswered.first()[run.id])
        assertEquals(listOf(0, 1, 2, 4, 8, 15), daysAskedOn(40), "from the start again")
    }

    /**
     * Downloads that hang: the plan and the end of the sync still come well inside a worker's 10 minutes. On virtual time,
     * counted in the client only, and with everything on the test thread, so that it moves only while a download hangs.
     */
    @Test
    fun downloadsThatHangHoldUpNeitherThePlanNorTheEndOfTheSync() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val env = TestEnv(this, io, tmp.root)
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(8)))
        val runs = history.take(6)
        val good = runs[1].id
        var hungMs = 0L
        val client = FakeGarminClient(runs, wellness).apply {
            fitFiles = mapOf(good to garminFit("easy-run-30min.fit"))
            onFitFile = {
                val started = testScheduler.currentTime
                try {
                    if (it != good) awaitCancellation()
                } finally {
                    hungMs += testScheduler.currentTime - started
                }
            }
        }
        suspend fun sync() {
            hungMs = 0
            assertIs<SyncOutcome.Success>(env.syncer(client, io).apply { timeSource = testScheduler.timeSource }.sync())
            assertTrue(hungMs < 6.minutes.inWholeMilliseconds, "hung for $hungMs ms")
        }
        sync()
        assertEquals(GarminSyncer.MAX_DOWNLOAD.inWholeMilliseconds * GarminSyncer.MAX_OUTAGES, hungMs)
        assertEquals(runs.take(4).map { it.id }, client.fitRequests.toList(), "three that hang are enough")
        assertTrue(env.db.activityDao().get(good)!!.hasStreams)
        assertNotNull(env.db.syncStateDao().get()?.lastSuccessEpochSec)
        assertNotNull(env.progress.progress.first(), "the plan was matched")
        assertNotNull(env.adaptation.state.first()?.today, "and adapted")

        // Six syncs a minute apart ask for each at most three times; then a day passes.
        repeat(6) {
            env.clock.instant = env.clock.instant.plusSeconds(60)
            sync()
        }
        assertTrue(runs.filter { it.id != good }.all { r -> client.fitRequests.count { it == r.id } <= FitRetry.QUICK_RETRIES + 1 })
        client.fitRequests.clear()
        sync()
        assertEquals(emptyList(), client.fitRequests.toList())
        env.clock.instant = env.clock.instant.plusSeconds(86_400)
        // Answered at last: stored and computed with, like any other.
        val late = runs[0].id
        val before = env.db.metricsDao().activityMetricsFor(listOf(late)).single()
        client.onFitFile = {}
        client.fitFiles = runs.associate { it.id to garminFit("easy-run-30min.fit") }
        sync()
        assertTrue(env.db.activityDao().get(late)!!.hasStreams)
        assertTrue(env.db.metricsDao().activityMetricsFor(listOf(late)).single() != before)
        assertEquals(emptyMap(), env.prefs.syncMemory.fitUnanswered.first())
    }

    /** The [n] newest runs of a first import, two a day. */
    private fun longQueue(n: Int): List<Activity> = (0 until n).map {
        history.first().copy(id = 5000L - it, startEpochSec = history.first().startEpochSec - it * 43_200L)
    }

    @Test
    fun aSignalThatDropsNowAndThenDoesNotStopALongImport() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val runs = longQueue(24)
        val dropped = listOf(4, 11, 19).map { runs[it - 1].id }
        val client = FakeGarminClient(runs, wellness).apply {
            fitErrors = dropped.associateWith { GarminError.Network("reset") }
            fitFiles = runs.associate { it.id to garminFit("easy-run-30min.fit") }
        }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(runs.map { it.id }, client.fitRequests.toList())
        assertEquals(dropped.toSet(), env.prefs.syncMemory.fitUnanswered.first().keys)
        assertTrue(runs.filter { it.id !in dropped }.all { env.db.activityDao().get(it.id)!!.hasStreams })
    }

    /** Drops that each take a minute of retries, never two in a row: their time together ends the downloads. */
    @Test
    fun slowDropsStopTheDownloadsBeforeFiveMinutesAreLost() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val env = TestEnv(this, io, tmp.root)
        val runs = longQueue(24)
        val slow = runs.filterIndexed { i, _ -> i % 2 == 0 }.map { it.id }
        val client = FakeGarminClient(runs, wellness).apply {
            fitErrors = slow.associateWith { GarminError.Network("timeout") }
            fitFiles = runs.associate { it.id to garminFit("easy-run-30min.fit") }
            onFitFile = { if (it in slow) delay(1.minutes) }
        }
        assertIs<SyncOutcome.Success>(env.syncer(client, io).apply { timeSource = testScheduler.timeSource }.sync())
        assertEquals(slow.take(4), client.fitRequests.filter { it in slow }, "a fifth could pass five minutes")
        assertNotNull(env.db.syncStateDao().get()?.lastSuccessEpochSec)
    }

    @Test
    fun serverErrorsCountWhenTheSyncThenEndsEarly() = runTest(UnconfinedTestDispatcher()) {
        val runs = history.take(3)
        val broken = runs.take(2).associate { it.id to GarminError.Server(500) }

        val throttled = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.newFolder("throttled"))
        val client = FakeGarminClient(runs, wellness).apply { fitErrors = broken + (runs[2].id to GarminError.RateLimited(60)) }
        assertIs<SyncOutcome.Retry>(throttled.syncer(client).sync())
        assertEquals(broken.keys, throttled.prefs.syncMemory.fitFailures.first().keys)

        val stopped = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.newFolder("stopped"))
        val third = CompletableDeferred<Unit>()
        val slow = FakeGarminClient(runs, wellness).apply {
            fitErrors = broken
            onFitFile = {
                if (it == runs[2].id) {
                    third.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        val job = launch { stopped.syncer(slow).sync() }
        third.await()
        job.cancelAndJoin()
        assertEquals(broken.keys, stopped.prefs.syncMemory.fitFailures.first().keys)
    }

    @Test
    fun aServerErrorCountsForItsFileWhenGarminAnswersForOthers() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val runs = history.take(3)
        val client = FakeGarminClient(runs, wellness).apply {
            fitErrors = mapOf(runs[0].id to GarminError.Server(500), runs[2].id to GarminError.Server(500))
            fitFiles = mapOf(runs[1].id to garminFit("easy-run-30min.fit"))
        }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(setOf(runs[0].id, runs[2].id), env.prefs.syncMemory.fitFailures.first().keys)
    }

    /** Garmin looks down, so the newest runs keep their turn; one file steps back, so broken ones cannot block the rest. */
    @Test
    fun whenGarminIsDownOnlyTheLastFileAskedForStepsBack() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val runs = history.take(4)
        val client = FakeGarminClient(runs, wellness).apply {
            fitErrors = runs.take(3).associate { it.id to GarminError.Server(503) }
            fitFiles = mapOf(runs[3].id to garminFit("easy-run-30min.fit"))
        }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(runs.take(3).map { it.id }, client.fitRequests.toList())
        assertEquals(setOf(runs[2].id), env.prefs.syncMemory.fitFailures.first().keys)

        env.clock.instant = env.clock.instant.plusSeconds(120)
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertTrue(env.db.activityDao().get(runs[3].id)!!.hasStreams, "the fourth run got its turn")
        val broken = runs.take(3).map { it.id }.toSet()
        assertEquals(broken, env.prefs.syncMemory.fitFailures.first().keys, "Garmin is up: the files are broken")
    }

    /** "Try again" on the run page asks at once, also after the sync gave up. */
    @Test
    fun aRunsDetailCanBeAskedForAgain() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val run = history.first { it.sport.isRun }
        val client = FakeGarminClient(listOf(run), wellness)
        val syncer = env.syncer(client)
        assertIs<SyncOutcome.Success>(syncer.sync())
        repeat(FitRetry.MAX_TRIES) { env.prefs.syncMemory.noteFitFailure(run.id, env.clock.now().epochSecond) }

        val memory = env.prefs.syncMemory
        val now = env.clock.now().epochSecond
        assertEquals(DetailsRetry.UNAVAILABLE, syncer.retryDetails(run.id))
        assertEquals(FitFailure(1, now), memory.fitFailures.first()[run.id], "counted from the start again")
        client.fitError = GarminError.Network("down")
        assertEquals(DetailsRetry.OFFLINE, syncer.retryDetails(run.id))
        assertEquals(FitUnanswered(1, now), memory.fitUnanswered.first()[run.id])
        client.fitError = GarminError.RateLimited(60)
        assertEquals(DetailsRetry.BUSY, syncer.retryDetails(run.id))
        assertEquals(FitFailure(0), memory.fitFailures.first()[run.id], "still missing, and due at the next sync")
        assertEquals(emptyMap(), memory.fitUnanswered.first())
        client.fitError = GarminError.KeyMissing
        assertEquals(DetailsRetry.KEY, syncer.retryDetails(run.id))
        val summaryOnly = env.db.metricsDao().activityMetricsFor(listOf(run.id)).single()

        client.fitError = null
        client.fitFiles = mapOf(run.id to garminFit("easy-run-30min.fit"))
        assertEquals(DetailsRetry.LOADED, syncer.retryDetails(run.id))
        assertTrue(env.db.activityDao().get(run.id)!!.hasStreams)
        assertTrue(env.db.metricsDao().activityMetricsFor(listOf(run.id)).single() != summaryOnly, "computed with the streams")
        assertEquals(emptyMap(), env.prefs.syncMemory.fitFailures.first())

        val asked = client.fitRequests.size
        assertEquals(DetailsRetry.LOADED, syncer.retryDetails(run.id))
        assertEquals(asked, client.fitRequests.size, "nothing is missing any more")
        env.prefs.setDemoMode(true)
        assertEquals(DetailsRetry.UNAVAILABLE, syncer.retryDetails(run.id), "never in demo mode")
    }

    private fun garminFit(name: String): ByteArray = java.io.File("../garmin/src/test/resources/fit/$name").readBytes()
}
