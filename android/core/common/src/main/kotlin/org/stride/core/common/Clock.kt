package org.stride.core.common

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Injectable clock so "today" is deterministic in tests, screenshots and demo
 * mode (mirrors STRIDE_NOW / deps.nowIso in packages/core).
 */
interface StrideClock {
    fun now(): Instant

    fun zone(): ZoneId

    fun today(): LocalDate = now().atZone(zone()).toLocalDate()

    /**
     * This instant as ISO text in the phone's zone. The engine reads the day as its first ten characters, which in UTC
     * is tomorrow on an evening in America and yesterday on a morning in New Zealand.
     */
    fun nowLocalIso(): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now().atZone(zone()))
}

class SystemStrideClock : StrideClock {
    override fun now(): Instant = Instant.now()

    override fun zone(): ZoneId = ZoneId.systemDefault()
}

class FixedStrideClock(private val instant: Instant, private val zoneId: ZoneId = ZoneId.of("UTC")) : StrideClock {
    override fun now(): Instant = instant

    override fun zone(): ZoneId = zoneId
}
