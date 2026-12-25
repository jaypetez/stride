package org.stride.feature.activities

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import org.stride.core.designsystem.theme.StrideColors
import org.stride.core.designsystem.theme.StrideMotion
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.Route

const val ROUTE_CANVAS_TAG = "route-canvas"

/** Where a drawn route may go in its box: the hero keeps the top for the bar and the bottom for the numbers. */
@Immutable
internal data class RouteInsets(val side: Dp, val top: Dp, val bottom: Dp)

/** One stroke of the line, in the canvas' pixels. */
private class RouteStroke(val path: Path, val color: Color)

/**
 * The offline route (RACE-006, RVP-040): no tiles and no network, only core's projected points. The line glows in its
 * pace colours ([pace]) or in the brand's cyan-to-lime, over a floodlit field of dots, with start, finish and (with
 * [markers]) the whole-km marks. It draws itself once, unless motion is reduced. [here] is the scrubbed point of the run,
 * read while drawing, so following a finger never rebuilds the paths.
 */
@Composable
internal fun GlowingRoute(
    layers: RouteMapLayers,
    pace: Boolean,
    insets: RouteInsets,
    modifier: Modifier = Modifier,
    markers: Boolean = true,
    here: () -> LatLng? = { null }
) {
    val scheme = MaterialTheme.colorScheme
    val colors = StrideTheme.colors
    val motion = StrideTheme.motion
    val measurer = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurface, fontSize = 11.sp)
    val drawn = remember(layers.route) { Animatable(if (motion.isReduced) 1f else 0f) }
    LaunchedEffect(layers.route, motion) { drawn.animateTo(1f, motion.timed(StrideMotion.ROUTE_DRAW_MILLIS)) }
    val field = scheme.surfaceContainerLow
    val dark = field.luminance() < 0.5f
    Box(
        modifier = modifier.background(field).drawWithCache {
            val frame = RouteFrame(layers.route, size, insets, this)
            val plain = Brush.linearGradient(
                listOf(colors.fitness, colors.form),
                start = frame.points(layers.route.points).first(),
                end = Offset(size.width, 0f)
            )
            val coloured = if (pace) {
                layers.segments.map { RouteStroke(frame.points(it.points).toPath(), colors.routeBand(it.band.id)) }
            } else {
                emptyList()
            }
            val whole = frame.points(layers.route.points).toPath()
            val length = PathMeasure().apply { setPath(whole, false) }.length
            val marks = if (markers) layers.markers.map { frame.point(it.position) to measurer.measure(it.label, label) } else emptyList()
            val ends = frame.point(layers.route.start) to frame.point(layers.route.finish)
            val clear = clearMarks(
                circles = marks.map { (at, text) -> at to markRadius(text) },
                taken = listOf(ends.first to 8.dp.toPx(), ends.second to 6.dp.toPx())
            )
            val dots = dotGrid(size, 22.dp.toPx())
            val light = Brush.radialGradient(
                listOf(colors.fitness.copy(alpha = if (dark) 0.20f else 0.16f), Color.Transparent),
                center = frame.centre,
                radius = size.maxDimension * 0.55f
            )
            onDrawBehind {
                drawRect(light)
                drawPoints(dots, PointMode.Points, scheme.onSurface.copy(alpha = 0.09f), 1.5.dp.toPx(), StrokeCap.Round)
                val share = drawn.value
                // Neighbouring segments share a point, so cutting each by the length already drawn keeps one moving tip.
                var left = length * share
                val strokes = if (coloured.isEmpty()) listOf(RouteStroke(whole, colors.fitness)) else coloured
                val shown = if (share >= 1f) {
                    strokes
                } else {
                    strokes.mapNotNull { stroke ->
                        val measure = PathMeasure().apply { setPath(stroke.path, false) }
                        val part = Path()
                        val take = min(left, measure.length)
                        left -= take
                        if (take > 0f && measure.getSegment(0f, take, part, true)) RouteStroke(part, stroke.color) else null
                    }
                }
                drawGlow(shown, if (dark) 1f else 0.7f)
                shown.forEach { drawPath(it.path, field, style = lineStroke(9.dp.toPx())) }
                shown.forEach { stroke ->
                    if (coloured.isEmpty()) {
                        drawPath(stroke.path, plain, style = lineStroke(5.dp.toPx()))
                    } else {
                        drawPath(stroke.path, stroke.color, style = lineStroke(5.dp.toPx()))
                    }
                }
                clear.forEach { drawMark(marks[it].first, marks[it].second, field, scheme.onSurface) }
                drawEnds(ends.first, ends.second, colors, field, scheme.onSurface)
                here()?.let { drawHere(frame.point(it), scheme.onSurface, scheme.surface) }
            }
        }
    )
}

/** Core's projection of a route into the part of a canvas [insets] leave free. */
private class RouteFrame(route: Route, size: Size, insets: RouteInsets, density: Density) {
    private val bounds = route.bounds
    private val left = with(density) { insets.side.toPx() }
    private val top = with(density) { insets.top.toPx() }
    private val width = max(1f, size.width - 2 * left)
    private val height = max(1f, size.height - top - with(density) { insets.bottom.toPx() })

    val centre = Offset(left + width / 2, top + height / 2)

    fun points(points: List<LatLng>): List<Offset> {
        val p = Polyline.project(Route(points, bounds), width, height)
        return p.xs.indices.map { Offset(left + p.xs[it], top + p.ys[it]) }
    }

    fun point(at: LatLng): Offset = points(listOf(at)).first()
}

internal fun List<Offset>.toPath(): Path = Path().also { path ->
    forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
}

