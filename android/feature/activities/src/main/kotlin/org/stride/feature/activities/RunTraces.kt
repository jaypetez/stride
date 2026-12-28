package org.stride.feature.activities

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Route
import org.stride.core.shared.runs.MIN_CLIMB_SPAN_M
import org.stride.core.shared.runs.MIN_HR_SPAN
import org.stride.core.shared.runs.MIN_PACE_SPAN_SEC
import org.stride.core.shared.runs.StreamCharts
import org.stride.core.shared.runs.traceRange
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem

const val RUN_TRACES_TAG = "run.traces"

/** One lane of [RunTraces], in the user's units through [text]. */
private class Trace(
    @StringRes val label: Int,
    val unit: String,
    val values: List<Double>,
    val range: ClosedFloatingPointRange<Double>,
    val color: Color,
    /** Faster is higher: smaller values are drawn at the top. */
    val inverted: Boolean = false,
    val text: (Double) -> String
) {
    /** 0 at the bottom of the lane, 1 at the top. */
    fun height(value: Double): Float {
        val share = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0.0, 1.0).toFloat()
        return if (inverted) 1 - share else share
    }

    fun at(index: Int): String = values.getOrNull(index)?.takeIf { it.isFinite() }?.let(text) ?: "–"

    /** The range said in words: without the outliers the scale leaves off, and without its padding. */
    private val told = traceRange(values, minSpan = 0.0) ?: range
    val low: Double get() = told.start
    val high: Double get() = told.endInclusive
}


@Composable
private fun rememberTraces(charts: StreamCharts, units: UnitSystem): List<Trace> {
    val colors = StrideTheme.colors
    val bpm = stringResource(R.string.run_bpm)
    return remember(charts, units, colors, bpm) {
        listOfNotNull(
            charts.paceSecPerKm?.let { values ->
                traceRange(values, MIN_PACE_SPAN_SEC)?.let { range ->
                    Trace(R.string.run_pace, Format.paceUnit(units), values, range, colors.fitness, inverted = true) {
                        Format.paceFromSecPerKm(it, units)
                    }
                }
            },
            charts.heartRate?.let { values ->
                traceRange(values, MIN_HR_SPAN)?.let { range ->
                    Trace(R.string.run_heart_rate, bpm, values, range, colors.fatigue) { Format.number(it, 0) }
                }
            },
            charts.altitudeM?.let { values ->
                traceRange(values, MIN_CLIMB_SPAN_M)?.let { range ->
                    Trace(R.string.run_elevation, "", values, range, colors.neutral) { Format.elevation(it, units) }
                }
            }
        )
    }
}

/**
 * Pace, heart rate and elevation over the run, one lane each on the same time axis (RVP-040). A tap or a sideways drag
 * reads all of them at one moment ([selected], an index into [charts]); the page shows that moment on the route too, and
 * a small copy of it sits here because the map has usually scrolled away. TalkBack reads each lane's range and moves the
 * moment like a slider.
 */
