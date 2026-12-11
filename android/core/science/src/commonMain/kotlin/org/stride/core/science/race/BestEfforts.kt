package org.stride.core.science.race

import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivityStreams
import org.stride.core.science.model.SportType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound

/*
 * Personal records (RACE-013). Mirrors packages/core/src/science/best-efforts.ts.
 *
 * Two kinds of effort count: `segment` (the fastest contiguous stretch of an activity's distance/time
 * streams, trusted-pace runs only) and `race` (a whole race's elapsed time when the race, AFTER user
 * overrides, is within 2% of a standard distance). The PR table is a pure fold over stored efforts: a PR is
 * replaced only by a STRICTLY faster effort, and history is the chronological progression. A rejected race
 * therefore loses only its whole-race time; its segment efforts still count.
 */

/** The standard distances Stride tracks PRs for. Mirrors packages/schemas race.ts#PrDistance. */
@Serializable
enum class PrDistance(val label: String, val meters: Double) {
    @SerialName("400m")
    M400("400 m", 400.0),

    @SerialName("1k")
    K1("1 km", 1000.0),

    @SerialName("1mi")
    MILE("1 mile", 1609.344),

    @SerialName("5k")
    K5("5k", 5000.0),

    @SerialName("10k")
    K10("10k", 10000.0),

    @SerialName("half")
    HALF("Half marathon", 21097.5),

    @SerialName("marathon")
    MARATHON("Marathon", 42195.0);

    /** The wire key (`"5k"`), as stored and as the TS schema spells it. */
    val key: String get() = KEYS.getValue(this)

    companion object {
        private val KEYS = mapOf(
            M400 to "400m",
            K1 to "1k",
            MILE to "1mi",
            K5 to "5k",
            K10 to "10k",
            HALF to "half",
            MARATHON to "marathon"
        )

        fun fromKey(key: String): PrDistance? = entries.firstOrNull { it.key == key }
    }
}

/** A race counts for a standard distance when within ±2% of it. */
const val PR_RACE_DISTANCE_TOLERANCE = 0.02

/** A PR set within this many days of the reference day is "new". */
const val NEW_PR_WINDOW_DAYS = 7

/** How an effort was measured. */
@Serializable
enum class EffortMethod {
    @SerialName("segment")
    SEGMENT,

    @SerialName("race")
    RACE;

    val key: String get() = if (this == SEGMENT) "segment" else "race"
}

/** The fastest contiguous segment of one target distance. Mirrors best-efforts.ts#BestEffort. */
@Serializable
data class BestEffort(val meters: Double, val timeSec: Double, val startOffsetSec: Double)

/** One timed effort over a standard distance. Mirrors packages/schemas race.ts#PersonalBestEffort. */
@Serializable
data class PersonalBestEffort(
    val distance: PrDistance,
    val meters: Double,
    val timeSec: Double,
    val method: EffortMethod,
    val activityId: String,
    val activityName: String,
    /** Local calendar day, YYYY-MM-DD. */
    val date: String,
    /** ISO-8601 UTC start of the activity. */
    val startDate: String,
    /** Segment efforts only. */
    val startOffsetSec: Double? = null
)

/** The record for one distance. Mirrors packages/schemas race.ts#PersonalRecord. */
@Serializable
data class PersonalRecord(
    val distance: PrDistance,
    val label: String,
    val meters: Double,
    val best: PersonalBestEffort,
    /** Every PR ever set at this distance, oldest first; the last one is [best]. */
    val history: List<PersonalBestEffort>,
    val isNew: Boolean,
    val improvementSec: Double? = null
)

/** The PR table. Mirrors packages/schemas race.ts#PersonalRecords. */
@Serializable
data class PersonalRecords(
    val asOf: String,
    val newWindowDays: Int,
    val records: List<PersonalRecord>,
    val missing: List<PrDistance>
)

/** The race fields [raceEfforts] reads. Mirrors the `Pick<RaceResult, ...>` in best-efforts.ts. */
@Serializable
data class RaceEffortRef(
    val activityId: String,
    val name: String,
    val date: String,
    val startDate: String,
    val distance: Double,
    val movingTime: Double,
    val elapsedTime: Double,
    val isRace: Boolean,
    val sportType: SportType,
    val vdot: Double
)

/** A resolved race as a [RaceEffortRef] (its final, override-applied verdict). */
fun ResolvedRaceResult.toEffortRef(): RaceEffortRef =
    RaceEffortRef(activityId, name, date, startDate, distance, movingTime, elapsedTime, isRace, sportType, vdot)

