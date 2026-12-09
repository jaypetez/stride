package org.stride.core.science.plan

import kotlin.math.floor
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.vdot.DanielsPaces
import org.stride.core.science.vdot.DanielsSplitFromVdot
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.vdot.thresholdSpeedFromVdot

/*
 * Deterministic Daniels workout library (PLAN-011), from Daniels' Running Formula 4th ed. ch. 4, Tables 4.1-4.4
 * (M, T, I/H and R sessions per weekly mileage bracket) plus the chapter's combination workouts and strides.
 * Every session is a fixed template; danielsWorkout only fills in paces, resolves rep-count ranges and applies the
 * bout limits. Mirrors packages/core/src/coach/workouts.ts; titles, sources and notes are contract text.
 */

private const val METERS_PER_MILE = 1609.344

/** Longest single I rep (s): longer distance reps switch to the time ("H") version. Mirrors workouts.ts#I_BOUT_LIMIT_SEC. */
const val I_BOUT_LIMIT_SEC = 300.0

/** Longest single R rep (s): longer distance reps are not offered. Mirrors workouts.ts#R_BOUT_LIMIT_SEC. */
const val R_BOUT_LIMIT_SEC = 120.0

/** Library families: the four tables, the combination sessions and strides. Mirrors workouts.ts#DanielsWorkoutFamily. */
@Serializable
enum class DanielsWorkoutFamily {
    M,
    T,
    I,
    R,

    @SerialName("combo")
    COMBO,

    @SerialName("strides")
    STRIDES
}

/** The pace a template leaf runs at; `JOG` recoveries use the E range. */
enum class TemplatePace { E, M, T, I, R, JOG }

/** A count or amount that is fixed ([lo] == [hi]) or a `[lo, hi]` range. Mirrors workouts.ts#RangeValue. */
data class RangeValue(val lo: Double, val hi: Double) {
    constructor(value: Double) : this(value, value)
}

/** One template step: a [TemplateLeaf] or a [TemplateRepeat]. Mirrors workouts.ts#TemplateStep. */
sealed interface TemplateStep

/**
 * One leaf of a template. Exactly one amount: [min]/[sec] (time), [m] (a track distance), [mi] (an exact-mile rep) or
 * [roadMi] (a road distance in miles: exact miles in imperial, rounded to 0.5 km in metric). [hard] marks a time-based
 * I rep from Table 4.3 ("H"). Mirrors workouts.ts#TemplateLeaf.
 */
data class TemplateLeaf(
    val kind: StepKind,
    val pace: TemplatePace,
    val min: RangeValue? = null,
    val sec: RangeValue? = null,
    val m: Double? = null,
    val mi: Double? = null,
    val roadMi: Double? = null,
    val hard: Boolean = false
) : TemplateStep

/** [steps] run [repeat] times. Mirrors workouts.ts#TemplateRepeat. */
data class TemplateRepeat(val repeat: RangeValue, val steps: List<TemplateLeaf>) : TemplateStep

/**
 * Weekly-volume bracket in km: eligible when `minKm <= weeklyKm < maxKm` (or above `maxKm` too when [openEnded]).
 * Ranges resolve on the midpoint. Mirrors workouts.ts#WorkoutBracket.
 */
data class WorkoutBracket(val minKm: Double, val maxKm: Double, val openEnded: Boolean = false)

/** One library entry. Mirrors workouts.ts#DanielsWorkoutDef. */
data class DanielsWorkoutDef(
    val id: String,
    val family: DanielsWorkoutFamily,
    val type: WorkoutType,
    val label: IntensityLabel,
    val title: String,
    /** Citation, e.g. "DRF4 Table 4.2 B3". */
    val source: String,
    val bracket: WorkoutBracket,
    /** Add the default warm-up (10 min E + 4 strides) and 10 min E cool-down. */
    val warmup: Boolean,
    val steps: List<TemplateStep>
)

// --- Template shorthands ---

private fun r(lo: Int, hi: Int) = RangeValue(lo.toDouble(), hi.toDouble())

private fun r(value: Int) = RangeValue(value.toDouble())

private fun e(min: RangeValue, kind: StepKind = StepKind.STEADY) = TemplateLeaf(kind, TemplatePace.E, min = min)

private fun e(min: Int, kind: StepKind = StepKind.STEADY) = e(r(min), kind)

private fun eMi(roadMi: Double, kind: StepKind = StepKind.STEADY) = TemplateLeaf(kind, TemplatePace.E, roadMi = roadMi)

private fun workMin(pace: TemplatePace, min: Int) = TemplateLeaf(StepKind.WORK, pace, min = r(min))

private fun workM(pace: TemplatePace, m: Int) = TemplateLeaf(StepKind.WORK, pace, m = m.toDouble())