@Composable
internal fun RunTraces(
    charts: StreamCharts,
    selected: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    route: Route? = null,
    here: () -> LatLng? = { null }
) {
    val units = LocalUnitSystem.current
    val traces = rememberTraces(charts, units)
    if (traces.isEmpty()) return
    StrideCard(modifier = modifier.testTag(RUN_TRACES_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.run_traces_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = isolated(momentText(charts, selected, units) ?: stringResource(R.string.run_traces_hint)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (route != null) RouteThumbnail(route, size = 72.dp, here = here)
        }
        TraceLanes(charts, traces, selected, onSelect)
    }
}

/** "4.20 km · 23:10", or null with nothing selected. */
@Composable
private fun momentText(charts: StreamCharts, selected: Int?, units: UnitSystem): String? {
    val time = selected?.let { charts.timeSec.getOrNull(it) } ?: return null
    val distance = charts.distanceM?.getOrNull(selected)?.takeIf { it.isFinite() }
    return listOfNotNull(distance?.let { Format.distanceWithUnit(it, units) }, Format.duration(time)).joinToString(" · ")
}

@Composable
private fun TraceLanes(
    charts: StreamCharts,
    traces: List<Trace>,
    selected: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberStrideHaptics()
    val select by rememberUpdatedState(onSelect)
    val res = LocalResources.current
    val units = LocalUnitSystem.current
    val last = charts.timeSec.lastIndex
    val spoken = remember(traces, res) {
        traces.joinToString(". ") { t ->
            // Pace reads fast to slow in the same words as the rest: from the low number to the high one.
            val name = res.getString(t.label)
            res.getString(R.string.run_trace_description, name, t.text(t.low), t.text(t.high), t.unit).trim()
        }
    }
    val moment = momentText(charts, selected, units)
    val reading = if (selected == null || moment == null) {
        stringResource(R.string.run_traces_hint)
    } else {
        traces.joinToString(", ", prefix = "$moment, ") { "${res.getString(it.label)} ${it.at(selected)} ${it.unit}".trim() }
    }
    val ink = MaterialTheme.colorScheme.onSurface
    val card = MaterialTheme.colorScheme.surfaceContainerLow
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = spoken
                stateDescription = reading
                progressBarRangeInfo = ProgressBarRangeInfo((selected ?: 0).toFloat(), 0f..last.toFloat(), SLIDER_STEPS)
                setProgress { value ->
                    select(value.roundToInt().coerceIn(0, last))
                    true
                }
            }
            .pointerInput(last) {
                detectTapGestures { select(indexAt(it.x, size.width, last)) }
            }
            .pointerInput(last) {
                var shown = -1
                fun move(x: Float) {
                    val index = indexAt(x, size.width, last)
                    if (index != shown) {
                        // A tick per twentieth of the run: enough to feel the movement without a buzz.
                        if (shown >= 0 && index * HAPTIC_STOPS / (last + 1) != shown * HAPTIC_STOPS / (last + 1)) haptics.tick()
                        shown = index
                        select(index)
                    }
                }
                detectHorizontalDragGestures(onDragStart = { move(it.x) }) { change, _ ->
                    change.consume()
                    move(change.position.x)
                }
            },
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        traces.forEach { trace ->
            LaneHeader(trace, selected)
            Lane(trace, selected, ink, card)
        }
        TimeAxis(charts.timeSec)
    }
}

private const val SLIDER_STEPS = 19
private const val HAPTIC_STOPS = 20

/** Time runs left to right in every language, as on the watch. */
private fun indexAt(x: Float, width: Int, last: Int): Int = (x / width.coerceAtLeast(1) * last).roundToInt().coerceIn(0, last)

@Composable
private fun LaneHeader(trace: Trace, selected: Int?, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.align(Alignment.CenterVertically).size(width = 14.dp, height = 4.dp).background(trace.color, CircleShape))
        Text(
            text = stringResource(trace.label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 8.dp)
        )
        val best = if (trace.inverted) trace.low else trace.high
        val other = if (trace.inverted) trace.high else trace.low
        val value = if (selected == null) "${trace.text(other)} – ${trace.text(best)}" else trace.at(selected)
        Text(text = value, style = StrideTheme.numerals.row, color = MaterialTheme.colorScheme.onSurface)
        if (trace.unit.isNotEmpty()) {
            Text(
                text = trace.unit,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
            )
        }
    }
}