private val RUN_TYPES = setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN)

/** JS `Math.round(x * 100) / 100`. */
private fun round2(x: Double): Double = jsRound(x * 100) / 100

/**
 * The fastest contiguous segment of each target distance in index-aligned `time` (s) and cumulative
 * `distance` (m) streams; time-vs-distance is linear between samples, so the optimum has an edge on a sample
 * and two two-pointer sweeps are exact. Non-finite or non-advancing samples are dropped, distance is clamped
 * to its running max, and targets longer than the activity are omitted. Mirrors best-efforts.ts#bestEfforts.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "LoopWithTooManyJumpStatements")
fun bestEfforts(streams: ActivityStreams, distances: List<Double>): List<BestEffort> {
    val rawT = streams.time.orEmpty()
    val rawD = streams.distance.orEmpty()
    val len = minOf(rawT.size, rawD.size)
    val t = ArrayList<Double>(len)
    val d = ArrayList<Double>(len)
    for (k in 0 until len) {
        val tk = rawT[k]
        val dk = rawD[k]
        if (!tk.isFinite() || !dk.isFinite()) continue
        if (t.isNotEmpty() && tk <= t.last()) continue
        t += tk
        d += if (d.isNotEmpty()) max(dk, d.last()) else dk
    }
    val n = t.size
    val out = mutableListOf<BestEffort>()
    if (n < 2) return out

    fun timeAt(k: Int, x: Double): Double {
        val span = d[k + 1] - d[k]
        if (span <= 0) return t[k + 1]
        return t[k] + ((t[k + 1] - t[k]) * (x - d[k])) / span
    }

    for (target in distances) {
        if (!(target > 0) || d[n - 1] - d[0] < target) continue
        var best = Double.POSITIVE_INFINITY
        var bestStart = 0.0

        // Sweep 1: segment ENDS at sample j; its start (d[j] - target) lies in [i, i+1].
        var i = 0
        for (j in 1 until n) {
            val startD = d[j] - target
            if (startD < d[0]) continue
            while (i + 1 < j && d[i + 1] <= startD) i++
            val ts = timeAt(i, startD)
            val dt = t[j] - ts
            if (dt < best) {
                best = dt
                bestStart = ts
            }
        }

        // Sweep 2: segment STARTS at sample s; its end (d[s] + target) lies in [k, k+1].
        var k = 0
        for (s in 0 until n - 1) {
            val endD = d[s] + target
            if (endD > d[n - 1]) break
            if (k < s) k = s
            while (k + 1 < n - 1 && d[k + 1] < endD) k++
            val te = timeAt(k, endD)
            val dt = te - t[s]
            if (dt < best) {
                best = dt
                bestStart = t[s]
            }
        }

        if (best.isFinite() && best > 0) {
            out += BestEffort(meters = target, timeSec = round2(best), startOffsetSec = round2(max(0.0, bestStart - t[0])))
        }
    }
    return out
}

private fun paceTrusted(a: Activity): Boolean = !a.trainer && !a.manual && a.sportType != SportType.TREADMILL_RUN

/**
 * The durable segment efforts of one activity: its best effort per tracked distance from streams. Empty for
 * non-runs, untrusted pace or no streams. Mirrors best-efforts.ts#activitySegmentEfforts.
 */
fun activitySegmentEfforts(activity: Activity): List<PersonalBestEffort> {
    if (activity.sportType !in RUN_TYPES || !paceTrusted(activity)) return emptyList()
    val streams = activity.streams ?: return emptyList()
    if (streams.time == null || streams.distance == null) return emptyList()
    val byMeters = PrDistance.entries.associateBy { it.meters }
    val date = DateKeys.toDateKey(activity.startDateLocal ?: activity.startDate)
    return bestEfforts(streams, PrDistance.entries.map { it.meters }).mapNotNull { e ->
        val p = byMeters[e.meters] ?: return@mapNotNull null
        PersonalBestEffort(
            distance = p,
            meters = p.meters,
            timeSec = e.timeSec,
            method = EffortMethod.SEGMENT,
            activityId = activity.id,
            activityName = activity.name,
            date = date,
            startDate = activity.startDate,
            startOffsetSec = e.startOffsetSec
        )
    }
}

