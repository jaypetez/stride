package org.stride.core.science.plan

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.vdot.PaceSet
import org.stride.core.science.vdot.danielsPaces

/*
 * Plan visual data (PLAN-040, ported in PLAN-050): the deterministic view models behind the "Lanes and splits" plan
 * views. Every number a drawing needs is computed here, never in a composable, so Android draws the same shapes as the
 * web. Mirrors packages/core/src/coach/plan-visuals.ts (golden-pinned in contracts/science-golden/plan-visuals.json).
 *
 * Colour is left to the renderers: each zone carries `zoneIndex`, the index into the Night track `chart.zones` tokens
 * (E, M, T, I, R), and always its letter, so colour never carries meaning alone.
 */

private const val METERS_PER_MILE = 1609.344

/** The five Daniels zones, slow to fast (the order of `chart.zones`). Mirrors plan-visuals.ts#VisualZone. */
@Serializable
enum class VisualZone(val zoneIndex: Int) {
    E(0),
    M(1),
    T(2),
    I(3),
    R(4)
}

/** A quality letter: the main work intensity of a quality session. Mirrors plan-visuals.ts#QualityLetter. */
@Serializable
enum class QualityLetter(val zone: VisualZone) {
    M(VisualZone.M),
    T(VisualZone.T),
    I(VisualZone.I),
    R(VisualZone.R);

    val intensity: StepIntensity get() = StepIntensity.valueOf(name)
}

private val WORK_ZONES = QualityLetter.entries

// --- Formatting ---------------------------------------------------------------------------------------------------

