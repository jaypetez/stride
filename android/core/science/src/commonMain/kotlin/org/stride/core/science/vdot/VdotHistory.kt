package org.stride.core.science.vdot

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed

/*
 * PLAN-045 (ported in PLAN-065): the VDOT progression series and a prediction band to race day. Mirrors
 * packages/core/src/science/vdot-history.ts; every note and reason string is part of the contract
 * (contracts/science-golden/vdot-history.json).
 *
 * History is a step series that changes only on evidence (race, time trial, checkpoint, training break); each step is
 * resolveCurrentVdot as of its day. The band holds the fused goal-distance median (PLAN-005) and widens the log-time SD
 * by ageSd per day ahead, so it widens monotonically to race day. Times map to VDOT with vdotFromEffort, so one y-scale
 * serves both and the right axis only relabels the VDOT ticks as goal-distance times.
 */

/** Default history window, weeks. */
const val VDOT_HISTORY_DEFAULT_WEEKS = 12

/** Longest history window, weeks. Engineering default (two years). */
const val VDOT_HISTORY_MAX_WEEKS = 104

/** Days between band points (plus race day itself). */
const val VDOT_BAND_STEP_DAYS = 7

private val TICK_STEPS = listOf(1.0, 2.0, 5.0, 10.0)
private const val TICK_STEP_FALLBACK = 20.0
private const val MAX_TICK_INTERVALS = 6

/** A recorded VDOT change on the plan (PLAN-032); only [date] and [to] are read. Mirrors vdot-history.ts#VdotCheckpoint. */
@Serializable
data class VdotCheckpoint(val date: String, val from: Double? = null, val to: Double, val reason: String? = null)

/** Mirrors vdot-history.ts#VdotHistoryGoalInput. */
@Serializable
data class VdotHistoryGoalInput(
    val distanceM: Double,
    val date: String? = null,
    val goalTimeSec: Double? = null,
    val name: String? = null
)

/** The resolver input plus the window, checkpoints, goal and fused prediction. Mirrors vdot-history.ts#VdotHistoryInput. */
@Serializable
data class VdotHistoryInput(
    val asOf: String,
    val races: List<VdotRaceInput> = emptyList(),
    val timeTrials: List<VdotTimeTrial> = emptyList(),
    val profile: VdotProfileInput? = null,
    val trainingVdot: Double? = null,
    val goalDistanceM: Double? = null,
    val dailyLoads: List<TrainingDay> = emptyList(),
    val crossTraining: Boolean = false,
    /** History window in weeks before [asOf] (default 12, 1-104). */
    val weeks: Double? = null,
    val checkpoints: List<VdotCheckpoint> = emptyList(),
    val goal: VdotHistoryGoalInput? = null,
    val prediction: PredictionAt? = null
) {
    fun resolver(): ResolveVdotInput = ResolveVdotInput(
        asOf,
        races,
        timeTrials,
        profile,
        trainingVdot,
        goalDistanceM,
        dailyLoads,
        crossTraining
    )
}

/** Mirrors vdot-history.ts#VdotEvidenceKind. */
@Serializable
enum class VdotEvidenceKind {
    @SerialName("start")
    START,

    @SerialName("race")
    RACE,

    @SerialName("time_trial")
    TIME_TRIAL,

    @SerialName("checkpoint")
    CHECKPOINT,

    @SerialName("break")
    BREAK
}

/** Where a step's value came from: a resolver source or a checkpoint. Mirrors `VdotSource | 'checkpoint'`. */
@Serializable
enum class VdotStepSource {
    @SerialName("race")
    RACE,

    @SerialName("time_trial")
    TIME_TRIAL,

    @SerialName("profile")
    PROFILE,

    @SerialName("training")
    TRAINING,

    @SerialName("checkpoint")
    CHECKPOINT;

    companion object {
        fun of(s: VdotSource): VdotStepSource = when (s) {
            VdotSource.RACE -> RACE
            VdotSource.TIME_TRIAL -> TIME_TRIAL
            VdotSource.PROFILE -> PROFILE
            VdotSource.TRAINING -> TRAINING
        }
    }
}

/** One piece of evidence behind a step. Mirrors vdot-history.ts#VdotEvidence. */
@Serializable
data class VdotEvidence(
    val kind: VdotEvidenceKind,
    val ref: String,
    val date: String,
    /** The evidence's own normalised VDOT, 1 dp (null for a break). */
    val vdot: Double?,
    /** True when this evidence set (or adjusted) the step's value. */
    val used: Boolean,
    val distanceM: Double? = null,
    val timeSec: Double? = null,
    val gapDays: Int? = null,
    val factor: Double? = null,
    val note: String
)

