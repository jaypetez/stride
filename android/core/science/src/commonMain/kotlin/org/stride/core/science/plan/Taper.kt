package org.stride.core.science.plan

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import org.stride.core.science.coach.DEFAULT_THRESHOLD_MPS
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.coach.carryPaceAnchors
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.rescaleSession
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.vdot.easyDaysBeforeRace
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.vdotFromThresholdSpeed

/*
 * Distance-specific progressive taper and Daniels race week (PLAN-022): Bosquet et al. 2007, Wang et al. 2023,
 * Smyth & Lawlor 2021, Houmard 1994, DRF4 ch. 8, 10, 13, 15, 16. Volume is distance-first (the sessions'
 * targetDistanceM, race excluded). Mirrors packages/core/src/coach/taper.ts; titles and focus lines are contract text.
 */

private const val METERS_PER_MILE = 1609.344

/** The four taper classes. Mirrors taper.ts#TaperDistance. */
@Serializable
enum class TaperDistance(val race: RaceDistance) {
    @SerialName("5k")
    FIVE_K(RaceDistance.FIVE_K),

    @SerialName("10k")
    TEN_K(RaceDistance.TEN_K),

    @SerialName("half")
    HALF(RaceDistance.HALF),

    @SerialName("marathon")
    MARATHON(RaceDistance.MARATHON)
}

/** A goal race gets 3 easy days before it, an ordinary race 2. Mirrors taper.ts#RaceImportance. */
@Serializable
enum class RaceImportance {
    @SerialName("goal")
    GOAL,

    @SerialName("ordinary")
    ORDINARY
}

/** The TS `RaceDistance | number` union: a named distance, or metres. On the wire a string or a number. */
@Serializable(with = RaceDistanceOrMetresSerializer::class)
sealed interface RaceDistanceOrMetres {
    data class Named(val distance: RaceDistance) : RaceDistanceOrMetres

    data class Metres(val metres: Double) : RaceDistanceOrMetres
}

/** Reads and writes [RaceDistanceOrMetres] as a JSON string or number. */
object RaceDistanceOrMetresSerializer : KSerializer<RaceDistanceOrMetres> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("org.stride.core.science.plan.RaceDistanceOrMetres", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: RaceDistanceOrMetres) {
        val json = encoder as JsonEncoder
        json.encodeJsonElement(
            when (value) {
                is RaceDistanceOrMetres.Named -> JsonPrimitive(value.distance.wire)
                is RaceDistanceOrMetres.Metres -> JsonPrimitive(value.metres)
            }
        )
    }

    override fun deserialize(decoder: Decoder): RaceDistanceOrMetres {
        val p = (decoder as JsonDecoder).decodeJsonElement() as JsonPrimitive
        return if (p.isString) {
            RaceDistanceOrMetres.Named(RaceDistance.entries.single { it.wire == p.content })
        } else {
            RaceDistanceOrMetres.Metres(p.double)
        }
    }
}

private fun named(d: RaceDistance): RaceDistanceOrMetres = RaceDistanceOrMetres.Named(d)

/** Taper length in days for 5k, 10k and half (engineering defaults). */
val TAPER_LENGTH_DAYS: Map<TaperDistance, Int> = mapOf(TaperDistance.FIVE_K to 7, TaperDistance.TEN_K to 10, TaperDistance.HALF to 14)
const val MARATHON_TAPER_DAYS_LONG_BLOCK = 21
const val MARATHON_TAPER_DAYS_SHORT_BLOCK = 14
const val MARATHON_LONG_BLOCK_MIN_WEEKS = 12
const val TAPER_MAX_DAYS = 21

/** Per-week volume cuts by taper weeks, the last entry race week. */
val TAPER_WEEKLY_CUTS: Map<Int, List<Double>> = mapOf(1 to listOf(0.5), 2 to listOf(0.4, 0.6), 3 to listOf(0.25, 0.45, 0.6))
const val TAPER_MEAN_CUT_MIN = 0.41
const val TAPER_MEAN_CUT_MAX = 0.6
const val TAPER_QUALITY_CUT_MIN = 0.4
const val TAPER_QUALITY_CUT_MAX = 0.6
const val TAPER_MIN_RUN_FREQUENCY = 0.8
const val TAPER_REFERENCE_WEEKS = 2
const val TAPER_MIN_STEP_CUT = 0.05
const val TAPER_LONG_SHARE_MAX = 0.4
const val TAPER_MIN_RUN_MIN = 10.0
const val SHORT_RACE_LONG_RUN_CAP_MIN = 90.0
const val SHORT_RACE_LONG_RUN_CAP_WEEKS = 4
const val HALF_RACE_WEEK_LONG_FRACTION = 2.0 / 3
const val RACE_WEEK_Q_MAX_SHARE = 0.5
const val RACE_WEEK_Q_MIN_EASY_FRACTION = 0.25
const val RACE_WEEK_MIN_RUNS = 3

/**
 * Engineering default: race week shrinks around days off, but not below this cut. The marathon can go below it: there
 * Daniels' printed minutes win, and its one free rest day, 2 days out, takes only a short run (ch. 16: 0-20 min).
 */
const val RACE_WEEK_MAX_CUT = 0.68

/** Even then, no easy run the day before the race grows past this (DRF4 ch. 16: 20-30 min). */
const val RACE_EVE_RUN_MAX_MIN = 30.0

/** An easy run the day before the race where the full race week has none (DRF4 ch. 16: 20-30 min, midpoint). */
const val RACE_EVE_RUN_MIN = 25.0

/** Steps of 10% by which that floor may lift the size of the easy runs. */
private const val RACE_WEEK_LIFT_STEPS = 40

/** Rounds of [shrinkFactors], which converge by a fifth or more each. */
private const val SHRINK_PASSES = 60
const val RACE_WEEK_Q_WARMUP_MI = 2.0
const val RACE_WEEK_Q_COOLDOWN_MI = 1.0
const val TAPER_CLASS_MAX_5K_M = 7500.0
const val TAPER_CLASS_MAX_10K_M = 15_000.0
const val TAPER_CLASS_MAX_HALF_M = 30_000.0

/** The taper class of a race distance, or of a distance in metres. Mirrors taper.ts#taperDistanceClass. */
fun taperDistanceClass(distance: RaceDistanceOrMetres): TaperDistance {
    if (distance is RaceDistanceOrMetres.Named && distance.distance != RaceDistance.CUSTOM) {
        return TaperDistance.entries.single { it.race == distance.distance }
    }
    val m = when (distance) {
        is RaceDistanceOrMetres.Metres -> distance.metres
        is RaceDistanceOrMetres.Named -> resolveRaceDistanceM(RaceGoal(distance = RaceDistance.CUSTOM))
    }
    require(m.isFinite() && m > 0) { "taperDistanceClass: distance must be positive metres, got ${jsString(m)}" }
    return when {
        m <= TAPER_CLASS_MAX_5K_M -> TaperDistance.FIVE_K
        m < TAPER_CLASS_MAX_10K_M -> TaperDistance.TEN_K
        m <= TAPER_CLASS_MAX_HALF_M -> TaperDistance.HALF
        else -> TaperDistance.MARATHON
    }
}

fun taperDistanceClass(distance: RaceDistance): TaperDistance = taperDistanceClass(named(distance))

fun taperDistanceClass(metres: Double): TaperDistance = taperDistanceClass(RaceDistanceOrMetres.Metres(metres))

private fun checkBlockWeeks(blockWeeks: Int) = require(blockWeeks >= 1) { "blockWeeks must be a positive integer, got $blockWeeks" }

