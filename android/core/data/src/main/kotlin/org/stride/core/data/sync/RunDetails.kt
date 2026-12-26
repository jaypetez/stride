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
    /** Downloads the FIT file of [activityId] now, however often it failed before. */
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

    private fun gapSec(tries: Int): Long = FIRST_GAP.seconds shl (tries - 1).coerceIn(0, MAX_TRIES)

    fun isDue(failure: FitFailure, nowEpochSec: Long): Boolean {
        val last = failure.lastEpochSec
        // A time ahead of the clock means the clock was moved back: waiting for it could take years.
        return failure.tries < MAX_TRIES && (last == null || last > nowEpochSec || nowEpochSec - last >= gapSec(failure.tries))
    }

    /** Unanswered requests after which a file is asked for less often: a lost signal is over by then. */
    const val QUICK_RETRIES = 2

    /** The wait for a file that keeps getting no answer. Under a day, so a daily sync that runs a little early still asks. */
    val UNANSWERED_GAP: Duration = Duration.ofHours(20)

    /** The next sync asks again after the first [QUICK_RETRIES] unanswered requests, then one each [UNANSWERED_GAP] does. */
    fun isDue(unanswered: FitUnanswered, nowEpochSec: Long): Boolean {
        val since = nowEpochSec - unanswered.lastEpochSec
        return unanswered.times <= QUICK_RETRIES || since < 0 || since >= UNANSWERED_GAP.seconds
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
        .sortedWith(compareBy({ unanswered[it]?.lastEpochSec ?: Long.MIN_VALUE }, { failures[it]?.tries ?: 0 }))
}
