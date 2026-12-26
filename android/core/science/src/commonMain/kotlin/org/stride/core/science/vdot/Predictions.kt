package org.stride.core.science.vdot

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.serialization.Serializable
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.race.RaceDecider
import org.stride.core.science.race.currentAnchorVdot
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed

/*
 * Race predictions (RACE-014) with the PLAN-005 fused ranges: 5k / 10k / half / marathon from the most recent race
 * (else the profile anchor), the Daniels VDOT and Riegel estimates, Vickers and Tanda for the marathon, and the goal
 * rating. Mirrors packages/core/src/science/predictions.ts; every description and reason string is part of the
 * contract (contracts/science-golden/predictions.json).
 */

/** Riegel's population fatigue exponent (up to the half; never used for the marathon since PLAN-005). */
const val RIEGEL_EXPONENT = 1.06

/** Races older than this (days before asOf) are not used as the source. */
const val PREDICTION_RACE_WINDOW_DAYS = 120

/** Sources this recent get the full age factor. */
const val PREDICTION_FRESH_DAYS = 28
const val PREDICTION_MIN_DISTANCE_M = 1500.0
const val PREDICTION_MAX_DISTANCE_M = 44_305.0
const val PREDICTION_MIN_VDOT = 25.0
const val PREDICTION_MAX_VDOT = 90.0
const val PREDICTION_CONFIDENCE_HIGH = 0.75
const val PREDICTION_CONFIDENCE_MEDIUM = 0.5
const val GOAL_REALISTIC_MAX_IMPROVEMENT = 0.02
const val GOAL_STRETCH_MAX_IMPROVEMENT = 0.06

/** A race at least this long counts as a completed marathon. Engineering default (PLAN-005). */
const val MARATHON_MIN_COUNT_M = 40_000.0

/** Two races must be at least this far apart in distance for Vickers model 2. Engineering default (PLAN-005). */
const val VICKERS_PAIR_MIN_RATIO = 1.5

private const val ANCHOR_EQUIVALENT_M = 10_000.0
private const val AGE_FACTOR_FLOOR = 0.5
private const val GAP_FACTOR_SLOPE = 0.2
private const val SOURCE_FACTOR_SCORER = 0.9
private const val SOURCE_FACTOR_ANCHOR = 0.75
private const val NEAR_RATIO_MIN = 0.5
private const val NEAR_RATIO_MAX = 2.0

/** One standard distance: its key (`5k`, `10k`, `half`, `marathon`), label and metres. */
data class PredictionDistance(val key: String, val label: String, val meters: Double)

/** The distances every prediction covers, shortest first. Mirrors predictions.ts#PREDICTION_DISTANCES. */
val PREDICTION_DISTANCES: List<PredictionDistance> = listOf(
    PredictionDistance("5k", "5k", 5000.0),
    PredictionDistance("10k", "10k", 10_000.0),
    PredictionDistance("half", "Half marathon", 21_097.5),
    PredictionDistance("marathon", "Marathon", MARATHON_DISTANCE_M)
)

/** Honest-limits caveats every prediction carries. Mirrors predictions.ts#PREDICTION_NOTES. */
val PREDICTION_NOTES: List<String> = listOf(
    "Estimates, not promises: they assume training for the distance, a good day and a flat course.",
    "Marathon estimates assume marathon-specific endurance (long runs, weekly volume) and are often optimistic without it."
)

/** A race result as predictions read it (resolved, overrides applied). Mirrors predictions.ts#PredictionRace. */
@Serializable
data class PredictionRace(
    val activityId: String,
    val date: String,
    val name: String,
    val distance: Double,
    val movingTime: Double,
    val vdot: Double,
    val isRace: Boolean,
    val decidedBy: RaceDecider? = null
)

/** Mirrors predictions.ts#PredictionContext. */
data class PredictionContext(
    val profile: AthleteProfile,
    val raceResults: List<PredictionRace> = emptyList(),
    val asOfDate: String,
    /** Null: no daily-load series (no Vickers or Tanda). */
    val dailyLoads: List<DailyLoad>? = null,
    /** The athlete's logged time trials, used like races (#1153). */
    val timeTrials: List<VdotTimeTrial> = emptyList()
)