/** Mirrors vdot-history.ts#VdotHistoryStep. */
@Serializable
data class VdotHistoryStep(
    val date: String,
    val vdot: Double,
    val source: VdotStepSource,
    val sourceRef: String,
    /** Goal-distance time at this VDOT, whole seconds; null without a goal. */
    val goalTimeSec: Double?,
    val evidence: List<VdotEvidence>
)

/** Mirrors vdot-history.ts#VdotBandPoint. */
@Serializable
data class VdotBandPoint(
    val date: String,
    val daysAhead: Int,
    val lowSec: Double,
    val medianSec: Double,
    val highSec: Double,
    val lowVdot: Double,
    val medianVdot: Double,
    val highVdot: Double
)

/** Mirrors vdot-history.ts#VdotBand. */
@Serializable
data class VdotBand(
    val estimate: Boolean = true,
    val coverage: Double,
    val distanceM: Double,
    val raceDate: String,
    val points: List<VdotBandPoint>
)

/** Mirrors vdot-history.ts#VdotAxisTick. */
@Serializable
data class VdotAxisTick(val vdot: Double, val goalTimeSec: Double?)

/** The shared y-scale: VDOT ticks with their goal-distance times. */
@Serializable
data class VdotAxis(val min: Double, val max: Double, val ticks: List<VdotAxisTick>)

/** The goal as the history reports it. */
@Serializable
data class VdotHistoryGoal(
    val distanceM: Double,
    val date: String?,
    val name: String?,
    val goalTimeSec: Double?,
    /** VDOT the goal time needs, 1 dp. */
    val vdot: Double?
)

/** The fused prediction today (the hero numeral) and its VDOT equivalent. */
@Serializable
data class VdotHistoryPrediction(val medianSec: Double, val lowSec: Double, val highSec: Double, val vdot: Double)

/** Mirrors vdot-history.ts#VdotHistory. */
@Serializable
data class VdotHistory(
    val estimate: Boolean = true,
    val asOf: String,
    val from: String,
    val weeks: Int,
    val current: Double?,
    val steps: List<VdotHistoryStep>,
    val goal: VdotHistoryGoal?,
    val prediction: VdotHistoryPrediction?,
    val band: VdotBand?,
    val bandReason: String? = null,
    val axis: VdotAxis?,
    val reason: String? = null
)

/** A training break: resumed on [date] after [gapDays] days off; [ongoing] when it has not ended yet. */
@Serializable
data class TrainingBreak(val date: String, val gapDays: Int, val ongoing: Boolean)

private fun r1(x: Double): Double = toFixed(x, 1)

/** Clamp a requested window to 1-104 whole weeks (default 12). Mirrors vdot-history.ts#vdotHistoryWeeks. */
fun vdotHistoryWeeks(weeks: Double?): Int {
    if (weeks == null || !weeks.isFinite()) return VDOT_HISTORY_DEFAULT_WEEKS
    return jsRound(weeks).coerceIn(1.0, VDOT_HISTORY_MAX_WEEKS.toDouble()).toInt()
}

/** Breaks of at least [VDOT_BREAK_MIN_DAYS] with no logged training that end in (from, asOf]. Mirrors vdot-history.ts. */
fun trainingBreaks(dailyLoads: List<TrainingDay>, fromKey: String, asOfKey: String): List<TrainingBreak> {
    val active = dailyLoads.filter { it.durationSec > 0 }.map { DateKeys.toDateKey(it.date) }.toSet().filter { it <= asOfKey }.sorted()
    val out = mutableListOf<TrainingBreak>()
    for (i in 1 until active.size) {
        val gapDays = DateKeys.daysBetween(active[i - 1], active[i]) - 1
        if (gapDays >= VDOT_BREAK_MIN_DAYS && active[i] > fromKey) out += TrainingBreak(active[i], gapDays, ongoing = false)
    }
    active.lastOrNull()?.let { last ->
        // Today is not over, so it is not a day off yet (as longestTrainingGapDays).
        val gapDays = DateKeys.daysBetween(last, asOfKey) - 1
        if (gapDays >= VDOT_BREAK_MIN_DAYS) out += TrainingBreak(asOfKey, gapDays, ongoing = true)
    }
    return out
}

private class Event(
    val kind: VdotEvidenceKind,
    val date: String,
    val ref: String,
    val distanceM: Double? = null,
    val timeSec: Double? = null,
    val gapDays: Int? = null,
    val factor: Double? = null,
    val checkpoint: VdotCheckpoint? = null
)

