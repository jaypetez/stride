package org.stride.core.designsystem.chart

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt

/**
 * Makes a chart's one TalkBack node adjustable, as a slider is: swiping up or down (or the volume keys) moves through
 * its [count] values one at a time and reads [valueText] of each, so a long series needs no node per point (RVP-019).
 * It starts at the latest value while nothing is [selected]. A chart of one value has nothing to step through.
 */
fun SemanticsPropertyReceiver.chartValues(count: Int, selected: Int?, onSelect: (Int) -> Unit, valueText: (Int) -> String) {
    if (count < 2) return
    val at = (selected ?: (count - 1)).coerceIn(0, count - 1)
    stateDescription = valueText(at)
    progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..(count - 1).toFloat(), steps = count - 2)
    setProgress { target ->
        val next = stepTo(at, target, count)
        if (next != at) onSelect(next)
        next != at
    }
}

/** The value [target] asks for. A step too small to reach the next value still moves one. */
internal fun stepTo(at: Int, target: Float, count: Int): Int {
    if (target.isNaN()) return at
    val last = count - 1
    val nearest = target.coerceIn(0f, last.toFloat()).roundToInt()
    return when {
        nearest != at -> nearest
        target > at -> (at + 1).coerceAtMost(last)
        target < at -> (at - 1).coerceAtLeast(0)
        else -> at
    }
}
