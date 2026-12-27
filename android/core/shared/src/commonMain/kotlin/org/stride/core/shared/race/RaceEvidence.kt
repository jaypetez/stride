package org.stride.core.shared.race

import org.stride.core.science.vdot.FUSION_LOW_VOLUME_KM
import org.stride.core.science.vdot.PREDICTION_FRESH_DAYS
import org.stride.core.science.vdot.PredictionSource
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.shared.metrics.confidenceLevelAt

private const val LOW = "low"
private const val ANCHOR = "anchor"
private const val TIME_TRIAL = "time_trial"
private const val DAYS_PER_WEEK = 7
private const val MARATHON_FROM_M = 42_000.0

/** Engineering default: a race less than half, or more than twice, as long says little about the goal race. */
private const val FAR_RATIO = 2.0

/**
 * Says plainly that the prediction at [distanceM] rests on little evidence, and why; null when the engine's own confidence
 * (its age, distance and source factors, see core:science's `predictRaces`) is medium or high. The words name only
 * what those factors, and the marathon's training volume, were worked out from.
 */
internal fun thinEvidenceText(predictions: RacePredictions, distanceM: Double): String? {
    val source = predictions.source ?: return null
    if (confidenceLevelAt(predictions, distanceM) != LOW) return null
    val lowVolume = predictions.volume?.let { it.weeklyKm < FUSION_LOW_VOLUME_KM } == true
    val why = listOfNotNull(
        "there is no recent race or time trial to go by".takeIf { source.kind == ANCHOR },
        ageText(source),
        when {
            source.kind == ANCHOR -> null
            distanceM > source.distanceM * FAR_RATIO -> "that ${effort(source)} was much shorter than this one"
            distanceM * FAR_RATIO < source.distanceM -> "that ${effort(source)} was much longer than this one"
            else -> null
        },
        "you run little each week for a marathon".takeIf { lowVolume && distanceM >= MARATHON_FROM_M }
    )
    val reasons = if (why.size < 2) why.joinToString() else "${why.dropLast(1).joinToString()} and ${why.last()}"
    return if (reasons.isEmpty()) "There is little to go on, so this is a rough guess." else "This is a rough guess: $reasons."
}

private fun effort(source: PredictionSource): String = if (source.kind == TIME_TRIAL) "time trial" else "race"

private fun ageText(source: PredictionSource): String? {
    val what = if (source.kind == ANCHOR) "your fitness number" else "the ${effort(source)} it is based on"
    val days = source.ageDays ?: return "$what has no date"
    return "$what is ${days / DAYS_PER_WEEK} weeks old".takeIf { days > PREDICTION_FRESH_DAYS }
}
