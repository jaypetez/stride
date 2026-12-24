package org.stride.core.shared.strava

import kotlin.math.abs
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.shared.fit.FitImport
import org.stride.core.shared.metrics.MetricsPass
import org.stride.core.shared.metrics.toScience

/** One page of `GET /athlete/activities`: the activities that decoded, and how many items the page held. */
class StravaActivityPage(
    val activities: List<Activity>,
    /** Items on the page, decoded or not: a page shorter than [StravaApi.PAGE_SIZE] is the last one. */
    val itemCount: Int,
    /** Items skipped as malformed or without a usable start time. */
    val skipped: Int
)

/**
 * The durable part of Strava runs swept after [StravaImport.RETENTION_DAYS] (ADR 0002): one local day's summed load,
 * time and distance, and the best load method among them. A derived aggregate only: no ids, names, times of day,
 * routes or samples, so it may outlive Strava's 7-day cache. [org.stride.core.shared.metrics.MetricsPass] adds it to
 * the day's load, so fitness (CTL) does not collapse when the raw runs go.
 */
@Serializable
data class SweptDayLoad(
    /** Local ISO date (YYYY-MM-DD). */
    val date: String,
    val load: Double,
    val durationSec: Double,
    val distanceM: Double,
    /** `rtss`, `trimp` or `duration`, as `activity_metrics.load_method`. */
    val method: String
)

/** One stored Strava activity's load, from `activity_metrics`, as the sweep needs it. */
data class StravaActivityLoad(val activityId: Long, val load: Double, val method: String)

/**
 * Strava as an optional source for the phone apps (INTEG-016): how its activities and streams are stored, when one is
 * the same run as another source's, what the sync asks for, and the 7-day sweep. Strava's API terms (GOAL.md §4,
 * ADR 0006) shape it:
 * - raw Strava data is kept at most [RETENTION_DAYS]: [expired] runs are deleted on every sync, after [sweep] has kept
 *   their daily load;
 * - any other source wins over Strava for the same run (it is durable and may go to the coach);
 * - Strava data never reaches the coach ([org.stride.core.shared.coach.CoachSources]).
 *
 * Shared by Android (core:data) and iOS (the StrideEngine facade). Pure: no I/O, never throws.
 */
object StravaImport {
    /** Strava's cache limit (API Agreement §6.2): raw activities older than this are deleted on every sync. */
    const val RETENTION_DAYS = 7

    private const val SECONDS_PER_DAY = 86_400L

    /** Strava's `workout_type` that marks a run as a race (rides use 11). */
    private const val RUN_RACE_WORKOUT_TYPE = 1

    /**
     * Ids are minus this plus the Strava id: negative, so never a Garmin id; beyond every Health Connect id (below
     * 2^40 + 2^51) and FIT import id (minus a start in seconds); and within 2^53, so JSON keeps them exact.
     */
    private const val ID_OFFSET = 1L shl 52
    private const val MAX_STRAVA_ID = (1L shl 52) - 1

    internal val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    private val sports = mapOf(
        "Run" to SportType.RUN,
        "TrailRun" to SportType.TRAIL_RUN,
        "VirtualRun" to SportType.TREADMILL_RUN,
        "Walk" to SportType.WALK,
        "Hike" to SportType.HIKE,
        "Ride" to SportType.CYCLE,
        "VirtualRide" to SportType.CYCLE,
        "GravelRide" to SportType.CYCLE,
        "MountainBikeRide" to SportType.CYCLE,
        "EBikeRide" to SportType.CYCLE,
        "Swim" to SportType.SWIM,
        "WeightTraining" to SportType.STRENGTH
    )

    /** The id a Strava activity is stored under: the same on every sync, and reversible ([stravaId]). */
    fun activityId(stravaId: Long): Long = -(ID_OFFSET + stravaId)

    /** The Strava id of a stored Strava activity, or null for an id from another source. */
    fun stravaId(activityId: Long): Long? = (-(activityId + ID_OFFSET)).takeIf { it in 0..MAX_STRAVA_ID }

    /** The activity's page on Strava, for "View on Strava"; null for any other source. */
    fun viewOnStravaUrl(activity: Activity): String? =
        stravaId(activity.id)?.takeIf { activity.source == DataSource.STRAVA }?.let { "${StravaApi.WEB_BASE}/activities/$it" }

    // Decoding

    /** A page of the activity list, item by item: a malformed item is skipped, not the page. A blank body is empty. */
    fun activityPage(body: String): StravaActivityPage {
        if (body.isBlank()) return StravaActivityPage(emptyList(), 0, 0)
        val items = json.decodeFromString(JsonArray.serializer(), body)
        val activities = items.mapNotNull(::activityOrNull)
        return StravaActivityPage(activities, items.size, items.size - activities.size)
    }

