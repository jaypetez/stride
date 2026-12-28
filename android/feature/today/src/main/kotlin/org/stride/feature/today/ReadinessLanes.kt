package org.stride.feature.today

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.RangeLane
import org.stride.core.designsystem.component.RangeLaneScale
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.science.wellness.ReadinessSignalId
import org.stride.core.science.wellness.ReadinessSignalStatus
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.readiness.ReadinessSignalModel

@get:StringRes
internal val ReadinessSignalId.shortLabel: Int
    get() = when (this) {
        ReadinessSignalId.RESTING_HR -> R.string.today_resting_hr
        ReadinessSignalId.HRV -> R.string.today_hrv_week
        ReadinessSignalId.SLEEP -> R.string.today_sleep
        ReadinessSignalId.LOAD -> R.string.today_recent_load
        ReadinessSignalId.SELF_REPORT -> R.string.today_feel_label
    }

/** The metric page behind a signal; null when it has none. */
internal val ReadinessSignalId.metric: MetricId?
    get() = when (this) {
        ReadinessSignalId.RESTING_HR -> MetricId.RESTING_HR
        ReadinessSignalId.HRV -> MetricId.HRV
        ReadinessSignalId.SLEEP -> MetricId.SLEEP
        ReadinessSignalId.LOAD -> MetricId.FATIGUE
        ReadinessSignalId.SELF_REPORT -> null
    }

@get:StringRes
internal val ReadinessVerdict.title: Int
    get() = when (this) {
        ReadinessVerdict.READY -> R.string.readiness_ready
        ReadinessVerdict.WATCH -> R.string.readiness_watch
        ReadinessVerdict.EASE -> R.string.readiness_ease
        ReadinessVerdict.UNKNOWN -> R.string.readiness_unknown
    }

internal val ReadinessVerdict.tone: StrideTone
    get() = when (this) {
        ReadinessVerdict.READY -> StrideTone.Positive
        ReadinessVerdict.WATCH, ReadinessVerdict.EASE -> StrideTone.Caution
        ReadinessVerdict.UNKNOWN -> StrideTone.Neutral
    }

/** One signal as a lane: its value, and where that sits in the runner's own normal band. */
@Composable
internal fun SignalLane(signal: ReadinessSignalModel, modifier: Modifier = Modifier, showRange: Boolean = false) {
    val position = signal.trackPosition
    val progress = signal.progress
    RangeLane(
        label = stringResource(signal.id.shortLabel),
        valueText = signal.value?.substringBefore(" (") ?: stringResource(R.string.today_no_reading),
        status = if (progress != null) stringResource(R.string.readiness_learning, progress) else statusText(signal, showRange),
        // The engine places the value on its own track; the lane draws the same band and dot.
        scale = position?.let { RangeLaneScale(it, ReadinessScreenModel.BAND_START, ReadinessScreenModel.BAND_END) },
        modifier = modifier,
        tone = when (signal.status) {
            ReadinessSignalStatus.NORMAL -> StrideTone.Positive
            ReadinessSignalStatus.STRAINED -> StrideTone.Caution
            ReadinessSignalStatus.NO_DATA -> StrideTone.Neutral
        }
    )
}

@Composable
private fun statusText(signal: ReadinessSignalModel, showRange: Boolean): String {
    val normal = signal.normal?.takeIf { showRange } ?: return signal.statusWord
    return stringResource(R.string.readiness_status_range, signal.statusWord, normal)
}

/** The verdict in words, with its colour as the second cue. */
@Composable
internal fun VerdictRow(model: ReadinessScreenModel, rest: Boolean, runBehind: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val title = when {
                rest -> R.string.readiness_rest
                model.waitingForToday -> R.string.readiness_waiting
                else -> model.verdict.title
            }
            // The engine's sentence for a normal day ends in "Train as planned", which is over once the runner ran.
            val normal = runBehind && !rest && model.verdict == ReadinessVerdict.READY
            Text(text = stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (normal) stringResource(R.string.readiness_normal) else model.headline,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // While it waits, the title is the verdict: the pill would only repeat it.
        val word = if (rest) stringResource(R.string.today_rest_word) else model.word.takeIf { !model.waitingForToday }
        if (word != null) StatusPill(text = word, color = model.verdict.tone.markColor())
    }
}

/** The signals of the Today card: all that are outside the runner's range, whatever they are, then last night's others. */
internal val ReadinessScreenModel.cardSignals: List<ReadinessSignalModel>
    get() = signals.filter { it.isOut || (it.id in BODY_SIGNALS && (it.value != null || it.progress != null)) }

internal val ReadinessSignalModel.isOut: Boolean get() = status == ReadinessSignalStatus.STRAINED

private val BODY_SIGNALS = listOf(ReadinessSignalId.RESTING_HR, ReadinessSignalId.HRV, ReadinessSignalId.SLEEP)
