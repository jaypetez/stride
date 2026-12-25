package org.stride.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme

/** The tone of the hero around the content, so [HeroButton] matches it. */
internal val LocalHeroTone = staticCompositionLocalOf { HeroTone.Go }

/**
 * The one hero of a screen: the tone's gradient with, from the top, a leaning [tag] (and [trailing] at the other end),
 * the [number], the [title], a [supporting] line, a [visual] (e.g. [StepBars]), free [content] and the [actions]
 * (use [HeroButton]). Every slot is optional. Text inside is white; use `StrideTheme.colors.onHeroMuted` for the quiet
 * kind. [tone] picks the gradient and must agree with the words. Use it once per screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StrideHero(
    modifier: Modifier = Modifier,
    tone: HeroTone = HeroTone.Go,
    tag: String? = null,
    title: String? = null,
    supporting: String? = null,
    onClick: (() -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    trailing: (@Composable () -> Unit)? = null,
    number: (@Composable () -> Unit)? = null,
    visual: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null
) {
    val colors = StrideTheme.colors
    val press = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    CompositionLocalProvider(LocalContentColor provides colors.onHero, LocalHeroTone provides tone) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.linearGradient(listOf(tone.start, tone.end)))
                .then(press)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (tag != null || trailing != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (tag != null) LeanTag(text = tag, color = tone.accent, contentColor = colors.onAchievement)
                    }
                    trailing?.invoke()
                }
            }
            if (number != null || title != null || supporting != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    number?.invoke()
                    if (title != null) {
                        Text(
                            text = isolated(title),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                    if (supporting != null) {
                        Text(text = isolated(supporting), style = MaterialTheme.typography.bodyMedium, color = colors.onHeroMuted)
                    }
                }
            }
            visual?.invoke()
            content?.invoke(this)
            if (actions != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) { actions() }
            }
        }
    }
}
