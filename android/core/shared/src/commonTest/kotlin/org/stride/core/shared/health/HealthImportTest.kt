package org.stride.core.shared.health

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** Health store records as Stride runs and wellness days (INTEG-015). */
class HealthImportTest {
    private val start = 1_793_000_000_000L
    private val session = HealthSession("a1b2", "watch", start, start + 1_800_000, "+01:00")

    private fun distance(fromSec: Int, toSec: Int, metres: Double, origin: String = "watch") =
        HealthDistance(start + fromSec * 1000L, start + toSec * 1000L, metres, origin)

    private fun sample(sec: Int, value: Double, origin: String = "watch") = HealthSample(start + sec * 1000L, value, origin)

    @Test
    fun aSessionBecomesARunWithSummaryAndStreams() {
        val run = HealthImport.read(
            session.copy(title = " Morning run ", pausedMs = 300_000),
            distances = listOf(distance(0, 900, 2_500.0), distance(900, 1800, 2_500.0)),
            heartRate = listOf(sample(0, 120.0), sample(900, 150.0), sample(1800, 150.0)),
            speed = listOf(sample(450, 2.5), sample(1350, 3.5))
        )
        val a = run.activity
        assertEquals("Morning run", a.name)
        assertEquals(SportType.RUN, a.sport)
        assertEquals(DataSource.HEALTH_CONNECT, a.source)
        assertEquals(start / 1000, a.startEpochSec)
        assertEquals("+01:00", a.timeZone)
        assertEquals(1800.0, a.durationSec)
        assertEquals(1500.0, a.movingTimeSec)
        assertEquals(5_000.0, a.distanceM)
        assertEquals(140.0, a.avgHr)
        assertEquals(150.0, a.maxHr)
        assertEquals(5_000.0 / 1500, a.avgSpeedMps)
        assertEquals(3.5, a.maxSpeedMps)
        val s = assertNotNull(run.streams)
        assertTrue(a.hasStreams)
        assertEquals(listOf(0.0, 450.0, 900.0, 1350.0, 1800.0), s.timeSec.toList())
        // Spread over each interval, not a step at its end.
        assertEquals(listOf(0.0, 1250.0, 2500.0, 3750.0, 5000.0), s.distanceM!!.toList())
        assertTrue(s.heartRate!![1].isNaN())
    }

    @Test
    fun anotherAppsDistanceIsNotAddedButItsHeartRateFillsIn() {
        val run = HealthImport.read(
            session,
            distances = listOf(distance(0, 1800, 5_000.0), distance(0, 1800, 4_900.0, origin = "phone")),
            heartRate = listOf(sample(0, 140.0, "strap"), sample(60, 142.0, "strap"), sample(30, 90.0, "phone")),
            speed = listOf(sample(5, 9.0, "phone"))
        )
        assertEquals(5_000.0, run.activity.distanceM)
        assertEquals(141.0, run.activity.avgHr)
        assertNull(run.activity.maxSpeedMps)
    }

    @Test
    fun aSessionWithNothingElseIsStillARun() {
        val run = HealthImport.read(session.copy(treadmill = true), emptyList(), emptyList(), emptyList())
        assertEquals("Treadmill run", run.activity.name)
        assertEquals(0.0, run.activity.distanceM)
        assertNull(run.activity.avgSpeedMps)
        assertNull(run.activity.movingTimeSec)
        assertNull(run.streams)
        assertFalse(run.activity.hasStreams)
    }

    @Test
    fun distanceOutsideTheSessionCountsInProportion() {
        assertEquals(500.0, HealthImport.distance(session, listOf(distance(-60, 60, 1_000.0))))
        assertNull(HealthImport.distance(session, listOf(distance(1800, 1900, 300.0))))
    }

