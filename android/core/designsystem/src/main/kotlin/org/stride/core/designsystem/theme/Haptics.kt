package org.stride.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/** Stride's touch vocabulary. The system's own touch-feedback setting turns all of it off. */
@Stable
class StrideHaptics internal constructor(private val feedback: HapticFeedback) {
    /** Scrubbing a chart onto the next day, a stepper step, picking a segment. */
    fun tick() = feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)

    /** Something got done: a session marked, a check-in saved, a new record. */
    fun confirm() = feedback.performHapticFeedback(HapticFeedbackType.Confirm)

    /** Something was refused, e.g. a move the guardrails block. */
    fun reject() = feedback.performHapticFeedback(HapticFeedbackType.Reject)

    /** A long press opened a menu or picked an item up. */
    fun longPress() = feedback.performHapticFeedback(HapticFeedbackType.LongPress)

    fun toggle(on: Boolean) =
        feedback.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
}

@Composable
fun rememberStrideHaptics(): StrideHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { StrideHaptics(feedback) }
}
