package org.stride.core.data.sync

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * When the morning report runs (MVP-028): at the next occurrence of the chosen time, then every [RETRY_INTERVAL] until
 * last night's sleep is in, for at most [WINDOW] after the first run's time. Pure, so the maths is tested with a fake
 * clock across midnight and daylight-saving changes.
 */
object MorningSchedule {
    val RETRY_INTERVAL: Duration = Duration.ofMinutes(30)
    val WINDOW: Duration = Duration.ofHours(3)
    private const val SECONDS_PER_MINUTE = 60L

    /** [minuteOfDay] (minutes after local midnight) as a time of day. */
    fun timeOf(minuteOfDay: Int): LocalTime = LocalTime.ofSecondOfDay(minuteOfDay * SECONDS_PER_MINUTE)

    /**
     * The first instant after [now] that the wall clock in [zone] reads [time]: today's when still ahead, else
     * tomorrow's. On a spring-forward day a time inside the gap moves forward by the gap (02:30 → 03:30); on a
     * fall-back day a repeated time is its first occurrence.
     */
    fun nextOccurrence(time: LocalTime, now: Instant, zone: ZoneId): Instant {
        val today = now.atZone(zone).toLocalDate()
        val candidate = ZonedDateTime.of(today, time, zone).toInstant()
        return if (candidate.isAfter(now)) candidate else ZonedDateTime.of(today.plusDays(1), time, zone).toInstant()
    }

    /** The next try after a run at [now] found no sleep, or null when it would fall after the window ([windowStart] + 3 h). */
    fun nextRetry(windowStart: Instant, now: Instant): Instant? {
        val next = now.plus(RETRY_INTERVAL)
        return if (next.isAfter(windowStart.plus(WINDOW))) null else next
    }
}
