package org.stride.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.designsystem.theme.textColor

/** From this font scale on, side-by-side layouts stack or wrap instead. */
internal const val LARGE_FONT_SCALE = 1.3f

/** One figure of a [StatRow]. [tone] colours the value; put its word in [caption]. */
@Immutable
data class StatItem(
    val label: String,
    val value: String,
    val unit: String? = null,
    val caption: String? = null,
    val tone: StrideTone? = null
)

/**
 * A few figures side by side, separated by space instead of boxes: label, big numeral, unit. Equal columns at normal
 * font sizes (two to four items fit a phone), wrapping at large ones. Each figure is one TalkBack stop.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatRow(stats: List<StatItem>, modifier: Modifier = Modifier) {
    val wraps = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    if (wraps) {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) { stats.forEach { Stat(it) } }
    } else {
        Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            stats.forEach { Stat(it, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Stat(stat: StatItem, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(text = isolated(stat.label), style = MaterialTheme.typography.labelMedium, color = muted)
        Row(modifier = Modifier.shrinkToFit(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = isolated(stat.value),
                modifier = Modifier.alignByBaseline(),
                style = StrideTheme.numerals.stat,
                color = stat.tone?.textColor() ?: MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false
            )
            if (stat.unit != null) {
                Text(
                    text = isolated(stat.unit),
                    modifier = Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        if (stat.caption != null) Text(text = isolated(stat.caption), style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

/** A pressable tonal tile: an icon, a title and an optional line under it. Put two in a Row with `weight(1f)`, or one alone. */
@Composable
fun ActionTile(
    title: String,
    onClick: () -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        color = StrideTheme.colors.control,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier.heightIn(min = 48.dp).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Column {
                Text(text = isolated(title), style = MaterialTheme.typography.titleSmall)
                if (subtitle != null) {
                    Text(
                        text = isolated(subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * A thing to tick off: a check that fills lime, [text] and an optional [supporting] line. With [onCheckedChange] the
 * whole row is a checkbox and gives a haptic; without it the row only shows its state.
 */
@Composable
fun ChecklistRow(
    text: String,
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true
) {
    val haptics = rememberStrideHaptics()
    val colors = StrideTheme.colors
    val fill by animateColorAsState(
        targetValue = if (checked) colors.achievement else colors.achievement.copy(alpha = 0f),
        animationSpec = StrideTheme.motion.effects(),
        label = CHECK_LABEL
    )
    val state = if (onCheckedChange != null) {
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox) {
            haptics.toggle(it)
            onCheckedChange(it)
        }
    } else {
        Modifier.semantics(mergeDescendants = true) { toggleableState = ToggleableState(checked) }
    }
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).then(state).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val ring = if (checked) Color.Transparent else MaterialTheme.colorScheme.outline
        Box(
            modifier = Modifier.size(24.dp).background(fill, CircleShape).border(2.dp, ring, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = colors.onAchievement,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = isolated(text), style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(
                    text = isolated(supporting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private const val CHECK_LABEL = "check"

/**
 * One choice of a few, as equal segments: the selected one is teal, bold and announced as the selected tab. Tapping the
 * selected segment does nothing. [optionTag] gives each segment its testTag.
 */
@Composable
fun <T> SegmentedSwitch(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    optionTag: ((T) -> String)? = null
) {
    val haptics = rememberStrideHaptics()
    val scheme = MaterialTheme.colorScheme
    val motion = StrideTheme.motion
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(StrideTheme.colors.control, MaterialTheme.shapes.medium)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val fill by animateColorAsState(
                targetValue = if (isSelected) scheme.secondaryContainer else scheme.secondaryContainer.copy(alpha = 0f),
                animationSpec = motion.effects(),
                label = SEGMENT_LABEL
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(fill)
                    .selectable(selected = isSelected, role = Role.Tab) {
                        if (!isSelected) {
                            haptics.tick()
                            onSelect(option)
                        }
                    }
                    .then(if (optionTag != null) Modifier.testTag(optionTag(option)) else Modifier)
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = isolated(label(option)),
                    // A long word shrinks a little at a large font instead of breaking in the middle.
                    modifier = Modifier.shrinkToFit(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

private const val SEGMENT_LABEL = "segment"