/** Taper length in days. Mirrors taper.ts#taperLengthDays. */
fun taperLengthDays(distance: RaceDistanceOrMetres, blockWeeks: Int): Int {
    checkBlockWeeks(blockWeeks)
    val cls = taperDistanceClass(distance)
    val days = if (cls == TaperDistance.MARATHON) {
        if (blockWeeks >= MARATHON_LONG_BLOCK_MIN_WEEKS) MARATHON_TAPER_DAYS_LONG_BLOCK else MARATHON_TAPER_DAYS_SHORT_BLOCK
    } else {
        TAPER_LENGTH_DAYS.getValue(cls)
    }
    return minOf(days, TAPER_MAX_DAYS, blockWeeks * 7)
}

fun taperLengthDays(cls: TaperDistance, blockWeeks: Int): Int = taperLengthDays(named(cls.race), blockWeeks)

/** Plan weeks a taper of [lengthDays] touches: ceil(lengthDays / 7), 1-3. */
fun taperWeekCount(lengthDays: Int): Int = min(3, max(1, ceil(lengthDays / 7.0).toInt()))

/** One taper week's share of the taper. Mirrors taper.ts#TaperWeekCut. */
@Serializable
data class TaperWeekCut(val index: Int, val taperDays: Int, val cut: Double, val weekCut: Double)

/** The per-week cuts of a taper of [lengthDays]. Mirrors taper.ts#taperWeekCuts. */
fun taperWeekCuts(lengthDays: Int): List<TaperWeekCut> {
    require(lengthDays in 1..TAPER_MAX_DAYS) { "lengthDays must be an integer in [1, $TAPER_MAX_DAYS]" }
    val n = taperWeekCount(lengthDays)
    return TAPER_WEEKLY_CUTS.getValue(n).mapIndexed { i, cut ->
        val taperDays = if (i == 0) lengthDays - 7 * (n - 1) else 7
        TaperWeekCut(i + 1, taperDays, cut, cut * taperDays / 7)
    }
}

/** The race-week quality session. Mirrors taper.ts#RaceWeekWorkout. */
@Serializable
data class RaceWeekWorkout(
    val reps: Int,
    val repDistanceM: Double,
    val recoverySec: Double,
    val warmupM: Double,
    val cooldownM: Double,
    val title: String
)

/** What a race-week day holds. */
@Serializable
enum class RaceWeekDayKind {
    E,
    L,
    Q,

    @SerialName("rest")
    REST,

    @SerialName("race")
    RACE
}

/** One day of a race week, counted back from the race (0 = race day). Mirrors taper.ts#RaceWeekDay. */
@Serializable
data class RaceWeekDay(
    val daysOut: Int,
    val kind: RaceWeekDayKind,
    val minutes: Double? = null,
    val longFraction: Double? = null,
    val workout: RaceWeekWorkout? = null,
    val source: String
)

/** Mirrors taper.ts#RaceWeek. */
@Serializable
data class RaceWeek(
    val distance: TaperDistance,
    val importance: RaceImportance,
    val days: List<RaceWeekDay>,
    val lastQDaysOut: Int,
    val easyDaysBeforeRace: Int,
    val eMinutesAreMaxima: Boolean,
    /** E runs kept on days the athlete cannot run, see [raceWeekAround]. */
    val runsOnDaysOff: Int? = null
)

private fun mileT(reps: Int, src: String) = RaceWeekWorkout(
    reps = reps,
    repDistanceM = METERS_PER_MILE,
    recoverySec = 120.0,
    warmupM = RACE_WEEK_Q_WARMUP_MI * METERS_PER_MILE,
    cooldownM = RACE_WEEK_Q_COOLDOWN_MI * METERS_PER_MILE,
    title = "$src: $reps × 1 mile T w/2 min"
)

private const val DRF4_16 = "DRF4 ch. 16"

private val MARATHON_RACE_WEEK: List<RaceWeekDay> = listOf(
    RaceWeekDay(7, RaceWeekDayKind.E, minutes = 90.0, source = DRF4_16),
    RaceWeekDay(6, RaceWeekDayKind.E, minutes = 60.0, source = DRF4_16),
    RaceWeekDay(
        5,
        RaceWeekDayKind.Q,
        workout = RaceWeekWorkout(
            reps = 5,
            repDistanceM = 800.0,
            recoverySec = 120.0,
            warmupM = RACE_WEEK_Q_WARMUP_MI * METERS_PER_MILE,
            cooldownM = RACE_WEEK_Q_COOLDOWN_MI * METERS_PER_MILE,
            title = "Race-week Q2: 2 mi E + 5 × 800 m T w/2 min + 1 mi E"
        ),
        source = DRF4_16
    ),
    RaceWeekDay(4, RaceWeekDayKind.E, minutes = 50.0, source = DRF4_16),
    RaceWeekDay(3, RaceWeekDayKind.E, minutes = 35.0, source = "DRF4 ch. 16 (30–40 min, midpoint)"),
    RaceWeekDay(2, RaceWeekDayKind.REST, source = "DRF4 ch. 16 (0–20 min, lower bound)"),
    RaceWeekDay(1, RaceWeekDayKind.E, minutes = 25.0, source = "DRF4 ch. 16 (20–30 min, midpoint)")
)

private const val ENG = "engineering default"

/** Engineering default: relative minutes of the half's race-week E days, furthest first. */
val HALF_RACE_WEEK_E_MINUTES: List<Double> = listOf(40.0, 30.0, 20.0)

/** Engineering default: relative minutes of the 5k/10k race-week E days, furthest first. */
val SHORT_RACE_WEEK_E_MINUTES: List<Double> = listOf(50.0, 40.0, 30.0, 20.0)

private fun halfRaceWeek(qDaysOut: Int): List<RaceWeekDay> {
    val eDays = listOf(4, 3, 2, 1).filter { it != qDaysOut }
    val days = listOf(RaceWeekDay(6, RaceWeekDayKind.L, longFraction = HALF_RACE_WEEK_LONG_FRACTION, source = "DRF4 ch. 15")) +
        RaceWeekDay(5, RaceWeekDayKind.REST, source = ENG) +
        eDays.mapIndexed { i, d -> RaceWeekDay(d, RaceWeekDayKind.E, minutes = HALF_RACE_WEEK_E_MINUTES.getOrNull(i), source = ENG) } +
        RaceWeekDay(qDaysOut, RaceWeekDayKind.Q, workout = mileT(3, "Race-week Q"), source = "DRF4 ch. 15")
    return days.sortedByDescending { it.daysOut }
}

private fun shortRaceWeek(qDaysOut: Int): List<RaceWeekDay> {
    val restDay = qDaysOut + 1
    val eDays = listOf(6, 5, 4, 3, 2, 1).filter { it != qDaysOut && it != restDay }
    val eEntries = eDays.mapIndexed { i, d ->
        RaceWeekDay(d, RaceWeekDayKind.E, minutes = SHORT_RACE_WEEK_E_MINUTES.getOrNull(i), source = ENG)
    }
    val days = eEntries +
        RaceWeekDay(restDay, RaceWeekDayKind.REST, source = ENG) +
        RaceWeekDay(qDaysOut, RaceWeekDayKind.Q, workout = mileT(3, "Race-week Q"), source = "DRF4 ch. 13")
    return days.sortedByDescending { it.daysOut }
}

/** Daniels' last Q for the half and 5k/10k: 3 days out (DRF4 ch. 13, 15). */
const val RACE_WEEK_LAST_Q_DAYS_OUT = 3

