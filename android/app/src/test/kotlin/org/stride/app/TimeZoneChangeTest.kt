package org.stride.app

import java.time.Instant
import kotlin.test.assertEquals
import org.junit.Test
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.datastore.UserSettings

/** The morning report after a flight: moved when it is on, and left alone when that cannot be known. */
class TimeZoneChangeTest {
    private val moved = mutableListOf<Int>()

    private val scheduler = object : MorningReportScheduling {
        override fun schedule(minuteOfDay: Int) {
            moved += minuteOfDay
        }

        override fun ensureScheduled(minuteOfDay: Int) = error("not on a time zone change")

        override fun scheduleNext(at: Instant, windowStart: Instant) = error("not on a time zone change")

        override fun cancel() = error("not on a time zone change")
    }

    @Test
    fun theReportMovesOnlyWhenItIsOn() {
        scheduler.moveToNewZone(UserSettings())
        assertEquals(emptyList(), moved, "off")
        scheduler.moveToNewZone(UserSettings(morningReportEnabled = true, morningReportMinute = 400))
        assertEquals(listOf(400), moved)
    }

    @Test
    fun unreadableSettingsLeaveTheRunAsItIs() {
        scheduler.moveToNewZone(null)
        assertEquals(emptyList(), moved)
    }
}