/** One model's estimate for a distance. Mirrors predictions.ts#PredictionEstimator (`role`: fused | optimistic-bound). */
@Serializable
data class PredictionEstimator(val id: String, val timeSec: Double, val role: String, val relSd: Double?, val detail: String)

/** Fused median and 80% interval, whole seconds. Mirrors predictions.ts#PredictionRange. */
@Serializable
data class PredictionRange(val medianSec: Double, val lowSec: Double, val highSec: Double, val coverage: Double)

/** The effort every prediction is scaled from (`kind`: race | time_trial | anchor). Mirrors predictions.ts#PredictionSource. */
@Serializable
data class PredictionSource(
    val kind: String,
    val vdot: Double,
    val distanceM: Double,
    val timeSec: Double,
    val date: String? = null,
    val ageDays: Int? = null,
    val activityId: String? = null,
    val name: String? = null,
    val decidedBy: RaceDecider? = null,
    val description: String
)

/** Mirrors predictions.ts#RacePrediction. */
@Serializable
data class RacePrediction(
    val distance: String,
    val label: String,
    val meters: Double,
    val vdotTimeSec: Double,
    val riegelTimeSec: Double,
    val spreadSec: Double,
    val confidence: Double,
    val confidenceLevel: String,
    val range: PredictionRange? = null,
    val estimators: List<PredictionEstimator>? = null
)

/** Mean weekly km and pace over the last 8 weeks. */
@Serializable
data class PredictionVolume(val weeklyKm: Double, val paceSecPerKm: Double?)

/** Mirrors predictions.ts#RacePredictions. */
@Serializable
data class RacePredictions(
    val estimate: Boolean = true,
    val asOfDate: String,
    val source: PredictionSource?,
    val predictions: List<RacePrediction>,
    val reason: String? = null,
    val notes: List<String>,
    val volume: PredictionVolume? = null,
    val riegelExponent: IndividualExponent? = null
)

/** Low and high of the fused interval. */
@Serializable
data class GoalRange(val lowSec: Double, val highSec: Double)

/** Mirrors predictions.ts#GoalAssessment (`rating`: realistic | stretch | unrealistic). */
@Serializable
data class GoalAssessment(
    val estimate: Boolean = true,
    val rating: String?,
    val reason: String? = null,
    val goalDistanceM: Double? = null,
    val goalTimeSec: Double? = null,
    val predictedTimeSec: Double? = null,
    val riegelTimeSec: Double? = null,
    val vdotTimeSec: Double? = null,
    val range: GoalRange? = null,
    val gapSec: Double? = null,
    val requiredVdot: Double? = null,
    val currentVdot: Double? = null,
    val improvementPct: Double? = null,
    val daysToRace: Int? = null
)

/** Riegel: time for [d2M] metres given [t1Sec] over [d1M]. Mirrors predictions.ts#riegelTimeSec. */
fun riegelTimeSec(t1Sec: Double, d1M: Double, d2M: Double, exponent: Double = RIEGEL_EXPONENT): Double {
    if (t1Sec <= 0 || d1M <= 0 || d2M <= 0) return 0.0
    return t1Sec * (d2M / d1M).pow(exponent)
}

