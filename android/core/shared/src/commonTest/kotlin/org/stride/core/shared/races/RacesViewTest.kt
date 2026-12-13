package org.stride.core.shared.races

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.shared.runs.RaceVerdictRow

/** IOS-043: the Races & records screen's values, the same on every target as Android's core:data mapping. */
class RacesViewTest {
    private fun result(id: Long, date: String, isRace: Boolean, distanceM: Double = 5000.0, elapsed: Double = 1250.0) =
        StoredRaceResult(
            activityId = id,
            date = date,
            startDate = "${date}T08:00:00Z",
            startEpochSec = id * 1000,
            name = "Run $id",
            sport = "RUN",
            distanceM = distanceM,
            movingTimeSec = elapsed - 10,
            elapsedTimeSec = elapsed,
            vdot = 40.0,
            score = if (isRace) 0.8 else 0.35,
            isRace = isRace,
            reasons = "Watch marked it as a race\nNear a standard distance",
            detectedAt = "2026-11-01T00:00:00Z"
        )

    private fun effort(id: Long, distance: String, timeSec: Double, date: String) = StoredBestEffort(
        activityId = id,
        distance = distance,
        meters = 0.0,
        timeSec = timeSec,
        activityName = "Run $id",
        date = date,
        startDate = "${date}T08:00:00Z",
        startOffsetSec = 30.0
    )

    @Test
    fun theUsersVerdictAlwaysWinsAndRacesAreNewestFirst() {
        val results = listOf(
            result(1, "2026-10-01", isRace = true),
            result(2, "2026-10-08", isRace = false),
            result(3, "2026-10-15", isRace = true)
        )
        val races = RacesView.races(
            results,
            listOf(RaceVerdictRow(2, "confirmed"), RaceVerdictRow(3, "rejected"), RaceVerdictRow(9, "confirmed"))
        )
        assertEquals(listOf(3L, 2L, 1L), races.map { it.activityId })
        assertEquals(listOf(false, true, true), races.map { it.isRace })
        assertEquals(listOf(true, false, true), races.map { it.detectedIsRace })
        assertEquals(listOf("rejected", "confirmed", null), races.map { it.verdict })
        assertEquals(listOf(true, true, false), races.map { it.decidedByUser })
        assertEquals(listOf("Watch marked it as a race", "Near a standard distance"), races[0].reasons)
        assertEquals(1250.0, races[0].raceTimeSec)
    }

    @Test
    fun anUnknownVerdictIsIgnored() {
        val races = RacesView.races(listOf(result(1, "2026-10-01", isRace = true)), listOf(RaceVerdictRow(1, "maybe")))
        assertTrue(races.single().isRace)
        assertNull(races.single().verdict)
    }

    @Test
    fun foldsSegmentEffortsAndConfirmedRacesIntoRecords() {
        val efforts = listOf(
            effort(1, "5k", 1300.0, "2026-10-01"),
            effort(2, "5k", 1280.0, "2026-10-20"),
            effort(2, "1k", 240.0, "2026-10-20"),
            effort(4, "bogus", 100.0, "2026-10-20")
        )
        // A confirmed 5 km race faster than every segment: its whole-race time is the PR.
        val results = listOf(result(3, "2026-10-28", isRace = false, elapsed = 1250.0))
        val table = RacesView.personalRecords(efforts, results, listOf(RaceVerdictRow(3, "confirmed")), "2026-10-30")
        assertEquals(listOf("1k", "5k"), table.records.map { it.distanceKey })
        val fiveK = table.records[1]
        assertEquals(1250.0, fiveK.best.timeSec)
        assertTrue(fiveK.best.isRace)
        assertEquals(listOf(1L, 2L, 3L), fiveK.history.map { it.activityId })
        assertTrue(fiveK.isNew)
        assertEquals(30.0, fiveK.improvementSec)
        assertEquals(30.0, fiveK.gainSec)
        assertNull(table.records[0].gainSec)
        assertFalse(table.records[0].best.isRace)
        assertEquals(listOf("400m", "1mi", "10k", "half", "marathon"), table.missing)
    }

    @Test
    fun aRejectedRaceLosesOnlyItsWholeRaceTime() {
        val efforts = listOf(effort(3, "5k", 1290.0, "2026-10-28"))
        val results = listOf(result(3, "2026-10-28", isRace = true, elapsed = 1250.0))
        val kept = RacesView.personalRecords(efforts, results, emptyList(), "2026-11-30")
        assertEquals(1250.0, kept.records.single().best.timeSec)
        assertFalse(kept.records.single().isNew)
        val rejected = RacesView.personalRecords(efforts, results, listOf(RaceVerdictRow(3, "rejected")), "2026-11-30")
        assertEquals(1290.0, rejected.records.single().best.timeSec)
        assertFalse(rejected.records.single().best.isRace)
    }

    @Test
    fun effortsAfterTheReferenceDayDoNotCount() {
        val table = RacesView.personalRecords(listOf(effort(1, "5k", 1300.0, "2026-12-01")), emptyList(), emptyList(), "2026-11-30")
        assertTrue(table.records.isEmpty())
        assertEquals(7, table.missing.size)
    }

    @Test
    fun formatsEffortTimes() {
        assertEquals("20:35", RacesView.effortTime(1235.0))
        assertEquals("1:36:05", RacesView.effortTime(5765.0))
        assertEquals("0:30", RacesView.effortTime(29.6))
    }
}