/** The race week for a distance, days counted back from the race. Mirrors taper.ts#raceWeek. */
fun raceWeek(distance: RaceDistanceOrMetres, importance: RaceImportance = RaceImportance.GOAL): RaceWeek {
    val cls = taperDistanceClass(distance)
    val needEasy = easyDaysBeforeRace(important = importance == RaceImportance.GOAL)
    val days = if (cls == TaperDistance.MARATHON) {
        MARATHON_RACE_WEEK.toMutableList()
    } else {
        val qDaysOut = max(RACE_WEEK_LAST_Q_DAYS_OUT, needEasy + 1)
        (if (cls == TaperDistance.HALF) halfRaceWeek(qDaysOut) else shortRaceWeek(qDaysOut)).toMutableList()
    }
    days.add(RaceWeekDay(0, RaceWeekDayKind.RACE, source = "goal race"))
    val lastQDaysOut = days.filter { it.kind == RaceWeekDayKind.Q }.minOf { it.daysOut }
    return RaceWeek(cls, importance, days, lastQDaysOut, lastQDaysOut - 1, cls == TaperDistance.MARATHON)
}

/** Daniels' window for the last Q before a race, in days out (DRF4 ch. 13: 3-5). Mirrors taper.ts#RACE_WEEK_Q_DAYS_OUT. */
val RACE_WEEK_Q_DAYS_OUT = 3..5

/** The source of a race week's rest day the athlete cannot run on. */
private const val DAY_OFF = "unavailable day"

/** The race week's rest days as short E runs until it has [minRuns]; free days first. Returns the runs on days off. */
private fun fillRaceWeek(days: MutableList<RaceWeekDay>, off: Set<Int>, minutes: Double, minRuns: Int): Int {
    var runsOnDaysOff = 0
    for (onDayOff in listOf(false, true)) {
        for (i in days.indices) {
            val d = days[i]
            val runs = days.count { it.daysOut <= 6 && it.kind != RaceWeekDayKind.REST && it.kind != RaceWeekDayKind.RACE }
            if (runs >= minRuns) return runsOnDaysOff
            if (d.kind != RaceWeekDayKind.REST || d.daysOut > 6 || (d.daysOut in off) != onDayOff) continue
            days[i] = RaceWeekDay(d.daysOut, RaceWeekDayKind.E, minutes = minutes, source = ENG)
            if (onDayOff) runsOnDaysOff++
        }
    }
    return runsOnDaysOff
}

/**
 * The race week around the days the athlete cannot run (#1163): those days are off, a Q on one of them moves to the
 * nearest free day 3-5 days out (never the day after the race-week long run) or is dropped, and the week keeps
 * [RACE_WEEK_MIN_RUNS] runs. Mirrors taper.ts#raceWeekAround.
 */
fun raceWeekAround(rw: RaceWeek, unavailablePlanDays: List<Int>, minRuns: Int = RACE_WEEK_MIN_RUNS): RaceWeek {
    val off = unavailablePlanDays.map { 7 - it }.filter { it > 0 }.toSet()
    if (off.isEmpty()) return rw
    val q = rw.days.find { it.kind == RaceWeekDayKind.Q }
    val long = rw.days.find { it.kind == RaceWeekDayKind.L && it.daysOut !in off }
    val qDaysOut = if (q != null && q.daysOut in off) {
        rw.days.map { it.daysOut }
            .filter { it in RACE_WEEK_Q_DAYS_OUT && it !in off && it + 1 != long?.daysOut }
            .minWithOrNull(compareBy<Int> { abs(it - q.daysOut) }.thenByDescending { it })
    } else {
        q?.daysOut
    }
    val days = rw.days.map { d ->
        when {
            q != null && d.daysOut == qDaysOut -> q.copy(daysOut = d.daysOut)
            d.daysOut in off || d.kind == RaceWeekDayKind.Q -> RaceWeekDay(d.daysOut, RaceWeekDayKind.REST, source = DAY_OFF)
            else -> d
        }
    }.toMutableList()
    val minutes = rw.days.filter { it.kind == RaceWeekDayKind.E }.minOf { it.minutes ?: 0.0 }
    val runsOnDaysOff = fillRaceWeek(days, off, minutes, minRuns)
    val lastQDaysOut = qDaysOut ?: rw.lastQDaysOut
    return rw.copy(
        days = days,
        lastQDaysOut = lastQDaysOut,
        easyDaysBeforeRace = lastQDaysOut - 1,
        runsOnDaysOff = runsOnDaysOff.takeIf { it > 0 }
    )
}

private fun raceWeekQText(rw: RaceWeek): String = if (rw.days.any { it.kind == RaceWeekDayKind.Q }) {
    "last quality ${rw.lastQDaysOut} days out, then ${rw.easyDaysBeforeRace} easy days"
} else {
    "no quality session fits your available days"
}

private fun raceWeekDaysOffText(rw: RaceWeek): String = when (val runs = rw.runsOnDaysOff) {
    null -> ""

    1 -> " Your available days hold too few runs, so an easy run is on a day you marked unavailable; skip it if you cannot run."

    else ->
        " Your available days hold too few runs, so $runs easy runs are on days you marked unavailable; skip them if you " +
            "cannot run."
}

private fun isRunSession(s: WorkoutSuggestion) = s.type != WorkoutType.REST && s.type != WorkoutType.CROSS_TRAINING
private fun isQualitySession(s: WorkoutSuggestion) = s.type in QUALITY_TYPES && s.type != WorkoutType.RACE
private fun dist(s: WorkoutSuggestion) = s.targetDistanceM ?: 0.0
private fun dur(s: WorkoutSuggestion) = s.targetDurationSec ?: 0.0
private fun isLongRun(s: WorkoutSuggestion) = s.type == WorkoutType.LONG

/**
 * A week's training volume in km: every session's distance, the race excluded. Not the week total (targetDistanceKm,
 * which counts the race by [weekDistanceM]): it measures the taper's cut, step-down and minimum cut (PLAN-029).
 * Mirrors taper.ts#weekVolumeKm.
 */
fun weekVolumeKm(week: PlanWeek): Double =
    week.days.sumOf { d -> d.sessions.sumOf { if (it.type == WorkoutType.RACE) 0.0 else dist(it) } } / 1000

/** Days of the week with a run (the race counts). Mirrors taper.ts#weekRuns. */
fun weekRuns(week: PlanWeek): Int = week.days.count { d -> d.sessions.any(::isRunSession) }

private fun vdotAt(speedMps: Double) = jsRound(vdotFromThresholdSpeed(speedMps) * 10) / 10

private fun scaleLeaf(step: SimpleStep, f: Double): SimpleStep = step.copy(
    durationSec = step.durationSec?.let { max(1.0, jsRound(it * f)) },
    distanceM = step.distanceM?.let { max(1.0, jsRound(it * f)) }
)

private fun isStrideBlock(step: WorkoutStep): Boolean {
    if (step !is RepeatStep) return false
    val work = step.steps.filter { it.kind == StepKind.WORK }
    return work.isNotEmpty() &&
        work.all {
            it.intensity == StepIntensity.R && it.distanceM == null && (it.durationSec ?: Double.POSITIVE_INFINITY) <= STRIDE_MAX_SEC
        }
}

/** Work seconds of a session's steps (M, T, I, R; strides excluded). Mirrors taper.ts#workSec. */
fun workSec(steps: List<WorkoutStep>): Double {
    val t = sessionTotals(steps.filter { !isStrideBlock(it) }).byIntensity
    return listOf(StepIntensity.M, StepIntensity.T, StepIntensity.I, StepIntensity.R).sumOf { t[it]?.durationSec ?: 0.0 }
}

/** Engineering default: dropping whole reps may miss the asked cut by this much. */
const val TAPER_REP_CUT_TOLERANCE = 0.1

