package org.stride.core.data.sync

import java.time.Duration
import org.stride.core.datastore.FitFailure
import org.stride.core.datastore.FitUnanswered

/** What asking for one run's detail again came to. */
enum class DetailsRetry {
    /** Laps, streams and route are stored, and the run is computed with them. */
    LOADED,
    OFFLINE,

    /** Garmin asks to wait. */
    BUSY,

    /** No Garmin key, or one that no longer works. */
    KEY,

    /** Garmin has no file for the run, or one Stride cannot read. */
    UNAVAILABLE
}

/** "Try again" on a run whose detail is missing; [GarminSyncer] implements it. */
fun interface RunDetailsLoader {
    /** Downloads the FIT file of [activityId] now, however often it failed before, and counts its tries from the start again. */
    suspend fun retryDetails(activityId: Long): DetailsRetry
}

/**
 * When a sync asks again for a FIT file that failed, so runs Garmin has no file for are not downloaded for ever. The
 * numbers are engineering defaults.
 */
object FitRetry {
    /** Downloads of one file before the sync stops asking. The run page can still ask. */
    const val MAX_TRIES = 5

    /** The wait after the first failure; it doubles with each one. Under a day, so the next daily sync tries once more. */
    val FIRST_GAP: Duration = Duration.ofHours(12)

    /** Comes before a file with no tries: that one did fail, and counts from the start again because the user asked for it. */
    private const val NEVER_FAILED = -1

    private fun gapSec(tries: Int): Long = FIRST_GAP.seconds shl (tries - 1).coerceIn(0, MAX_TRIES)

    fun isDue(failure: FitFailure, nowEpochSec: Long): Boolean {
        val last = failure.lastEpochSec
        // A time ahead of the clock means the clock was moved back: waiting for it could take years.
        return failure.tries < MAX_TRIES && (last == null || last > nowEpochSec || nowEpochSec - last >= gapSec(failure.tries))
    }

    /** Unanswered requests after which a file is asked for less often: a lost signal is over by then. */
    const val QUICK_RETRIES = 2

    /**
     * Unanswered requests for one file before the sync stops asking, about two weeks after the first. More than
     * [MAX_TRIES], as a lost connection can be the reason. The run page can still ask.
     */
    const val MAX_UNANSWERED = 7

    /**
     * The wait for a file that keeps getting no answer; it doubles with each one. Under a day, so a daily sync that runs a
     * little early still asks.
     */
    val UNANSWERED_GAP: Duration = Duration.ofHours(20)

    private fun unansweredGapSec(times: Int): Long =
        if (times <= QUICK_RETRIES) 0 else UNANSWERED_GAP.seconds shl (times - QUICK_RETRIES - 1).coerceAtMost(MAX_UNANSWERED)

    /** The next sync asks again after the first [QUICK_RETRIES] unanswered requests, then less and less often, then none does. */
    fun isDue(unanswered: FitUnanswered, nowEpochSec: Long): Boolean {
        val since = nowEpochSec - unanswered.lastEpochSec
        return unanswered.times < MAX_UNANSWERED && (since < 0 || since >= unansweredGapSec(unanswered.times))
    }

    /**
     * [missing] in the order to fetch it: what never failed as it came, then what is due again, fewest failures first.
     * Files that got no answer last time ([unanswered]) go behind all of those, the longest ago first, so ones that always
     * time out cannot hold up the others.
     */
    fun queue(
        missing: List<Long>,
        failures: Map<Long, FitFailure>,
        nowEpochSec: Long,
        unanswered: Map<Long, FitUnanswered> = emptyMap()
    ): List<Long> = missing
        .filter { id -> failures[id]?.let { isDue(it, nowEpochSec) } != false && unanswered[id]?.let { isDue(it, nowEpochSec) } != false }
        .sortedWith(compareBy({ unanswered[it]?.lastEpochSec ?: Long.MIN_VALUE }, { failures[it]?.tries ?: NEVER_FAILED }))
}