private fun workMi(pace: TemplatePace, mi: Double) = TemplateLeaf(StepKind.WORK, pace, mi = mi)

private fun workRoadMi(pace: TemplatePace, roadMi: Double) = TemplateLeaf(StepKind.WORK, pace, roadMi = roadMi)

private fun jogMin(min: Int) = TemplateLeaf(StepKind.RECOVERY, TemplatePace.JOG, min = r(min))

private fun jogSec(sec: RangeValue) = TemplateLeaf(StepKind.RECOVERY, TemplatePace.JOG, sec = sec)

private fun jogM(m: Int) = TemplateLeaf(StepKind.RECOVERY, TemplatePace.JOG, m = m.toDouble())

private fun reps(repeat: RangeValue, vararg steps: TemplateLeaf) = TemplateRepeat(repeat, steps.toList())

private fun reps(repeat: Int, vararg steps: TemplateLeaf) = TemplateRepeat(r(repeat), steps.toList())

/** n x time at a pace with a time jog (an I rep by time is "hard", H). */
private fun timeReps(repeat: RangeValue, pace: TemplatePace, min: Int, jog: TemplateLeaf) =
    reps(repeat, workMin(pace, min).copy(hard = pace == TemplatePace.I), jog)

private fun timeReps(repeat: Int, pace: TemplatePace, min: Int, jog: TemplateLeaf) = timeReps(r(repeat), pace, min, jog)

/** n x distance at a pace with a recovery. */
private fun distReps(repeat: RangeValue, pace: TemplatePace, m: Int, jog: TemplateLeaf) = reps(repeat, workM(pace, m), jog)

private fun distReps(repeat: Int, pace: TemplatePace, m: Int, jog: TemplateLeaf) = distReps(r(repeat), pace, m, jog)

private fun strides(repeat: RangeValue, sec: RangeValue, jog: RangeValue) =
    reps(repeat, TemplateLeaf(StepKind.WORK, TemplatePace.R, sec = sec), jogSec(jog))

private const val MILE = 1.0

private val P_M = TemplatePace.M
private val P_T = TemplatePace.T
private val P_I = TemplatePace.I
private val P_R = TemplatePace.R

// --- Brackets (km/week) ---

private fun b(minKm: Int, maxKm: Int, openEnded: Boolean = false) = WorkoutBracket(minKm.toDouble(), maxKm.toDouble(), openEnded)

private val T_BRACKETS = mapOf("A" to b(0, 66), "B" to b(66, 114), "C" to b(114, 138), "D" to b(138, 161, true))
private val I_BRACKETS = mapOf("A" to b(0, 48), "B" to b(48, 64), "C" to b(64, 74), "D" to b(74, 90), "E" to b(90, 114, true))
private val R_BRACKETS = mapOf("A" to b(0, 50), "B" to b(50, 66), "C" to b(66, 82), "D" to b(82, 97, true))

/** Table 4.1 prints no mileage per column; A-D follow Table 4.2 and E (a long run with an M finish) starts at 114 km. */
private val M_BRACKETS = mapOf(
    "A" to b(0, 66),
    "B" to b(66, 114),
    "C" to b(114, 138),
    "D" to b(138, 161, true),
    "E" to b(114, 161, true)
)

// --- Catalogue ---

private val FAMILY_DEFAULTS: Map<DanielsWorkoutFamily, Pair<WorkoutType, IntensityLabel>> = mapOf(
    DanielsWorkoutFamily.M to (WorkoutType.TEMPO to IntensityLabel.M),
    DanielsWorkoutFamily.T to (WorkoutType.THRESHOLD to IntensityLabel.T),
    DanielsWorkoutFamily.I to (WorkoutType.INTERVAL to IntensityLabel.I),
    DanielsWorkoutFamily.R to (WorkoutType.REPETITION to IntensityLabel.R),
    DanielsWorkoutFamily.COMBO to (WorkoutType.THRESHOLD to IntensityLabel.T),
    DanielsWorkoutFamily.STRIDES to (WorkoutType.EASY to IntensityLabel.E)
)

private class Catalogue {
    val defs = mutableListOf<DanielsWorkoutDef>()

    @Suppress("LongParameterList")
    fun add(
        id: String,
        family: DanielsWorkoutFamily,
        title: String,
        source: String,
        bracket: WorkoutBracket,
        warmup: Boolean,
        steps: List<TemplateStep>,
        type: WorkoutType? = null,
        label: IntensityLabel? = null
    ) {
        val (defType, defLabel) = FAMILY_DEFAULTS.getValue(family)
        defs += DanielsWorkoutDef(id, family, type ?: defType, label ?: defLabel, title, source, bracket, warmup, steps)
    }
}

