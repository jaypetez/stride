package org.stride.core.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StepBar
import org.stride.core.designsystem.component.StepBars
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.today.TodayStep

/** The shared-element keys of one session, the same on Today, Plan and the session page. */
object SessionKeys {
    fun hero(date: String, index: Int) = "session/$date/$index"
}

/**
 * A session's shape on a hero: lime where the work is, quiet elsewhere. A run without hard work is lit from end to end,
 * lower, so an easy day still looks like a run. [spoken] says the session in words.
 */
@Composable
fun SessionBars(steps: List<TodayStep>, spoken: String, modifier: Modifier = Modifier, height: Dp = 52.dp) {
    if (steps.isEmpty()) return
    val lit = StrideTheme.colors.achievement
    val hasWork = steps.any { it.isWork }
    StepBars(
        steps = steps.map { s ->
            val bar = StepBar(durationSec = s.weight, intensity = s.intensity.toFloat())
            if (s.isWork || !hasWork) bar.copy(color = lit) else bar
        },
        contentDescription = spoken,
        modifier = modifier,
        height = if (hasWork) height else height / 2
    )
}
