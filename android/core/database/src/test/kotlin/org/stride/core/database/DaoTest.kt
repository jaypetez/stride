package org.stride.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.database.entity.BestEffortEntity
import org.stride.core.database.entity.DailyLoadEntity
import org.stride.core.database.entity.FuelLogEntity
import org.stride.core.database.entity.FuelProductEntity
import org.stride.core.database.entity.FuelSettingsEntity
import org.stride.core.database.entity.RaceChecklistEntity
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.database.entity.RacePlanEntity
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.database.entity.RunFeelEntity
import org.stride.core.database.entity.RunShoeEntity
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.entity.ShoeDefaultEntity
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.entity.StrengthPreferencesEntity
import org.stride.core.database.entity.StrengthRecordedEntity
import org.stride.core.database.entity.SyncStateEntity
import org.stride.core.model.Activity
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.Lap
import org.stride.core.model.SportType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DaoTest {
    private lateinit var db: StrideDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), StrideDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun activity(id: Long, start: Long, name: String = "Run $id") = Activity(
        id = id,
        name = name,
        sport = SportType.RUN,
        startEpochSec = start,
        timeZone = "Europe/Berlin",
        durationSec = 3000.0,
        movingTimeSec = 2950.0,
        distanceM = 10_000.0,
        elevationGainM = 50.0,
        avgHr = 150.0,
        maxHr = 170.0,
        avgSpeedMps = 3.33,
        maxSpeedMps = 4.1,
        avgCadenceSpm = 172.0,
        calories = 600.0,
        source = DataSource.GARMIN
    )

    @Test
    fun activityUpsertIsIdempotentAndOrderedNewestFirst() = runTest {
        val dao = db.activityDao()
        dao.upsert(listOf(activity(1, 1_000), activity(2, 2_000)).map { it.toEntity() })
        dao.upsert(listOf(activity(1, 1_000, name = "Renamed")).map { it.toEntity() })
        val all = dao.observeAll().first()
        assertEquals(listOf(2L, 1L), all.map { it.id })
        assertEquals("Renamed", all.last().name)
        assertEquals(2, dao.count())
        assertEquals(activity(1, 1_000, "Renamed"), dao.get(1)!!.toModel())
    }

    /** RACE-016: race results are replaced wholesale, overrides survive it, and the PR ledger is replaced per activity. */
    @Test
    fun raceResultsOverridesAndBestEffortsRoundTrip() = runTest {
        db.activityDao().upsert(listOf(activity(1, 1_000), activity(2, 2_000)).map { it.toEntity() })
        val races = db.raceDao()
        fun result(id: Long, start: Long) = RaceResultEntity(
            activityId = id, date = "2026-11-0$id", startDate = "2026-11-0${id}T08:00:00Z", startEpochSec = start, name = "Race $id",
            sport = "RUN", distanceM = 5_000.0, movingTimeSec = 1_250.0, elapsedTimeSec = 1_260.0, vdot = 48.0, score = 0.95,
            isRace = true, reasons = "a\nb", detectedAt = "2026-11-09T00:00:00Z"
        )
        races.replaceResults(listOf(result(1, 1_000), result(2, 2_000)))
        assertEquals(listOf(2L, 1L), races.observeResults().first().map { it.activityId })
        races.upsertOverride(RaceOverrideEntity(1, "rejected", "2026-11-09T00:00:00Z"))
        races.replaceResults(listOf(result(1, 1_000)))
        assertEquals(listOf(1L), races.allResults().map { it.activityId })
        assertEquals(listOf("rejected"), races.allOverrides().map { it.verdict }, "a rescore never drops the user's verdict")
        races.deleteOverride(1)
        assertTrue(races.observeOverrides().first().isEmpty())

        val efforts = db.bestEffortDao()
        fun effort(id: Long, distance: String, time: Double) =
            BestEffortEntity(id, distance, 1_000.0, time, "Run $id", "2026-11-0$id", "2026-11-0${id}T08:00:00Z", 0.0)
        efforts.replaceFor(listOf(1, 2), listOf(effort(1, "1k", 240.0), effort(1, "5k", 1_250.0), effort(2, "1k", 230.0)))
        efforts.replaceFor(listOf(1), listOf(effort(1, "1k", 235.0)))
        assertEquals(setOf(1L to "1k", 2L to "1k"), efforts.all().map { it.activityId to it.distance }.toSet())
        assertEquals(235.0, efforts.observeAll().first().single { it.activityId == 1L }.timeSec)
    }

    @Test
    fun raceFlagRoundTrips() = runTest {
        val dao = db.activityDao()
        dao.upsert(listOf(activity(1, 1_000).copy(isRaceFlagged = true), activity(2, 2_000)).map { it.toEntity() })
        assertEquals(true, dao.get(1)!!.toModel().isRaceFlagged)
        assertEquals(false, dao.get(2)!!.toModel().isRaceFlagged)
    }

    @Test
    fun localDateUsesActivityTimeZone() {
        // 23:30 UTC on 31 Oct is 00:30 on 1 Nov in Berlin (CET, UTC+1).
        val late = activity(1, java.time.Instant.parse("2026-10-31T23:30:00Z").epochSecond)
        assertEquals("2026-11-01", late.toEntity().localDate)
        assertEquals("2026-10-31", late.copy(timeZone = null).toEntity().localDate)
    }

    @Test
    fun dateRangeFlowEmitsUpdates() = runTest {
        val dao = db.activityDao()
        dao.observeBetween("2026-11-01", "2026-11-07").test {
            assertEquals(emptyList(), awaitItem())
            dao.upsert(listOf(activity(5, java.time.Instant.parse("2026-11-03T07:00:00Z").epochSecond).toEntity()))
            assertEquals(listOf(5L), awaitItem().map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun lapsAndStreamsRoundTripAndCascadeOnActivityKey() = runTest {
        db.activityDao().upsert(listOf(activity(7, 1).toEntity()))
        val laps = (0 until 3).map { Lap(7, it, it * 300.0, 300.0, 1000.0, 150.0, 160.0, 3.3, 5.0, 172.0) }
        db.lapDao().replace(7, laps.map { it.toEntity() })
        db.lapDao().replace(7, laps.take(2).map { it.toEntity() })
        assertEquals(laps.take(2), db.lapDao().get(7).map { it.toModel() })

        val streams = ActivityStreams(
            activityId = 7,
            timeSec = doubleArrayOf(0.0, 1.0, 2.0),
            heartRate = doubleArrayOf(140.0, Double.NaN, 142.0),
            speedMps = doubleArrayOf(3.0, 3.25, 3.5)
        )
        db.streamDao().upsert(streams.toEntity())
        val back = db.streamDao().get(7)!!.toModel()
        assertContentEquals(streams.timeSec, back.timeSec)
        assertTrue(back.heartRate!![1].isNaN())
        assertEquals(142.0, back.heartRate!![2])
        assertNull(back.altitudeM)
    }

    /** MAP-010: a route round-trips (NaN distance gaps included), replaces on upsert and goes with its activity. */
    @Test
    fun routesRoundTripReplaceAndCascade() = runTest {
        db.activityDao().upsert(listOf(activity(8, 1).toEntity()))
        val route = ActivityRoute(
            activityId = 8,
            polyline = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            timeSec = doubleArrayOf(0.0, 600.5, 1200.0),
            distanceM = doubleArrayOf(0.0, Double.NaN, 3712.25)
        )
        db.routeDao().upsert(route.toEntity())
        assertEquals(3, db.routeDao().get(8)!!.pointCount)
        assertEquals(route, db.routeDao().get(8)!!.toModel())

        val noDistance = route.copy(polyline = "_p~iF~ps|U_ulLnnqC", timeSec = doubleArrayOf(0.0, 60.0), distanceM = null, size = 2)
        db.routeDao().upsert(noDistance.toEntity())
        assertEquals(noDistance, db.routeDao().observe(8).first()!!.toModel())

        // A route without timing (the demo season's synthetic routes, MAP-004) keeps its point count.
        val lineOnly = ActivityRoute(activityId = 8, polyline = "_p~iF~ps|U_ulLnnqC", timeSec = null, distanceM = null, size = 2)
        db.routeDao().upsert(lineOnly.toEntity())
        assertEquals(2, db.routeDao().get(8)!!.pointCount)
        assertEquals(lineOnly, db.routeDao().get(8)!!.toModel())

        db.openHelper.writableDatabase.execSQL("DELETE FROM activity WHERE id = 8")
        assertNull(db.routeDao().get(8))
    }

    /** INTEG-015: Health Connect runs are found by source and time, skipped for FIT downloads, and deleted with their rows. */
    @Test
    fun healthConnectActivitiesAreQueriedBySourceAndDeletedWithTheirRows() = runTest {
        val dao = db.activityDao()
        val hc = activity(2, 2_000).copy(source = DataSource.HEALTH_CONNECT)
        dao.upsert(listOf(activity(1, 1_000), hc, activity(3, 3_000)).map { it.toEntity() })

        assertEquals(listOf(1L, 3L), dao.idsMissingStreams(listOf("RUN")).sorted(), "only Garmin runs have a FIT file to fetch")
        assertEquals(2L, dao.newestFrom("HEALTH_CONNECT")!!.id)
        assertNull(dao.newestFrom("FIT_IMPORT"))
        assertEquals(listOf(2L), dao.startedBetween("HEALTH_CONNECT", 0, 5_000).map { it.id })
        assertTrue(dao.startedBetween("HEALTH_CONNECT", 2_001, 5_000).isEmpty())
        assertEquals(listOf(1L, 2L), dao.startedBetween(0, 2_000).map { it.id })

        db.streamDao().upsert(ActivityStreams(activityId = 2, timeSec = doubleArrayOf(0.0, 1.0)).toEntity())
        db.streamDao().delete(2)
        assertNull(db.streamDao().get(2))

        db.raceDao().upsertOverride(RaceOverrideEntity(2, "confirmed", "2026-11-09T00:00:00Z"))
        db.raceDao().moveOverride(fromId = 2, toId = 3)
        assertEquals(listOf(3L), db.raceDao().allOverrides().map { it.activityId }, "the verdict follows the run's other record")
        db.raceDao().upsertOverride(RaceOverrideEntity(1, "rejected", "2026-11-09T00:00:00Z"))
        db.raceDao().moveOverride(fromId = 1, toId = 3)
        assertEquals("confirmed", db.raceDao().allOverrides().single { it.activityId == 3L }.verdict, "one already on the target wins")

        dao.delete(2)
        assertNull(dao.get(2))
        assertEquals(2, dao.count())
    }

    /** How a run felt: stored per run without a foreign key, replaced, moved to the run's other record and deleted. */
    @Test
    fun runFeelRoundTripsMovesAndDeletes() = runTest {
        val dao = db.runFeelDao()
        assertNull(dao.observe(2).first())
        dao.upsert(RunFeelEntity(2, effort = 7, note = "Heavy legs", updatedAt = "2026-11-09T00:00:00Z"))
        dao.upsert(RunFeelEntity(2, effort = 6, note = null, updatedAt = "2026-11-09T01:00:00Z"))
        assertEquals(RunFeelEntity(2, 6, null, "2026-11-09T01:00:00Z"), dao.observe(2).first(), "saving again replaces it")

        dao.move(fromId = 2, toId = 3)
        assertEquals(listOf(3L), dao.all().map { it.activityId }, "it follows the run's other record")
        dao.upsert(RunFeelEntity(4, effort = 2, note = null, updatedAt = "2026-11-09T02:00:00Z"))
        dao.move(fromId = 4, toId = 3)
        assertEquals(6, dao.get(3)?.effort, "one already on the target wins")

        dao.delete(3)
        assertNull(dao.get(3))
    }

    /** The shoe picked for a run follows the run's other record, and one already there wins. */
    @Test
    fun shoePicksMoveAndTheDefaultIsReplacedAsAWhole() = runTest {
        val dao = db.shoeDao()
        dao.upsertPicks(listOf(RunShoeEntity(2, "a"), RunShoeEntity(4, null)))
        dao.movePick(fromId = 2, toId = 3)
        dao.movePick(fromId = 4, toId = 3)
        assertEquals("a", dao.picks().single { it.activityId == 3L }.shoeId)
        dao.deletePick(3)
        assertEquals(listOf(4L), dao.picks().map { it.activityId })

        dao.replaceDefaults(listOf(ShoeDefaultEntity(10, "a"), ShoeDefaultEntity(20, null)))
        dao.replaceDefaults(listOf(ShoeDefaultEntity(10, "b")))
        assertEquals(listOf(ShoeDefaultEntity(10, "b")), dao.defaults())
    }

    /** INTEG-015: a day's Health Connect fields round-trip, and a day can be deleted. */
    @Test
    fun wellnessHealthConnectFieldsRoundTripAndDayDeletes() = runTest {
        val dao = db.wellnessDao()
        dao.upsert(
            listOf(
                DailyWellness(date = "2026-11-01", restingHr = 50).toEntity().copy(healthConnectFields = "resting_hr,sleep"),
                DailyWellness(date = "2026-11-02", restingHr = 49).toEntity()
            )
        )
        assertEquals("resting_hr,sleep", dao.all().single { it.date == "2026-11-01" }.healthConnectFields)
        assertNull(dao.all().single { it.date == "2026-11-02" }.healthConnectFields)
        dao.delete("2026-11-01")
        assertEquals(listOf("2026-11-02"), dao.all().map { it.date })
    }

    @Test
    fun wellnessUpsertByDate() = runTest {
        val dao = db.wellnessDao()
        dao.upsert(listOf(DailyWellness(date = "2026-11-01", restingHr = 50).toEntity()))
        dao.upsert(listOf(DailyWellness(date = "2026-11-01", restingHr = 48, sleepSec = 25_000).toEntity()))
        val all = dao.all()
        assertEquals(1, all.size)
        assertEquals(48, all.single().restingHr)
        assertEquals(DailyWellness(date = "2026-11-01", restingHr = 48, sleepSec = 25_000), dao.observeLatest().first()!!.toModel())
    }

    @Test
    fun restingHrBetweenSkipsDaysWithoutAReadingAndOutsideTheWindow() = runTest {
        val dao = db.wellnessDao()
        dao.upsert(
            listOf(
                DailyWellness(date = "2026-10-01", restingHr = 51),
                DailyWellness(date = "2026-10-20", restingHr = 50),
                DailyWellness(date = "2026-10-21", sleepSec = 25_000),
                DailyWellness(date = "2026-11-01", restingHr = 49),
                DailyWellness(date = "2026-11-02", restingHr = 60)
            ).map { it.toEntity() }
        )
        assertEquals(listOf("2026-10-20", "2026-11-01"), dao.restingHrBetween("2026-10-10", "2026-11-01").map { it.date })
    }

    @Test
    fun dailyLoadsAreReplacedFromAChangedDate() = runTest {
        val dao = db.metricsDao()
        fun day(d: String, load: Double) = DailyLoadEntity(d, load, 1.0, 1.0, 0.0, null, null, null)
        dao.upsertDailyLoads(listOf(day("2026-11-01", 10.0), day("2026-11-02", 20.0), day("2026-11-03", 30.0)))
        dao.replaceDailyLoadsFrom("2026-11-02", listOf(day("2026-11-02", 25.0)))
        assertEquals(listOf(10.0, 25.0), dao.allDailyLoads().map { it.load })
    }

    @Test
    fun syncStateSingleRow() = runTest {
        val dao = db.syncStateDao()
        assertNull(dao.get())
        dao.upsert(
            SyncStateEntity(
                backfillTargetDate = "2026-05-01",
                backfillCursorDate = null,
                backfillComplete = false,
                lastSuccessEpochSec = null
            )
        )
        dao.upsert(
            SyncStateEntity(
                backfillTargetDate = "2026-05-01",
                backfillCursorDate = "2026-10-01",
                backfillComplete = false,
                lastSuccessEpochSec = 5
            )
        )
        assertEquals("2026-10-01", dao.get()!!.backfillCursorDate)
    }

    @Test
    fun aSelfReportIsOneRowPerDay() = runTest {
        val dao = db.selfReportDao()
        dao.upsert(SelfReportEntity("2026-11-01", 3, 3, 3, "2026-11-01T06:00:00Z"))
        val answer = SelfReportEntity("2026-11-01", 4, 2, 1, "2026-11-01T07:00:00Z")
        dao.upsert(answer)
        dao.upsert(SelfReportEntity("2026-10-20", 2, 4, 4, "2026-10-20T06:00:00Z"))
        assertEquals(answer, dao.observe("2026-11-01").first())
        assertEquals(answer, dao.observeLatest().first())
        assertEquals(listOf("2026-10-20", "2026-11-01"), dao.all().map { it.date })
        assertEquals(listOf(answer), dao.between("2026-10-25", "2026-11-01"))
        dao.delete("2026-11-01")
        assertNull(dao.observe("2026-11-01").first())
    }

    @Test
    fun fuelProductsLogAndSettingsRoundTrip() = runTest {
        val dao = db.fuelDao()
        val gel = FuelProductEntity("gel", "Gel", carbsG = 25.0, createdAt = "2026-11-02T08:00:00Z")
        val drink = FuelProductEntity("drink", "Drink", carbsG = 40.0, createdAt = "2026-11-01T08:00:00Z")
        dao.upsertProduct(gel)
        dao.upsertProduct(drink)
        dao.upsertProduct(gel.copy(carbsG = 30.0))
        assertEquals(listOf(drink, gel.copy(carbsG = 30.0)), dao.observeProducts().first(), "in the order they were added")
        dao.deleteProduct("drink")
        assertNull(dao.product("drink"))
        assertEquals(30.0, dao.product("gel")?.carbsG)

        fun entry(id: String, date: String, activityId: Long?) = FuelLogEntity(
            id = id,
            date = date,
            durationMin = 120.0,
            plannedG = 100.0,
            takenG = 90.0,
            comfort = "good",
            note = null,
            activityId = activityId,
            sessionKey = null,
            sweatLossMlPerHour = 700
        )
        dao.upsertLog(entry("a", "2026-10-25", 1))
        dao.upsertLog(entry("b", "2026-11-01", 2))
        dao.moveLog(1, 9)
        assertEquals(listOf(entry("b", "2026-11-01", 2), entry("a", "2026-10-25", 9)), dao.observeLog().first(), "newest first")
        dao.deleteLog("b")
        assertEquals(listOf("a"), dao.observeLog().first().map { it.id })

        assertNull(dao.observeSettings().first())
        dao.upsertSettings(FuelSettingsEntity(goalGPerHour = 60.0))
        dao.upsertSettings(FuelSettingsEntity(goalGPerHour = 70.0))
        assertEquals(70.0, dao.observeSettings().first()?.goalGPerHour)
    }

    @Test
    fun aChecklistBelongsToItsRaceAndATickKeepsARename() = runTest {
        val dao = db.fuelDao()
        dao.upsertChecklistItem(RaceChecklistEntity("2027-04-18", "travel", text = "Book the train", daysBefore = 30))
        dao.upsertChecklistItem(RaceChecklistEntity("2026-10-04", "travel"))
        dao.updateChecklistItem("2027-04-18", "travel") { it.copy(doneAt = "2027-03-01T10:00:00Z") }
        dao.updateChecklistItem("2027-04-18", "kit") { it.copy(hidden = true) }
        val travel = RaceChecklistEntity("2027-04-18", "travel", "Book the train", 30, doneAt = "2027-03-01T10:00:00Z")
        val kit = RaceChecklistEntity("2027-04-18", "kit", hidden = true)
        assertEquals(setOf(travel, kit), dao.observeChecklist("2027-04-18").first().toSet())
        assertEquals("2026-10-04", dao.allChecklists().first().raceDate)
        dao.deleteChecklistItem("2027-04-18", "kit")
        assertNull(dao.checklistItem("2027-04-18", "kit"))
        assertEquals(travel, dao.checklistItem("2027-04-18", "travel"))
    }

    @Test
    fun strengthPreferencesLogAndRecordedSessionsRoundTrip() = runTest {
        val dao = db.strengthDao()
        assertNull(dao.preferences())
        val preferences = StrengthPreferencesEntity(
            sessionsPerWeek = 2,
            equipment = "light",
            minutes = 20,
            avoidDays = "1,7",
            startedOn = "2026-10-01"
        )
        dao.upsertPreferences(preferences.copy(sessionsPerWeek = 1))
        dao.upsertPreferences(preferences)
        assertEquals(preferences, dao.preferences())
        assertEquals(preferences, dao.observePreferences().first())

        fun log(date: String) = StrengthLogEntity(
            date = date,
            sessionId = "mobility.hips",
            durationSec = 600,
            completed = true,
            feel = null,
            loggedAt = "${date}T18:00:00Z"
        )
        val id = dao.insertLog(log("2026-11-01"))
        dao.insertLogs(listOf(log("2026-10-20"), log("2026-11-02")))
        dao.updateFeel(id, "hurt")
        assertEquals(listOf("2026-10-20", "2026-11-01", "2026-11-02"), dao.allLogs().map { it.date })
        assertEquals(listOf(null, "hurt"), dao.observeLogsSince("2026-11-01").first().map { it.feel }, "newest first")
        dao.deleteLog(id)
        assertEquals(listOf("2026-11-02"), dao.observeLogsSince("2026-11-01").first().map { it.date })

        val old = StrengthRecordedEntity("old", "2026-10-10", 1800)
        dao.upsertRecorded(listOf(old, StrengthRecordedEntity("gone", "2026-10-30", 1800)))
        val found = StrengthRecordedEntity("new", "2026-10-31", 2400)
        dao.replaceRecordedSince("2026-10-25", listOf(found))
        assertEquals(listOf(old, found), dao.observeRecordedSince("2026-01-01").first(), "older days are left alone")
    }

    @Test
    fun aRacePlanIsOneRowPerRaceAndAnUpdateKeepsTheRest() = runTest {
        val dao = db.racePlanDao()
        assertNull(dao.observe("2027-04-18").first())
        val plan = RacePlanEntity("2027-04-18", targetSec = 12_600.0, startTime = "09:00", courseName = "Course", course = "0.0,10.0")
        dao.upsert(plan)
        dao.update("2027-04-18") { it.copy(splitsReady = true) }
        dao.update("2026-10-04") { it.copy(outcome = "good") }
        assertEquals(plan.copy(splitsReady = true), dao.get("2027-04-18"))
        assertEquals(plan.copy(splitsReady = true), dao.observe("2027-04-18").first())
        assertEquals(listOf("2026-10-04", "2027-04-18"), dao.all().map { it.raceDate })
    }
}
