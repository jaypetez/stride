package org.stride.core.shared.fit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** Importing FIT files by hand (IOS-034): the stored summary, its id, and dedupe against synced and earlier runs. */
class FitImportTest {
    /** 2026-11-01T07:00:00Z in FIT seconds. */
    private val t0 = 1_793_516_400L - FitActivityMapper.FIT_EPOCH_OFFSET_SEC
    private val start = 1_793_516_400L

    private fun run(seconds: Int, sport: Int? = FitActivityMapper.SPORT_RUNNING) = FitMessages(
        records = (0..seconds).map {
            FitRecordFields(
                timestamp = t0 + it,
                heartRate = 140.0 + it % 3,
                enhancedSpeed = 3.0 + it % 2,
                distance = 3.5 * it,
                cadence = 85.0
            )
        },
        laps = listOf(
            FitLapFields(
                startTime = t0,
                totalElapsedTime = seconds / 2.0,
                totalTimerTime = seconds / 2.0 - 1,
                totalDistance = 1000.0,
                totalAscent = 4.0
            ),
            FitLapFields(
                startTime = t0 + seconds / 2,
                totalElapsedTime = seconds / 2.0,
                totalTimerTime = seconds / 2.0,
                totalDistance = 1100.0,
                totalAscent = 6.0
            )
        ),
        sport = sport
    )

    private fun activity(id: Long, startEpochSec: Long, distanceM: Double, source: DataSource = DataSource.GARMIN) = Activity(
        id = id,
        name = "Morning run",
        sport = SportType.RUN,
        startEpochSec = startEpochSec,
        timeZone = "Europe/Berlin",
        durationSec = 600.0,
        movingTimeSec = 600.0,
        distanceM = distanceM,
        elevationGainM = null,
        avgHr = null,
        maxHr = null,
        avgSpeedMps = null,
        maxSpeedMps = null,
        avgCadenceSpm = null,
        calories = null,
        source = source
    )

    @Test
    fun readsTheSummaryFromLapsAndStreams() {
        val imported = assertNotNull(FitImport.read(run(600)))
        val a = imported.activity
        assertEquals(-start, a.id)
        assertEquals(FitImport.importId(start), a.id)
        assertEquals(start, a.startEpochSec)
        assertEquals(SportType.RUN, a.sport)
        assertEquals("Imported run", a.name)
        assertEquals(DataSource.FIT_IMPORT, a.source)
        assertNull(a.timeZone)
        assertEquals(600.0, a.durationSec)
        assertEquals(599.0, a.movingTimeSec)
        assertEquals(2100.0, a.distanceM)
        assertEquals(10.0, a.elevationGainM)
        assertEquals(2100.0 / 599.0, a.avgSpeedMps)
        assertEquals(4.0, a.maxSpeedMps)
        assertEquals(142.0, a.maxHr)
        // Strides to steps per minute, as the mapper's streams.
        assertEquals(170.0, a.avgCadenceSpm)
        assertEquals(false, a.hasStreams)
        // The laps and streams carry the same id.
        assertEquals(a.id, imported.fit.streams.activityId)
        assertTrue(imported.fit.laps.all { it.activityId == a.id })
    }

    @Test
    fun withoutLapsTheStreamsGiveTimeAndDistance() {
        val a = assertNotNull(FitImport.read(run(100).copy(laps = emptyList()))).activity
        assertEquals(100.0, a.durationSec)
        assertNull(a.movingTimeSec)
        assertEquals(350.0, a.distanceM)
        assertEquals(3.5, a.avgSpeedMps)
        assertNull(a.elevationGainM)
    }

    @Test
    fun theSessionSportNamesTheActivity() {
        assertEquals(SportType.CYCLE, FitImport.read(run(10, sport = 2))?.activity?.sport)
        assertEquals("Imported ride", FitImport.read(run(10, sport = 2))?.activity?.name)
        assertEquals(SportType.OTHER, FitImport.read(run(10, sport = 99))?.activity?.sport)
        // No session: an imported file is a run, and its cadence is read as a run's.
        val noSession = assertNotNull(FitImport.read(run(10, sport = null)))
        assertEquals(SportType.RUN, noSession.activity.sport)
        assertEquals(170.0, noSession.activity.avgCadenceSpm)
    }

    @Test
    fun aFileWithoutAUsableStartIsNotImported() {
        assertNull(FitImport.read(FitMessages(records = listOf(FitRecordFields(heartRate = 150.0)))))
        assertNull(FitImport.read(FitMessages(records = listOf(FitRecordFields(timestamp = 0)))))
        assertNull(FitImport.read(FitMessages()))
    }

    @Test
    fun theSameFileHasTheSameId() {
        assertEquals(FitImport.read(run(60))?.activity?.id, FitImport.read(run(60))?.activity?.id)
    }

    @Test
    fun sameRunNeedsACloseStartAndDistance() {
        val garmin = activity(9_000_000_001, start, 5000.0)
        assertTrue(FitImport.isSameRun(garmin, activity(1, start + 120, 5240.0)))
        assertTrue(FitImport.isSameRun(garmin, activity(1, start - 30, 4800.0)))
        // Too late, or too far.
        assertTrue(!FitImport.isSameRun(garmin, activity(1, start + 121, 5000.0)))
        assertTrue(!FitImport.isSameRun(garmin, activity(1, start, 5300.0)))
        // A short run gets at least 100 m.
        assertTrue(FitImport.isSameRun(activity(2, start, 400.0), activity(1, start, 500.0)))
        assertTrue(!FitImport.isSameRun(activity(2, start, 400.0), activity(1, start, 501.0)))
    }

    @Test
    fun duplicateOfFindsTheEarlierImportOrTheSyncedRun() {
        val candidate = activity(-start, start, 5000.0, DataSource.FIT_IMPORT)
        assertNull(FitImport.duplicateOf(candidate, emptyList()))
        assertNull(FitImport.duplicateOf(candidate, listOf(activity(7, start + 3600, 5000.0))))
        val synced = activity(7, start + 10, 5020.0)
        assertEquals(7L, FitImport.duplicateOf(candidate, listOf(activity(8, start + 3600, 5000.0), synced))?.id)
        // The same file imported before wins over any other match, even with a different distance.
        val earlier = activity(-start, start, 9000.0, DataSource.FIT_IMPORT)
        assertEquals(-start, FitImport.duplicateOf(candidate, listOf(synced, earlier))?.id)
    }

    @Test
    fun syncedRunsReplaceOnlyTheImportsTheyMatch() {
        val imported = activity(-start, start, 5000.0, DataSource.FIT_IMPORT)
        val otherImport = activity(-(start + 86_400), start + 86_400, 5000.0, DataSource.FIT_IMPORT)
        val storedGarmin = activity(5, start, 5000.0)
        val stored = listOf(imported, otherImport, storedGarmin)
        assertEquals(listOf(-start), FitImport.importsReplacedBy(listOf(activity(9, start + 5, 4990.0)), stored))
        assertEquals(emptyList<Long>(), FitImport.importsReplacedBy(listOf(activity(9, start + 3600, 5000.0)), stored))
        // An import never replaces another import.
        assertEquals(emptyList<Long>(), FitImport.importsReplacedBy(listOf(imported.copy(id = 1)), stored))
    }
}