/** Seconds as `m:ss` (whole seconds, rounded). Mirrors plan-visuals.ts#formatMinSec. */
fun formatMinSec(sec: Double): String {
    val s = max(0.0, jsRound(sec)).toLong()
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/** A pace range `slow–fast` in `m:ss` with an en dash; one value when they round equal. Mirrors plan-visuals.ts#formatPaceRange. */
fun formatPaceRange(slowSec: Double, fastSec: Double): String {
    val a = formatMinSec(slowSec)
    val b = formatMinSec(fastSec)
    return if (a == b) a else "$a–$b"
}

/** Round to [dp] decimals as JS `Math.round(n * 10^dp) / 10^dp` (no `-0`). */
private fun round(n: Double, dp: Int): Double {
    var f = 1.0
    repeat(dp) { f *= 10 }
    val r = jsRound(n * f) / f
    return if (r == 0.0) 0.0 else r
}

/** A number for an SVG path: at most 2 decimals, no trailing zeros. */
private fun svgNum(n: Double): String = jsString(round(n, 2))

// --- Workout glyph ------------------------------------------------------------------------------------------------

/** A glyph segment's zone: a Daniels pace, `recovery` (jog/walk) or `rest`. Mirrors plan-visuals.ts#GlyphZone. */
@Serializable
enum class GlyphZone(val zoneIndex: Int?) {
    E(0),
    M(1),
    T(2),
    I(3),
    R(4),

    @SerialName("recovery")
    RECOVERY(null),

    @SerialName("rest")
    REST(null)
}

/** The six fixed glyph levels: jog/walk 1, E 2, M 3, T 4, I 5, R 6; standing rest 0. Mirrors plan-visuals.ts#GLYPH_LEVEL. */
val GLYPH_LEVEL: Map<StepIntensity, Int> = mapOf(
    StepIntensity.REST to 0,
    StepIntensity.WALK to 1,
    StepIntensity.JOG to 1,
    StepIntensity.E to 2,
    StepIntensity.M to 3,
    StepIntensity.T to 4,
    StepIntensity.I to 5,
    StepIntensity.R to 6
)
const val GLYPH_LEVELS = 6

/** Default glyph box (design units), per the PLAN-040 spec. */
const val GLYPH_DEFAULT_WIDTH = 64.0
const val GLYPH_DEFAULT_HEIGHT = 20.0

/** Gap between segments, in design units (PLAN-040 spec). */
const val GLYPH_GAP = 1.0

/** Engineering default: the gaps never take more than half the glyph width. Mirrors plan-visuals.ts#GLYPH_MAX_GAP_SHARE. */
const val GLYPH_MAX_GAP_SHARE = 0.5

/** Mirrors plan-visuals.ts#GlyphSegment. */
@Serializable
data class GlyphSegment(
    val zone: GlyphZone,
    /** `chart.zones` index for E..R; null for recovery and rest. */
    val zoneIndex: Int?,
    val level: Int,
    /** Time of the segment (s); merged neighbours at the same level are summed. */
    val durationSec: Double,
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double
)

/** Mirrors plan-visuals.ts#WorkoutGlyph. */
@Serializable
data class WorkoutGlyph(
    val width: Double,
    val height: Double,
    /** SVG path data: one bottom-aligned rectangle per segment with a level above 0. */
    val d: String,
    val segments: List<GlyphSegment>,
    /** Total time drawn (s); 0 when the glyph is weighted by distance instead. */
    val durationSec: Double
)

/** Optional glyph box. Mirrors the `opts` of plan-visuals.ts#workoutGlyph. */
@Serializable
data class GlyphOptions(val width: Double? = null, val height: Double? = null)

private fun glyphZone(i: StepIntensity): GlyphZone = when (i) {
    StepIntensity.JOG, StepIntensity.WALK -> GlyphZone.RECOVERY
    StepIntensity.REST -> GlyphZone.REST
    else -> GlyphZone.valueOf(i.name)
}

private class RawSegment(val zone: GlyphZone, val level: Int, var weight: Double, var sec: Double)

/**
 * A session's shape: width is time, height one of six fixed levels ([GLYPH_LEVEL]), bars bottom-aligned with a
 * [GLYPH_GAP] gap. Repeats are expanded; neighbouring steps at the same level merge. Steps are weighted by time, or by
 * distance when no step has a time. Null without steps. Mirrors plan-visuals.ts#workoutGlyph.
 */
fun workoutGlyph(steps: List<WorkoutStep>?, opts: GlyphOptions = GlyphOptions()): WorkoutGlyph? {
    if (steps.isNullOrEmpty()) return null
    val width = opts.width ?: GLYPH_DEFAULT_WIDTH
    val height = opts.height ?: GLYPH_DEFAULT_HEIGHT
    val leaves = flattenSteps(steps).map { it to stepAmount(it) }
    val totalSec = leaves.sumOf { it.second.durationSec }
    val byTime = totalSec > 0
    val raw = mutableListOf<RawSegment>()
    for ((step, amount) in leaves) {
        val weight = if (byTime) amount.durationSec else amount.distanceM
        if (weight <= 0) continue
        val level = GLYPH_LEVEL.getValue(step.intensity)
        val zone = glyphZone(step.intensity)
        val prev = raw.lastOrNull()
        if (prev != null && prev.level == level && prev.zone == zone) {
            prev.weight += weight
            prev.sec += amount.durationSec
        } else {
            raw += RawSegment(zone, level, weight, amount.durationSec)
        }
    }
    val total = raw.sumOf { it.weight }
    if (raw.isEmpty() || total <= 0) return null
    val n = raw.size
    val gap = if (n > 1) min(GLYPH_GAP, (width * GLYPH_MAX_GAP_SHARE) / (n - 1)) else 0.0
    val avail = width - gap * (n - 1)
    var cursor = 0.0
    val d = StringBuilder()
    val segments = raw.map { r ->
        val x0 = cursor
        val x1 = x0 + (r.weight / total) * avail
        cursor = x1 + gap
        val h = (height * r.level) / GLYPH_LEVELS
        val y = height - h
        if (r.level > 0) d.append("M${svgNum(x0)} ${svgNum(y)}H${svgNum(x1)}V${svgNum(height)}H${svgNum(x0)}Z")
        GlyphSegment(
            zone = r.zone,
            zoneIndex = r.zone.zoneIndex,
            level = r.level,
            durationSec = r.sec,
            x = round(x0, 2),
            y = round(y, 2),
            w = round(x1 - x0, 2),
            h = round(h, 2)
        )
    }
    return WorkoutGlyph(width, height, d.toString(), segments, if (byTime) totalSec else 0.0)
}

// --- Season strip -------------------------------------------------------------------------------------------------

/** Legacy quality types without steps or an M/T/I/R label. */
private val TYPE_LETTER = mapOf(
    WorkoutType.TEMPO to QualityLetter.T,
    WorkoutType.THRESHOLD to QualityLetter.T,
    WorkoutType.INTERVAL to QualityLetter.I,
    WorkoutType.REPETITION to QualityLetter.R
)

/**
 * A session's quality letter, or null when it is not a quality session. Structured sessions: the M/T/I/R intensity with
 * the most work time (a tie goes to the faster one). Unstructured: an M/T/I/R label, else the legacy quality type.
 * Races and rest are never quality sessions. Mirrors plan-visuals.ts#qualityLetter.
 */
fun qualityLetter(session: WorkoutSuggestion): QualityLetter? {
    if (!isRun(session) || session.type == WorkoutType.RACE) return null
    val steps = session.steps
    if (!steps.isNullOrEmpty()) {
        val vol = sessionWorkVolume(steps)
        var best: QualityLetter? = null
        for (z in WORK_ZONES) {
            val v = vol[z.intensity]
            if (v.volumeM <= 0 && v.durationSec <= 0) continue
            if (best == null || v.durationSec >= vol[best.intensity].durationSec) best = z
        }
        return best
    }
    return when (session.label) {
        IntensityLabel.M -> QualityLetter.M
        IntensityLabel.T -> QualityLetter.T
        IntensityLabel.I -> QualityLetter.I
        IntensityLabel.R -> QualityLetter.R
        else -> TYPE_LETTER[session.type]
    }
}

/** The dates a plan week covers. Mirrors plan-visuals.ts#planWeekRange. */
data class WeekRange(val start: String, val end: String)

fun planWeekRange(plan: TrainingPlan, weekNumber: Int): WeekRange {
    val start = DateKeys.addDays(DateKeys.toDateKey(plan.startDate), (weekNumber - 1) * 7)
    return WeekRange(start, DateKeys.addDays(start, 6))
}

private fun weekRunM(week: PlanWeek): Double {
    var m = 0.0
    for (day in week.days) for (s in day.sessions) if (isRun(s)) m += sessionDistanceM(s)
    return m
}

/**
 * The slice of a plan-progress entry the strip reads: its date, status (`completed`, `partial`, `missed`, `skipped`)
 * and the matched activity's distance. Kept narrow so it maps from any progress model (PLAN-030).
 */
data class StripProgressEntry(val date: String, val status: String, val actualDistanceM: Double? = null)

/** Mirrors plan-visuals.ts#SeasonStripWeek. */
@Serializable
data class SeasonStripWeek(
    val weekNumber: Int,
    val danielsPhase: DanielsPhase?,
    val startDate: String,
    val endDate: String,
    val plannedKm: Double,
    /** Completed and partial sessions' actual distance (0 without progress). */
    val completedKm: Double,
    /** One letter per quality session, in day order. */
    val qualityLetters: List<QualityLetter>,
    val isToday: Boolean,
    val isRaceWeek: Boolean
)

/** Mirrors plan-visuals.ts#PhaseBand. */
@Serializable
data class PhaseBand(val phase: DanielsPhase, val fromWeek: Int, val toWeek: Int)

/** Mirrors plan-visuals.ts#SeasonStrip. */
@Serializable
data class SeasonStrip(
    val weeks: List<SeasonStripWeek>,
    /** Runs of consecutive weeks in the same Daniels phase (weeks without one are left out). */
    val bands: List<PhaseBand>,
    /** The largest planned or completed km: the shared y-axis top. */
    val maxKm: Double,
    val todayWeek: Int?,
    val raceWeek: Int?
)

/**
 * The season strip: per week its Daniels phase, planned km, completed km (completed and partial progress entries dated
 * in the week), quality letters, and the today and race-week flags; plus the phase bands. Mirrors
 * plan-visuals.ts#seasonStrip.
 */
@Suppress("CyclomaticComplexMethod") // mirrors the TS function step for step
fun seasonStrip(plan: TrainingPlan, progress: List<StripProgressEntry>?, asOf: String): SeasonStrip {
    val today = DateKeys.toDateKey(asOf)
    val goalDate = plan.goal.date?.let { DateKeys.toDateKey(it) }
    val tuneUps = plan.tuneUps.orEmpty().map { DateKeys.toDateKey(it.date) }.toSet()
    val weeks = plan.weeks.sortedBy { it.weekNumber }
    val out = weeks.map { week ->
        val (start, end) = planWeekRange(plan, week.weekNumber)
        val inWeek = { date: String -> date >= start && date <= end }
        val letters = mutableListOf<QualityLetter>()
        var race = goalDate != null && inWeek(goalDate)
        for (day in week.days.sortedBy { it.day }) {
            for (s in day.sessions) {
                // A tune-up race is not the plan's race week.
                if (s.type == WorkoutType.RACE && planDayDate(plan, week, day) !in tuneUps) race = true
                qualityLetter(s)?.let { letters += it }
            }
        }
        var completedM = 0.0
        for (e in progress.orEmpty()) {
            if ((e.status == "completed" || e.status == "partial") && inWeek(DateKeys.toDateKey(e.date))) {
                completedM += e.actualDistanceM ?: 0.0
            }
        }
        SeasonStripWeek(
            weekNumber = week.weekNumber,
            danielsPhase = week.danielsPhase,
            startDate = start,
            endDate = end,
            plannedKm = round(weekRunM(week) / 1000, 1),
            completedKm = round(completedM / 1000, 1),
            qualityLetters = letters,
            isToday = inWeek(today),
            isRaceWeek = race
        )
    }
    val bands = mutableListOf<PhaseBand>()
    for (w in out) {
        val phase = w.danielsPhase ?: continue
        val last = bands.lastOrNull()
        if (last != null && last.phase == phase && last.toWeek == w.weekNumber - 1) {
            bands[bands.size - 1] = last.copy(toWeek = w.weekNumber)
        } else {
            bands += PhaseBand(phase, w.weekNumber, w.weekNumber)
        }
    }
    return SeasonStrip(
        weeks = out,
        bands = bands,
        maxKm = out.fold(0.0) { a, w -> max(a, max(w.plannedKm, w.completedKm)) },
        todayWeek = out.firstOrNull { it.isToday }?.weekNumber,
        raceWeek = out.firstOrNull { it.isRaceWeek }?.weekNumber
    )
}

// --- Intensity vs caps --------------------------------------------------------------------------------------------

/** Mirrors plan-visuals.ts#CapStatus. */
@Serializable
enum class CapStatus(val rank: Int) {
    @SerialName("under")
    UNDER(0),

    @SerialName("at")
    AT(1),

    @SerialName("over")
    OVER(2)
}

/** Engineering default: a session at 90% or more of a cap (and not over it) is drawn as `at` the cap. */
const val CAP_AT_FRACTION = 0.9

/** Mirrors plan-visuals.ts#ZoneVsCap. */
@Serializable
data class ZoneVsCap(
    val zone: VisualZone,
    val zoneIndex: Int,
    val km: Double,
    val sharePct: Double,
    val sessionKm: Double?,
    val capKm: Double?,
    val status: CapStatus?
)

/** Mirrors plan-visuals.ts#LongVsCap. */
@Serializable
data class LongVsCap(val km: Double, val capKm: Double, val durationSec: Double, val capSec: Double, val status: CapStatus)

/** Mirrors plan-visuals.ts#WeekIntensityVsCaps. */
@Serializable
data class WeekIntensityVsCaps(val weekNumber: Int, val weekKm: Double, val zones: List<ZoneVsCap>, val long: LongVsCap?)

private fun capStatus(value: Double, cap: Double, tolerance: Double): CapStatus = when {
    value > cap + tolerance -> CapStatus.OVER
    value >= cap * CAP_AT_FRACTION && value > 0 -> CapStatus.AT
    else -> CapStatus.UNDER
}

private fun baseCap(caps: DanielsVolumeCaps, z: QualityLetter): Double = when (z) {
    QualityLetter.M -> caps.mM
    QualityLetter.T -> caps.tM
    QualityLetter.I -> caps.iM
    QualityLetter.R -> caps.rM
}

private class Binding(val vol: Double, val cap: Double, val ratio: Double)

/** Running totals of one week's sessions for [weekIntensityVsCaps]. */
private class CapsTally(val weeklyM: Double) {
    val zoneM = VisualZone.entries.associateWith { 0.0 }.toMutableMap()
    val binding = LinkedHashMap<QualityLetter, Binding>()
    var longM: Double? = null
    var longSec = 0.0

    fun addZone(zone: VisualZone, m: Double) {
        zoneM[zone] = zoneM.getValue(zone) + m
    }

    fun add(s: WorkoutSuggestion) {
        val total = sessionDistanceM(s)
        val steps = s.steps
        val long = longM
        if (s.type == WorkoutType.LONG && (long == null || total > long)) {
            longM = total
            longSec = s.targetDurationSec ?: steps?.let { sessionTotals(it).durationSec } ?: 0.0
        }
        if (steps.isNullOrEmpty()) {
            addZone(qualityLetter(s)?.zone ?: VisualZone.E, total)
        } else {
            addStructured(steps, total)
        }
    }

    private fun addStructured(steps: List<WorkoutStep>, total: Double) {
        val byIntensity = sessionTotals(steps).byIntensity
        var work = 0.0
        for (z in WORK_ZONES) {
            val dist = byIntensity.getValue(z.intensity).distanceM
            addZone(z.zone, dist)
            work += dist
        }
        addZone(VisualZone.E, max(0.0, total - work))
        val vol = sessionWorkVolume(steps)
        val caps = sessionEffectiveCaps(steps, weeklyM)
        for (z in WORK_ZONES.filter { vol[it.intensity].volumeM > 0 }) {
            val v = vol[z.intensity].volumeM
            val cap = caps.getValue(z.intensity)
            val ratio = if (cap > 0) v / cap else Double.POSITIVE_INFINITY
            val prev = binding[z]
            if (prev == null || ratio > prev.ratio) binding[z] = Binding(v, cap, ratio)
        }
    }
}

/**
 * A week's intensity against Daniels' per-session caps (the caps bars): per zone the week's km and share; for M/T/I/R
 * the binding session's volume and cap from the guardrail's own [sessionWorkVolume] and [sessionEffectiveCaps]; and the
 * long run against its cap. Mirrors plan-visuals.ts#weekIntensityVsCaps.
 */
fun weekIntensityVsCaps(week: PlanWeek): WeekIntensityVsCaps {
    val weeklyM = weekRunM(week)
    val tally = CapsTally(weeklyM)
    week.days.sortedBy { it.day }.flatMap { it.sessions }.filter(::isRun).forEach(tally::add)
    val zoneM = tally.zoneM
    val binding = tally.binding
    val longM = tally.longM
    val longSec = tally.longSec
    val base = danielsVolumeCaps(weeklyM)
    val zones = VisualZone.entries.map { zone ->
        val km = round(zoneM.getValue(zone) / 1000, 1)
        val sharePct = if (weeklyM > 0) round((zoneM.getValue(zone) / weeklyM) * 100, 1) else 0.0
        val letter = QualityLetter.entries.firstOrNull { it.zone == zone }
        if (letter == null) {
            ZoneVsCap(zone, zone.zoneIndex, km, sharePct, sessionKm = null, capKm = null, status = null)
        } else {
            val b = binding[letter]
            val vol = b?.vol ?: 0.0
            val cap = b?.cap ?: baseCap(base, letter)
            ZoneVsCap(zone, zone.zoneIndex, km, sharePct, round(vol / 1000, 1), round(cap / 1000, 1), capStatus(vol, cap, CAP_TOLERANCE_M))
        }
    }
    val long = longM?.let { m ->
        val limits = longRunLimits(weeklyM, week.extraLongRun == true)
        val distance = capStatus(m, limits.maxM, CAP_TOLERANCE_M)
        val time = capStatus(longSec, limits.maxSec, 0.0)
        LongVsCap(
            km = round(m / 1000, 1),
            capKm = round(limits.maxM / 1000, 1),
            durationSec = jsRound(longSec),
            capSec = limits.maxSec,
            status = if (time.rank > distance.rank) time else distance
        )
    }
    return WeekIntensityVsCaps(week.weekNumber, round(weeklyM / 1000, 1), zones, long)
}

// --- Pace ladder --------------------------------------------------------------------------------------------------

/** Pace-axis tick spacing (s per unit): every 30 s. Mirrors plan-visuals.ts#LADDER_TICK_SEC. */
const val LADDER_TICK_SEC = 30.0

/** Mirrors plan-visuals.ts#PaceLane. */
@Serializable
data class PaceLane(
    val zone: VisualZone,
    val zoneIndex: Int,
    val slowSec: Double,
    val fastSec: Double,
    val label: String,
    val per400SlowSec: Double,
    val per400FastSec: Double,
    val per400Label: String,
    /** Positions on the shared axis, 0 (slow end) to 1 (fast end). */
    val from: Double,
    val to: Double
)

/** Mirrors the `ticks` items of plan-visuals.ts#PaceLadder. */
@Serializable
data class LadderTick(val sec: Double, val label: String, val pos: Double)

/** Mirrors the `axis` of plan-visuals.ts#PaceLadder. */
@Serializable
data class LadderAxis(val slowSec: Double, val fastSec: Double, val ticks: List<LadderTick>)

/** Mirrors plan-visuals.ts#PaceLadder. */
@Serializable
data class PaceLadder(
    val vdot: Double,
    val units: Units,
    /** `/km` or `/mi`. */
    val unit: String,
    val per400Unit: String,
    val axis: LadderAxis,
    val lanes: List<PaceLane>
)

/**
 * The pace ladder: five lanes E/M/T/I/R from [danielsPaces], per km (or mile) and per 400 m in whole seconds, on one
 * shared axis rounded out to [LADDER_TICK_SEC] ticks. Mirrors plan-visuals.ts#paceLadder.
 */
fun paceLadder(vdot: Double, units: Units = Units.METRIC): PaceLadder {
    val p = danielsPaces(vdot)
    val perUnit = { s: PaceSet -> jsRound(if (units == Units.IMPERIAL) s.secPerMile else s.secPerKm) }
    val sets = mapOf(
        VisualZone.E to (p.easy.slow to p.easy.fast),
        VisualZone.M to (p.marathon to p.marathon),
        VisualZone.T to (p.threshold to p.threshold),
        VisualZone.I to (p.interval to p.interval),
        VisualZone.R to (p.repetition to p.repetition)
    )
    class Raw(val zone: VisualZone, val slow: Double, val fast: Double, val slow400: Double, val fast400: Double)
    val raw = VisualZone.entries.map { zone ->
        val (slow, fast) = sets.getValue(zone)
        Raw(zone, perUnit(slow), perUnit(fast), jsRound(slow.secPer400), jsRound(fast.secPer400))
    }
    val axisSlow = ceil(raw.maxOf { it.slow } / LADDER_TICK_SEC) * LADDER_TICK_SEC
    val axisFast = floor(raw.minOf { it.fast } / LADDER_TICK_SEC) * LADDER_TICK_SEC
    val span = axisSlow - axisFast
    val pos = { sec: Double -> round((axisSlow - sec) / span, 4) }
    val ticks = mutableListOf<LadderTick>()
    var sec = axisSlow
    while (sec >= axisFast) {
        ticks += LadderTick(sec, formatMinSec(sec), pos(sec))
        sec -= LADDER_TICK_SEC
    }
    return PaceLadder(
        vdot = p.vdot,
        units = units,
        unit = if (units == Units.IMPERIAL) "/mi" else "/km",
        per400Unit = "/400 m",
        axis = LadderAxis(axisSlow, axisFast, ticks),
        lanes = raw.map { l ->
            PaceLane(
                zone = l.zone,
                zoneIndex = l.zone.zoneIndex,
                slowSec = l.slow,
                fastSec = l.fast,
                label = formatPaceRange(l.slow, l.fast),
                per400SlowSec = l.slow400,
                per400FastSec = l.fast400,
                per400Label = formatPaceRange(l.slow400, l.fast400),
                from = pos(l.slow),
                to = pos(l.fast)
            )
        }
    )
}

// --- Accessible summary -------------------------------------------------------------------------------------------

private val NUMBER_WORDS = listOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

private fun countPhrase(n: Int, noun: String): String = "${NUMBER_WORDS.getOrNull(n) ?: n.toString()} $noun${if (n == 1) "" else "s"}"

/**
 * The computed sentence that names the plan view, e.g. "Week 9 of 17, phase III, 58 of 62 km done, two quality
 * sessions." "done" appears only with [progress]. Mirrors plan-visuals.ts#planA11ySummary.
 */
fun planA11ySummary(plan: TrainingPlan, progress: List<StripProgressEntry>?, asOf: String, units: Units = Units.METRIC): String {
    val strip = seasonStrip(plan, progress, asOf)
    val n = strip.weeks.size
    if (n == 0) return "The plan has no weeks."
    val unit = if (units == Units.IMPERIAL) "mi" else "km"
    val dist = { km: Double -> jsString(jsRound(if (units == Units.IMPERIAL) (km * 1000) / METERS_PER_MILE else km)) }
    val volume = { planned: Double, done: Double ->
        if (progress != null) "${dist(done)} of ${dist(planned)} $unit done" else "${dist(planned)} $unit planned"
    }
    val today = DateKeys.toDateKey(asOf)
    val first = strip.weeks.first()
    val last = strip.weeks.last()
    if (today > last.endDate) {
        val planned = strip.weeks.fold(0.0) { a, w -> a + w.plannedKm }
        val done = strip.weeks.fold(0.0) { a, w -> a + w.completedKm }
        return "Plan complete: $n weeks, ${volume(planned, done)}."
    }
    val before = today < first.startDate
    val w = if (before) first else strip.weeks.firstOrNull { it.isToday } ?: first
    val parts = mutableListOf(if (before) "Week ${w.weekNumber} of $n starts ${w.startDate}" else "Week ${w.weekNumber} of $n")
    w.danielsPhase?.let { parts += "phase ${it.name}" }
    parts += volume(w.plannedKm, w.completedKm)
    parts += countPhrase(w.qualityLetters.size, "quality session")
    if (w.isRaceWeek) parts += "race week"
    return "${parts.joinToString(", ")}."
}

// --- Plan view helpers (plan-view.ts, PLAN-043) -------------------------------------------------------------------

/** One pace range of a session. Mirrors plan-view.ts#PlanViewPace. */
data class SessionPace(val zone: VisualZone, val label: String)

/**
 * A session's pace ranges per Daniels zone: from the steps' `paceRange` (widest band per zone), or, without steps, its
 * single `targetPaceSecPerKm` under its quality letter (else E). Per km or per mile, whole seconds. Mirrors
 * plan-view.ts#sessionPaces.
 */
fun sessionPaces(session: WorkoutSuggestion, units: Units): List<SessionPace> {
    if (!isRun(session)) return emptyList()
    val perUnit = { secPerKm: Double -> jsRound(if (units == Units.IMPERIAL) (secPerKm * METERS_PER_MILE) / 1000 else secPerKm) }
    val bands = LinkedHashMap<VisualZone, Pair<Double, Double>>()
    val steps = session.steps
    val target = session.targetPaceSecPerKm
    if (!steps.isNullOrEmpty()) {
        for (step in flattenSteps(steps)) {
            val range = step.paceRange
            val zone = VisualZone.entries.firstOrNull { it.name == step.intensity.name }
            if (range == null || zone == null) continue
            val prev = bands[zone]
            val slow = range.slowSecPerKm
            val fast = range.fastSecPerKm
            bands[zone] = if (prev != null) max(prev.first, slow) to min(prev.second, fast) else slow to fast
        }
    } else if (target != null && session.type != WorkoutType.RACE) {
        bands[qualityLetter(session)?.zone ?: VisualZone.E] = target to target
    }
    return VisualZone.entries.filter { it in bands }.map { zone ->
        val (slow, fast) = bands.getValue(zone)
        SessionPace(zone, formatPaceRange(perUnit(slow), perUnit(fast)))
    }
}

/**
 * Bullet-row positions (0..1) on a week's shared caps scale: the binding session and its cap per M/T/I/R zone (null
 * for E or an empty scale). Mirrors the `caps.zones` positions of plan-view.ts#planView.
 */
data class CapPositions(val sessionPos: Double?, val capPos: Double?)

fun capPositions(caps: WeekIntensityVsCaps): Map<VisualZone, CapPositions> {
    val scale = caps.zones.flatMap { listOf(it.sessionKm ?: 0.0, it.capKm ?: 0.0) }.fold(0.0, ::max)
    val pos = { km: Double? -> if (km == null || scale <= 0) null else round(km / scale, 4) }
    return caps.zones.associate { z ->
        z.zone to if (z.zone == VisualZone.E) CapPositions(null, null) else CapPositions(pos(z.sessionKm), pos(z.capKm))
    }
}

/** The long run's bullet positions on its own scale (max of the run and its cap). Mirrors plan-view.ts#planView. */
fun longCapPositions(long: LongVsCap): CapPositions? {
    val scale = max(long.km, long.capKm)
    if (scale <= 0) return null
    return CapPositions(round(long.km / scale, 4), round(long.capKm / scale, 4))
}
