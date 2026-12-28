package org.stride.core.science.race

import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.anchors.resolveLthr
import org.stride.core.science.anchors.resolveThresholdAnchor
import org.stride.core.science.anchors.resolveThresholdSpeed
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.SportType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.interpolate
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.parseIsoInstant
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString
import org.stride.core.science.util.truthy
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotAdjustmentKind
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.vdotFromEffort

/*
 * Race detection (RACE-011). Mirrors packages/core/src/science/race.ts: a pure, deterministic scorer that
 * predicts which past runs were races. Every signal that fires adds its weight and one reason; the score is
 * the clamped sum, and `score >= 0.5` is a race. A source race flag (Garmin `eventType = race`) alone clears
 * the threshold. Treadmill and manual runs skip the distance, VDOT and pace-intensity signals.
 */

/** Signal weights. Mirrors race.ts#RACE_SIGNAL_WEIGHTS. */
object RaceSignalWeights {
    const val FLAG = 0.6
    const val NAME_STRONG = 0.25
    const val NAME_WEAK = 0.1
    const val DISTANCE = 0.2
    const val VDOT_NEAR_BEST = 0.2
    const val VDOT_CLOSE = 0.1
    const val INTENSITY = 0.15
    const val GAP = 0.05
    const val WEEKEND = 0.1
}

/** Auto-label as a race at or above this score. Mirrors race.ts#RACE_SCORE_THRESHOLD. */
const val RACE_SCORE_THRESHOLD = 0.5

/** Persist a result at or above this score (near-misses the user can confirm). Mirrors race.ts#RACE_CANDIDATE_SCORE. */
const val RACE_CANDIDATE_SCORE = 0.3

/** Rolling window for the "best recent effort" VDOT comparison. */
const val RACE_VDOT_WINDOW_DAYS = 56

/** Only races this recent can recalibrate the anchors. */
const val RACE_RECALIBRATION_WINDOW_DAYS = 56

/** A standard race distance. */
data class StandardDistance(val label: String, val meters: Double)

/** Mirrors race.ts#STANDARD_RACE_DISTANCES. */
val STANDARD_RACE_DISTANCES: List<StandardDistance> = listOf(
    StandardDistance("1 mile", 1609.344),
    StandardDistance("5k", 5000.0),
    StandardDistance("10k", 10000.0),
    StandardDistance("15k", 15000.0),
    StandardDistance("10 mile", 16093.44),
    StandardDistance("half marathon", 21097.5),
    StandardDistance("marathon", 42195.0)
)
const val STANDARD_DISTANCE_TOLERANCE = 0.02

/** Minimum fraction of LTHR an all-out effort holds for a duration (minutes). */
private val HR_RACE_FLOOR = listOf(15.0 to 1.03, 30.0 to 1.01, 60.0 to 0.98, 120.0 to 0.94, 240.0 to 0.88)

/** Same for average speed / threshold speed, used when there is no HR. */
private val PACE_RACE_FLOOR = listOf(15.0 to 1.06, 30.0 to 1.02, 60.0 to 0.98, 120.0 to 0.93, 240.0 to 0.86)

private val RUN_TYPES = setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN)
private const val MS_PER_DAY = 86_400_000L
private const val MIN_VDOT_EFFORT_SEC = 180.0
private const val MIN_BEST_EFFORT_SEC = 600.0
private const val NEAR_BEST_RATIO = 0.97
private const val CLOSE_RATIO = 0.94
private const val GAP_FRACTION = 0.02
private const val WEEKEND_FROM_HOUR = 5
private const val WEEKEND_TO_HOUR = 11
private val WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

private val IGNORE_CASE = setOf(RegexOption.IGNORE_CASE)
private val STRONG_KEYWORDS: List<Pair<String, Regex>> = listOf(
    "race" to Regex("\\brac(e|es|ing)\\b", IGNORE_CASE),
    "parkrun" to Regex("\\bparkrun\\b", IGNORE_CASE),
    "marathon" to Regex("marathon\\b", IGNORE_CASE),
    "half" to Regex("\\bhalf\\b", IGNORE_CASE),
    "HM" to Regex("\\bhm\\b", IGNORE_CASE),
    "PB" to Regex("\\b(pb|pr)\\b", IGNORE_CASE),
    "bib" to Regex("\\bbib\\b|#\\d{2,6}\\b", IGNORE_CASE),
    "XC" to Regex("\\b(xc|cross[- ]country)\\b", IGNORE_CASE),
    "championship" to Regex("\\bchampionships?\\b", IGNORE_CASE),
    "relay" to Regex("\\brelay\\b", IGNORE_CASE),
    "Turkey Trot" to Regex("\\btrot\\b", IGNORE_CASE)
)
private val WEAK_KEYWORDS: List<Regex> = listOf(
    Regex("\\b\\d{1,2}(\\.\\d)?\\s?(k|km)\\b", IGNORE_CASE),
    Regex("\\b\\d{1,2}\\s?(mi|mile|miler)s?\\b", IGNORE_CASE)
)