/** Cuts a quality session's work by [q], keeping its paces. Mirrors taper.ts#cutQualitySession. */
fun cutQualitySession(s: WorkoutSuggestion, q: Double): WorkoutSuggestion {
    val keep = 1 - q
    val original = s.steps
    if (original == null) {
        val cut = rescaleSession(s, dur(s) / 60 * keep)
        return cut.copy(title = "${cut.title} (taper)")
    }
    val steps: List<WorkoutStep> = original.map { step ->
        when {
            isStrideBlock(step) -> step

            step is RepeatStep -> {
                val rounded = max(1.0, jsRound(step.repeat * keep))
                val achieved = 1 - rounded / step.repeat
                val inBand = q >= TAPER_QUALITY_CUT_MIN - 1e-9
                val lo = max(q - TAPER_REP_CUT_TOLERANCE, if (inBand) TAPER_QUALITY_CUT_MIN else 0.0)
                val hi = min(q + TAPER_REP_CUT_TOLERANCE, if (inBand) TAPER_QUALITY_CUT_MAX else 1.0)
                if (achieved >= lo - 1e-9 && achieved <= hi + 1e-9) {
                    step.copy(repeat = rounded.toInt())
                } else {
                    val n = max(1.0, ceil(step.repeat * keep - 1e-9))
                    val f = step.repeat * keep / n
                    RepeatStep(n.toInt(), step.steps.map { if (it.kind == StepKind.WORK) scaleLeaf(it, f) else it })
                }
            }

            step is SimpleStep && step.kind == StepKind.WORK -> scaleLeaf(step, keep)

            else -> step
        }
    }
    val out = withSteps(s, steps)
    val ratio = if (dur(s) > 0) dur(out) / dur(s) else 1.0
    return out.copy(
        title = "${s.title} (taper: ${jsString(jsRound(q * 100))}% less work)",
        description = describeSteps(steps),
        targetTss = s.targetTss?.let { jsRound(it * ratio) }
    )
}

private fun scaleFlexible(s: WorkoutSuggestion, f: Double): WorkoutSuggestion {
    if (abs(f - 1) < 1e-9) return s
    val original = s.steps ?: return rescaleSession(s, dur(s) / 60 * f)
    val steps = original.map { if (it is SimpleStep) scaleLeaf(it, f) else it }
    val out = withSteps(s, steps)
    val ratio = if (dur(s) > 0) dur(out) / dur(s) else 1.0
    return out.copy(description = describeSteps(steps), targetTss = s.targetTss?.let { jsRound(it * ratio) })
}

private class Flex(val distM: Double, val durSec: Double, val maxFactor: Double, val minFactor: Double)

/** Locks every run over [TAPER_LONG_SHARE_MAX] of the week's minutes at that share; true when it locked one. */
private fun lockShares(flex: List<Flex>, factors: DoubleArray, fixedSec: Double, locked: Array<Double?>): Boolean {
    val totalSec = fixedSec + flex.indices.sumOf { flex[it].durSec * factors[it] }
    var changed = false
    for ((i, x) in flex.withIndex()) {
        if (x.durSec <= 0) continue
        val mine = x.durSec * factors[i]
        val capSec = TAPER_LONG_SHARE_MAX / (1 - TAPER_LONG_SHARE_MAX) * (totalSec - mine)
        if (mine > capSec + 1e-6) {
            locked[i] = capSec / x.durSec
            changed = true
        }
    }
    return changed
}

@Suppress("LoopWithTooManyJumpStatements") // mirrors solveFactors
private fun solveFactors(budgetM: Double, flex: List<Flex>, fixedSec: Double, shared: Boolean = true): DoubleArray {
    val n = flex.size
    val locked = arrayOfNulls<Double>(n)
    var factors = DoubleArray(n)
    var iter = 0
    while (iter++ < 4 * n + 8) {
        var lockedDist = 0.0
        var freeDist = 0.0
        for (i in 0 until n) {
            val lk = locked[i]
            if (lk != null) lockedDist += flex[i].distM * lk else freeDist += flex[i].distM
        }
        val s = if (freeDist > 0) max(0.0, (budgetM - lockedDist) / freeDist) else 0.0
        var changed = false
        for (i in 0 until n) {
            if (locked[i] != null) continue
            if (s > flex[i].maxFactor) {
                locked[i] = flex[i].maxFactor
                changed = true
            } else if (s < flex[i].minFactor) {
                locked[i] = flex[i].minFactor
                changed = true
            }
        }
        if (changed) continue
        factors = DoubleArray(n) { locked[it] ?: s }
        if (!shared || !lockShares(flex, factors, fixedSec, locked)) break
    }
    return factors
}

/** [solveFactors] for runs that may not grow: what one run cannot take is left out of the week. Mirrors taper.ts#shrinkFactors. */
private fun shrinkFactors(budgetM: Double, flex: List<Flex>, fixedSec: Double): DoubleArray {
    var factors = solveFactors(budgetM, flex, fixedSec, shared = false)
    repeat(SHRINK_PASSES) {
        val totalSec = flex.foldIndexed(fixedSec) { i, a, x -> a + x.durSec * factors[i] }
        factors = DoubleArray(flex.size) { i ->
            val sec = flex[i].durSec
            if (sec > 0) min(factors[i], TAPER_LONG_SHARE_MAX * totalSec / sec) else factors[i]
        }
    }
    return factors
}

/** Engineering default: bound the cap pass. */
const val TAPER_CAP_PASSES = 12

/** Engineering default: the long run is capped this many metres under its limit. */
const val TAPER_LONG_CAP_MARGIN_M = 5.0

private fun capWeekM(week: PlanWeek): Double = week.days.sumOf { d -> d.sessions.sumOf { if (isRunSession(it)) dist(it) else 0.0 } }

/** Holds a taper week to Daniels' caps (PLAN-012), re-derived until nothing moves. Mirrors taper.ts#capToDaniels. */
private fun capToDaniels(week: PlanWeek): PlanWeek {
    var cur = week
    var pass = 0
    while (pass++ < TAPER_CAP_PASSES) {
        val weeklyM = capWeekM(cur)
        val caps = danielsVolumeCaps(weeklyM)
        var changed = false
        val days = cur.days.map { d ->
            d.copy(
                sessions = d.sessions.map { x ->
                    if (!isRunSession(x) || x.type == WorkoutType.RACE) return@map x
                    var out = x
                    if (out.steps != null) out = trimSessionToCaps(out, weeklyM).session
                    if (isLongRun(out) && dist(out) > 0 && dur(out) > 0) {
                        val speed = dist(out) / dur(out)
                        val limitM = min(caps.longM, speed * caps.longSec) - TAPER_LONG_CAP_MARGIN_M
                        if (dist(out) > limitM + CAP_TOLERANCE_M) out = scaleFlexible(out, limitM / dist(out))
                    }
                    if (out !== x) changed = true
                    out
                }
            )
        }
        if (!changed) break
        cur = taperWithTotals(cur.copy(days = days))
    }
    return cur
}

/** Engineering default: no quality session may be more than this share of a taper week's minutes. */
const val TAPER_FIXED_SHARE_MAX = 0.44

private fun balanceAroundFixed(factors: DoubleArray, flex: List<Flex>, fixedSec: Double, maxFixedSec: Double) {
    val x = flex.indices.map { flex[it].durSec * factors[it] }
    val total = x.sum()
    val need = maxFixedSec / TAPER_FIXED_SHARE_MAX - fixedSec
    if (maxFixedSec <= 0 || flex.isEmpty() || total >= need) return
    val cap = maxFixedSec
    fun fill(level: Double) = x.sumOf { min(cap, max(it, level)) }
    var lo = 0.0
    var hi = cap
    repeat(60) {
        val mid = (lo + hi) / 2
        if (fill(mid) < need) lo = mid else hi = mid
    }
    flex.forEachIndexed { i, f -> if (f.durSec > 0) factors[i] = min(cap, max(x[i], hi)) / f.durSec }
}

/** Recomputes a week's cached totals; distance by [weekDistanceM] (the race counts). Mirrors taper.ts#withTotals. */
internal fun taperWithTotals(week: PlanWeek): PlanWeek {
    var tss = 0.0
    for (d in week.days) for (s in d.sessions) tss += s.targetTss ?: 0.0
    return week.copy(targetTss = toFixed(tss, 0), targetDistanceKm = toFixed(weekDistanceM(week.days) / 1000, 1))
}

