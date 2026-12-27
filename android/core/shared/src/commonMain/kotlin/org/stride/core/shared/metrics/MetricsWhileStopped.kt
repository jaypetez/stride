package org.stride.core.shared.metrics

import org.stride.core.science.vdot.VdotHistory

/** The metrics that say how fast to run: none is shown while a check-in stops training. The others are what was measured. */
private val TARGET_METRICS = setOf(MetricId.RACE_PREDICTION, MetricId.TRAINING_PACES)

/** Left without its value because training is stopped: a screen says that instead. Not the same as a metric without data. */
val MetricTile.stopped: Boolean get() = id in TARGET_METRICS && value == null && emptyReason == null

/** This tile while a check-in stops training: a pace or a race time is left out, anything else is as it was. */
fun MetricTile.whileStopped(): MetricTile = if (id !in TARGET_METRICS) {
    this
} else {
    copy(value = null, statusKey = null, tone = MetricTone.NEUTRAL, change = null, sparkline = emptyList(), emptyReason = null)
}

/** [whileStopped] for a metric's page. */
fun MetricDetail.whileStopped(): MetricDetail = if (id !in TARGET_METRICS) {
    this
} else {
    copy(
        from = null,
        series = emptyList(),
        headline = headline.whileStopped(),
        explanationKey = null,
        explanationValues = emptyMap()
    )
}

/** The VDOT steps with their evidence, as measured, without the goal, the predicted time and the times beside the axis. */
fun VdotHistory.whileStopped(): VdotHistory = copy(
    steps = steps.map { it.copy(goalTimeSec = null) },
    band = null,
    bandReason = null,
    goal = null,
    prediction = null,
    axis = axis?.let { a -> a.copy(ticks = a.ticks.map { it.copy(goalTimeSec = null) }) }
)
