package org.stride.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StatValueTextStyle

/** Whether the content sits on a [StrideCard] rather than on the page. */
private val LocalInCard = staticCompositionLocalOf { false }

/** The fill of a quiet tile: a step away from what it sits on. In light, that is white on the page and grey on a card. */
@Composable
internal fun tileColor(): Color {
    val scheme = MaterialTheme.colorScheme
    val light = scheme.surfaceContainerLow.luminance() > 0.5f
    return if (light && !LocalInCard.current) scheme.surfaceContainerLow else scheme.surfaceContainerHigh
}

/** A titled surface that groups related content on a screen: tier 1 of three, set off from the page by tone, not by a line. */
@Composable
fun StrideCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    val shape = MaterialTheme.shapes.large
    val body: @Composable ColumnScope.() -> Unit = {
        CompositionLocalProvider(LocalInCard provides true) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (title != null || trailing != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (title != null) {
                                Text(text = isolated(title), style = MaterialTheme.typography.titleMedium)
                            }
                            if (subtitle != null) {
                                Text(
                                    text = isolated(subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        trailing?.invoke()
                    }
                }
                content()
            }
        }
    }
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier.fillMaxWidth(), colors = colors, shape = shape, content = body)
    } else {
        Card(modifier = modifier.fillMaxWidth(), colors = colors, shape = shape, content = body)
    }
}

/**
 * A single headline metric: an optional [icon] and label, the value in Barlow Condensed with
 * its unit, and an optional caption. The icon takes the [accent] colour when one is given.
 */
@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    caption: String? = null,
    accent: Color = Color.Unspecified,
    icon: StrideIcon? = null
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = tileColor()),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (icon != null) {
                    Icon(
                        imageVector = icon.vector,
                        contentDescription = null,
                        tint = if (accent == Color.Unspecified) MaterialTheme.colorScheme.primary else accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = isolated(label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.shrinkToFit(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = isolated(value),
                    style = StatValueTextStyle,
                    color = if (accent == Color.Unspecified) MaterialTheme.colorScheme.onSurface else accent,
                    maxLines = 1
                )
                if (unit != null) {
                    Text(
                        text = isolated(unit),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
            }
            if (caption != null) {
                Text(
                    text = isolated(caption),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
