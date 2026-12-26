package org.stride.core.designsystem.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import org.stride.core.designsystem.component.LEAN
import org.stride.core.designsystem.theme.StrideTheme

/*
 * "Lanes and splits" plan charts (PLAN-050): the season strip and the pace ladder. Like every chart here they only draw what
 * they are given (core:science computes the values) and expose one TalkBack node built by [ChartSummary].
 */

private val StripBarsHeight = 120.dp
private val StripMaxBarWidth = 28.dp
private val LabelGap = 4.dp

/**
 * The season strip: one column per week ([columns]), planned as a quiet slate bar and completed in lime
 * rising inside it, both with the logo's slope on top, over
 * shaded [bands] (Daniels phases) labelled at the top, with the week label and its quality letters under each column, a
 * solid "today" rule at [todayIndex] and a dashed "race" rule at [raceIndex]. Columns share the 0..[maxValue] scale.
 * Each column in [checkpoints] (a VDOT checkpoint, PLAN-064) gets a lime tick mark just above its bar: a shape, so it reads
 * without colour; the caller names the checkpoints in [contentDescription]. Mirrored in RTL; columns grow in on entry
 * unless motion is reduced. With [onSelectedIndexChange], pressing or dragging picks a week (haptic tick) and
 * [selectedIndex] is marked with a lit column behind it; keep another way to change week for TalkBack.
 */
