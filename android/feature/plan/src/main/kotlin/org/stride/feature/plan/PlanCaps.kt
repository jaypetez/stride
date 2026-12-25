package org.stride.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.plan.CapStatus
import org.stride.core.science.plan.VisualZone
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem

/** A "why?" link to a section of the bundled methods page (PLAN-066); a text button, at least 48 dp tall. */
@Composable
internal fun WhyLink(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    StrideTextButton(text = text, onClick = onClick, modifier = modifier)
}

/** A pace band's plain name. */
@Composable
internal fun VisualZone.label(): String = stringResource(
    when (this) {
        VisualZone.E -> R.string.plan_pace_easy
        VisualZone.M -> R.string.plan_pace_marathon
        VisualZone.T -> R.string.plan_pace_threshold
        VisualZone.I -> R.string.plan_pace_interval
        VisualZone.R -> R.string.plan_pace_repetition
    }
)

@Composable
private fun CapStatus.words(): String = stringResource(
    when (this) {
        CapStatus.UNDER -> R.string.plan_caps_under
        CapStatus.AT -> R.string.plan_caps_at
        CapStatus.OVER -> R.string.plan_caps_over
    }
)

/** How much hard running the week holds: the longest session at each pace it uses, and the long run, by their limits. */
@Composable
internal fun CapsCard(caps: CapsVisual, onWhy: (MethodsAnchor) -> Unit, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val km = { v: Double -> Format.distanceWithUnit(v * METRES_PER_KM, units, 1) }
    val easy = caps.caps.zones.firstOrNull { it.status == null }
    StrideCard(
        modifier = modifier.testTag("plan.caps"),
        title = stringResource(R.string.plan_caps_title),
        subtitle = easy?.let { stringResource(R.string.plan_caps_easy, Format.number(it.sharePct, 0)) }
    ) {
        caps.caps.zones.forEach { z ->
            val status = z.status
            val session = z.sessionKm ?: 0.0
            if (status != null && session > 0) {
                CapRow(
                    name = z.zone.label(),
                    value = stringResource(R.string.plan_caps_value, km(session), km(z.capKm ?: 0.0)),
                    status = status.words(),
                    fraction = z.capKm?.takeIf { it > 0 }?.let { session / it },
                    color = StrideTheme.colors.zones.getOrNull(z.zoneIndex) ?: MaterialTheme.colorScheme.primary
                )
            }
        }
        caps.caps.long?.let { long ->
            CapRow(
                name = stringResource(R.string.plan_caps_long),
                value = stringResource(R.string.plan_caps_value, km(long.km), km(long.capKm)),
                status = long.status.words(),
                fraction = if (long.capKm > 0) long.km / long.capKm else null,
                color = StrideTheme.colors.zones.first()
            )
        }
        WhyLink(stringResource(R.string.plan_why_caps)) { onWhy(MethodsAnchor.CAPS) }
    }
}

private const val METRES_PER_KM = 1_000.0

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapRow(name: String, value: String, status: String, fraction: Double?, color: Color) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = isolated(name), style = MaterialTheme.typography.titleSmall)
            MutedText(stringResource(R.string.plan_caps_row, value, status))
        }
        LinearProgressIndicator(
            progress = { (fraction ?: 0.0).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }
}