/** Which signal fired. */
@Serializable
enum class RaceSignalKind {
    @SerialName("flag")
    FLAG,

    @SerialName("name")
    NAME,

    @SerialName("distance")
    DISTANCE,

    @SerialName("vdot")
    VDOT,

    @SerialName("intensity")
    INTENSITY,

    @SerialName("gap")
    GAP,

    @SerialName("weekend")
    WEEKEND
}

/** One signal that fired. Mirrors race.ts#RaceSignal. */
@Serializable
data class RaceSignal(val signal: RaceSignalKind, val weight: Double, val reason: String)

/** Mirrors race.ts#RaceDetection. */
@Serializable
data class RaceDetection(
    /** Clamped sum of the fired signal weights, 0..1 (3 decimals). */
    val score: Double,
    val isRace: Boolean,
    /** Reasons, strongest signal first (ties keep the table order). */
    val reasons: List<String>,
    val signals: List<RaceSignal>,
    /** VDOT of the effort (1 decimal); 0 when pace isn't trusted. */
    val vdot: Double
)

/** A user's verdict. Mirrors packages/schemas race.ts#RaceVerdict. */
@Serializable
enum class RaceVerdict {
    @SerialName("confirmed")
    CONFIRMED,

    @SerialName("rejected")
    REJECTED
}

/** Who decided a resolved verdict. */
@Serializable
enum class RaceDecider {
    @SerialName("scorer")
    SCORER,

    @SerialName("user")
    USER
}

/** The durable race-detection record for one activity. Mirrors packages/schemas race.ts#RaceResult. */
@Serializable
data class RaceResult(
    val activityId: String,
    /** Local calendar day of the start, YYYY-MM-DD. */
    val date: String,
    /** ISO-8601 UTC start. */
    val startDate: String,
    val name: String,
    val source: ActivitySource,
    val sportType: SportType,
    val distance: Double,
    val movingTime: Double,
    val elapsedTime: Double,
    /** Daniels VDOT of the effort; 0 when pace can't be trusted. */
    val vdot: Double,
    val score: Double,
    /** The scorer's verdict, before overrides. */
    val isRace: Boolean,
    val reasons: List<String> = emptyList(),
    val detectedAt: String
)

/** A user override. Mirrors packages/schemas race.ts#RaceOverride. */
@Serializable
data class RaceOverride(val activityId: String, val verdict: RaceVerdict, val setAt: String)

/** A race result with any override applied. Mirrors packages/schemas race.ts#ResolvedRaceResult. */
@Serializable
data class ResolvedRaceResult(
    val activityId: String,
    val date: String,
    val startDate: String,
    val name: String,
    val source: ActivitySource,
    val sportType: SportType,
    val distance: Double,
    val movingTime: Double,
    val elapsedTime: Double,
    val vdot: Double,
    val score: Double,
    /** The final verdict: the override when present, else the scorer's. */
    val isRace: Boolean,
    val reasons: List<String> = emptyList(),
    val detectedAt: String,
    /** The scorer's own verdict. */
    val detectedIsRace: Boolean,
    val decidedBy: RaceDecider,
    val override: RaceVerdict? = null
)

/** Context for [detectRace]. Mirrors race.ts#RaceContext. */
@Serializable
data class RaceContext(
    val profile: AthleteProfile,
    /** Other activities, for the rolling 56-day best VDOT. */
    val history: List<Activity>? = null,
    /** Durable race results, which extend the rolling best past the raw prune. */
    val raceResults: List<RaceResult>? = null
)

/** The race fields anchor recalibration reads. Mirrors the `Pick<RaceResult, ...>` in race.ts. */
@Serializable
data class RaceAnchorRef(val activityId: String, val date: String, val vdot: Double, val isRace: Boolean)

