package org.stride.core.science.run

import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.model.Activity
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.mean
import org.stride.core.science.util.toFixed

/*
 * Long-run durability (RVP execution lane): how much pace fades and heart rate drifts between the early and the late
 * part of a long steady run, and whether that changes over a training block. The evidence (Smyth et al. 2022, doi
 * 10.1007/s40279-022-01680-5) was measured IN RACES: reading the same sign from training runs is an extrapolation, so
 * surfaces show [DURABILITY_CAVEAT] and nothing here feeds VDOT, load, paces or the plan.
 * Mirrors packages/core/src/science/durability.ts. Every threshold is an engineering default.
 */

/** Shortest moving time compared, s (75 min). */
const val DURABILITY_MIN_SEC = 4500.0

/** The first minutes are left out: heart rate is still rising to the effort. */
const val DURABILITY_SETTLE_SEC = 600.0

/** Heat slowdown (%) from which a run is not comparable. */
const val DURABILITY_HOT_PCT = 2.0

/** Share of the elapsed time spent standing from which a run is stop-start. */
const val DURABILITY_STOPPED_SHARE = 0.1

/** One stop this long lets heart rate recover, s. */
const val DURABILITY_LONG_STOP_SEC = 300.0

/** Minute-to-minute variation of pace from which a run is a workout. */
const val DURABILITY_SPEED_CV = 0.1

/** Below 5% is "held", above 10% "faded": the common coaching bands `aerobicDecoupling` already uses. */
const val DURABILITY_HELD_PCT = 5.0
const val DURABILITY_FADED_PCT = 10.0

/** Comparable runs a trend needs, and the change (percentage points) that counts as one. */
const val DURABILITY_TREND_MIN_RUNS = 4
const val DURABILITY_TREND_POINTS = 1.5

const val DURABILITY_CAVEAT =
    "The research behind this measured races. Reading it from training runs is an estimate, so use it as a hint, not a score."

/** Why a run is not compared, with the sentence that says so. Mirrors durability.ts#DurabilityReason. */
@Serializable
enum class DurabilityReason(val text: String) {
    @SerialName("not_a_run")
    NOT_A_RUN("Not comparable: this is not a run."),

    @SerialName("no_streams")
    NO_STREAMS("Not comparable: this run has no second-by-second data."),

    @SerialName("treadmill")
    TREADMILL("Not comparable: treadmill pace is an estimate."),

    @SerialName("too_short")
    TOO_SHORT("Not comparable: only steady runs of 75 minutes or more are compared."),

    @SerialName("race")
    RACE("Not comparable: a race is a different effort from a training run."),

    @SerialName("workout")
    WORKOUT("Not comparable: the pace changed on purpose during this run."),

    @SerialName("stop_start")
    STOP_START("Not comparable: long stops let the heart rate recover."),

    @SerialName("hot")
    HOT("Not comparable: heat raises the heart rate on its own."),

    @SerialName("hilly")
    HILLY("Not comparable: hills change pace and heart rate too much.")
}

/** Mirrors durability.ts#DurabilityWord. */
@Serializable
enum class DurabilityWord(val text: String) {
    @SerialName("held")
    HELD("Held steady to the end"),

    @SerialName("some_fade")
    SOME_FADE("Faded a little late on"),

    @SerialName("faded")
    FADED("Faded late on")
}

/** Air temperature and dew point during the run, °C. */
@Serializable
data class RunConditions(val tempC: Double, val dewPointC: Double)

/** Mirrors durability.ts#DurabilityOptions. */
@Serializable
data class DurabilityOptions(
    /** The planned session had faster parts, so the pace changed on purpose. */
    val workout: Boolean = false,
    val conditions: RunConditions? = null
)

/** One part (early or late) of the run; the pace is grade-adjusted when `gradeAdjusted`. */
@Serializable
data class DurabilityPart(val paceSecPerKm: Double, val averageHr: Double? = null)

/** Mirrors durability.ts#RunDurability. */
@Serializable
data class RunDurability(
    val comparable: Boolean,
    val reason: DurabilityReason? = null,
    val reasonText: String? = null,
    val early: DurabilityPart? = null,
    val late: DurabilityPart? = null,
    /** How much slower the late part was, % of the early speed; negative means faster. */
    val paceFadePct: Double? = null,
    /** How much higher the heart rate was late on, %. */
    val hrDriftPct: Double? = null,
    /** Speed per heartbeat lost from early to late, %: pace fade and heart-rate drift in one number. */
    val efficiencyLossPct: Double? = null,
    val word: DurabilityWord? = null,
    /** The paces take the hills out (altitude was recorded). */
    val gradeAdjusted: Boolean? = null,
    /** False when no weather was given, so a hot day could not be ruled out. */
    val heatChecked: Boolean? = null
)

