package org.stride.core.shared.health

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.shared.fit.FitImport

/** One exercise session in a phone health store (Android Health Connect, INTEG-015), as the store returns it. */
data class HealthSession(
    /** The store's record id: the only thing it reports when the record is deleted. */
    val recordId: String,
    /** The app that wrote it; samples are matched to the session by it. */
    val origin: String,
    val startMs: Long,
    val endMs: Long,
    /** The UTC offset it was recorded in (`+09:00`), or null. */
    val timeZone: String?,
    val treadmill: Boolean = false,
    val title: String? = null,
    /** Milliseconds the app recorded as paused. */
    val pausedMs: Long = 0,
    /** The sport when it is not a run (a walk, a ride, strength...); null for a run, which [treadmill] tells apart. */
    val sport: SportType? = null
)

/** One heart rate (beats/min) or speed (m/s) sample. */
data class HealthSample(val timeMs: Long, val value: Double, val origin: String)

/** Metres covered between two times. */
data class HealthDistance(val startMs: Long, val endMs: Long, val metres: Double, val origin: String)

/** A dated reading: resting HR (beats/min) or HRV (RMSSD, ms). [date] is its local ISO date. */
data class HealthReading(val date: String, val timeMs: Long, val value: Double, val origin: String)

/** One sleep session; [date] is the local ISO date it ended on. */
data class HealthSleep(
    val date: String,
    val startMs: Long,
    val endMs: Long,
    val origin: String,
    /** Its stages; empty when the app recorded none. */
    val stages: List<HealthSleepStage> = emptyList()
)

data class HealthSleepStage(val startMs: Long, val endMs: Long, val asleep: Boolean)

/** The wellness values a health store has for one day; null where it has none. */
data class HealthDay(val restingHr: Int? = null, val hrvMs: Double? = null, val sleepSec: Int? = null)

/** A session as Stride stores it: the summary and, when it has samples, the streams. */
class HealthRun(val activity: Activity, val streams: ActivityStreams?)

/**
 * Runs and wellness read from a phone health store (INTEG-015): what each record is stored as, and when two records are
 * the same run. The app only reads the records and stores the rows. Pure: no I/O, never throws.
 */
object HealthImport {
    private const val MS_PER_SEC = 1000.0
    private const val FNV_OFFSET = -3750763034362895579L
    private const val FNV_PRIME = 1099511628211L

    /** Ids stay within +/- 2^52, so a JSON export keeps them exact in every reader. */
    private const val ID_MASK = (1L shl 51) - 1

    /** More than the values one record can have. */
    private const val RUN_RANK = 10

    /** Further from zero than any start time in seconds, so never [FitImport.importId]. */
    private const val ID_BASE = 1L shl 40

    /** Two sessions of different sports are one when they share more than this part of the shorter one. */
    private const val SAME_SESSION_OVERLAP = 0.5

    /** The sources a phone health store writes: Health Connect, and Apple Health on iOS (IOS-090). */
    val HEALTH_SOURCES = setOf(DataSource.HEALTH_CONNECT, DataSource.APPLE_HEALTH)

    /**
     * The id a record is stored under, from its record id alone: the same on every sync, and findable when the store
     * only reports that the record was deleted. Negative, so it never collides with a Garmin activity id.
     */
    fun activityId(recordId: String): Long {
        val hash = recordId.encodeToByteArray().fold(FNV_OFFSET) { h, b -> (h xor (b.toLong() and 0xff)) * FNV_PRIME }
        return -(ID_BASE + (hash and ID_MASK))
    }

    /** Metres of [distances] inside [session], from the app that wrote it; null when it wrote none. */
    fun distance(session: HealthSession, distances: List<HealthDistance>): Double? =
        own(session, distances).takeIf { it.isNotEmpty() }?.sumOf { it.within(session.startMs, session.endMs) }

