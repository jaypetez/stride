package org.stride.core.shared.health

import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DataSource
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline

/**
 * One running workout as Apple Health (HealthKit) returns it on iPhone and iPad (IOS-090), with the samples Stride
 * reads for it. Times are Unix milliseconds. The iOS app only copies HealthKit's values in; everything Stride stores
 * is worked out here.
 */
@Serializable
data class AppleHealthWorkout(
    /** The workout's HealthKit UUID: the same on every read. */
    val uuid: String,
    /** The bundle id of the app or watch that wrote it. */
    val sourceId: String,
    val startMs: Long,
    val endMs: Long,
    /** The time zone it was recorded in (`HKMetadataKeyTimeZone`), or null. */
    val timeZone: String? = null,
    /** `HKMetadataKeyIndoorWorkout`: a treadmill run. */
    val indoor: Boolean = false,
    /** `HKWorkout.duration` in milliseconds: the active time, without pauses. Null: never paused. */
    val durationMs: Long? = null,
    /** The workout's own total distance, used when it has no distance samples. */
    val totalDistanceM: Double? = null,
    /** Walking and running distance samples of the workout. */
    val distances: List<AppleHealthInterval> = emptyList(),
    /** Heart-rate samples (beats/min) during the workout. */
    val heartRate: List<AppleHealthSample> = emptyList(),
    /** The workout route's GPS fixes (`HKWorkoutRoute`), oldest first; empty without one. */
    val route: List<AppleHealthLocation> = emptyList()
)

/** Metres covered between two times. */
@Serializable
data class AppleHealthInterval(val startMs: Long, val endMs: Long, val metres: Double)

/** One heart-rate sample; [sourceId] is the app that wrote it, null when it is the workout's. */
@Serializable
data class AppleHealthSample(val timeMs: Long, val value: Double, val sourceId: String? = null)

/** One GPS fix of a workout route, in degrees; [speedMps] is null when the fix has no valid speed. */
@Serializable
data class AppleHealthLocation(val timeMs: Long, val latDeg: Double, val lngDeg: Double, val speedMps: Double? = null)

/** One resting heart-rate reading (beats/min) on its local ISO [date]. */
@Serializable
data class AppleHealthReading(val date: String, val timeMs: Long, val value: Double, val sourceId: String = "")

/** A workout as Stride stores it: the summary, its streams when it has samples, and its route when it has GPS. */
class AppleHealthRun(val activity: Activity, val streams: ActivityStreams?, val route: ActivityRoute?)

/** One day's resting heart rate from Apple Health. */
data class HealthRestingDay(val date: String, val restingHr: Int)

/**
 * What to do with a workout read from Apple Health that may already be stored from another source: leave it out
 * because [keptId] is the same run with as much data or more, or store it and delete [replacedIds], poorer health
 * copies of the same run.
 */
data class HealthDecision(val keptId: Long?, val replacedIds: List<Long>)

/**
 * Apple Health workouts and resting heart rate on iPhone and iPad (IOS-090), the iOS twin of Android's Health Connect
 * import ([HealthImport], INTEG-015): the same summary, streams, ids and same-run rules, plus the workout's GPS route.
 * Pure: no I/O.
 */
object AppleHealthImport {
    private const val MS_PER_SEC = 1000.0
    private const val MAX_LAT = 90.0
    private const val MAX_LNG = 180.0

    /** The id a workout is stored under ([HealthImport.activityId] of its UUID): findable before it is read. */
    fun activityId(uuid: String): Long = HealthImport.activityId(uuid)

