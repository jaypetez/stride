package org.stride.core.shared.races

import kotlinx.serialization.Serializable
import org.stride.core.model.SportType
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.race.EffortMethod
import org.stride.core.science.race.PersonalBestEffort
import org.stride.core.science.race.PrDistance
import org.stride.core.science.race.RaceOverride
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.RaceVerdict
import org.stride.core.science.race.ResolvedRaceResult
import org.stride.core.science.race.buildPersonalRecords
import org.stride.core.science.race.formatEffortTime
import org.stride.core.science.race.raceEfforts
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.race.toEffortRef
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.runs.RaceVerdictRow

/*
 * What the Races & records screen shows (IOS-043, RACE-016): the scored runs with the user's verdicts applied, and
 * the personal-record table. The same mapping as Android's core:data `RaceRecords.kt` over the same stored rows
 * (`race_result`, `race_override`, `best_effort`), on core:science's `resolveRaceResults`, `raceEfforts` and
 * `buildPersonalRecords`; Android's `RacesParityTest` holds it to the Android screen on the demo season. The iOS app
 * draws these values and does no maths of its own (ADR 0012).
 */

/** A stored `race_result` row, as both apps store it (reasons joined by a newline). */
@Serializable
data class StoredRaceResult(
    val activityId: Long,
    val date: String,
    val startDate: String,
    val startEpochSec: Long,
    val name: String,
    val sport: String,
    val distanceM: Double,
    val movingTimeSec: Double,
    val elapsedTimeSec: Double,
    val vdot: Double,
    val score: Double,
    val isRace: Boolean,
    val reasons: String,
    val detectedAt: String
)

/** A stored `best_effort` row: a run's fastest stretch over a standard distance. */
@Serializable
data class StoredBestEffort(
    val activityId: Long,
    val distance: String,
    val meters: Double,
    val timeSec: Double,
    val activityName: String,
    val date: String,
    val startDate: String,
    val startOffsetSec: Double? = null
)

/** One scored run on the Races screen, after the user's verdict (Android's `RaceEntry`). */
data class RacesEntry(
    val activityId: Long,
    val name: String,
    /** Local calendar day, YYYY-MM-DD. */
    val date: String,
    val startEpochSec: Long,
    val distanceM: Double,
    /** The race clock: elapsed time, or moving time when there is none. */
    val raceTimeSec: Double,
    /** Daniels VDOT of the effort; 0 when pace isn't trusted. */
    val vdot: Double,
    /** Scorer confidence, 0..1. */
    val score: Double,
    /** The final verdict: the user's when set, else the scorer's. */
    val isRace: Boolean,
    val detectedIsRace: Boolean,
    /** The user's verdict, "confirmed" or "rejected"; null when the scorer decided. */
    val verdict: String?,
    /** Why the scorer thinks so, strongest signal first. */
    val reasons: List<String>
) {
    val decidedByUser: Boolean get() = verdict != null
}

/** One effort that set a PR: a stretch of a run or a whole race. */
data class RacesEffort(
    val timeSec: Double,
    val activityId: Long,
    val activityName: String,
    /** Local calendar day, YYYY-MM-DD. */
    val date: String,
    val isRace: Boolean
)

/** The record for one distance (`distanceKey`: "400m", "1k", "1mi", "5k", "10k", "half", "marathon"). */
data class RacesRecord(
    val distanceKey: String,
    val best: RacesEffort,
    /** Every PR ever set at this distance, oldest first; the last one is [best]. */
    val history: List<RacesEffort>,
    /** Set within the last week. */
    val isNew: Boolean,
    /** Seconds the current PR took off the previous one; null for a first effort. */
    val improvementSec: Double?
) {
    /** The improvement the screen shows: only a real gain (Android shows none for zero). */
    val gainSec: Double? get() = improvementSec?.takeIf { it > 0 }
}

/** The PR table: one record per distance with an effort, then the distance keys still to run. */
data class RacesRecordTable(val records: List<RacesRecord>, val missing: List<String>)

object RacesView {
    private const val REASON_SEPARATOR = "\n"
    private const val CONFIRMED = "confirmed"
    private const val REJECTED = "rejected"

