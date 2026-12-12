package org.stride.core.shared.garmin

import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import org.stride.core.model.Activity
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

// Garmin Personal API wire shapes to the shared core:model types, once for Android (core:garmin) and iOS (the
// StrideEngine facade, IOS-030): both apps see the same activities and wellness days from the same bodies.

private const val QUARTER_HOUR_SEC = 900.0
private const val MAX_OFFSET_SEC = 18 * 3600L
private const val GRAMS_PER_KG = 1000.0

/**
 * Parses Garmin's local/GMT timestamps: `2026-11-04 07:05:00` (list endpoint) or
 * `2026-11-04T07:05:00.0` (detail endpoint). Null for anything else, never throws (AUD-028).
 */
fun parseGarminDateTime(text: String?): LocalDateTime? {
    val trimmed = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { LocalDateTime.parse(trimmed.replace(' ', 'T')) }.getOrNull()
}

/** Seconds since the epoch of a Garmin timestamp read as UTC. */
private fun LocalDateTime.utcEpochSec(): Long = toInstant(TimeZone.UTC).epochSeconds

/**
 * The fixed UTC offset (e.g. `+09:00`, `Z`) where the activity was recorded, from Garmin's
 * `startTimeLocal` and the UTC start (AUD-029). Rounded to the quarter hour; null when unknown.
 */
internal fun recordedOffsetId(startTimeLocal: String?, startEpochSec: Long): String? {
    val local = parseGarminDateTime(startTimeLocal) ?: return null
    val diff = local.utcEpochSec() - startEpochSec
    val rounded = (diff / QUARTER_HOUR_SEC).roundToLong() * QUARTER_HOUR_SEC.toLong()
    if (abs(rounded) > MAX_OFFSET_SEC) return null
    return UtcOffset(seconds = rounded.toInt()).toString()
}

/** Garmin `typeKey` → Stride sport. */
fun sportFromTypeKey(typeKey: String?): SportType = when (typeKey?.lowercase()) {
    "running", "street_running", "track_running", "ultra_run", "virtual_run", "obstacle_run" -> SportType.RUN
    "trail_running" -> SportType.TRAIL_RUN
    "treadmill_running", "indoor_running" -> SportType.TREADMILL_RUN
    "walking", "casual_walking", "speed_walking" -> SportType.WALK
    "hiking" -> SportType.HIKE
    "cycling", "road_biking", "mountain_biking", "gravel_cycling", "indoor_cycling", "virtual_ride" -> SportType.CYCLE
    "lap_swimming", "open_water_swimming", "swimming" -> SportType.SWIM
    "strength_training" -> SportType.STRENGTH
    else -> SportType.OTHER
}

/** Garmin `eventType.typeKey` that marks an activity as a race. */
internal const val RACE_EVENT_TYPE_KEY = "race"

/** Whether Garmin's `eventType.typeKey` marks the activity as a race (RACE-010). */
fun isRaceEventType(typeKey: String?): Boolean = typeKey?.trim()?.equals(RACE_EVENT_TYPE_KEY, ignoreCase = true) == true

/**
 * Maps a list/detail DTO to an [Activity], or null when it has no usable start time:
 * a missing or unparseable timestamp would otherwise become a 1970 run (AUD-028).
 * [timeZone] (IANA, from the detail endpoint) wins; otherwise the zone is the offset
 * implied by `startTimeLocal`, so runs abroad keep their local date (AUD-029).
 */
fun ActivityDto.toActivityOrNull(timeZone: String? = null): Activity? {
    val start = beginTimestamp?.takeIf { it > 0 }?.let { it / 1000 }
        ?: parseGarminDateTime(startTimeGMT)?.utcEpochSec()?.takeIf { it > 0 }
        ?: return null
    return Activity(
        id = activityId,
        name = activityName?.takeIf { it.isNotBlank() } ?: "Activity",
        sport = sportFromTypeKey(activityType?.typeKey),
        startEpochSec = start,
        timeZone = timeZone ?: recordedOffsetId(startTimeLocal, start),
        durationSec = duration ?: 0.0,
        movingTimeSec = movingDuration,
        distanceM = distance ?: 0.0,
        elevationGainM = elevationGain,
        avgHr = averageHR,
        maxHr = maxHR,
        avgSpeedMps = averageSpeed,
        maxSpeedMps = maxSpeed,
        avgCadenceSpm = averageRunningCadenceInStepsPerMinute,
        calories = calories,
        source = DataSource.GARMIN,
        isRaceFlagged = isRaceEventType(eventType?.typeKey)
    )
}

/**
 * Maps the detail endpoint's body to an [Activity] enriched with its IANA time zone, or null when it has no usable
 * start time. The detail endpoint nests the summary fields differently; the list shape is reused for the numbers.
 */
fun ActivityDetailDto.toActivityOrNull(): Activity? = ActivityDto(
    activityId = activityId,
    activityName = activityName,
    activityType = activityTypeDTO,
    eventType = eventTypeDTO,
    startTimeGMT = summaryDTO?.startTimeGMT,
    startTimeLocal = summaryDTO?.startTimeLocal
).toActivityOrNull(timeZone = timeZoneUnitDTO?.timeZone)

/** Merges the separate Health endpoints into one [DailyWellness] per calendar date. */
fun mergeWellness(
    dailies: List<DailySummaryDto>,
    sleeps: List<SleepDto>,
    hrv: List<HrvSummaryDto>,
    stress: List<StressDayDto>,
    weights: List<WeightDayDto>
): List<DailyWellness> {
    val byDate = mutableMapOf<String, DailyWellness>()
    fun update(date: String, f: (DailyWellness) -> DailyWellness) {
        byDate[date] = f(byDate[date] ?: DailyWellness(date = date))
    }
    dailies.forEach { d ->
        update(d.calendarDate) {
            it.copy(
                restingHr = d.heartRate?.restingValue ?: it.restingHr,
                stressAvg = d.stress?.avgLevel?.takeIf { s -> s >= 0 } ?: it.stressAvg,
                bodyBatteryHigh = d.bodyBattery?.max ?: it.bodyBatteryHigh,
                bodyBatteryLow = d.bodyBattery?.min ?: it.bodyBatteryLow,
                steps = d.movement?.steps?.value ?: it.steps
            )
        }
    }
    sleeps.forEach { s ->
        update(s.calendarDate) {
            it.copy(
                sleepSec = s.sleepTimeSeconds ?: it.sleepSec,
                sleepScore =
                    s.sleepScores?.overall?.value ?: it.sleepScore
            )
        }
    }
    hrv.forEach { h ->
        update(h.calendarDate) { it.copy(hrvLastNightMs = h.lastNightAvg, hrvWeeklyAvgMs = h.weeklyAvg, hrvStatus = h.status) }
    }
    stress.forEach { s ->
        val level = s.values?.overallStressLevel?.takeIf { it >= 0 }
        if (level != null) update(s.calendarDate) { it.copy(stressAvg = it.stressAvg ?: level) }
    }
    weights.forEach { w ->
        val grams = w.latestWeight?.weightGrams
        if (grams != null) update(w.summaryDate) { it.copy(weightKg = grams / GRAMS_PER_KG) }
    }
    // Calendar dates are YYYY-MM-DD, so string order is date order (the JVM used a sortedMapOf).
    return byDate.entries.sortedBy { it.key }.map { it.value }
}