@Composable
fun SeasonStripChart(
    columns: List<StripColumn>,
    bands: List<StripBand>,
    maxValue: Double,
    contentDescription: String,
    modifier: Modifier = Modifier,
    todayIndex: Int? = null,
    raceIndex: Int? = null,
    todayLabel: String = "",
    raceLabel: String = "",
    checkpoints: List<Int> = emptyList(),
    selectedIndex: Int? = null,
    onSelectedIndexChange: ((Int) -> Unit)? = null
) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, columns, bands, phrases) {
        ChartSummary.strip(contentDescription, columns, bands, phrases)
    }
    val progress by rememberEntryProgressState(columns)
    val measurer = rememberTextMeasurer()
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.axis)
    val letterStyle = labelStyle.copy(color = scheme.onSurface, fontWeight = FontWeight.Bold)
    val bandStyle = labelStyle.copy(color = scheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
    val lineHeightPx = remember(measurer, labelStyle) { measurer.measure("Ag", labelStyle).size.height.toFloat() }
    val maxLetters = columns.maxOfOrNull { it.letters.size } ?: 0
    val density = LocalDensity.current
    val gapPx = with(density) { LabelGap.toPx() }
    // Rows: band labels, rule labels, the bars, week labels, then one row per quality letter.
    val topPx = 2 * (lineHeightPx + gapPx)
    val bottomPx = (1 + maxLetters) * lineHeightPx + 2 * gapPx
    val height = with(density) { StripBarsHeight + (topPx + bottomPx).toDp() }
    val bandFills = listOf(scheme.surfaceContainerHigh, scheme.surfaceContainerLow)
    val rtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
    val pick = if (onSelectedIndexChange == null) {
        Modifier
    } else {
        // A week is always picked, so letting go of the current one keeps it.
        Modifier.scrub(columns.size, selectedIndex, { it?.let(onSelectedIndexChange) }) { x, width ->
            PlotArea(width, 1f, PlotInsets(0f, 0f, 0f, 0f), rtlLayout).slotAt(x, columns.size)
        }
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clearAndSetSemantics { this.contentDescription = description }
            .then(pick)
    ) {
        val n = columns.size
        if (n == 0) return@Canvas
        val slot = size.width / n
        val rtl = layoutDirection == LayoutDirection.Rtl
        val xOf = { i: Int -> if (rtl) size.width - slot * (i + 0.5f) else slot * (i + 0.5f) }
        val barsTop = topPx
        val barsBottom = barsTop + StripBarsHeight.toPx()
        val scale = if (maxValue > 0) (barsBottom - barsTop) / maxValue.toFloat() else 0f
        // Phase bands behind everything, labelled at the top when the label fits.
        bands.forEachIndexed { bi, band ->
            val a = xOf(band.from)
            val b = xOf(band.to)
            val left = min(a, b) - slot / 2
            val right = max(a, b) + slot / 2
            drawRect(bandFills[bi % 2], Offset(left, 0f), Size(right - left, barsBottom))
            val text = measurer.measure(band.label, bandStyle)
            if (text.size.width <= right - left - gapPx) {
                drawText(text, topLeft = Offset(if (rtl) right - gapPx - text.size.width else left + gapPx, 0f))
            }
        }
        selectedIndex?.takeIf { it in columns.indices }?.let { i ->
            val lit = Size(slot, size.height - barsTop)
            drawRoundRect(scheme.secondaryContainer, Offset(xOf(i) - slot / 2, barsTop), lit, CornerRadius(6.dp.toPx()))
        }
        // Lanes, not gridlines: one hairline at the base, like a track lane.
        drawLine(colors.grid, Offset(0f, barsBottom), Offset(size.width, barsBottom), strokeWidth = 1.dp.toPx())
        val barWidth = min(slot * 0.6f, StripMaxBarWidth.toPx())
        columns.forEachIndexed { i, c ->
            val cx = xOf(i)
            slopedBar(scheme.outline, cx, barWidth, barsBottom - c.planned.toFloat() * scale * progress, barsBottom)
            slopedBar(colors.form, cx, barWidth, barsBottom - c.done.toFloat() * scale * progress, barsBottom)
        }
        val labelRow = lineHeightPx + gapPx
        todayIndex?.takeIf { it in columns.indices }?.let {
            val style = labelStyle.copy(color = scheme.primary)
            rule(Rule(xOf(it), barsTop, barsBottom, scheme.primary, dashed = false), measurer.measure(todayLabel, style), labelRow)
        }
        raceIndex?.takeIf { it in columns.indices }?.let {
            val style = labelStyle.copy(color = scheme.onSurface)
            rule(Rule(xOf(it), barsTop, barsBottom, scheme.onSurface, dashed = true), measurer.measure(raceLabel, style), labelRow)
        }
        // VDOT checkpoints: a tick mark just above the week's bar (clear of the rule labels), in the lime accent.
        checkpoints.filter { it in columns.indices }.forEach { i ->
            val top = barsBottom - max(columns[i].planned, columns[i].done).toFloat() * scale * progress
            checkTick(xOf(i), max(top - gapPx, TickHeight.toPx()), colors.form)
        }
        // Week labels where they fit (every k-th when narrow), quality letters under every week.
        val widest = columns.maxOf { measurer.measure(it.label, labelStyle).size.width }
        val every = max(1, ceil((widest + gapPx) / slot).toInt())
        columns.forEachIndexed { i, c ->
            val cx = xOf(i)
            if (i % every == 0) centered(measurer.measure(c.label, labelStyle), cx, barsBottom + gapPx)
            c.letters.forEachIndexed { li, letter ->
                centered(measurer.measure(letter, letterStyle), cx, barsBottom + gapPx + lineHeightPx * (li + 1))
            }
        }
    }
}

/** An upright bar centred on [cx] whose top slopes 12°, rising the way the text runs. */
private fun DrawScope.slopedBar(color: Color, cx: Float, width: Float, top: Float, bottom: Float) {
    if (bottom <= top) return
    val drop = min(width * LEAN, bottom - top)
    val rtl = layoutDirection == LayoutDirection.Rtl
    val path = Path().apply {
        moveTo(cx - width / 2, bottom)
        lineTo(cx - width / 2, if (rtl) top else top + drop)
        lineTo(cx + width / 2, if (rtl) top + drop else top)
        lineTo(cx + width / 2, bottom)
        close()
    }
    drawPath(path, color)
}

private fun DrawScope.centered(text: TextLayoutResult, cx: Float, top: Float) {
    drawText(text, topLeft = Offset(cx - text.size.width / 2f, top))
}

private val TickWidth = 10.dp
private val TickHeight = 8.dp

