package org.stride.core.testing

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.stride.core.common.StrideClock

/** A settable clock for tests. Defaults to the same instant the demo dataset is pinned to. */
class FakeStrideClock(var instant: Instant = DEFAULT_NOW, var zoneId: ZoneId = ZoneId.of("UTC")) : StrideClock {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The phone changes its time zone and says so. Setting [zoneId] alone changes it without a word. */
    fun moveTo(zone: ZoneId) {
        zoneId = zone
        changes.tryEmit(Unit)
    }

    override fun now(): Instant = instant

    override fun zone(): ZoneId = zoneId

    companion object {
        val DEFAULT_NOW: Instant = Instant.parse("2026-11-01T07:00:00Z")
    }
}
