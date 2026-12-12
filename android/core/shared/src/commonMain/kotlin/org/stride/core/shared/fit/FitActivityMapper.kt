package org.stride.core.shared.fit

import kotlinx.serialization.Serializable
import org.stride.core.model.ActivityStreams
import org.stride.core.model.Lap

/**
 * One FIT `record` message as the FIT SDK decodes it (IOS-031): the raw field values, already scaled by the SDK
 * (metres, m/s, bpm), with nothing derived. Android's core:garmin fills it from the FIT Java SDK and iOS from the FIT
 * Swift SDK; [FitActivityMapper] turns the messages into Stride's laps and streams, once for both apps.
 */
@Serializable
data class FitRecordFields(
    /** `timestamp`, seconds since the FIT epoch (1989-12-31T00:00:00Z); null when the record has none. */
    val timestamp: Long? = null,
    val heartRate: Double? = null,
    val speed: Double? = null,
    val enhancedSpeed: Double? = null,
    val distance: Double? = null,
    val altitude: Double? = null,
    val enhancedAltitude: Double? = null,
    /** FIT running cadence is strides (one foot) per minute. */
    val cadence: Double? = null,
    val fractionalCadence: Double? = null,
    /** Semicircles: 2^31 = 180 degrees. */
    val positionLat: Int? = null,
    val positionLong: Int? = null
)

/** One FIT `lap` message's raw fields, as [FitRecordFields]. */
@Serializable
data class FitLapFields(
    /** Seconds since the FIT epoch. */
    val startTime: Long? = null,
    val totalTimerTime: Double? = null,
    val totalElapsedTime: Double? = null,
    val totalDistance: Double? = null,
    val avgHeartRate: Double? = null,
    val maxHeartRate: Double? = null,
    val avgSpeed: Double? = null,
    val enhancedAvgSpeed: Double? = null,
    val totalAscent: Double? = null,
    val avgRunningCadence: Double? = null,
    val avgCadence: Double? = null
)

/** The messages of one FIT file that Stride reads, in file order. */
@Serializable
data class FitMessages(
    val records: List<FitRecordFields> = emptyList(),
    val laps: List<FitLapFields> = emptyList(),
    /** The first `session` message's `sport` as its FIT enum value (1 = running); null without one. */
    val sport: Int? = null
)

/** A decoded FIT activity: laps and per-sample streams, all SI units (MVP-007). */
data class FitActivity(
    val startEpochSec: Long?,
    val laps: List<Lap>,
    val streams: ActivityStreams,
    /** `session.sport` from the file as its FIT enum value ([FitActivityMapper.SPORT_RUNNING]), when present. */
    val sport: Int?,
    /**
     * GPS fixes in degrees (MAP-010), parallel to [streams] `timeSec`: NaN where a record has no
     * fix. Null when the file has no position at all (a treadmill or indoor run). Raw fixes:
     * cleaning and simplification happen in core:science (`Polyline.routeFromPoints`).
     */
    val positions: FitPositions? = null
)

/** Per-record latitude/longitude in degrees, NaN = no fix. Same length as the record streams. */
class FitPositions(val latDeg: DoubleArray, val lngDeg: DoubleArray) {
    val size: Int get() = latDeg.size

    override fun equals(other: Any?): Boolean =
        other is FitPositions && latDeg.contentEquals(other.latDeg) && lngDeg.contentEquals(other.lngDeg)

    override fun hashCode(): Int = 31 * latDeg.contentHashCode() + lngDeg.contentHashCode()
}

/**
 * Turns decoded FIT messages into Stride's laps and streams (MVP-007, IOS-031): the unit conversions and the rules
 * for missing and out-of-order data, shared by Android (core:garmin's `FitParser`) and iOS (the StrideEngine
 * facade), so both apps read the same numbers from the same file. Pure: no I/O, never throws.
 */
object FitActivityMapper {
    /** Seconds from the Unix epoch to the FIT epoch (1989-12-31T00:00:00Z). */
    const val FIT_EPOCH_OFFSET_SEC = 631_065_600L

    /** The FIT `sport` enum value for running. */
    const val SPORT_RUNNING = 1

