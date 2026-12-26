package org.stride.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt
import org.stride.core.designsystem.theme.StrideTheme

/** 88 sp, 64 sp and 48 sp. */
enum class HeroNumberSize { Hero, Display, Metric }

/** Numerals this big stay readable without the full font scale; past this they would only push the answer off screen. */
private const val MAX_NUMERAL_FONT_SCALE = 1.3f

/**
 * The answer on a screen: [value] in Barlow Condensed with its [unit] on the same baseline. The font scale is capped at
 * 1.3 and the pair shrinks to the width it is given, so it never wraps or clips at a 200% font. With [animateChanges],
 * digits roll when the value changes (not on first show, and not with reduced motion). TalkBack reads
 * [contentDescription], or "value unit". Colours follow the surface: white on a [StrideHero], ink elsewhere.
 */
@Composable
fun HeroNumber(
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    size: HeroNumberSize = HeroNumberSize.Hero,
    color: Color = LocalContentColor.current,
    contentDescription: String? = null,
    animateChanges: Boolean = true
) {
    val numerals = StrideTheme.numerals
    val style = when (size) {
        HeroNumberSize.Hero -> numerals.hero
        HeroNumberSize.Display -> numerals.display
        HeroNumberSize.Metric -> numerals.metric
    }
    val spoken = if (unit == null) value else "$value $unit"
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(MAX_NUMERAL_FONT_SCALE))
    ) {
        Row(
            modifier = modifier
                .clearAndSetSemantics {
                    if (contentDescription != null) this.contentDescription = contentDescription else text = AnnotatedString(spoken)
                }
                .shrinkToFit()
                .trimToCaps(style.fontSize),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RollingText(value, style, color, animateChanges, Modifier.alignByBaseline())
            if (unit != null) {
                Text(
                    text = unit,
                    modifier = Modifier.alignByBaseline(),
                    style = style.copy(fontSize = style.fontSize * UNIT_RATIO, lineHeight = style.lineHeight * UNIT_RATIO),
                    color = color,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

private const val UNIT_RATIO = 0.4f

/** Barlow Condensed's capitals and digits, in em, and the room kept above and below them (a unit's "g" or "/"). */
private const val CAP_HEIGHT = 0.7f
private const val ROOM_ABOVE = 0.08f
private const val ROOM_BELOW = 0.1f

/**
 * Reports the height of the numerals instead of the font's whole line (1.2 em), which a smaller line height does not
 * change. Nothing is clipped: the text still draws in full around its baseline.
 */
private fun Modifier.trimToCaps(fontSize: TextUnit): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val baseline = placeable[FirstBaseline]
    if (baseline == AlignmentLine.Unspecified) {
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    } else {
        val em = fontSize.toPx()
        val above = (em * (CAP_HEIGHT + ROOM_ABOVE)).roundToInt()
        val height = above + (em * ROOM_BELOW).roundToInt()
        layout(placeable.width, height) { placeable.place(0, above - baseline) }
    }
}

/** [text] with each changed character rolling up into place. Digits always run left to right, in cells of one width. */
@Composable
private fun RollingText(text: String, style: TextStyle, color: Color, animate: Boolean, modifier: Modifier = Modifier) {
    val motion = StrideTheme.motion
    val rolls = animate && !motion.isReduced && text.all { it.code < ASCII_LIMIT }
    if (!rolls) {
        // Words keep their spacing, and their own direction.
        if (text.any(Char::isDigit) && text.none { it.isLetter() && it.code >= ASCII_LIMIT }) {
            TabularNumber(text, style, modifier, color)
        } else {
            Text(text = text, modifier = modifier, style = style, color = color, maxLines = 1, softWrap = false)
        }
        return
    }
    val measurer = rememberTextMeasurer()
    val cell = with(LocalDensity.current) { remember(measurer, style) { measurer.widestDigit(style).size.width }.toDp() }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier = modifier) {
            text.forEachIndexed { i, c ->
                // Keyed from the end, so 9.9 -> 10.2 keeps its decimals in place.
                key(text.length - i) {
                    AnimatedContent(
                        targetState = c,
                        modifier = Modifier.alignByBaseline(),
                        transitionSpec = {
                            (slideInVertically(motion.spatialFast()) { it / 2 } + fadeIn(motion.effects())) togetherWith
                                (slideOutVertically(motion.spatialFast()) { -it / 2 } + fadeOut(motion.effects())) using
                                SizeTransform(clip = false)
                        },
                        label = DIGIT_LABEL
                    ) { digit ->
                        Text(
                            text = digit.toString(),
                            modifier = if (digit.isDigit()) Modifier.widthIn(min = cell) else Modifier,
                            style = style,
                            color = color,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

private const val ASCII_LIMIT = 128
private const val DIGIT_LABEL = "digit"

/** Lays the content out at its natural width and scales it down when that is wider than the space given. */
fun Modifier.shrinkToFit(): Modifier = this then ShrinkToFit

private object ShrinkToFit : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        // Free in height too: a row as high as its tallest item offers the height it has once scaled.
        val natural = measurable.measure(Constraints())
        val scale = scaleFor(natural.width, constraints.maxWidth)
        val shownWidth = min((natural.width * scale).roundToInt(), constraints.maxWidth)
        val width = shownWidth.coerceAtLeast(constraints.minWidth)
        val height = (natural.height * scale).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        val x = if (layoutDirection == LayoutDirection.Rtl) width - shownWidth else 0
        return layout(width, height) {
            if (scale == 1f) {
                natural.place(x, 0)
            } else {
                natural.placeWithLayer(x, 0) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
            }
        }
    }

    // Compose's own answer takes the content for endlessly wide, so its height would shrink to nothing.
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        (measurable.minIntrinsicHeight(Constraints.Infinity) * measurable.scaleIn(width)).roundToInt()

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        (measurable.maxIntrinsicHeight(Constraints.Infinity) * measurable.scaleIn(width)).roundToInt()

    private fun IntrinsicMeasurable.scaleIn(width: Int) = scaleFor(maxIntrinsicWidth(Constraints.Infinity), width)

    private fun scaleFor(natural: Int, room: Int): Float =
        if (room != Constraints.Infinity && natural > room) room / natural.toFloat() else 1f
}
