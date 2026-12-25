package org.stride.core.science.fuel

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.clamp
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsRoundLong
import org.stride.core.science.util.toFixed

/*
 * Carbohydrate during long runs and the race, gut training and drinking. Mirrors
 * packages/core/src/science/fuelling.ts, pinned by fuelling.json. Sources, evidence strength and limits:
 * docs/evidence/fuelling.md. General information, not medical advice: no fluid target, no sodium, caffeine or
 * supplement dose, and body weight is only used to measure sweat loss.
 */

/** The hard clamp on every rate here, g/h (the top of both guidelines). */
const val FUEL_MAX_G_PER_HOUR = 90

/** Above this rate mixed sources (glucose with fructose) are needed (Jeukendrup 2014). */
const val FUEL_SINGLE_SOURCE_MAX_G_PER_HOUR = 60

/** ACSM/AND/DC 2016, Table 2: no carbohydrate needed below this. */
const val FUEL_NONE_BELOW_MIN = 45

/** Table 2: "small amounts" up to here; the lower band is kept where its rows overlap. */
const val FUEL_SMALL_BELOW_MIN = 75

/** Table 2: 30-60 g/h up to here, up to 90 g/h beyond. */
const val FUEL_MODERATE_MAX_MIN = 150

/** Engineering default: the first practice rate. */
const val GUT_START_G_PER_HOUR = 30

/** Engineering default: a step up or down. */
const val GUT_STEP_G_PER_HOUR = 10

/** Engineering default: at least this many days between two steps up. */
const val GUT_STEP_MIN_DAYS = 7

/** Engineering default: no step up this close to the race. */
const val GUT_LAST_STEP_DAYS_BEFORE_RACE = 7

/** Engineering default: runs this long carry practice, and only they prove a rate is tolerated. */
const val GUT_MIN_RUN_MIN = FUEL_SMALL_BELOW_MIN

/** Logged rates are rounded down to this many g/h. */
const val GUT_RATE_ROUND_G = 5

const val FUEL_PRODUCT_MIN_CARBS_G = 1.0
const val FUEL_PRODUCT_MAX_CARBS_G = 120.0

/** Engineering default: intakes are about this far apart or more. */
const val FUEL_MIN_INTERVAL_MIN = 15

/** Engineering default: intake times are rounded to this. */
const val FUEL_TIME_ROUND_MIN = 5

private const val EPS = 1e-9
private const val MINUTES_PER_HOUR = 60.0
private const val DISTANCE_ROUND_M = 100.0
private const val GRAMS_PER_KG = 1000
private const val SWEAT_ROUND_ML = 10

@Serializable
enum class CarbBand {
    @SerialName("none")
    NONE,

    @SerialName("small")
    SMALL,

    @SerialName("moderate")
    MODERATE,

    @SerialName("high")
    HIGH
}

@Serializable
data class CarbRange(
    val band: CarbBand,
    val lowGPerHour: Int,
    val highGPerHour: Int,
    /** The top of the range needs a glucose and fructose mix. */
    val needsMixedSources: Boolean
)

private fun checkNonNegative(x: Double, what: String) = require(x.isFinite() && x >= 0) { "$what must be a non-negative number." }

/** The carbohydrate range for an effort of [durationMin] minutes. Mirrors fuelling.ts#carbRange. */
fun carbRange(durationMin: Double): CarbRange {
    checkNonNegative(durationMin, "Duration")
    return when {
        durationMin < FUEL_NONE_BELOW_MIN -> CarbRange(CarbBand.NONE, 0, 0, false)
        durationMin < FUEL_SMALL_BELOW_MIN -> CarbRange(CarbBand.SMALL, 0, 30, false)
        durationMin <= FUEL_MODERATE_MAX_MIN -> CarbRange(CarbBand.MODERATE, 30, 60, false)
        else -> CarbRange(CarbBand.HIGH, 60, FUEL_MAX_G_PER_HOUR, true)
    }
}

/** [OK], or why fuel numbers are hidden and the runner is pointed to a professional. */
@Serializable
enum class FuelVisibility {
    @SerialName("ok")
    OK,

    @SerialName("health_flag")
    HEALTH_FLAG,

    @SerialName("stop")
    STOP
}

/** Mirrors fuelling.ts#fuelVisibility. [halted]: a STOP red flag is active. */
fun fuelVisibility(hasHealthFlags: Boolean, halted: Boolean): FuelVisibility = when {
    halted -> FuelVisibility.STOP
    hasHealthFlags -> FuelVisibility.HEALTH_FLAG
    else -> FuelVisibility.OK
}

/** How the stomach felt on a fuelled run. [wire] is the stored value. */
@Serializable
enum class StomachComfort(val wire: String) {
    @SerialName("good")
    GOOD("good"),