/** Mirrors race.ts#AnchorRecalibration. */
@Serializable
data class AnchorRecalibration(
    /** `race`: a confirmed race beat the anchor; `break`: a finished break lowered it (DRF4 Table 9.1). */
    val kind: AnchorRecalibrationKind,
    /** The race's activity id; null for `break`. */
    val activityId: String?,
    /** The race's date; for `break`, the day the anchor was last set (null when unknown). */
    val date: String?,
    /** The anchor VDOT before recalibration (0 when there was none). */
    val fromVdot: Double,
    val vdot: Double,
    /** `thresholdSpeedFromVdot(vdot)`, [RECALIBRATED_THRESHOLD_DP] dp. */
    val thresholdSpeedMps: Double,
    /** The Table 9.1 factor applied to the chosen source (1 when no break of 6+ days). */
    val breakFactor: Double,
    /** Longest finished gap with no logged training since the chosen source, days (0 when none counted). */
    val gapDays: Int
)

/** Mirrors race.ts#AnchorRecalibration `kind`. */
@Serializable
enum class AnchorRecalibrationKind {
    @SerialName("race")
    RACE,

    @SerialName("break")
    BREAK
}

private fun paceTrusted(a: Activity): Boolean = !a.trainer && !a.manual && a.sportType != SportType.TREADMILL_RUN

/** JS `Date.parse` for the ISO forms Stride stores (offset, `Z`, or none = UTC). */
internal fun isoToEpochMs(iso: String): Long = parseIsoInstant(iso)?.toEpochMilliseconds() ?: 0L

/** VDOT of an effort if its pace can be trusted, else 0. Mirrors race.ts#raceEffortVdot. */
fun raceEffortVdot(a: Activity): Double {
    if (a.sportType !in RUN_TYPES || !paceTrusted(a)) return 0.0
    if (a.distance <= 0 || a.movingTime < MIN_VDOT_EFFORT_SEC) return 0.0
    return vdotFromEffort(a.distance, a.movingTime)
}

/** The best trusted VDOT (>= 10 min efforts) in the window before [a]'s start. */
private fun rollingBestVdot(a: Activity, ctx: RaceContext): Double {
    val start = isoToEpochMs(a.startDate)
    val from = start - RACE_VDOT_WINDOW_DAYS * MS_PER_DAY
    fun inWindow(iso: String): Boolean {
        val t = isoToEpochMs(iso)
        return t in from until start
    }
    var best = 0.0
    for (h in ctx.history.orEmpty()) {
        if (h.id == a.id || !inWindow(h.startDate) || h.movingTime < MIN_BEST_EFFORT_SEC) continue
        val v = raceEffortVdot(h)
        if (v > best) best = v
    }
    for (r in ctx.raceResults.orEmpty()) {
        if (r.activityId == a.id || !inWindow(r.startDate) || r.movingTime < MIN_BEST_EFFORT_SEC) continue
        if (r.vdot > best) best = r.vdot
    }
    return best
}

/** "5k", "half marathon": the standard race distance within 2% of [meters]; null without one. Mirrors race.ts#standardDistanceLabel. */
fun standardDistanceLabel(meters: Double): String? = nearestStandard(meters)?.label

private fun nearestStandard(distanceM: Double): StandardDistance? =
    STANDARD_RACE_DISTANCES.firstOrNull { kotlin.math.abs(distanceM - it.meters) <= it.meters * STANDARD_DISTANCE_TOLERANCE }

private fun nameSignal(name: String): RaceSignal? {
    val strong = STRONG_KEYWORDS.filter { (_, re) -> re.containsMatchIn(name) }.map { it.first }
    if (strong.isNotEmpty()) {
        return RaceSignal(RaceSignalKind.NAME, RaceSignalWeights.NAME_STRONG, "Name suggests a race (${strong.joinToString(", ")})")
    }
    if (WEAK_KEYWORDS.any { it.containsMatchIn(name) }) {
        return RaceSignal(RaceSignalKind.NAME, RaceSignalWeights.NAME_WEAK, "Name mentions a race distance")
    }
    return null
}

private fun Double.js0(): String = jsRound(this).toLong().toString()

private const val PERCENT = 100