    /**
     * The run (or other session) [session] is stored as. Distance and speed come only from the app that wrote the session, so a phone and
     * a watch are never added up; heart rate falls back to the app with the most samples during the run.
     */
    fun read(
        session: HealthSession,
        distances: List<HealthDistance>,
        heartRate: List<HealthSample>,
        speed: List<HealthSample>
    ): HealthRun {
        val inRun = { s: HealthSample -> s.timeMs in session.startMs..session.endMs }
        val hrByApp = heartRate.filter(inRun).groupBy { it.origin }
        val hr = (hrByApp[session.origin] ?: hrByApp.values.maxByOrNull { it.size }).orEmpty().sortedBy { it.timeMs }
        val speeds = speed.filter { inRun(it) && it.origin == session.origin }.sortedBy { it.timeMs }
        val own = own(session, distances)
        val metres = distance(session, distances) ?: 0.0
        val elapsed = (session.endMs - session.startMs) / MS_PER_SEC
        val moving = (elapsed - session.pausedMs / MS_PER_SEC).takeIf { session.pausedMs > 0 && it > 0 }
        val active = moving ?: elapsed
        val id = activityId(session.recordId)
        val streams = streams(id, session, hr, speeds, own)
        val sport = session.sport ?: if (session.treadmill) SportType.TREADMILL_RUN else SportType.RUN
        val activity = Activity(
            id = id,
            name = session.title?.trim()?.ifEmpty { null } ?: sport.label,
            sport = sport,
            startEpochSec = session.startMs.floorDiv(MS_PER_SEC.toLong()),
            timeZone = session.timeZone,
            durationSec = elapsed,
            movingTimeSec = moving,
            distanceM = metres,
            elevationGainM = null,
            avgHr = hr.map { it.value }.averageOrNull(),
            maxHr = hr.maxOfOrNull { it.value },
            avgSpeedMps = if (active > 0 && metres > 0) metres / active else null,
            maxSpeedMps = speeds.maxOfOrNull { it.value },
            avgCadenceSpm = null,
            calories = null,
            source = DataSource.HEALTH_CONNECT,
            hasStreams = streams != null
        )
        return HealthRun(activity, streams)
    }

    /**
     * Two recordings of one run: [FitImport.isSameRun]'s start and distance, or the start alone when one of them has no
     * distance (the app wrote none, or reading it is not allowed).
     */
    fun isSameRun(a: Activity, b: Activity): Boolean = if (a.distanceM > 0 && b.distanceM > 0) {
        FitImport.isSameRun(a, b)
    } else {
        abs(a.startEpochSec - b.startEpochSec) <= FitImport.SAME_START_TOLERANCE_SEC
    }

    /**
     * Two recordings of one session. Runs, and any pair without a health record of another sport, follow [isSameRun]. A
     * walk, ride or strength session read from a health store is the same as any session it mostly overlaps: apps name
     * the sport and round the start differently, and nobody does two sessions at once.
     */
    fun isSameSession(a: Activity, b: Activity): Boolean {
        val otherSport = listOf(a, b).any { isHealth(it) && !it.sport.isRun }
        return if (otherSport) overlapShare(a, b) > SAME_SESSION_OVERLAP else isSameRun(a, b)
    }

    /** The time [a] and [b] share, as a part of the shorter one. */
    private fun overlapShare(a: Activity, b: Activity): Double {
        val shared = min(a.startEpochSec + a.durationSec, b.startEpochSec + b.durationSec) - max(a.startEpochSec, b.startEpochSec)
        val shorter = min(a.durationSec, b.durationSec)
        return if (shorter > 0) shared / shorter else 0.0
    }

    /**
     * Whether [stored] stays and [candidate] is left out when both are the same session: any other source wins (Garmin has
     * the FIT file), and of two health records a run before another sport, then the one with more data, the stored one when
     * they are equal.
     */
    fun keepsStored(stored: Activity, candidate: Activity): Boolean =
        !isHealth(stored) || rank(stored) >= rank(candidate)

    /** The [stored] health runs and other sessions that [synced] activities from another source replace. */
    fun replacedBy(synced: List<Activity>, stored: List<Activity>): Map<Long, Long> =
        stored.filter(::isHealth).mapNotNull { health ->
            synced.firstOrNull { !isHealth(it) && isSameSession(it, health) }?.let { health.id to it.id }
        }.toMap()

    /** Whether [activity] was read from a phone health store: Health Connect, or Apple Health on iOS (IOS-090). */
    fun isHealth(activity: Activity): Boolean = activity.source in HEALTH_SOURCES