    @SerialName("mild")
    MILD("mild"),

    @SerialName("bad")
    BAD("bad")
}

/** One logged fuelled run; [takenG] is the carbohydrate taken over the whole run. */
@Serializable
data class FuelPractice(val date: String, val durationMin: Double, val takenG: Double, val comfort: StomachComfort)

/** A run still to come that can carry fuel practice. */
@Serializable
data class FuelRun(val key: String, val date: String, val durationMin: Double)

@Serializable
enum class GutChange {
    @SerialName("start")
    START,

    @SerialName("up")
    UP,

    @SerialName("hold")
    HOLD,

    @SerialName("down")
    DOWN
}

@Serializable
data class GutStep(
    val key: String,
    val date: String,
    val durationMin: Double,
    val gPerHour: Double,
    /** Grams for the whole run, rounded down. */
    val totalG: Int,
    val change: GutChange
)

@Serializable
data class GutTrainingPlan(
    val goalGPerHour: Double,
    /** The highest rate logged as comfortable and not taken back by a later bad run; null before any. */
    val toleratedGPerHour: Double? = null,
    /** One entry per remaining practice run. After the first they assume the run before went well. */
    val steps: List<GutStep>
)

@Serializable
data class GutTrainingParams(
    val runs: List<FuelRun>,
    /** The race rate worked toward, clamped to 0-90 g/h. */
    val goalGPerHour: Double,
    val logs: List<FuelPractice>,
    val asOf: String,
    val raceDate: String? = null
)

private fun gramsFor(gPerHour: Double, durationMin: Double): Int = floor(gPerHour * durationMin / MINUTES_PER_HOUR + EPS).toInt()

/** A run's logged rate, rounded down to 5 g/h and clamped to 90 g/h. Mirrors fuelling.ts#practiceRate. */
fun practiceRate(takenG: Double, durationMin: Double): Double {
    if (!(durationMin > 0) || !(takenG > 0)) return 0.0
    val rate = takenG / (durationMin / MINUTES_PER_HOUR)
    return min(FUEL_MAX_G_PER_HOUR.toDouble(), floor(rate / GUT_RATE_ROUND_G + EPS) * GUT_RATE_ROUND_G)
}

private data class GutState(val current: Double, val tolerated: Double?, val last: FuelPractice?)

private fun GutState.after(log: FuelPractice): GutState {
    val rate = practiceRate(log.takenG, log.durationMin)
    return when (log.comfort) {
        StomachComfort.GOOD -> max(tolerated ?: 0.0, rate).let { GutState(it, it, log) }

        StomachComfort.MILD -> GutState(min(current, rate), tolerated, log)

        StomachComfort.BAD -> {
            val next = max(0.0, min(current, rate) - GUT_STEP_G_PER_HOUR)
            GutState(next, tolerated?.let { min(it, next) }, log)
        }
    }
}

private fun gutState(logs: List<FuelPractice>, asOf: String): GutState {
    val day = DateKeys.toDateKey(asOf)
    return logs
        .map { it.copy(date = DateKeys.toDateKey(it.date)) }
        .filter { it.date <= day && it.takenG > 0 && it.durationMin > 0 }
        // A short comfortable run proves nothing (one gel in 30 min reads as 50 g/h); trouble always counts.
        .filter { it.comfort != StomachComfort.GOOD || it.durationMin >= GUT_MIN_RUN_MIN }
        .sortedBy { it.date }
        .fold(GutState(GUT_START_G_PER_HOUR.toDouble(), null, null)) { state, log -> state.after(log) }
}

/** The highest rate the log shows as tolerated, g/h; null before a comfortable practice run. Mirrors fuelling.ts. */
fun toleratedGPerHour(logs: List<FuelPractice>, asOf: String): Double? = gutState(logs, asOf).tolerated

/**
 * The most practice allows now, g/h: the starting rate before any practice run, less after one that upset the stomach,
 * also when none was comfortable yet. Mirrors fuelling.ts#practiceLimitGPerHour.
 */
fun practiceLimitGPerHour(logs: List<FuelPractice>, asOf: String): Double = gutState(logs, asOf).current

/**
 * Practice rates for the remaining long runs: start at 30 g/h, up 10 g/h at most once a week after a comfortable run,
 * hold after mild discomfort, back 10 g/h after a bad one, never above the goal, and no step up in the last week
 * before the race. Only the first step is certain; log each run and rebuild. Mirrors fuelling.ts#gutTrainingPlan.
 */
