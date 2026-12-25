package org.stride.feature.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.time.LocalDate
import kotlin.math.roundToInt
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.shared.plan.PlanWeekDay
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.SessionState
import org.stride.core.ui.Format

/** The day's runs in words, or that it is a rest day. */
@Composable
private fun PlanWeekDay.words(): String = sessions.filter { it.state != SessionState.REST }.joinToString(", ") { it.title }
    .ifEmpty { stringResource(R.string.plan_rest_day) }

private val PlanWeekDay.canMove: Boolean get() = canEdit && sessions.any { it.state != SessionState.REST }

/** A week of runs to move: drag one by its handle onto another day, or pick the day from its Move menu. */
@Composable
internal fun MoveRuns(state: PlanEditUiState, actions: PlanEditActions) {
    val week = state.week ?: return
    WeekPicker(week, state.firstWeek..state.lastWeek, actions.onWeek)
    MoveList(week, enabled = !state.checking, onMove = actions.onMove)
}

@Composable
private fun WeekPicker(week: PlanWeekModel, range: IntRange, onWeek: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { onWeek(week.weekNumber - 1) },
            enabled = week.weekNumber > range.first,
            modifier = Modifier.testTag("plan.move.previous")
        ) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.plan_week_previous))
        }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = isolated(if (week.isCurrent) stringResource(R.string.plan_segment_week) else week.title),
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center
            )
            MutedText(weekDates(week))
        }
        IconButton(
            onClick = { onWeek(week.weekNumber + 1) },
            enabled = week.weekNumber < range.last,
            modifier = Modifier.testTag("plan.move.next")
        ) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = stringResource(R.string.plan_week_next))
        }
    }
}

/** Where a row sits in the list, in pixels. */
private data class Slot(val top: Float, val height: Int) {
    operator fun contains(y: Float) = y >= top && y < top + height
}

@Composable
private fun MoveList(week: PlanWeekModel, enabled: Boolean, onMove: (String, String) -> Unit) {
    val haptics = rememberStrideHaptics()
    val slots = remember(week.weekNumber) { mutableStateMapOf<String, Slot>() }
    var dragged by remember(week.weekNumber) { mutableStateOf<String?>(null) }
    var by by remember(week.weekNumber) { mutableFloatStateOf(0f) }

    // The day under the middle of the row being dragged. Read again on drop: the last move may not have been drawn.
    fun target(): String? = dragged?.let { from ->
        slots[from]?.let { s -> (s.top + s.height / 2f + by).let { y -> slots.entries.firstOrNull { y in it.value }?.key } }
            .takeIf { it != from }
    }
    val over = target()
    val drop by rememberUpdatedState {
        val from = dragged
        val to = target()
        dragged = null
        by = 0f
        if (from != null && to != null) {
            haptics.confirm()
            onMove(from, to)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        week.days.forEach { day ->
            val held = day.date == dragged
            MoveRow(
                day = day,
                others = week.days.filter { it.date != day.date && it.canEdit },
                target = day.date == over,
                enabled = enabled,
                onMove = { to -> onMove(day.date, to) },
                modifier = Modifier
                    .onPlaced { slots[day.date] = Slot(it.positionInParent().y, it.size.height) }
                    .zIndex(if (held) 1f else 0f)
                    .offset { IntOffset(0, if (held) by.roundToInt() else 0) }
                    .then(if (held) Modifier.shadow(8.dp, MaterialTheme.shapes.medium) else Modifier),
                handle = Modifier.pointerInput(day.date, enabled) {
                    if (!enabled) return@pointerInput
                    detectVerticalDragGestures(
                        onDragStart = {
                            haptics.longPress()
                            dragged = day.date
                            by = 0f
                        },
                        onDragEnd = { drop() },
                        onDragCancel = {
                            dragged = null
                            by = 0f
                        }
                    ) { change, amount ->
                        change.consume()
                        by += amount
                    }
                }
            )
        }
    }
}

@Composable
private fun MoveRow(
    day: PlanWeekDay,
    others: List<PlanWeekDay>,
    target: Boolean,
    enabled: Boolean,
    onMove: (String) -> Unit,
    modifier: Modifier = Modifier,
    handle: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val date = LocalDate.parse(day.date)
    val words = day.words()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(if (target) scheme.secondaryContainer else scheme.surfaceContainerHigh)
            .heightIn(min = 56.dp)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
            Text(
                text = isolated(if (day.isToday) stringResource(R.string.plan_day_today, Format.day(date)) else Format.day(date)),
                style = MaterialTheme.typography.labelMedium,
                color = if (target) scheme.onSecondaryContainer else scheme.onSurfaceVariant
            )
            Text(
                text = isolated(words),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (day.canMove) FontWeight.SemiBold else FontWeight.Normal,
                color = if (target) scheme.onSecondaryContainer else scheme.onSurface
            )
            if (target) Text(text = stringResource(R.string.plan_move_here), style = MaterialTheme.typography.labelMedium)
        }
        if (day.canMove) {
            MoveMenu(day.date, words, others, enabled, onMove)
            // The menu does the same for TalkBack and for keyboards.
            Box(
                modifier = handle.size(48.dp).testTag("plan.move.handle.${day.date}").clearAndSetSemantics { },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.DragHandle, contentDescription = null, tint = scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MoveMenu(date: String, words: String, others: List<PlanWeekDay>, enabled: Boolean, onMove: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val spoken = stringResource(R.string.plan_move_spoken, words, Format.day(date))
    Box {
        StrideTextButton(
            text = stringResource(R.string.plan_move),
            onClick = { open = true },
            enabled = enabled && others.isNotEmpty(),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp).testTag("plan.move.$date").semantics { contentDescription = spoken }
        )
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            // A window of its own: its tags are resource ids only when it says so too.
            modifier = Modifier.semantics { testTagsAsResourceId = true }
        ) {
            others.forEach { day ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(text = isolated(Format.day(day.date)), style = MaterialTheme.typography.titleSmall)
                            MutedText(day.words())
                        }
                    },
                    onClick = {
                        open = false
                        onMove(day.date)
                    },
                    modifier = Modifier.testTag("plan.move.to.${day.date}")
                )
            }
        }
    }
}
