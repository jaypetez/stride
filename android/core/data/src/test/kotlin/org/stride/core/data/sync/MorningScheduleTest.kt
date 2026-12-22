package org.stride.core.data.sync

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The morning report's times (MVP-028): next occurrence across midnight and DST, and the 3-hour retry window. */
class MorningScheduleTest {
    private val london = ZoneId.of("Europe/London")
    private val newYork = ZoneId.of("America/New_York")
    private val at0630 = LocalTime.of(6, 30)

    private fun next(time: LocalTime, now: String, zone: ZoneId) = MorningSchedule.nextOccurrence(time, Instant.parse(now), zone)

    @Test
    fun theDefaultIs0630() {
        assertEquals(at0630, MorningSchedule.timeOf(390))
        assertEquals(LocalTime.MIDNIGHT, MorningSchedule.timeOf(0))
        assertEquals(LocalTime.of(23, 59), MorningSchedule.timeOf(1439))
    }

    @Test
    fun beforeTheTimeItIsTodayAndAfterItTomorrow() {
        assertEquals(Instant.parse("2026-12-20T06:30:00Z"), next(at0630, "2026-12-20T05:00:00Z", london))
        assertEquals(Instant.parse("2026-12-21T06:30:00Z"), next(at0630, "2026-12-20T07:00:00Z", london))
        // Exactly at the time: that run is happening now, so the next one is tomorrow's.
        assertEquals(Instant.parse("2026-12-21T06:30:00Z"), next(at0630, "2026-12-20T06:30:00Z", london))
    }

    @Test
    fun acrossMidnightAndTheYear() {
        // 23:59 local on New Year's Eve in New York (UTC−5) → 06:30 local on 1 January.
        assertEquals(Instant.parse("2027-01-01T11:30:00Z"), next(at0630, "2027-01-01T04:59:00Z", newYork))
        // A late time set after midnight UTC but before it locally: still "today" in the phone's zone.
        assertEquals(Instant.parse("2026-12-21T04:45:00Z"), next(LocalTime.of(23, 45), "2026-12-21T02:00:00Z", newYork))
    }

    @Test
    fun springForwardKeepsTheWallClockTime() {
        // London goes to BST at 01:00 UTC on 2027-03-28: 06:30 local is then 05:30 UTC, the day before 06:30 UTC.
        assertEquals(Instant.parse("2027-03-27T06:30:00Z"), next(at0630, "2027-03-27T00:00:00Z", london))
        assertEquals(Instant.parse("2027-03-28T05:30:00Z"), next(at0630, "2027-03-27T07:00:00Z", london))
        // A time inside the skipped hour moves forward by the gap: 01:30 local does not exist, 02:30 BST does.
        assertEquals(Instant.parse("2027-03-28T01:30:00Z"), next(LocalTime.of(1, 30), "2027-03-27T12:00:00Z", london))
    }

    @Test
    fun fallBackKeepsTheWallClockTime() {
        // New York goes back to EST on 2026-11-01: 06:30 is 10:30 UTC on the Saturday, 11:30 UTC on the Sunday.
        assertEquals(Instant.parse("2026-11-01T11:30:00Z"), next(at0630, "2026-10-31T12:00:00Z", newYork))
        // 01:30 happens twice that night: the first one (EDT, 05:30 UTC).
        assertEquals(Instant.parse("2026-11-01T05:30:00Z"), next(LocalTime.of(1, 30), "2026-10-31T12:00:00Z", newYork))
    }

    @Test
    fun retriesEvery30MinutesForThreeHours() {
        val start = Instant.parse("2026-12-20T06:30:00Z")
        val tries = generateSequence(start) { MorningSchedule.nextRetry(start, it) }.toList()
        // 06:30, 07:00, … 09:30: seven tries, the last exactly three hours after the first.
        assertEquals(7, tries.size)
        assertEquals(Instant.parse("2026-12-20T09:30:00Z"), tries.last())
        // A run that started late (the phone was offline) keeps the window of its time.
        assertEquals(Instant.parse("2026-12-20T09:20:00Z"), MorningSchedule.nextRetry(start, Instant.parse("2026-12-20T08:50:00Z")))
        assertNull(MorningSchedule.nextRetry(start, Instant.parse("2026-12-20T09:01:00Z")))
    }
}
