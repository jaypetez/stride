package org.stride.core.science.plan

import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixedString

/*
 * Plan text (PLAN-046, ported for PLAN-067): the plain-text renderings of a plan that the CLI and the iCalendar export
 * share. Mirrors packages/core/src/coach/plan-text.ts; contracts/science-golden/plan-text.json pins it byte for byte.
 * Helpers that plan-visuals.ts owns in TS (formatPaceRange, the glyph segments, planWeekRange) stay private here.
 */

private const val METERS_PER_MILE = 1609.344

/** The plan's display units: miles when the goal's preferences say so. Mirrors plan-text.ts#planDisplayUnits. */
fun planDisplayUnits(plan: TrainingPlan): Units = if (plan.goal.preferences?.units == "mi") Units.IMPERIAL else Units.METRIC

// --- Dates ------------------------------------------------------------------------------------------------------

/** Monday-first short weekday names (fixed English, as in plan-text.ts). */
private val WEEKDAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** `2026-07-30` → `Thu 07-30` (calendar day). Mirrors plan-text.ts#shortDayLabel. */
fun shortDayLabel(dateKey: String): String {
    val key = DateKeys.toDateKey(dateKey)
    val weekday = WEEKDAY_SHORT[LocalDate.parse(key).dayOfWeek.value - 1]
    return "$weekday ${key.substring(5)}"
}

/** The first day of plan week [weekNumber]: `startDate + 7 × (weekNumber − 1)`. Mirrors plan-visuals.ts#planWeekRange (start). */
private fun planWeekStart(plan: TrainingPlan, weekNumber: Int): String = DateKeys.addDays(
    DateKeys.toDateKey(plan.startDate),
    (weekNumber - 1) * 7
)

/**
 * The calendar date of a session: its own date, else its day's, else the plan start + (week − 1) × 7 + (day − 1).
 * Mirrors plan-text.ts#sessionDateKey.
 */
fun sessionDateKey(plan: TrainingPlan, week: PlanWeek, day: PlanDay, session: WorkoutSuggestion): String {
    val explicit = session.date ?: day.date
    if (explicit != null) return DateKeys.toDateKey(explicit)
    return DateKeys.addDays(planWeekStart(plan, week.weekNumber), day.day - 1)
}

// --- Distances and paces ---------------------------------------------------------------------------------------

/** Metres as `9.8 km` (or `6.1 mi`), one decimal. Mirrors plan-text.ts#formatPlanDistance. */
fun formatPlanDistance(m: Double, units: Units = Units.METRIC): String = if (units == Units.IMPERIAL) {
    "${toFixedString(m / METERS_PER_MILE, 1)} mi"
} else {
    "${toFixedString(m / 1000, 1)} km"
}

/** A stored km figure as `52.5 km` or `32.6 mi`. Mirrors plan-text.ts#formatPlanKm. */
fun formatPlanKm(km: Double, units: Units = Units.METRIC): String = formatPlanDistance(km * 1000, units)

/** Seconds per km in the display unit (per km or per mile), whole seconds. Mirrors plan-text.ts#paceInUnits. */
fun paceInUnits(secPerKm: Double, units: Units = Units.METRIC): Double =
    jsRound(if (units == Units.IMPERIAL) (secPerKm * METERS_PER_MILE) / 1000 else secPerKm)

/** The unit suffix of a pace: `/km` or `/mi`. Mirrors plan-text.ts#paceUnit. */
fun paceUnit(units: Units = Units.METRIC): String = if (units == Units.IMPERIAL) "/mi" else "/km"

