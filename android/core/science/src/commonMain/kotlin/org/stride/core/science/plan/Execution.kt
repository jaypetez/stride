package org.stride.core.science.plan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.model.Activity
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.run.RUN_SPORTS
import org.stride.core.science.run.RecordingGap
import org.stride.core.science.run.RunConditions
import org.stride.core.science.run.RunLap
import org.stride.core.science.run.RunTrack
import org.stride.core.science.run.buildRunTrack
import org.stride.core.science.run.isHilly
import org.stride.core.science.run.paceTrusted
import org.stride.core.science.run.recordingGaps
import org.stride.core.science.run.sliceTrack
import org.stride.core.science.run.valueAt
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * Execution scoring (RVP execution lane): a finished run lined up with the steps of the planned session it was matched to
 * ([alignSteps]), and what each step asked for against what was run. It only describes: it never changes the matching, VDOT,
 * load or the plan. Pauses are left out; steps on hills are judged on grade-adjusted pace; heat widens the slow side of the
 * range and never the fast side; a treadmill or a manual entry is judged on time only; easy steps and recoveries can never
 * be "too slow". What the data does not show (only totals, or a hole in the recording) is "could not compare", never a failed
 * session. Mirrors packages/core/src/coach/execution.ts. Every threshold is an engineering default.
 */

/** How far outside its range a pace may be and still count as on target (GPS error is about this big). */
const val EXECUTION_PACE_TOLERANCE = 0.02

/** A faster step slower than its range by more than this was not run as such: "not found". */
const val EXECUTION_NOT_FOUND_SLOWER = 0.15

/** Share of the planned length from which a step (or a whole run) is not "cut short". */
const val EXECUTION_FULL_LENGTH = 0.9

/** The same for warm-ups, cool-downs and recoveries, where the exact length matters less. */
const val EXECUTION_FULL_LENGTH_EASY = 0.5

/** Steps shorter than this are too short for a GPS pace (strides), s. */
const val EXECUTION_MIN_PACE_SEC = 30.0

/** A step is judged on its grade-adjusted pace when the hills change it by at least this share. */
const val EXECUTION_GRADE_SHARE = 0.03

/** A single-step run longer than the plan by more than this share is said to be longer than planned. */
const val EXECUTION_LONGER = 1.2

/**
 * The fast end of an easy range as a share of its slow end, for an easy session that names only one pace and no VDOT:
 * about the width of Daniels' easy range (DRF4 Table 5.2).
 */
const val EXECUTION_EASY_BAND = 0.89

/** A step is not judged when at least this share of it falls in a hole in the recording. */
const val EXECUTION_GAP_SHARE = 0.2

/** With at least this share of the faster parts not judged, neither is the session. */
const val EXECUTION_UNCOMPARED_SHARE = 0.5

/** Climb per km from which the steps are searched for on grade-adjusted speed. */
private const val ALIGN_HILLY_M_PER_KM = 10.0

/** Pauses and unplanned running shorter than this are not mentioned, s. */
private const val MENTION_PAUSE_SEC = 60.0
private const val MENTION_EXTRA_SEC = 180.0

/** One word for a step or a session. Mirrors execution.ts#StepStatus and #STEP_STATUS_TEXT. */
@Serializable
enum class StepStatus(val text: String, internal val counted: String) {
    @SerialName("on_target")
    ON_TARGET("On target", "on target"),

    @SerialName("a_little_fast")
    A_LITTLE_FAST("A little fast", "a little fast"),

    @SerialName("a_little_slow")
    A_LITTLE_SLOW("A little slow", "a little slow"),

    @SerialName("cut_short")
    CUT_SHORT("Cut short", "cut short"),

    @SerialName("not_found")
    NOT_FOUND("Not found", "not found in the data"),

    /** The data does not show it. It says nothing about how it was run. */
    @SerialName("could_not_compare")
    COULD_NOT_COMPARE("Could not compare", "could not be compared")
}

/** What the plan fixed about a step: the other length is only an estimate. */
@Serializable
enum class LengthBy {
    @SerialName("distance")
    DISTANCE,

    @SerialName("duration")
    DURATION
}

/** Whether a status comes from the pace or only from the length. */
@Serializable
enum class JudgedBy {
    @SerialName("pace")
    PACE,

    @SerialName("length")
    LENGTH
}