/** The newest checkpoint on or before [dateKey]. */
private fun checkpointAsOf(cps: List<VdotCheckpoint>, dateKey: String): VdotCheckpoint? {
    var best: VdotCheckpoint? = null
    for (cp in cps) {
        val d = DateKeys.toDateKey(cp.date)
        val b = best
        if (d <= dateKey && (b == null || d >= DateKeys.toDateKey(b.date))) best = cp
    }
    return best
}

private fun resolveAt(input: ResolveVdotInput, dateKey: String, cps: List<VdotCheckpoint>): VdotResolution {
    val cp = checkpointAsOf(cps, dateKey)
    val profile = if (cp != null && cp.to > 0) VdotProfileInput(cp.to, DateKeys.toDateKey(cp.date)) else input.profile
    return resolveCurrentVdot(input.copy(asOf = dateKey, profile = profile))
}

private fun evidenceFor(e: Event, res: VdotResolution): VdotEvidence = when (e.kind) {
    VdotEvidenceKind.BREAK -> VdotEvidence(
        kind = e.kind,
        ref = e.ref,
        date = e.date,
        vdot = null,
        used = res.adjustments.any { it.kind == VdotAdjustmentKind.DETRAINING && it.applied },
        gapDays = e.gapDays,
        factor = e.factor,
        note = "${e.gapDays} days without training: Table 9.1 factor ${jsString(e.factor ?: 1.0)} (DRF4 ch. 9)."
    )

    VdotEvidenceKind.CHECKPOINT -> {
        val cp = requireNotNull(e.checkpoint)
        VdotEvidence(
            kind = e.kind,
            ref = e.ref,
            date = e.date,
            vdot = r1(cp.to),
            used = true,
            note = cp.reason ?: "Checkpoint: VDOT set to ${jsString(r1(cp.to))}."
        )
    }

    else -> {
        val source = if (e.kind == VdotEvidenceKind.RACE) VdotSource.RACE else VdotSource.TIME_TRIAL
        val cand = res.candidates.firstOrNull { it.sourceRef == e.ref && it.source == source }
        VdotEvidence(
            kind = e.kind,
            ref = e.ref,
            date = e.date,
            // Untrusted evidence has no VDOT to draw: 0 is not a value (#1156).
            vdot = cand?.normalized?.takeIf { it > 0 },
            used = cand?.used ?: false,
            distanceM = e.distanceM,
            timeSec = e.timeSec,
            note = cand?.reason ?: ""
        )
    }
}

private fun goalTime(vdot: Double, distanceM: Double?): Double? =
    if (distanceM != null && distanceM > 0 && vdot > 0) jsRound(predictRaceTimeSec(vdot, distanceM)) else null

/** Tick step for the shared axis: the smallest of 1, 2, 5, 10 giving at most 6 intervals. */
private fun tickStep(span: Double): Double = TICK_STEPS.firstOrNull { span / it <= MAX_TICK_INTERVALS } ?: TICK_STEP_FALLBACK

/**
 * The forward band: weekly points from [asOfKey] to [raceDate] (and race day); log-time SD σ(d) = σ0 + ageSd(d) with
 * σ0 = ln(high/low) / (2·1.28), or [FUSION_SD_FLOOR] for a degenerate range; median held. Mirrors vdot-history.ts.
 */
fun vdotPredictionBand(prediction: PredictionAt, distanceM: Double, asOfKey: String, raceDate: String): VdotBand {
    val mu = ln(prediction.medianSec)
    val s0 = if (prediction.highSec > prediction.lowSec && prediction.lowSec > 0) {
        ln(prediction.highSec / prediction.lowSec) / (2 * FUSION_Z)
    } else {
        FUSION_SD_FLOOR
    }
    val total = DateKeys.daysBetween(asOfKey, raceDate)
    val days = (0 until total step VDOT_BAND_STEP_DAYS).toList() + total
    val points = days.map { d ->
        val sigma = s0 + ageSd(d)
        val lowSec = jsRound(exp(mu - FUSION_Z * sigma))
        val medianSec = jsRound(exp(mu))
        val highSec = jsRound(exp(mu + FUSION_Z * sigma))
        VdotBandPoint(
            date = DateKeys.addDays(asOfKey, d),
            daysAhead = d,
            lowSec = lowSec,
            medianSec = medianSec,
            highSec = highSec,
            lowVdot = r1(vdotFromEffort(distanceM, highSec)),
            medianVdot = r1(vdotFromEffort(distanceM, medianSec)),
            highVdot = r1(vdotFromEffort(distanceM, lowSec))
        )
    }
    return VdotBand(coverage = FUSION_COVERAGE, distanceM = distanceM, raceDate = raceDate, points = points)
}

