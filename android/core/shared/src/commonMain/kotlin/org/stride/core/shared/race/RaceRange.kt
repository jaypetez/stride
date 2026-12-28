package org.stride.core.shared.race

import kotlinx.serialization.Serializable

/**
 * Where the predicted range and the goal sit on one lane, 0 (fastest) to 1 (slowest), for both apps' race pages. A place to draw
 * at, not a number to read: the texts are the prediction's and the goal's own.
 */
@Serializable
data class RaceRange(
    val low: Double,
    val median: Double,
    val high: Double,
    /** Null without a goal time. */
    val goal: Double? = null
) {
    companion object {
        /** Room at each end, as a part of the span, so a label has somewhere to stand. */
        private const val PAD = 0.12

        fun of(prediction: CockpitPrediction, goalSec: Double?): RaceRange {
            val fastest = minOf(prediction.lowSec, goalSec ?: prediction.lowSec)
            val slowest = maxOf(prediction.highSec, goalSec ?: prediction.highSec)
            val pad = ((slowest - fastest) * PAD).coerceAtLeast(1.0)
            fun at(seconds: Double) = ((seconds - fastest + pad) / (slowest - fastest + 2 * pad)).coerceIn(0.0, 1.0)
            return RaceRange(at(prediction.lowSec), at(prediction.medianSec), at(prediction.highSec), goalSec?.let(::at))
        }
    }
}
