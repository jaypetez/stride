package org.stride.feature.fitness

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import org.stride.core.designsystem.component.StatItem
import org.stride.core.designsystem.component.StatRow
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.shared.metrics.MetricId
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem

/** Share of the accent mixed into the surface for load levels 1..4 (level 0 is the raised surface). */
private val LEVEL_MIX = listOf(0f, 0.3f, 0.55f, 0.8f, 1f)

private val CELL_GAP = 3.dp

/** In sp, as the text in it. */
private val LABEL_WIDTH = 18.sp
private val MONTH_ROW = 18.sp

/** Heatmap colours from Night track tokens: rest days on the raised surface, load levels as accent mixes. */
@Composable
internal fun calendarLevelColors(): List<Color> {
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val rest = MaterialTheme.colorScheme.surfaceContainerHighest
    val accent = StrideTheme.colors.fitness
    return LEVEL_MIX.mapIndexed { level, mix -> if (level == 0) rest else lerp(surface, accent, mix) }
}

/** The last [count] weeks of this heatmap, with their month labels. */
internal fun CalendarHeatmap.lastWeeks(count: Int): CalendarHeatmap {
    val dropped = weeks.size - count
    if (dropped <= 0) return this
    val kept = weeks.drop(dropped)
    return copy(
        start = kept.first().weekStart,
        weeks = kept,
        months = months.filter { it.weekIndex >= dropped }.map { it.copy(weekIndex = it.weekIndex - dropped) },
        activeDays = kept.sumOf { w -> w.days.count { it.level > 0 } }
    )
}

/** The heatmap as one sentence for TalkBack. */
@Composable
private fun calendarDescription(heatmap: CalendarHeatmap): String = stringResource(
    R.string.fitness_calendar_description,
    heatmap.start?.let { Format.shortDate(it) }.orEmpty(),
    heatmap.end?.let { Format.shortDate(it) }.orEmpty(),
    heatmap.activeDays
)

/** The hub's calendar: the weeks on plan (none without a plan) over the last weeks' days, opening the streak page as its tile. */
@Composable
internal fun CalendarTile(
    heatmap: CalendarHeatmap,
    weeksOnPlan: WeeksOnPlan?,
    onOpenPage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val label = listOfNotNull(weeksOnPlanText(weeksOnPlan)?.spoken, calendarDescription(heatmap)).joinToString(". ")
    val opens = stringResource(R.string.metric_opens_details)
    val open = { onOpenPage(MetricId.STREAK.wire) }
    StrideCard(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            testTag = pageTileTag(MetricId.STREAK.wire)
            onClick(label = opens) {
                open()
                true
            }
        },
        onClick = open
    ) {
        CalendarStats(heatmap, weeksOnPlan)
        CalendarGrid(heatmap)
        CalendarLegend()
    }
}

@Composable
private fun CalendarStats(heatmap: CalendarHeatmap, weeksOnPlan: WeeksOnPlan?) {
    StatRow(
        listOfNotNull(
            weeksOnPlanText(weeksOnPlan)?.let {
                StatItem(label = stringResource(R.string.weeks_on_plan), value = it.value, unit = it.unit, caption = it.caption)
            },
            StatItem(
                label = stringResource(R.string.fitness_calendar_days_trained),
                value = heatmap.activeDays.toString(),
                caption = pluralStringResource(R.plurals.fitness_calendar_in_weeks, heatmap.weeks.size, heatmap.weeks.size)
            )
        )
    )
}

/**
 * RACE-020: the days trained, with the [weeksOnPlan] when given, above a heatmap of daily load. Every number and level comes from core:science. Pressing or
 * dragging over the grid picks a day; its distance and load are written below, with the way to that week's review.
 */
