package org.stride.core.science.run

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable
import org.stride.core.science.model.Activity
import org.stride.core.science.model.SportType
import org.stride.core.science.util.clamp
import org.stride.core.science.util.gradeAdjustFactor
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * A run's streams as one clean cumulative track (RVP execution lane): the shared base of execution scoring, long-run
 * durability and the run page's splits. Pauses are shortened, GPS jumps replaced, and grade is read over 100 m of
 * distance, not per sample. Mirrors packages/core/src/science/run-track.ts. Every threshold is an engineering default
 * with no published source.
 */

/** Below this a sample counts as standing still (m/s). */
const val MIN_MOVING_MPS = 0.5

/** Faster than this is a GPS jump, not running (m/s, about 2:05 min/km). */
const val MAX_RUN_MPS = 8.0

/** Distance over which grade is measured, m. */
const val GRADE_WINDOW_M = 100.0

/** Climb per km from which a long run counts as hilly. */
const val HILLY_GAIN_M_PER_KM = 20.0

/** How much slower than the fastest split (as a share of its pace) reaches the shortest bar. */
const val SPLIT_BAR_SPAN = 0.5
const val SPLIT_BAR_MIN = 0.15

/** A last piece shorter than this share of the unit is dropped. */
private const val SPLIT_MIN_PART = 0.05

/** Recorded laps count as splits when each full lap is within this share of the unit. */
private const val SPLIT_LAP_TOLERANCE = 0.02

private const val METERS_PER_KM = 1000.0
private const val MAX_GRADE = 0.45

/** The sports execution scoring and durability read as a run. */
internal val RUN_SPORTS = setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN)

/** A hole in the recording shorter than this hides nothing worth a word, s. */
const val RECORDING_GAP_MIN_SEC = 60.0

/** A hole is also at least this many times the usual time between samples. */
const val RECORDING_GAP_SAMPLES = 4

/** Covering at least this speed (m/s) on average across the hole means running on, not standing. */
const val RECORDING_GAP_MIN_MPS = 1.5

/** Cumulative arrays, one value per sample, all starting at 0. Mirrors run-track.ts#RunTrack. */
class RunTrack internal constructor(
    /** The track's clock, s: moving time plus each pause cut to `keepPauseSec`. */
    val clock: DoubleArray,
    val distanceM: DoubleArray,
    /** Grade-adjusted distance: what the same effort covers on the flat. */
    val flatDistanceM: DoubleArray,
    val movingSec: DoubleArray,
    /** Heart beats per minute x moving seconds, over the seconds that have a heart rate. */
    val hrSec: DoubleArray,
    /** Moving seconds that have a heart rate. */
    val hrCoveredSec: DoubleArray,
    val pausedSec: Double,
    val longestPauseSec: Double,
    /** Climb in metres from the smoothed altitude; null without altitude or grade. */
    val gainM: Double?
)

/**
 * A stretch that was run but not recorded, such as a lost GPS signal: [from]..[to] on the track's clock. [sec] is how long it
 * really took (the clock may show less), and [pausedSec] the part the track took for a stop. Mirrors run-track.ts#RecordingGap.
 */
internal class RecordingGap(val from: Double, val to: Double, val sec: Double, val pausedSec: Double)

/**
 * The holes in the distance of [activity]: no samples, or a distance that stands still, and then further on by as much as
 * running takes. A stop is not a hole: the distance is where it was. Mirrors run-track.ts#recordingGaps.
 */
internal fun recordingGaps(activity: Activity, track: RunTrack): List<RecordingGap> {
    val time = activity.streams?.time ?: return emptyList()
    val distance = activity.streams?.distance?.takeIf { it.size == time.size } ?: return emptyList()
    val last = time.size - 1
    val minSec = max(RECORDING_GAP_MIN_SEC, (RECORDING_GAP_SAMPLES * (time[last] - time[0])) / last)
    val gaps = mutableListOf<RecordingGap>()
    var seen = 0
    for (i in 1..last) {
        if (distance[i] <= distance[seen]) continue
        val sec = time[i] - time[seen]
        val speed = if (sec > 0) (distance[i] - distance[seen]) / sec else 0.0
        if (sec >= minSec && speed in RECORDING_GAP_MIN_MPS..MAX_RUN_MPS) {
            val paused = max(0.0, sec - (track.movingSec[i] - track.movingSec[seen]))
            gaps += RecordingGap(track.clock[seen], track.clock[i], sec, paused)
        }
        seen = i
    }
    return gaps
}

/** Whether the distance of [activity] can be trusted for pace: false on a treadmill and for manual entries. */
fun paceTrusted(activity: Activity): Boolean = !activity.trainer && !activity.manual && activity.sportType != SportType.TREADMILL_RUN