private fun minFactorOf(s: WorkoutSuggestion) = if (dur(s) > 0) min(1.0, TAPER_MIN_RUN_MIN * 60 / dur(s)) else 0.0

private fun capLongRuns(week: PlanWeek, capMin: Double): PlanWeek {
    var changed = false
    val days = week.days.map { d ->
        d.copy(
            sessions = d.sessions.map { s ->
                if (!isLongRun(s) || dur(s) <= capMin * 60) {
                    s
                } else {
                    changed = true
                    scaleFlexible(s, capMin * 60 / dur(s))
                }
            }
        )
    }
    return if (changed) capToDaniels(taperWithTotals(week.copy(days = days))) else week
}

private fun taperWeek(week: PlanWeek, targetKm: Double, q: Double, taperDays: Int, longCapMin: Double?): PlanWeek {
    val qWeek = q * taperDays / 7
    val days = week.days.map { d ->
        d to d.sessions.map { if (isQualitySession(it)) cutQualitySession(it, qWeek) else it }.toMutableList()
    }
    val refs = mutableListOf<Pair<Int, Int>>()
    val flex = mutableListOf<Flex>()
    var fixedM = 0.0
    var fixedSec = 0.0
    var maxFixedSec = 0.0
    days.forEachIndexed { di, (_, sessions) ->
        sessions.forEachIndexed { si, s ->
            if (!isRunSession(s)) return@forEachIndexed
            if (isQualitySession(s) || s.type == WorkoutType.RACE) {
                if (s.type != WorkoutType.RACE) {
                    fixedM += dist(s)
                    fixedSec += dur(s)
                    maxFixedSec = max(maxFixedSec, dur(s))
                }
                return@forEachIndexed
            }
            var cap = if (isLongRun(s) && longCapMin != null) longCapMin * 60 / dur(s) else 1.0
            if (isLongRun(s) && dist(s) > 0 && dur(s) > 0) {
                val caps = danielsVolumeCaps(targetKm * 1000)
                val limitM = min(caps.longM, dist(s) / dur(s) * caps.longSec) - TAPER_LONG_CAP_MARGIN_M
                cap = min(cap, limitM / dist(s))
            }
            val minFactor = minFactorOf(s)
            refs.add(di to si)
            flex.add(Flex(dist(s), dur(s), max(minFactor, min(1.0, cap)), minFactor))
        }
    }
    val factors = solveFactors(targetKm * 1000 - fixedM, flex, fixedSec)
    balanceAroundFixed(factors, flex, fixedSec, maxFixedSec)
    refs.forEachIndexed { i, (di, si) ->
        val sessions = days[di].second
        sessions[si] = scaleFlexible(sessions[si], factors[i])
    }
    return taperWithTotals(week.copy(days = days.map { (d, sessions) -> d.copy(sessions = sessions.toList()) }))
}

private class RaceWeekPaces(val vdot: Double, val e: StepPaceRange, val t: StepPaceRange)

private fun stepPaceRanges(vdot: Double): RaceWeekPaces {
    val p = danielsPaces(vdot)
    val t = jsRound(p.threshold.secPerKm)
    return RaceWeekPaces(p.vdot, StepPaceRange(jsRound(p.easy.fast.secPerKm), jsRound(p.easy.slow.secPerKm)), StepPaceRange(t, t))
}

private fun raceWeekQ(
    w: RaceWeekWorkout,
    reps: Int,
    vdot: Double,
    date: String?,
    source: String,
    easyFactor: Double = 1.0
): WorkoutSuggestion {
    val p = stepPaceRanges(vdot)
    val steps: List<WorkoutStep> = listOf(
        SimpleStep(StepKind.WARMUP, StepIntensity.E, distanceM = jsRound(w.warmupM * easyFactor), paceRange = p.e),
        RepeatStep(
            reps,
            listOf(
                SimpleStep(StepKind.WORK, StepIntensity.T, distanceM = jsRound(w.repDistanceM), paceRange = p.t),
                SimpleStep(StepKind.RECOVERY, StepIntensity.JOG, durationSec = w.recoverySec, paceRange = p.e)
            )
        ),
        SimpleStep(StepKind.COOLDOWN, StepIntensity.E, distanceM = jsRound(w.cooldownM * easyFactor), paceRange = p.e)
    )
    val base = WorkoutSuggestion(
        type = WorkoutType.THRESHOLD,
        label = IntensityLabel.T,
        title = if (reps == w.reps && easyFactor == 1.0) w.title else "${w.title.substringBefore(':')}: ${describeSteps(steps)}",
        description = describeSteps(steps),
        date = date?.takeIf { it.isNotEmpty() },
        targetPaceSecPerKm = p.t.fastSecPerKm,
        targetHrZone = 4,
        rationale = "Last quality session before the race: a short dose of threshold keeps you sharp without adding fatigue.",
        vdot = p.vdot,
        thresholdSpeedMps = thresholdSpeedFromVdot(p.vdot),
        source = source
    )
    val out = withSteps(base, steps)
    return out.copy(targetTss = jsRound(0.88 * 0.88 * ((out.targetDurationSec ?: 0.0) / 3600) * 100))
}

/** Inputs for [goalRaceSession]. Mirrors taper.ts#GoalRaceOptions. */
@Serializable
data class GoalRaceOptions(
    val distanceM: Double,
    val goalTimeSec: Double? = null,
    val vdot: Double,
    val date: String? = null,
    val name: String? = null,
    val marathon: Boolean? = null
)

/** Race day at goal pace, or at the VDOT-predicted pace. Mirrors taper.ts#goalRaceSession. */
fun goalRaceSession(o: GoalRaceOptions): WorkoutSuggestion {
    val goalTime = o.goalTimeSec?.takeIf { it > 0 }
    val byGoal = goalTime != null
    val timeSec = goalTime ?: predictRaceTimeSec(o.vdot, o.distanceM)
    val speed = o.distanceM / timeSec
    val pace = if (byGoal) "your goal pace" else "your predicted pace"
    val s = makeSession(
        WorkoutType.RACE,
        timeSec / 60,
        speed,
        date = o.date?.takeIf { it.isNotEmpty() },
        description = "Race day: ${o.name ?: "goal race"}. Warm up well, start controlled and run $pace.",
        rationale = if (byGoal) {
            "Race day: the taper has you fresh, so run the goal pace you trained for."
        } else {
            "Race day: the taper has you fresh; the pace is the one your current VDOT predicts."
        }
    )
    return s.copy(
        label = if (o.marathon == true) IntensityLabel.M else null,
        targetDistanceM = jsRound(o.distanceM),
        vdot = min(85.0, max(20.0, o.vdot)),
        thresholdSpeedMps = thresholdSpeedFromVdot(o.vdot)
    )
}

/** One measured taper week. Mirrors taper.ts#TaperSummaryWeek. */
@Serializable
data class TaperSummaryWeek(val weekNumber: Int, val taperDays: Int, val volumeKm: Double, val cut: Double, val runs: Int)

/** A measured taper. Mirrors taper.ts#TaperSummary. */
@Serializable
data class TaperSummary(
    val distance: TaperDistance,
    val lengthDays: Int,
    val referenceKm: Double,
    val preTaperKm: Double? = null,
    val normalRuns: Int,
    val weeks: List<TaperSummaryWeek>,
    val meanCut: Double
)

private fun isDeload(w: PlanWeek) = w.phase == PlanPhase.RECOVERY || w.phase == PlanPhase.TAPER

private fun referenceWeeks(sorted: List<PlanWeek>, end: Int): List<PlanWeek> {
    val out = mutableListOf<PlanWeek>()
    var i = end - 1
    while (i >= 0 && out.size < TAPER_REFERENCE_WEEKS) {
        if (!isDeload(sorted[i])) out.add(sorted[i])
        i--
    }
    return out
}

