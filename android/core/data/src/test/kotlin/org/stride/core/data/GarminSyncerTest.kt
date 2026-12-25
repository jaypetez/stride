package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.sync.GarminSyncer
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncOutcome
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.orLastFailure
import org.stride.core.database.entity.FuelLogEntity
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.database.entity.RunFeelEntity
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.garmin.GarminError
import org.stride.core.model.Activity
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.route.Polyline

private const val TYPED_AT = "2026-10-30T08:00:00Z"

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GarminSyncerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val today = LocalDate.parse("2026-11-01")

    /** One easy run every 3 days for a year. */
    private val history: List<Activity> = (0 until 365 step 3).map { back ->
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
    fun backfillsConfiguredWindowNewestFirstInTwentyEightDayWindows() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history, wellness)
        val outcome = env.syncer(client).sync()
        assertIs<SyncOutcome.Success>(outcome)
        // 180-day default window: incremental week first, then newest-first windows.
        assertEquals(today, client.activityCalls.first().second)
        assertTrue(client.activityCalls.all { (s, e) -> java.time.temporal.ChronoUnit.DAYS.between(s, e) < 28 })
        val backfill = client.activityCalls.drop(1)
        assertTrue(backfill.zipWithNext().all { (newer, older) -> older.second < newer.first })
        val target = today.minusDays(179)
        assertEquals(target, client.activityCalls.minOf { it.first })
        val expected = history.count { !LocalDate.ofEpochDay(it.startEpochSec / 86_400).isBefore(target) }
        assertEquals(expected, env.db.activityDao().count())
        val state = env.db.syncStateDao().get()!!
        assertTrue(state.backfillComplete)
        assertIs<SyncProgress.Succeeded>(env.status.progress.value)
        // Metrics were computed for every activity and the PMC reaches today.
        assertEquals(expected, env.db.metricsDao().allActivityMetrics().size)
        assertEquals(today.toString(), env.db.metricsDao().allDailyLoads().last().date)
    }

    @Test
    fun aSyncAfterMoreThanAWeekFetchesTheRunsSinceTheLastSync() = runTest(UnconfinedTestDispatcher()) {
        // #869: the incremental window was always the last 7 days, so after a longer gap the runs in between
        // were never fetched once the backfill was complete.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
        assertTrue(env.db.syncStateDao().get()!!.backfillComplete)

        // Twelve days without a sync; runs on Nov 3 and Nov 5 are now older than the last 7 days.
        val gapRuns = listOf(3L, 5L, 10L).map { day ->
            history.first().copy(
                id = 5000L + day,
                name = "Gap run $day",
                startEpochSec = today.plusDays(day - 1).atTime(7, 0).toEpochSecond(ZoneOffset.UTC)
            )
        }
        env.clock.instant = java.time.Instant.parse("2026-11-13T09:00:00Z")
        val later = FakeGarminClient(history + gapRuns, wellness)
        assertIs<SyncOutcome.Success>(env.syncer(later).sync())

        val stored = gapRuns.map { env.db.activityDao().get(it.id) }
        assertTrue(stored.all { it != null }, "every run since the last sync is imported")
        // It reaches back to the day before the last successful sync, never further than needed.
        assertEquals(today.minusDays(1), later.activityCalls.minOf { it.first })
    }

    @Test
    fun aSyncAfterAnUnfinishedFirstSyncFetchesTheRunsSinceIt() = runTest(UnconfinedTestDispatcher()) {
        // #920: the first sync fetched every window but stopped in the FIT phase, so no success was stored and the
        // next sync, ten days later, fetched only its last 7 days: the runs in between were never imported.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history, wellness)
        val rateLimited = object : org.stride.core.garmin.GarminClient by client {
            override suspend fun fitFile(activityId: Long): org.stride.core.garmin.GarminResult<ByteArray> =
                org.stride.core.common.StrideResult.Err(GarminError.RateLimited(retryAfterSec = null))
        }
        assertEquals(SyncOutcome.Retry(SyncFailure.RATE_LIMITED), env.syncer(rateLimited).sync())
        val state = env.db.syncStateDao().get()!!
        assertTrue(state.backfillComplete)
        assertNull(state.lastSuccessEpochSec)

        val gapRuns = listOf(2L, 3L, 9L).map { day ->
            history.first().copy(
                id = 6000L + day,
                name = "Gap run $day",
                startEpochSec = today.plusDays(day).atTime(7, 0).toEpochSecond(ZoneOffset.UTC)
            )
        }
        env.clock.instant = java.time.Instant.parse("2026-11-11T09:00:00Z")
        val later = FakeGarminClient(history + gapRuns, wellness)
        assertIs<SyncOutcome.Success>(env.syncer(later).sync())

        assertTrue(gapRuns.all { env.db.activityDao().get(it.id) != null }, "every run since the unfinished sync is imported")
        // It reaches back to the day before the newest run the unfinished sync stored (today's), never further.
        assertEquals(today.minusDays(1), later.activityCalls.minOf { it.first })
    }

    @Test
    fun aCatchUpCutShortAfterAnUnfinishedFirstSyncLeavesNoGap() = runTest(UnconfinedTestDispatcher()) {
        // The catch-up after a gap of more than 28 days ran newest first: cut short, its newest runs hid the older ones.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        // The first sync stops partway through the backfill, so no success is stored.
        val first = FakeGarminClient(history, wellness).apply { failActivitiesOnCall = 4 }
        assertEquals(SyncOutcome.Retry(SyncFailure.OFFLINE), env.syncer(first).sync())

        // Forty days later: a run every fifth day since.
        val gapRuns = (5L..40L step 5).map { day ->
            history.first().copy(
                id = 7000L + day,
                name = "Gap run $day",
                startEpochSec = today.plusDays(day).atTime(7, 0).toEpochSecond(ZoneOffset.UTC)
            )
        }
        env.clock.instant = today.plusDays(40).atTime(9, 0).toInstant(ZoneOffset.UTC)
        val cutShort = FakeGarminClient(history + gapRuns, wellness).apply { failActivitiesOnCall = 2 }
        assertEquals(SyncOutcome.Retry(SyncFailure.OFFLINE), env.syncer(cutShort).sync())
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history + gapRuns, wellness)).sync())

        val missing = gapRuns.filter { env.db.activityDao().get(it.id) == null }.map { it.name }
        assertEquals(emptyList(), missing, "every run since the first sync is imported")
    }

    @Test
    fun enteringDemoMidSyncKeepsRealRunsOutOfTheDemoDatabase() = runTest(UnconfinedTestDispatcher()) {
        // #882: fetchWindow read holder.db for every window, so after "Try demo" the backfill wrote real runs
        // into the demo database while the real cursor moved past them. The real database stays open for the
        // switch's grace period, as in the app.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root, holderCloseScope = backgroundScope)
        val client = FakeGarminClient(history, wellness).apply {
            onActivitiesCall = { call -> if (call == 3) env.holder.switchTo(true) }
        }

        assertEquals(SyncOutcome.Success(0), env.syncer(client).sync())

        assertTrue(env.holder.isDemo)
        assertEquals(0, env.db.activityDao().count(), "no real run reaches the demo database")
        assertEquals(0, env.db.metricsDao().allDailyLoads().size)
        assertTrue(env.status.progress.value !is SyncProgress.Failed)
        assertEquals(null, env.prefs.current().lastSyncFailure)
        assertEquals(3, client.activityCalls.size, "it stops at the switch instead of fetching the rest")
    }

    @Test
    fun failedSyncStillComputesMetricsForTheRunsItImported() = runTest(UnconfinedTestDispatcher()) {
        // Regression: a sync that stopped partway left runs in Runs but Fitness/Today empty,
        // because metrics were only computed after a fully clean sync.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val failing = FakeGarminClient(history, wellness).apply {
            failActivitiesOnCall = 4
            failWith = GarminError.Http(400)
        }
        assertEquals(SyncOutcome.Retry(SyncFailure.UNEXPECTED), env.syncer(failing).sync())
        val imported = env.db.activityDao().count()
        assertTrue(imported > 0)
        assertEquals(imported, env.db.metricsDao().allActivityMetrics().size)
        assertTrue(env.db.metricsDao().allDailyLoads().isNotEmpty())
        assertIs<SyncProgress.Failed>(env.status.progress.value)
    }

    /** MVP-024: fitness appears while FIT downloads are still pending, not after the whole sync. */
    @Test
    fun fitnessIsComputedBeforeSlowFitDownloadsFinish() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val gate = CompletableDeferred<Unit>()
        val client = FakeGarminClient(history, wellness).apply { fitGate = gate }
        val sync = async { env.syncer(client).sync() }
        client.fitEntered.await()
        // Parked on the first FIT download: every imported run already has metrics, the PMC reaches today.
        val imported = env.db.activityDao().count()
        assertTrue(imported > 0)
        assertEquals(imported, env.db.metricsDao().allActivityMetrics().size)
        assertEquals(today.toString(), env.db.metricsDao().allDailyLoads().last().date)
        assertTrue(env.db.syncStateDao().get()!!.backfillComplete)
        assertIs<SyncProgress.Running>(env.status.progress.value)
        gate.complete(Unit)
        assertIs<SyncOutcome.Success>(sync.await())
        assertIs<SyncProgress.Succeeded>(env.status.progress.value)
    }

    /** MVP-024: after the first backfill window, daily loads run through today even while a later window is in flight. */
    @Test
    fun dailyLoadsExistAfterTheFirstBackfillWindow() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history, wellness)
        var seenOnThirdCall: List<String>? = null
        val probe = object : org.stride.core.garmin.GarminClient by client {
            override suspend fun activities(start: LocalDate, end: LocalDate) = client.activities(start, end).also {
                // Call 3 is the second backfill window: the first one has been recomputed by now.
                if (client.activityCalls.size == 3) seenOnThirdCall = env.db.metricsDao().allDailyLoads().map { it.date }
            }
        }
        assertIs<SyncOutcome.Success>(env.syncer(probe).sync())
        val dates = seenOnThirdCall!!
        assertEquals(today.toString(), dates.last())
        // The first backfill window (days 7..34 back) is already in the series.
        assertTrue(dates.first() <= today.minusDays(30).toString())
    }

    /** MVP-024: at most one recompute after the incremental week, one per backfill window and one at the end. */
    @Test
    fun recomputeWorkIsBounded() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        var calls = 0
        val counting = org.stride.core.data.metrics.MetricsRecomputer { ids, from ->
            calls++
            env.recomputer.recompute(ids, from)
        }
        val client = FakeGarminClient(history, wellness)
        val syncer = org.stride.core.data.sync.GarminSyncer(
            client,
            env.holder,
            env.prefs,
            env.clock,
            env.status,
            counting,
            env.progress,
            env.adaptation,
            env.lock,
            UnconfinedTestDispatcher(testScheduler)
        )
        assertIs<SyncOutcome.Success>(syncer.sync())
        val backfillWindows = client.activityCalls.size - 1
        assertTrue(calls in 2..backfillWindows + 2, "recomputed $calls times for $backfillWindows windows")
        assertEquals(env.db.activityDao().count(), env.db.metricsDao().allActivityMetrics().size)

        // A later window failing keeps what earlier windows computed and still recomputes at most once more.
        calls = 0
        env.db.syncStateDao().upsert(env.db.syncStateDao().get()!!.copy(backfillComplete = false, backfillCursorDate = null))
        val failing = FakeGarminClient(history, wellness).apply { failActivitiesOnCall = 4 }
        val failingSyncer = org.stride.core.data.sync.GarminSyncer(
            failing,
            env.holder,
            env.prefs,
            env.clock,
            env.status,
            counting,
            env.progress,
            env.adaptation,
            env.lock,
            UnconfinedTestDispatcher(testScheduler)
        )
        assertEquals(SyncOutcome.Retry(SyncFailure.OFFLINE), failingSyncer.sync())
        // Incremental + 2 completed windows + the best-effort recompute after the failure.
        assertTrue(calls <= 4, "recomputed $calls times")
    }

    @Test
    fun interruptedBackfillResumesFromCursor() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val failing = FakeGarminClient(history, wellness).apply { failActivitiesOnCall = 4 }
        val first = env.syncer(failing).sync()
        assertEquals(SyncOutcome.Retry(SyncFailure.OFFLINE), first)
        val cursor = LocalDate.parse(env.db.syncStateDao().get()!!.backfillCursorDate)
        // Windows 2 and 3 completed before the failure on call 4.
        assertTrue(cursor < today.minusDays(6))

        val resumed = FakeGarminClient(history, wellness)
        assertIs<SyncOutcome.Success>(env.syncer(resumed).sync())
        val backfillCalls = resumed.activityCalls.drop(1)
        assertTrue(backfillCalls.all { it.second < cursor }, "resume must not refetch completed windows")
    }

    @Test
    fun aBackfillCutShortByAShorterWindowResumesWhenTheWindowIsWidenedAgain() = runTest(UnconfinedTestDispatcher()) {
        // The shorter window marked the backfill complete but kept the longer target, so widening it back fetched nothing.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val failing = FakeGarminClient(history, wellness).apply { failActivitiesOnCall = 5 }
        assertEquals(SyncOutcome.Retry(SyncFailure.OFFLINE), env.syncer(failing).sync())
        assertFalse(env.db.syncStateDao().get()!!.backfillComplete)

        env.prefs.setSyncWindowDays(90)
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
        env.prefs.setSyncWindowDays(180)
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())

        val target = today.minusDays(179)
        val expected = history.count { !LocalDate.ofEpochDay(it.startEpochSec / 86_400).isBefore(target) }
        assertEquals(expected, env.db.activityDao().count(), "every run in the 180-day window is imported")
    }

    @Test
    fun rerunningTheSameWindowCreatesNoDuplicates() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.syncer(FakeGarminClient(history, wellness)).sync()
        val activities = env.db.activityDao().count()
        val days = env.db.wellnessDao().all().size
        val metrics = env.db.metricsDao().allActivityMetrics()
        env.db.syncStateDao().upsert(env.db.syncStateDao().get()!!.copy(backfillComplete = false, backfillCursorDate = null))
        val second = env.syncer(FakeGarminClient(history, wellness)).sync()
        assertEquals(SyncOutcome.Success(0), second)
        assertEquals(activities, env.db.activityDao().count())
        assertEquals(days, env.db.wellnessDao().all().size)
        assertEquals(metrics, env.db.metricsDao().allActivityMetrics())
    }

    /** #919: a run edited on Garmin after its first sync gets its metrics and its day's load recomputed. */
    @Test
    fun aRunEditedOnGarminIsRecomputed() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.syncer(FakeGarminClient(history, wellness)).sync()
        val todayRun = history.first()
        val before = env.db.metricsDao().allActivityMetrics().single { it.activityId == todayRun.id }

        // Shortened and slowed in Garmin Connect: slower than every other run, so the anchors stay the same.
        val edited = todayRun.copy(
            name = "Run (edited)",
            distanceM = 8000.0,
            durationSec = 3200.0,
            movingTimeSec = 3200.0,
            avgSpeedMps = 2.5
        )
        assertEquals(SyncOutcome.Success(0), env.syncer(FakeGarminClient(listOf(edited) + history.drop(1), wellness)).sync())

        assertEquals("Run (edited)", env.db.activityDao().get(todayRun.id)!!.name)
        val after = env.db.metricsDao().allActivityMetrics().single { it.activityId == todayRun.id }
        assertEquals(before.anchorsHash, after.anchorsHash, "no full recompute hides the bug")
        assertTrue(after.load != before.load, "load is recomputed")
        assertTrue(after.vdot!! < before.vdot!!, "VDOT is recomputed")
        assertEquals(after.load, env.db.metricsDao().allDailyLoads().single { it.date == today.toString() }.load)
    }

    @Test
    fun aRunDeletedOnGarminIsRemovedWithItsLoad() = runTest(UnconfinedTestDispatcher()) {
        // #1141: the sync only added and updated runs, so a deleted one kept its load for good.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
        val run = history[1]
        val day = env.db.activityDao().get(run.id)!!.localDate
        assertTrue(env.db.metricsDao().allDailyLoads().single { it.date == day }.load > 0)
        val before = env.db.activityDao().count()

        assertEquals(SyncOutcome.Success(0), env.syncer(FakeGarminClient(history - run, wellness)).sync())
        assertEquals(null, env.db.activityDao().get(run.id))
        assertEquals(before - 1, env.db.activityDao().count())
        assertTrue(env.db.metricsDao().activityMetricsFor(listOf(run.id)).isEmpty())
        assertEquals(0.0, env.db.metricsDao().allDailyLoads().singleOrNull { it.date == day }?.load ?: 0.0)
    }

    @Test
    fun aRunMissingFromTheListStaysUnlessGarminSaysItIsGone() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
        val run = history[1]
        val answers = listOf(
            org.stride.core.common.StrideResult.Ok(run),
            org.stride.core.common.StrideResult.Err(GarminError.Http(403)),
            org.stride.core.common.StrideResult.Err(GarminError.Server(500)),
            org.stride.core.common.StrideResult.Err(GarminError.Network("IOException")),
            org.stride.core.common.StrideResult.Err(GarminError.RateLimited(60)),
            org.stride.core.common.StrideResult.Err(GarminError.KeyInvalid),
            org.stride.core.common.StrideResult.Err(GarminError.KeyMissing),
            org.stride.core.common.StrideResult.Err(GarminError.Parse("not JSON"))
        )
        for (answer in answers) {
            val client = FakeGarminClient(history - run, wellness).apply { unlistedDetail = answer }
            assertIs<SyncOutcome.Success>(env.syncer(client).sync())
            assertTrue(env.db.activityDao().get(run.id) != null, "$answer")
        }
    }

    /** What the runner typed about a run goes with it, as when Health Connect deletes one; what stands on its own date stays. */
    @Test
    fun aRunDeletedOnGarminTakesWhatWasTypedAboutItAndNothingElse() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
        val gone = history[1]
        val kept = history[0]
        val day = env.db.activityDao().get(gone.id)!!.localDate
        for (id in listOf(gone.id, kept.id)) {
            env.db.raceDao().upsertOverride(RaceOverrideEntity(id, "confirmed", TYPED_AT))
            env.db.runFeelDao().upsert(RunFeelEntity(id, 5, "Fine", TYPED_AT))
        }
        env.db.strengthDao().insertLog(StrengthLogEntity(0, day, "a", 1_200, completed = true, feel = null, loggedAt = TYPED_AT))
        env.db.fuelDao().upsertLog(FuelLogEntity("log", day, 50.0, 30.0, 25.0, "good", null, gone.id, null, null))

        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history - gone, wellness)).sync())
        assertNull(env.db.activityDao().get(gone.id))
        assertEquals(listOf(kept.id), env.db.raceDao().allOverrides().map { it.activityId })
        assertEquals(listOf(kept.id), env.db.runFeelDao().all().map { it.activityId })
        assertEquals(listOf(day), env.db.strengthDao().allLogs().map { it.date }, "a strength session is its own")
        assertEquals(listOf("log"), env.db.fuelDao().observeLog().first().map { it.id }, "a fuel log outlives its run")
    }

    /** Only Garmin's own rows are looked up: a copy from Health Connect or a file is another record of the run. */
    @Test
    fun aRunFromHealthConnectOrAFileStaysWhenGarminDoesNotKnowIt() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val gone = history[1]
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
        // Not at the same time as a Garmin run: those are one run, and Garmin's copy wins.
        val others = DataSource.entries.filter { it != DataSource.GARMIN }.mapIndexed { i, source ->
            gone.copy(id = 9_000L + i, startEpochSec = gone.startEpochSec + (i + 2) * 7_200L, source = source)
        }
        env.db.activityDao().upsert(others.map { it.toEntity(ZoneOffset.UTC) })

        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history - gone, wellness)).sync())
        assertNull(env.db.activityDao().get(gone.id))
        others.forEach { assertNotNull(env.db.activityDao().get(it.id), "${it.source}") }
    }

    /** #918: a re-fetched day missing one Health endpoint's fields (it failed and was skipped) keeps the stored values. */
    @Test
    fun aFailedWellnessEndpointKeepsTheStoredValues() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val full = wellness.map { it.copy(steps = 9000, bodyBatteryHigh = 80, sleepSec = 27000, hrvLastNightMs = 60.0) }
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, full)).sync())

        // Next sync: daily summaries fail, so the recent days carry only sleep and HRV, with new values.
        val sleepOnly = full.map { DailyWellness(date = it.date, sleepSec = 25000, hrvLastNightMs = 55.0) }
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, sleepOnly)).sync())

        val day = env.db.wellnessDao().all().single { it.date == today.toString() }
        assertEquals(50, day.restingHr)
        assertEquals(9000, day.steps)
        assertEquals(80, day.bodyBatteryHigh)
        assertEquals(25000, day.sleepSec, "a value the fetch did return still replaces the stored one")
        assertEquals(55.0, day.hrvLastNightMs)
        assertEquals(7, env.db.wellnessDao().restingHrBetween(today.minusDays(6).toString(), today.toString()).size)
    }

    /** PLAN-062: a sync matches the saved plan after its recompute; the same sync again changes nothing; overrides hold. */
    @Test
    fun syncMatchesThePlanIdempotentlyAndKeepsOverrides() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.clock.instant = PLAN_CREATED_AT
        val plan = assertIs<org.stride.core.data.plan.PlanResult.Created>(
            env.plans.create(org.stride.core.data.plan.PlanRequest.build(8))
        ).plan
        env.clock.instant = AFTER_WEEK_ONE
        val runs = planRuns(plan, before = LocalDate.parse("2026-11-09"))

        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(runs, wellness)).sync())
        val first = env.db.planProgressDao().entries(plan.id)
        assertTrue(first.isNotEmpty() && first.all { it.activityId != null }, "every week-1 session is matched: $first")

        // The same data synced again, an hour later: nothing changes.
        env.clock.instant = AFTER_WEEK_ONE.plusSeconds(3_600)
        assertEquals(SyncOutcome.Success(0), env.syncer(FakeGarminClient(runs, wellness)).sync())
        assertEquals(first, env.db.planProgressDao().entries(plan.id))

        // A user override survives the next sync.
        val key = first.first().sessionKey
        env.progress.mark(key, org.stride.core.science.model.PlanProgressAction.SKIPPED)
        env.syncer(FakeGarminClient(runs, wellness)).sync()
        val after = env.db.planProgressDao().entries(plan.id).single { it.sessionKey == key }
        assertEquals("skipped", after.status)
        assertTrue(after.overridden)
        assertNull(after.activityId)
    }

    /** PLAN-063: the adaptation loop runs after progress is matched; when it throws, the sync still succeeds. */
    @Test
    fun syncRunsTheAdaptationLoopBestEffort() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.clock.instant = PLAN_CREATED_AT
        val plan = assertIs<org.stride.core.data.plan.PlanResult.Created>(
            env.plans.create(org.stride.core.data.plan.PlanRequest.build(8))
        ).plan
        env.clock.instant = AFTER_WEEK_ONE
        val runs = planRuns(plan, before = LocalDate.parse("2026-11-09"))

        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(runs, wellness)).sync())
        assertEquals("2026-11-09", env.plans.current()?.adaptation?.checkedOn, "the loop ran after the sync")

        var calls = 0
        val failing = org.stride.core.data.sync.GarminSyncer(
            FakeGarminClient(runs, wellness),
            env.holder,
            env.prefs,
            env.clock,
            env.status,
            env.recomputer,
            env.progress,
            {
                calls++
                error("adaptation broke")
            },
            env.lock,
            UnconfinedTestDispatcher(testScheduler)
        )
        assertEquals(SyncOutcome.Success(0), failing.sync())
        assertEquals(1, calls)
        assertEquals(plan, env.plans.current()?.plan)
    }

    @Test
    fun rejectedKeyStopsSyncAndFlagsConnectScreen() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history).apply {
            failActivitiesOnCall = 1
            failWith = GarminError.KeyInvalid
        }
        assertEquals(SyncOutcome.Stop(SyncFailure.KEY_INVALID), env.syncer(client).sync())
        assertTrue(env.prefs.current().garminKeyRejected)
        assertEquals(1, client.activityCalls.size)
        assertEquals(SyncProgress.Failed(SyncFailure.KEY_INVALID), env.status.progress.value)
    }

    /** AUD-032: the failure reason is persisted, so a fresh process (Idle status) still shows it; a success clears it. */
    @Test
    fun lastFailureSurvivesProcessDeathAndClearsOnSuccess() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history.take(2)).apply {
            failActivitiesOnCall = 1
            failWith = GarminError.KeyInvalid
        }
        env.syncer(client).sync()
        val persisted = env.prefs.current().lastSyncFailure
        assertEquals(SyncFailure.KEY_INVALID.name, persisted)
        // A new process starts with an in-memory Idle status; the persisted reason fills it in.
        assertEquals(SyncProgress.Failed(SyncFailure.KEY_INVALID), SyncProgress.Idle.orLastFailure(persisted))
        assertEquals(
            SyncProgress.Running(SyncPhase.CHECKING, 0, 1),
            SyncProgress.Running(SyncPhase.CHECKING, 0, 1).orLastFailure(persisted)
        )

        client.failActivitiesOnCall = null
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertNull(env.prefs.current().lastSyncFailure)
        assertEquals(SyncProgress.Idle, SyncProgress.Idle.orLastFailure(env.prefs.current().lastSyncFailure))
    }

    @Test
    fun runsWithoutStreamsRequestFitFilesAndSkipFailures() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history.take(3))
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())
        assertEquals(history.take(3).map { it.id }.toSet(), client.fitRequests.toSet())
    }

    /** MAP-010: a FIT file with GPS stores a route (with per-point time and distance); one without stores none. */
    @Test
    fun gpsRunsGetAStoredRouteAndTreadmillRunsNone() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val (gpsRun, treadmill) = history.take(2).map { it.id }
        val client = FakeGarminClient(history.take(2)).apply {
            fitFiles = mapOf(gpsRun to garminFit("gps-run-10min.fit"), treadmill to garminFit("easy-run-30min.fit"))
        }
        assertIs<SyncOutcome.Success>(env.syncer(client).sync())

        val route = assertNotNull(env.db.routeDao().get(gpsRun)).toModel()
        val points = assertNotNull(Polyline.route(route.polyline)).points
        assertTrue(points.size in 2..Polyline.ROUTE_MAX_POINTS)
        assertEquals(points.size, route.size)
        assertEquals(0.0, route.timeSec!!.first())
        assertEquals(599.0, route.timeSec!!.last())
        val distance = assertNotNull(route.distanceM)
        assertEquals(0.0, distance.first())
        assertTrue(distance.toList().zipWithNext().all { (a, b) -> b >= a }, "cumulative distance never falls")
        assertNull(env.db.routeDao().get(treadmill), "no GPS, no route")

        // The detail flow carries it to the screen.
        assertEquals(route, ActivityRepository(env.holder).observeDetail(gpsRun).first()?.route)
    }

    @Test
    fun demoModeNeverCallsGarmin() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.prefs.setDemoMode(true)
        val client = FakeGarminClient(history)
        assertEquals(SyncOutcome.Success(0), env.syncer(client).sync())
        assertTrue(client.activityCalls.isEmpty())
    }

    /** AUD-026: an unexpected exception (not a typed Garmin error) still settles the status. */
    @Test
    fun unexpectedExceptionEndsInFailedWithReason() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history).apply { throwOnActivities = java.util.zip.ZipException("bad zip") }
        assertEquals(SyncOutcome.Retry(SyncFailure.UNEXPECTED), env.syncer(client).sync())
        assertEquals(SyncProgress.Failed(SyncFailure.UNEXPECTED), env.status.progress.value)
        // The next sync is not blocked by the failed one.
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
    }

    /** AUD-026: the daily job and "sync now" never interleave. */
    @Test
    fun concurrentSyncsRunSequentially() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val gate = CompletableDeferred<Unit>()
        val client = FakeGarminClient(history.take(5), wellness).apply { this.gate = gate }
        val first = async { env.syncer(client).sync() }
        client.entered.await()
        val second = async { env.syncer(client).sync() }
        // The first sync is parked inside Garmin; the second waits on the lock without calling Garmin.
        assertEquals(1, client.activityCalls.size)
        gate.complete(Unit)
        assertIs<SyncOutcome.Success>(first.await())
        assertIs<SyncOutcome.Success>(second.await())
        assertEquals(1, client.maxInFlight)
        assertTrue(client.activityCalls.size > 1)
    }

    /** AUD-026: a cancelled sync (worker stopped) leaves Idle, not a spinner stuck on Running. */
    @Test
    fun cancelledSyncSettlesToIdle() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(history, wellness).apply { gate = CompletableDeferred() }
        val job = launch { env.syncer(client).sync() }
        client.entered.await()
        assertIs<SyncProgress.Running>(env.status.progress.value)
        job.cancel()
        job.join()
        assertEquals(SyncProgress.Idle, env.status.progress.value)
        // The lock was released: a fresh sync runs.
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(history, wellness)).sync())
    }

    /**
     * #917: a sync cancelled during the FIT downloads (worker stopped, network dropped) had stored a run's streams but
     * not recomputed it, and the next sync skipped it: it kept summary-level metrics and no stream best efforts.
     */
    @Test
    fun aSyncCancelledDuringFitDownloadsStillComputesTheStreamsItStored() = runTest(UnconfinedTestDispatcher()) {
        val runs = history.take(2)
        val fits = runs.associate { it.id to garminFit("easy-run-30min.fit") }
        suspend fun syncedCleanly(fitFiles: Map<Long, ByteArray>): TestEnv {
            val dir = java.io.File(tmp.root, "clean${fitFiles.size}").apply { mkdirs() }
            val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), dir)
            assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(runs, wellness).apply { this.fitFiles = fitFiles }).sync())
            return env
        }
        val summaryOnly = syncedCleanly(emptyMap())
        val clean = syncedCleanly(fits)

        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val client = FakeGarminClient(runs, wellness).apply { fitFiles = fits }
        val secondFit = CompletableDeferred<Unit>()
        val stalling = object : org.stride.core.garmin.GarminClient by client {
            override suspend fun fitFile(activityId: Long): org.stride.core.garmin.GarminResult<ByteArray> {
                if (client.fitRequests.size == 1) {
                    secondFit.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
                return client.fitFile(activityId)
            }
        }
        val job = launch { env.syncer(stalling).sync() }
        secondFit.await()
        job.cancel()
        job.join()
        val stored = client.fitRequests.single()
        assertTrue(env.db.activityDao().get(stored)!!.hasStreams, "the first FIT file was stored before the cancel")

        // The next sync completes; the run whose streams the cancelled one stored has the same metrics as a clean sync.
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(runs, wellness).apply { fitFiles = fits }).sync())
        suspend fun TestEnv.metrics() = db.metricsDao().activityMetricsFor(listOf(stored)).single()
        suspend fun TestEnv.efforts() = db.bestEffortDao().all().filter { it.activityId == stored }.toSet()
        assertTrue(summaryOnly.metrics() != clean.metrics(), "streams refine the summary-level metrics")
        assertEquals(clean.metrics(), env.metrics())
        assertEquals(clean.efforts(), env.efforts())
    }

    @Test
    fun anUnreadableFitFileIsNotDownloadedOnEverySync() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val (broken, good) = history.filter { it.sport.isRun }.take(2)
        val client = FakeGarminClient(listOf(broken, good), wellness).apply {
            fitFiles = mapOf(broken.id to ByteArray(64) { 7 }, good.id to garminFit("easy-run-30min.fit"))
        }
        repeat(5) { assertIs<SyncOutcome.Success>(env.syncer(client).sync()) }
        assertEquals(GarminSyncer.MAX_UNREADABLE_FIT_TRIES, client.fitRequests.count { it == broken.id })
        assertEquals(1, client.fitRequests.count { it == good.id })
        assertNotNull(env.db.metricsDao().activityMetricsFor(listOf(broken.id)).singleOrNull(), "summary metrics still work")

        // Clearing the synced data starts over.
        env.prefs.clearUnreadableFits()
        env.syncer(client).sync()
        assertEquals(GarminSyncer.MAX_UNREADABLE_FIT_TRIES + 1, client.fitRequests.count { it == broken.id })
    }

    /** AUD-029: a run recorded in another time zone keeps its local date, whatever the phone's zone. */
    @Test
    fun runAbroadKeepsItsLocalDate() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        // 07:00 on 31 Oct in Tokyo is 22:00 on 30 Oct UTC; the phone (clock) is in UTC.
        val tokyo = history.first().copy(
            id = 42,
            startEpochSec = java.time.Instant.parse("2026-10-30T22:00:00Z").epochSecond,
            timeZone = "+09:00"
        )
        env.syncer(FakeGarminClient(listOf(tokyo), wellness)).sync()
        assertEquals("2026-10-31", env.db.activityDao().get(42)!!.localDate)
    }

    /** A committed FIT fixture from core:garmin's tests (synthetic, no personal data). */
    private fun garminFit(name: String): ByteArray = java.io.File("../garmin/src/test/resources/fit/$name").readBytes()
}