fun gutTrainingPlan(p: GutTrainingParams): GutTrainingPlan {
    checkNonNegative(p.goalGPerHour, "Goal")
    val goal = min(p.goalGPerHour, FUEL_MAX_G_PER_HOUR.toDouble())
    val today = DateKeys.toDateKey(p.asOf)
    val raceDate = p.raceDate?.let(DateKeys::toDateKey)
    val lastStepUp = raceDate?.let { DateKeys.addDays(it, -GUT_LAST_STEP_DAYS_BEFORE_RACE) }
    val state = gutState(p.logs, today)
    var rate = min(state.current, goal)
    var changedOn = state.last?.date
    var canStepUp = state.last?.comfort == StomachComfort.GOOD
    val runs = p.runs
        .map { it.copy(date = DateKeys.toDateKey(it.date)) }
        .filter { it.durationMin >= GUT_MIN_RUN_MIN && it.date >= today }
        .filter { raceDate == null || it.date < raceDate }
        .sortedBy { it.date }
    val steps = runs.mapIndexed { i, run ->
        var change = when {
            i == 0 && state.last == null -> GutChange.START
            i == 0 && state.last?.comfort == StomachComfort.BAD -> GutChange.DOWN
            else -> GutChange.HOLD
        }
        val spaced = changedOn?.let { DateKeys.daysBetween(it, run.date) >= GUT_STEP_MIN_DAYS } ?: true
        val early = lastStepUp == null || run.date <= lastStepUp
        val mayStepUp = canStepUp && spaced && early
        if (mayStepUp && rate < goal) {
            rate = min(goal, rate + GUT_STEP_G_PER_HOUR)
            change = GutChange.UP
        }
        if (change != GutChange.HOLD) changedOn = run.date
        canStepUp = true
        GutStep(run.key, run.date, run.durationMin, rate, gramsFor(rate, run.durationMin), change)
    }
    return GutTrainingPlan(goal, state.tolerated, steps)
}

@Serializable
data class RaceFuelParams(
    val raceDurationMin: Double,
    val chosenGPerHour: Double? = null,
    val toleratedGPerHour: Double? = null,
    /** [practiceLimitGPerHour]: the race rate never goes above it. */
    val practiceLimitGPerHour: Double? = null
)

@Serializable
data class RaceFuel(
    val range: CarbRange,
    /** What practice works toward: the runner's choice inside the range, else the low end. */
    val goalGPerHour: Double,
    /** What to take on the day: never above the goal or what practice showed is tolerated. */
    val raceGPerHour: Double,
    /** False with no comfortable practice run yet: the race rate is then at most the starting rate. */
    val practised: Boolean,
    /** Practice has not reached the goal, so the race rate is lower. */
    val limitedByPractice: Boolean
)

/** The race's carbohydrate rate: "nothing new on race day" as a clamp. Mirrors fuelling.ts#raceFuel. */
fun raceFuel(p: RaceFuelParams): RaceFuel {
    val range = carbRange(p.raceDurationMin)
    p.chosenGPerHour?.let { checkNonNegative(it, "Chosen rate") }
    val goal = clamp(p.chosenGPerHour ?: range.lowGPerHour.toDouble(), 0.0, range.highGPerHour.toDouble())
    val practised = p.toleratedGPerHour ?: GUT_START_G_PER_HOUR.toDouble()
    val race = minOf(goal, practised, p.practiceLimitGPerHour ?: practised)
    return RaceFuel(range, goal, race, practised = p.toleratedGPerHour != null, limitedByPractice = race < goal)
}

/** The runner's own gel, drink or food: grams of carbohydrate in one serving, from its label. */
@Serializable
data class FuelProduct(val id: String, val name: String, val carbsG: Double) {
    /** Can this product be saved and scheduled? Mirrors fuelling.ts#isValidFuelProduct. */
    val isValid: Boolean get() = name.isNotBlank() && carbsG >= FUEL_PRODUCT_MIN_CARBS_G && carbsG <= FUEL_PRODUCT_MAX_CARBS_G
}

@Serializable
data class FuelIntake(
    /** Minutes from the start. */
    val atMin: Int,
    /** Where that is at an even pace, to 100 m; only with a distance. */
    val atDistanceM: Double? = null,
    val productId: String,
    val name: String,
    val servings: Int,
    val carbsG: Double,
    /** Grams taken so far, this intake included. */
    val totalG: Double
)

@Serializable
data class FuelSchedule(
    val targetG: Int,
    val plannedG: Double,
    /** [plannedG] as a rate, 1 decimal; never above the target rate. */
    val plannedGPerHour: Double,
    val intakes: List<FuelIntake>,
    /** Fuel was wanted, but one serving of every product is already more than the target. */
    val servingsTooLarge: Boolean
)

@Serializable
data class FuelScheduleParams(
    val durationMin: Double,
    val gPerHour: Double,
    val products: List<FuelProduct>,
    /** For a race or a run with a known distance: adds where each intake falls. */
    val distanceM: Double? = null
)