/** Options for [taperSummaryOf]. Mirrors taper.ts#TaperSummaryOptions. */
@Serializable
data class TaperSummaryOptions(
    val distance: RaceDistanceOrMetres,
    val blockWeeks: Int,
    val referenceKm: Double? = null,
    val normalRuns: Int? = null
)

/** Measures a plan's taper (the trailing taper weeks against the reference). Mirrors taper.ts#taperSummaryOf. */
fun taperSummaryOf(weeks: List<PlanWeek>, o: TaperSummaryOptions): TaperSummary {
    val sorted = weeks.sortedBy { it.weekNumber }
    var start = sorted.size
    while (start > 0 && sorted[start - 1].phase == PlanPhase.TAPER) start--
    val taper = sorted.subList(start, sorted.size)
    val expected = taperLengthDays(o.distance, o.blockWeeks)
    val lengthDays = if (taper.size == taperWeekCount(expected)) expected else max(0, taper.size * 7)
    val refs = referenceWeeks(sorted, start)
    val pre = if (start > 0) sorted[start - 1] else null
    val referenceKm = o.referenceKm ?: when {
        refs.isNotEmpty() -> refs.sumOf(::weekVolumeKm) / refs.size
        pre != null -> weekVolumeKm(pre)
        taper.isNotEmpty() -> weekVolumeKm(taper[0])
        else -> 0.0
    }
    val normalRuns = o.normalRuns ?: when {
        refs.isNotEmpty() -> refs.maxOf(::weekRuns)
        pre != null -> weekRuns(pre)
        else -> 0
    }
    val out = taper.mapIndexed { i, w ->
        val volumeKm = weekVolumeKm(w)
        TaperSummaryWeek(
            weekNumber = w.weekNumber,
            taperDays = if (i == 0) lengthDays - 7 * (taper.size - 1) else 7,
            volumeKm = volumeKm,
            cut = if (referenceKm > 0) 1 - volumeKm / referenceKm else 0.0,
            runs = weekRuns(w)
        )
    }
    val removed = out.sumOf { referenceKm - it.volumeKm }
    val meanCut = if (referenceKm > 0 && lengthDays > 0) removed / (referenceKm * lengthDays / 7) else 0.0
    return TaperSummary(
        distance = taperDistanceClass(o.distance),
        lengthDays = lengthDays,
        referenceKm = referenceKm,
        preTaperKm = pre?.let(::weekVolumeKm),
        normalRuns = normalRuns,
        weeks = out,
        meanCut = meanCut
    )
}

/** Options for [applyTaper]. Mirrors taper.ts#ApplyTaperOptions. */
@Serializable
data class ApplyTaperOptions(
    val distance: RaceDistanceOrMetres,
    val blockWeeks: Int,
    val distanceM: Double? = null,
    val importance: RaceImportance? = null,
    val vdot: Double? = null,
    val goalTimeSec: Double? = null,
    val raceName: String? = null,
    /** Plan days (1 ... 7) the athlete cannot run; race day (7) is always the race. */
    val unavailableDays: List<Int>? = null
)

/** Mirrors taper.ts#TaperResult. */
@Serializable
data class TaperResult(val weeks: List<PlanWeek>, val summary: TaperSummary, val raceWeek: RaceWeek)

private fun planVdot(weeks: List<PlanWeek>): Double {
    for (w in weeks) for (d in w.days) for (s in d.sessions) if (s.vdot != null && s.vdot > 0) return s.vdot
    for (w in weeks) {
        for (d in w.days) {
            for (s in d.sessions) {
                if (isRunSession(s) && (s.targetPaceSecPerKm != null || s.thresholdSpeedMps != null)) return vdotAt(thresholdFromSession(s))
            }
        }
    }
    return vdotAt(DEFAULT_THRESHOLD_MPS)
}

private fun dateOf(week: PlanWeek, day: Int): String? {
    week.days.find { it.day == day }?.date?.takeIf { it.isNotEmpty() }?.let { return it }
    val any = week.days.find { !it.date.isNullOrEmpty() } ?: return null
    return DateKeys.addDays(any.date!!, day - any.day)
}

private fun normalLong(weeks: List<PlanWeek>): WorkoutSuggestion? {
    var best: WorkoutSuggestion? = null
    for (w in weeks) for (d in w.days) for (s in d.sessions) if (isLongRun(s) && dist(s) > (best?.let(::dist) ?: 0.0)) best = s
    return best
}

private class RaceWeekCtx(
    val vdot: Double,
    val threshold: Double,
    val normalRuns: Int,
    val normalLong: WorkoutSuggestion?,
    val race: WorkoutSuggestion,
    /** Longest easy run (s) by days out; the Q then shrinks with the week. */
    val easyMaxSec: ((Int) -> Double)? = null
)