@Composable
internal fun CalendarCard(
    heatmap: CalendarHeatmap,
    weeksOnPlan: WeeksOnPlan?,
    modifier: Modifier = Modifier,
    onOpenWeek: (String) -> Unit = {},
    initialDay: String? = null
) {
    val units = LocalUnitSystem.current
    val today = heatmap.weeks.flatMap { it.days }.lastOrNull { !it.future }
    var picked by remember(heatmap) { mutableStateOf(initialDay) }
    val day = heatmap.weeks.flatMap { it.days }.firstOrNull { it.date == picked } ?: today
    StrideCard(modifier = modifier, title = stringResource(R.string.fitness_calendar_title)) {
        CalendarStats(heatmap, weeksOnPlan)
        CalendarGrid(
            heatmap = heatmap,
            description = calendarDescription(heatmap),
            picked = day?.date,
            onPick = { picked = it }
        )
        CalendarLegend()
        if (day != null) {
            val text = if (day.level == 0) {
                stringResource(R.string.fitness_calendar_rest_day)
            } else {
                listOfNotNull(
                    (day.distanceKm * METRES_PER_KM).takeIf { it > 0 }?.let { Format.distanceWithUnit(it, units, 1) },
                    stringResource(R.string.fitness_calendar_load, Format.number(day.tss, 0))
                ).joinToString(" · ")
            }
            Column(modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(text = Format.day(day.date), style = MaterialTheme.typography.titleSmall)
                Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            InlineLink(
                text = stringResource(R.string.fitness_calendar_see_week),
                onClick = { onOpenWeek(mondayOf(LocalDate.parse(day.date)).toString()) }
            )
        }
    }
}

private const val METRES_PER_KM = 1000.0
private val MAX_CELL = 24.dp

/** The least room between two month labels. */
private val MONTH_GAP = 4.dp

/** Which of [labels], in reading order (either direction), to draw: one that comes within [gap] of the last one drawn is left out. */
internal fun labelsThatFit(labels: List<ClosedFloatingPointRange<Float>>, gap: Float): List<Int> {
    val drawn = mutableListOf<Int>()
    labels.forEachIndexed { i, label ->
        val last = drawn.lastOrNull()?.let(labels::get)
        if (last == null || label.start >= last.endInclusive + gap || label.endInclusive <= last.start - gap) drawn += i
    }
    return drawn
}

/** Where the cells of the grid sit, in pixels; mirrored in right-to-left layouts. */
private class CalendarCells(val cell: Float, val gap: Float, val label: Float, val top: Float, val width: Float, val rtl: Boolean) {
    fun x(week: Int): Float {
        val ltr = label + gap + week * (cell + gap)
        return if (rtl) width - ltr - cell else ltr
    }

    fun y(row: Int): Float = top + row * (cell + gap)

    /** The nearest week and weekday row to a touch. */
    fun at(point: Offset, weeks: Int): Pair<Int, Int> {
        val along = if (rtl) width - point.x else point.x
        val week = ((along - label - gap) / (cell + gap)).toInt().coerceIn(0, weeks - 1)
        return week to ((point.y - top) / (cell + gap)).toInt().coerceIn(0, DayOfWeek.entries.size - 1)
    }
}

/** The 7-row grid (Monday first), one column per week, mirrored in right-to-left layouts. */
@Composable
private fun CalendarGrid(
    heatmap: CalendarHeatmap,
    modifier: Modifier = Modifier,
    description: String = "",
    picked: String? = null,
    onPick: ((String) -> Unit)? = null
) {
    val levelColors = calendarLevelColors()
    val ring = MaterialTheme.colorScheme.onSurface
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val haptics = rememberStrideHaptics()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val locale: Locale = LocalConfiguration.current.locales[0]
    // Mon, Wed and Fri rows get a label (GitHub style).
    val weekdays = listOf(0, 2, 4).associateWith { DayOfWeek.MONDAY.plus(it.toLong()).getDisplayName(TextStyle.NARROW, locale) }
    val columns = heatmap.weeks.size.coerceAtLeast(1)
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val (labels, months) = with(LocalDensity.current) { LABEL_WIDTH.toDp() to MONTH_ROW.toDp() }
        val cell: Dp = ((maxWidth - labels - CELL_GAP * columns) / columns).coerceIn(2.dp, MAX_CELL)
        val height = months + cell * 7 + CELL_GAP * 6
        fun cells(density: Density, width: Float) =
            with(density) { CalendarCells(cell.toPx(), CELL_GAP.toPx(), labels.toPx(), months.toPx(), width, rtl) }
        val current by rememberUpdatedState(picked)
        val touch = if (onPick == null) {
            Modifier
        } else {
            val pick = { density: Density, width: Int, at: Offset ->
                val (week, row) = cells(density, width.toFloat()).at(at, heatmap.weeks.size)
                val day = heatmap.weeks[week].days.getOrNull(row)?.takeIf { !it.future }
                if (day != null && day.date != current) {
                    haptics.tick()
                    onPick(day.date)
                }
            }
            Modifier
                .pointerInput(heatmap, rtl) { detectTapGestures { pick(this, size.width, it) } }
                .pointerInput(heatmap, rtl) {
                    detectHorizontalDragGestures(onDragStart = { pick(this, size.width, it) }) { change, _ ->
                        change.consume()
                        pick(this, size.width, change.position)
                    }
                }
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .semantics { contentDescription = description }
                .then(touch)
        ) {
            val at = cells(this, size.width)
            val radius = CornerRadius(at.cell / 4)
            val names = heatmap.months.map { m ->
                val name = LocalDate.parse("${m.month}-01").month.getDisplayName(TextStyle.SHORT, locale)
                val layout = measurer.measure(name, labelStyle)
                val left = if (rtl) at.x(m.weekIndex) + at.cell - layout.size.width else at.x(m.weekIndex)
                layout to left.coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
            }
            labelsThatFit(names.map { (layout, left) -> left..left + layout.size.width }, MONTH_GAP.toPx()).forEach { i ->
                drawText(names[i].first, topLeft = Offset(names[i].second, 0f))
            }
            weekdays.forEach { (row, label) ->
                val layout = measurer.measure(label, labelStyle)
                val y = at.y(row) + (at.cell - layout.size.height) / 2
                drawText(layout, topLeft = Offset(if (rtl) size.width - layout.size.width else 0f, y))
            }
            heatmap.weeks.forEachIndexed { week, w ->
                w.days.forEachIndexed { row, d ->
                    if (!d.future) {
                        val corner = Offset(at.x(week), at.y(row))
                        drawRoundRect(levelColors[d.level.coerceIn(0, 4)], corner, Size(at.cell, at.cell), radius)
                        if (d.date == picked) drawRoundRect(ring, corner, Size(at.cell, at.cell), radius, style = Stroke(2.dp.toPx()))
                    }
                }
            }
        }
    }
}

/** "Less [0][1][2][3][4] More". Decorative: the grid's description already explains the colours. */
@Composable
private fun CalendarLegend(modifier: Modifier = Modifier) {
    val levelColors = calendarLevelColors()
    val style = MaterialTheme.typography.labelSmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = stringResource(R.string.fitness_calendar_less), style = style, color = muted)
        levelColors.forEach { c ->
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(c, RoundedCornerShape(2.dp))
            )
        }
        Text(text = stringResource(R.string.fitness_calendar_more), style = style, color = muted)
    }
}