    @Test
    fun idsAreStableNegativeAndExactInJson() {
        val ids = (0 until 10_000).map { HealthImport.activityId("0c9d9fd4-5a6e-4b1b-9d57-$it") }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it < -(1L shl 39) && it > -(1L shl 53) })
        assertEquals(HealthImport.activityId("x"), HealthImport.activityId("x"))
        assertNotEquals(HealthImport.activityId("x"), HealthImport.activityId("y"))
    }

    @Test
    fun theSameRunIsFoundByStartAndDistanceOrStartAlone() {
        val a = HealthImport.read(session, listOf(distance(0, 1800, 5_000.0)), emptyList(), emptyList()).activity
        assertTrue(HealthImport.isSameRun(a, a.copy(startEpochSec = a.startEpochSec + 60, distanceM = 5_080.0)))
        assertFalse(HealthImport.isSameRun(a, a.copy(distanceM = 9_000.0)))
        assertTrue(HealthImport.isSameRun(a, a.copy(distanceM = 0.0)))
        assertFalse(HealthImport.isSameRun(a, a.copy(distanceM = 0.0, startEpochSec = a.startEpochSec + 600)))
    }

    @Test
    fun garminWinsAndTheRicherHealthRecordWins() {
        val bare = HealthImport.read(session, listOf(distance(0, 1800, 5_000.0)), emptyList(), emptyList()).activity
        val rich = bare.copy(id = -9, avgHr = 150.0)
        val garmin = bare.copy(id = 7, source = DataSource.GARMIN)
        assertTrue(HealthImport.keepsStored(garmin, rich))
        assertTrue(HealthImport.keepsStored(rich, bare))
        assertTrue(HealthImport.keepsStored(bare, bare.copy(id = -8)))
        assertFalse(HealthImport.keepsStored(bare, rich))
        assertEquals(mapOf(bare.id to 7L), HealthImport.replacedBy(listOf(garmin), listOf(bare, garmin)))
        assertEquals(emptyMap(), HealthImport.replacedBy(listOf(garmin.copy(distanceM = 9_000.0)), listOf(bare)))
    }

    @Test
    fun daysTakeTheLatestRestingHrTheMainSleepAndItsHrv() {
        fun reading(hour: Int, value: Double, origin: String = "ring") =
            HealthReading("2026-11-01", start + hour * 3_600_000L, value, origin)

        val night = HealthSleep(
            "2026-11-01",
            start,
            start + 8 * 3_600_000L,
            "ring",
            listOf(
                HealthSleepStage(start, start + 7 * 3_600_000L, asleep = true),
                HealthSleepStage(start + 7 * 3_600_000L, start + 8 * 3_600_000L, asleep = false)
            )
        )
        val nap = HealthSleep("2026-11-01", start + 14 * 3_600_000L, start + 15 * 3_600_000L, "ring")
        val days = HealthImport.days(
            restingHr = listOf(reading(8, 50.0), reading(20, 48.0)),
            hrv = listOf(reading(2, 60.0), reading(3, 70.0), reading(2, 20.0, "phone"), reading(15, 10.0)),
            sleep = listOf(nap, night)
        )
        assertEquals(mapOf("2026-11-01" to HealthDay(restingHr = 48, hrvMs = 65.0, sleepSec = 7 * 3600)), days)
        // Before midnight, so dated the day before: still this night's.
        val evening = reading(1, 80.0).copy(date = "2026-10-31")
        val split = HealthImport.days(emptyList(), listOf(evening, reading(2, 60.0)), listOf(night))
        assertEquals(setOf("2026-11-01"), split.keys)
        assertEquals(70.0, split.getValue("2026-11-01").hrvMs)
        val noSleep = HealthImport.days(emptyList(), listOf(reading(2, 60.0)), emptyList())
        assertEquals(HealthDay(hrvMs = 60.0), noSleep.getValue("2026-11-01"))
    }

    private fun stored(sport: SportType, startSec: Int, minutes: Int, source: DataSource = DataSource.HEALTH_CONNECT) =
        HealthImport.read(session, emptyList(), emptyList(), emptyList()).activity.copy(
            sport = sport,
            startEpochSec = start / 1000 + startSec,
            durationSec = minutes * 60.0,
            source = source
        )

    @Test
    fun anotherSportKeepsItsNameAndSport() {
        val walk = HealthImport.read(session.copy(sport = SportType.WALK), emptyList(), emptyList(), emptyList()).activity
        assertEquals(SportType.WALK, walk.sport)
        assertEquals("Walk", walk.name)
    }

    @Test
    fun anotherSportIsTheSameSessionWhenItMostlyOverlaps() {
        val garminHike = stored(SportType.HIKE, 0, 60, DataSource.GARMIN)
        assertTrue(HealthImport.isSameSession(garminHike, stored(SportType.WALK, 1_200, 30)), "inside it")
        assertTrue(HealthImport.isSameSession(stored(SportType.WALK, 2_700, 28), garminHike), "more than half")
        assertFalse(HealthImport.isSameSession(garminHike, stored(SportType.WALK, 3_000, 30)), "a third")
        assertFalse(HealthImport.isSameSession(garminHike, stored(SportType.STRENGTH, 3_600, 30)), "straight after")
    }

    @Test
    fun runsKeepTheirOwnRule() {
        // A phone run inside a Garmin strength session is not that session: runs match on their start.
        val gym = stored(SportType.STRENGTH, 0, 90, DataSource.GARMIN)
        assertFalse(HealthImport.isSameSession(gym, stored(SportType.RUN, 1_800, 20)))
        assertTrue(HealthImport.isSameSession(stored(SportType.RUN, 0, 30, DataSource.GARMIN), stored(SportType.RUN, 60, 30)))
    }

    @Test
    fun aRunWinsOverAnotherSportFromTheHealthStore() {
        val run = stored(SportType.RUN, 0, 30)
        val walk = stored(SportType.WALK, 0, 30).copy(distanceM = 3_000.0, avgHr = 120.0)
        assertTrue(HealthImport.keepsStored(run, walk))
        assertFalse(HealthImport.keepsStored(walk, run))
        assertTrue(HealthImport.keepsStored(stored(SportType.CYCLE, 0, 30, DataSource.GARMIN), run))
    }
}