/** The value of [ys] at [x] on the non-decreasing [xs] (linear, clamped at the ends). Mirrors run-track.ts#valueAt. */
internal fun valueAt(xs: DoubleArray, ys: DoubleArray, x: Double): Double {
    val last = xs.size - 1
    if (last < 0) return 0.0
    if (x <= xs[0]) return ys[0]
    if (x >= xs[last]) return ys[last]
    var lo = 0
    var hi = last
    while (hi - lo > 1) {
        val mid = (lo + hi) / 2
        if (xs[mid] <= x) lo = mid else hi = mid
    }
    val span = xs[hi] - xs[lo]
    return if (span > 0) ys[lo] + ((x - xs[lo]) / span) * (ys[hi] - ys[lo]) else ys[hi]
}

/** Grade (fraction) of the interval ending at each sample; null without altitude or grade. */
private fun smoothedGrades(activity: Activity, distance: DoubleArray): DoubleArray? {
    val n = distance.size
    val altitude = activity.streams?.altitude?.takeIf { it.isNotEmpty() && it.size == n }?.toDoubleArray()
    if (altitude != null) {
        val total = distance[n - 1]
        return DoubleArray(n) { i ->
            val from = max(0.0, distance[i] - GRADE_WINDOW_M / 2)
            val to = min(total, distance[i] + GRADE_WINDOW_M / 2)
            if (to - from < GRADE_WINDOW_M / 4) {
                0.0
            } else {
                val rise = valueAt(distance, altitude, to) - valueAt(distance, altitude, from)
                clamp(rise / (to - from), -MAX_GRADE, MAX_GRADE)
            }
        }
    }
    val grade = activity.streams?.gradeSmooth?.takeIf { it.size == n } ?: return null
    return DoubleArray(n) { grade[it] / 100 }
}

/** The samples with GPS jumps and standing time taken out. */
private class CleanSamples(val dt: DoubleArray, val metres: DoubleArray, val moving: BooleanArray, val distance: DoubleArray)

private fun cleanSamples(time: List<Double>, distance: List<Double>?, velocity: List<Double>?, moving: List<Boolean>?): CleanSamples {
    val n = time.size
    val out = CleanSamples(DoubleArray(n), DoubleArray(n), BooleanArray(n), DoubleArray(n))
    var lastGood = 0.0
    for (i in 1 until n) {
        val dt = max(0.0, time[i] - time[i - 1])
        out.dt[i] = dt
        var speed = 0.0
        if (dt > 0) {
            speed = if (distance != null) max(0.0, distance[i] - distance[i - 1]) / dt else max(0.0, velocity?.get(i) ?: 0.0)
            if (speed > MAX_RUN_MPS) {
                val device = velocity?.get(i) ?: lastGood
                speed = if (device <= MAX_RUN_MPS) device else lastGood
            }
            lastGood = speed
        }
        out.moving[i] = dt > 0 && speed >= MIN_MOVING_MPS && (moving == null || moving[i])
        out.metres[i] = if (out.moving[i]) speed * dt else 0.0
        out.distance[i] = out.distance[i - 1] + out.metres[i]
    }
    return out
}

/**
 * The track of [activity], or null without a time stream plus distance or speed. Pauses longer than [keepPauseSec] are
 * cut to it on the clock (0 leaves moving time only). Mirrors run-track.ts#buildRunTrack.
 */
fun buildRunTrack(activity: Activity, keepPauseSec: Double = 0.0): RunTrack? {
    val s = activity.streams
    val time = s?.time?.takeIf { it.size >= 2 } ?: return null
    val n = time.size
    val distance = s.distance?.takeIf { it.size == n }
    val velocity = s.velocitySmooth?.takeIf { it.size == n }
    if (distance == null && velocity == null) return null
    val hr = s.heartrate?.takeIf { it.size == n }
    val clean = cleanSamples(time, distance, velocity, s.moving?.takeIf { it.size == n })
    val grades = smoothedGrades(activity, clean.distance)

    // A pause is a whole run of standing samples: it is shortened as one.
    val scale = DoubleArray(n) { 1.0 }
    var pausedSec = 0.0
    var longest = 0.0
    var i = 1
    while (i < n) {
        var end = i
        var pause = 0.0
        while (end < n && !clean.moving[end]) {
            pause += clean.dt[end]
            end++
        }
        if (pause > keepPauseSec) scale.fill(keepPauseSec / pause, i, end)
        pausedSec += pause
        longest = max(longest, pause)
        i = max(end, i + 1)
    }

    val clock = DoubleArray(n)
    val flat = DoubleArray(n)
    val movingSec = DoubleArray(n)
    val hrSec = DoubleArray(n)
    val hrCovered = DoubleArray(n)
    var gain = 0.0
    for (j in 1 until n) {
        val grade = grades?.get(j) ?: 0.0
        val moved = if (clean.moving[j]) clean.dt[j] else 0.0
        val bpm = hr?.get(j)?.takeIf { it > 0 }
        val beat = if (bpm != null) moved else 0.0
        clock[j] = clock[j - 1] + clean.dt[j] * scale[j]
        flat[j] = flat[j - 1] + clean.metres[j] * gradeAdjustFactor(grade)
        movingSec[j] = movingSec[j - 1] + moved
        hrSec[j] = hrSec[j - 1] + (bpm ?: 0.0) * beat
        hrCovered[j] = hrCovered[j - 1] + beat
        gain += max(0.0, clean.metres[j] * grade)
    }
    if (movingSec[n - 1] <= 0) return null
    val gainM = if (grades != null) gain else null
    return RunTrack(clock, clean.distance, flat, movingSec, hrSec, hrCovered, pausedSec, longest, gainM)
}