private fun events(input: VdotHistoryInput, from: String, asOf: String, cps: List<VdotCheckpoint>): List<Event> {
    fun inWindow(d: String) = d > from && d <= asOf
    val out = mutableListOf<Event>()
    for (r in input.races) {
        val date = DateKeys.toDateKey(r.date)
        if (r.isRace && inWindow(date)) out += Event(VdotEvidenceKind.RACE, date, r.activityId, r.distance, r.movingTime)
    }
    for (t in input.timeTrials) {
        val date = DateKeys.toDateKey(t.date)
        if (inWindow(date)) out += Event(VdotEvidenceKind.TIME_TRIAL, date, t.id, t.distanceM, t.timeSec)
    }
    for (cp in cps) {
        val date = DateKeys.toDateKey(cp.date)
        if (inWindow(date)) out += Event(VdotEvidenceKind.CHECKPOINT, date, "checkpoint", checkpoint = cp)
    }
    for (b in trainingBreaks(input.dailyLoads, from, asOf)) {
        out += Event(
            VdotEvidenceKind.BREAK,
            b.date,
            "break",
            gapDays = b.gapDays,
            factor = detrainingFactor(b.gapDays.toDouble(), input.crossTraining)
        )
    }
    return out.sortedWith(compareBy<Event> { it.date }.thenBy { it.kind.ordinal }.thenBy { it.ref })
}

private fun sourceLabel(s: VdotSource): String = when (s) {
    VdotSource.RACE -> "race"
    VdotSource.TIME_TRIAL -> "time trial"
    VdotSource.PROFILE -> "profile"
    VdotSource.TRAINING -> "training"
}

private fun sourceRef(s: VdotSource): String = when (s) {
    VdotSource.RACE -> "race"
    VdotSource.TIME_TRIAL -> "time_trial"
    VdotSource.PROFILE -> "profile"
    VdotSource.TRAINING -> "training"
}

/** The step on the day the profile VDOT was set; null when something else decides that day. */
private fun profileStep(date: String, res: VdotResolution, goalM: Double?): VdotHistoryStep? {
    val vdot = res.vdot?.takeIf { res.source == VdotSource.PROFILE } ?: return null
    return VdotHistoryStep(
        date = date,
        vdot = vdot,
        source = VdotStepSource.of(VdotSource.PROFILE),
        sourceRef = "profile",
        goalTimeSec = goalTime(vdot, goalM),
        evidence = listOf(VdotEvidence(VdotEvidenceKind.START, "profile", date, vdot, used = true, note = "Set in the profile."))
    )
}

private fun steps(input: VdotHistoryInput, resolver: ResolveVdotInput, from: String, asOf: String, goalM: Double?): List<VdotHistoryStep> {
    val cps = input.checkpoints.filter { it.to > 0 }
    val steps = mutableListOf<VdotHistoryStep>()
    val start = resolveAt(resolver, from, cps)
    val startVdot = start.vdot
    val startSource = start.source
    if (startVdot != null && startSource != null) {
        val ref = start.sourceRef ?: sourceRef(startSource)
        steps += VdotHistoryStep(
            date = from,
            vdot = startVdot,
            source = VdotStepSource.of(startSource),
            sourceRef = ref,
            goalTimeSec = goalTime(startVdot, goalM),
            evidence = listOf(
                VdotEvidence(
                    kind = VdotEvidenceKind.START,
                    ref = ref,
                    date = from,
                    vdot = startVdot,
                    used = true,
                    note = "Carried into the window from the ${sourceLabel(startSource)}."
                )
            )
        )
    }
    val all = events(input, from, asOf, cps)
    // The day the profile VDOT was set (a UTC stamp can be a day ahead of [asOf]) is a step of its own when nothing
    // better decides that day (#1154).
    val setOn = input.profile?.updatedAt?.takeIf { it.isNotEmpty() }?.let(DateKeys::toDateKey)
    val profileDate = if (setOn != null && setOn > asOf && setOn <= DateKeys.addDays(asOf, 1)) asOf else setOn
    val dates = all.map { it.date } + listOfNotNull(profileDate?.takeIf { it > from && it <= asOf })
    for (date in dates.distinct().sorted()) {
        val todays = all.filter { it.date == date }
        val res = resolveAt(resolver, date, cps)
        if (todays.isEmpty()) {
            profileStep(date, res, goalM)?.takeIf { checkpointAsOf(cps, date) == null }?.let { steps += it }
            continue
        }
        val cp = todays.firstOrNull { it.kind == VdotEvidenceKind.CHECKPOINT }?.checkpoint
        val evidence = todays.map { evidenceFor(it, res) }
        val resVdot = res.vdot
        val resSource = res.source
        if (cp != null) {
            steps += VdotHistoryStep(
                date = date,
                vdot = r1(cp.to),
                source = VdotStepSource.CHECKPOINT,
                sourceRef = "checkpoint",
                goalTimeSec = goalTime(r1(cp.to), goalM),
                evidence = evidence.map { if (it.kind != VdotEvidenceKind.CHECKPOINT) it.copy(used = false) else it }
            )
        } else if (resVdot != null && resSource != null) {
            steps += VdotHistoryStep(
                date = date,
                vdot = resVdot,
                source = VdotStepSource.of(resSource),
                sourceRef = res.sourceRef ?: sourceRef(resSource),
                goalTimeSec = goalTime(resVdot, goalM),
                evidence = evidence
            )
        }
    }
    return steps
}

