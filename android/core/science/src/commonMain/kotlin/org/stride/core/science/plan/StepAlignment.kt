package org.stride.core.science.plan

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.run.RunLap
import org.stride.core.science.run.RunTrack
import org.stride.core.science.run.valueAt
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.truthy
import org.stride.core.science.vdot.danielsPaces

/*
 * Execution scoring, part 1: the leaf steps of a session, and where in the run each was run. By dynamic programming over
 * 5-second pieces: a step costs more the further its pace and its length are from the plan, a step can be left out at a
 * price, and extra running before the first or after the last step is allowed.
 * Mirrors packages/core/src/coach/execution.ts (sessionLeaves, expectedSpeeds, alignSteps, lapsPerStep). Every constant is
 * an engineering default with no published source.
 */

/** Alignment piece length (s) and the most pieces. */
internal const val PIECE_SEC = 5.0
private const val MAX_PIECES = 1440.0

/** Costs per second. Squared log pace error stops counting beyond the caps (about 50% off). */
private const val COST_PACE_CAP = 0.16
private const val COST_EASY_PACE_CAP = 0.03
private const val COST_RECOVERY_WEIGHT = 0.5
private const val COST_LENGTH = 0.06

/** Higher for repeats, so one rep is never read as two halves. */
private const val COST_REP_LENGTH = 0.15
private const val COST_EASY_LENGTH = 0.02

/** Below [COST_PACE_CAP], so a rep that was not run is left out rather than pinned on easy running. */
private const val COST_SKIP = 0.06
private const val COST_EASY_SKIP = 0.015
private const val COST_EXTRA = 0.02

/** A recorded lap fits its step within these shares of the planned length. */
private val LAP_RANGE_WORK = 0.75..1.3
private val LAP_RANGE_EASY = 0.3..3.0
private const val MIN_LAP_SEC = 5.0

internal val RECOVERIES = setOf(StepIntensity.JOG, StepIntensity.WALK, StepIntensity.REST)
internal val FASTER = setOf(StepIntensity.M, StepIntensity.T, StepIntensity.I, StepIntensity.R)

/** One leaf step of a session, in run order. */
internal class Leaf(
    val step: SimpleStep,
    val rep: Int?,
    val reps: Int?,
    val byDistance: Boolean,
    val distanceM: Double,
    val durationSec: Double
) {
    /** Easy, warm-up, cool-down or recovery: its exact length and pace matter less. */
    val loose: Boolean = step.intensity !in FASTER

    /** The length the alignment uses: metres when [byDistance], else seconds. */
    val length: Double = if (byDistance) distanceM else durationSec
}

private class FlatStep(val step: SimpleStep, val rep: Int? = null, val reps: Int? = null)

private fun IntensityLabel.toStep(): StepIntensity = when (this) {
    IntensityLabel.E -> StepIntensity.E
    IntensityLabel.M -> StepIntensity.M
    IntensityLabel.T -> StepIntensity.T
    IntensityLabel.I -> StepIntensity.I
    IntensityLabel.R -> StepIntensity.R
}

/** The intensity of a session with neither steps nor a label; every other type is easy. */
private fun typeIntensity(type: WorkoutType): StepIntensity = when (type) {
    WorkoutType.RACE -> StepIntensity.M
    WorkoutType.TEMPO, WorkoutType.THRESHOLD -> StepIntensity.T
    WorkoutType.INTERVAL -> StepIntensity.I
    WorkoutType.REPETITION -> StepIntensity.R
    else -> StepIntensity.E
}

private fun flatSteps(session: WorkoutSuggestion): List<FlatStep> = session.steps.orEmpty().flatMap { step ->
    when (step) {
        is SimpleStep -> listOf(FlatStep(step))

        is RepeatStep -> (1..step.repeat).flatMap { r ->
            step.steps.map { if (step.repeat > 1) FlatStep(it, r, step.repeat) else FlatStep(it) }
        }
    }
}

/** An easy session names the slow end of its range; the whole easy range counts as easy. */
private fun wholeRange(session: WorkoutSuggestion, intensity: StepIntensity, pace: Double): StepPaceRange {
    if (intensity != StepIntensity.E) return StepPaceRange(pace, pace)
    val vdot = session.vdot?.takeIf { it.truthy() }
    val fast = if (vdot != null) danielsPaces(vdot).easy.fast.secPerKm else pace * EXECUTION_EASY_BAND
    return StepPaceRange(min(pace, jsRound(fast)), pace)
}