/** Whether the track climbs at least [gainPerKm] metres per km; false when the climb is not known. Mirrors run-track.ts#isHilly. */
fun isHilly(track: RunTrack, gainPerKm: Double = HILLY_GAIN_M_PER_KM): Boolean {
    val km = track.distanceM.last() / METERS_PER_KM
    return track.gainM != null && km > 0 && track.gainM / km >= gainPerKm
}

/** What was run between two points of the track's clock. */
internal class TrackSlice(val distanceM: Double, val flatDistanceM: Double, val movingSec: Double, val averageHr: Double?)

/** Mirrors run-track.ts#sliceTrack. */
internal fun sliceTrack(track: RunTrack, from: Double, to: Double): TrackSlice {
    fun diff(ys: DoubleArray) = valueAt(track.clock, ys, to) - valueAt(track.clock, ys, from)
    val covered = diff(track.hrCoveredSec)
    return TrackSlice(
        distanceM = diff(track.distanceM),
        flatDistanceM = diff(track.flatDistanceM),
        movingSec = diff(track.movingSec),
        averageHr = if (covered > 0) diff(track.hrSec) / covered else null
    )
}

/** A recorded lap, as far as the engine reads it. Mirrors run-track.ts#RunLap. */
@Serializable
data class RunLap(val startOffsetSec: Double, val durationSec: Double, val distanceM: Double, val averageHr: Double? = null)

/** One km (or mile) of a run and its bar. Mirrors run-track.ts#RunSplit. */
@Serializable
data class RunSplit(
    /** 1-based. */
    val n: Int,
    val distanceM: Double,
    val durationSec: Double,
    val paceSecPerKm: Double,
    val averageHr: Double? = null,
    /** 0..1, longer is faster: 1 is the fastest full split. */
    val fraction: Double,
    /** The last, shorter piece. */
    val partial: Boolean
)

private class Piece(val distanceM: Double, val durationSec: Double, val averageHr: Double?)

private fun trackPieces(track: RunTrack, unitM: Double): List<Piece> {
    val total = track.distanceM.last()
    val pieces = mutableListOf<Piece>()
    var from = 0.0
    while (from < total) {
        val to = min(total, from + unitM)
        if (to - from < unitM * SPLIT_MIN_PART) break
        val slice = sliceTrack(track, valueAt(track.distanceM, track.clock, from), valueAt(track.distanceM, track.clock, to))
        pieces += Piece(to - from, slice.movingSec, slice.averageHr)
        from += unitM
    }
    return pieces
}

private fun lapPieces(laps: List<RunLap>, unitM: Double): List<Piece> {
    val usable = laps.filter { it.distanceM >= unitM * SPLIT_MIN_PART && it.durationSec > 0 }
    val unitLaps = usable.dropLast(1).all { abs(it.distanceM - unitM) <= unitM * SPLIT_LAP_TOLERANCE }
    if (usable.size < 2 || !unitLaps) return emptyList()
    return usable.map { Piece(it.distanceM, it.durationSec, it.averageHr) }
}

/**
 * The run cut into [unitM] splits (1000 or 1609.344) in moving time, with bar lengths. Without streams the recorded laps
 * are used when they are unit laps; otherwise there are no splits. Mirrors run-track.ts#runSplits.
 */
fun runSplits(activity: Activity, laps: List<RunLap>, unitM: Double = METERS_PER_KM): List<RunSplit> {
    val pieces = buildRunTrack(activity)?.let { trackPieces(it, unitM) } ?: lapPieces(laps, unitM)
    if (pieces.isEmpty()) return emptyList()
    fun isPartial(p: Piece) = p.distanceM < unitM * (1 - SPLIT_LAP_TOLERANCE)
    val paces = pieces.map { (it.durationSec * METERS_PER_KM) / it.distanceM }
    val fastest = paces.filterIndexed { i, _ -> !isPartial(pieces[i]) }.ifEmpty { paces }.min()
    return pieces.mapIndexed { i, p ->
        RunSplit(
            n = i + 1,
            distanceM = jsRound(p.distanceM),
            durationSec = jsRound(p.durationSec),
            paceSecPerKm = jsRound(paces[i]),
            averageHr = p.averageHr?.let { toFixed(it, 1) },
            fraction = toFixed(clamp(1 - (paces[i] / fastest - 1) / SPLIT_BAR_SPAN, SPLIT_BAR_MIN, 1.0), 3),
            partial = isPartial(p)
        )
    }
}