    private fun activityOrNull(element: JsonElement): Activity? = try {
        json.decodeFromJsonElement(StravaActivityDto.serializer(), element).toActivity()
    } catch (_: IllegalArgumentException) {
        // SerializationException is an IllegalArgumentException; so is an unparsable date.
        null
    }

    private fun StravaActivityDto.toActivity(): Activity? {
        val stravaId = id?.takeIf { it in 1..MAX_STRAVA_ID } ?: return null
        val start = startDate?.let(Instant::parse) ?: return null
        val sport = sports[sportType ?: type] ?: SportType.OTHER
        val elapsed = elapsedTime ?: movingTime ?: 0.0
        return Activity(
            id = activityId(stravaId),
            name = name?.trim()?.ifEmpty { null } ?: sport.label,
            sport = sport,
            startEpochSec = start.epochSeconds,
            timeZone = zoneOf(timezone, start, startDateLocal),
            durationSec = elapsed,
            movingTimeSec = movingTime,
            distanceM = distance ?: 0.0,
            elevationGainM = totalElevationGain,
            avgHr = averageHeartrate,
            maxHr = maxHeartrate,
            avgSpeedMps = averageSpeed?.takeIf { it > 0 },
            maxSpeedMps = maxSpeed?.takeIf { it > 0 },
            avgCadenceSpm = averageCadence?.let { if (sport.isRun) it * 2 else it },
            calories = calories,
            source = DataSource.STRAVA,
            hasStreams = false,
            isRaceFlagged = sport.isRun && workoutType == RUN_RACE_WORKOUT_TYPE
        )
    }

    /**
     * The IANA zone from Strava's `(GMT+01:00) Europe/Paris`, else the offset between the local and the UTC start
     * (`+01:00`), else null (the phone's zone).
     */
    internal fun zoneOf(timezone: String?, start: Instant, startDateLocal: String?): String? {
        val iana = timezone?.substringAfter(") ", "")?.trim()?.takeIf { it.isNotEmpty() }
        if (iana != null && runCatching { TimeZone.of(iana) }.isSuccess) return iana
        val local = startDateLocal?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
        val minutes = (local.epochSeconds - start.epochSeconds) / SECONDS_PER_MINUTE
        if (abs(minutes) > MAX_OFFSET_MINUTES) return null
        val sign = if (minutes < 0) "-" else "+"
        val h = abs(minutes) / MINUTES_PER_HOUR
        val m = abs(minutes) % MINUTES_PER_HOUR
        return "$sign${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"
    }

    private const val SECONDS_PER_MINUTE = 60L
    private const val MINUTES_PER_HOUR = 60L
    private const val MAX_OFFSET_MINUTES = 14 * 60L

