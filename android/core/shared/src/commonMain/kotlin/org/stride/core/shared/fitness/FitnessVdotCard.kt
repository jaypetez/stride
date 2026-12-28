package org.stride.core.shared.fitness

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import org.stride.core.model.UnitSystem
import org.stride.core.science.vdot.VdotEvidence
import org.stride.core.science.vdot.VdotEvidenceKind
import org.stride.core.science.vdot.VdotHistory
import org.stride.core.shared.runs.RunsFormat

/*
 * What the iOS VDOT card draws (IOS-045): Android's VdotCard (feature:fitness, PLAN-065) and its ProgressionChart data
 * (`progressionChartData`), every value, axis tick and number computed here so SwiftUI only lays them out (ADR 0012).
 * Dates travel as ISO keys (the app formats them for the reader's locale) and as epoch days for the chart's x axis.
 */

/** A point of the step line (epoch [day], [vdot]). */
@Serializable
data class VdotChartPoint(val day: Long, val vdot: Double)

/** One evidence point: [mark] is `used` (a filled dot), `unused` (a hollow dot) or `break` (a hollow square). */
@Serializable
data class VdotChartMark(val day: Long, val vdot: Double, val mark: String)

/** One point of the forward estimate band. */
@Serializable
data class VdotChartBandPoint(val day: Long, val low: Double, val median: Double, val high: Double)

/** A lane at [vdot], labelled [label] on the start side and [endLabel] (the goal-race time) on the end side. */
@Serializable
data class VdotChartTick(val vdot: Double, val label: String, val endLabel: String? = null)

/** A split mark on the date axis at epoch [day] ([date] is its ISO key). */
@Serializable
data class VdotChartDateTick(val day: Long, val date: String)

/** The progression chart (Android `ProgressionChartData`). */
@Serializable
data class VdotChartModel(
    val fromDay: Long,
    /** Today: the step line is held to here and a rule marks it. */
    val todayDay: Long,
    /** The last day drawn: race day with a band, else today. */
    val endDay: Long,
    val yMin: Double,
    val yMax: Double,
    /** One point per history step: where each value starts (the audio graph's data). */
    val points: List<VdotChartPoint>,
    /** The step line's corners in drawing order: it moves only on evidence and is held to today. */
    val stepLine: List<VdotChartPoint>,
    val marks: List<VdotChartMark>,
    val band: List<VdotChartBandPoint>,
    /** The dashed goal line; null for none. */
    val goalVdot: Double?,
    val yTicks: List<VdotChartTick>,
    val xTicks: List<VdotChartDateTick>
)

/**
 * One piece of evidence for a step, as numbers for the sentence the app words: [kind] is `start`, `break`,
 * `checkpoint`, `race` or `time_trial`. [distanceText] ("8.6 km", "5.3 mi") and [timeText] are both set or both null.
 */
@Serializable
data class VdotEvidenceRow(
    val kind: String,
    val used: Boolean,
    /** The evidence's VDOT, or "–" when it has none. */
    val vdotText: String,
    val distanceText: String? = null,
    val timeText: String? = null,
    /** A break's length in days (0 when unknown). */
    val gapDays: Int = 0,
    /** A break's factor ("0.970"). */
    val factorText: String = ""
)

/** One step of the history: from [date] (ISO) the VDOT was [vdotText], because of [evidence]. */
@Serializable
data class VdotStepRow(val date: String, val vdotText: String, val evidence: List<VdotEvidenceRow>)

/** One week of the band: the VDOT range and the goal-race time range on [date] (ISO). */
@Serializable
data class VdotBandRow(
    val date: String,
    val lowVdotText: String,
    val highVdotText: String,
    val lowTimeText: String,
    val highTimeText: String
)

/** The goal race: its [name], else its standard [race] key (`5k`, `10k`, `half`, `marathon`), else [distanceText] ("12.0 km", "7.5 mi"). */
@Serializable
data class VdotGoalModel(
    val name: String? = null,
    val race: String? = null,
    val distanceText: String,
    /** "Goal [goalTimeText] needs VDOT [goalVdotText]": both set, or both null. */
    val goalTimeText: String? = null,
    val goalVdotText: String? = null
)

