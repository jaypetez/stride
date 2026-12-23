package org.stride.core.shared.strava

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.shared.metrics.MetricsPass

/** Strava activities as Stride stores them, the same run from two sources, and the 7-day sweep (INTEG-016). */
class StravaImportTest {
    /** 2026-12-20T07:12:00Z. */
    private val start = 1_797_750_720L
    private val day = 86_400L

    private val page = """
        [
          {"id": 12345678901, "name": " Morning Run ", "type": "Run", "sport_type": "Run",
           "start_date": "2026-12-20T07:12:00Z", "start_date_local": "2026-12-20T08:12:00Z",
           "timezone": "(GMT+01:00) Europe/Paris", "distance": 10012.4, "moving_time": 2950, "elapsed_time": 3010,
           "total_elevation_gain": 42.0, "average_speed": 3.394, "max_speed": 5.1, "average_heartrate": 151.2,
           "max_heartrate": 176.0, "average_cadence": 86.0, "workout_type": 1, "map": {"summary_polyline": "abc"},
           "athlete": {"id": 1}, "kudos_count": 3},
          {"id": 2, "name": "Commute", "sport_type": "EBikeRide", "start_date": "2026-12-19T17:00:00Z",
           "timezone": "(GMT+00:00) Nowhere/Unknown", "start_date_local": "2026-12-19T19:00:00Z",
           "distance": 5000, "moving_time": 900, "average_cadence": 80, "workout_type": 1},
          {"id": 3, "name": "No start"},
          {"name": "No id", "start_date": "2026-12-19T17:00:00Z"},
          "not an object",
          {"id": 4, "sport_type": "Kitesurf", "start_date": "2026-12-18T10:00:00Z", "elapsed_time": 600, "distance": 0}
        ]
    """.trimIndent()

    private fun activity(
        id: Long,
        startEpochSec: Long,
        distanceM: Double,
        source: DataSource = DataSource.STRAVA,
        sport: SportType = SportType.RUN
    ) = Activity(
        id = id, name = "Run", sport = sport, startEpochSec = startEpochSec, timeZone = "UTC", durationSec = 3_000.0,
        movingTimeSec = 2_900.0, distanceM = distanceM, elevationGainM = null, avgHr = null, maxHr = null,
        avgSpeedMps = null, maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = source
    )

    @Test
    fun aSummaryActivityBecomesAStravaActivity() {
        val result = StravaImport.activityPage(page)
        assertEquals(6, result.itemCount)
        assertEquals(3, result.skipped)
        val run = result.activities.first()
        assertEquals(StravaImport.activityId(12_345_678_901L), run.id)
        assertTrue(run.id < 0)
        assertEquals(12_345_678_901L, StravaImport.stravaId(run.id))
        assertEquals("Morning Run", run.name)
        assertEquals(SportType.RUN, run.sport)
        assertEquals(start, run.startEpochSec)
        assertEquals("Europe/Paris", run.timeZone)
        assertEquals(3010.0, run.durationSec)
        assertEquals(2950.0, run.movingTimeSec)
        assertEquals(10_012.4, run.distanceM)
        assertEquals(42.0, run.elevationGainM)
        assertEquals(151.2, run.avgHr)
        assertEquals(176.0, run.maxHr)
        assertEquals(3.394, run.avgSpeedMps)
        assertEquals(5.1, run.maxSpeedMps)
        // Strava counts one foot: Stride stores steps per minute.
        assertEquals(172.0, run.avgCadenceSpm)
        assertEquals(DataSource.STRAVA, run.source)
        assertFalse(run.hasStreams)
        assertTrue(run.isRaceFlagged)
    }

    @Test
    fun otherSportsKeepTheirCadenceAndAreNeverRaces() {
        val (_, ride, other) = StravaImport.activityPage(page).activities
        assertEquals(SportType.CYCLE, ride.sport)
        assertEquals(80.0, ride.avgCadenceSpm)
        assertFalse(ride.isRaceFlagged)
        // An unknown zone name falls back to the offset of the local start.
        assertEquals("+02:00", ride.timeZone)
        assertEquals(900.0, ride.durationSec)
        assertEquals(SportType.OTHER, other.sport)
        assertEquals("Other", other.name)
        assertNull(other.timeZone)
    }

    @Test
    fun aBlankPageIsEmpty() {
        assertEquals(0, StravaImport.activityPage(" ").itemCount)
    }