private fun variation(speeds: List<Double>): Double {
    val avg = mean(speeds)
    return if (avg > 0) sqrt(mean(speeds.map { (it - avg) * (it - avg) })) / avg else 0.0
}

/**
 * Coefficient of variation of the minute-by-minute speed, after the settling time. The steadier of real and grade-adjusted
 * speed counts: on hills one of them always varies, in a workout both do.
 */
private fun speedVariation(track: RunTrack, total: Double): Double {
    val minutes = mutableListOf<TrackSlice>()
    var t = DURABILITY_SETTLE_SEC
    while (t + 60 <= total) {
        minutes += sliceTrack(track, t, t + 60)
        t += 60
    }
    return min(variation(minutes.map { it.distanceM / 60 }), variation(minutes.map { it.flatDistanceM / 60 }))
}

private fun wordOf(lossPct: Double): DurabilityWord = when {
    lossPct < DURABILITY_HELD_PCT -> DurabilityWord.HELD
    lossPct <= DURABILITY_FADED_PCT -> DurabilityWord.SOME_FADE
    else -> DurabilityWord.FADED
}

private fun isHot(conditions: RunConditions): Boolean {
    val pct = heatAdjustmentPct(conditions.tempC, conditions.dewPointC).pct
    return pct == null || pct >= DURABILITY_HOT_PCT
}

private fun isStopStart(track: RunTrack, total: Double): Boolean =
    track.pausedSec / (total + track.pausedSec) >= DURABILITY_STOPPED_SHARE || track.longestPauseSec >= DURABILITY_LONG_STOP_SEC

/** Why [activity] is not compared, or null when it is. The order is the order the reasons are given in. */
private fun notComparable(activity: Activity, track: RunTrack?, options: DurabilityOptions): DurabilityReason? {
    val total = track?.clock?.last() ?: 0.0
    return when {
        activity.sportType !in RUN_SPORTS -> DurabilityReason.NOT_A_RUN
        !paceTrusted(activity) -> DurabilityReason.TREADMILL
        activity.movingTime < DURABILITY_MIN_SEC -> DurabilityReason.TOO_SHORT
        track == null -> DurabilityReason.NO_STREAMS
        total < DURABILITY_MIN_SEC -> DurabilityReason.TOO_SHORT
        activity.isRaceFlagged == true -> DurabilityReason.RACE
        options.workout -> DurabilityReason.WORKOUT
        options.conditions?.let(::isHot) == true -> DurabilityReason.HOT
        isHilly(track) -> DurabilityReason.HILLY
        isStopStart(track, total) -> DurabilityReason.STOP_START
        speedVariation(track, total) >= DURABILITY_SPEED_CV -> DurabilityReason.WORKOUT
        else -> null
    }
}

/**
 * Early against late in one run: after the first [DURABILITY_SETTLE_SEC], the first third of the moving time against the
 * last third. Not comparable (with the reason) unless the run is long, steady, outdoors, not hilly, not hot and without
 * long stops. Without heart rate only the pace fade is given. Mirrors durability.ts#runDurability.
 */
fun runDurability(activity: Activity, options: DurabilityOptions = DurabilityOptions()): RunDurability {
    val track = if (activity.movingTime >= DURABILITY_MIN_SEC) buildRunTrack(activity) else null
    val reason = notComparable(activity, track, options)
    if (reason != null || track == null) {
        return RunDurability(comparable = false, reason = reason, reasonText = reason?.text)
    }
    val total = track.clock.last()
    val third = (total - DURABILITY_SETTLE_SEC) / 3
    val early = sliceTrack(track, DURABILITY_SETTLE_SEC, DURABILITY_SETTLE_SEC + third)
    val late = sliceTrack(track, total - third, total)
    val v1 = early.flatDistanceM / early.movingSec
    val v2 = late.flatDistanceM / late.movingSec
    val fade = ((v1 - v2) / v1) * 100
    val hr1 = early.averageHr
    val hr2 = late.averageHr
    val withHr = hr1 != null && hr2 != null
    val loss = if (hr1 != null && hr2 != null) (1 - v2 / hr2 / (v1 / hr1)) * 100 else fade
    return RunDurability(
        comparable = true,
        early = DurabilityPart(jsRound(1000 / v1), hr1?.takeIf { withHr }?.let { toFixed(it, 1) }),
        late = DurabilityPart(jsRound(1000 / v2), hr2?.takeIf { withHr }?.let { toFixed(it, 1) }),
        paceFadePct = toFixed(fade, 1),
        hrDriftPct = if (hr1 != null && hr2 != null) toFixed(((hr2 - hr1) / hr1) * 100, 1) else null,
        efficiencyLossPct = if (withHr) toFixed(loss, 1) else null,
        word = wordOf(loss),
        gradeAdjusted = track.gainM != null,
        heatChecked = options.conditions != null
    )
}