@Suppress("CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements") // mirrors buildRaceWeek
private fun buildRaceWeek(week: PlanWeek, rw: RaceWeek, targetKm: Double, ctx: RaceWeekCtx): PlanWeek {
    val entries = rw.days.filter { it.daysOut <= 6 }
    val runEntries = entries.filter { it.kind != RaceWeekDayKind.REST && it.kind != RaceWeekDayKind.RACE }
    val allowed = max(RACE_WEEK_MIN_RUNS, ctx.normalRuns)
    val dropped = mutableSetOf<Int>()
    val byWeight = runEntries.filter { it.kind == RaceWeekDayKind.E }
        .sortedWith(compareBy<RaceWeekDay> { it.minutes ?: 0.0 }.thenBy { it.daysOut })
    val dropOrder = byWeight + runEntries.filter { it.kind == RaceWeekDayKind.L } + runEntries.filter { it.kind == RaceWeekDayKind.Q }
    for (e in dropOrder) {
        if (runEntries.size - dropped.size <= allowed) break
        dropped.add(e.daysOut)
    }

    val targetM = targetKm * 1000
    val sessions = mutableMapOf<Int, WorkoutSuggestion>()
    var fixedM = 0.0
    var fixedSec = 0.0
    val qEntry = entries.find { it.kind == RaceWeekDayKind.Q && it.daysOut !in dropped }
    val workout = qEntry?.workout
    var reps = workout?.reps ?: 0
    var qEasy = 1.0
    if (qEntry != null && workout != null) {
        val date = dateOf(week, 7 - qEntry.daysOut)
        var q = raceWeekQ(workout, reps, ctx.vdot, date, qEntry.source)
        val cap = RACE_WEEK_Q_MAX_SHARE * targetM
        while (reps > 1 && dist(q) > cap) {
            reps--
            q = raceWeekQ(workout, reps, ctx.vdot, date, qEntry.source)
        }
        val easyM = workout.warmupM + workout.cooldownM
        if (dist(q) > cap && easyM > 0) {
            qEasy = max(RACE_WEEK_Q_MIN_EASY_FRACTION, (cap - (dist(q) - easyM)) / easyM)
            q = raceWeekQ(workout, reps, ctx.vdot, date, qEntry.source, qEasy)
        }
        sessions[qEntry.daysOut] = q
        fixedM += dist(q)
        fixedSec += dur(q)
    }

    val flexDays = mutableListOf<Int>()
    val flex = mutableListOf<Flex>()
    val flexSessions = mutableListOf<WorkoutSuggestion>()
    for (e in entries) {
        if (e.daysOut in dropped) continue
        val date = dateOf(week, 7 - e.daysOut)
        var s: WorkoutSuggestion? = null
        var maxFactor = Double.POSITIVE_INFINITY
        var minFactor: Double? = null
        val long = ctx.normalLong
        if (e.kind == RaceWeekDayKind.E) {
            s = makeSession(
                WorkoutType.EASY,
                e.minutes ?: 0.0,
                ctx.threshold,
                date = date,
                rationale = "Race week (${e.source}): easy running keeps you loose while the taper does its work.",
                vdot = ctx.vdot
            )
            if (rw.eMinutesAreMaxima) maxFactor = 1.0
            if (ctx.easyMaxSec != null && dur(s) > 0) maxFactor = min(maxFactor, ctx.easyMaxSec.invoke(e.daysOut) / dur(s))
        } else if (e.kind == RaceWeekDayKind.L && long != null && dur(long) > 0) {
            val minutes = dur(long) / 60 * (e.longFraction ?: 1.0)
            s = carryPaceAnchors(
                long,
                makeSession(
                    WorkoutType.LONG,
                    minutes,
                    thresholdFromSession(long),
                    date = date,
                    rationale = "Race week (${e.source}): two-thirds of your normal long run keeps endurance without fatigue.",
                    vdot = long.vdot
                )
            )
            maxFactor = 1.0
            minFactor = 1.0
        }
        if (s == null) continue
        flexDays.add(e.daysOut)
        flexSessions.add(s)
        flex.add(Flex(dist(s), dur(s), maxFactor, minFactor ?: minFactorOf(s)))
    }
    fun solve() = if (ctx.easyMaxSec != null) {
        shrinkFactors(targetM - fixedM, flex, fixedSec)
    } else {
        solveFactors(targetM - fixedM, flex, fixedSec)
    }
    var factors = solve()
    if (ctx.easyMaxSec != null && qEntry != null && workout != null) {
        // The runs cannot grow around the Q, so the Q shrinks to its share of them.
        fun total(f: (Flex) -> Double) = flex.foldIndexed(0.0) { i, a, x -> a + f(x) * factors[i] }
        fun fits() = fixedM <= RACE_WEEK_Q_MAX_SHARE * (fixedM + total { it.distM }) &&
            fixedSec <= TAPER_FIXED_SHARE_MAX * (fixedSec + total { it.durSec })
        while (!fits() && (reps > 1 || qEasy > RACE_WEEK_Q_MIN_EASY_FRACTION)) {
            if (reps > 1) reps-- else qEasy = max(RACE_WEEK_Q_MIN_EASY_FRACTION, qEasy - 0.05)
            val q = raceWeekQ(workout, reps, ctx.vdot, dateOf(week, 7 - qEntry.daysOut), qEntry.source, qEasy)
            sessions[qEntry.daysOut] = q
            fixedM = dist(q)
            fixedSec = dur(q)
            factors = solve()
        }
    } else {
        balanceAroundFixed(factors, flex, fixedSec, fixedSec)
    }
    flexDays.forEachIndexed { i, daysOut -> sessions[daysOut] = scaleFlexible(flexSessions[i], factors[i]) }

    val days = (1..7).map { day ->
        val daysOut = 7 - day
        val date = dateOf(week, day)
        val s = if (daysOut == 0) {
            if (date != null) ctx.race.copy(date = date) else ctx.race
        } else {
            sessions[daysOut]
                ?: makeSession(WorkoutType.REST, 0.0, ctx.threshold, date = date, rationale = "Race week: a day off so you arrive fresh.")
        }
        PlanDay(day, date, listOf(s))
    }
    return taperWithTotals(week.copy(days = days))
}

/**
 * The race week [rw], changed around the days the athlete cannot run: no easy run is longer than on its day in the
 * [full] race week, so the week shrinks; only below [minKm] do free rest days take a run and then all runs grow.
 * Mirrors taper.ts#buildShrunkRaceWeek.
 */
@Suppress("LongParameterList") // mirrors the TS function
private fun buildShrunkRaceWeek(
    week: PlanWeek,
    full: RaceWeek,
    rw: RaceWeek,
    targetKm: Double,
    minKm: Double,
    ctx: RaceWeekCtx
): PlanWeek {
    val secs = buildRaceWeek(week, full, targetKm, ctx).days
        .flatMap { d -> d.sessions.filter { it.type == WorkoutType.EASY }.map { 7 - d.day to dur(it) } }
        .toMap()
    val least = secs.values.minOrNull() ?: Double.POSITIVE_INFINITY
    val minutes = full.days.filter { it.kind == RaceWeekDayKind.E }.minOf { it.minutes ?: 0.0 }
    val filled = rw.copy(
        days = rw.days.map {
            val free = it.kind == RaceWeekDayKind.REST && it.source != DAY_OFF
            if (free) RaceWeekDay(it.daysOut, RaceWeekDayKind.E, minutes = minutes, source = ENG) else it
        }
    )
    val restLeft = filled.days.any { it.daysOut <= 6 && it.kind == RaceWeekDayKind.REST }

    // Step 0 is the week as it is, step 1 adds the runs, the others lift them all.
    fun build(step: Int): PlanWeek {
        val lift = max(0, step - 1)
        val cap = { daysOut: Int ->
            if (daysOut == 1) {
                val sec = secs[1] ?: min(least, RACE_EVE_RUN_MIN * 60)
                max(sec, min(RACE_EVE_RUN_MAX_MIN * 60, sec * (1 + lift / 20.0)))
            } else {
                (secs[daysOut] ?: least) * (1 + lift / 10.0)
            }
        }
        val days = if (step > 0 && restLeft) filled else rw
        return capToDaniels(
            buildRaceWeek(week, days, targetKm, RaceWeekCtx(ctx.vdot, ctx.threshold, ctx.normalRuns, ctx.normalLong, ctx.race, cap))
        )
    }
    var out = build(0)
    var step = 1
    while (step <= RACE_WEEK_LIFT_STEPS && weekVolumeKm(out) < minKm) out = build(step++)
    return out
}