/** `M:SS` or `H:MM:SS` (whole seconds); an em dash for a non-positive time. Mirrors predictions.ts#formatRaceTime. */
fun formatRaceTime(sec: Double): String {
    if (!sec.isFinite() || sec <= 0) return "—"
    val total = jsRound(sec).toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = (total % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
}

private fun formatKm(m: Double): String = "${jsString(toFixed(m / 1000, 1))} km"

private fun inVdotRange(v: Double): Boolean = v >= PREDICTION_MIN_VDOT && v <= PREDICTION_MAX_VDOT

private fun ageFactor(ageDays: Int?): Double = when {
    ageDays == null -> AGE_FACTOR_FLOOR
    ageDays <= PREDICTION_FRESH_DAYS -> 1.0
    ageDays >= PREDICTION_RACE_WINDOW_DAYS -> AGE_FACTOR_FLOOR
    else -> 1 - AGE_FACTOR_FLOOR * ((ageDays - PREDICTION_FRESH_DAYS).toDouble() / (PREDICTION_RACE_WINDOW_DAYS - PREDICTION_FRESH_DAYS))
}

private fun gapFactor(targetM: Double, sourceM: Double): Double = 1 / (1 + GAP_FACTOR_SLOPE * abs(log2(targetM / sourceM)))

private fun sourceFactor(source: PredictionSource): Double = when {
    source.kind == "anchor" -> SOURCE_FACTOR_ANCHOR
    source.decidedBy == RaceDecider.USER -> 1.0
    else -> SOURCE_FACTOR_SCORER
}

private fun confidenceLevel(c: Double): String = when {
    c >= PREDICTION_CONFIDENCE_HIGH -> "high"
    c >= PREDICTION_CONFIDENCE_MEDIUM -> "medium"
    else -> "low"
}

private sealed interface Picked {
    data class Source(val source: PredictionSource, val vdot: Double) : Picked
    data class Reason(val reason: String) : Picked
}

private fun usableRace(r: PredictionRace): Boolean =
    r.isRace && r.vdot > 0 && r.movingTime > 0 && r.distance >= PREDICTION_MIN_DISTANCE_M && r.distance <= PREDICTION_MAX_DISTANCE_M

/** The newest usable time trial in the window (the faster one on a tie) with its VDOT. Mirrors predictions.ts#bestTimeTrial. */
private fun bestTimeTrial(ctx: PredictionContext, from: String, asOf: String): Pair<VdotTimeTrial, Double>? = ctx.timeTrials
    .filter { it.timeSec > 0 && it.date in from..asOf && it.distanceM in PREDICTION_MIN_DISTANCE_M..PREDICTION_MAX_DISTANCE_M }
    .map { it to vdotFromEffort(it.distanceM, jsRound(it.timeSec)) }
    .filter { (_, vdot) -> inVdotRange(vdot) }
    .minWithOrNull(compareByDescending<Pair<VdotTimeTrial, Double>> { it.first.date }.thenByDescending { it.second }.thenBy { it.first.id })

private fun timeTrialSource(t: VdotTimeTrial, vdot: Double, asOf: String): Picked.Source {
    val timeSec = jsRound(t.timeSec)
    return Picked.Source(
        PredictionSource(
            kind = "time_trial",
            vdot = toFixed(vdot, 1),
            distanceM = t.distanceM,
            timeSec = timeSec,
            date = t.date,
            ageDays = DateKeys.daysBetween(t.date, asOf),
            description = "Time trial on ${t.date}: ${formatKm(t.distanceM)} in ${formatRaceTime(timeSec)}"
        ),
        vdot
    )
}

/** The newest usable race in the window; a same-day tie goes to the higher VDOT, then the lower activity id. */
private fun bestRace(ctx: PredictionContext, from: String, asOf: String): Pair<PredictionRace, Double>? = ctx.raceResults
    .filter { usableRace(it) && it.date in from..asOf }
    .map { it to vdotFromEffort(it.distance, jsRound(it.movingTime)) }
    .filter { (_, vdot) -> inVdotRange(vdot) }
    .minWithOrNull(
        compareByDescending<Pair<PredictionRace, Double>> {
            it.first.date
        }.thenByDescending { it.second }.thenBy { it.first.activityId }
    )

private fun raceSource(race: PredictionRace, vdot: Double, asOf: String): Picked.Source {
    val timeSec = jsRound(race.movingTime)
    return Picked.Source(
        PredictionSource(
            kind = "race",
            vdot = toFixed(vdot, 1),
            distanceM = race.distance,
            timeSec = timeSec,
            date = race.date,
            ageDays = DateKeys.daysBetween(race.date, asOf),
            activityId = race.activityId,
            name = race.name,
            decidedBy = race.decidedBy ?: RaceDecider.SCORER,
            description = "${race.name} on ${race.date}: ${formatKm(race.distance)} in ${formatRaceTime(timeSec)}"
        ),
        vdot
    )
}

/**
 * The race or time trial to predict from. A time trial never lowers a race inside the window (PLAN-003), and gives way
 * to a newer race; otherwise the newer, faster effort is the better guide.
 */
private fun effortSource(ctx: PredictionContext, from: String, asOf: String): Picked.Source? {
    val race = bestRace(ctx, from, asOf)
    val trial = bestTimeTrial(ctx, from, asOf)
        ?.takeIf { (t, vdot) -> race == null || (vdot > race.second && t.date >= race.first.date) }
    return trial?.let { (t, vdot) -> timeTrialSource(t, vdot, asOf) } ?: race?.let { (r, vdot) -> raceSource(r, vdot, asOf) }
}

private fun pickSource(ctx: PredictionContext): Picked {
    val asOf = DateKeys.toDateKey(ctx.asOfDate)
    effortSource(ctx, DateKeys.addDays(asOf, -PREDICTION_RACE_WINDOW_DAYS), asOf)?.let { return it }
    val anchor = currentAnchorVdot(ctx.profile)
    if (anchor <= 0) {
        return Picked.Reason(
            "Not enough data to predict race times: no race in the last $PREDICTION_RACE_WINDOW_DAYS days and no VDOT or " +
                "threshold-pace anchor. Race or time-trial a 5k to half marathon, or set your anchors."
        )
    }
    if (!inVdotRange(anchor)) {
        return Picked.Reason(
            "Not enough data to predict race times: the anchor VDOT ${jsString(toFixed(anchor, 1))} is outside the plausible " +
                "range ${jsString(PREDICTION_MIN_VDOT)}-${jsString(PREDICTION_MAX_VDOT)}. Check your anchors or log a race."
        )
    }
    val timeSec = jsRound(predictRaceTimeSec(anchor, ANCHOR_EQUIVALENT_M))
    val date = ctx.profile.anchorsUpdatedAt?.takeIf { it.isNotEmpty() }?.let(DateKeys::toDateKey)
    val ageDays = date?.takeIf { it <= asOf }?.let { DateKeys.daysBetween(it, asOf) }
    return Picked.Source(
        PredictionSource(
            kind = "anchor",
            vdot = toFixed(anchor, 1),
            distanceM = ANCHOR_EQUIVALENT_M,
            timeSec = timeSec,
            date = date,
            ageDays = ageDays,
            description = "Profile anchor VDOT ${jsString(toFixed(anchor, 1))} (10k equivalent ${formatRaceTime(timeSec)}); no recent race"
        ),
        vdotFromEffort(ANCHOR_EQUIVALENT_M, timeSec)
    )
}

/** Trusted maximal races within [INDIVIDUAL_RIEGEL_WINDOW_DAYS] of [asOf]. */
private fun recentRaces(ctx: PredictionContext, asOf: String): List<PredictionRace> {
    val from = DateKeys.addDays(asOf, -INDIVIDUAL_RIEGEL_WINDOW_DAYS)
    return ctx.raceResults.filter { r ->
        usableRace(r) && r.date >= from && r.date <= asOf && inVdotRange(vdotFromEffort(r.distance, jsRound(r.movingTime)))
    }
}

/** The most recent other race at a clearly different distance, for Vickers model 2. */
private fun pairFor(source: PredictionSource, recent: List<PredictionRace>): PredictionRace? {
    var best: PredictionRace? = null
    val apart = recent.filter {
        it.activityId != source.activityId &&
            max(it.distance, source.distanceM) / min(it.distance, source.distanceM) >= VICKERS_PAIR_MIN_RATIO
    }
    for (r in apart) {
        val b = best
        val newer = b == null || if (r.date != b.date) r.date > b.date else r.activityId < b.activityId
        if (newer) best = r
    }
    return best
}

private class PredictionInputs(
    val source: PredictionSource,
    val vdot: Double,
    val asOf: String,
    val recent: List<PredictionRace>,
    val indiv: IndividualExponent?,
    val vol: TrainingVolume?,
    val firstMarathon: Boolean
)

private fun marathonEstimators(p: PredictionInputs, vol: TrainingVolume): List<PredictionEstimator> {
    val source = p.source
    val sourceAgeSd = ageSd(source.ageDays)
    val out = mutableListOf<PredictionEstimator>()
    val miles = milesPerWeek(vol.weeklyKm)
    val volLabel = "${jsString(toFixed(vol.weeklyKm, 1))} km/week"
    val m1 = jsRound(vickersModel1(source.distanceM, source.timeSec, miles))
    if (m1 > 0) {
        out += PredictionEstimator(
            "vickers1",
            m1,
            "fused",
            toFixed(FUSION_SD_VICKERS + sourceAgeSd, 4),
            "Vickers model 1: ${formatKm(source.distanceM)} in ${formatRaceTime(source.timeSec)} at $volLabel"
        )
    }
    val pair = if (source.kind != "anchor") pairFor(source, p.recent) else null
    if (pair != null) {
        val m2 = jsRound(
            vickersModel2(MaximalEffort(source.distanceM, source.timeSec), MaximalEffort(pair.distance, jsRound(pair.movingTime)), miles)
        )
        val oldest = max(source.ageDays ?: 0, DateKeys.daysBetween(pair.date, p.asOf))
        if (m2 > 0) {
            out += PredictionEstimator(
                "vickers2",
                m2,
                "fused",
                toFixed(FUSION_SD_VICKERS + ageSd(oldest), 4),
                "Vickers model 2: ${formatKm(source.distanceM)} and ${formatKm(pair.distance)} at $volLabel"
            )
        }
    }
    val pace = vol.paceSecPerKm
    val tanda = pace?.let { tandaMarathon(vol.weeklyKm, it) }
    if (tanda != null && pace != null) {
        out += PredictionEstimator(
            "tanda",
            jsRound(tanda),
            "fused",
            FUSION_SD_TANDA,
            "Tanda: $volLabel at ${formatRaceTime(pace)}/km over 8 weeks"
        )
    }
    return out
}

private fun predictionAt(p: PredictionInputs, d: PredictionDistance): RacePrediction {
    val source = p.source
    val isMarathon = d.meters >= MARATHON_DISTANCE_M
    val indiv = p.indiv
    val exponent = indiv?.exponent ?: if (isMarathon) INDIVIDUAL_RIEGEL_PRIOR else RIEGEL_EXPONENT
    val vdotTimeSec = jsRound(predictRaceTimeSec(p.vdot, d.meters))
    val riegel = jsRound(riegelTimeSec(source.timeSec, source.distanceM, d.meters, exponent))
    val confidence = toFixed(ageFactor(source.ageDays) * gapFactor(d.meters, source.distanceM) * sourceFactor(source), 2)
    val ratio = d.meters / source.distanceM
    val scaleSd =
        (if (ratio <= NEAR_RATIO_MAX && ratio >= NEAR_RATIO_MIN) FUSION_SD_NEAR_RACE else FUSION_SD_FAR_RIEGEL) + ageSd(source.ageDays)
    val expLabel = when {
        indiv != null -> "individual exponent ${jsString(toFixed(exponent, 3))} from ${indiv.n} races"
        isMarathon -> "prior exponent ${jsString(INDIVIDUAL_RIEGEL_PRIOR)} (fewer than 2 recent races)"
        else -> "population exponent ${jsString(RIEGEL_EXPONENT)}"
    }
    val vdotLabel = jsString(source.vdot)
    val estimators = mutableListOf(
        if (isMarathon) {
            PredictionEstimator(
                "vdot",
                vdotTimeSec,
                "optimistic-bound",
                null,
                "Daniels VDOT $vdotLabel equivalent: the optimistic bound, not the estimate"
            )
        } else {
            PredictionEstimator("vdot", vdotTimeSec, "fused", toFixed(scaleSd, 4), "Daniels VDOT $vdotLabel equivalent")
        },
        PredictionEstimator("riegel", riegel, "fused", toFixed(scaleSd, 4), "Riegel from ${formatKm(source.distanceM)} with $expLabel")
    )
    val vol = p.vol
    if (isMarathon && vol != null) estimators += marathonEstimators(p, vol)
    val inexperienced = isMarathon && (p.firstMarathon || vol == null || vol.weeklyKm < FUSION_LOW_VOLUME_KM)
    val fused = fusePredictions(
        estimators.filter { it.role == "fused" && it.relSd != null }.map { FusionInput(it.timeSec, it.relSd ?: 0.0) },
        extraSd = if (inexperienced) FUSION_SD_INEXPERIENCE else 0.0
    )
    return RacePrediction(
        distance = d.key,
        label = d.label,
        meters = d.meters,
        vdotTimeSec = vdotTimeSec,
        riegelTimeSec = riegel,
        spreadSec = riegel - vdotTimeSec,
        confidence = confidence,
        confidenceLevel = confidenceLevel(confidence),
        range = fused?.let { PredictionRange(it.medianSec, it.lowSec, it.highSec, it.coverage) },
        estimators = estimators
    )
}

/** Predict 5k / 10k / half / marathon times with fused ranges. Mirrors predictions.ts#predictRaces. */
fun predictRaces(ctx: PredictionContext): RacePredictions {
    val asOfDate = DateKeys.toDateKey(ctx.asOfDate)
    val picked = pickSource(ctx)
    if (picked is Picked.Reason) {
        return RacePredictions(
            asOfDate = asOfDate,
            source = null,
            predictions = emptyList(),
            reason = picked.reason,
            notes = PREDICTION_NOTES
        )
    }
    val (source, vdot) = picked as Picked.Source
    val recent = recentRaces(ctx, asOfDate)
    val indiv = individualRiegelExponent(recent.map { MaximalEffort(it.distance, jsRound(it.movingTime), it.date) }, asOfDate)
    val vol = ctx.dailyLoads?.let { trainingVolume(it, asOfDate) }
    val firstMarathon = ctx.raceResults.none { it.isRace && it.distance >= MARATHON_MIN_COUNT_M }
    val inputs = PredictionInputs(source, vdot, asOfDate, recent, indiv, vol, firstMarathon)
    return RacePredictions(
        asOfDate = asOfDate,
        source = source,
        predictions = PREDICTION_DISTANCES.map { predictionAt(inputs, it) },
        notes = PREDICTION_NOTES,
        volume = vol?.let { v -> PredictionVolume(toFixed(v.weeklyKm, 1), v.paceSecPerKm?.let(::jsRound)) },
        riegelExponent = indiv?.let { IndividualExponent(toFixed(it.exponent, 4), toFixed(it.rawExponent, 4), it.n) }
    )
}

/** Goal race distance in metres (0 for an unknown or custom distance without metres). Mirrors predictions.ts#goalDistanceM. */
fun goalDistanceM(goal: RaceGoal): Double {
    if (goal.distance == RaceDistance.CUSTOM) return goal.customDistanceM ?: 0.0
    return PREDICTION_DISTANCES.firstOrNull { it.key == goal.distance.wire }?.meters ?: 0.0
}

/**
 * A per-distance value at [meters]: exact at a standard distance, else log-time linear in log-distance between the two
 * nearest rows (extrapolated from the end pair outside 5k-marathon). Mirrors predictions.ts#interpolateLogLog.
 */
private fun interpolateLogLog(rows: List<RacePrediction>, meters: Double, pick: (RacePrediction) -> Double): Double {
    rows.firstOrNull { abs(it.meters - meters) < 0.5 }?.let { return pick(it) }
    var i = rows.indexOfFirst { it.meters > meters }
    if (i <= 0) i = if (i == 0) 1 else rows.size - 1
    val a = rows[i - 1]
    val b = rows[i]
    val t = ln(meters / a.meters) / ln(b.meters / a.meters)
    return exp(ln(pick(a)) + t * (ln(pick(b)) - ln(pick(a))))
}

/** Rate a goal time against the fused median at the goal distance. Mirrors predictions.ts#assessGoal. */
@Suppress("ReturnCount") // one early return per TS reason string
fun assessGoal(goal: RaceGoal?, predictions: RacePredictions): GoalAssessment {
    fun none(reason: String) = GoalAssessment(rating = null, reason = reason)
    if (goal == null) return none("No goal race set.")
    val goalTime = goal.goalTimeSec
    if (goalTime == null || goalTime == 0.0) return none("The goal race has no goal time to rate.")
    val source = predictions.source
    if (source == null || predictions.predictions.isEmpty()) {
        return none(predictions.reason ?: "No race predictions to compare the goal with.")
    }
    val distanceM = goalDistanceM(goal)
    if (distanceM < PREDICTION_MIN_DISTANCE_M || distanceM > PREDICTION_MAX_DISTANCE_M) {
        return none(
            "The goal distance is outside the prediction range (${jsString(PREDICTION_MIN_DISTANCE_M / 1000)}-" +
                "${jsString(toFixed(PREDICTION_MAX_DISTANCE_M / 1000, 1))} km)."
        )
    }
    val sourceVdot = vdotFromEffort(source.distanceM, source.timeSec)
    val rows = predictions.predictions
    val predicted = jsRound(interpolateLogLog(rows, distanceM) { it.range?.medianSec ?: it.vdotTimeSec })
    val vdotTime = jsRound(predictRaceTimeSec(sourceVdot, distanceM))
    val riegel = jsRound(interpolateLogLog(rows, distanceM) { it.riegelTimeSec })
    val low = jsRound(interpolateLogLog(rows, distanceM) { it.range?.lowSec ?: it.vdotTimeSec })
    val high = jsRound(interpolateLogLog(rows, distanceM) { it.range?.highSec ?: it.vdotTimeSec })
    val current = vdotFromEffort(distanceM, predicted)
    val required = vdotFromEffort(distanceM, goalTime)
    val improvement = required / current - 1
    val rating = when {
        improvement <= GOAL_REALISTIC_MAX_IMPROVEMENT -> "realistic"
        improvement <= GOAL_STRETCH_MAX_IMPROVEMENT -> "stretch"
        else -> "unrealistic"
    }
    return GoalAssessment(
        rating = rating,
        goalDistanceM = distanceM,
        goalTimeSec = goalTime,
        predictedTimeSec = predicted,
        riegelTimeSec = riegel,
        vdotTimeSec = vdotTime,
        range = GoalRange(low, high),
        gapSec = jsRound(predicted - goalTime),
        requiredVdot = toFixed(required, 1),
        currentVdot = toFixed(current, 1),
        improvementPct = toFixed(improvement, 3),
        daysToRace = goal.date?.takeIf { it.isNotEmpty() }?.let { DateKeys.daysBetween(predictions.asOfDate, it) }
    )
}

/** The fused median and 80% interval at any distance; null without predictions or outside 1.5-44.3 km. */
@Serializable
data class PredictionAt(val medianSec: Double, val lowSec: Double, val highSec: Double)

/** Mirrors predictions.ts#predictionRangeAt (PLAN-045). */
fun predictionRangeAt(predictions: RacePredictions, meters: Double): PredictionAt? {
    val rows = predictions.predictions
    if (rows.isEmpty()) return null
    if (meters < PREDICTION_MIN_DISTANCE_M || meters > PREDICTION_MAX_DISTANCE_M) return null
    fun at(pick: (RacePrediction) -> Double) = jsRound(interpolateLogLog(rows, meters, pick))
    return PredictionAt(
        medianSec = at { it.range?.medianSec ?: it.vdotTimeSec },
        lowSec = at { it.range?.lowSec ?: it.vdotTimeSec },
        highSec = at { it.range?.highSec ?: it.vdotTimeSec }
    )
}