    /**
     * The streams of [activityId] from a `key_by_type=true` body, aligned on `time`; null without at least two time
     * samples. A missing sample is NaN, a missing channel null; run cadence is doubled to steps per minute.
     */
    fun streams(body: String, activityId: Long, isRun: Boolean): ActivityStreams? {
        if (body.isBlank()) return null
        val dto = try {
            json.decodeFromString(StravaStreamsDto.serializer(), body)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val time = dto.time?.data?.takeIf { t -> t.size >= 2 && t.all { it != null } }?.map { it!! } ?: return null
        fun channel(stream: StravaStreamDto?, scale: Double = 1.0): DoubleArray? = stream?.data
            ?.takeIf { it.size == time.size }
            ?.let { data -> DoubleArray(data.size) { i -> data[i]?.times(scale) ?: Double.NaN } }
        return ActivityStreams(
            activityId = activityId,
            timeSec = time.toDoubleArray(),
            heartRate = channel(dto.heartrate),
            speedMps = channel(dto.velocitySmooth),
            distanceM = channel(dto.distance),
            altitudeM = channel(dto.altitude),
            cadenceSpm = channel(dto.cadence, if (isRun) 2.0 else 1.0)
        )
    }

    // The same run from two sources

    /**
     * Two recordings of one run: [FitImport.isSameRun]'s start and distance, or the start alone when one has no
     * distance (a manual entry, a treadmill without a footpod).
     */
    fun isSameRun(a: Activity, b: Activity): Boolean = if (a.distanceM > 0 && b.distanceM > 0) {
        FitImport.isSameRun(a, b)
    } else {
        abs(a.startEpochSec - b.startEpochSec) <= FitImport.SAME_START_TOLERANCE_SEC
    }

    /**
     * The stored activity from another source that [candidate] (from Strava) duplicates, or null when it is new. Any
     * other source wins: Garmin, Health Connect and FIT data are durable and may go to the coach.
     */
    fun duplicateOf(candidate: Activity, stored: List<Activity>): Activity? =
        stored.firstOrNull { it.source != DataSource.STRAVA && it.id != candidate.id && isSameRun(it, candidate) }

    /** The ids of [stored] Strava runs that an activity from another source in [others] records too. */
    fun replacedBy(others: List<Activity>, stored: List<Activity>): Map<Long, Long> =
        stored.filter { it.source == DataSource.STRAVA }.mapNotNull { strava ->
            others.firstOrNull { it.source != DataSource.STRAVA && isSameRun(it, strava) }?.let { strava.id to it.id }
        }.toMap()

    // What a sync asks for

    /** The first moment (Unix seconds) raw Strava data may still be kept from, as of [nowEpochSec]. */
    fun retentionStart(nowEpochSec: Long): Long = nowEpochSec - RETENTION_DAYS * SECONDS_PER_DAY

    /**
     * The `after` (Unix seconds) of a sync's activity list. The first sync reads the sync window ([windowDays]), so the
     * daily loads have a history; later syncs read from the last activity seen, but always the whole retention window,
     * so an edit or a deletion on Strava within it is seen ([gone]).
     */
    fun listAfter(cursorEpochSec: Long?, nowEpochSec: Long, windowDays: Int): Long {
        val retention = retentionStart(nowEpochSec)
        if (cursorEpochSec == null) return minOf(retention, nowEpochSec - windowDays.coerceAtLeast(1) * SECONDS_PER_DAY)
        return minOf(cursorEpochSec, retention)
    }

    /** The next cursor: the latest start seen, never earlier than [previous]. */
    fun nextCursor(previous: Long?, fetched: List<Activity>): Long? =
        (listOfNotNull(previous) + fetched.map { it.startEpochSec }).maxOrNull()

    /** Whether to download [activity]'s streams: only for runs still inside the retention window. */
    fun wantsStreams(activity: Activity, nowEpochSec: Long): Boolean =
        activity.sport.isRun && activity.startEpochSec >= retentionStart(nowEpochSec)

    /**
     * Ids of [stored] Strava activities that the list read from [afterEpochSec] on no longer has: deleted on Strava
     * (or made unreadable), so removed at once (GOAL.md §4).
     */
    fun gone(stored: List<Activity>, fetched: List<Activity>, afterEpochSec: Long): List<Long> {
        val ids = fetched.map { it.id }.toSet()
        return stored.filter { it.source == DataSource.STRAVA && it.startEpochSec > afterEpochSec && it.id !in ids }.map { it.id }
    }

    // The 7-day sweep

    /** The [stored] Strava activities that started before the retention window: delete them on this sync. */
    fun expired(stored: List<Activity>, nowEpochSec: Long): List<Activity> {
        val start = retentionStart(nowEpochSec)
        return stored.filter { it.source == DataSource.STRAVA && it.startEpochSec < start }
    }

    /**
     * [existing] swept days with the loads of [expired] added: the day is the activity's local date in its own zone
     * (else [zone]), as the daily load buckets it. Call it with the loads computed before the rows are deleted; an
     * expired activity without a computed load adds its time and distance only.
     */
    fun sweep(
        existing: List<SweptDayLoad>,
        expired: List<Activity>,
        loads: List<StravaActivityLoad>,
        zone: TimeZone
    ): List<SweptDayLoad> {
        val loadById = loads.associateBy { it.activityId }
        val days = existing.associateBy { it.date }.toMutableMap()
        expired.filter { it.source == DataSource.STRAVA }.forEach { a ->
            val date = localDate(a, zone)
            val load = loadById[a.id]
            val before = days[date]
            days[date] = SweptDayLoad(
                date = date,
                load = (before?.load ?: 0.0) + (load?.load ?: 0.0),
                durationSec = (before?.durationSec ?: 0.0) + (a.movingTimeSec ?: a.durationSec),
                distanceM = (before?.distanceM ?: 0.0) + a.distanceM,
                method = bestMethod(listOfNotNull(before?.method, load?.method))
            )
        }
        return days.values.sortedBy { it.date }
    }

    /** The day [MetricsPass] buckets [a] on. */
    private fun localDate(a: Activity, zone: TimeZone): String = a.toScience(null, zone).startDateLocal!!.take(DATE_KEY_LENGTH)

    private const val DATE_KEY_LENGTH = 10

    private fun bestMethod(methods: List<String>): String = when {
        "rtss" in methods -> "rtss"
        "trimp" in methods -> "trimp"
        else -> "duration"
    }
}