/** The whole easy range of an easy session without steps that names only its slow end; null for any other session. */
fun easyPaceRange(session: WorkoutSuggestion): StepPaceRange? {
    val pace = session.targetPaceSecPerKm?.takeIf { it.truthy() && session.steps.isNullOrEmpty() && session.heat == null } ?: return null
    val intensity = session.label?.toStep() ?: typeIntensity(session.type)
    return if (intensity == StepIntensity.E) wholeRange(session, intensity, pace) else null
}

/** A session without steps as one step from its targets; null when it asks for nothing. */
private fun wholeStep(session: WorkoutSuggestion): FlatStep? {
    val distanceM = session.targetDistanceM?.takeIf { it.truthy() }
    val durationSec = session.targetDurationSec?.takeIf { it.truthy() }
    if (distanceM == null && durationSec == null) return null
    val intensity = session.label?.toStep() ?: typeIntensity(session.type)
    return FlatStep(
        SimpleStep(
            kind = StepKind.STEADY,
            intensity = intensity,
            distanceM = distanceM,
            durationSec = if (distanceM == null) durationSec else null,
            paceRange = session.targetPaceSecPerKm?.takeIf { it.truthy() }?.let { wholeRange(session, intensity, it) }
        )
    )
}

/** The session's leaf steps; empty when it asks for nothing. */
internal fun sessionLeaves(session: WorkoutSuggestion, byTimeOnly: Boolean): List<Leaf> =
    flatSteps(session).ifEmpty { listOfNotNull(wholeStep(session)) }.mapNotNull { flat ->
        val amount = stepAmount(flat.step)
        val byDistance = flat.step.distanceM != null && !(byTimeOnly && amount.durationSec > 0)
        Leaf(flat.step, flat.rep, flat.reps, byDistance, amount.distanceM, amount.durationSec).takeIf { it.length > 0 }
    }

/** The speed (m/s) the alignment looks for in each step; null when the plan gives no idea. */
private fun expectedSpeeds(leaves: List<Leaf>): List<Double?> {
    fun mid(leaf: Leaf): Double? = leaf.step.paceRange?.let { 2000 / (it.fastSecPerKm + it.slowSecPerKm) }
    val known = leaves.mapNotNull(::mid)
    // Without an easy step in the session, easy is taken as at most 0.85 of the fastest speed asked for.
    val easy = if (known.isEmpty()) null else min(known.min(), known.max() * 0.85)
    return leaves.map { leaf ->
        mid(leaf) ?: when (leaf.step.intensity) {
            StepIntensity.REST -> 0.5
            StepIntensity.WALK -> 1.5
            StepIntensity.JOG -> easy?.let { it * 0.85 }
            else -> if (leaf.loose) easy else null
        }
    }
}

/** Where a step was run on the track's clock. */
internal class StepBounds(val from: Double, val to: Double)

/** How a step's length is priced: the cost of the squared share off plan, and the shares it may have. */
private class LengthRule(val rate: Double, val min: Double, val max: Double)

private val WORK_LENGTH = LengthRule(COST_LENGTH, 0.15, 1.5)
private val REP_LENGTH = LengthRule(COST_REP_LENGTH, 0.5, 1.5)
private val EASY_LENGTH = LengthRule(COST_EASY_LENGTH, 0.2, 3.0)

private fun lengthRule(leaf: Leaf): LengthRule = when {
    leaf.loose -> EASY_LENGTH
    leaf.reps != null -> REP_LENGTH
    else -> WORK_LENGTH
}

/**
 * The run in equal pieces and the state of the dynamic programme: `ran[b]` / `left[b]` is the cheapest way to have dealt
 * with the steps so far by piece b, the last one run or left out. A recovery follows the rep it belongs to, so it can only
 * be run when the step before it was.
 */
private class Alignment(track: RunTrack, private val leaves: List<Leaf>, hilly: Boolean) {
    private val total = track.clock.last()
    private val n: Int
    private val width: Double
    private val metres: DoubleArray
    private val logSpeed: DoubleArray
    private var ran: DoubleArray
    private var left: DoubleArray
    private val began = mutableListOf<IntArray>()
    private val cameFromRan = mutableListOf<BooleanArray>()
    private val leftFromRan = mutableListOf<BooleanArray>()

    init {
        val piece = PIECE_SEC * max(1.0, ceil(total / (PIECE_SEC * MAX_PIECES)))
        n = max(1, jsRound(total / piece).toInt())
        width = total / n
        metres = DoubleArray(n + 1) { valueAt(track.clock, track.distanceM, it * width) }
        val source = if (hilly) track.flatDistanceM else track.distanceM
        val at = DoubleArray(n + 1) { valueAt(track.clock, source, it * width) }
        logSpeed = DoubleArray(n) { ln(max(0.5, (at[it + 1] - (if (it == 0) 0.0 else at[it])) / width)) }
        ran = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
        left = DoubleArray(n + 1) { it * width * COST_EXTRA }
    }

