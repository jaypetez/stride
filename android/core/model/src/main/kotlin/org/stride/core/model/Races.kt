package org.stride.core.model

import kotlinx.serialization.Serializable

/** The user's verdict on whether a run was a race (RACE-016). It always wins over the scorer. */
@Serializable
enum class RaceVerdict {
    CONFIRMED,
    REJECTED
}

/**
 * One scored run on the Races screen: a race, or a near-miss the user can confirm. [isRace] is the final
 * verdict (the user's [override] when set, else the scorer's [detectedIsRace]). Numbers come from core:science.
 */
@Serializable
data class RaceEntry(
    val activityId: Long,
    val name: String,
    /** Local calendar day, YYYY-MM-DD. */
    val date: String,
    val startEpochSec: Long,
    val distanceM: Double,
    val movingTimeSec: Double,
    val elapsedTimeSec: Double,
    /** Daniels VDOT of the effort; 0 when pace isn't trusted. */
    val vdot: Double,
    /** Scorer confidence, 0..1. */
    val score: Double,
    val isRace: Boolean,
    val detectedIsRace: Boolean,
    val override: RaceVerdict? = null,
    /** Why the scorer thinks so, strongest signal first. */
    val reasons: List<String> = emptyList()
) {
    val decidedByUser: Boolean get() = override != null

    /** The race clock: elapsed time, or moving time when there is none. */
    val raceTimeSec: Double get() = if (elapsedTimeSec > 0) elapsedTimeSec else movingTimeSec
}

/** The standard distances Stride keeps personal records for (mirrors core:science PrDistance). */
@Serializable
enum class RecordDistance(val key: String, val meters: Double) {
    M400("400m", 400.0),
    K1("1k", 1000.0),
    MILE("1mi", 1609.344),
    K5("5k", 5000.0),
    K10("10k", 10000.0),
    HALF("half", 21097.5),
    MARATHON("marathon", 42195.0);

    companion object {
        fun fromKey(key: String): RecordDistance? = entries.firstOrNull { it.key == key }
    }
}

/** One effort that set a PR: a stretch of a run (`segment`) or a whole race. */
@Serializable
data class RecordEffort(
    val timeSec: Double,
    val activityId: Long,
    val activityName: String,
    /** Local calendar day, YYYY-MM-DD. */
    val date: String,
    val isRace: Boolean
)

/** The record for one distance: the current [best] and the PR progression, oldest first. */
@Serializable
data class PersonalRecordEntry(
    val distance: RecordDistance,
    val best: RecordEffort,
    val history: List<RecordEffort>,
    /** Set within the last week (the medal moment). */
    val isNew: Boolean,
    /** Seconds the current PR took off the previous one; null for a first effort. */
    val improvementSec: Double? = null
)

/** The PR table: one entry per distance with an effort, plus the distances still to run. */
@Serializable
data class PersonalRecordsTable(val records: List<PersonalRecordEntry> = emptyList(), val missing: List<RecordDistance> = emptyList())
