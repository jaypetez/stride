package org.stride.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.theme.StrideTheme

/*
 * Stride's own drawings (RVP-044, RVP-045), made in code from the brand kit's two shapes, the lane and the lean: the
 * logo mark and wordmark (assets/brand/logo), and the track scenes that replace the emoji art. All are decorative:
 * the words beside them say the same, so TalkBack skips them.
 */

private const val MARK_BOX = 64f
private const val MARK_LANE = "M47 14H27a9 9 0 0 0 0 18h10a9 9 0 0 1 0 18H17"
private const val MARK_LINE = "M44 14H27a9 9 0 0 0 0 18h10a9 9 0 0 1 0 18H20"

/** The viewBox of the wordmark: 145 by 32, starting at x = -4. */
private const val WORD_WIDTH = 145f
private const val WORD_HEIGHT = 32f
private const val WORD_LEFT = -4f
private const val WORD = "M20 3.5H9.75a6.25 6.25 0 0 0 0 12.5h0.5a6.25 6.25 0 0 1 0 12.5H0M26 3.5h20M36 3.5V32M55.5 34V3.5H62" +
    "a6.25 6.25 0 0 1 0 12.5h-6.5M61 16l8 18M81.5 0V32M94.5 3.5H99.5a8 8 0 0 1 8 8v9a8 8 0 0 1-8 8H94.5Z" +
    "M137 3.5H120.5V28.5H137M120.5 16H134"

private fun parse(data: String): Path = PathParser().parsePathString(data).toPath()

/** The logo's forward lean about [centreY]; the same in RTL, because it is a logo. */
private fun lean(centreY: Float) = Matrix().apply {
    values[Matrix.SkewX] = -LEAN
    values[Matrix.TranslateX] = LEAN * centreY
}

/** The first [fraction] of [path], for a line that draws itself. */
private fun partOf(path: Path, fraction: Float): Path {
    if (fraction >= 1f) return path
    val measure = PathMeasure().apply { setPath(path, forceClosed = false) }
    return Path().also { measure.getSegment(measure.length * (1f - fraction), measure.length, it, startWithMoveTo = true) }
}

/**
 * The Stride mark: the two-lane S in the logo gradient. With [animated] it runs its lap once, from the start at the
 * bottom to the finish at the top, when it first appears; with "Remove animations" on it is simply there.
 */
