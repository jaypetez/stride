package org.stride.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.R
import org.stride.core.designsystem.icon.StrideArt
import org.stride.core.designsystem.icon.StrideArtImage
import org.stride.core.designsystem.theme.StrideTheme

/**
 * Nothing to show yet, with an optional action to fix that. Shows [icon] inside an empty track, or the older Fluent
 * Emoji [art] when a screen still asks for it.
 */
@Composable
fun EmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    art: StrideArt? = null,
    icon: ImageVector = Icons.Outlined.DirectionsRun,
    actionLabel: String? = null,
    onAction: () -> Unit = {}
) {
    MessageState(
        graphic = {
            if (art != null) {
                StrideArtImage(art = art)
            } else {
                TrackGraphic(icon = icon)
            }
        },
        title = title,
        message = message,
        modifier = modifier,
        actionLabel = actionLabel,
        onAction = onAction
    )
}

/** Something went wrong; offer a retry. */
@Composable
fun ErrorState(
    message: String,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.ds_error_title),
    retryLabel: String? = stringResource(R.string.ds_error_retry),
    onRetry: () -> Unit = {}
) {
    MessageState(
        graphic = {
            Icon(
                imageVector = Icons.Outlined.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp)
            )
        },
        title = title,
        message = message,
        modifier = modifier,
        actionLabel = retryLabel,
        onAction = onRetry
    )
}

/** Centered progress indicator with an optional label. */
@Composable
fun LoadingState(modifier: Modifier = Modifier, label: String? = null) {
    val loadingText = stringResource(R.string.ds_loading)
    Box(modifier = modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = label ?: loadingText })
            if (label != null) {
                Text(
                    text = isolated(label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MessageState(
    graphic: @Composable () -> Unit,
    title: String,
    message: String,
    actionLabel: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        graphic()
        Text(text = isolated(title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            text = isolated(message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null) {
            StrideOutlinedButton(text = actionLabel, onClick = onAction)
        }
    }
}

private val TrackWidth = 176.dp
private val TrackHeight = 96.dp

/** An empty running track: three stadium lanes, the inner one lit in the logo gradient, around [icon]. Decorative. */
@Composable
private fun TrackGraphic(icon: ImageVector, modifier: Modifier = Modifier) {
    val lane = MaterialTheme.colorScheme.surfaceContainerHighest
    val colors = StrideTheme.colors
    Box(modifier = modifier.size(TrackWidth, TrackHeight), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val stroke = 3.dp.toPx()
            val step = 11.dp.toPx()
            repeat(3) { i ->
                val inset = stroke / 2 + i * step
                val laneSize = Size(size.width - 2 * inset, size.height - 2 * inset)
                val radius = CornerRadius(laneSize.height / 2)
                val lit = i == 2
                val brush = if (lit) Brush.linearGradient(listOf(colors.fitness, colors.form)) else SolidColor(lane)
                drawRoundRect(brush, Offset(inset, inset), laneSize, radius, style = Stroke(stroke))
            }
        }
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
    }
}