private fun axisOf(steps: List<VdotHistoryStep>, band: VdotBand?, goal: VdotHistoryGoal?): VdotAxis? {
    val values = mutableListOf<Double>()
    for (s in steps) {
        values += s.vdot
        for (e in s.evidence) e.vdot?.takeIf { it > 0 }?.let { values += it }
    }
    band?.points?.forEach {
        values += it.lowVdot
        values += it.highVdot
    }
    goal?.vdot?.takeIf { it != 0.0 }?.let { values += it }
    if (values.isEmpty()) return null
    val lo = values.min()
    val hi = values.max()
    val step = tickStep(ceil(hi) - floor(lo) + 2)
    val min = floor((lo - 1) / step) * step
    val max = ceil((hi + 1) / step) * step
    val ticks = mutableListOf<VdotAxisTick>()
    var v = min
    while (v <= max) {
        ticks += VdotAxisTick(v, goalTime(v, goal?.distanceM))
        v += step
    }
    return VdotAxis(min, max, ticks)
}

private const val NO_HISTORY_REASON =
    "No race, time trial, profile value or training estimate yet: race or run a time trial to start the VDOT history."

/** Build the VDOT step history, the band to race day and the shared axis (PLAN-045). Mirrors vdot-history.ts#vdotHistory. */
fun vdotHistory(input: VdotHistoryInput): VdotHistory {
    val asOf = DateKeys.toDateKey(input.asOf)
    val weeks = vdotHistoryWeeks(input.weeks)
    val from = DateKeys.addDays(asOf, -weeks * 7)
    val goalIn = input.goal?.takeIf { it.distanceM > 0 }
    val resolver = input.resolver().copy(goalDistanceM = input.goalDistanceM ?: goalIn?.distanceM)
    val steps = steps(input, resolver, from, asOf, goalIn?.distanceM)

    val goal = goalIn?.let { g ->
        val goalTimeSec = g.goalTimeSec?.takeIf { it != 0.0 }
        VdotHistoryGoal(
            distanceM = g.distanceM,
            date = g.date?.takeIf { it.isNotEmpty() }?.let(DateKeys::toDateKey),
            name = g.name,
            goalTimeSec = g.goalTimeSec,
            vdot = goalTimeSec?.let { r1(vdotFromEffort(g.distanceM, it)) }
        )
    }
    val p = input.prediction?.takeIf { it.medianSec > 0 && it.lowSec > 0 && it.highSec > 0 }
    val prediction = if (goal != null && p != null) {
        VdotHistoryPrediction(p.medianSec, p.lowSec, p.highSec, r1(vdotFromEffort(goal.distanceM, p.medianSec)))
    } else {
        null
    }
    val goalDate = goal?.date
    var band: VdotBand? = null
    val bandReason = when {
        goal == null -> "No goal race: no band to race day."

        goalDate == null -> "The goal race has no date: no band to race day."

        goalDate <= asOf -> "The goal race is not in the future."

        prediction == null || p == null -> "No race prediction at the goal distance."

        else -> {
            band = vdotPredictionBand(p, goal.distanceM, asOf, goalDate)
            null
        }
    }
    return VdotHistory(
        asOf = asOf,
        from = from,
        weeks = weeks,
        current = steps.lastOrNull()?.vdot,
        steps = steps,
        goal = goal,
        prediction = prediction,
        band = band,
        bandReason = bandReason,
        axis = axisOf(steps, band, goal),
        reason = if (steps.isEmpty()) NO_HISTORY_REASON else null
    )
}