    /**
     * Resting HR, HRV and sleep per local date: the last resting HR of the day, the main sleep that ended on it, and the
     * mean HRV during that sleep (of the whole day without one).
     */
    fun days(restingHr: List<HealthReading>, hrv: List<HealthReading>, sleep: List<HealthSleep>): Map<String, HealthDay> {
        // The main sleep of the day: naps, and the same night from a second app, are left out.
        val nights = sleep.groupBy { it.date }.mapValues { (_, all) -> all.maxBy { it.asleepMs() } }
        val resting = restingHr.groupBy { it.date }.mapValues { (_, all) -> all.maxBy { it.timeMs }.value }
        // Readings from before midnight belong to the night that ends the next day.
        val inNight = nights.mapValues { (_, n) -> hrv.filter { it.timeMs in n.startMs..n.endMs } }.filterValues { it.isNotEmpty() }
        val byDate = (hrv - inNight.values.flatten().toSet()).groupBy { it.date }
        val hrvByDay = (byDate + inNight).mapValues { (date, all) -> fromOneApp(all, nights[date]?.origin) }
        return (nights.keys + resting.keys + hrvByDay.keys).associateWith { date ->
            HealthDay(
                restingHr = resting[date]?.roundToInt()?.takeIf { it > 0 },
                hrvMs = hrvByDay[date],
                sleepSec = nights[date]?.asleepMs()?.let { (it / MS_PER_SEC).roundToInt() }?.takeIf { it > 0 }
            )
        }
    }

    /** The mean of the readings of one app: [preferred] (the one that recorded the night), else the one with the most. */
    private fun fromOneApp(readings: List<HealthReading>, preferred: String?): Double? {
        val byApp = readings.groupBy { it.origin }
        return (byApp[preferred] ?: byApp.values.maxByOrNull { it.size })?.map { it.value }?.averageOrNull()
    }

    private fun HealthSleep.asleepMs(): Long =
        if (stages.isEmpty()) endMs - startMs else stages.filter { it.asleep }.sumOf { it.endMs - it.startMs }

    /** How much a health record is worth keeping: a run first, then the values it has. */
    private fun rank(a: Activity): Int =
        (if (a.sport.isRun) RUN_RANK else 0) + listOf(a.distanceM > 0, a.avgHr != null, a.maxSpeedMps != null).count { it }

    private fun own(session: HealthSession, distances: List<HealthDistance>): List<HealthDistance> = distances
        .filter { it.origin == session.origin && it.endMs > it.startMs && it.endMs > session.startMs && it.startMs < session.endMs }
        .sortedBy { it.startMs }

    /** The metres that fall inside [fromMs]..[toMs], an interval that sticks out counting in proportion. */
    private fun HealthDistance.within(fromMs: Long, toMs: Long): Double {
        val overlap = min(endMs, toMs) - max(startMs, fromMs)
        return if (overlap <= 0) 0.0 else metres * overlap / (endMs - startMs)
    }

    /**
     * The samples on one time axis: every sample and every end of a distance interval. The distance is spread evenly
     * over each interval: a step at its end would read as an impossible sprint in the best efforts.
     */
    private fun streams(
        id: Long,
        session: HealthSession,
        hr: List<HealthSample>,
        speed: List<HealthSample>,
        distances: List<HealthDistance>
    ): ActivityStreams? {
        val times = buildSet {
            hr.forEach { add(it.timeMs) }
            speed.forEach { add(it.timeMs) }
            distances.forEach {
                add(max(it.startMs, session.startMs))
                add(min(it.endMs, session.endMs))
            }
        }.sorted()
        if (times.size < 2) return null
        return ActivityStreams(
            activityId = id,
            timeSec = DoubleArray(times.size) { (times[it] - session.startMs) / MS_PER_SEC },
            heartRate = channel(times, hr),
            speedMps = channel(times, speed),
            distanceM = distances.takeIf { it.isNotEmpty() }?.let { cumulative(times, session, it) }
        )
    }

    private fun channel(times: List<Long>, samples: List<HealthSample>): DoubleArray? {
        if (samples.isEmpty()) return null
        val byTime = samples.associate { it.timeMs to it.value }
        return DoubleArray(times.size) { byTime[times[it]] ?: Double.NaN }
    }

    private fun cumulative(times: List<Long>, session: HealthSession, distances: List<HealthDistance>): DoubleArray {
        val out = DoubleArray(times.size)
        var done = 0.0
        var next = 0
        times.forEachIndexed { i, t ->
            while (next < distances.size && distances[next].endMs <= t) {
                done += distances[next].within(session.startMs, session.endMs)
                next++
            }
            // Intervals from one app may overlap a little: never let the running total go back.
            val partial = distances.getOrNull(next)?.within(session.startMs, t) ?: 0.0
            out[i] = max(done + partial, if (i > 0) out[i - 1] else 0.0)
        }
        return out
    }

    private fun List<Double>.averageOrNull(): Double? = takeIf { it.isNotEmpty() }?.average()
}