/**
 * Whole-race efforts: each result that is a race (AFTER overrides), has trusted pace (`vdot > 0`) and is
 * within 2% of a standard distance counts its elapsed time (else moving time). Mirrors best-efforts.ts#raceEfforts.
 */
fun raceEfforts(races: List<RaceEffortRef>): List<PersonalBestEffort> = races.mapNotNull { r ->
    if (!r.isRace || r.vdot <= 0 || r.sportType == SportType.TREADMILL_RUN) return@mapNotNull null
    val timeSec = if (r.elapsedTime > 0) r.elapsedTime else r.movingTime
    if (!(timeSec > 0)) return@mapNotNull null
    val p = PrDistance.entries.firstOrNull { abs(r.distance - it.meters) <= it.meters * PR_RACE_DISTANCE_TOLERANCE }
        ?: return@mapNotNull null
    PersonalBestEffort(
        distance = p,
        meters = p.meters,
        timeSec = timeSec,
        method = EffortMethod.RACE,
        activityId = r.activityId,
        activityName = r.name,
        date = r.date,
        startDate = r.startDate
    )
}

private val CHRONOLOGICAL: Comparator<PersonalBestEffort> = compareBy<PersonalBestEffort> { it.startDate }
    .thenBy { it.timeSec }
    .thenBy { it.activityId }
    .thenBy { it.method.key }

/**
 * Folds efforts into the PR table. Efforts dated after [asOf] are ignored; per distance, efforts replay in
 * chronological order and become the PR only when STRICTLY faster; when the same activity holds the current
 * PR, the faster effort replaces it in place. Mirrors best-efforts.ts#buildPersonalRecords.
 */
fun buildPersonalRecords(
    efforts: List<PersonalBestEffort>,
    asOf: String,
    newWindowDays: Int = NEW_PR_WINDOW_DAYS
): PersonalRecords {
    val asOfDay = DateKeys.toDateKey(asOf)
    val records = mutableListOf<PersonalRecord>()
    val missing = mutableListOf<PrDistance>()
    for (p in PrDistance.entries) {
        val candidates = efforts.filter { it.distance == p && it.date <= asOfDay && it.timeSec > 0 }.sortedWith(CHRONOLOGICAL)
        val history = mutableListOf<PersonalBestEffort>()
        for (e in candidates) {
            val current = history.lastOrNull()
            if (current != null && e.timeSec >= current.timeSec) continue
            if (current != null && current.activityId == e.activityId) history[history.lastIndex] = e else history += e
        }
        val best = history.lastOrNull()
        if (best == null) {
            missing += p
            continue
        }
        val previous = history.getOrNull(history.size - 2)
        val age = DateKeys.daysBetween(best.date, asOfDay)
        records += PersonalRecord(
            distance = p,
            label = p.label,
            meters = p.meters,
            best = best,
            history = history.toList(),
            isNew = age in 0 until newWindowDays,
            improvementSec = previous?.let { round2(it.timeSec - best.timeSec) }
        )
    }
    return PersonalRecords(asOf = asOfDay, newWindowDays = newWindowDays, records = records, missing = missing)
}

/** The PR table from activities (segment efforts) plus resolved races (whole-race times). Mirrors best-efforts.ts#personalRecordsFrom. */
fun personalRecordsFrom(activities: List<Activity>, races: List<RaceEffortRef>, asOf: String): PersonalRecords =
    buildPersonalRecords(activities.flatMap(::activitySegmentEfforts) + raceEfforts(races), asOf)

/**
 * Distances whose PR changed between two tables (a new or first-ever best), shortest first. A distance that
 * lost its record is not a new PR. Mirrors best-efforts.ts#newPersonalRecords.
 */
fun newPersonalRecords(before: PersonalRecords, after: PersonalRecords): List<PrDistance> {
    val prior = before.records.associate { it.distance to it.best.timeSec }
    return after.records.filter { r -> prior[r.distance]?.let { r.best.timeSec < it } ?: true }.map { it.distance }
}

private const val SECONDS_PER_HOUR = 3600L
private const val SECONDS_PER_MINUTE = 60L

/** "20:35" / "1:36:05" for a duration in seconds (rounded to whole seconds). Mirrors best-efforts.ts#formatEffortTime. */
fun formatEffortTime(seconds: Double): String {
    val total = jsRound(seconds).toLong()
    val h = total / SECONDS_PER_HOUR
    val m = (total % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val s = total % SECONDS_PER_MINUTE
    val ss = s.toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$ss" else "$m:$ss"
}