private fun lineStroke(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun dotGrid(size: Size, step: Float): List<Offset> = buildList {
    var y = step / 2
    while (y < size.height) {
        var x = step / 2
        while (x < size.width) {
            add(Offset(x, y))
            x += step
        }
        y += step
    }
}

/** A soft light under the line, in three wide, faint strokes: cheap to draw and the same on every API level. */
private fun DrawScope.drawGlow(strokes: List<RouteStroke>, strength: Float) {
    GLOW.forEach { (width, alpha) ->
        val style = Stroke(width.dp.toPx(), cap = StrokeCap.Butt, join = StrokeJoin.Round)
        strokes.forEach { drawPath(it.path, it.color.copy(alpha = alpha * strength), style = style) }
    }
}

private val GLOW = listOf(28f to 0.07f, 20f to 0.10f, 13f to 0.18f)

/** Start is a filled dot, the finish a checkered one, so they differ in shape and not only in colour. */
private fun DrawScope.drawEnds(start: Offset, finish: Offset, colors: StrideColors, field: Color, ink: Color) {
    drawCircle(field, 10.dp.toPx(), start)
    drawCircle(colors.positive, 8.dp.toPx(), start)
    drawFinish(finish, 6.dp.toPx(), field, ink)
}

internal fun DrawScope.drawFinish(at: Offset, radius: Float, light: Color, dark: Color) {
    drawCircle(dark, radius + 1.5.dp.toPx(), at)
    drawCircle(light, radius, at)
    val box = Size(radius * 2, radius * 2)
    val corner = Offset(at.x - radius, at.y - radius)
    drawArc(dark, 0f, 90f, useCenter = true, topLeft = corner, size = box)
    drawArc(dark, 180f, 90f, useCenter = true, topLeft = corner, size = box)
}

private fun Density.markRadius(text: TextLayoutResult): Float = max(9.dp.toPx(), text.size.width / 2f + 3.dp.toPx())

/**
 * The indices of the [circles] (centre and radius) that cover neither an earlier one kept nor a [taken] place. On an
 * out-and-back route the marks of the way back land on those of the way out, and two numbers on top of each other say nothing.
 */
internal fun clearMarks(circles: List<Pair<Offset, Float>>, taken: List<Pair<Offset, Float>>): List<Int> {
    val kept = taken.toMutableList()
    return circles.indices.filter { i ->
        val (at, radius) = circles[i]
        val free = kept.none { (other, size) -> (at - other).getDistance() < radius + size }
        if (free) kept += circles[i]
        free
    }
}

private fun DrawScope.drawMark(at: Offset, text: TextLayoutResult, fill: Color, ink: Color) {
    val radius = markRadius(text)
    drawCircle(ink.copy(alpha = 0.7f), radius + 1.dp.toPx(), at)
    drawCircle(fill, radius, at)
    drawText(text, topLeft = Offset(at.x - text.size.width / 2f, at.y - text.size.height / 2f))
}

/** The scrubbed point: a bright ring that stands out from the start dot by size. */
private fun DrawScope.drawHere(at: Offset, ink: Color, page: Color) {
    drawCircle(ink.copy(alpha = 0.25f), 16.dp.toPx(), at)
    drawCircle(ink, 9.dp.toPx(), at)
    drawCircle(page, 4.dp.toPx(), at)
}

const val ROUTE_THUMBNAIL_TAG = "route-thumbnail"

/** At most this many points per runs-list thumbnail (core's simplification), so a row draws a short path. */
const val THUMBNAIL_MAX_POINTS = 64

/**
 * The thumbnail line for a stored route (MAP-012): decoded, the privacy trim (MAP-003) applied, then simplified to
 * [THUMBNAIL_MAX_POINTS] by core:science. Null when there is no line left to draw.
 */
internal fun thumbnailRoute(polyline: String, trimM: Int?): Route? = Polyline.route(polyline)
    ?.let { Polyline.trimmedRoute(it, Polyline.routeTrimSetting(trimM).toDouble()) }
    ?.let { Polyline.routeFromPoints(it.points, maxPoints = THUMBNAIL_MAX_POINTS) }

/**
 * A small offline drawing of a run's route (MAP-012): no tiles, no network. The projection ([Polyline.project]) and the
 * path are built once per size in [drawWithCache], so scrolling only redraws a cached path. Decorative: the text beside
 * it describes the run. [here] marks a point of the run, as on the page's map.
 */
@Composable
fun RouteThumbnail(route: Route, modifier: Modifier = Modifier, size: Dp = 64.dp, here: () -> LatLng? = { null }) {
    val colors = StrideTheme.colors
    val ink = MaterialTheme.colorScheme.onSurface
    val page = MaterialTheme.colorScheme.surface
    Box(
        modifier = modifier
            .size(size)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .testTag(ROUTE_THUMBNAIL_TAG)
            .drawWithCache {
                val pad = 10.dp.toPx()
                val frame = RouteFrame(route, this.size, RouteInsets(10.dp, 10.dp, 10.dp), this)
                val path = frame.points(route.points).toPath()
                val brush = Brush.linearGradient(
                    listOf(colors.fitness, colors.form),
                    start = Offset(pad, this.size.height),
                    end = Offset(this.size.width, pad)
                )
                onDrawBehind {
                    drawPath(path, brush, alpha = 0.22f, style = lineStroke(8.dp.toPx()))
                    drawPath(path, brush, style = lineStroke(2.5.dp.toPx()))
                    here()?.let {
                        val at = frame.point(it)
                        drawCircle(ink, 6.dp.toPx(), at)
                        drawCircle(page, 2.5.dp.toPx(), at)
                    }
                }
            }
    )
}