/** Whole servings within [targetG], taking the products in turn. */
private fun pickServings(products: List<FuelProduct>, targetG: Int): List<FuelProduct> {
    val out = mutableListOf<FuelProduct>()
    var left = targetG.toDouble()
    var turn = 0
    while (true) {
        val i = products.indices.firstOrNull { products[(turn + it) % products.size].carbsG <= left + EPS } ?: return out
        val picked = products[(turn + i) % products.size]
        turn += i + 1
        out += picked
        left -= picked.carbsG
    }
}

/**
 * When to take how much: whole servings spread evenly, nothing at the start or finish, and never more in total than
 * the rate asks for. Mirrors fuelling.ts#fuelSchedule.
 */
fun fuelSchedule(p: FuelScheduleParams): FuelSchedule {
    checkNonNegative(p.durationMin, "Duration")
    checkNonNegative(p.gPerHour, "Rate")
    val targetG = gramsFor(min(p.gPerHour, FUEL_MAX_G_PER_HOUR.toDouble()), p.durationMin)
    val products = p.products.filter { it.isValid }
    val servings = pickServings(products, targetG)
    val slots = min(servings.size, max(1, floor(p.durationMin / FUEL_MIN_INTERVAL_MIN).toInt() - 1))
    val intakes = mutableListOf<FuelIntake>()
    var total = 0.0
    servings.forEachIndexed { i, s ->
        val slot = i * slots / servings.size
        val exact = (slot + 1) * p.durationMin / (slots + 1)
        val atMin = jsRoundLong(exact / FUEL_TIME_ROUND_MIN).toInt() * FUEL_TIME_ROUND_MIN
        total += s.carbsG
        val same = intakes.indexOfFirst { it.atMin == atMin && it.productId == s.id }
        if (same < 0) {
            val at = p.distanceM?.let { jsRound(it * atMin / p.durationMin / DISTANCE_ROUND_M) * DISTANCE_ROUND_M }
            intakes += FuelIntake(atMin, at, s.id, s.name, servings = 1, carbsG = s.carbsG, totalG = total)
        } else {
            intakes[same] = intakes[same].let { it.copy(servings = it.servings + 1, carbsG = it.carbsG + s.carbsG) }
            // Later intakes at the same minute keep a running total that includes this one.
            for (k in same until intakes.size) intakes[k] = intakes[k].let { it.copy(totalG = it.totalG + s.carbsG) }
        }
    }
    return FuelSchedule(
        targetG = targetG,
        plannedG = total,
        plannedGPerHour = if (total > 0) toFixed(total / (p.durationMin / MINUTES_PER_HOUR), 1) else 0.0,
        intakes = intakes,
        servingsTooLarge = targetG > 0 && products.isNotEmpty() && servings.isEmpty()
    )
}

/** Body weight just before and just after a run (kg), what was drunk (ml) and how long it took. */
@Serializable
data class SweatTest(val beforeKg: Double, val afterKg: Double, val drunkMl: Double, val durationMin: Double)

@Serializable
data class SweatLoss(
    /** Sweat lost over the run, ml (never negative). */
    val lossMl: Double,
    /** Per hour, rounded down to 10 ml. */
    val mlPerHour: Int,
    /** Heavier after than before: more was drunk than lost. */
    val drankTooMuch: Boolean
)

/** Sweat loss from weighing before and after (ACSM 2007). Mirrors fuelling.ts#sweatLoss. */
fun sweatLoss(t: SweatTest): SweatLoss {
    checkNonNegative(t.drunkMl, "Fluid")
    require(listOf(t.beforeKg, t.afterKg, t.durationMin).all { it.isFinite() && it > 0 }) { "Weight and duration must be positive." }
    val lossMl = max(0.0, jsRound((t.beforeKg - t.afterKg) * GRAMS_PER_KG) + t.drunkMl)
    return SweatLoss(
        lossMl = lossMl,
        mlPerHour = floor(lossMl / (t.durationMin / MINUTES_PER_HOUR) / SWEAT_ROUND_ML + EPS).toInt() * SWEAT_ROUND_ML,
        drankTooMuch = t.afterKg > t.beforeKg
    )
}

/** Drink to thirst. [ceilingMlPerHour] is a ceiling, never a target: null without a measured sweat loss. */
@Serializable
data class HydrationGuide(
    val mode: String = "thirst",
    val ceilingMlPerHour: Double? = null,
    /** Always true: the over-drinking warning is shown every time. */
    val warnOverdrinking: Boolean = true
)

/** Never more per hour than the lowest sweat loss measured. Mirrors fuelling.ts#hydrationGuide. */
fun hydrationGuide(measuredMlPerHour: List<Double>): HydrationGuide {
    measuredMlPerHour.forEach { checkNonNegative(it, "Sweat loss") }
    return HydrationGuide(ceilingMlPerHour = measuredMlPerHour.minOrNull())
}