@Suppress("ReturnCount")
private fun intensitySignal(a: Activity, profile: AthleteProfile): RaceSignal? {
    val minutes = a.movingTime / 60
    if (minutes <= 0) return null
    val durationText = "${minutes.js0()}-minute effort"
    val lthr = resolveLthr(profile)
    val avgHr = a.averageHeartrate
    if (avgHr.truthy() && lthr.truthy()) {
        val frac = avgHr!! / lthr!!
        if (frac >= interpolate(minutes, HR_RACE_FLOOR)) {
            return RaceSignal(
                RaceSignalKind.INTENSITY,
                RaceSignalWeights.INTENSITY,
                "Average HR ${avgHr.js0()} is ${(frac * PERCENT).js0()}% of LTHR (${lthr.js0()}): race effort for a $durationText"
            )
        }
        return null
    }
    val threshold = resolveThresholdSpeed(profile)
    if (!paceTrusted(a) || !threshold.truthy() || a.distance <= 0) return null
    val ratio = a.distance / a.movingTime / threshold!!
    if (ratio >= interpolate(minutes, PACE_RACE_FLOOR)) {
        return RaceSignal(
            RaceSignalKind.INTENSITY,
            RaceSignalWeights.INTENSITY,
            "Pace is ${(ratio * PERCENT).js0()}% of threshold speed: race effort for a $durationText"
        )
    }
    return null
}

@Suppress("ReturnCount", "ComplexCondition") // mirrors the TS early returns and its weekend-morning test
private fun weekendSignal(a: Activity): RaceSignal? {
    val local = a.startDateLocal
    if (local == null || local.length < 13) return null
    val date = runCatching { LocalDate.parse(local.take(10)) }.getOrNull() ?: return null
    val dow = date.dayOfWeek.isoDayNumber % 7 // Sunday = 0, like JS getUTCDay
    val hour = local.substring(11, 13).toIntOrNull() ?: return null
    if ((dow == 0 || dow == 6) && hour >= WEEKEND_FROM_HOUR && hour < WEEKEND_TO_HOUR) {
        return RaceSignal(
            RaceSignalKind.WEEKEND,
            RaceSignalWeights.WEEKEND,
            "Weekend-morning start (${WEEKDAYS[dow]} ${local.substring(11, minOf(16, local.length))})"
        )
    }
    return null
}

/**
 * Scores how likely [activity] was a race. Pure and deterministic. Mirrors race.ts#detectRace.
 */
@Suppress("CyclomaticComplexMethod")
fun detectRace(activity: Activity, context: RaceContext): RaceDetection {
    if (activity.sportType !in RUN_TYPES) {
        return RaceDetection(score = 0.0, isRace = false, reasons = emptyList(), signals = emptyList(), vdot = 0.0)
    }
    val signals = mutableListOf<RaceSignal>()
    val trusted = paceTrusted(activity)

    if (activity.isRaceFlagged == true || activity.stravaWorkoutType == 1) {
        signals += RaceSignal(RaceSignalKind.FLAG, RaceSignalWeights.FLAG, "Marked as a race by the source (Strava/Garmin)")
    }

    nameSignal(activity.name)?.let { signals += it }

    if (trusted) {
        nearestStandard(activity.distance)?.let { std ->
            signals += RaceSignal(
                RaceSignalKind.DISTANCE,
                RaceSignalWeights.DISTANCE,
                "Distance ${toFixedString(activity.distance / 1000, 2)} km is within 2% of a ${std.label}"
            )
        }
    }

    val vdot = raceEffortVdot(activity)
    if (vdot > 0) {
        val best = rollingBestVdot(activity, context)
        if (best > 0) {
            val ratio = vdot / best
            val weight = when {
                ratio >= NEAR_BEST_RATIO -> RaceSignalWeights.VDOT_NEAR_BEST
                ratio >= CLOSE_RATIO -> RaceSignalWeights.VDOT_CLOSE
                else -> 0.0
            }
            if (weight > 0) {
                signals += RaceSignal(
                    RaceSignalKind.VDOT,
                    weight,
                    "Effort VDOT ${toFixedString(vdot, 1)} is ${(ratio * PERCENT).js0()}% of the $RACE_VDOT_WINDOW_DAYS-day best " +
                        "(${toFixedString(best, 1)})"
                )
            }
        }
    }

    intensitySignal(activity, context.profile)?.let { signals += it }

    if (activity.movingTime > 0 && activity.elapsedTime >= activity.movingTime) {
        if (activity.elapsedTime - activity.movingTime <= activity.movingTime * GAP_FRACTION) {
            signals += RaceSignal(RaceSignalKind.GAP, RaceSignalWeights.GAP, "Barely stopped: elapsed time within 2% of moving time")
        }
    }

    weekendSignal(activity)?.let { signals += it }

    // Stable sort: strongest first, ties keep the table order above.
    val ordered = signals.sortedByDescending { it.weight }
    val score = toFixed(minOf(1.0, ordered.fold(0.0) { acc, s -> acc + s.weight }), 3)
    return RaceDetection(
        score = score,
        isRace = score >= RACE_SCORE_THRESHOLD,
        reasons = ordered.map { it.reason },
        signals = ordered,
        vdot = toFixed(vdot, 1)
    )
}

