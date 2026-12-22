package org.stride.core.shared.health

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.route.Polyline

/** Apple Health workouts and resting heart rate as Stride runs and wellness (IOS-090). */
class AppleHealthImportTest {
    private val start = 1_793_000_000_000L
    private val watch = "com.apple.health.watch"

    /** 30 minutes north, one fix every 10 s at 3 m/s, so 30 m apart. */
    private val fixes = (0..180).map { i ->
        AppleHealthLocation(start + i * 10_000L, latDeg = 52.5 + i * 30.0 / 111_195.0, lngDeg = 13.4, speedMps = 3.0)
    }

    private val workout = AppleHealthWorkout(
        uuid = "8C1F2A4B-0000-4000-8000-000000000001",
        sourceId = watch,
        startMs = start,
        endMs = start + 1_800_000,
        timeZone = "Europe/Berlin",
        distances = listOf(
            AppleHealthInterval(start, start + 900_000, 2_700.0),
            AppleHealthInterval(start + 900_000, start + 1_800_000, 2_700.0)
        ),
        heartRate = listOf(
            AppleHealthSample(start, 120.0),
            AppleHealthSample(start + 900_000, 150.0),
            AppleHealthSample(start + 1_800_000, 150.0)
        ),
        route = fixes
    )

    @Test
    fun aWorkoutBecomesARunWithStreamsAndARoute() {
        val run = AppleHealthImport.read(workout)
        val a = run.activity
        assertEquals(AppleHealthImport.activityId(workout.uuid), a.id)
        assertTrue(a.id < 0, "never a Garmin id")
        assertEquals(DataSource.APPLE_HEALTH, a.source)
        assertEquals(SportType.RUN, a.sport)
        assertEquals(start / 1000, a.startEpochSec)
        assertEquals("Europe/Berlin", a.timeZone)
        assertEquals(1800.0, a.durationSec)
        assertEquals(5_400.0, a.distanceM)
        assertEquals(140.0, a.avgHr)
        assertEquals(150.0, a.maxHr)
        assertEquals(3.0, a.avgSpeedMps)
        assertEquals(3.0, a.maxSpeedMps)
        assertTrue(a.hasStreams)

        val s = assertNotNull(run.streams)
        assertEquals(181, s.size, "every fix and sample on one time axis")
        assertEquals(5_400.0, s.distanceM!!.last())
        val r = assertNotNull(run.route)
        assertEquals(a.id, r.activityId)
        assertTrue(r.size >= 2)
        val times = r.timeSec!!.toList()
        assertEquals(0.0, times.first())
        assertEquals(1800.0, times.last())
        // Each kept point carries the distance the streams reached at its time.
        val distances = r.distanceM!!.toList()
        assertEquals(0.0, distances.first())
        assertEquals(5_400.0, distances.last())
        times.zip(distances).forEach { (t, d) -> assertEquals(t * 3.0, d, 1e-6) }
        val decoded = Polyline.decode(r.polyline)
        assertEquals(r.size, decoded.size)
    }

    @Test
    fun theSameWorkoutReadAgainHasTheSameIdAndRows() {
        val first = AppleHealthImport.read(workout)
        val again = AppleHealthImport.read(workout)
        assertEquals(first.activity, again.activity)
        assertEquals(first.streams, again.streams)
        assertEquals(first.route, again.route)
    }

    @Test
    fun withoutDistanceSamplesTheTotalIsSpreadAndWithoutGpsThereIsNoRoute() {
        val run = AppleHealthImport.read(
            workout.copy(indoor = true, distances = emptyList(), totalDistanceM = 5_000.0, route = emptyList())
        )
        assertEquals(SportType.TREADMILL_RUN, run.activity.sport)
        assertEquals(5_000.0, run.activity.distanceM)
        assertNull(run.activity.maxSpeedMps)
        assertNull(run.route)
        val s = assertNotNull(run.streams)
        assertEquals(listOf(0.0, 900.0, 1800.0), s.timeSec.toList())
        assertEquals(listOf(0.0, 2_500.0, 5_000.0), s.distanceM!!.toList())
    }

    @Test
    fun badFixesAndFixesOutsideTheWorkoutAreLeftOut() {
        val bad = listOf(
            AppleHealthLocation(start - 60_000, 0.0, 0.0, 3.0),
            AppleHealthLocation(start + 5_000, Double.NaN, 0.0, 3.0),
            AppleHealthLocation(start + 6_000, 91.0, 0.0, 3.0),
            AppleHealthLocation(start + 7_000, 0.0, 0.0, -1.0)
        )
        val run = AppleHealthImport.read(workout.copy(route = bad))
        assertNull(run.route, "under two usable fixes")
        assertNull(run.activity.maxSpeedMps, "a negative speed is no speed")
    }