/** One leaf step: what it asked for and what was run. Mirrors execution.ts#StepResult. */
@Serializable
data class StepResult(
    /** Position in the flattened steps, from 0. */
    val index: Int,
    val kind: StepKind,
    val intensity: StepIntensity,
    /** Which repeat this is, 1-based, and of how many; null outside a repeat block. */
    val rep: Int? = null,
    val reps: Int? = null,
    /** A faster part (M, T, I or R pace) long enough to judge: what the summary counts. */
    val key: Boolean,
    val lengthBy: LengthBy,
    val plannedDistanceM: Double,
    val plannedDurationSec: Double,
    /** The range the pace is judged against, after any heat allowance; null when the step has none. */
    val targetFastSecPerKm: Double? = null,
    val targetSlowSecPerKm: Double? = null,
    val actualDistanceM: Double? = null,
    val actualDurationSec: Double? = null,
    val actualPaceSecPerKm: Double? = null,
    /** Only when hills changed the step enough to matter: then this is the pace that is judged. */
    val gradeAdjustedPaceSecPerKm: Double? = null,
    val averageHr: Double? = null,
    /** Metres into the run where the step starts. */
    val startDistanceM: Double? = null,
    val judgedBy: JudgedBy = JudgedBy.LENGTH,
    val status: StepStatus = StepStatus.NOT_FOUND
)

/** Mirrors execution.ts#ExecutionNoteCode and #EXECUTION_NOTE_TEXT. */
@Serializable
enum class ExecutionNoteCode(val text: String) {
    @SerialName("summary_only")
    SUMMARY_ONLY("This run has no data that shows the single steps, so only the totals are compared."),

    @SerialName("recording_gap")
    RECORDING_GAP(
        "Part of this run was not recorded, for example because GPS was lost. The steps run then cannot be compared."
    ),

    @SerialName("treadmill")
    TREADMILL("Treadmill and manual distances are estimates, so only the time is compared."),

    @SerialName("grade_adjusted")
    GRADE_ADJUSTED("Some of this was on hills, so paces there are adjusted for them."),

    @SerialName("heat")
    HEAT("It was warm, so slower paces count as on target too."),

    @SerialName("too_hot")
    TOO_HOT("It was too hot to judge pace fairly, so only the length is compared."),

    @SerialName("paused")
    PAUSED("Stops are left out."),

    @SerialName("extra")
    EXTRA("Extra running before or after the session is left out.")
}

@Serializable
data class ExecutionNote(val code: ExecutionNoteCode, val text: String = code.text)

/** Where the steps were read from: one lap per step, the data stream, or totals only. */
@Serializable
enum class ExecutionBasis {
    @SerialName("laps")
    LAPS,

    @SerialName("streams")
    STREAMS,

    @SerialName("summary")
    SUMMARY
}

@Serializable
enum class ExecutionPaceBasis {
    @SerialName("pace")
    PACE,

    @SerialName("grade_adjusted")
    GRADE_ADJUSTED,

    @SerialName("none")
    NONE
}

/** The faster parts, counted by status. */
@Serializable
data class KeyStepCounts(
    val total: Int = 0,
    @SerialName("on_target") val onTarget: Int = 0,
    @SerialName("a_little_fast") val aLittleFast: Int = 0,
    @SerialName("a_little_slow") val aLittleSlow: Int = 0,
    @SerialName("cut_short") val cutShort: Int = 0,
    @SerialName("not_found") val notFound: Int = 0,
    /** Null when there are none. */
    @SerialName("could_not_compare") val couldNotCompare: Int? = null
) {
    fun of(status: StepStatus): Int = when (status) {
        StepStatus.ON_TARGET -> onTarget
        StepStatus.A_LITTLE_FAST -> aLittleFast
        StepStatus.A_LITTLE_SLOW -> aLittleSlow
        StepStatus.CUT_SHORT -> cutShort
        StepStatus.NOT_FOUND -> notFound
        StepStatus.COULD_NOT_COMPARE -> couldNotCompare ?: 0
    }
}

/** Mirrors execution.ts#ExecutionReport. */
@Serializable
data class ExecutionReport(
    val basis: ExecutionBasis,
    val paceBasis: ExecutionPaceBasis,
    /** The heat allowance on the slow side, %; null without weather. */
    val heatPct: Double? = null,
    /** One per leaf step in order; empty for a multi-step session with only totals. */
    val steps: List<StepResult>,
    val keySteps: KeyStepCounts,
    val plannedDistanceM: Double,
    val plannedDurationSec: Double,
    val actualDistanceM: Double,
    val actualDurationSec: Double,
    val pausedSec: Double,
    /** Running before the first and after the last step, s. */
    val extraBeforeSec: Double,
    val extraAfterSec: Double,
    /** The session in one word. */
    val status: StepStatus,
    /** The session in one or two plain sentences. */
    val summary: String,
    val notes: List<ExecutionNote>
)