/**
 * Applies the taper to the end of a training block (the last week is race week): progressive per-week cuts against
 * the reference volume, quality kept at pace with 40-60% less work, the Daniels race week with the goal race on day
 * 7. Mirrors taper.ts#applyTaper.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod") // mirrors applyTaper step for step
fun applyTaper(weeks: List<PlanWeek>, o: ApplyTaperOptions): TaperResult {
    checkBlockWeeks(o.blockWeeks)
    require(weeks.isNotEmpty()) { "applyTaper: no weeks" }
    val importance = o.importance ?: RaceImportance.GOAL
    val isCustom = o.distance == RaceDistanceOrMetres.Named(RaceDistance.CUSTOM)
    val cls = taperDistanceClass(if (isCustom && o.distanceM != null) RaceDistanceOrMetres.Metres(o.distanceM) else o.distance)
    val distanceM = when (val d = o.distance) {
        is RaceDistanceOrMetres.Metres -> d.metres
        is RaceDistanceOrMetres.Named -> o.distanceM ?: resolveRaceDistanceM(RaceGoal(distance = d.distance))
    }
    var sorted = weeks.sortedBy { it.weekNumber }
    val vdot = o.vdot ?: planVdot(sorted)
    val threshold = thresholdSpeedFromVdot(min(85.0, max(20.0, vdot)))

    val shortRace = cls == TaperDistance.FIVE_K || cls == TaperDistance.TEN_K
    val longCap = if (shortRace && importance == RaceImportance.GOAL) SHORT_RACE_LONG_RUN_CAP_MIN else null
    if (longCap != null) {
        val size = sorted.size
        sorted = sorted.mapIndexed { i, w -> if (i >= size - SHORT_RACE_LONG_RUN_CAP_WEEKS) capLongRuns(w, longCap) else w }
    }

    val cuts = taperWeekCuts(taperLengthDays(cls, o.blockWeeks))
    val n = min(cuts.size, sorted.size)
    val used = cuts.subList(cuts.size - n, cuts.size).toMutableList()
    val start = sorted.size - n
    if (n < cuts.size) used[0] = used[0].copy(taperDays = 7, weekCut = used[0].cut)

    val refs = referenceWeeks(sorted, start)
    val pre = if (start > 0) sorted[start - 1] else null
    val referenceKm = when {
        refs.isNotEmpty() -> refs.sumOf(::weekVolumeKm) / refs.size
        pre != null -> weekVolumeKm(pre)
        else -> weekVolumeKm(sorted[start])
    }
    val refRuns = when {
        refs.isNotEmpty() -> refs
        pre != null -> listOf(pre)
        else -> listOf(sorted[start])
    }
    val normalRuns = refRuns.maxOf(::weekRuns)
    val longRef = normalLong(if (refs.isNotEmpty()) refs else sorted.subList(0, start + 1))

    val fullRw = raceWeek(named(cls.race), importance)
    var rw = raceWeekAround(fullRw, o.unavailableDays ?: emptyList())
    val race = goalRaceSession(
        GoalRaceOptions(
            distanceM = distanceM,
            goalTimeSec = o.goalTimeSec,
            vdot = vdot,
            name = o.raceName,
            marathon = cls == TaperDistance.MARATHON
        )
    )

    val out = sorted.subList(0, start).toMutableList()
    var prevKm = pre?.let(::weekVolumeKm) ?: Double.POSITIVE_INFINITY
    val minus7 = rw.days.find { it.daysOut == 7 }
    for (k in 0 until n) {
        var week = sorted[start + k]
        val c = used[k]
        val targetKm = min(referenceKm * (1 - c.weekCut), prevKm * (1 - TAPER_MIN_STEP_CUT))
        var built: PlanWeek
        if (k == n - 1) {
            val ctx = RaceWeekCtx(vdot, threshold, normalRuns, longRef, race)
            // The least that keeps the whole taper's mean cut inside the guardrail.
            val cutBefore = out.drop(start).fold(0.0) { a, w -> a + (referenceKm - weekVolumeKm(w)) }
            val leastKm = referenceKm * (1 - RACE_WEEK_MAX_CUT * used.sumOf { it.taperDays } / 7) + cutBefore
            val minKm = min(targetKm, max(leastKm, referenceKm * (1 - RACE_WEEK_MAX_CUT)))
            val changed = rw.days.map { it.kind } != fullRw.days.map { it.kind }
            built = if (changed) {
                buildShrunkRaceWeek(week, fullRw, rw, targetKm, minKm, ctx)
            } else {
                capToDaniels(buildRaceWeek(week, rw, targetKm, ctx))
            }
            if (changed && weekVolumeKm(built) < min(targetKm, leastKm)) {
                // Three runs, a short one the day before the race among them, cannot hold it: one more.
                val runs = RACE_WEEK_MIN_RUNS + 1
                rw = raceWeekAround(fullRw, o.unavailableDays ?: emptyList(), runs)
                val more = RaceWeekCtx(vdot, threshold, max(normalRuns, runs), longRef, race)
                built = buildShrunkRaceWeek(week, fullRw, rw, targetKm, minKm, more)
            }
            val pct = jsString(jsRound((1 - weekVolumeKm(built) / referenceKm) * 100))
            built = built.copy(
                phase = PlanPhase.TAPER,
                focus = "Race week: ${raceWeekQText(rw)}; volume $pct% below normal (race excluded).${raceWeekDaysOffText(rw)}"
            )
        } else {
            val cap = minus7?.minutes
            if (k == n - 2 && cap != null) {
                val minus7Rationale = "Race week −7 (${minus7.source}): easy running, at most ${jsString(cap)} min."
                week = week.copy(
                    days = week.days.map { d ->
                        if (d.day != 7) {
                            d
                        } else {
                            d.copy(
                                sessions = d.sessions.map { s ->
                                    if (!isRunSession(s)) {
                                        s
                                    } else {
                                        carryPaceAnchors(
                                            s,
                                            makeSession(
                                                WorkoutType.EASY,
                                                min(dur(s) / 60, cap),
                                                thresholdFromSession(s),
                                                date = s.date?.takeIf { it.isNotEmpty() },
                                                rationale = minus7Rationale,
                                                vdot = s.vdot
                                            )
                                        )
                                    }
                                }
                            )
                        }
                    }
                )
            }
            val q = min(TAPER_QUALITY_CUT_MAX, max(TAPER_QUALITY_CUT_MIN, c.cut))
            built = capToDaniels(taperWeek(week, targetKm, q, c.taperDays, longCap))
            val pct = jsString(jsRound((1 - weekVolumeKm(built) / referenceKm) * 100))
            built = built.copy(
                phase = PlanPhase.TAPER,
                focus = "Taper week ${k + 1} of $n: volume $pct% below normal, same paces, quality work cut ${jsString(jsRound(q * 100))}%."
            )
        }
        out.add(built)
        prevKm = weekVolumeKm(built)
    }

    val summary = taperSummaryOf(out, TaperSummaryOptions(named(cls.race), o.blockWeeks, referenceKm, normalRuns))
    return TaperResult(out, summary, rw)
}

/** Engineering default: a taper's mean cut below this is no taper. */
const val TAPER_GUARDRAIL_MIN_MEAN_CUT = 0.3

/** Engineering default: a mean cut above this detrains. */
const val TAPER_GUARDRAIL_MAX_MEAN_CUT = 0.7

private fun pct(x: Double) = "${jsString(jsRound(x * 100))}%"

/**
 * Checks a measured taper: mean cut within 30-70%, at most 21 days, every week strictly below the one before.
 * Mirrors guardrail-taper.ts#validateTaper.
 */
fun validateTaper(t: TaperSummary): List<GuardrailViolation> {
    val out = mutableListOf<GuardrailViolation>()
    if (t.weeks.isEmpty()) return out
    if (t.meanCut < TAPER_GUARDRAIL_MIN_MEAN_CUT || t.meanCut > TAPER_GUARDRAIL_MAX_MEAN_CUT) {
        out.add(
            GuardrailViolation(
                rule = "daniels.taper_cut",
                severity = "error",
                message = "The taper cuts volume ${pct(t.meanCut)} on average; keep it between ${pct(TAPER_GUARDRAIL_MIN_MEAN_CUT)} " +
                    "and ${pct(TAPER_GUARDRAIL_MAX_MEAN_CUT)} (41–60% is best)."
            )
        )
    }
    if (t.lengthDays > TAPER_MAX_DAYS) {
        out.add(
            GuardrailViolation(
                rule = "daniels.taper_length",
                severity = "error",
                message = "The taper lasts ${t.lengthDays} days; it should be at most $TAPER_MAX_DAYS."
            )
        )
    }
    var prev = t.preTaperKm
    for (w in t.weeks) {
        if (prev != null && w.volumeKm >= prev) {
            out.add(
                GuardrailViolation(
                    rule = "daniels.taper_shape",
                    severity = "error",
                    weekNumber = w.weekNumber,
                    message = "Taper week ${w.weekNumber} (${toFixedString(w.volumeKm, 1)} km) is not below the week " +
                        "before it (${toFixedString(prev, 1)} km); a taper only steps down."
                )
            )
        }
        prev = w.volumeKm
    }
    return out
}

/** [validateTaper] for a whole plan; an all-taper plan only checks its length. Mirrors guardrail-taper.ts#validateDanielsTaper. */
fun validateDanielsTaper(plan: TrainingPlan): List<GuardrailViolation> {
    val distance = if (plan.goal.distance == RaceDistance.CUSTOM) {
        RaceDistanceOrMetres.Metres(resolveRaceDistanceM(plan.goal))
    } else {
        named(plan.goal.distance)
    }
    if (plan.weeks.isEmpty()) return emptyList()
    val summary = taperSummaryOf(plan.weeks, TaperSummaryOptions(distance, plan.weeks.size))
    val violations = validateTaper(summary)
    return if (summary.preTaperKm == null) violations.filter { it.rule == "daniels.taper_length" } else violations
}
