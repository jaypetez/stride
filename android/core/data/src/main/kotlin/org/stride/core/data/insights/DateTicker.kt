package org.stride.core.data.insights

import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import org.stride.core.common.StrideClock

/** Longest wait between checks, should a changed clock or time zone not be announced ([StrideClock.changes]). */
const val DATE_POLL_MS: Long = 15 * 60 * 1000L

/**
 * The local date now, and again each time it changes (AUD-031). Screens combine it in so
 * one left open past midnight moves to the new day without user action. Wakes just after
 * the next local midnight, at once when the clock or the time zone is changed (#1187), and at least every [maxPollMs].
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun StrideClock.dates(maxPollMs: Long = DATE_POLL_MS): Flow<LocalDate> = changes.onStart { emit(Unit) }.transformLatest {
    while (true) {
        val now = now()
        val zone = zone()
        val today = now.atZone(zone).toLocalDate()
        emit(today)
        val nextMidnight = today.plusDays(1).atStartOfDay(zone).toInstant()
        val untilMidnightMs = Duration.between(now, nextMidnight).toMillis() + 1
        delay(untilMidnightMs.coerceIn(1, maxPollMs))
    }
}.distinctUntilChanged()