private fun Catalogue.marathonTable() {
    for ((col, eMins, mMin, coolMin) in listOf(
        Quad("A", listOf(15, 35, 60), 50, 10),
        Quad("B", listOf(15, 35, 55), 60, 15),
        Quad("C", listOf(15, 35, 45), 75, 15)
    )) {
        eMins.forEachIndexed { i, eMin ->
            add(
                id = "M-$col${i + 1}",
                family = DanielsWorkoutFamily.M,
                title = "$eMin min E + $mMin min M + $coolMin min E",
                source = "DRF4 Table 4.1 $col${i + 1}",
                bracket = M_BRACKETS.getValue(col),
                warmup = false,
                steps = listOf(e(eMin, StepKind.WARMUP), workMin(P_M, mMin), e(coolMin, StepKind.COOLDOWN))
            )
        }
    }
    add(
        id = "M-D1",
        family = DanielsWorkoutFamily.M,
        title = "15 E + 30 M + 5 T + 30 M + 5 T + 5 M + 10 E (min)",
        source = "DRF4 Table 4.1 D1",
        bracket = M_BRACKETS.getValue("D"),
        warmup = false,
        steps = listOf(
            e(15, StepKind.WARMUP),
            workMin(P_M, 30),
            workMin(P_T, 5),
            workMin(P_M, 30),
            workMin(P_T, 5),
            workMin(P_M, 5),
            e(10, StepKind.COOLDOWN)
        )
    )
    listOf(30, 40, 50, 60).forEachIndexed { i, mMin ->
        add(
            id = "M-E${i + 1}",
            family = DanielsWorkoutFamily.M,
            title = "60 min E + $mMin min M + 10 min E",
            source = "DRF4 Table 4.1 E${i + 1}",
            bracket = M_BRACKETS.getValue("E"),
            warmup = false,
            steps = listOf(e(60, StepKind.WARMUP), workMin(P_M, mMin), e(10, StepKind.COOLDOWN))
        )
    }
}

private data class Quad(val col: String, val eMins: List<Int>, val mMin: Int, val coolMin: Int)

/** One printed table cell: column, cell id, title and steps. */
private data class Cell(val col: String, val cell: String, val title: String, val steps: List<TemplateStep>)

private fun Catalogue.addTable(
    cells: List<Cell>,
    family: DanielsWorkoutFamily,
    table: String,
    brackets: Map<String, WorkoutBracket>
) {
    for (c in cells) {
        add(
            id = "${family.name}-${c.cell}",
            family = family,
            title = c.title,
            source = "DRF4 Table $table ${c.cell}",
            bracket = brackets.getValue(c.col),
            warmup = true,
            steps = c.steps
        )
    }
}

private fun Catalogue.thresholdTable() {
    addTable(
        listOf(
            Cell("A", "A1", "20 min steady T", listOf(workMin(P_T, 20))),
            Cell("B", "B1", "5-6 × 6 min T w/1 min", listOf(timeReps(r(5, 6), P_T, 6, jogMin(1)))),
            Cell(
                "B",
                "B2",
                "2 × 12 min T w/2 min + 2 × 5 min T w/1 min",
                listOf(timeReps(2, P_T, 12, jogMin(2)), timeReps(2, P_T, 5, jogMin(1)))
            ),
            Cell("B", "B3", "3 × 12 min T w/2 min", listOf(timeReps(3, P_T, 12, jogMin(2)))),
            Cell("B", "B4", "2 × 15 min T w/3 min", listOf(timeReps(2, P_T, 15, jogMin(3)))),
            Cell(
                "B",
                "B5",
                "15 min T + 3 min jg + 10 min T + 2 min jg + 5 min T",
                listOf(workMin(P_T, 15), jogMin(3), workMin(P_T, 10), jogMin(2), workMin(P_T, 5))
            ),
            Cell("B", "B6", "20 min T + 4 min jg + 10 min T", listOf(workMin(P_T, 20), jogMin(4), workMin(P_T, 10))),
            Cell("C", "C1", "8 × 5 min T w/1 min", listOf(timeReps(8, P_T, 5, jogMin(1)))),
            Cell("C", "C2", "5 × 8 min T w/90 s", listOf(timeReps(5, P_T, 8, jogSec(r(90))))),
            Cell("C", "C3", "4 × 10 min T w/2 min", listOf(timeReps(4, P_T, 10, jogMin(2)))),
            Cell(
                "C",
                "C4",
                "20 min T + 3 min jg + 2 × 10 min T w/2 min + 5 min T",
                listOf(workMin(P_T, 20), jogMin(3), timeReps(2, P_T, 10, jogMin(2)), workMin(P_T, 5))
            ),
            Cell("D", "D1", "10 × 5 min T w/1 min", listOf(timeReps(10, P_T, 5, jogMin(1)))),
            Cell("D", "D2", "6 × 8 min T w/90 s", listOf(timeReps(6, P_T, 8, jogSec(r(90))))),
            Cell("D", "D3", "5 × 10 min T w/2 min", listOf(timeReps(5, P_T, 10, jogMin(2)))),
            Cell(
                "D",
                "D4",
                "2 × 15 min T w/3 min + 2 × 10 min T w/2 min",
                listOf(timeReps(2, P_T, 15, jogMin(3)), timeReps(2, P_T, 10, jogMin(2)))
            )
        ),
        DanielsWorkoutFamily.T,
        "4.2",
        T_BRACKETS
    )
    add(
        id = "T-CRUISE-1MI",
        family = DanielsWorkoutFamily.T,
        title = "Cruise intervals: 5 × 1 mile T w/1 min",
        source = "DRF4 ch. 4 (cruise intervals, Table 4.2)",
        bracket = b(80, 138, true),
        warmup = true,
        steps = listOf(reps(5, workMi(P_T, MILE), jogMin(1)))
    )
    add(
        id = "T-CRUISE-2MI",
        family = DanielsWorkoutFamily.T,
        title = "Cruise intervals: 3 × 2 miles T w/2 min",
        source = "DRF4 ch. 4 (cruise intervals, Table 4.2)",
        bracket = b(97, 161, true),
        warmup = true,
        steps = listOf(reps(3, workMi(P_T, 2 * MILE), jogMin(2)))
    )
}