/** Seconds as `m:ss` (whole seconds, rounded). Mirrors plan-visuals.ts#formatMinSec. */
private fun formatMinSec(sec: Double): String {
    val s = max(0.0, jsRound(sec)).toLong()
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/** `slow–fast` in `m:ss` with an en dash; one value when they round equal. Mirrors plan-visuals.ts#formatPaceRange. */
private fun formatPaceRange(slowSec: Double, fastSec: Double): String {
    val a = formatMinSec(slowSec)
    val b = formatMinSec(fastSec)
    return if (a == b) a else "$a–$b"
}

/** A step pace range, slow–fast, e.g. `5:43–5:04/km`. Mirrors plan-text.ts#formatStepPace. */
fun formatStepPace(range: StepPaceRange, units: Units = Units.METRIC): String {
    val slow = paceInUnits(range.slowSecPerKm, units)
    val fast = paceInUnits(range.fastSecPerKm, units)
    return "${formatPaceRange(slow, fast)}${paceUnit(units)}"
}

/** A single target pace (s/km) as `5:49/km` (or `/mi`). Mirrors plan-text.ts#formatTargetPace. */
fun formatTargetPace(secPerKm: Double, units: Units = Units.METRIC): String {
    val sec = paceInUnits(secPerKm, units)
    return "${formatPaceRange(sec, sec)}${paceUnit(units)}"
}

/** The pace-bearing intensities, slow to fast. */
private val PACE_ORDER = listOf(StepIntensity.E, StepIntensity.M, StepIntensity.T, StepIntensity.I, StepIntensity.R)

/** Mirrors steps.ts#STEP_LABEL. */
private fun StepIntensity.stepLabel(): String = when (this) {
    StepIntensity.JOG -> "jg"
    StepIntensity.WALK -> "walk"
    StepIntensity.REST -> "rest"
    else -> name
}

/** Each intensity's first pace range in [steps], in first-seen order. */
private fun firstRanges(steps: List<SimpleStep>): LinkedHashMap<StepIntensity, StepPaceRange> {
    val out = LinkedHashMap<StepIntensity, StepPaceRange>()
    for (s in steps) {
        val r = s.paceRange
        if (r != null && s.intensity !in out) out[s.intensity] = r
    }
    return out
}

private fun leaves(steps: List<WorkoutStep>): List<SimpleStep> = steps.flatMap {
    when (it) {
        is RepeatStep -> it.steps
        is SimpleStep -> listOf(it)
    }
}

/**
 * A session's pace ranges, one per Daniels intensity it runs, slow to fast, e.g. `E 5:43–5:04/km · R 3:43/km`; a
 * session without steps shows its single target pace. Null without any pace. Mirrors plan-text.ts#sessionPaceText.
 */
fun sessionPaceText(session: WorkoutSuggestion, units: Units = Units.METRIC): String? {
    val steps = session.steps
    if (!steps.isNullOrEmpty()) {
        val ranges = firstRanges(leaves(steps))
        val parts = PACE_ORDER.mapNotNull { i -> ranges[i]?.let { "${i.name} ${formatStepPace(it, units)}" } }
        if (parts.isNotEmpty()) return parts.joinToString(" · ")
    }
    val target = session.targetPaceSecPerKm
    if (target != null && target > 0) {
        val pace = formatTargetPace(target, units)
        return session.label?.let { "${it.name} $pace" } ?: pace
    }
    return null
}

private fun StepKind.prefix(): String = when (this) {
    StepKind.WARMUP -> "Warm-up: "
    StepKind.COOLDOWN -> "Cool-down: "
    StepKind.RECOVERY -> "Recovery: "
    StepKind.WORK, StepKind.STEADY -> ""
}

/**
 * One line per top-level step with its pace range, e.g. `Warm-up: 10 min E @ 5:43–5:04/km` or
 * `5 × 1 km I w/3 min jg @ I 4:02/km, jg 5:43–5:04/km`. Empty without steps. Mirrors plan-text.ts#sessionStepLines.
 */
fun sessionStepLines(steps: List<WorkoutStep>?, units: Units = Units.METRIC): List<String> {
    if (steps == null) return emptyList()
    return steps.map { step ->
        val text = describeSteps(listOf(step), units)
        when (step) {
            is RepeatStep -> {
                val paces = firstRanges(step.steps).map { (i, r) -> "${i.stepLabel()} ${formatStepPace(r, units)}" }
                if (paces.isNotEmpty()) "$text @ ${paces.joinToString(", ")}" else text
            }

            is SimpleStep -> {
                val pace = step.paceRange?.let { " @ ${formatStepPace(it, units)}" }.orEmpty()
                "${step.kind.prefix()}$text$pace"
            }
        }
    }
}

/** Seconds as `45 min` / `1h05`; an em dash for none. Mirrors science/util.ts#formatDuration. */
internal fun formatPlanDuration(sec: Double?): String {
    if (sec == null || !sec.isFinite() || sec <= 0) return "—"
    val m = jsRound(sec / 60).toLong()
    if (m < 60) return "$m min"
    return "${m / 60}h${(m % 60).toString().padStart(2, '0')}"
}

/** `9.8 km · 48 min`: the session's total distance and time. Mirrors plan-text.ts#sessionTotalsText. */
fun sessionTotalsText(session: WorkoutSuggestion, units: Units = Units.METRIC): String? {
    val parts = buildList {
        session.targetDistanceM?.takeIf { it > 0 }?.let { add(formatPlanDistance(it, units)) }
        session.targetDurationSec?.takeIf { it > 0 }?.let { add(formatPlanDuration(it)) }
    }
    return if (parts.isEmpty()) null else parts.joinToString(" · ")
}

/** An event title: the session title plus its total distance. Mirrors plan-text.ts#sessionSummaryText. */
fun sessionSummaryText(session: WorkoutSuggestion, units: Units = Units.METRIC): String {
    val distance = session.targetDistanceM
    return if (distance != null && distance > 0) "${session.title} · ${formatPlanDistance(distance, units)}" else session.title
}

// --- Glyphs and the season strip ------------------------------------------------------------------------------

/** Block characters for glyph levels 1..6 (jog/walk, E, M, T, I, R). Mirrors plan-text.ts#GLYPH_BLOCKS. */
val GLYPH_BLOCKS: List<String> = listOf("▁", "▂", "▄", "▆", "▇", "█")

/** Default text-glyph width in terminal columns. Mirrors plan-text.ts#GLYPH_TEXT_COLS. */
const val GLYPH_TEXT_COLS: Int = 12

private const val GLYPH_LEVELS = 6
private const val GLYPH_WIDTH = 64.0
private const val GLYPH_GAP = 1.0
private const val GLYPH_MAX_GAP_SHARE = 0.5

/** Mirrors plan-visuals.ts#GLYPH_LEVEL. */
private fun StepIntensity.glyphLevel(): Int = when (this) {
    StepIntensity.REST -> 0
    StepIntensity.WALK, StepIntensity.JOG -> 1
    StepIntensity.E -> 2
    StepIntensity.M -> 3
    StepIntensity.T -> 4
    StepIntensity.I -> 5
    StepIntensity.R -> 6
}

/** JS `Math.round(n * 10^dp) / 10^dp`, without -0. Mirrors plan-visuals.ts#round. */
private fun roundTo(n: Double, dp: Int): Double {
    val f = Math.pow(10.0, dp.toDouble())
    val r = jsRound(n * f) / f
    return if (r == 0.0) 0.0 else r
}

/** One glyph segment's level and its rounded x and width (the fields the text glyph reads). */
private data class GlyphBar(val level: Int, val x: Double, val w: Double)

/**
 * The segments of plan-visuals.ts#workoutGlyph at the default 64-unit width: time-weighted (distance when nothing
 * has a time), neighbouring steps at the same level merged, a 1-unit gap. Null without steps.
 */
private fun glyphBars(steps: List<WorkoutStep>?): List<GlyphBar>? {
    if (steps.isNullOrEmpty()) return null
    val amounts = flattenSteps(steps).map { it to stepAmount(it) }
    val byTime = amounts.sumOf { it.second.durationSec } > 0
    val levels = mutableListOf<Int>()
    val weights = mutableListOf<Double>()
    for ((step, amount) in amounts) {
        val weight = if (byTime) amount.durationSec else amount.distanceM
        if (weight <= 0) continue
        val level = step.intensity.glyphLevel()
        if (levels.isNotEmpty() && levels.last() == level) {
            weights[weights.lastIndex] = weights.last() + weight
        } else {
            levels += level
            weights += weight
        }
    }
    val total = weights.sum()
    if (levels.isEmpty() || total <= 0) return null
    val n = levels.size
    val gap = if (n > 1) min(GLYPH_GAP, (GLYPH_WIDTH * GLYPH_MAX_GAP_SHARE) / (n - 1)) else 0.0
    val avail = GLYPH_WIDTH - gap * (n - 1)
    var cursor = 0.0
    return levels.indices.map { i ->
        val x0 = cursor
        val x1 = x0 + (weights[i] / total) * avail
        cursor = x1 + gap
        GlyphBar(levels[i], roundTo(x0, 2), roundTo(x1 - x0, 2))
    }
}

/**
 * A session's workout glyph as a row of block characters [cols] wide: each column shows the highest level among the
 * segments it overlaps. Null without steps. Mirrors plan-text.ts#glyphText of plan-visuals.ts#workoutGlyph.
 */
fun glyphText(steps: List<WorkoutStep>?, cols: Int = GLYPH_TEXT_COLS): String? {
    val bars = glyphBars(steps) ?: return null
    if (cols <= 0) return null
    val out = StringBuilder()
    for (c in 0 until cols) {
        val from = (c * GLYPH_WIDTH) / cols
        val to = ((c + 1) * GLYPH_WIDTH) / cols
        var level = 0
        for (s in bars) if (s.w > 0 && s.x < to && s.x + s.w > from) level = max(level, s.level)
        out.append(if (level > 0) GLYPH_BLOCKS[min(level, GLYPH_LEVELS) - 1] else " ")
    }
    return out.toString()
}

/** Block characters for season-strip bars, eighths. Mirrors plan-text.ts#STRIP_BLOCKS. */
val STRIP_BLOCKS: List<String> = listOf("▁", "▂", "▃", "▄", "▅", "▆", "▇", "█")

/** A bar for [km] on a 0..[maxKm] axis: eighths, at least ▁ for any volume, a space for none. Mirrors plan-text.ts#stripBar. */
fun stripBar(km: Double, maxKm: Double): String {
    if (km <= 0 || maxKm <= 0) return " "
    val level = min(STRIP_BLOCKS.size, max(1, ceil((km / maxKm) * 8).toInt()))
    return STRIP_BLOCKS[level - 1]
}

// --- Header plate -----------------------------------------------------------------------------------------------

/** Options of [planHeaderPlate]: the PLAN-044 provenance plate, else a bare VDOT. */
@Serializable
data class PlanHeaderOptions(val vdotPlate: List<String>? = null, val vdot: Double? = null)

/** A finish time as `20:30` / `1:36:00`; an em dash for none. Mirrors science/predictions.ts#formatRaceTime. */
private fun formatRaceTime(sec: Double): String {
    if (!sec.isFinite() || sec <= 0) return "—"
    val total = jsRound(sec).toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = (total % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
}

/** The plan's header plate: race, dates, goal time and VDOT. Mirrors plan-text.ts#planHeaderPlate. */
fun planHeaderPlate(plan: TrainingPlan, opts: PlanHeaderOptions = PlanHeaderOptions()): List<String> {
    val n = plan.weeks.size
    val race = if (plan.kind == PlanKind.BUILD) "Fitness build" else plan.goal.name ?: plan.goal.distance.wire
    val start = DateKeys.toDateKey(plan.startDate)
    val end = plan.goal.date ?: plan.endDate
    val dates = if (end != null) "$n weeks · $start → ${DateKeys.toDateKey(end)}" else "$n weeks from $start"
    val parts = mutableListOf(race, dates)
    if (plan.kind != PlanKind.BUILD) {
        parts += plan.goal.goalTimeSec?.let { "Goal ${formatRaceTime(it)}" } ?: "No goal time"
    }
    val plate = opts.vdotPlate
    when {
        !plate.isNullOrEmpty() -> parts += plate.joinToString(" · ")
        opts.vdot != null -> parts += "VDOT ${toFixedString(opts.vdot, 1)}"
    }
    return parts
}