/** Mirrors execution.ts#ExecutionOptions. */
@Serializable
data class ExecutionOptions(
    val laps: List<RunLap> = emptyList(),
    val conditions: RunConditions? = null,
    /** A check-in rests today or stops training: the summary says what was run, with no advice for the next runs. */
    val resting: Boolean = false
)

/** What was run for one step. */
private class Actual(
    val distanceM: Double,
    val durationSec: Double,
    val paceSecPerKm: Double?,
    val flatPaceSecPerKm: Double?,
    val averageHr: Double?,
    val startDistanceM: Double?
)

private fun rounded(x: Double?): Double? = if (x == null) null else jsRound(x)

private fun paceOf(sec: Double, metres: Double): Double? = if (sec > 0 && metres > 0) (sec * 1000) / metres else null

private fun measure(track: RunTrack, from: Double, to: Double, faster: Boolean): Actual {
    val all = sliceTrack(track, from, to)
    // The pace of a faster step leaves out the first and last piece: speeding up and slowing down is not the rep.
    val core = if (faster && to - from >= 12 * PIECE_SEC) sliceTrack(track, from + PIECE_SEC, to - PIECE_SEC) else all
    return Actual(
        distanceM = all.distanceM,
        durationSec = if (faster) all.movingSec else to - from,
        paceSecPerKm = paceOf(core.movingSec, core.distanceM),
        flatPaceSecPerKm = paceOf(core.movingSec, core.flatDistanceM),
        averageHr = core.averageHr,
        startDistanceM = valueAt(track.clock, track.distanceM, from)
    )
}

/** How the run is judged: whether pace counts at all, and the heat allowance ([heatKnown]: weather was given and runnable). */
private class Rules(val pace: Boolean, val heatPct: Double, val heatKnown: Boolean) {
    fun notes(trusted: Boolean, hilly: Boolean): List<ExecutionNoteCode> = listOfNotNull(
        when {
            !trusted -> ExecutionNoteCode.TREADMILL
            !pace -> ExecutionNoteCode.TOO_HOT
            else -> null
        },
        ExecutionNoteCode.GRADE_ADJUSTED.takeIf { hilly },
        ExecutionNoteCode.HEAT.takeIf { pace && heatPct > 0 }
    )
}

private fun rulesFor(session: WorkoutSuggestion, trusted: Boolean, conditions: RunConditions?): Rules {
    val heat = conditions?.let { heatAdjustmentPct(it.tempC, it.dewPointC) }
    val pct = heat?.pct
    val tooHot = heat != null && pct == null
    // A session already slowed for the heat (RACE-022) is not slowed twice.
    val allowance = if (session.heat == null && pct != null) pct else 0.0
    return Rules(pace = trusted && !tooHot, heatPct = allowance, heatKnown = pct != null)
}

/** The pace range of [leaf] with the heat allowance on its slow side. */
private fun targetOf(leaf: Leaf, rules: Rules): Pair<Double, Double>? = leaf.step.paceRange?.takeIf { rules.pace }?.let {
    it.fastSecPerKm to it.slowSecPerKm * (1 + rules.heatPct / 100)
}

/** Seconds per km outside the range as a share: negative is faster, 0 is inside. */
private fun paceOff(pace: Double, target: Pair<Double, Double>): Double = when {
    pace < target.first -> pace / target.first - 1
    pace > target.second -> pace / target.second - 1
    else -> 0.0
}

private fun statusOf(off: Double?, key: Boolean, share: Double, full: Double): StepStatus = when {
    off != null && key && off > EXECUTION_NOT_FOUND_SLOWER -> StepStatus.NOT_FOUND
    share < full -> StepStatus.CUT_SHORT
    off != null && off < -EXECUTION_PACE_TOLERANCE -> StepStatus.A_LITTLE_FAST
    off != null && key && off > EXECUTION_PACE_TOLERANCE -> StepStatus.A_LITTLE_SLOW
    else -> StepStatus.ON_TARGET
}

