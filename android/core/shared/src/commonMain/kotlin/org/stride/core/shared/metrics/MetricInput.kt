package org.stride.core.shared.metrics

import kotlin.math.abs
import kotlin.math.ln
import kotlinx.serialization.Serializable
import org.stride.core.science.model.Activity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsMathRound
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.VdotFreshness
import org.stride.core.science.vdot.VdotHistory
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.science.zones.PolarizedSeconds
import org.stride.core.science.zones.activityZoneSeconds

/*
 * NAV-002: the plain-data input `metricTiles` / `metricDetail` read, ported from
 * packages/core/src/metrics/input.ts (NAV-001). It holds only what the engine already computes (daily loads,
 * wellness, each day's easy/moderate/hard time, the VDOT history steps, the resolved VDOT and the fused prediction).
 * metric-tiles.json records it per case, so the golden test decodes it straight into these types.
 */

/** One day's training time by intensity (`activityZoneSeconds`, summed over the day's activities). */
@Serializable
data class MetricIntensityDay(
    /** YYYY-MM-DD (local), the day the activities count in. */
    val date: String,
    val easySec: Double,
    val moderateSec: Double,
    val hardSec: Double
)

/** One day's running distance: runs of every kind, no other sport. */
@Serializable
data class MetricRunDay(
    /** YYYY-MM-DD (local). */
    val date: String,
    val distanceM: Double
)

/** A VDOT step: the value from [date] until the next step (`VdotHistory.steps`). */
@Serializable
data class MetricVdotStep(val date: String, val vdot: Double)

/** The resolved current VDOT's provenance (`resolveCurrentVdot`). */
@Serializable
data class MetricVdotNow(val source: VdotSource, val ageDays: Int, val freshness: VdotFreshness)

/** The fused prediction at the tile's distance (`predictionRangeAt`) and its confidence (`high` / `medium` / `low`). */
@Serializable
data class MetricPrediction(
    val distanceM: Double,
    val medianSec: Double,
    val lowSec: Double,
    val highSec: Double,
    val confidence: String
)

/** Everything the metric tiles read. Plain data. */
@Serializable
data class MetricInput(
    val dailyLoads: List<DailyLoad> = emptyList(),
    val wellness: List<WellnessDay> = emptyList(),
    val intensity: List<MetricIntensityDay> = emptyList(),
    /** Sets the fitness tile's CTL ramp cap (`ctlRampCap`). */
    val experienceLevel: ExperienceLevel = ExperienceLevel.INTERMEDIATE,
    val vdotSteps: List<MetricVdotStep> = emptyList(),
    val vdotNow: MetricVdotNow? = null,
    val prediction: MetricPrediction? = null,
    /**
     * The runs' distance by day. When given, the weekly-volume tile counts it instead of the daily loads' distance,
     * which holds every sport, so the tile equals the week review and the plan. Loads still count every sport.
     */
    val runDays: List<MetricRunDay>? = null
)

/**
 * Each day's easy/moderate/hard seconds, oldest first: every activity, as the coach's weekly intensity split
 * (`zoneDistribution`) counts them. Mirrors input.ts#intensityDays.
 */
fun metricIntensityDays(activities: List<Activity>, profile: AthleteProfile): List<MetricIntensityDay> =
    metricIntensityDays(activities.map { DateKeys.toDateKey(it.startDateLocal ?: it.startDate) to activityZoneSeconds(it, profile) })

/**
 * Each day's easy/moderate/hard seconds from each activity's local date and split, oldest first: the per-day sums
 * rounded once, as [metricIntensityDays] over the activities. The Progress hub feeds it the stored splits (NAV-005).
 */
fun metricIntensityDays(splits: List<Pair<String, PolarizedSeconds>>): List<MetricIntensityDay> {
    val byDate = LinkedHashMap<String, DoubleArray>()
    for ((date, z) in splits) {
        val day = byDate.getOrPut(date) { DoubleArray(INTENSITY_BUCKETS) }
        day[0] += z.easy
        day[1] += z.moderate
        day[2] += z.hard
    }
    return byDate.entries
        .map { (date, d) -> MetricIntensityDay(date, jsMathRound(d[0]), jsMathRound(d[1]), jsMathRound(d[2])) }
        .sortedBy { it.date }
}

private const val INTENSITY_BUCKETS = 3

/**
 * The prediction at [goalDistanceM] (10k when 0 or less), with the confidence of the standard distance nearest it
 * in log terms. Mirrors input.ts#metricPrediction.
 */
fun metricPrediction(predictions: RacePredictions?, goalDistanceM: Double): MetricPrediction? {
    if (predictions == null) return null
    val distanceM = if (goalDistanceM > 0) goalDistanceM else METRIC_DEFAULT_PREDICTION_M
    val range = predictionRangeAt(predictions, distanceM) ?: return null
    val confidence = confidenceLevelAt(predictions, distanceM) ?: return null
    return MetricPrediction(distanceM, range.medianSec, range.lowSec, range.highSec, confidence)
}

/** The confidence (`high` / `medium` / `low`) of the standard distance nearest [distanceM] in log terms; the shorter on a tie. */
internal fun confidenceLevelAt(predictions: RacePredictions, distanceM: Double): String? =
    predictions.predictions.minByOrNull { abs(ln(it.meters / distanceM)) }?.confidenceLevel

/** The resolver's provenance, when it resolved a VDOT. */
fun metricVdotNow(resolution: VdotResolution?): MetricVdotNow? {
    val source = resolution?.source ?: return null
    val ageDays = resolution.ageDays ?: return null
    val freshness = resolution.freshness ?: return null
    return MetricVdotNow(source, ageDays, freshness)
}

/** Gathers the plain [MetricInput] from already-computed engine outputs. Mirrors input.ts#buildMetricInput. */
@Suppress("LongParameterList") // the engine outputs the tiles read, one argument each
fun buildMetricInput(
    profile: AthleteProfile,
    activities: List<Activity>,
    dailyLoads: List<DailyLoad>,
    wellness: List<WellnessDay>,
    vdotHistory: VdotHistory?,
    vdotResolution: VdotResolution?,
    predictions: RacePredictions?,
    goalDistanceM: Double,
    intensity: List<MetricIntensityDay> = metricIntensityDays(activities, profile)
): MetricInput = MetricInput(
    dailyLoads = dailyLoads,
    wellness = wellness,
    intensity = intensity,
    experienceLevel = profile.experienceLevel,
    vdotSteps = vdotHistory?.steps.orEmpty().map { MetricVdotStep(it.date, it.vdot) },
    vdotNow = metricVdotNow(vdotResolution),
    prediction = metricPrediction(predictions, goalDistanceM)
)