/** The lane's line is built once per size; the moving guide is a drawing of its own on top. */
@Composable
private fun Lane(trace: Trace, selected: Int?, ink: Color, card: Color, modifier: Modifier = Modifier) {
    val grid = StrideTheme.colors.grid
    Box(modifier = modifier.fillMaxWidth().height(LANE_HEIGHT)) {
        Box(
            Modifier.matchParentSize().drawWithCache {
                val pad = 3.dp.toPx()
                val last = trace.values.lastIndex.coerceAtLeast(1)
                fun point(i: Int, v: Double) = Offset(size.width * i / last, pad + (size.height - 2 * pad) * (1 - trace.height(v)))
                val pieces = trace.values.withIndex().toList().splitAtGaps { (i, v) -> if (v.isFinite()) point(i, v) else null }
                val lines = pieces.map { it.toPath() }
                val areas = pieces.map { piece ->
                    piece.toPath().apply {
                        lineTo(piece.last().x, size.height)
                        lineTo(piece.first().x, size.height)
                        close()
                    }
                }
                val fill = Brush.verticalGradient(listOf(trace.color.copy(alpha = 0.30f), trace.color.copy(alpha = 0.02f)))
                val glow = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val line = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    listOf(0f, size.height / 2, size.height).forEach { y ->
                        drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                    areas.forEach { drawPath(it, fill) }
                    lines.forEach { drawPath(it, trace.color.copy(alpha = 0.18f), style = glow) }
                    lines.forEach { drawPath(it, trace.color, style = line) }
                }
            }
        )
        if (selected != null) {
            Canvas(Modifier.matchParentSize()) {
                val x = size.width * selected / trace.values.lastIndex.coerceAtLeast(1)
                drawLine(ink.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                trace.values.getOrNull(selected)?.takeIf { it.isFinite() }?.let { v ->
                    val pad = 3.dp.toPx()
                    val at = Offset(x, pad + (size.height - 2 * pad) * (1 - trace.height(v)))
                    drawCircle(card, 7.dp.toPx(), at)
                    drawCircle(trace.color, 5.dp.toPx(), at)
                }
            }
        }
    }
}

private val LANE_HEIGHT = 72.dp

/** Runs of neighbouring values that have a place; a gap in the data stays a gap in the line. */
internal fun <T, R> List<T>.splitAtGaps(place: (T) -> R?): List<List<R>> {
    val out = mutableListOf<MutableList<R>>()
    var open = false
    for (item in this) {
        val at = place(item)
        if (at == null) {
            open = false
        } else {
            if (!open) out += mutableListOf<R>()
            out.last() += at
            open = true
        }
    }
    return out
}

@Composable
private fun TimeAxis(timeSec: List<Double>, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(timeSec.first(), timeSec[timeSec.lastIndex / 2], timeSec.last()).forEach {
                Text(
                    text = Format.duration(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * The run as one light shape, for the hero of a run without a route: pace when it was recorded, else heart rate. The
 * page's charts say it in numbers and words, so this is decorative.
 */
@Composable
internal fun RunSilhouette(charts: StreamCharts, modifier: Modifier = Modifier) {
    val ink = LocalContentColor.current
    val pace = charts.paceSecPerKm?.let { v -> traceRange(v, MIN_PACE_SPAN_SEC)?.let { v to it } }
    val (values, range) = pace ?: charts.heartRate?.let { v -> traceRange(v, MIN_HR_SPAN)?.let { v to it } } ?: return
    Box(
        modifier = modifier.fillMaxWidth().height(120.dp).drawWithCache {
            val last = values.lastIndex.coerceAtLeast(1)
            val top = 6.dp.toPx()
            val room = size.height * 0.72f - top
            val pieces = values.withIndex().toList().splitAtGaps { (i, v) ->
                if (!v.isFinite()) return@splitAtGaps null
                val share = ((v - range.start) / (range.endInclusive - range.start)).coerceIn(0.0, 1.0).toFloat()
                Offset(size.width * i / last, top + room * (if (pace != null) share else 1 - share))
            }
            val areas = pieces.map { piece ->
                piece.toPath().apply {
                    lineTo(piece.last().x, size.height)
                    lineTo(piece.first().x, size.height)
                    close()
                }
            }
            val fill = Brush.verticalGradient(listOf(ink.copy(alpha = 0.34f), ink.copy(alpha = 0f)))
            onDrawBehind {
                areas.forEach { drawPath(it, fill) }
                pieces.forEach { drawPath(it.toPath(), ink, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
        }
    )
}