private fun Catalogue.intervalTable() = addTable(
    listOf(
        Cell("A", "A1", "5-6 × 2 min H w/1 min jg", listOf(timeReps(r(5, 6), P_I, 2, jogMin(1)))),
        Cell("A", "A2", "4 × 3 min H w/2 min jg", listOf(timeReps(4, P_I, 3, jogMin(2)))),
        Cell("A", "A3", "3 × 4 min H w/3 min jg", listOf(timeReps(3, P_I, 4, jogMin(3)))),
        Cell("A", "A4", "4-5 × 800 m I w/2 min jg", listOf(distReps(r(4, 5), P_I, 800, jogMin(2)))),
        Cell("B", "B1", "7-8 × 2 min H w/1 min jg", listOf(timeReps(r(7, 8), P_I, 2, jogMin(1)))),
        Cell("B", "B2", "5 × 3 min H w/2 min jg", listOf(timeReps(5, P_I, 3, jogMin(2)))),
        Cell("B", "B3", "4 × 4 min H w/3 min jg", listOf(timeReps(4, P_I, 4, jogMin(3)))),
        Cell("B", "B4", "5-6 × 800 m I w/2 min jg", listOf(distReps(r(5, 6), P_I, 800, jogMin(2)))),
        Cell("B", "B5", "4-5 × 1000 m I w/3 min jg", listOf(distReps(r(4, 5), P_I, 1000, jogMin(3)))),
        Cell("C", "C1", "6 × 800 m I w/2 min jg", listOf(distReps(6, P_I, 800, jogMin(2)))),
        Cell("C", "C2", "6 × 3 min H w/2 min jg", listOf(timeReps(6, P_I, 3, jogMin(2)))),
        Cell("C", "C3", "5 × 1000 m I w/3 min jg", listOf(distReps(5, P_I, 1000, jogMin(3)))),
        Cell("C", "C4", "4-5 × 1200 m I w/3 min jg", listOf(distReps(r(4, 5), P_I, 1200, jogMin(3)))),
        Cell("C", "C5", "3-4 × 5 min H w/4 min jg", listOf(timeReps(r(3, 4), P_I, 5, jogMin(4)))),
        Cell("D", "D1", "5-6 × 1000 m I w/3 min jg", listOf(distReps(r(5, 6), P_I, 1000, jogMin(3)))),
        Cell("D", "D2", "4-5 × 1200 m I w/3 min jg", listOf(distReps(r(4, 5), P_I, 1200, jogMin(3)))),
        Cell("D", "D3", "4 × 1 mile I (or 5 min H) w/4 min jg", listOf(reps(4, workMi(P_I, MILE), jogMin(4)))),
        Cell("D", "D4", "5 × 4 min H w/3 min jg", listOf(timeReps(5, P_I, 4, jogMin(3)))),
        Cell("D", "D5", "7 × 3 min H w/2 min jg", listOf(timeReps(7, P_I, 3, jogMin(2)))),
        Cell("D", "D6", "10 × 2 min H w/1 min jg", listOf(timeReps(10, P_I, 2, jogMin(1)))),
        Cell("E", "E1", "6-8 × 1000 m I w/3 min jg", listOf(distReps(r(6, 8), P_I, 1000, jogMin(3)))),
        Cell("E", "E2", "5-6 × 1200 m I w/3 min jg", listOf(distReps(r(5, 6), P_I, 1200, jogMin(3)))),
        Cell("E", "E3", "5 × 5 min H w/4 min jg", listOf(timeReps(5, P_I, 5, jogMin(4))))
    ),
    DanielsWorkoutFamily.I,
    "4.3",
    I_BRACKETS
)