/** One step's result. For a one-step session [wholeShare] is how much of the plan the whole run covered. */
private fun judge(leaf: Leaf, index: Int, actual: Actual?, rules: Rules, wholeShare: Double?): StepResult {
    val step = leaf.step
    val target = targetOf(leaf, rules)
    val longEnough = leaf.durationSec >= EXECUTION_MIN_PACE_SEC
    val key = step.intensity in FASTER && longEnough
    val planned = StepResult(
        index = index,
        kind = step.kind,
        intensity = step.intensity,
        rep = leaf.rep,
        reps = leaf.reps,
        key = key,
        lengthBy = if (leaf.byDistance) LengthBy.DISTANCE else LengthBy.DURATION,
        plannedDistanceM = leaf.distanceM,
        plannedDurationSec = leaf.durationSec,
        targetFastSecPerKm = rounded(target?.first),
        targetSlowSecPerKm = rounded(target?.second)
    )
    if (actual == null) return planned
    val raw = actual.paceSecPerKm
    val hillPace = actual.flatPaceSecPerKm?.takeIf { raw != null && abs(raw / it - 1) >= EXECUTION_GRADE_SHARE }
    val pace = hillPace ?: raw
    val paceCounts = step.intensity !in RECOVERIES && longEnough
    val off = if (paceCounts && target != null && pace != null) paceOff(pace, target) else null
    val share = wholeShare ?: ((if (leaf.byDistance) actual.distanceM else actual.durationSec) / leaf.length)
    val full = if (key || step.kind == StepKind.STEADY) EXECUTION_FULL_LENGTH else EXECUTION_FULL_LENGTH_EASY
    return planned.copy(
        actualDistanceM = jsRound(actual.distanceM),
        actualDurationSec = jsRound(actual.durationSec),
        actualPaceSecPerKm = rounded(raw),
        gradeAdjustedPaceSecPerKm = rounded(hillPace.takeIf { rules.pace }),
        averageHr = actual.averageHr?.let { toFixed(it, 1) },
        startDistanceM = rounded(actual.startDistanceM),
        judgedBy = if (off != null) JudgedBy.PACE else JudgedBy.LENGTH,
        status = statusOf(off, key, share, full)
    )
}

private fun countKeySteps(steps: List<StepResult>): KeyStepCounts {
    val key = steps.filter { it.key }
    fun count(status: StepStatus) = key.count { it.status == status }
    return KeyStepCounts(
        total = key.size,
        onTarget = count(StepStatus.ON_TARGET),
        aLittleFast = count(StepStatus.A_LITTLE_FAST),
        aLittleSlow = count(StepStatus.A_LITTLE_SLOW),
        cutShort = count(StepStatus.CUT_SHORT),
        notFound = count(StepStatus.NOT_FOUND),
        couldNotCompare = count(StepStatus.COULD_NOT_COMPARE).takeIf { it > 0 }
    )
}

/** What a step that could be compared is judged as. */
private val JUDGED = StepStatus.entries - StepStatus.COULD_NOT_COMPARE

/** The one word for the session: the most common status of its compared faster parts, ties to the kinder (earlier) one. */
private fun overall(counts: KeyStepCounts): StepStatus = JUDGED.maxBy { counts.of(it) }

private fun keySummary(counts: KeyStepCounts, pace: Boolean): String {
    val total = counts.total
    val main = overall(counts)
    val single = total == 1
    val onTarget = if (pace) "on target" else "as long as planned"
    return when {
        counts.onTarget == total -> if (single) "The faster part was $onTarget." else "All $total faster parts were $onTarget."

        counts.notFound == total ->
            if (single) {
                "The faster part does not show in the data, so this counts as an easier run."
            } else {
                "The faster parts do not show in the data, so this counts as an easier run."
            }

        single -> "The faster part was ${main.counted}."

        counts.of(main) == total -> "All $total faster parts were ${main.counted}."

        else -> {
            val rest = StepStatus.entries.drop(1).filter { counts.of(it) > 0 }.joinToString(", ") { "${counts.of(it)} ${it.counted}" }
            if (counts.onTarget > 0) "${counts.onTarget} of $total faster parts on target; $rest." else "Of $total faster parts: $rest."
        }
    }
}