/** A check mark centred on [cx] with its bottom at [bottom]. */
private fun DrawScope.checkTick(cx: Float, bottom: Float, color: Color) {
    val w = TickWidth.toPx()
    val h = TickHeight.toPx()
    val path = Path().apply {
        moveTo(cx - w / 2, bottom - h * 0.45f)
        lineTo(cx - w / 8, bottom)
        lineTo(cx + w / 2, bottom - h)
    }
    drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private class Rule(val x: Float, val top: Float, val bottom: Float, val color: Color, val dashed: Boolean)

/** A vertical rule across the bars with its [label] centred above them on [labelRow] (empty labels draw nothing). */
private fun DrawScope.rule(r: Rule, label: TextLayoutResult, labelRow: Float) {
    drawLine(
        r.color,
        Offset(r.x, r.top),
        Offset(r.x, r.bottom),
        strokeWidth = 2.dp.toPx(),
        pathEffect = if (r.dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
    )
    if (label.size.width == 0) return
    val left = (r.x - label.size.width / 2f).coerceIn(0f, max(0f, size.width - label.size.width))
    drawText(label, topLeft = Offset(left, labelRow))
}

private val LadderLetterWidth = 28.dp
private val LadderValueWidth = 112.dp
private val LadderLaneHeight = 24.dp
private val LadderMarkWidth = 10.dp

/**
 * The pace ladder: one lane per pace ([lanes], slow to fast), each a bar on one shared axis (0 slow end, 1 fast end)
 * between its letter and its value text, with the axis [ticks] under the lanes. A single pace draws a short mark.
 * Mirrored in RTL; one TalkBack node lists every lane.
 */
@Composable
fun PaceLadderChart(lanes: List<LadderLane>, ticks: List<LadderTick>, contentDescription: String, modifier: Modifier = Modifier) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, lanes, phrases) { ChartSummary.ladder(contentDescription, lanes, phrases) }
    val colors = StrideTheme.colors
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { this.contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        lanes.forEach { lane ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = lane.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = lane.color,
                    modifier = Modifier.width(LadderLetterWidth)
                )
                Canvas(modifier = Modifier.weight(1f).height(LadderLaneHeight)) {
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    val pos = { p: Float -> if (rtl) size.width * (1 - p) else size.width * p }
                    val mid = size.height / 2
                    drawLine(track, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.dp.toPx())
                    val a = pos(lane.from)
                    val b = pos(lane.to)
                    val mark = LadderMarkWidth.toPx()
                    val left = min(a, b)
                    val width = max(mark, abs(b - a))
                    val x = if (width == mark) (a + b) / 2 - mark / 2 else left
                    val barHeight = size.height * 0.6f
                    drawRoundRect(
                        lane.color,
                        Offset(x.coerceIn(0f, max(0f, size.width - width)), mid - barHeight / 2),
                        Size(width, barHeight),
                        CornerRadius(2.dp.toPx())
                    )
                }
                Text(
                    text = lane.valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.width(LadderValueWidth).padding(start = 8.dp),
                    maxLines = 2
                )
            }
        }
        LadderAxis(ticks, colors.axis)
    }
}

@Composable
private fun LadderAxis(ticks: List<LadderTick>, color: Color) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = color)
    val lineHeight = with(LocalDensity.current) { measurer.measure("0", style).size.height.toDp() }
    Row {
        Spacer(Modifier.width(LadderLetterWidth))
        Canvas(modifier = Modifier.weight(1f).height(lineHeight + 6.dp)) {
            val rtl = layoutDirection == LayoutDirection.Rtl
            var lastEdge = Float.NEGATIVE_INFINITY
            val ordered = if (rtl) ticks.sortedByDescending { it.pos } else ticks.sortedBy { it.pos }
            ordered.forEach { t ->
                val x = if (rtl) size.width * (1 - t.pos) else size.width * t.pos
                drawLine(color, Offset(x, 0f), Offset(x, 4.dp.toPx()), strokeWidth = 1.dp.toPx())
                val text = measurer.measure(t.label, style)
                val left = (x - text.size.width / 2f).coerceIn(0f, max(0f, size.width - text.size.width))
                if (left > lastEdge) {
                    drawText(text, topLeft = Offset(left, 6.dp.toPx()))
                    lastEdge = left + text.size.width + 4.dp.toPx()
                }
            }
        }
        Spacer(Modifier.width(LadderValueWidth))
    }
}
