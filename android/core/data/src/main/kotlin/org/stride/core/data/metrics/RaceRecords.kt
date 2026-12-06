package org.stride.core.data.metrics

import org.stride.core.database.entity.BestEffortEntity
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.model.PersonalRecordEntry
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RaceEntry
import org.stride.core.model.RaceVerdict as AppVerdict
import org.stride.core.model.RecordDistance
import org.stride.core.model.RecordEffort
import org.stride.core.science.model.Activity as SciActivity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.SportType as SciSport
import org.stride.core.science.race.EffortMethod
import org.stride.core.science.race.PersonalBestEffort
import org.stride.core.science.race.PrDistance
import org.stride.core.science.race.RACE_CANDIDATE_SCORE
import org.stride.core.science.race.RACE_VDOT_WINDOW_DAYS
import org.stride.core.science.race.RaceContext
import org.stride.core.science.race.RaceOverride
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.RaceVerdict
import org.stride.core.science.race.ResolvedRaceResult
import org.stride.core.science.race.buildPersonalRecords
import org.stride.core.science.race.detectRace
import org.stride.core.science.race.raceEfforts
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.race.toEffortRef
import org.stride.core.science.race.toRaceResult

/*
 * Races and personal records over Room (RACE-016). Every number comes from core:science (detectRace,
 * resolveRaceResults, bestEfforts, buildPersonalRecords); this file only maps rows to and from it.
 */

private const val SECONDS_PER_DAY = 86_400L
private const val REASON_SEPARATOR = "\n"
private val RUN_TYPES = setOf(SciSport.RUN, SciSport.TRAIL_RUN, SciSport.TREADMILL_RUN)

/** A science activity paired with its start, so the history window is found without re-parsing ISO dates. */
internal data class TimedActivity(val startEpochSec: Long, val activity: SciActivity)

/**
 * Same output as core:science `detectRaceResults`, but each run only scans the activities in its 56-day
 * look-back window instead of the whole history (the scorer ignores the rest anyway), so years of runs stay
 * linear. [activities] must be oldest first. `RaceRecordsTest` checks it against `detectRaceResults`.
 */
internal fun detectRaceResultsWindowed(
    activities: List<TimedActivity>,
    profile: AthleteProfile,
    overriddenIds: Set<String>,
    detectedAt: String
): List<RaceResult> {
    val window = RACE_VDOT_WINDOW_DAYS * SECONDS_PER_DAY
    var from = 0
    val out = mutableListOf<RaceResult>()
    for ((i, timed) in activities.withIndex()) {
        while (from < i && activities[from].startEpochSec < timed.startEpochSec - window) from++
        val a = timed.activity
        if (a.sportType !in RUN_TYPES) continue
        // Later runs never count (the scorer only looks back), and it skips the run itself.
        val history = activities.subList(from, i + 1).map { it.activity }
        val d = detectRace(a, RaceContext(profile = profile, history = history))
        if (d.isRace || d.score >= RACE_CANDIDATE_SCORE || a.id in overriddenIds) out += toRaceResult(a, d, detectedAt)
    }
    return out.sortedWith(compareBy<RaceResult> { it.startDate }.thenBy { it.activityId })
}

internal fun RaceResult.toEntity(startEpochSec: Long, sport: String) = RaceResultEntity(
    activityId = activityId.toLong(),
    date = date,
    startDate = startDate,
    startEpochSec = startEpochSec,
    name = name,
    sport = sport,
    distanceM = distance,
    movingTimeSec = movingTime,
    elapsedTimeSec = elapsedTime,
    vdot = vdot,
    score = score,
    isRace = isRace,
    reasons = reasons.joinToString(REASON_SEPARATOR),
    detectedAt = detectedAt
)

internal fun RaceResultEntity.toScience() = RaceResult(
    activityId = activityId.toString(),
    date = date,
    startDate = startDate,
    name = name,
    source = ActivitySource.UPLOAD,
    sportType = runCatching { org.stride.core.model.SportType.valueOf(sport) }
        .getOrDefault(org.stride.core.model.SportType.OTHER)
        .toScience(),
    distance = distanceM,
    movingTime = movingTimeSec,
    elapsedTime = elapsedTimeSec,
    vdot = vdot,
    score = score,
    isRace = isRace,
    reasons = if (reasons.isEmpty()) emptyList() else reasons.split(REASON_SEPARATOR),
    detectedAt = detectedAt
)

internal fun RaceOverrideEntity.toScience(): RaceOverride? {
    val v = when (verdict) {
        "confirmed" -> RaceVerdict.CONFIRMED
        "rejected" -> RaceVerdict.REJECTED
        else -> return null
    }
    return RaceOverride(activityId = activityId.toString(), verdict = v, setAt = setAt)
}

internal fun AppVerdict.storageKey(): String = if (this == AppVerdict.CONFIRMED) "confirmed" else "rejected"

/** Scorer results with the user's overrides applied (core:science `resolveRaceResults`). */
internal fun resolve(results: List<RaceResultEntity>, overrides: List<RaceOverrideEntity>): List<ResolvedRaceResult> =
    resolveRaceResults(results.map { it.toScience() }, overrides.mapNotNull { it.toScience() })

/** The screen model, newest first. */
internal fun List<ResolvedRaceResult>.toEntries(startById: Map<Long, Long>): List<RaceEntry> = map { r ->
    val id = r.activityId.toLong()
    RaceEntry(
        activityId = id,
        name = r.name,
        date = r.date,
        startEpochSec = startById[id] ?: 0L,
        distanceM = r.distance,
        movingTimeSec = r.movingTime,
        elapsedTimeSec = r.elapsedTime,
        vdot = r.vdot,
        score = r.score,
        isRace = r.isRace,
        detectedIsRace = r.detectedIsRace,
        override = r.override?.let { if (it == RaceVerdict.CONFIRMED) AppVerdict.CONFIRMED else AppVerdict.REJECTED },
        reasons = r.reasons
    )
}.sortedByDescending { it.startEpochSec }

internal fun PersonalBestEffort.toEntity() = BestEffortEntity(
    activityId = activityId.toLong(),
    distance = distance.key,
    meters = meters,
    timeSec = timeSec,
    activityName = activityName,
    date = date,
    startDate = startDate,
    startOffsetSec = startOffsetSec
)

internal fun BestEffortEntity.toScience(): PersonalBestEffort? {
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

/**
 * The PR table: the segment-effort ledger plus whole-race times of the resolved races (a rejected race loses
 * only its whole-race time), folded by core:science `buildPersonalRecords` as of [asOf].
 */
internal fun personalRecords(efforts: List<BestEffortEntity>, races: List<ResolvedRaceResult>, asOf: String): PersonalRecordsTable {
    val all = efforts.mapNotNull { it.toScience() } + raceEfforts(races.map { it.toEffortRef() })
    val table = buildPersonalRecords(all, asOf)
    fun PersonalBestEffort.toModel() = RecordEffort(
        timeSec = timeSec,
        activityId = activityId.toLong(),
        activityName = activityName,
        date = date,
        isRace = method == EffortMethod.RACE
    )
    return PersonalRecordsTable(
        records = table.records.mapNotNull { r ->
            val distance = RecordDistance.fromKey(r.distance.key) ?: return@mapNotNull null
            PersonalRecordEntry(
                distance = distance,
                best = r.best.toModel(),
                history = r.history.map { it.toModel() },
                isNew = r.isNew,
                improvementSec = r.improvementSec
            )
        },
        missing = table.missing.mapNotNull { RecordDistance.fromKey(it.key) }
    )
}