private fun easySummary(status: StepStatus): String = when (status) {
    StepStatus.ON_TARGET, StepStatus.A_LITTLE_SLOW -> "You ran this as planned, at an easy effort."
    StepStatus.A_LITTLE_FAST -> "A little faster than easy."
    StepStatus.CUT_SHORT -> CUT_SHORT_SUMMARY
    StepStatus.NOT_FOUND -> "This run could not be lined up with the plan."
    StepStatus.COULD_NOT_COMPARE -> GAP_SUMMARY
}

/** A session that is one faster step, such as a race or a steady tempo. */
private fun wholeSummary(status: StepStatus): String = when (status) {
    StepStatus.ON_TARGET -> "You ran this at the planned pace."
    StepStatus.A_LITTLE_FAST -> "A little faster than planned."
    StepStatus.A_LITTLE_SLOW -> "A little slower than planned."
    StepStatus.CUT_SHORT -> CUT_SHORT_SUMMARY
    StepStatus.NOT_FOUND -> "Run at an easier pace than planned, so this counts as an easier run."
    StepStatus.COULD_NOT_COMPARE -> GAP_SUMMARY
}

private const val CUT_SHORT_SUMMARY = "Shorter than planned. What you ran still counts."
private const val LENGTH_SUMMARY = "You ran the planned length."
private const val LONGER_SUMMARY = "Longer than planned."

/** Said after the summary, unless the runner is not to run now. */
private const val LONGER_ADVICE = "Keep the next easy day easy."
private const val FAST_EASY_ADVICE = "Slower is fine on easy days."

private const val TOTALS_SUMMARY = "You ran the planned length. The single steps cannot be checked."
private const val TOTALS_SHORT_SUMMARY = "Shorter than planned. What you ran still counts. The single steps cannot be checked."
private const val GAP_SUMMARY =
    "Part of this run was not recorded, so it could not be compared with the plan. What you ran still counts."

private fun keyVerdict(counts: KeyStepCounts, oneStep: Boolean, pace: Boolean): Pair<StepStatus, String> {
    val uncompared = counts.of(StepStatus.COULD_NOT_COMPARE)
    if (uncompared > 0 && uncompared >= counts.total * EXECUTION_UNCOMPARED_SHARE) return StepStatus.COULD_NOT_COMPARE to GAP_SUMMARY
    val status = overall(counts)
    return status to when {
        !oneStep -> keySummary(counts, pace)
        status == StepStatus.ON_TARGET && !pace -> LENGTH_SUMMARY
        else -> wholeSummary(status)
    }
}

/**
 * An easy or long run is about its longest step; [share] is how much of the whole plan was run. While [resting] the summary
 * has no advice.
 */
private fun easyVerdict(steps: List<StepResult>, share: Double, resting: Boolean): Pair<StepStatus, String> {
    val main = steps.maxBy { it.plannedDurationSec }
    val status = if (share < EXECUTION_FULL_LENGTH) StepStatus.CUT_SHORT else main.status
    val onTarget = status == StepStatus.ON_TARGET
    val longer = onTarget && share > EXECUTION_LONGER
    val summary = when {
        longer -> LONGER_SUMMARY
        onTarget && main.judgedBy == JudgedBy.LENGTH -> LENGTH_SUMMARY
        else -> easySummary(status)
    }
    val advice = when {
        resting -> null
        longer -> LONGER_ADVICE
        status == StepStatus.A_LITTLE_FAST -> FAST_EASY_ADVICE
        else -> null
    }
    return status to listOfNotNull(summary, advice).joinToString(" ")
}

/** What was run for each step, and the running around them. */
private class Found(
    val basis: ExecutionBasis,
    val actuals: List<Actual?>,
    val before: Double = 0.0,
    val after: Double = 0.0,
    /** Per step: whether a hole in the recording hides it. */
    val hidden: List<Boolean> = emptyList(),
    /** Unrecorded running that the track took for a stop, s. */
    val gapPausedSec: Double = 0.0
)

/** Seconds of [gap] that fall between two points of the track's clock. */
private fun hiddenSec(gap: RecordingGap, from: Double, to: Double): Double {
    // A pause can be cut to nothing on the clock: the hole is then a point inside the step.
    if (gap.to <= gap.from) return if (gap.from > from && gap.from < to) gap.sec else 0.0
    val shared = min(to, gap.to) - max(from, gap.from)
    return if (shared > 0) (gap.sec * shared) / (gap.to - gap.from) else 0.0
}

/**
 * Which steps a hole in the recording hides: a step that was found but partly falls in one, and the steps that were not found
 * when the holes are long enough to hold them.
 */