/** The predicted goal-race time with its 80% range. */
@Serializable
data class VdotPredictionModel(val medianText: String, val lowText: String, val highText: String)

/** The VDOT history part of the card. */
@Serializable
data class VdotProgressionModel(
    /** The window, ISO. */
    val from: String,
    val asOf: String,
    val prediction: VdotPredictionModel? = null,
    val goal: VdotGoalModel? = null,
    /** Null when there is nothing to draw: the card shows [reason] instead of the chart and the table. */
    val chart: VdotChartModel? = null,
    val reason: String? = null,
    val bandReason: String? = null,
    val steps: List<VdotStepRow>,
    /** The band's race day (ISO) and its weekly rows; empty without a band. */
    val bandRaceDate: String? = null,
    val band: List<VdotBandRow> = emptyList()
)

/** One fused race estimate: [race] is the standard key (`5k`, `10k`, `half`, `marathon`), else null ([distanceText] names it). */
@Serializable
data class VdotEstimateRow(
    val race: String? = null,
    val distanceText: String,
    val timeText: String,
    /** The 80% range; both set, or both null. */
    val lowText: String? = null,
    val highText: String? = null
)

/** The VDOT progression and race estimates card (Android `VdotCard`). */
@Serializable
data class VdotCardModel(
    /** "Current VDOT [currentVdotText]"; null with nothing to go on. */
    val currentVdotText: String? = null,
    val progression: VdotProgressionModel? = null,
    val predictions: List<VdotEstimateRow> = emptyList()
)

/** Split marks every four weeks from the window start, as on the web chart (PLAN-045). */
private const val SPLIT_DAYS = 28L
private const val VDOT_DECIMALS = 1
private const val FACTOR_DECIMALS = 3
private const val DISTANCE_DECIMALS = 1
private const val MISSING = "–"

/** The standard race keys by distance band (Android `raceLabelRes`). */
private val RACE_BANDS = listOf(
    "5k" to 4_900.0..5_100.0,
    "10k" to 9_900.0..10_100.0,
    "half" to 21_000.0..21_200.0,
    "marathon" to 42_000.0..42_400.0
)

/** The standard race key for [metres] (5k, 10k, half, marathon), else null. */
fun vdotRaceKey(metres: Double): String? = RACE_BANDS.firstOrNull { (_, band) -> metres in band }?.first

/** The card, distances in miles when [imperial], or null when Android shows none (no history step and no estimate). */
fun vdotCard(vdot: FitnessVdot?, imperial: Boolean = false): VdotCardModel? {
    if (vdot == null) return null
    if (vdot.history.steps.isEmpty() && vdot.predictions.isEmpty()) return null
    return VdotCardModel(
        currentVdotText = vdot.currentVdot?.let { FitnessFormat.number(it, VDOT_DECIMALS) },
        progression = progression(vdot.history, imperial),
        predictions = vdot.predictions.map { p ->
            val range = if (p.lowSec != null && p.highSec != null) p.lowSec to p.highSec else null
            VdotEstimateRow(
                race = vdotRaceKey(p.distanceM),
                distanceText = distanceText(p.distanceM, imperial),
                timeText = RunsFormat.duration(p.timeSec),
                lowText = range?.let { RunsFormat.duration(it.first) },
                highText = range?.let { RunsFormat.duration(it.second) }
            )
        }
    )
}

private fun distanceText(metres: Double, imperial: Boolean): String {
    val units = if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
    return "${RunsFormat.distance(metres, units, DISTANCE_DECIMALS)} ${RunsFormat.distanceUnit(units)}"
}

private fun vdotText(vdot: Double): String = FitnessFormat.number(vdot, VDOT_DECIMALS)

