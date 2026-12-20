package org.stride.core.ui.progress

import androidx.annotation.StringRes
import org.stride.core.shared.metrics.MetricId
import org.stride.core.ui.R

/**
 * A Progress metric's display name (NAV-020): the hub tile, the metric page and the coach's subject chip (NAV-022) all
 * name a metric with it. The race estimate's page adds its distance on top (`metric_race_prediction_at`).
 */
@StringRes
fun metricNameRes(id: MetricId): Int = when (id) {
    MetricId.FORM -> R.string.metric_form
    MetricId.FITNESS -> R.string.metric_fitness
    MetricId.FATIGUE -> R.string.metric_fatigue
    MetricId.LOAD_RATIO -> R.string.metric_load_ratio
    MetricId.RESTING_HR -> R.string.metric_resting_hr
    MetricId.HRV -> R.string.metric_hrv
    MetricId.SLEEP -> R.string.metric_sleep
    MetricId.VDOT -> R.string.metric_vdot
    MetricId.RACE_PREDICTION -> R.string.metric_race_prediction
    MetricId.TRAINING_PACES -> R.string.metric_training_paces
    MetricId.WEEKLY_VOLUME -> R.string.metric_weekly_volume
    MetricId.INTENSITY -> R.string.metric_intensity
    MetricId.STREAK -> R.string.metric_streak
}