    @Test
    fun idsNeverCollideWithOtherSources() {
        assertNull(StravaImport.stravaId(12_345L))
        assertNull(StravaImport.stravaId(-1_793_000_000L))
        assertNull(StravaImport.stravaId(org.stride.core.shared.health.HealthImport.activityId("any record")))
        assertEquals(1L, StravaImport.stravaId(StravaImport.activityId(1L)))
    }

    @Test
    fun viewOnStravaLinksOnlyStravaActivities() {
        val run = StravaImport.activityPage(page).activities.first()
        assertEquals("https://www.strava.com/activities/12345678901", StravaImport.viewOnStravaUrl(run))
        assertNull(StravaImport.viewOnStravaUrl(run.copy(source = DataSource.GARMIN)))
    }

    @Test
    fun streamsAreAlignedOnTime() {
        val body = """
            {"time": {"data": [0, 10, 20]}, "distance": {"data": [0, 33.5, 70]},
             "heartrate": {"data": [120, null, 140]}, "velocity_smooth": {"data": [0, 3.3, 3.6]},
             "altitude": {"data": [10, 11]}, "cadence": {"data": [80, 85, 86]}, "latlng": {"data": [[1, 2]]}}
        """.trimIndent()
        val s = assertNotNull(StravaImport.streams(body, -7L, isRun = true))
        assertEquals(-7L, s.activityId)
        assertEquals(listOf(0.0, 10.0, 20.0), s.timeSec.toList())
        assertEquals(listOf(0.0, 33.5, 70.0), s.distanceM!!.toList())
        assertTrue(s.heartRate!![1].isNaN())
        assertEquals(3.6, s.speedMps!![2])
        // A channel that does not line up with time is left out.
        assertNull(s.altitudeM)
        assertEquals(listOf(160.0, 170.0, 172.0), s.cadenceSpm!!.toList())
        assertEquals(80.0, StravaImport.streams(body, -7L, isRun = false)!!.cadenceSpm!![0])
    }

    @Test
    fun streamsWithoutTimeAreNone() {
        assertNull(StravaImport.streams("""{"heartrate": {"data": [1, 2]}}""", 1, true))
        assertNull(StravaImport.streams("""{"time": {"data": [0]}}""", 1, true))
        assertNull(StravaImport.streams("not json", 1, true))
        assertNull(StravaImport.streams("", 1, true))
    }

    @Test
    fun anyOtherSourceWinsTheSameRun() {
        val strava = activity(StravaImport.activityId(9), start, 10_000.0)
        val garmin = activity(55, start + 60, 10_100.0, DataSource.GARMIN)
        val health = activity(-99, start - 30, 10_050.0, DataSource.HEALTH_CONNECT)
        val elsewhere = activity(56, start + 3_600, 10_000.0, DataSource.GARMIN)
        assertEquals(garmin, StravaImport.duplicateOf(strava, listOf(elsewhere, garmin)))
        assertEquals(health, StravaImport.duplicateOf(strava, listOf(health)))
        assertNull(StravaImport.duplicateOf(strava, listOf(elsewhere, strava.copy(name = "stored copy"))))
        assertEquals(mapOf(strava.id to garmin.id), StravaImport.replacedBy(listOf(elsewhere, garmin), listOf(strava, garmin)))
        assertTrue(StravaImport.replacedBy(listOf(strava.copy(id = 1)), listOf(strava)).isEmpty())
    }

    @Test
    fun aRunWithoutDistanceMatchesOnStartAlone() {
        val manual = activity(StravaImport.activityId(9), start, 0.0)
        assertTrue(StravaImport.isSameRun(manual, activity(1, start + 100, 8_000.0, DataSource.GARMIN)))
        assertFalse(StravaImport.isSameRun(manual, activity(1, start + 200, 8_000.0, DataSource.GARMIN)))
        assertFalse(StravaImport.isSameRun(activity(2, start, 5_000.0), activity(1, start, 8_000.0, DataSource.GARMIN)))
    }

    @Test
    fun theFirstSyncReadsTheWindowAndLaterOnesTheRetentionWindowAtLeast() {
        val now = start + 3_600
        assertEquals(now - 90 * day, StravaImport.listAfter(null, now, 90))
        // A window shorter than the retention still reads all of it.
        assertEquals(now - 7 * day, StravaImport.listAfter(null, now, 3))
        assertEquals(now - 7 * day, StravaImport.listAfter(now - day, now, 90))
        assertEquals(now - 30 * day, StravaImport.listAfter(now - 30 * day, now, 90))
        val fetched = listOf(activity(1, now - 2 * day, 1.0), activity(2, now - day, 1.0))
        assertEquals(now - day, StravaImport.nextCursor(now - 5 * day, fetched))
        assertEquals(now, StravaImport.nextCursor(now, fetched))
        assertNull(StravaImport.nextCursor(null, emptyList()))
    }