private fun hiddenSteps(gaps: List<RecordingGap>, bounds: List<StepBounds?>, leaves: List<Leaf>): List<Boolean> {
    val lost = gaps.sumOf { it.sec }
    val missing = leaves.filterIndexed { i, _ -> bounds[i] == null }.sumOf { it.durationSec }
    val holdsMissing = lost > 0 && lost >= missing * EXECUTION_GAP_SHARE
    return leaves.mapIndexed { i, leaf ->
        val b = bounds[i] ?: return@mapIndexed holdsMissing
        val hidden = gaps.sumOf { hiddenSec(it, b.from, b.to) }
        hidden > 0 && hidden >= leaf.durationSec * EXECUTION_GAP_SHARE
    }
}

private fun fromLaps(activity: Activity, track: RunTrack?, laps: List<RunLap>, leaves: List<Leaf>): Found {
    val elapsed = activity.streams?.time?.toDoubleArray()
    var metres = 0.0
    val actuals = laps.mapIndexed { i, lap ->
        val slice = if (track != null && elapsed != null) {
            fun at(sec: Double) = valueAt(elapsed, track.clock, elapsed[0] + sec)
            measure(track, at(lap.startOffsetSec), at(lap.startOffsetSec + lap.durationSec), !leaves[i].loose)
        } else {
            null
        }
        val start = metres
        metres += lap.distanceM
        val pace = paceOf(lap.durationSec, lap.distanceM)
        // The lap's own pace, with the share the hills made of it.
        val raw = slice?.paceSecPerKm
        val flat = slice?.flatPaceSecPerKm
        val hills = if (raw != null && flat != null) flat / raw else null
        Actual(lap.distanceM, lap.durationSec, pace, if (pace != null && hills != null) pace * hills else null, lap.averageHr, start)
    }
    return Found(ExecutionBasis.LAPS, actuals)
}

/** One step: the whole run is the step, wherever the pace changed. */
private fun wholeRun(activity: Activity, track: RunTrack?): Found {
    val seen = track?.let { measure(it, 0.0, it.clock.last(), faster = false) }
    val actual = Actual(
        distanceM = activity.distance,
        durationSec = activity.movingTime,
        paceSecPerKm = if (seen != null) seen.paceSecPerKm else paceOf(activity.movingTime, activity.distance),
        flatPaceSecPerKm = seen?.flatPaceSecPerKm,
        averageHr = if (seen != null) seen.averageHr else activity.averageHeartrate,
        startDistanceM = seen?.startDistanceM
    )
    return Found(if (track != null) ExecutionBasis.STREAMS else ExecutionBasis.SUMMARY, listOf(actual))
}

private fun fromTrack(activity: Activity, track: RunTrack, leaves: List<Leaf>, trusted: Boolean): Found {
    val bounds = alignSteps(track, leaves, trusted && isHilly(track, ALIGN_HILLY_M_PER_KM))
    val gaps = recordingGaps(activity, track)
    val hidden = hiddenSteps(gaps, bounds, leaves)
    // What was measured across a hole is no pace the runner ran, so a hidden step shows none.
    val actuals = bounds.mapIndexed { i, b -> b?.takeIf { !hidden[i] }?.let { measure(track, it.from, it.to, !leaves[i].loose) } }
    val found = bounds.filterNotNull()
    val before = found.firstOrNull()?.from ?: 0.0
    val after = found.lastOrNull()?.let { track.clock.last() - it.to } ?: 0.0
    return Found(ExecutionBasis.STREAMS, actuals, before, after, hidden, gaps.sumOf { it.pausedSec })
}

private fun findSteps(activity: Activity, track: RunTrack?, leaves: List<Leaf>, laps: List<RunLap>): Found {
    val perStep = lapsPerStep(laps, leaves)
    return when {
        perStep != null -> fromLaps(activity, track, perStep, leaves)
        leaves.size == 1 -> wholeRun(activity, track)
        track != null -> fromTrack(activity, track, leaves, paceTrusted(activity))
        else -> Found(ExecutionBasis.SUMMARY, emptyList())
    }
}

private fun shareOf(actual: Double, planned: Double?): Double = if (planned != null && planned > 0) actual / planned else 0.0