    @Test
    fun pausesComeFromTheWorkoutsActiveDuration() {
        val paused = AppleHealthImport.read(workout.copy(durationMs = 1_500_000)).activity
        assertEquals(1800.0, paused.durationSec)
        assertEquals(1500.0, paused.movingTimeSec)
        assertEquals(5_400.0 / 1500, paused.avgSpeedMps)
        assertNull(AppleHealthImport.read(workout.copy(durationMs = 1_800_000)).activity.movingTimeSec)
    }

    @Test
    fun anEmptyWorkoutStillStoresASummary() {
        val run = AppleHealthImport.read(workout.copy(distances = emptyList(), heartRate = emptyList(), route = emptyList()))
        assertEquals(0.0, run.activity.distanceM)
        assertNull(run.activity.avgHr)
        assertNull(run.streams)
        assertNull(run.route)
    }

    private fun activity(id: Long, source: DataSource, startSec: Long, metres: Double, avgHr: Double? = null) = Activity(
        id = id,
        name = "Run",
        sport = SportType.RUN,
        startEpochSec = startSec,
        timeZone = null,
        durationSec = 1800.0,
        movingTimeSec = null,
        distanceM = metres,
        elevationGainM = null,
        avgHr = avgHr,
        maxHr = null,
        avgSpeedMps = null,
        maxSpeedMps = null,
        avgCadenceSpm = null,
        calories = null,
        source = source
    )

    @Test
    fun garminAndFitCopiesWinAndAPoorerHealthCopyIsReplaced() {
        val candidate = AppleHealthImport.read(workout).activity
        val sec = start / 1000
        val garmin = activity(42, DataSource.GARMIN, sec + 30, 5_450.0)
        assertEquals(HealthDecision(42, emptyList()), AppleHealthImport.decide(candidate, listOf(garmin)))
        val fit = activity(-sec, DataSource.FIT_IMPORT, sec + 10, 5_380.0)
        assertEquals(HealthDecision(-sec, emptyList()), AppleHealthImport.decide(candidate, listOf(fit)))
        // A health copy without heart rate gives way to the richer workout.
        val poorer = activity(-7, DataSource.APPLE_HEALTH, sec + 5, 5_400.0)
        assertEquals(HealthDecision(null, listOf(-7L)), AppleHealthImport.decide(candidate, listOf(poorer)))
        // An equally rich one stays.
        val equal = poorer.copy(avgHr = 140.0, maxSpeedMps = 3.0)
        assertEquals(HealthDecision(-7, emptyList()), AppleHealthImport.decide(candidate, listOf(equal)))
    }

    @Test
    fun anotherRunOrTheSameWorkoutIsNoDuplicate() {
        val candidate = AppleHealthImport.read(workout).activity
        val sec = start / 1000
        val later = activity(43, DataSource.GARMIN, sec + 3_600, 5_400.0)
        val shorter = activity(44, DataSource.GARMIN, sec, 3_000.0)
        val itself = candidate.copy(distanceM = 1.0)
        assertEquals(HealthDecision(null, emptyList()), AppleHealthImport.decide(candidate, listOf(later, shorter, itself)))
    }

    @Test
    fun garminAndFitRunsReplaceStoredHealthRuns() {
        val sec = start / 1000
        val health = AppleHealthImport.read(workout).activity
        val connect = activity(-9, DataSource.HEALTH_CONNECT, sec + 3_600, 8_000.0)
        val stored = listOf(health, connect, activity(41, DataSource.GARMIN, sec, 5_400.0))
        assertEquals(listOf(health.id), AppleHealthImport.replacedBy(listOf(activity(42, DataSource.GARMIN, sec + 20, 5_420.0)), stored))
        assertEquals(listOf(health.id), AppleHealthImport.replacedBy(listOf(activity(-sec, DataSource.FIT_IMPORT, sec, 5_400.0)), stored))
        // Another health run replaces nothing.
        assertEquals(emptyList(), AppleHealthImport.replacedBy(listOf(health.copy(id = -1)), stored))
    }

    @Test
    fun restingHeartRateIsTheDaysLastReading() {
        val days = AppleHealthImport.restingHr(
            listOf(
                AppleHealthReading("2026-12-02", start + 3_600_000, 51.6, watch),
                AppleHealthReading("2026-12-01", start, 55.0, watch),
                AppleHealthReading("2026-12-02", start + 60_000, 49.0, watch)
            )
        )
        assertEquals(listOf(HealthRestingDay("2026-12-01", 55), HealthRestingDay("2026-12-02", 52)), days)
        assertEquals(emptyList(), AppleHealthImport.restingHr(emptyList()))
    }
}