    /** Scored runs with the user's verdicts applied, newest first (Android `RaceRepository.observeRaces`). */
    fun races(results: List<StoredRaceResult>, overrides: List<RaceVerdictRow>): List<RacesEntry> {
        val starts = results.associate { it.activityId to it.startEpochSec }
        return resolve(results, overrides).map { r ->
            val id = r.activityId.toLong()
            RacesEntry(
                activityId = id,
                name = r.name,
                date = r.date,
                startEpochSec = starts[id] ?: 0L,
                distanceM = r.distance,
                raceTimeSec = if (r.elapsedTime > 0) r.elapsedTime else r.movingTime,
                vdot = r.vdot,
                score = r.score,
                isRace = r.isRace,
                detectedIsRace = r.detectedIsRace,
                verdict = r.override?.let { if (it == RaceVerdict.CONFIRMED) CONFIRMED else REJECTED },
                reasons = r.reasons
            )
        }.sortedByDescending { it.startEpochSec }
    }

    /**
     * The PR table as of [asOf] (YYYY-MM-DD): the segment-effort ledger plus whole-race times of the resolved races
     * (a rejected race loses only its whole-race time) (Android `RaceRepository.observePersonalRecords`).
     */
    fun personalRecords(
        efforts: List<StoredBestEffort>,
        results: List<StoredRaceResult>,
        overrides: List<RaceVerdictRow>,
        asOf: String
    ): RacesRecordTable = personalRecords(efforts, resolve(results, overrides), asOf)

    /** As above, from the [races] with the user's verdicts applied. */
    internal fun personalRecords(efforts: List<StoredBestEffort>, races: List<ResolvedRaceResult>, asOf: String): RacesRecordTable {
        val all = efforts.mapNotNull { it.toScience() } + raceEfforts(races.map { it.toEffortRef() })
        val table = buildPersonalRecords(all, asOf)
        return RacesRecordTable(
            records = table.records.map { r ->
                RacesRecord(
                    distanceKey = r.distance.key,
                    best = r.best.toEffort(),
                    history = r.history.map { it.toEffort() },
                    isNew = r.isNew,
                    improvementSec = r.improvementSec
                )
            },
            missing = table.missing.map { it.key }
        )
    }

    /** A race or PR time, "20:35" or "1:36:05" (Android's `formatEffortTime`). */
    fun effortTime(seconds: Double): String = formatEffortTime(seconds)

    /** The stored results with the user's verdicts applied (core:science `resolveRaceResults`), in stored order. */
    fun resolve(results: List<StoredRaceResult>, overrides: List<RaceVerdictRow>): List<ResolvedRaceResult> =
        resolveRaceResults(results.map { it.toScience() }, overrides.mapNotNull { it.toScience() })

    private fun StoredRaceResult.toScience() = RaceResult(
        activityId = activityId.toString(),
        date = date,
        startDate = startDate,
        name = name,
        source = ActivitySource.UPLOAD,
        sportType = (SportType.entries.firstOrNull { it.name == sport } ?: SportType.OTHER).toScience(),
        distance = distanceM,
        movingTime = movingTimeSec,
        elapsedTime = elapsedTimeSec,
        vdot = vdot,
        score = score,
        isRace = isRace,
        reasons = if (reasons.isEmpty()) emptyList() else reasons.split(REASON_SEPARATOR),
        detectedAt = detectedAt
    )

    private fun RaceVerdictRow.toScience(): RaceOverride? {
        val v = when (verdict) {
            CONFIRMED -> RaceVerdict.CONFIRMED
            REJECTED -> RaceVerdict.REJECTED
            else -> return null
        }
        return RaceOverride(activityId = activityId.toString(), verdict = v, setAt = "")
    }

    private fun StoredBestEffort.toScience(): PersonalBestEffort? {
        val d = PrDistance.fromKey(distance) ?: return null
        return PersonalBestEffort(
            distance = d,
            meters = d.meters,
            timeSec = timeSec,
            method = EffortMethod.SEGMENT,
            activityId = activityId.toString(),
            activityName = activityName,
            date = date,
            startDate = startDate,
            startOffsetSec = startOffsetSec
        )
    }

    private fun PersonalBestEffort.toEffort() = RacesEffort(
        timeSec = timeSec,
        activityId = activityId.toLong(),
        activityName = activityName,
        date = date,
        isRace = method == EffortMethod.RACE
    )
}