private fun progression(history: VdotHistory, imperial: Boolean): VdotProgressionModel {
    val goal = history.goal
    val goalTime = goal?.goalTimeSec
    val goalVdot = goal?.vdot
    // "Goal X needs VDOT Y" only with both.
    val needs = if (goalTime != null && goalVdot != null) RunsFormat.duration(goalTime) to vdotText(goalVdot) else null
    val band = history.band
    return VdotProgressionModel(
        from = history.from,
        asOf = history.asOf,
        prediction = history.prediction?.let {
            VdotPredictionModel(RunsFormat.duration(it.medianSec), RunsFormat.duration(it.lowSec), RunsFormat.duration(it.highSec))
        },
        goal = goal?.let {
            VdotGoalModel(
                name = it.name,
                race = vdotRaceKey(it.distanceM),
                distanceText = distanceText(it.distanceM, imperial),
                goalTimeText = needs?.first,
                goalVdotText = needs?.second
            )
        },
        chart = chart(history),
        reason = history.reason,
        bandReason = history.bandReason,
        steps = history.steps.map { s -> VdotStepRow(s.date, vdotText(s.vdot), s.evidence.map { evidenceRow(it, imperial) }) },
        bandRaceDate = band?.raceDate,
        band = band?.points.orEmpty().map { p ->
            VdotBandRow(
                date = p.date,
                lowVdotText = vdotText(p.lowVdot),
                highVdotText = vdotText(p.highVdot),
                lowTimeText = RunsFormat.duration(p.lowSec),
                highTimeText = RunsFormat.duration(p.highSec)
            )
        }
    )
}

private fun evidenceRow(e: VdotEvidence, imperial: Boolean): VdotEvidenceRow {
    val distance = e.distanceM
    val time = e.timeSec
    val effort = if (distance != null && time != null) distanceText(distance, imperial) to RunsFormat.duration(time) else null
    return VdotEvidenceRow(
        kind = when (e.kind) {
            VdotEvidenceKind.START -> "start"
            VdotEvidenceKind.BREAK -> "break"
            VdotEvidenceKind.CHECKPOINT -> "checkpoint"
            VdotEvidenceKind.RACE -> "race"
            VdotEvidenceKind.TIME_TRIAL -> "time_trial"
        },
        used = e.used,
        vdotText = e.vdot?.let(::vdotText) ?: MISSING,
        distanceText = effort?.first,
        timeText = effort?.second,
        gapDays = e.gapDays ?: 0,
        factorText = FitnessFormat.number(e.factor ?: 1.0, FACTOR_DECIMALS)
    )
}

/** Android `progressionChartData`: null when there is nothing to draw. */
private fun chart(history: VdotHistory): VdotChartModel? {
    val axis = history.axis ?: return null
    val steps = history.steps
    if (steps.isEmpty()) return null
    fun day(iso: String): Long = LocalDate.parse(iso).toEpochDays()
    val fromDay = day(history.from)
    val todayDay = day(history.asOf)
    val band = history.band
    val endDay = band?.let { day(it.raceDate) } ?: todayDay
    val splits = generateSequence(fromDay) { it + SPLIT_DAYS }.takeWhile { it < endDay }.toMutableList()
    if (todayDay !in splits) splits += todayDay
    val points = steps.map { VdotChartPoint(day(it.date), it.vdot) }
    // The step line: hold each value until the next step's day, then move; hold the last one to today.
    val stepLine = buildList {
        add(points.first())
        points.zipWithNext { a, b ->
            add(VdotChartPoint(b.day, a.vdot))
            add(b)
        }
        add(VdotChartPoint(maxOf(todayDay, points.last().day), points.last().vdot))
    }
    return VdotChartModel(
        fromDay = fromDay,
        todayDay = todayDay,
        endDay = endDay,
        yMin = axis.min,
        yMax = axis.max,
        points = points,
        stepLine = stepLine,
        marks = steps.flatMap { s ->
            s.evidence.filter { it.kind != VdotEvidenceKind.START }.map { e ->
                val mark = when {
                    e.kind == VdotEvidenceKind.BREAK -> "break"
                    e.used -> "used"
                    else -> "unused"
                }
                VdotChartMark(day(s.date), e.vdot ?: s.vdot, mark)
            }
        },
        band = band?.points.orEmpty().map { VdotChartBandPoint(day(it.date), it.lowVdot, it.medianVdot, it.highVdot) },
        goalVdot = history.goal?.vdot,
        yTicks = axis.ticks.map { t ->
            VdotChartTick(t.vdot, FitnessFormat.number(t.vdot, 0), t.goalTimeSec?.let(RunsFormat::duration))
        },
        xTicks = splits.sorted().map { d -> VdotChartDateTick(d, LocalDate.fromEpochDays(d).toString()) }
    )
}