@Composable
fun StrideMark(modifier: Modifier = Modifier, size: Dp = 64.dp, animated: Boolean = false) {
    val motion = StrideTheme.motion
    var played by rememberSaveable { mutableStateOf(!animated) }
    val lap = remember { Animatable(if (played || motion.isReduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        lap.animateTo(1f, motion.timed(MARK_LAP_MILLIS))
        played = true
    }
    val lane = remember { parse(MARK_LANE) }
    val line = remember { parse(MARK_LINE) }
    val colors = StrideTheme.colors
    val page = MaterialTheme.colorScheme.background
    Canvas(modifier.size(size)) {
        if (lap.value <= 0f) return@Canvas
        withTransform({
            scale(this@Canvas.size.width / MARK_BOX, this@Canvas.size.height / MARK_BOX, pivot = Offset.Zero)
            transform(lean(MARK_BOX / 2))
        }) {
            val brush = Brush.linearGradient(listOf(colors.fitness, colors.form), start = Offset(14f, 54f), end = Offset(50f, 10f))
            drawPath(partOf(lane, lap.value), brush, style = Stroke(9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(partOf(line, lap.value), page, style = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private const val MARK_LAP_MILLIS = 1100

/** The STRIDE wordmark in the text colour, [height] tall. */
@Composable
fun StrideWordmark(modifier: Modifier = Modifier, height: Dp = 28.dp) {
    val word = remember { parse(WORD) }
    val ink = MaterialTheme.colorScheme.onBackground
    Canvas(modifier.height(height).aspectRatio(WORD_WIDTH / WORD_HEIGHT)) {
        val scale = size.height / WORD_HEIGHT
        clipRect {
            withTransform({
                scale(scale, scale, pivot = Offset.Zero)
                translate(left = -WORD_LEFT)
                transform(lean(WORD_HEIGHT / 2))
            }) { drawPath(word, ink, style = Stroke(7f)) }
        }
    }
}

/** What stands on the track in a [TrackScene]. */
enum class TrackSceneKind {
    /** Lanes running away from a start line: nothing has happened yet. */
    StartLine,

    /** The tape across the lanes: something to run towards, or done. */
    FinishTape
}

/** A wide drawing of the track from a runner's eyes, for a step or an empty page. One lane is lit in the logo gradient. */
@Composable
fun TrackScene(kind: TrackSceneKind, modifier: Modifier = Modifier, height: Dp = 148.dp) {
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val palette = ScenePalette(
        ground = scheme.surfaceContainerLow,
        lane = scheme.outline,
        ink = scheme.onSurface,
        from = colors.fitness,
        to = colors.form
    )
    Canvas(modifier.fillMaxWidth().height(height).clip(MaterialTheme.shapes.large)) {
        drawTrack(palette)
        when (kind) {
            TrackSceneKind.StartLine -> drawStartLine(palette)
            TrackSceneKind.FinishTape -> drawTape(palette)
        }
    }
}

private class ScenePalette(val ground: Color, val lane: Color, val ink: Color, val from: Color, val to: Color)

private const val LANES = 5
private const val LIT_LANE = 2
private const val HORIZON = 0.3f

/** Where lane line [i] is at height [y] (both as fractions): lines meet above the horizon. */
private fun DrawScope.laneX(i: Int, y: Float): Float {
    val spread = 0.16f + (y - HORIZON) / (1f - HORIZON) * 1.05f
    return size.width * (0.5f + (i / LANES.toFloat() - 0.5f) * spread)
}

private fun DrawScope.drawTrack(palette: ScenePalette) {
    val top = size.height * HORIZON
    drawRect(palette.ground)
    // The glow of the floodlights behind the bend.
    drawRect(
        Brush.radialGradient(
            listOf(palette.from.copy(alpha = 0.34f), Color.Transparent),
            center = Offset(size.width / 2, top),
            radius = size.width * 0.42f
        )
    )
    val lit = Path().apply {
        moveTo(laneX(LIT_LANE, HORIZON), top)
        lineTo(laneX(LIT_LANE + 1, HORIZON), top)
        lineTo(laneX(LIT_LANE + 1, 1f), size.height)
        lineTo(laneX(LIT_LANE, 1f), size.height)
        close()
    }
    drawPath(
        lit,
        Brush.verticalGradient(listOf(palette.to, palette.from, palette.from.copy(alpha = 0.55f)), startY = top, endY = size.height)
    )
    for (i in 0..LANES) {
        drawLine(
            palette.lane.copy(alpha = 0.6f),
            Offset(laneX(i, HORIZON), top),
            Offset(laneX(i, 1f), size.height),
            strokeWidth = 1.5.dp.toPx()
        )
    }
    drawLine(palette.lane.copy(alpha = 0.35f), Offset(0f, top), Offset(size.width, top), strokeWidth = 1.dp.toPx())
}

private fun DrawScope.drawStartLine(palette: ScenePalette) {
    val y = 0.74f
    val thick = 0.045f
    val line = Path().apply {
        moveTo(laneX(0, y), size.height * y)
        lineTo(laneX(LANES, y), size.height * y)
        lineTo(laneX(LANES, y + thick), size.height * (y + thick))
        lineTo(laneX(0, y + thick), size.height * (y + thick))
        close()
    }
    drawPath(line, palette.ink)
}

private fun DrawScope.drawTape(palette: ScenePalette) {
    val left = size.width * 0.2f
    val right = size.width * 0.8f
    val post = 5.dp.toPx()
    val postTop = size.height * 0.14f
    val postBottom = size.height * 0.74f
    for (x in listOf(left, right)) {
        drawRoundRect(palette.ink, Offset(x - post / 2, postTop), Size(post, postBottom - postTop), CornerRadius(post / 2))
    }
    // The banner: a checked strip between the posts, leaning like the logo.
    val rows = 2
    val columns = 18
    val cell = Size((right - left - post) / columns, size.height * 0.055f)
    repeat(rows * columns) { n ->
        val row = n / columns
        val column = n % columns
        val dark = (row + column) % 2 == 0
        drawRect(
            if (dark) palette.ink else palette.ground,
            Offset(left + post / 2 + column * cell.width, postTop + size.height * 0.04f + row * cell.height),
            cell
        )
    }
    val tape = Path().apply {
        moveTo(left, size.height * 0.5f)
        quadraticTo(size.width / 2, size.height * 0.66f, right, size.height * 0.5f)
    }
    drawPath(
        tape,
        Brush.horizontalGradient(listOf(palette.from, palette.to), startX = left, endX = right),
        style = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
    )
}

/**
 * The way through a few steps as leaning blocks, the ones up to [step] (1-based) in the logo gradient. Give [modifier]
 * the words ("Step 2 of 7"): the blocks say nothing to TalkBack themselves.
 */
@Composable
fun StepLane(step: Int, count: Int, modifier: Modifier = Modifier) {
    val colors = StrideTheme.colors
    val rest = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(count) { i ->
            Canvas(Modifier.weight(1f).height(8.dp)) {
                val bar = LeanShape.createOutline(size, layoutDirection, this)
                val path = (bar as Outline.Generic).path
                val brush = if (i < step) {
                    val whole = size.width * count
                    val from = if (layoutDirection == LayoutDirection.Rtl) size.width * (i + 1) else -size.width * i
                    val end = if (layoutDirection == LayoutDirection.Rtl) from - whole else from + whole
                    Brush.horizontalGradient(listOf(colors.fitness, colors.form), startX = from, endX = end)
                } else {
                    SolidColor(rest)
                }
                drawPath(path, brush)
            }
        }
    }
}