private fun paceBasis(pace: Boolean, hilly: Boolean): ExecutionPaceBasis = when {
    !pace -> ExecutionPaceBasis.NONE
    hilly -> ExecutionPaceBasis.GRADE_ADJUSTED
    else -> ExecutionPaceBasis.PACE
}

private fun dataNotes(found: Found): List<ExecutionNoteCode> = listOfNotNull(
    ExecutionNoteCode.SUMMARY_ONLY.takeIf { found.basis == ExecutionBasis.SUMMARY },
    ExecutionNoteCode.RECORDING_GAP.takeIf { true in found.hidden }
)

/** Stops beyond the planned recoveries, and extra running, which is only worth a word when the faster parts were found. */
private fun aroundNotes(found: Found, counts: KeyStepCounts, pausedSec: Double, standingSec: Double): List<ExecutionNoteCode> {
    val lostKeySteps = counts.total > 0 && counts.notFound + counts.of(StepStatus.COULD_NOT_COMPARE) == counts.total
    val extra = max(found.before, found.after) >= MENTION_EXTRA_SEC && !lostKeySteps
    val paused = pausedSec >= MENTION_PAUSE_SEC && pausedSec > standingSec
    return listOfNotNull(ExecutionNoteCode.PAUSED.takeIf { paused }, ExecutionNoteCode.EXTRA.takeIf { extra })
}

/**
 * What [session] asked for against what was run, step by step; null when there is nothing to compare: not a run, a rest or
 * cross-training day, or a session with no steps and no distance or time. Mirrors execution.ts#executionReport.
 */
fun executionReport(session: WorkoutSuggestion, activity: Activity, options: ExecutionOptions = ExecutionOptions()): ExecutionReport? {
    val nothingAsked = session.type == WorkoutType.REST || session.type == WorkoutType.CROSS_TRAINING
    if (activity.sportType !in RUN_SPORTS || nothingAsked) return null
    val trusted = paceTrusted(activity)
    val leaves = sessionLeaves(session, byTimeOnly = !trusted)
    if (leaves.isEmpty()) return null

    val recoveries = leaves.filter { it.step.intensity in RECOVERIES }.map { it.durationSec }
    val track = buildRunTrack(activity, recoveries.maxOrNull() ?: 0.0)
    val rules = rulesFor(session, trusted, options.conditions)
    val found = findSteps(activity, track, leaves, options.laps)

    val plannedDistanceM = leaves.sumOf { it.distanceM }
    val plannedDurationSec = leaves.sumOf { it.durationSec }
    val share = max(shareOf(activity.distance, plannedDistanceM.takeIf { trusted }), shareOf(activity.movingTime, plannedDurationSec))
    val oneStep = leaves.size == 1
    val steps = found.actuals.mapIndexed { i, a ->
        val step = judge(leaves[i], i, a, rules, share.takeIf { oneStep })
        if (found.hidden.getOrElse(i) { false }) step.copy(status = StepStatus.COULD_NOT_COMPARE) else step
    }
    val counts = countKeySteps(steps)
    val (status, summary) = when {
        counts.total > 0 -> keyVerdict(counts, oneStep, rules.pace)

        steps.isNotEmpty() -> easyVerdict(steps, share, options.resting)

        // Several steps and only totals: the length is known, how the steps went is not.
        else -> StepStatus.COULD_NOT_COMPARE to if (share < EXECUTION_FULL_LENGTH) TOTALS_SHORT_SUMMARY else TOTALS_SUMMARY
    }

    // Running that was not recorded is not a stop.
    val pausedSec = jsRound((track?.pausedSec ?: 0.0) - found.gapPausedSec)
    val hilly = steps.any { it.gradeAdjustedPaceSecPerKm != null }
    val notes = dataNotes(found) + rules.notes(trusted, hilly) + aroundNotes(found, counts, pausedSec, recoveries.sum())
    return ExecutionReport(
        basis = found.basis,
        paceBasis = paceBasis(rules.pace, hilly),
        heatPct = rules.heatPct.takeIf { rules.heatKnown },
        steps = steps,
        keySteps = counts,
        plannedDistanceM = plannedDistanceM,
        plannedDurationSec = plannedDurationSec,
        actualDistanceM = jsRound(activity.distance),
        actualDurationSec = jsRound(activity.movingTime),
        pausedSec = pausedSec,
        extraBeforeSec = jsRound(found.before),
        extraAfterSec = jsRound(found.after),
        status = status,
        summary = summary,
        notes = notes.map { ExecutionNote(it) }
    )
}