/** Builds the durable record for one scored activity. Mirrors race.ts#toRaceResult. */
fun toRaceResult(activity: Activity, detection: RaceDetection, detectedAt: String): RaceResult = RaceResult(
    activityId = activity.id,
    date = DateKeys.toDateKey(activity.startDateLocal ?: activity.startDate),
    startDate = activity.startDate,
    name = activity.name,
    source = activity.source,
    sportType = activity.sportType,
    distance = activity.distance,
    movingTime = activity.movingTime,
    elapsedTime = activity.elapsedTime,
    vdot = detection.vdot,
    score = detection.score,
    isRace = detection.isRace,
    reasons = detection.reasons,
    detectedAt = detectedAt
)

/** Context for [detectRaceResults]: [RaceContext] without the history, plus overridden ids. */
@Serializable
data class RaceResultsContext(
    val profile: AthleteProfile,
    val raceResults: List<RaceResult>? = null,
    val overriddenIds: List<String>? = null
)

/**
 * Scores every run in [activities] and returns the records worth persisting: races, near-misses
 * (`score >= RACE_CANDIDATE_SCORE`) and anything the user has overridden. Each run's own list is its
 * rolling-best history. Sorted by start then activity id. Mirrors race.ts#detectRaceResults.
 */
fun detectRaceResults(activities: List<Activity>, context: RaceResultsContext, detectedAt: String): List<RaceResult> {
    val overridden = context.overriddenIds.orEmpty().toSet()
    val ctx = RaceContext(profile = context.profile, history = activities, raceResults = context.raceResults)
    return activities.asSequence()
        .filter { it.sportType in RUN_TYPES }
        .mapNotNull { a ->
            val d = detectRace(a, ctx)
            if (d.isRace || d.score >= RACE_CANDIDATE_SCORE || a.id in overridden) toRaceResult(a, d, detectedAt) else null
        }
        .sortedWith(compareBy<RaceResult> { it.startDate }.thenBy { it.activityId })
        .toList()
}

/**
 * Applies user overrides to scorer results. An override always wins; overrides with no stored result are
 * ignored here. Mirrors race.ts#resolveRaceResults.
 */
fun resolveRaceResults(results: List<RaceResult>, overrides: List<RaceOverride>): List<ResolvedRaceResult> {
    val byId = overrides.associate { it.activityId to it.verdict }
    return results.map { r ->
        val override = byId[r.activityId]
        ResolvedRaceResult(
            activityId = r.activityId,
            date = r.date,
            startDate = r.startDate,
            name = r.name,
            source = r.source,
            sportType = r.sportType,
            distance = r.distance,
            movingTime = r.movingTime,
            elapsedTime = r.elapsedTime,
            vdot = r.vdot,
            score = r.score,
            isRace = if (override != null) override == RaceVerdict.CONFIRMED else r.isRace,
            reasons = r.reasons,
            detectedAt = r.detectedAt,
            detectedIsRace = r.isRace,
            decidedBy = if (override != null) RaceDecider.USER else RaceDecider.SCORER,
            override = override
        )
    }
}

/**
 * The profile's current VDOT anchor by the one precedence rule of [resolveThresholdAnchor] (PLAN-004): a threshold
 * pace wins (its implied VDOT), else the resolved profile VDOT; 0 when neither is set. Mirrors race.ts#currentAnchorVdot.
 */
fun currentAnchorVdot(profile: AthleteProfile): Double = resolveThresholdAnchor(profile)?.vdot ?: 0.0

/** Decimal places of a recalibrated threshold speed (1e-4 m/s ~ 0.015 VDOT). Mirrors race.ts#RECALIBRATED_THRESHOLD_DP. */
const val RECALIBRATED_THRESHOLD_DP = 4

