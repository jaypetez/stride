package org.stride.core.designsystem.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.R
import org.stride.core.designsystem.theme.LocalReduceMotion

/** A placeholder block that breathes softly while something loads (still with reduced motion). Size it with [modifier]. */
@Composable
fun SkeletonBlock(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.small) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    if (LocalReduceMotion.current) {
        Box(modifier = modifier.background(color, shape))
        return
    }
    val pulse = rememberInfiniteTransition(label = PULSE_LABEL).animateFloat(
        initialValue = 1f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(tween(PULSE_MILLIS), RepeatMode.Reverse),
        label = PULSE_LABEL
    )
    Box(modifier = modifier.graphicsLayer { alpha = pulse.value }.background(color, shape))
}

private const val PULSE_LABEL = "skeleton"
private const val PULSE_MILLIS = 900

/** A card-shaped placeholder: a title line and [lines] of text. */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier, lines: Int = 2) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SkeletonBlock(Modifier.fillMaxWidth(0.4f).height(18.dp))
        repeat(lines) { SkeletonBlock(Modifier.fillMaxWidth(if (it % 2 == 0) 0.9f else 0.65f).height(14.dp)) }
    }
}

/**
 * A whole page loading: a hero block, a row of figures and [cards] cards. Announced once as [label] (default
 * "Loading"). For a page with its own shape, compose [SkeletonBlock]s instead.
 */
@Composable
fun SkeletonScreen(modifier: Modifier = Modifier, label: String? = null, cards: Int = 2, heroHeight: Dp = 240.dp) {
    val spoken = label ?: stringResource(R.string.ds_loading)
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp).clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SkeletonBlock(Modifier.fillMaxWidth().height(heroHeight), MaterialTheme.shapes.extraLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(3) { SkeletonBlock(Modifier.weight(1f).height(56.dp), MaterialTheme.shapes.medium) }
        }
        repeat(cards) { SkeletonCard() }
    }
}
