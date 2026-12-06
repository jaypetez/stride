package org.stride.feature.fitness

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import org.stride.core.designsystem.component.StatTile
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.calendar.Streaks
import org.stride.core.ui.Format

/** Share of the accent mixed into the surface for load levels 1..4 (level 0 is the raised surface). */
private val LEVEL_MIX = listOf(0f, 0.3f, 0.55f, 0.8f, 1f)

private val CELL_GAP = 3.dp
private val LABEL_WIDTH = 18.dp
private val MONTH_ROW = 16.dp

/** Heatmap colours from Night track tokens: rest days on the raised surface, load levels as accent mixes. */
@Composable
internal fun calendarLevelColors(): List<Color> {
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val rest = MaterialTheme.colorScheme.surfaceContainerHighest
    val accent = StrideTheme.colors.fitness
    return LEVEL_MIX.mapIndexed { level, mix -> if (level == 0) rest else lerp(surface, accent, mix) }
}

/** RACE-020: streak tiles above a GitHub-style heatmap of daily load. Every number and level comes from core:science. */
@Composable
internal fun CalendarCard(heatmap: CalendarHeatmap, streaks: Streaks, modifier: Modifier = Modifier) {
    val colors = StrideTheme.colors
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.fitness_calendar_title),
        subtitle = pluralStringResource(R.plurals.fitness_calendar_subtitle, heatmap.activeDays, heatmap.activeDays, heatmap.weeks.size)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(
                label = stringResource(R.string.fitness_streak_days),
                value = streaks.currentDays.toString(),
                caption = stringResource(R.string.fitness_streak_longest, streaks.longestDays),
                accent = colors.fitness,
                icon = StrideIcon.Fire,
                modifier = Modifier.weight(1f)
            )
            StatTile(
                label = stringResource(R.string.fitness_streak_weeks),
                value = streaks.currentWeeks.toString(),
                caption = stringResource(R.string.fitness_streak_longest, streaks.longestWeeks),
                accent = colors.form,
                icon = StrideIcon.Calendar,
                modifier = Modifier.weight(1f)
            )
        }
        val description = stringResource(
            R.string.fitness_calendar_description,
            heatmap.start?.let { Format.shortDate(it) }.orEmpty(),
            heatmap.end?.let { Format.shortDate(it) }.orEmpty(),
            heatmap.activeDays,
            streaks.currentDays,
            streaks.longestDays,
            streaks.currentWeeks,
            streaks.longestWeeks
        )
        CalendarGrid(heatmap, description)
        CalendarLegend()
    }
}

/** The 7-row grid (Monday first), one column per week, mirrored in right-to-left layouts. */
@Composable
private fun CalendarGrid(heatmap: CalendarHeatmap, description: String, modifier: Modifier = Modifier) {
    val levelColors = calendarLevelColors()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = labelColor)
    val measurer = rememberTextMeasurer()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val locale: Locale = LocalConfiguration.current.locales[0]
    // Mon, Wed and Fri rows get a label (GitHub style).
    val weekdays = listOf(0, 2, 4).associateWith { DayOfWeek.MONDAY.plus(it.toLong()).getDisplayName(TextStyle.NARROW, locale) }
    val columns = heatmap.weeks.size.coerceAtLeast(1)
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cell: Dp = ((maxWidth - LABEL_WIDTH - CELL_GAP * columns) / columns).coerceAtLeast(2.dp)
        val height = MONTH_ROW + cell * 7 + CELL_GAP * 6
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .semantics { contentDescription = description }
        ) {
            val cellPx = cell.toPx()
            val gapPx = CELL_GAP.toPx()
            val labelPx = LABEL_WIDTH.toPx()
            val topPx = MONTH_ROW.toPx()
            val radius = CornerRadius(2.dp.toPx())
            fun x(week: Int): Float {
                val ltr = labelPx + gapPx + week * (cellPx + gapPx)
                return if (rtl) size.width - ltr - cellPx else ltr
            }
            heatmap.months.forEach { m ->
                val name = LocalDate.parse("${m.month}-01").month.getDisplayName(TextStyle.SHORT, locale)
                val layout = measurer.measure(name, labelStyle)
                val left = if (rtl) x(m.weekIndex) + cellPx - layout.size.width else x(m.weekIndex)
                drawText(layout, topLeft = Offset(left.coerceIn(0f, size.width - layout.size.width), 0f))
            }
            weekdays.forEach { (row, label) ->
                val layout = measurer.measure(label, labelStyle)
                val y = topPx + row * (cellPx + gapPx) + (cellPx - layout.size.height) / 2
                drawText(layout, topLeft = Offset(if (rtl) size.width - layout.size.width else 0f, y))
            }
            heatmap.weeks.forEachIndexed { week, w ->
                w.days.forEachIndexed { row, d ->
                    if (!d.future) {
                        drawRoundRect(
                            color = levelColors[d.level.coerceIn(0, 4)],
                            topLeft = Offset(x(week), topPx + row * (cellPx + gapPx)),
                            size = Size(cellPx, cellPx),
                            cornerRadius = radius
                        )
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