/** The latest day on or before [asOfKey] with logged training, or null. Mirrors race.ts#lastTrainingDayKey. */
fun lastTrainingDayKey(dailyLoads: List<TrainingDay>, asOfKey: String): String? {
    var last: String? = null
    for (d in dailyLoads) {
        if (!(d.durationSec > 0)) continue
        val k = DateKeys.toDateKey(d.date)
        if (k <= asOfKey && (last == null || k > last)) last = k
    }
    return last
}

private data class Chosen(val vdot: Double, val breakFactor: Double, val gapDays: Int)

/**
 * Recalibrates the VDOT/threshold anchors from races and finished breaks, following [resolveCurrentVdot] (PLAN-004):
 * the current anchor (1 dp, dated `anchorsUpdatedAt`) and the best confirmed race within
 * [RACE_RECALIBRATION_WINDOW_DAYS] of [asOfDate] each get the Table 9.1 factor for the longest gap with no training
 * since their date (measured only up to the last training day, so ongoing breaks never compound; undated anchors and
 * no [dailyLoads] mean no factor). The race wins only when it beats the post-break anchor, so one slow race never
 * lowers it; a break alone gives kind `break`. Null when the anchor VDOT would not change.
 * Mirrors race.ts#recalibrateAnchorsFromRaces.
 */
@Suppress("LoopWithTooManyJumpStatements", "CyclomaticComplexMethod") // mirrors the TS branch for branch
fun recalibrateAnchorsFromRaces(
    profile: AthleteProfile,
    races: List<RaceAnchorRef>,
    asOfDate: String,
    dailyLoads: List<TrainingDay> = emptyList()
): AnchorRecalibration? {
    val asOfKey = DateKeys.toDateKey(asOfDate)
    val from = DateKeys.addDays(asOfKey, -RACE_RECALIBRATION_WINDOW_DAYS)
    var best: RaceAnchorRef? = null
    for (r in races) {
        if (!r.isRace || r.vdot <= 0) continue
        if (r.date < from || DateKeys.daysBetween(r.date, asOfKey) < 0) continue
        if (best == null || r.vdot > best.vdot) best = r
    }

    // Finished breaks only: measure gaps up to the last training day.
    val breakAsOf = lastTrainingDayKey(dailyLoads, asOfKey)
    fun afterBreak(vdot: Double, date: String?): Chosen {
        // An anchor set since the last training day has no break after it.
        val until = breakAsOf ?: asOfKey
        val res = resolveCurrentVdot(
            ResolveVdotInput(
                asOf = if (date != null && date > until) date else until,
                profile = VdotProfileInput(vdot, date),
                dailyLoads = if (breakAsOf == null) emptyList() else dailyLoads
            )
        )
        val adj = res.adjustments.find { it.kind == VdotAdjustmentKind.DETRAINING }
        return Chosen(res.vdot ?: 0.0, adj?.factor ?: 1.0, adj?.gapDays ?: 0)
    }

    val current = toFixed(currentAnchorVdot(profile), 1)
    val anchorDate = profile.anchorsUpdatedAt?.takeIf { it.isNotEmpty() }?.let(DateKeys::toDateKey)
    val anchor = if (current > 0) afterBreak(current, anchorDate) else null

    if (best != null) {
        val race = afterBreak(best.vdot, DateKeys.toDateKey(best.date))
        if (race.vdot > (anchor?.vdot ?: 0.0)) {
            return recalibration(AnchorRecalibrationKind.RACE, best.activityId, best.date, current, race)
        }
    }
    if (anchor != null && anchor.vdot < current) {
        return recalibration(AnchorRecalibrationKind.BREAK, null, anchorDate, current, anchor)
    }
    return null
}

private fun recalibration(
    kind: AnchorRecalibrationKind,
    activityId: String?,
    date: String?,
    fromVdot: Double,
    chosen: Chosen
): AnchorRecalibration? {
    if (chosen.vdot <= 0 || chosen.vdot == fromVdot) return null
    return AnchorRecalibration(
        kind = kind,
        activityId = activityId,
        date = date,
        fromVdot = fromVdot,
        vdot = chosen.vdot,
        thresholdSpeedMps = toFixed(thresholdSpeedFromVdot(chosen.vdot), RECALIBRATED_THRESHOLD_DP),
        breakFactor = chosen.breakFactor,
        gapDays = chosen.gapDays
    )
}