    fun solve(): List<StepBounds?> {
        val targets = expectedSpeeds(leaves)
        for ((s, leaf) in leaves.withIndex()) place(leaf, targets[s], first = s == 0)
        return trace()
    }

    /** `misfit[b]` is the pace cost of the pieces before b. */
    private fun misfit(leaf: Leaf, target: Double?): DoubleArray {
        val cap = if (leaf.loose) COST_EASY_PACE_CAP else COST_PACE_CAP
        val weight = (if (leaf.step.intensity in RECOVERIES) COST_RECOVERY_WEIGHT else 1.0) * width
        val sum = DoubleArray(n + 1)
        for (b in 0 until n) {
            val off = if (target == null) 0.0 else logSpeed[b] - ln(target)
            sum[b + 1] = sum[b] + min(cap, off * off) * weight
        }
        return sum
    }

    private fun place(leaf: Leaf, target: Double?, first: Boolean) {
        val afterRep = leaf.step.intensity in RECOVERIES && !first
        // Slightly cheaper for later reps: when some are missing, the last ones are.
        val skip = (if (leaf.loose) COST_EASY_SKIP else COST_SKIP) * leaf.durationSec * (1 - 0.002 * (leaf.rep ?: 0))
        val ranFirst = BooleanArray(n + 1) { ran[it] <= left[it] }
        val best = DoubleArray(n + 1) { min(ran[it], left[it]) }
        val next = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
        began += run(leaf, misfit(leaf, target), if (afterRep) ran else best, next)
        cameFromRan += if (afterRep) BooleanArray(n + 1) { true } else ranFirst
        leftFromRan += ranFirst
        ran = next
        left = DoubleArray(n + 1) { best[it] + skip }
    }

    /** Fills [next] with the cheapest cost of ending this step at each piece, and returns where it then began. */
    private fun run(leaf: Leaf, misfit: DoubleArray, start: DoubleArray, next: DoubleArray): IntArray {
        val rule = lengthRule(leaf)
        val lengthCost = rule.rate * leaf.durationSec
        val from = IntArray(n + 1) { -1 }
        for (a in 0 until n) {
            if (start[a] == Double.POSITIVE_INFINITY) continue
            var b = a + 1
            while (b <= n) {
                val ratio = (if (leaf.byDistance) metres[b] - metres[a] else (b - a) * width) / leaf.length
                if (ratio > rule.max) break
                val cost = start[a] + misfit[b] - misfit[a] + lengthCost * (ratio - 1) * (ratio - 1)
                if (ratio >= rule.min && cost < next[b]) {
                    next[b] = cost
                    from[b] = a
                }
                b++
            }
        }
        return from
    }

    private fun trace(): List<StepBounds?> {
        fun finish(b: Int) = min(ran[b], left[b]) + (n - b) * width * COST_EXTRA
        var end = n
        for (b in 0..n) if (finish(b) < finish(end)) end = b
        var isRan = ran[end] <= left[end]
        val bounds = arrayOfNulls<StepBounds>(leaves.size)
        for (s in leaves.indices.reversed()) {
            if (isRan) {
                val a = began[s][end]
                bounds[s] = StepBounds(a * width, end * width)
                isRan = cameFromRan[s][a]
                end = a
            } else {
                isRan = leftFromRan[s][end]
            }
        }
        return bounds.toList()
    }
}

/** The best-fitting step boundaries, null for a step that was left out. */
internal fun alignSteps(track: RunTrack, leaves: List<Leaf>, hilly: Boolean): List<StepBounds?> = Alignment(track, leaves, hilly).solve()

/** The recorded laps when there is exactly one per step and each fits its step's length; else null. */
internal fun lapsPerStep(laps: List<RunLap>, leaves: List<Leaf>): List<RunLap>? {
    if (leaves.size < 2) return null
    val usable = laps.filter { it.durationSec >= MIN_LAP_SEC }
    if (usable.size != leaves.size) return null
    val fits = leaves.indices.all { i ->
        val leaf = leaves[i]
        val ratio = (if (leaf.byDistance) usable[i].distanceM else usable[i].durationSec) / leaf.length
        ratio in (if (leaf.loose) LAP_RANGE_EASY else LAP_RANGE_WORK)
    }
    return usable.takeIf { fits }
}
