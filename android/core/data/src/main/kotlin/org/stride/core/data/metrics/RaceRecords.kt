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
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.race.EffortMethod
import org.stride.core.science.race.PersonalBestEffort
import org.stride.core.science.race.PrDistance
import org.stride.core.science.race.RaceOverride
import org.stride.core.science.race.RaceResult
import org.stride.core.science.race.RaceVerdict
import org.stride.core.science.race.ResolvedRaceResult
import org.stride.core.science.race.buildPersonalRecords
import org.stride.core.science.race.raceEfforts
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.race.toEffortRef

/*
 * Races and personal records over Room (RACE-016). Every number comes from core:science (detectRace,
 * resolveRaceResults, bestEfforts, buildPersonalRecords); this file only maps rows to and from it.
 */

private const val REASON_SEPARATOR = "\n"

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