    /** Running cadence in FIT is "strides" (one foot) per minute; Stride reports steps per minute. */
    private const val STEPS_PER_STRIDE = 2.0

    /** FIT positions are semicircles: 2^31 semicircles = 180 degrees. */
    private const val DEGREES_PER_SEMICIRCLE = 180.0 / 2_147_483_648.0

    /**
     * The activity in [messages], or null when no record has a timestamp. [fallbackIsRun] is the Garmin summary's
     * sport, used for cadence when the file has no session sport (AUD-028).
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod") // one pass over optional FIT fields
    fun map(messages: FitMessages, activityId: Long, fallbackIsRun: Boolean = false): FitActivity? {
        // Records without a timestamp can't be placed on the time axis: drop them, and order
        // the rest by time (stable, so equal timestamps keep file order).
        val records = messages.records.mapNotNull { r -> r.timestamp?.let { it to r } }.sortedBy { it.first }
        if (records.isEmpty()) return null

        val isRun = messages.sport?.let { it == SPORT_RUNNING } ?: fallbackIsRun
        val t0 = records.first().first
        val n = records.size
        val time = DoubleArray(n)
        val hr = DoubleArray(n) { Double.NaN }
        val speed = DoubleArray(n) { Double.NaN }
        val dist = DoubleArray(n) { Double.NaN }
        val alt = DoubleArray(n) { Double.NaN }
        val cad = DoubleArray(n) { Double.NaN }
        val lat = DoubleArray(n) { Double.NaN }
        val lng = DoubleArray(n) { Double.NaN }
        var hasHr = false
        var hasSpeed = false
        var hasDist = false
        var hasAlt = false
        var hasCad = false
        var hasPosition = false
        records.forEachIndexed { i, (timestamp, r) ->
            time[i] = (timestamp - t0).toDouble()
            r.heartRate?.let {
                hr[i] = it
                hasHr = true
            }
            (r.enhancedSpeed ?: r.speed)?.let {
                speed[i] = it
                hasSpeed = true
            }
            r.distance?.let {
                dist[i] = it
                hasDist = true
            }
            (r.enhancedAltitude ?: r.altitude)?.let {
                alt[i] = it
                hasAlt = true
            }
            r.cadence?.let {
                val whole = it + (r.fractionalCadence ?: 0.0)
                cad[i] = if (isRun) whole * STEPS_PER_STRIDE else whole
                hasCad = true
            }
            // A fix needs both halves; a lone latitude or longitude is not a position.
            val semiLat = r.positionLat
            val semiLng = r.positionLong
            if (semiLat != null && semiLng != null) {
                lat[i] = semiLat * DEGREES_PER_SEMICIRCLE
                lng[i] = semiLng * DEGREES_PER_SEMICIRCLE
                hasPosition = true
            }
        }
        val streams = ActivityStreams(
            activityId = activityId,
            timeSec = time,
            heartRate = hr.takeIf { hasHr },
            speedMps = speed.takeIf { hasSpeed },
            distanceM = dist.takeIf { hasDist },
            altitudeM = alt.takeIf { hasAlt },
            cadenceSpm = cad.takeIf { hasCad }
        )
        val laps = messages.laps.mapIndexed { index, lap ->
            val lapStart = lap.startTime ?: t0
            Lap(
                activityId = activityId,
                index = index,
                startOffsetSec = (lapStart - t0).toDouble(),
                durationSec = lap.totalTimerTime ?: lap.totalElapsedTime ?: 0.0,
                distanceM = lap.totalDistance ?: 0.0,
                avgHr = lap.avgHeartRate,
                maxHr = lap.maxHeartRate,
                avgSpeedMps = lap.enhancedAvgSpeed ?: lap.avgSpeed,
                elevationGainM = lap.totalAscent,
                avgCadenceSpm = (lap.avgRunningCadence ?: lap.avgCadence)?.let { if (isRun) it * STEPS_PER_STRIDE else it }
            )
        }
        return FitActivity(
            startEpochSec = if (t0 > 0) t0 + FIT_EPOCH_OFFSET_SEC else null,
            laps = laps,
            streams = streams,
            sport = messages.sport,
            positions = if (hasPosition) FitPositions(lat, lng) else null
        )
    }
}
