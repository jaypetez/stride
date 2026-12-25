package org.stride.core.designsystem.chart

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import org.stride.core.designsystem.theme.StrideMotion
import org.stride.core.designsystem.theme.StrideTheme

/**
 * 0 → 1 entry progress for a chart showing [key]. Restarts when [key] changes; starts at 1 with reduced motion. Read the
 * state while drawing, so a frame redraws without recomposing.
 */
@Composable
internal fun rememberEntryProgressState(key: Any?): State<Float> {
    val motion = StrideTheme.motion
    val progress = remember(key) { Animatable(if (motion.isReduced) 1f else 0f) }
    LaunchedEffect(key, motion) { progress.animateTo(1f, motion.timed(StrideMotion.CHART_MILLIS)) }
    return progress.asState()
}

/** [rememberEntryProgressState] as a value, for charts that lay out with it. */
@Composable
internal fun rememberEntryProgress(key: Any?): Float = rememberEntryProgressState(key).value