/** One long run of the block; [date] is the local YYYY-MM-DD. */
@Serializable
data class DurabilityRun(val activityId: String, val date: String, val result: RunDurability)

/** Mirrors durability.ts#DurabilityDirection. */
@Serializable
enum class DurabilityDirection(val text: String) {
    @SerialName("improving")
    IMPROVING("You are holding pace better late in your long runs."),

    @SerialName("steady")
    STEADY("Late in your long runs you are holding pace about as well as before."),

    @SerialName("slipping")
    SLIPPING("You are fading a little more late in your long runs. Tiredness, heat and fuelling all do this."),

    @SerialName("not_enough")
    NOT_ENOUGH("A trend needs $DURABILITY_TREND_MIN_RUNS steady long runs that can be compared.")
}

/** One comparable run; [lossPct] is its efficiency loss. */
@Serializable
data class DurabilityPoint(val activityId: String, val date: String, val lossPct: Double)

/** A long run left out of the trend, with the reason. */
@Serializable
data class DurabilityLeftOut(val activityId: String, val date: String, val reason: DurabilityReason)

/** Mirrors durability.ts#DurabilityTrend. */
@Serializable
data class DurabilityTrend(
    /** Oldest first. */
    val points: List<DurabilityPoint>,
    val leftOut: List<DurabilityLeftOut>,
    val direction: DurabilityDirection,
    /** Later half's median minus the earlier half's, percentage points; negative is better. */
    val changePoints: Double? = null,
    val text: String,
    val caveat: String
)

private fun median(values: List<Double>): Double {
    val s = values.sorted()
    val mid = s.size / 2
    return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2
}

/** How many more comparable long runs a trend needs, given the [compared] ones there are; 0 when there are enough. */
fun durabilityRunsMissing(compared: Int): Int = maxOf(0, DURABILITY_TREND_MIN_RUNS - compared)

/**
 * The trend over a training block, [from]..[to] (YYYY-MM-DD, inclusive): the median loss of the later half of the
 * comparable runs against the earlier half (a middle run belongs to neither). Runs that are simply too short are not long
 * runs and are not listed. Mirrors durability.ts#durabilityTrend.
 */
fun durabilityTrend(runs: List<DurabilityRun>, from: String, to: String): DurabilityTrend {
    val points = mutableListOf<DurabilityPoint>()
    val leftOut = mutableListOf<DurabilityLeftOut>()
    for (run in runs.filter { it.date in from..to }.sortedWith(compareBy({ it.date }, { it.activityId }))) {
        val loss = run.result.efficiencyLossPct
        val reason = run.result.reason
        if (run.result.comparable && loss != null) {
            points += DurabilityPoint(run.activityId, run.date, loss)
        } else if (reason != null && reason != DurabilityReason.TOO_SHORT && reason != DurabilityReason.NOT_A_RUN) {
            leftOut += DurabilityLeftOut(run.activityId, run.date, reason)
        }
    }
    if (points.size < DURABILITY_TREND_MIN_RUNS) {
        val direction = DurabilityDirection.NOT_ENOUGH
        return DurabilityTrend(points, leftOut, direction, text = direction.text, caveat = DURABILITY_CAVEAT)
    }
    val half = points.size / 2
    val losses = points.map { it.lossPct }
    val change = toFixed(median(losses.takeLast(half)) - median(losses.take(half)), 1)
    val direction = when {
        change <= -DURABILITY_TREND_POINTS -> DurabilityDirection.IMPROVING
        change >= DURABILITY_TREND_POINTS -> DurabilityDirection.SLIPPING
        else -> DurabilityDirection.STEADY
    }
    return DurabilityTrend(points, leftOut, direction, change, direction.text, DURABILITY_CAVEAT)
}