private fun r200(n: Int) = distReps(n, P_R, 200, jogM(200))

private fun Catalogue.repetitionTable() = addTable(
    listOf(
        Cell("A", "A1", "8 × 200 m R w/200 m jg", listOf(r200(8))),
        Cell(
            "A",
            "A4",
            "4 × 300 m R w/300 m jg + 1 × 400 m R",
            listOf(distReps(4, P_R, 300, jogM(300)), workM(P_R, 400))
        ),
        Cell("A", "A5", "4 × 400 m R w/400 m jg", listOf(distReps(4, P_R, 400, jogM(400)))),
        Cell("B", "B1", "2 × (6 × 200 m R w/200 m jg) w/400 m jg", listOf(r200(6), jogM(400), r200(6))),
        Cell("B", "B4", "6 × 400 m R w/400 m jg", listOf(distReps(6, P_R, 400, jogM(400)))),
        Cell("C", "C1", "2 × (8 × 200 m R w/200 m jg) w/800 m jg", listOf(r200(8), jogM(800), r200(8))),
        Cell(
            "C",
            "C4",
            "4 × 400 m R w/400 m jg + 8 × 200 m R w/200 m jg",
            listOf(distReps(4, P_R, 400, jogM(400)), r200(8))
        ),
        Cell("C", "C5", "8 × 400 m R w/400 m jg", listOf(distReps(8, P_R, 400, jogM(400)))),
        Cell("D", "D1", "2 × (10 × 200 m R w/200 m jg) w/800 m jg", listOf(r200(10), jogM(800), r200(10))),
        Cell("D", "D6", "10 × 400 m R w/400 m jg", listOf(distReps(10, P_R, 400, jogM(400)))),
        Cell("D", "D7", "6 × 600 m R w/600 m jg", listOf(distReps(6, P_R, 600, jogM(600)))),
        Cell("D", "D12", "5 × 800 m R w/800 m jg", listOf(distReps(5, P_R, 800, jogM(800))))
    ),
    DanielsWorkoutFamily.R,
    "4.4",
    R_BRACKETS
)

@Suppress("LongMethod")
private fun Catalogue.combinations() {
    val combo = DanielsWorkoutFamily.COMBO
    add(
        id = "COMBO-ETE",
        family = combo,
        title = "E + T + E: 2 mi E + 3 × 1 mile T w/1 min + 2 mi E",
        source = "DRF4 ch. 4 (combination workouts: E+T+E)",
        bracket = b(48, 114, true),
        warmup = false,
        steps = listOf(eMi(2.0, StepKind.WARMUP), reps(3, workMi(P_T, MILE), jogMin(1)), eMi(2.0, StepKind.COOLDOWN))
    )
    add(
        id = "COMBO-TR",
        family = combo,
        title = "T then R finish: 20 min T + 4 × 200 m R w/200 m jg",
        source = "DRF4 ch. 4 (combination workouts: T then R)",
        bracket = b(48, 114, true),
        warmup = true,
        steps = listOf(workMin(P_T, 20), jogMin(3), r200(4))
    )
    add(
        id = "COMBO-RTR",
        family = combo,
        type = WorkoutType.REPETITION,
        label = IntensityLabel.R,
        title = "R + T + R: 4 × 200 m R + 2 × 1 mile T w/1 min + 4 × 200 m R",
        source = "DRF4 ch. 4 (combination workouts: R+T+R)",
        bracket = b(50, 114, true),
        warmup = true,
        steps = listOf(r200(4), reps(2, workMi(P_T, MILE), jogMin(1)), r200(4))
    )
    add(
        id = "COMBO-TLT",
        family = combo,
        type = WorkoutType.LONG,
        title = "T-L-T: 2 mi E + 2 × 1 mile T + 30-60 min E + 2 × 1 mile T + 2 mi E",
        source = "DRF4 ch. 4 (combination workouts: T-L-T)",
        bracket = b(80, 138, true),
        warmup = false,
        steps = listOf(
            eMi(2.0, StepKind.WARMUP),
            reps(2, workMi(P_T, MILE), jogMin(1)),
            e(r(30, 60)),
            reps(2, workMi(P_T, MILE), jogMin(1)),
            eMi(2.0, StepKind.COOLDOWN)
        )
    )
    add(
        id = "COMBO-MT",
        family = combo,
        type = WorkoutType.TEMPO,
        label = IntensityLabel.M,
        title = "M with T surges: 3 mi E + 4 mi M + 1 mi T + 1 mi M + 2 mi E",
        source = "DRF4 ch. 4 (combination workouts: M with T)",
        bracket = b(48, 114, true),
        warmup = false,
        steps = listOf(
            eMi(3.0, StepKind.WARMUP),
            workRoadMi(P_M, 4.0),
            workRoadMi(P_T, 1.0),
            workRoadMi(P_M, 1.0),
            eMi(2.0, StepKind.COOLDOWN)
        )
    )
    add(
        id = "COMBO-SPLITM",
        family = combo,
        type = WorkoutType.TEMPO,
        label = IntensityLabel.M,
        title = "Split M: 1 mi E + 8 mi M + 1 mi E + 6 mi M + 1 mi E",
        source = "DRF4 ch. 4 (combination workouts: split M)",
        bracket = b(114, 161, true),
        warmup = false,
        steps = listOf(
            eMi(1.0, StepKind.WARMUP),
            workRoadMi(P_M, 8.0),
            eMi(1.0),
            workRoadMi(P_M, 6.0),
            eMi(1.0, StepKind.COOLDOWN)
        )
    )
    add(
        id = "COMBO-IR",
        family = combo,
        type = WorkoutType.INTERVAL,
        label = IntensityLabel.I,
        title = "I + R: 6 mi E + 5 × 3 min H w/2 min jg + 4 × 1 min R w/2 min jg + 2 mi E",
        source = "DRF4 ch. 4 (combination workouts: I+R)",
        bracket = b(64, 114, true),
        warmup = false,
        steps = listOf(
            eMi(6.0, StepKind.WARMUP),
            timeReps(5, P_I, 3, jogMin(2)),
            reps(4, workMin(P_R, 1), jogMin(2)),
            eMi(2.0, StepKind.COOLDOWN)
        )
    )
    add(
        id = "STRIDES",
        family = DanielsWorkoutFamily.STRIDES,
        title = "Easy run + 6-8 × 15-20 s strides w/45-60 s",
        source = "DRF4 ch. 4 (strides)",
        bracket = b(0, 66, true),
        warmup = false,
        steps = listOf(e(20, StepKind.WARMUP), strides(r(6, 8), r(15, 20), r(45, 60)), e(5, StepKind.COOLDOWN))
    )
}

