package org.stride.feature.plan

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.PlanAdaptationState
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags
import org.stride.core.ui.watch.SEND_TO_WATCH_TAG

/*
 * The adaptive plan on Android (PLAN-064): each session's status mark and its actions, and the banner that says what
 * the adaptation loop changed and why, what waits for tomorrow, with Undo, "Re-plan now" and the illness check-in.
 * Every status is a glyph plus a word, never colour alone.
 */

@StringRes
internal fun SessionStatus.labelRes(): Int = when (this) {
    SessionStatus.COMPLETED -> R.string.plan_status_completed
    SessionStatus.PARTIAL -> R.string.plan_status_partial
    SessionStatus.MISSED -> R.string.plan_status_missed
    SessionStatus.SKIPPED -> R.string.plan_status_skipped
    SessionStatus.PENDING -> R.string.plan_status_pending
}

private val MarkSize = 16.dp

/** A session's status: its glyph and its word. Inside the day row, TalkBack reads the word with the session. */
@Composable
internal fun StatusMark(status: SessionStatus, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusGlyph(status)
        Text(
            text = stringResource(status.labelRes()),
            style = MaterialTheme.typography.labelMedium,
            color = if (status == SessionStatus.PENDING) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * The status glyph (decorative; the word says the same): completed a lime check, partial a half-filled lane, missed a
 * slate strike through a ring, skipped a ring with a bar, pending an empty ring. Mirrored in RTL.
 */
@Composable
internal fun StatusGlyph(status: SessionStatus, modifier: Modifier = Modifier) {
    val colors = StrideTheme.colors
    val ink = when (status) {
        SessionStatus.COMPLETED, SessionStatus.PARTIAL -> colors.form
        SessionStatus.MISSED, SessionStatus.SKIPPED, SessionStatus.PENDING -> colors.axis
    }
    Canvas(modifier = modifier.size(MarkSize).clearAndSetSemantics { }) {
        val stroke = 2.dp.toPx()
        val w = size.width
        val h = size.height
        val rtl = layoutDirection == LayoutDirection.Rtl
        val ring = { drawCircle(ink, radius = w / 2 - stroke / 2, style = Stroke(stroke)) }
        when (status) {
            SessionStatus.COMPLETED -> {
                val path = Path().apply {
                    moveTo(w * 0.1f, h * 0.55f)
                    lineTo(w * 0.4f, h * 0.85f)
                    lineTo(w * 0.9f, h * 0.15f)
                }
                drawPath(path, ink, style = Stroke(stroke * 1.25f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            SessionStatus.PARTIAL -> {
                val top = h * 0.25f
                val laneH = h * 0.5f
                drawRect(ink, Offset(stroke / 2, top), Size(w - stroke, laneH), style = Stroke(stroke))
                drawRect(ink, Offset(if (rtl) w / 2 else 0f, top), Size(w / 2, laneH))
            }

            SessionStatus.MISSED -> {
                ring()
                val a = if (rtl) Offset(w * 0.2f, h * 0.2f) else Offset(w * 0.8f, h * 0.2f)
                val b = if (rtl) Offset(w * 0.8f, h * 0.8f) else Offset(w * 0.2f, h * 0.8f)
                drawLine(ink, a, b, strokeWidth = stroke, cap = StrokeCap.Round)
            }

            SessionStatus.SKIPPED -> {
                ring()
                drawLine(ink, Offset(w * 0.3f, h / 2), Offset(w * 0.7f, h / 2), strokeWidth = stroke, cap = StrokeCap.Round)
            }

            SessionStatus.PENDING -> ring()
        }
    }
}

/**
 * A session's actions (PLAN-064): mark it done or skipped, or unlink the run matched to it. A 48 dp overflow button
 * that TalkBack names with the session and its day; the same menu opens on a long press of the session.
 */
@Composable
internal fun SessionActions(
    title: String,
    date: String,
    status: SessionStatus,
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    onMark: ((PlanProgressAction) -> Unit)?,
    modifier: Modifier = Modifier,
    onSendToWatch: (() -> Unit)? = null
) {
    Box(modifier = modifier) {
        IconButton(onClick = { onExpanded(true) }, modifier = Modifier.size(48.dp).testTag(TestTags.sessionActions(date))) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = stringResource(R.string.plan_session_actions, title, Format.day(date))
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpanded(false) },
            // A window of its own: its tags are resource ids only when it says so too.
            modifier = Modifier.semantics { testTagsAsResourceId = true }
        ) {
            val choose = { action: PlanProgressAction ->
                onExpanded(false)
                onMark?.invoke(action)
            }
            if (onMark != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plan_mark_done)) },
                    onClick = { choose(PlanProgressAction.DONE) },
                    modifier = Modifier.testTag(TestTags.PLAN_MARK_DONE)
                )
                DropdownMenuItem(text = {
                    Text(stringResource(R.string.plan_mark_skipped))
                }, onClick = { choose(PlanProgressAction.SKIPPED) })
                if (status != SessionStatus.PENDING) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.plan_mark_unlink)) },
                        onClick = { choose(PlanProgressAction.UNLINK) }
                    )
                }
            }
            if (onSendToWatch != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(CoreUiR.string.watch_send)) },
                    onClick = {
                        onExpanded(false)
                        onSendToWatch()
                    },
                    modifier = Modifier.testTag(SEND_TO_WATCH_TAG)
                )
            }
        }
    }
}