    @Test
    fun streamsAreReadOnlyForRecentRuns() {
        val now = start
        assertTrue(StravaImport.wantsStreams(activity(1, now - 6 * day, 1.0), now))
        assertFalse(StravaImport.wantsStreams(activity(1, now - 8 * day, 1.0), now))
        assertFalse(StravaImport.wantsStreams(activity(1, now - day, 1.0, sport = SportType.CYCLE), now))
    }

    @Test
    fun runsDeletedOnStravaAreGone() {
        val now = start
        val after = now - 7 * day
        val kept = activity(StravaImport.activityId(1), now - day, 1.0)
        val deleted = activity(StravaImport.activityId(2), now - 2 * day, 1.0)
        val older = activity(StravaImport.activityId(3), now - 9 * day, 1.0)
        val garmin = activity(4, now - day, 1.0, DataSource.GARMIN)
        assertEquals(listOf(deleted.id), StravaImport.gone(listOf(kept, deleted, older, garmin), listOf(kept), after))
    }

    @Test
    fun onlyStravaRunsOlderThanSevenDaysExpire() {
        val now = start
        val fresh = activity(StravaImport.activityId(1), now - 7 * day + 1, 1.0)
        val old = activity(StravaImport.activityId(2), now - 7 * day - 1, 1.0)
        val garmin = activity(3, now - 30 * day, 1.0, DataSource.GARMIN)
        assertEquals(listOf(old), StravaImport.expired(listOf(fresh, old, garmin), now))
    }

    @Test
    fun theSweepKeepsEachDaysLoadOnly() {
        val a = activity(StravaImport.activityId(1), start - 10 * day, 10_000.0)
        val b = activity(StravaImport.activityId(2), start - 10 * day + 3_600, 5_000.0)
        val c = activity(StravaImport.activityId(3), start - 9 * day, 8_000.0)
        val existing = listOf(SweptDayLoad("2026-12-10", 30.0, 1_000.0, 3_000.0, "duration"))
        val swept = StravaImport.sweep(
            existing,
            listOf(a, b, c),
            listOf(StravaActivityLoad(a.id, 60.0, "trimp"), StravaActivityLoad(b.id, 20.0, "rtss")),
            TimeZone.UTC
        )
        assertEquals(
            listOf(
                SweptDayLoad("2026-12-10", 110.0, 6_800.0, 18_000.0, "rtss"),
                SweptDayLoad("2026-12-11", 0.0, 2_900.0, 8_000.0, "duration")
            ),
            swept
        )
        // A Garmin activity is never swept.
        assertEquals(existing, StravaImport.sweep(existing, listOf(a.copy(source = DataSource.GARMIN)), emptyList(), TimeZone.UTC))
    }

    /** ADR 0002: after the sweep the daily series and fitness are what they were with the raw runs. */
    @Test
    fun sweptLoadsKeepFitnessWhenTheRawRunsAreGone() {
        val today = LocalDate.parse("2026-12-20")
        val runs = (1..20).map { activity(StravaImport.activityId(it.toLong()), start - it * day, 10_000.0) }
        fun pass(activities: List<Activity>, swept: List<SweptDayLoad>) =
            MetricsPass(activities, AthleteProfile(), emptyList(), null, null, today, "2026-12-20T12:00:00Z", TimeZone.UTC, swept)
        val before = pass(runs, emptyList()).let { p -> p.finish(p.toCompute.map { p.compute(it.id, null) }, emptyList()) }
        val expired = StravaImport.expired(runs, start)
        val loads = before.metrics.map { StravaActivityLoad(it.activityId, it.load, it.loadMethod) }
        val swept = StravaImport.sweep(emptyList(), expired, loads, TimeZone.UTC)
        val after = pass(runs - expired.toSet(), swept).let { p -> p.finish(p.toCompute.map { p.compute(it.id, null) }, emptyList()) }
        assertEquals(13, swept.size)
        assertEquals(before.dailyLoads, after.dailyLoads)
        // Everything swept: the series still stands.
        val none = pass(emptyList(), StravaImport.sweep(emptyList(), runs, loads, TimeZone.UTC)).finish(emptyList(), emptyList())
        assertEquals(before.dailyLoads, none.dailyLoads)
    }
}