private val DEFS: List<DanielsWorkoutDef> = Catalogue().apply {
    marathonTable()
    thresholdTable()
    intervalTable()
    repetitionTable()
    combinations()
}.defs.toList()

/** The library, keyed by id, in catalogue order (M, T, I, R, combinations, strides). Mirrors workouts.ts#DANIELS_WORKOUTS. */
val DANIELS_WORKOUTS: Map<String, DanielsWorkoutDef> = DEFS.associateBy { it.id }

/** Every library id, in catalogue order. Mirrors workouts.ts#DANIELS_WORKOUT_IDS. */
val DANIELS_WORKOUT_IDS: List<String> = DEFS.map { it.id }

// --- Resolution ---

/** Default warm-up: 10 min E + 4 x 20 s strides w/40 s jog. */
private val WARMUP: List<TemplateStep> = listOf(e(10, StepKind.WARMUP), strides(r(4), r(20), r(40)))
private val COOLDOWN: List<TemplateStep> = listOf(e(10, StepKind.COOLDOWN))

/** True when [weeklyKm] falls in [bracket]. Mirrors workouts.ts#inBracket. */
fun inBracket(bracket: WorkoutBracket, weeklyKm: Double): Boolean =
    weeklyKm >= bracket.minKm && (weeklyKm < bracket.maxKm || bracket.openEnded)

/** The lower value below the bracket midpoint, else the upper. Mirrors workouts.ts#resolveRange. */
fun resolveRange(value: RangeValue, bracket: WorkoutBracket, weeklyKm: Double): Double =
    if (weeklyKm < (bracket.minKm + bracket.maxKm) / 2) value.lo else value.hi

/** Whole-second paces (s/km) for each template pace. */
private data class StepPaces(val easy: StepPaceRange, val m: Double, val t: Double, val i: Double, val r: Double) {
    fun of(pace: TemplatePace): Double = when (pace) {
        TemplatePace.M -> m
        TemplatePace.T -> t
        TemplatePace.I -> i
        TemplatePace.R -> r
        TemplatePace.E, TemplatePace.JOG -> error("E and jog use the E range")
    }
}

private fun stepPaces(p: DanielsPaces) = StepPaces(
    easy = StepPaceRange(jsRound(p.easy.fast.secPerKm), jsRound(p.easy.slow.secPerKm)),
    m = jsRound(p.marathon.secPerKm),
    t = jsRound(p.threshold.secPerKm),
    i = jsRound(p.interval.secPerKm),
    r = jsRound(p.repetition.secPerKm)
)