@StringRes
private fun AdaptationKind.headlineRes(): Int = when (this) {
    AdaptationKind.CHECKPOINT_RAISE -> R.string.plan_adapt_raise
    AdaptationKind.GAP -> R.string.plan_adapt_gap
    AdaptationKind.MANUAL -> R.string.plan_adapt_manual
}

/** The banner's callbacks. */
internal data class AdaptActions(
    val onReplan: () -> Unit = {},
    val onUndo: () -> Unit = {},
    val onCheckIn: () -> Unit = {}
)

/**
 * The re-plan banner above the current week (PLAN-064): the change behind this revision with its reasons and per-day
 * changes, the changes waiting for tomorrow, then Undo (one level), "Re-plan now" (Daniels plans only) and the illness
 * check-in. Every fact is a sentence; nothing relies on colour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdaptationBanner(
    state: PlanAdaptationState?,
    canReplan: Boolean,
    replanning: Boolean,
    actions: AdaptActions,
    modifier: Modifier = Modifier
) {
    val change = state?.lastChange
    val pending = state?.pending.orEmpty()
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.plan_adapt_title),
        subtitle = if (change == null && pending.isEmpty()) stringResource(R.string.plan_adapt_none) else null
    ) {
        if (change != null) {
            Text(
                text = stringResource(change.kind.headlineRes(), change.revision, Format.day(change.date)),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            change.reasons.forEach { reason ->
                Text(text = stringResource(R.string.plan_adapt_reason, reason), style = MaterialTheme.typography.bodyMedium)
            }
            change.changes.forEach { c ->
                Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Text(text = Format.day(c.date), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(text = stringResource(R.string.plan_adapt_change, c.before, c.after), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (pending.isNotEmpty()) {
            Text(
                text = stringResource(R.string.plan_adapt_pending),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            pending.forEach { p -> Text(text = p, style = MaterialTheme.typography.bodyMedium) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (canReplan) {
                StrideOutlinedButton(
                    text = stringResource(R.string.plan_replan_now),
                    onClick = actions.onReplan,
                    enabled = !replanning,
                    modifier = Modifier.testTag(TestTags.PLAN_REPLAN)
                )
            }
            if (state?.canUndo == true) {
                StrideTextButton(
                    text = stringResource(R.string.plan_undo),
                    onClick = actions.onUndo,
                    enabled = !replanning,
                    modifier = Modifier.testTag(TestTags.PLAN_UNDO)
                )
            }
            StrideTextButton(
                text = stringResource(R.string.plan_check_in),
                onClick = actions.onCheckIn,
                modifier = Modifier.testTag(TestTags.PLAN_CHECK_IN)
            )
        }
    }
}

/** A key entry for the checkpoint ticks on the season strip: the tick glyph and its word. */
@Composable
internal fun CheckpointKey(modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusGlyph(SessionStatus.COMPLETED)
        Text(
            text = stringResource(R.string.plan_strip_key_checkpoint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
