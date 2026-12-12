package org.stride.core.shared.metrics

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.Sex as AppSex
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.Activity as SciActivity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.ActivityStreams as SciStreams
import org.stride.core.science.model.AthleteProfile as SciProfile
import org.stride.core.science.model.Sex as SciSex
import org.stride.core.science.model.SportType as SciSport
import org.stride.core.science.model.Units as SciUnits

/*
 * App models → core:science models, shared by Android (core:data) and iOS (IOS-032) so both apps feed the engine the
 * same activity. The science port mirrors packages/core, whose activity shape follows Strava conventions: running
 * cadence in strides/min and `startDateLocal` as the local wall-clock time. Moved here from core:data's
 * ScienceMapping.kt on kotlinx-datetime; the strings are java.time's (`Instant.toString`, `LocalDateTime.toString`).
 */

fun SportType.toScience(): SciSport = when (this) {
    SportType.RUN -> SciSport.RUN
    SportType.TRAIL_RUN -> SciSport.TRAIL_RUN
    SportType.TREADMILL_RUN -> SciSport.TREADMILL_RUN
    SportType.WALK -> SciSport.WALK
    SportType.HIKE -> SciSport.HIKE
    else -> SciSport.OTHER
}

/** Replaces NaN gaps by carrying the last valid value forward (and the first one backward); null when all are NaN. */
fun DoubleArray.filled(): List<Double>? {
    val firstValid = indexOfFirst { !it.isNaN() }
    if (firstValid < 0) return null
    var last = this[firstValid]
    return map { v ->
        if (v.isNaN()) {
            last
        } else {
            last = v
            v
        }
    }
}

fun ActivityStreams.toScience(isRun: Boolean): SciStreams = SciStreams(
    time = timeSec.toList(),
    distance = distanceM?.filled(),
    altitude = altitudeM?.filled(),
    velocitySmooth = speedMps?.filled(),
    heartrate = heartRate?.filled(),
    cadence = cadenceSpm?.filled()?.map { if (isRun) it / 2 else it }
)

/** A zone id as `java.time.ZoneId.of` reads it (IANA or a fixed offset), or null when it does not parse. */
fun zoneOrNull(id: String?): TimeZone? = id?.let { runCatching { TimeZone.of(it) }.getOrNull() }

/** The activity for core:science; [fallbackZone] dates it when it has no zone, or one that does not parse. */
fun Activity.toScience(streams: ActivityStreams?, fallbackZone: TimeZone = TimeZone.UTC): SciActivity {
    val zone = zoneOrNull(timeZone) ?: fallbackZone
    val start = Instant.fromEpochSeconds(startEpochSec)
    val sciStreams = streams?.toScience(sport.isRun)
    return SciActivity(
        id = id.toString(),
        source = ActivitySource.UPLOAD,
        sportType = sport.toScience(),
        name = name,
        startDate = isoInstant(startEpochSec),
        startDateLocal = "${javaLocalDateTime(start.toLocalDateTime(zone))}Z",
        timezone = timeZone,
        distance = distanceM,
        movingTime = movingTimeSec ?: durationSec,
        elapsedTime = durationSec,
        totalElevationGain = elevationGainM ?: 0.0,
        averageSpeed = avgSpeedMps,
        maxSpeed = maxSpeedMps,
        averageHeartrate = avgHr,
        maxHeartrate = maxHr,
        hasHeartrate = avgHr != null || sciStreams?.heartrate != null,
        averageCadence = avgCadenceSpm?.let { if (sport.isRun) it / 2 else it },
        trainer = sport == SportType.TREADMILL_RUN,
        isRaceFlagged = isRaceFlagged.takeIf { it },
        streams = sciStreams
    )
}

/** The user's profile with their explicit overrides (which always win over estimates). */
fun AppProfile.toScience(today: LocalDate): SciProfile = SciProfile(
    name = name.ifBlank { null },
    sex = when (sex) {
        AppSex.FEMALE -> SciSex.FEMALE
        AppSex.MALE -> SciSex.MALE
        AppSex.UNSPECIFIED -> SciSex.UNSPECIFIED
    },
    age = birthYear?.let { today.year - it },
    units = if (unitSystem == UnitSystem.IMPERIAL) SciUnits.IMPERIAL else SciUnits.METRIC,
    maxHr = maxHr?.toDouble(),
    restingHr = restingHr?.toDouble(),
    lthr = thresholdHr?.toDouble(),
    thresholdSpeedMps = thresholdPaceSecPerKm?.takeIf { it > 0 }?.let { 1000.0 / it },
    vdot = vdot,
    anchorsUpdatedAt = anchorsUpdatedAt
)

/** The local calendar day of an activity: its start in its own zone, else [fallbackZone] (Android `localDate`). */
fun Activity.localDate(fallbackZone: TimeZone): String =
    Instant.fromEpochSeconds(startEpochSec).toLocalDateTime(zoneOrNull(timeZone) ?: fallbackZone).date.toString()

private fun two(n: Int): String = n.toString().padStart(2, '0')

/** `java.time.Instant.ofEpochSecond(s).toString()`: always with seconds, `Z`. */
internal fun isoInstant(epochSec: Long): String {
    val t = Instant.fromEpochSeconds(epochSec).toLocalDateTime(TimeZone.UTC)
    return "${t.date}T${two(t.hour)}:${two(t.minute)}:${two(t.second)}Z"
}

/** `java.time.LocalDateTime.toString()` of a whole second: `HH:mm`, then `:ss` only when the seconds are not zero. */
internal fun javaLocalDateTime(t: LocalDateTime): String =
    "${t.date}T${two(t.hour)}:${two(t.minute)}" + if (t.second != 0) ":${two(t.second)}" else ""
