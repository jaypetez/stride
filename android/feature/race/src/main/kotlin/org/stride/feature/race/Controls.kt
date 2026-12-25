package org.stride.feature.race

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.component.shrinkToFit
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.ui.R as CoreUiR

/** From this font scale on, side-by-side layouts stack. */
private const val STACK_FONT_SCALE = 1.3f

@Composable
internal fun stacks(): Boolean = LocalDensity.current.fontScale >= STACK_FONT_SCALE

/** A page of this feature: the large title, then loading, an error or the scrolling [content]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RacePage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    isLoading: Boolean = false,
    loadFailed: Boolean = false,
    onRetry: () -> Unit = {},
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    actions: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val scroll = rememberStrideTopBarScroll()
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            StrideLargeTopAppBar(title = title, subtitle = subtitle, onBack = onBack, scrollBehavior = scroll, actions = actions)
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        when {
            loadFailed -> ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = onRetry,
                modifier = Modifier.padding(padding)
            )

            isLoading -> SkeletonScreen(modifier = Modifier.padding(padding))

            else -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = StrideTheme.spacing.screen)
                    .padding(bottom = StrideTheme.spacing.section),
                verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.lg),
                content = content
            )
        }
    }
}

/** Quiet text under a card or at the end of a page. */
@Composable
internal fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(text = text, modifier = modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun BodyText(text: String, modifier: Modifier = Modifier, muted: Boolean = true) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    )
}

/** Draws as if text ran left to right, mirrored as a whole in a right-to-left layout. */
internal fun DrawScope.alongText(draw: DrawScope.() -> Unit) {
    if (layoutDirection == LayoutDirection.Rtl) scale(-1f, 1f) { draw() } else draw()
}

/** A lane filled to [fraction] with lime and the brand's lean at its leading end. Decorative: say the numbers in words. */
@Composable
internal fun LeanProgress(fraction: Float, modifier: Modifier = Modifier, onHero: Boolean = false) {
    val track = if (onHero) Color.Black.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = if (onHero) StrideTheme.colors.achievement else StrideTheme.colors.form
    Canvas(modifier = modifier.fillMaxWidth().height(8.dp).clip(MaterialTheme.shapes.small)) {
        alongText {
            drawRect(track)
            val end = size.width * fraction.coerceIn(0f, 1f)
            if (end > 0f) {
                val lean = if (fraction >= 1f) 0f else size.height * LEAN
                val shape = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(end + lean, 0f)
                    lineTo(end, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(shape, fill)
            }
        }
    }
}

/** tan(12 degrees), the brand's lean. */
private const val LEAN = 0.2126f

/** One fact: a label, the figure, a line about it and, when it can be measured, how far along it is. */
@Composable
internal fun FactRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    fraction: Float? = null,
    onClick: (() -> Unit)? = null
) {
    val press = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(press)
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (stacks()) {
                Text(text = label, style = MaterialTheme.typography.bodyLarge)
                Text(text = value, style = StrideTheme.numerals.row, modifier = Modifier.shrinkToFit(), maxLines = 1)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(text = label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(text = value, style = StrideTheme.numerals.row)
                }
            }
            if (fraction != null) LeanProgress(fraction)
            if (caption != null) Footnote(caption)
        }
        if (onClick != null) Chevron()
    }
}

@Composable
internal fun Chevron(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(20.dp)
    )
}

/** A value with a button on each side that moves it one step. [stacked] puts the label above, for a value made of words. */
@Composable
internal fun Stepper(
    label: String,
    value: String,
    lessLabel: String,
    moreLabel: String,
    onLess: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    lessEnabled: Boolean = true,
    moreEnabled: Boolean = true,
    stacked: Boolean = stacks(),
    tag: String? = null
) {
    val name: @Composable (Modifier) -> Unit = { Text(text = label, style = MaterialTheme.typography.bodyLarge, modifier = it) }
    val buttons: @Composable (Modifier) -> Unit = { m ->
        Row(modifier = m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StepButton(Icons.Outlined.Remove, lessLabel, onLess, lessEnabled, tag?.let { "$it.less" })
            // The value gives way, not the button after it.
            Text(text = value, style = StrideTheme.numerals.stat, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
            StepButton(Icons.Outlined.Add, moreLabel, onMore, moreEnabled, tag?.let { "$it.more" })
        }
    }
    if (stacked) {
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            name(Modifier)
            buttons(Modifier)
        }
    } else {
        Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            name(Modifier.weight(1f))
            buttons(Modifier)
        }
    }
}

@Composable
internal fun StepButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    tag: String?,
    modifier: Modifier = Modifier
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = modifier.size(48.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)
    ) { Icon(imageVector = icon, contentDescription = label) }
}

/** An amount at a time along a run: the lane is the run, each dot a serving. [description] says the same in words. */
@Composable
internal fun FuelLane(
    marks: List<Float>,
    description: String,
    modifier: Modifier = Modifier,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    dot: Color = StrideTheme.colors.form
) {
    Canvas(modifier = modifier.fillMaxWidth().height(24.dp).clearAndSetSemantics { contentDescription = description }) {
        alongText {
            val lane = 6.dp.toPx()
            val inset = 8.dp.toPx()
            drawRoundRect(
                color = track,
                topLeft = Offset(0f, (size.height - lane) / 2),
                size = Size(size.width, lane),
                cornerRadius = CornerRadius(lane / 2)
            )
            marks.forEach { drawCircle(dot, 8.dp.toPx(), Offset(inset + it * (size.width - 2 * inset), size.height / 2)) }
        }
    }
}

/** A short label inside a fixed-size mark: its size does not follow the font scale, so its words must be elsewhere too. */
@Composable
internal fun FixedText(text: String, color: Color, sizeDp: Int, modifier: Modifier = Modifier) {
    val size = with(LocalDensity.current) { sizeDp.dp.toSp() }
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = StrideTheme.numerals.row.copy(fontSize = size, lineHeight = size),
        maxLines = 1
    )
}

/** A text button whose words line up with the text above it instead of sitting inside the button's own padding. */
@Composable
internal fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    StrideTextButton(text = text, onClick = onClick, modifier = Modifier.offset(x = (-12).dp).then(modifier))
}