/** First VDOT at which Table 5.2 prints the split for a rep distance, when it has one. */
private fun splitFromVdot(pace: TemplatePace, distanceM: Double): Double? = if (pace == TemplatePace.I) {
    when (distanceM) {
        1000.0 -> DanielsSplitFromVdot.I1000
        1200.0 -> DanielsSplitFromVdot.I1200
        METERS_PER_MILE -> DanielsSplitFromVdot.I_MILE
        else -> null
    }
} else {
    when (distanceM) {
        400.0 -> DanielsSplitFromVdot.R400
        600.0 -> DanielsSplitFromVdot.R600
        800.0 -> DanielsSplitFromVdot.R800
        else -> null
    }
}

/**
 * True when a distance rep at I or R pace breaks the bout limit at this VDOT: Table 5.2 leaves the split blank, or
 * the rep at the whole-second step pace would take longer than 300 s (I) / 120 s (R). [pace] is I or R.
 * Mirrors workouts.ts#breaksBoutLimit.
 */
fun breaksBoutLimit(pace: TemplatePace, distanceM: Double, vdot: Double): Boolean {
    require(pace == TemplatePace.I || pace == TemplatePace.R) { "breaksBoutLimit: pace must be I or R" }
    val p = danielsPaces(vdot)
    val from = splitFromVdot(pace, distanceM)
    if (from != null && p.vdot < from) return true
    val secPerKm = if (pace == TemplatePace.I) p.interval.secPerKm else p.repetition.secPerKm
    val limit = if (pace == TemplatePace.I) I_BOUT_LIMIT_SEC else R_BOUT_LIMIT_SEC
    return jsRound(distanceM * jsRound(secPerKm) / 1000) > limit
}

private fun leafDistanceM(leaf: TemplateLeaf, units: Units): Double? = when {
    leaf.m != null -> leaf.m

    leaf.mi != null -> leaf.mi * METERS_PER_MILE

    leaf.roadMi != null -> if (units == Units.IMPERIAL) {
        leaf.roadMi * METERS_PER_MILE
    } else {
        jsRound(leaf.roadMi * METERS_PER_MILE / 1000 * 2) / 2 * 1000
    }

    else -> null
}

private fun templateLeaves(steps: List<TemplateStep>): List<TemplateLeaf> = steps.flatMap {
    when (it) {
        is TemplateRepeat -> it.steps
        is TemplateLeaf -> listOf(it)
    }
}

private fun lookup(id: String): DanielsWorkoutDef =
    DANIELS_WORKOUTS[id] ?: throw IllegalArgumentException("danielsWorkout: unknown library id \"$id\"")

/**
 * Whether the library offers [id] at this VDOT: false when one of its R distance reps breaks the R bout limit. I reps
 * that break the limit are still offered, switched to the time ("H") version. Throws for an unknown id.
 * Mirrors workouts.ts#danielsWorkoutOffered.
 */
fun danielsWorkoutOffered(id: String, vdot: Double): Boolean = templateLeaves(lookup(id).steps).none { leaf ->
    if (leaf.pace != TemplatePace.R) return@none false
    val d = leafDistanceM(leaf, Units.METRIC)
    d != null && breaksBoutLimit(TemplatePace.R, d, vdot)
}

private class ResolveCtx(val def: DanielsWorkoutDef, val weeklyKm: Double, val units: Units, val paces: StepPaces, val vdot: Double)

private fun TemplatePace.intensity(): StepIntensity = when (this) {
    TemplatePace.E -> StepIntensity.E
    TemplatePace.M -> StepIntensity.M
    TemplatePace.T -> StepIntensity.T
    TemplatePace.I -> StepIntensity.I
    TemplatePace.R -> StepIntensity.R
    TemplatePace.JOG -> StepIntensity.JOG
}

private fun resolveLeaf(leaf: TemplateLeaf, ctx: ResolveCtx): SimpleStep {
    val paceRange = if (leaf.pace == TemplatePace.E || leaf.pace == TemplatePace.JOG) {
        ctx.paces.easy
    } else {
        ctx.paces.of(leaf.pace).let { StepPaceRange(it, it) }
    }
    val step = SimpleStep(kind = leaf.kind, intensity = leaf.pace.intensity(), paceRange = paceRange)
    val distanceM = leafDistanceM(leaf, ctx.units)
    if (distanceM != null) {
        if (leaf.pace == TemplatePace.I && breaksBoutLimit(TemplatePace.I, distanceM, ctx.vdot)) {
            // Too long for an I bout at this VDOT: run the time ("H") version.
            val repSec = distanceM * ctx.paces.i / 1000
            val durationSec = minOf(I_BOUT_LIMIT_SEC, maxOf(I_BOUT_LIMIT_SEC - 60, floor(repSec / 60) * 60))
            return step.copy(durationSec = durationSec, note = "H: ${jsString(jsRound(distanceM))} m exceeds the I bout limit")
        }
        return step.copy(distanceM = distanceM)
    }
    val sec = if (leaf.sec != null) {
        resolveRange(leaf.sec, ctx.def.bracket, ctx.weeklyKm)
    } else {
        resolveRange(leaf.min ?: RangeValue(0.0), ctx.def.bracket, ctx.weeklyKm) * 60
    }
    return step.copy(durationSec = sec, note = if (leaf.hard) "H" else null)
}