    /**
     * The run [workout] is stored as. Distance comes from the workout's distance samples (else its total distance,
     * spread evenly), speed from the route's fixes, and the route is simplified and encoded as a FIT file's is, each
     * kept point with its own time and the distance the streams reached then.
     */
    fun read(workout: AppleHealthWorkout): AppleHealthRun {
        val session = HealthSession(
            recordId = workout.uuid,
            origin = workout.sourceId,
            startMs = workout.startMs,
            endMs = workout.endMs,
            timeZone = workout.timeZone,
            treadmill = workout.indoor,
            pausedMs = workout.durationMs?.let { (workout.endMs - workout.startMs - it).coerceAtLeast(0) } ?: 0
        )
        val samples = workout.distances.map { HealthDistance(it.startMs, it.endMs, it.metres, workout.sourceId) }
        val whole = workout.totalDistanceM?.takeIf { it > 0 }?.let { HealthDistance(workout.startMs, workout.endMs, it, workout.sourceId) }
        val distances = samples.ifEmpty { listOfNotNull(whole) }
        val heartRate = workout.heartRate.map { HealthSample(it.timeMs, it.value, it.sourceId ?: workout.sourceId) }
        val fixes = workout.route
            .filter { it.timeMs in workout.startMs..workout.endMs && it.isValid() }
            .sortedBy { it.timeMs }
        val speed = fixes.mapNotNull { fix ->
            fix.speedMps?.takeIf { it.isFinite() && it >= 0 }?.let { HealthSample(fix.timeMs, it, workout.sourceId) }
        }
        val run = HealthImport.read(session, distances, heartRate, speed)
        val activity = run.activity.copy(source = DataSource.APPLE_HEALTH)
        return AppleHealthRun(activity, run.streams, route(activity.id, workout.startMs, fixes, run.streams))
    }

    /**
     * Whether a workout read as [candidate] is stored, given the [stored] activities around it: another source's copy
     * of the same run wins (Garmin and an imported FIT file have the device's own file), and of two health copies the
     * one with more data ([HealthImport.keepsStored]). A stored row with the candidate's own id is the same workout
     * read again, which it updates.
     */
    fun decide(candidate: Activity, stored: List<Activity>): HealthDecision {
        val same = stored.filter { it.id != candidate.id && HealthImport.isSameRun(it, candidate) }
        val kept = same.firstOrNull { HealthImport.keepsStored(it, candidate) }
        return if (kept != null) HealthDecision(kept.id, emptyList()) else HealthDecision(null, same.map { it.id })
    }

    /** Ids of the [stored] health runs that [incoming] runs from another source (a Garmin sync, a FIT import) replace. */
    fun replacedBy(incoming: List<Activity>, stored: List<Activity>): List<Long> =
        HealthImport.replacedBy(incoming, stored).keys.sorted()

    /** Resting heart rate per local date, oldest first: the day's last reading ([HealthImport.days]). */
    fun restingHr(readings: List<AppleHealthReading>): List<HealthRestingDay> = HealthImport
        .days(readings.map { HealthReading(it.date, it.timeMs, it.value, it.sourceId) }, emptyList(), emptyList())
        .mapNotNull { (date, day) -> day.restingHr?.let { HealthRestingDay(date, it) } }
        .sortedBy { it.date }

    private fun AppleHealthLocation.isValid(): Boolean = latDeg.isFinite() && lngDeg.isFinite() &&
        latDeg in -MAX_LAT..MAX_LAT && lngDeg in -MAX_LNG..MAX_LNG

    /** The stored route: null under two usable fixes, as for a FIT file without GPS. */
    private fun route(id: Long, startMs: Long, fixes: List<AppleHealthLocation>, streams: ActivityStreams?): ActivityRoute? {
        val points = fixes.map { LatLng(it.latDeg, it.lngDeg) }
        val times = fixes.map { (it.timeMs - startMs) / MS_PER_SEC }
        val line = Polyline.routeFromPoints(points, timesSec = times) ?: return null
        val kept = Polyline.simplifyRouteIndices(points, timesSec = times)
        check(kept.size == line.points.size) { "simplifyRouteIndices and routeFromPoints disagree" }
        val streamTimes = streams?.timeSec
        val distance = streams?.distanceM
        return ActivityRoute(
            activityId = id,
            polyline = Polyline.encode(line.points),
            timeSec = DoubleArray(kept.size) { times[kept[it]] },
            distanceM = if (streamTimes == null || distance == null) {
                null
            } else {
                DoubleArray(kept.size) { distanceAt(streamTimes, distance, times[kept[it]]) }
            }
        )
    }

    /** The cumulative distance at [t] seconds, between the two samples around it; the ends hold outside them. */
    private fun distanceAt(times: DoubleArray, distance: DoubleArray, t: Double): Double {
        val after = times.indexOfFirst { it >= t }
        return when {
            after < 0 -> distance.last()

            after == 0 || times[after] == t -> distance[after]

            else -> {
                val before = after - 1
                val span = times[after] - times[before]
                distance[before] + (distance[after] - distance[before]) * (t - times[before]) / span
            }
        }
    }
}
