package org.stride.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Velocity
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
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
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.data.healthconnect.HealthSyncOutcome
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncOutcome
import org.stride.core.data.sync.SyncProgress
import org.stride.core.database.entity.FuelLogEntity
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.database.entity.RunFeelEntity
import org.stride.core.database.entity.RunShoeEntity
import org.stride.core.datastore.HealthConnectCursor
import org.stride.core.datastore.HealthConnectData
import org.stride.core.datastore.UserPreferences
import org.stride.core.garmin.GarminError
import org.stride.core.model.Activity
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.shared.health.HealthImport

/** The Health Connect read (INTEG-015) end to end over a fake `HealthConnectClient` and an in-memory database. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HealthConnectSyncerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val utc = ZoneOffset.UTC

    // Now is 2026-11-01T07:00Z.
    private val monday = Instant.parse("2026-10-26T06:00:00Z")
    private val run = HealthImport.activityId("run-1")

    private fun test(block: suspend TestScope.(TestEnv, FakeHealthConnectClient) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.prefs.setHealthConnectEnabled(true)
        block(env, env.health.client)
    }

    private fun session(
        id: String,
        start: Instant = monday,
        origin: String = "watch.app",
        type: Int = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        title: String? = null
    ) = ExerciseSessionRecord(
        startTime = start,
        startZoneOffset = utc,
        endTime = start.plusSeconds(1800),
        endZoneOffset = utc,
        metadata = healthMetadata(id, origin),
        exerciseType = type,
        title = title
    )

    private fun distance(id: String, metres: Double = 5_000.0, start: Instant = monday, origin: String = "watch.app") =
        DistanceRecord(start, utc, start.plusSeconds(1800), utc, Length.meters(metres), healthMetadata(id, origin))

    private fun heartRate(id: String, bpm: Long = 150, start: Instant = monday, origin: String = "watch.app") = HeartRateRecord(
        startTime = start,
        startZoneOffset = utc,
        endTime = start.plusSeconds(1800),
        endZoneOffset = utc,
        samples = (0..1800L step 60).map { HeartRateRecord.Sample(start.plusSeconds(it), bpm) },
        metadata = healthMetadata(id, origin)
    )

    private fun FakeHealthConnectClient.putRun(start: Instant = monday) =
        put(session("run-1", start), distance("d-1", start = start), heartRate("hr-1", start = start))

    private fun restingHr(id: String, date: String, bpm: Long) =
        RestingHeartRateRecord(Instant.parse("${date}T05:00:00Z"), utc, bpm, healthMetadata(id))

    private fun hrv(id: String, date: String, ms: Double) =
        HeartRateVariabilityRmssdRecord(Instant.parse("${date}T03:00:00Z"), utc, ms, healthMetadata(id))

    private fun sleep(id: String, date: String, hours: Long): SleepSessionRecord {
        val end = Instant.parse("${date}T06:00:00Z")
        return SleepSessionRecord(end.minus(Duration.ofHours(hours)), utc, end, utc, healthMetadata(id))
    }

    private fun garminRun(start: Instant = monday, metres: Double = 5_050.0) = Activity(
        id = 77,
        name = "Garmin run",
        sport = SportType.RUN,
        startEpochSec = start.epochSecond + 20,
        timeZone = "UTC",
        durationSec = 1790.0,
        movingTimeSec = 1780.0,
        distanceM = metres,
        elevationGainM = 20.0,
        avgHr = 149.0,
        maxHr = 165.0,
        avgSpeedMps = 2.8,
        maxSpeedMps = 3.4,
        avgCadenceSpm = 170.0,
        calories = 300.0,
        source = DataSource.GARMIN
    )

    private suspend fun TestEnv.runs() = db.activityDao().allChronological()

    private suspend fun TestEnv.day(date: String) = db.wellnessDao().between(date, date).singleOrNull()

    private suspend fun TestEnv.read() = assertIs<HealthSyncOutcome.Success>(healthSyncer.sync())

    // Strength (RVP)

    @Test
    fun strengthSessionsAreRecordedAndAreNoRuns() = test { env, client ->
        val recent = Instant.parse("2026-10-30T18:00:00Z")
        client.put(
            session("gym-1", recent, type = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING),
            session("old-gym", Instant.parse("2026-10-05T18:00:00Z"), type = ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING),
            session("yoga", recent, type = ExerciseSessionRecord.EXERCISE_TYPE_YOGA)
        )
        env.read()
        val recorded = env.db.strengthDao().observeRecordedSince("2026-01-01").first()
        assertEquals(listOf("gym-1"), recorded.map { it.recordId }, "this week and last week only")
        assertEquals("2026-10-30" to 1800, recorded.single().let { it.date to it.durationSec })
        // As activities they count towards total load, as strength; yoga is no strength session.
        assertEquals("STRENGTH", env.runs().single { it.id == HealthImport.activityId("gym-1") }.sport)
        assertTrue(env.runs().none { it.sport == "RUN" })

        client.delete("gym-1")
        env.read()
        assertTrue(env.db.strengthDao().observeRecordedSince("2026-01-01").first().isEmpty())
    }

    // Turned off, demo mode, availability

    @Test
    fun nothingIsReadWhileItIsOff() = test { env, client ->
        env.prefs.setHealthConnectEnabled(false)
        client.putRun()
        assertEquals(HealthSyncOutcome.Off, env.healthSyncer.sync())
        assertTrue(client.reads.isEmpty() && client.tokenRequests.isEmpty())
        assertTrue(env.runs().isEmpty())
    }

    @Test
    fun demoModeNeverReadsOrWritesHealthData() = test { env, client ->
        client.putRun()
        env.prefs.setDemoMode(true)
        assertEquals(HealthSyncOutcome.Off, env.healthSyncer.sync())
        assertTrue(client.reads.isEmpty() && client.tokenRequests.isEmpty() && client.changesCalls == 0)
    }

    @Test
    fun enteringDemoModeMidReadStopsBeforeAnythingIsStored() = test { env, client ->
        client.putRun()
        client.onRead = { if (it == HeartRateRecord::class) env.holder.switchTo(true) }
        assertEquals(HealthSyncOutcome.Off, env.healthSyncer.sync())
        assertTrue(env.runs().isEmpty(), "the demo database has no real run")
        assertNull(env.prefs.healthConnectCursor(HealthConnectData.RUNS).token)
    }

    @Test
    fun aMissingOrOutdatedHealthConnectIsReportedAndNotRetried() = test { env, client ->
        env.health.availability = HealthConnectAvailability.UPDATE_REQUIRED
        assertEquals(HealthSyncOutcome.Failed(HealthConnectFailure.UPDATE_REQUIRED), env.healthSyncer.sync())
        assertEquals("UPDATE_REQUIRED", env.prefs.current().healthConnectFailure)
        env.health.availability = HealthConnectAvailability.UNAVAILABLE
        assertEquals(HealthSyncOutcome.Failed(HealthConnectFailure.UNAVAILABLE), env.healthSyncer.sync())
        assertTrue(client.reads.isEmpty())
    }

    // Runs

    @Test
    fun aRunIsStoredWithItsStreamsAndTheSameMetricsAGarminRunGets() = test { env, client ->
        client.putRun()
        client.put(session("golf", monday.plusSeconds(7200), type = ExerciseSessionRecord.EXERCISE_TYPE_GOLF))
        assertEquals(1, env.read().newRuns)
        val stored = env.runs().single()
        assertEquals(run, stored.id)
        assertEquals("HEALTH_CONNECT", stored.source)
        assertEquals(5_000.0, stored.distanceM)
        assertEquals(150.0, stored.avgHr)
        assertTrue(stored.hasStreams)
        assertNotNull(env.db.streamDao().get(run)?.distanceM)
        val metrics = env.db.metricsDao().allActivityMetrics().single()
        assertTrue(metrics.load > 0)
        assertEquals("2026-11-01", env.db.metricsDao().allDailyLoads().last().date)
        assertEquals(SyncProgress.Idle, env.status.progress.value)
        assertNotNull(env.prefs.current().healthConnectLastSyncEpochSec)
        assertNull(env.db.syncStateDao().get(), "the Garmin import progress is not started")
    }

    @Test
    fun aSecondSyncReadsOnlyTheChangesAndAddsNoDuplicates() = test { env, client ->
        client.putRun()
        client.put(sleep("s", "2026-10-31", 7))
        env.read()
        val first = env.runs()
        client.reads.clear()
        assertEquals(0, env.read().newRuns)
        assertEquals(first, env.runs())
        assertEquals(2, client.tokenRequests.size, "one token for runs and one for wellness, both from the first read")
        assertFalse(client.reads.any { it.first == HeartRateRecord::class || it.first == SleepSessionRecord::class })
        // Only yesterday's and today's runs are looked at again, and the strength days of the last two weeks (RVP).
        assertEquals(
            listOf(Instant.parse("2026-10-31T00:00:00Z"), Instant.parse("2026-10-19T00:00:00Z")),
            client.reads.map { it.second }
        )
    }

    @Test
    fun aNewRunAndAnEditedRunComeFromTheChangesToken() = test { env, client ->
        client.putRun()
        env.read()
        val later = monday.plus(Duration.ofDays(2))
        client.put(session("run-2", later), distance("d-2", 8_000.0, later))
        client.put(session("run-1", title = "Renamed"))
        assertEquals(1, env.read().newRuns)
        assertEquals(listOf("Renamed", "Run"), env.runs().map { it.name })
        assertEquals(listOf(5_000.0, 8_000.0), env.runs().map { it.distanceM })
    }

    @Test
    fun aDeletedRunIsRemovedAndTheLoadIsWorkedOutAgain() = test { env, client ->
        client.putRun()
        env.read()
        env.db.raceDao().upsertOverride(RaceOverrideEntity(run, "confirmed", "2026-10-27T08:00:00Z"))
        env.db.runFeelDao().upsert(RunFeelEntity(run, 5, "Fine", "2026-10-27T08:00:00Z"))
        client.delete("run-1")
        env.read()
        assertTrue(env.runs().isEmpty())
        assertTrue(env.db.metricsDao().allActivityMetrics().isEmpty())
        assertTrue(env.db.metricsDao().allDailyLoads().all { it.load == 0.0 })
        assertTrue(env.db.raceDao().allOverrides().isEmpty())
        assertTrue(env.db.runFeelDao().all().isEmpty(), "how it felt goes with the run")
    }

    @Test
    fun aRunChangedToAnotherSportFollowsAndToAnUnreadSportIsRemoved() = test { env, client ->
        client.putRun()
        env.read()
        client.put(session("run-1", type = ExerciseSessionRecord.EXERCISE_TYPE_HIKING))
        env.read()
        assertEquals("HIKE", env.runs().single().sport)
        client.put(session("run-1", type = ExerciseSessionRecord.EXERCISE_TYPE_GOLF))
        env.read()
        assertTrue(env.runs().isEmpty())
    }

    @Test
    fun otherSportsAreReadForTotalLoadOnly() = test { env, client ->
        val types = mapOf(
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING to "WALK",
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING to "HIKE",
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING to "CYCLE",
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL to "SWIM",
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING to "STRENGTH",
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA to "OTHER"
        )
        types.keys.forEachIndexed { i, type ->
            val start = monday.plus(Duration.ofHours(2L * i))
            client.put(session("s$i", start, type = type), heartRate("hr$i", bpm = 120, start = start))
        }
        client.put(session("golf", monday.minus(Duration.ofDays(1)), type = ExerciseSessionRecord.EXERCISE_TYPE_GOLF))
        assertEquals(0, env.read().newRuns, "only runs are counted as new runs")
        assertEquals(types.values.toList(), env.runs().map { it.sport })
        assertEquals("Yoga", env.runs().last().name)
        val load = assertNotNull(env.insights().today().load)
        assertTrue(load.total7 > 0)
        assertEquals(0.0, load.running7)
    }

    @Test
    fun aSessionGarminAlsoRecordedIsStoredOnceInEitherOrder() = test { env, client ->
        // The phone's walk starts 10 minutes into Garmin's hike and has another name for the sport.
        val hike = garminRun(monday).copy(id = 78, name = "Garmin hike", sport = SportType.HIKE, durationSec = 3600.0)
        client.put(session("walk", monday.plusSeconds(600), type = ExerciseSessionRecord.EXERCISE_TYPE_WALKING))
        env.read()
        assertEquals("WALK", env.runs().single().sport)
        env.syncer(FakeGarminClient(listOf(hike))).sync()
        assertEquals(listOf(78L), env.runs().map { it.id })
        env.prefs.setHealthConnectCursor(HealthConnectData.RUNS, HealthConnectCursor())
        env.read()
        assertEquals(listOf(78L), env.runs().map { it.id })
    }

    @Test
    fun aWalkRecordedDuringARunIsLeftOut() = test { env, client ->
        client.put(session("phone-walk", monday.plusSeconds(300), "phone.app", ExerciseSessionRecord.EXERCISE_TYPE_WALKING))
        env.read()
        client.putRun()
        env.read()
        assertEquals(listOf(run), env.runs().map { it.id })
    }

    @Test
    fun anUpdateReadsTheWindowOnceMoreForTheOtherSports() = test { env, client ->
        client.putRun()
        client.put(session("ride", monday.plus(Duration.ofDays(1)), type = ExerciseSessionRecord.EXERCISE_TYPE_BIKING))
        env.read()
        val cursor = env.prefs.healthConnectCursor(HealthConnectData.RUNS)
        // As a version that read only runs left it: no ride, and a scope without the marker.
        env.db.activityDao().delete(HealthImport.activityId("ride"))
        env.prefs.setHealthConnectCursor(HealthConnectData.RUNS, cursor.copy(scope = cursor.scope?.substringBefore('+')))
        env.read()
        assertEquals(listOf("RUN", "CYCLE"), env.runs().map { it.sport })
        assertEquals(cursor.scope, env.prefs.healthConnectCursor(HealthConnectData.RUNS).scope)
    }

    @Test
    fun anExpiredTokenReadsTheWindowAgainWithoutDuplicatesAndFindsDeletions() = test { env, client ->
        client.putRun()
        val later = monday.plus(Duration.ofDays(2))
        client.put(session("run-2", later), distance("d-2", 8_000.0, later))
        client.put(sleep("s", "2026-10-31", 7))
        env.read()
        val kept = env.runs().first()
        client.delete("run-2")
        client.delete("s")
        client.expireTokens()
        assertEquals(0, env.read().newRuns)
        assertEquals(listOf(kept), env.runs())
        assertNull(env.day("2026-10-31"))
        assertEquals(4, client.tokenRequests.size, "new tokens")
        // And the new tokens work.
        client.put(session("run-3", later))
        assertEquals(1, env.read().newRuns)
    }

    @Test
    fun heartRateWrittenAfterTheRunIsPickedUp() = test { env, client ->
        val today = Instant.parse("2026-11-01T06:00:00Z")
        client.put(session("run-1", today), distance("d-1", start = today))
        env.read()
        assertNull(env.runs().single().avgHr)
        client.put(heartRate("hr-1", start = today))
        env.read()
        assertEquals(150.0, env.runs().single().avgHr)
    }

    @Test
    fun aRunTwoAppsWroteIsStoredOnceWithTheRicherRecord() = test { env, client ->
        // The phone app wrote first and has no heart rate.
        val phone = monday.plusSeconds(15)
        client.put(session("phone", phone, "phone.app"), distance("d-phone", 4_950.0, phone, "phone.app"))
        env.read()
        val phoneId = HealthImport.activityId("phone")
        env.db.raceDao().upsertOverride(RaceOverrideEntity(phoneId, "confirmed", "2026-10-27T08:00:00Z"))
        env.db.runFeelDao().upsert(RunFeelEntity(phoneId, 7, null, "2026-10-27T08:00:00Z"))
        env.db.shoeDao().upsertPicks(listOf(RunShoeEntity(phoneId, "pair")))
        env.db.fuelDao().upsertLog(FuelLogEntity("f", "2026-10-26", 30.0, 20.0, 20.0, "good", null, phoneId, null, null))
        client.putRun()
        client.put(heartRateSpeed("speed-1"))
        assertEquals(0, env.read().newRuns, "it was already there")
        assertEquals(listOf(run), env.runs().map { it.id })
        assertEquals(listOf(run), env.db.raceDao().allOverrides().map { it.activityId }, "the user's answer moves over")
        assertEquals(listOf(run to 7), env.db.runFeelDao().all().map { it.activityId to it.effort }, "and so does how it felt")
        assertEquals(run, env.db.fuelDao().observeLog().first().single().activityId, "and what was taken on it")

        // Both again, as after an expired token: still the same one.
        client.expireTokens()
        env.read()
        assertEquals(listOf(run), env.runs().map { it.id })

        // The kept one is deleted: the other app's record takes its place, with everything the runner entered.
        client.delete("run-1")
        assertEquals(0, env.read().newRuns, "it is the same run")
        assertEquals(listOf(phoneId), env.runs().map { it.id })
        env.assertEntered(phoneId)
    }

    /** As above when the deletion is only found by reading the whole window again. */
    @Test
    fun whatTheRunnerEnteredMovesToTheOtherRecordAfterAnExpiredTokenToo() = test { env, client ->
        val phone = monday.plusSeconds(15)
        client.put(session("phone", phone, "phone.app"), distance("d-phone", 4_950.0, phone, "phone.app"))
        client.putRun()
        client.put(heartRateSpeed("speed-1"))
        env.read()
        assertEquals(listOf(run), env.runs().map { it.id })
        env.db.raceDao().upsertOverride(RaceOverrideEntity(run, "confirmed", "2026-10-27T08:00:00Z"))
        env.db.runFeelDao().upsert(RunFeelEntity(run, 7, null, "2026-10-27T08:00:00Z"))
        env.db.shoeDao().upsertPicks(listOf(RunShoeEntity(run, "pair")))
        env.db.fuelDao().upsertLog(FuelLogEntity("f", "2026-10-26", 30.0, 20.0, 20.0, "good", null, run, null, null))

        client.delete("run-1")
        client.expireTokens()
        env.read()
        val phoneId = HealthImport.activityId("phone")
        assertEquals(listOf(phoneId), env.runs().map { it.id })
        env.assertEntered(phoneId)
    }

    /** The race answer, how it felt, the shoe and the fuel log belong to [id]. */
    private suspend fun TestEnv.assertEntered(id: Long) {
        assertEquals(listOf(id), db.raceDao().allOverrides().map { it.activityId })
        assertEquals(listOf(id to 7), db.runFeelDao().all().map { it.activityId to it.effort })
        assertEquals(listOf(id to "pair"), db.shoeDao().picks().map { it.activityId to it.shoeId })
        assertEquals(id, db.fuelDao().observeLog().first().single().activityId)
    }

    private fun heartRateSpeed(id: String) = SpeedRecord(
        startTime = monday,
        startZoneOffset = utc,
        endTime = monday.plusSeconds(1800),
        endZoneOffset = utc,
        samples = listOf(SpeedRecord.Sample(monday, Velocity.metersPerSecond(2.8))),
        metadata = healthMetadata(id)
    )

    // Garmin

    @Test
    fun garminReplacesARunHealthConnectBroughtFirst() = test { env, client ->
        client.putRun()
        client.put(session("other", monday.plus(Duration.ofDays(1))))
        env.read()
        env.db.raceDao().upsertOverride(RaceOverrideEntity(run, "rejected", "2026-10-27T08:00:00Z"))
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(listOf(garminRun()))).sync())
        assertEquals(listOf(77L, HealthImport.activityId("other")), env.runs().map { it.id })
        assertEquals(listOf(77L), env.db.raceDao().allOverrides().map { it.activityId })
        // Its day counts one run's load, not two.
        val loads = env.db.metricsDao().allActivityMetrics().associate { it.activityId to it.load }
        assertEquals(loads[77L], env.db.metricsDao().allDailyLoads().single { it.date == "2026-10-26" }.load)
        env.read()
        assertEquals(2, env.runs().size)
    }

    @Test
    fun aRunGarminAlreadyHasIsNotStoredAgain() = test { env, client ->
        assertIs<SyncOutcome.Success>(env.syncer(FakeGarminClient(listOf(garminRun()))).sync())
        client.putRun()
        assertEquals(0, env.read().newRuns)
        assertEquals(listOf(77L), env.runs().map { it.id })
        assertFalse(client.reads.any { it.first == HeartRateRecord::class }, "no need to read the rest of it")
        client.expireTokens()
        env.read()
        assertEquals(listOf(77L), env.runs().map { it.id })
    }

    @Test
    fun theGarminSyncIgnoresHealthConnectRunsForItsOwnBookkeeping() = test { env, client ->
        client.putRun(Instant.parse("2026-10-31T06:00:00Z"))
        env.read()
        val garmin = FakeGarminClient(listOf(garminRun()))
        assertIs<SyncOutcome.Success>(env.syncer(garmin).sync())
        assertEquals(listOf(77L), garmin.fitRequests, "no FIT file is asked for with a Health Connect id")
        assertEquals(2, env.runs().size)
    }

    @Test
    fun aFailingSyncNeverStopsTheOther() = test { env, client ->
        client.putRun()
        env.secrets.saveGarminKey("key", null)
        val broken = FakeGarminClient(emptyList()).apply {
            failActivitiesOnCall = 1
            failWith = GarminError.KeyInvalid
        }
        env.sources(broken).all()
        assertEquals(1, env.runs().size)
        assertEquals(SyncProgress.Failed(SyncFailure.KEY_INVALID), env.status.progress.value, "the Garmin failure still shows")
        assertNull(env.prefs.current().healthConnectFailure)

        client.onRead = { throw IOException("busy") }
        env.sources(FakeGarminClient(listOf(garminRun()))).all()
        assertEquals("UNEXPECTED", env.prefs.current().healthConnectFailure)
        assertEquals(listOf(77L), env.runs().map { it.id })
        assertIs<SyncProgress.Succeeded>(env.status.progress.value)
        assertNull(env.prefs.current().lastSyncFailure)
    }

    /** Settings that cannot be read until [readable]. */
    private class UnreadStore : DataStore<Preferences> {
        var readable = false
        var writes = 0
        private val stored = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow {
            if (!readable) throw IOException("preferences unreadable")
            emitAll(stored)
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            writes++
            return transform(stored.value).also { stored.value = it }
        }
    }

    @Test
    fun unreadableSettingsSkipBothSourcesAndWriteNothing() = test { env, client ->
        client.putRun()
        env.secrets.saveGarminKey("key", null)
        val garmin = FakeGarminClient(listOf(garminRun()))
        val store = UnreadStore()
        val unread = UserPreferences(store)

        env.sources(garmin, unread).all()
        assertIs<SyncOutcome.Retry>(env.sources(garmin, unread).garmin(), "WorkManager tries again later")
        assertTrue(garmin.activityCalls.isEmpty() && env.runs().isEmpty())
        assertEquals(SyncProgress.Idle, env.status.progress.value)
        assertEquals(0, store.writes)

        store.readable = true
        unread.setHealthConnectEnabled(true)
        env.sources(garmin, unread).all()
        assertTrue(env.runs().isNotEmpty(), "the next run syncs again")
    }

    @Test
    fun withoutAGarminKeyOnlyHealthConnectIsRead() = test { env, client ->
        client.putRun()
        val garmin = FakeGarminClient(listOf(garminRun()))
        env.sources(garmin).all()
        assertTrue(garmin.activityCalls.isEmpty())
        assertEquals(1, env.runs().size)
        assertNull(env.prefs.current().lastSyncFailure)
        assertNull(env.db.syncStateDao().get())
    }

    // Failures

    @Test
    fun aReadThatFailsPartwayKeepsAndComputesWhatItStoredAndCarriesOn() = test { env, client ->
        client.putRun()
        val older = monday.minus(Duration.ofDays(3))
        client.put(session("run-0", older), distance("d-0", start = older))
        var sessions = 0
        client.onRead = { if (it == DistanceRecord::class && ++sessions == 2) throw IOException("busy") }
        assertEquals(HealthSyncOutcome.Failed(HealthConnectFailure.UNEXPECTED), env.healthSyncer.sync())
        assertEquals(listOf(run), env.runs().map { it.id })
        assertEquals(1, env.db.metricsDao().allActivityMetrics().size)
        assertNull(env.prefs.healthConnectCursor(HealthConnectData.RUNS).token, "nothing is skipped next time")

        client.onRead = {}
        assertEquals(1, env.read().newRuns)
        assertEquals(2, env.runs().size)
        assertNull(env.prefs.current().healthConnectFailure)
    }

    // Permissions

    @Test
    fun withoutAnyPermissionItSaysSo() = test { env, client ->
        client.granted.clear()
        assertEquals(HealthSyncOutcome.Failed(HealthConnectFailure.NO_PERMISSION), env.healthSyncer.sync())
        assertTrue(client.reads.isEmpty())
    }

    @Test
    fun aDeniedPermissionOnlyLeavesThatPartOut() = test { env, client ->
        client.granted -= setOf(HealthConnectPermission.HEART_RATE, HealthConnectPermission.SPEED, HealthConnectPermission.SLEEP)
        client.putRun()
        client.put(sleep("s", "2026-10-31", 7), restingHr("r", "2026-10-31", 48))
        env.read()
        val stored = env.runs().single()
        assertEquals(5_000.0, stored.distanceM)
        assertNull(stored.avgHr)
        val day = env.day("2026-10-31")!!
        assertEquals(48, day.restingHr)
        assertNull(day.sleepSec)
        val asked = client.tokenRequests.flatten() + client.reads.map { it.first }
        assertTrue(asked.none { it == HeartRateRecord::class || it == SpeedRecord::class || it == SleepSessionRecord::class })

        // Allowed later: what is stored is filled in, once.
        client.granted += setOf(HealthConnectPermission.HEART_RATE, HealthConnectPermission.SLEEP)
        env.read()
        assertEquals(150.0, env.runs().single().avgHr)
        assertEquals(7 * 3600, env.day("2026-10-31")!!.sleepSec)
    }

    @Test
    fun withoutRunsTheHealthDataIsStillRead() = test { env, client ->
        client.granted -= HealthConnectPermission.RUNS
        client.putRun()
        client.put(restingHr("r", "2026-10-31", 48))
        env.read()
        assertTrue(env.runs().isEmpty())
        assertEquals(48, env.day("2026-10-31")!!.restingHr)
    }

    @Test
    fun aRevokedPermissionKeepsWhatWasRead() = test { env, client ->
        val yesterday = Instant.parse("2026-10-31T06:00:00Z")
        client.putRun(yesterday)
        client.put(restingHr("r", "2026-10-31", 48), sleep("s", "2026-10-31", 7))
        env.read()
        val stored = env.runs()
        client.granted -= setOf(HealthConnectPermission.SLEEP, HealthConnectPermission.HEART_RATE, HealthConnectPermission.DISTANCE)
        // Once for the new permissions, once more because recent runs are always read again.
        repeat(2) { env.read() }
        assertEquals(7 * 3600, env.day("2026-10-31")!!.sleepSec)
        assertEquals(stored, env.runs(), "the run keeps its distance and heart rate")
        assertNotNull(env.db.streamDao().get(run)?.heartRate)
    }

    @Test
    fun withoutPastDataOnlyThirtyDaysAreAskedFor() = test { env, client ->
        client.granted -= HealthConnectPermission.HISTORY
        env.read()
        val floor = env.clock.now().minus(Duration.ofDays(30))
        assertTrue(client.reads.all { it.second!! >= floor }, "older reads are an error in Health Connect")
        client.reads.clear()
        client.granted += HealthConnectPermission.HISTORY
        env.read()
        assertEquals("2026-05-06", env.prefs.healthConnectCursor(HealthConnectData.RUNS).from, "the whole 180-day window")
    }

    @Test
    fun withoutBackgroundAccessItWaitsUntilStrideIsOpen() = test { env, client ->
        client.granted -= HealthConnectPermission.BACKGROUND
        client.putRun()
        env.health.foreground = false
        assertEquals(HealthSyncOutcome.NotNow, env.healthSyncer.sync())
        assertTrue(client.reads.isEmpty())
        assertNull(env.prefs.current().healthConnectFailure)
        env.health.foreground = true
        env.read()
        assertEquals(1, env.runs().size)
    }

    // Resting HR, HRV and sleep

    @Test
    fun wellnessFillsOnlyWhatGarminDoesNotHave() = test { env, client ->
        val garmin = FakeGarminClient(emptyList(), listOf(DailyWellness("2026-10-31", restingHr = 50, steps = 9_000)))
        env.syncer(garmin).sync()
        client.put(restingHr("r", "2026-10-31", 44), hrv("h", "2026-10-31", 62.0), sleep("s", "2026-10-31", 7))
        env.read()
        val day = env.day("2026-10-31")!!
        assertEquals(50, day.restingHr, "Garmin wins")
        assertEquals(62.0, day.hrvLastNightMs)
        assertEquals(7 * 3600, day.sleepSec)
        assertEquals(9_000, day.steps)
        assertEquals("hrv,sleep", day.healthConnectFields)
        // Another Garmin sync without those values keeps them.
        env.syncer(garmin).sync()
        assertEquals(day, env.day("2026-10-31"))
    }

    @Test
    fun garminTakesOverAValueHealthConnectBroughtFirst() = test { env, client ->
        client.put(restingHr("r", "2026-10-31", 44), sleep("s", "2026-10-31", 7))
        env.read()
        env.syncer(FakeGarminClient(emptyList(), listOf(DailyWellness("2026-10-31", restingHr = 50)))).sync()
        val day = env.day("2026-10-31")!!
        assertEquals(50, day.restingHr)
        assertEquals("sleep", day.healthConnectFields)
        // A later edit in Health Connect changes only its own value.
        client.put(restingHr("r", "2026-10-31", 40), sleep("s", "2026-10-31", 8))
        env.read()
        val edited = env.day("2026-10-31")!!
        assertEquals(50, edited.restingHr)
        assertEquals(8 * 3600, edited.sleepSec)
    }

    @Test
    fun deletedWellnessIsRemovedAndGarminsStays() = test { env, client ->
        env.syncer(FakeGarminClient(emptyList(), listOf(DailyWellness("2026-10-31", restingHr = 50)))).sync()
        client.put(sleep("s", "2026-10-31", 7), sleep("s2", "2026-10-30", 7))
        env.read()
        client.delete("s")
        client.delete("s2")
        env.read()
        val day = env.day("2026-10-31")!!
        assertEquals(50, day.restingHr)
        assertNull(day.sleepSec)
        assertNull(day.healthConnectFields)
        assertNull(env.day("2026-10-30"), "nothing else was stored for that day")
    }

    /** #1160: 04:00 in Berlin is still the evening before in New York, so the day's first reading lies before its midnight there. */
    @Test
    fun aFlightWestKeepsTheRestingHrOfTheDayBefore() = test { env, client ->
        fun reading(id: String, time: String, offset: String, bpm: Long) =
            RestingHeartRateRecord(Instant.parse(time), ZoneOffset.of(offset), bpm, healthMetadata(id))
        env.clock.zoneId = ZoneId.of("Europe/Berlin")
        client.put(reading("berlin", "2026-10-30T03:00:00Z", "+01:00", 44))
        env.read()
        assertEquals(44, env.day("2026-10-30")?.restingHr)

        env.clock.zoneId = ZoneId.of("America/New_York")
        client.put(reading("new-york", "2026-10-31T10:00:00Z", "-04:00", 46))
        env.read()
        assertEquals(46, env.day("2026-10-31")?.restingHr)
        assertEquals(44, env.day("2026-10-30")?.restingHr, "still in Health Connect, so still here")
    }

    @Test
    fun restingHrFromHealthConnectFeedsReadiness() = test { env, client ->
        assertNull(env.insights().today().readiness)
        (1..30L).forEach { back ->
            client.put(restingHr("r$back", LocalDate.parse("2026-11-01").minusDays(back).toString(), 48))
        }
        client.put(restingHr("today", "2026-11-01", 48))
        env.read()
        val rested = assertNotNull(env.insights().today().readiness).score
        client.put(restingHr("today", "2026-11-01", 62))
        env.read()
        assertTrue(assertNotNull(env.insights().today().readiness).score < rested, "a raised resting HR lowers it")
    }

    // Turning it off and on again, and the demo

    @Test
    fun turningItOffAndOnReadsEverythingAgainWithoutDuplicates() = test { env, client ->
        client.putRun()
        env.read()
        env.prefs.setHealthConnectEnabled(false)
        assertNull(env.prefs.healthConnectCursor(HealthConnectData.RUNS).token)
        client.delete("run-1")
        client.put(session("run-2", monday.plus(Duration.ofDays(1))))
        env.prefs.setHealthConnectEnabled(true)
        env.read()
        assertEquals(listOf(HealthImport.activityId("run-2")), env.runs().map { it.id })
    }

    @Test
    fun theDemoLeavesTheRealRunsAndTokenAlone() = test { env, client ->
        client.putRun()
        env.read()
        val cursor = env.prefs.healthConnectCursor(HealthConnectData.RUNS)
        assertNotNull(cursor.token)
        val demo = DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler))
        demo.enter()
        assertEquals(HealthSyncOutcome.Off, env.healthSyncer.sync())
        assertTrue(env.runs().none { it.source == "HEALTH_CONNECT" })
        assertEquals(cursor, env.prefs.healthConnectCursor(HealthConnectData.RUNS))
    }
}