private fun resolveSteps(steps: List<TemplateStep>, ctx: ResolveCtx): List<WorkoutStep> = steps.map { s ->
    when (s) {
        is TemplateRepeat -> RepeatStep(
            repeat = resolveRange(s.repeat, ctx.def.bracket, ctx.weeklyKm).toInt(),
            steps = s.steps.map { resolveLeaf(it, ctx) }
        )

        is TemplateLeaf -> resolveLeaf(s, ctx)
    }
}

private val RATIONALE: Map<DanielsWorkoutFamily, String> = mapOf(
    DanielsWorkoutFamily.M to "Marathon-pace running builds race-specific endurance and pace confidence.",
    DanielsWorkoutFamily.T to "Threshold running raises the pace you can hold comfortably hard for about an hour.",
    DanielsWorkoutFamily.I to "Interval (I/H) work stresses aerobic power (VO2max); each bout stays within the bout limit.",
    DanielsWorkoutFamily.R to "Repetitions build speed and economy with full recoveries.",
    DanielsWorkoutFamily.COMBO to "A combination session works two systems in one outing.",
    DanielsWorkoutFamily.STRIDES to "Strides keep leg speed and form sharp without adding fatigue."
)

/** Options for [danielsWorkout]. Mirrors workouts.ts#DanielsWorkoutOptions. */
@Serializable
data class DanielsWorkoutOptions(
    val vdot: Double,
    /** Current weekly volume (km); resolves rep-count ranges against the bracket midpoint. */
    val weeklyKm: Double,
    /** Units for the description (road-mile segments resolve per unit system). Null = metric. */
    val units: Units? = null
)

/**
 * Builds library session [id] at this VDOT and weekly volume: structured steps paced from [danielsPaces] (whole s/km;
 * E and jog recoveries use the E range), totals equal `sessionTotals(steps)`, plus libraryId, source, vdot (clamped
 * to the table) and thresholdSpeedMps. Throws for an unknown id, a non-finite or negative weeklyKm, or a session that
 * is not offered at this VDOT. Mirrors workouts.ts#danielsWorkout.
 */
fun danielsWorkout(id: String, options: DanielsWorkoutOptions): WorkoutSuggestion {
    val def = lookup(id)
    val weeklyKm = options.weeklyKm
    val units = options.units ?: Units.METRIC
    require(weeklyKm.isFinite() && weeklyKm >= 0) { "danielsWorkout: weeklyKm must be >= 0 (got ${jsString(weeklyKm)})" }
    val p = danielsPaces(options.vdot)
    require(danielsWorkoutOffered(id, p.vdot)) {
        "danielsWorkout: $id is not offered at VDOT ${jsString(p.vdot)} (an R rep breaks the bout limit)"
    }
    val paces = stepPaces(p)
    val ctx = ResolveCtx(def, weeklyKm, units, paces, p.vdot)
    val template = if (def.warmup) WARMUP + def.steps + COOLDOWN else def.steps
    val steps = resolveSteps(template, ctx)
    val mainPace = when (def.label) {
        IntensityLabel.E -> jsRound((paces.easy.fastSecPerKm + paces.easy.slowSecPerKm) / 2)
        IntensityLabel.M -> paces.m
        IntensityLabel.T -> paces.t
        IntensityLabel.I -> paces.i
        IntensityLabel.R -> paces.r
    }
    val base = WorkoutSuggestion(
        type = def.type,
        label = def.label,
        title = def.title,
        description = describeSteps(steps, units),
        targetPaceSecPerKm = mainPace,
        rationale = RATIONALE.getValue(def.family),
        vdot = p.vdot,
        thresholdSpeedMps = thresholdSpeedFromVdot(p.vdot),
        libraryId = def.id,
        source = def.source
    )
    return withSteps(base, steps)
}

/**
 * Library ids of [family] eligible at [weeklyKm] (see [inBracket]), in catalogue order; with [vdot], sessions not
 * offered at that VDOT are left out. Mirrors workouts.ts#workoutsFor.
 */
fun workoutsFor(family: DanielsWorkoutFamily, weeklyKm: Double, vdot: Double? = null): List<String> = DEFS
    .filter { it.family == family && inBracket(it.bracket, weeklyKm) }
    .filter { vdot == null || danielsWorkoutOffered(it.id, vdot) }
    .map { it.id }
