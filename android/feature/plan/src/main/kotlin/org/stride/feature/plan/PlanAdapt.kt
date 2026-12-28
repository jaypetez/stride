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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.AppliedAdaptation
import org.stride.core.data.plan.PlanAdaptationState
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags
import org.stride.core.ui.plainWords
import org.stride.core.ui.watch.SEND_TO_WATCH_TAG

/*
 * The adaptive plan (PLAN-064): a session's status glyph and its actions, and the notice that says what changed the
 * plan and why. Every status is a glyph plus a word, never colour alone.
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
 * A session's actions (PLAN-064): mark it done or skipped, or with [canUnlink] take off its mark or the run matched to it,
 * also when that run shows no mark. A 48 dp overflow button
 * that TalkBack names with the session and its day.
 */
@Composable
internal fun SessionActions(
    title: String,
    date: String,
    canUnlink: Boolean,
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    onMark: ((PlanProgressAction) -> Unit)?,
    modifier: Modifier = Modifier,
    canBeDone: Boolean = true,
    onMove: (() -> Unit)? = null,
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
                if (canBeDone) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.plan_mark_done)) },
                        onClick = { choose(PlanProgressAction.DONE) },
                        modifier = Modifier.testTag(TestTags.PLAN_MARK_DONE)
                    )
                }
                DropdownMenuItem(text = {
                    Text(stringResource(R.string.plan_mark_skipped))
                }, onClick = { choose(PlanProgressAction.SKIPPED) })
                if (canUnlink) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.plan_mark_unlink)) },
                        onClick = { choose(PlanProgressAction.UNLINK) }
                    )
                }
            }
            if (onMove != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plan_move_session)) },
                    onClick = {
                        onExpanded(false)
                        onMove()
                    },
                    modifier = Modifier.testTag("plan.session.move")
                )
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
private fun AppliedAdaptation.headlineRes(): Int = when (kind) {
    AdaptationKind.CHECKPOINT_RAISE -> R.string.plan_adapt_raise

    AdaptationKind.GAP -> R.string.plan_adapt_gap

    AdaptationKind.EASED -> R.string.plan_adapt_eased

    // The reasons name an edit; a rebuild may have none.
    AdaptationKind.MANUAL -> if (key.startsWith("edit:")) R.string.plan_adapt_manual else R.string.plan_adapt_rebuilt
}

/** True when something changed the plan lately, or is waiting to. An older change is in the [ChangeHistory]. */
internal fun PlanAdaptationState?.hasNews(): Boolean = this != null && (news != null || pending.isNotEmpty())

/**
 * What changed the plan and why, with Undo in reach (one level), and what waits for another day (PLAN-064). The days it
 * changed open on demand. Every fact is a sentence; nothing relies on colour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChangeNotice(state: PlanAdaptationState?, busy: Boolean, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val change = state?.news
    val pending = state?.pending.orEmpty()
    var open by rememberSaveable(change?.key) { mutableStateOf(false) }
    StrideCard(
        modifier = modifier.testTag("plan.notice"),
        title = stringResource(change?.headlineRes() ?: R.string.plan_adapt_pending),
        subtitle = change?.let { Format.day(it.date) }
    ) {
        change?.reasons?.forEach { Text(text = isolated(plainWords(it)), style = MaterialTheme.typography.bodyMedium) }
        if (open) change?.changes?.forEach { ChangedDay(Format.day(it.date), it.before, it.after) }
        if (change != null && pending.isNotEmpty()) FieldLabel(stringResource(R.string.plan_adapt_pending))
        pending.forEach { Text(text = isolated(plainWords(it)), style = MaterialTheme.typography.bodyMedium) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (change != null && state.canUndo) {
                StrideTextButton(
                    text = stringResource(R.string.plan_undo),
                    onClick = onUndo,
                    enabled = !busy,
                    modifier = Modifier.testTag("plan.notice.undo")
                )
            }
            if (!change?.changes.isNullOrEmpty()) {
                StrideTextButton(
                    text = stringResource(if (open) R.string.plan_adapt_hide else R.string.plan_adapt_show),
                    onClick = { open = !open },
                    modifier = Modifier.testTag("plan.notice.more")
                )
            }
        }
    }
}

/** The changes that are over, newest first: what changed the plan, when and why. */
@Composable
internal fun ChangeHistory(changes: List<AppliedAdaptation>, modifier: Modifier = Modifier) {
    var all by rememberSaveable { mutableStateOf(false) }
    StrideCard(modifier = modifier.testTag("plan.history"), title = stringResource(R.string.plan_history)) {
        changes.take(if (all) changes.size else HISTORY_SHOWN).forEach { c ->
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = isolated(stringResource(c.headlineRes())),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                MutedText(Format.day(c.date))
                c.reasons.forEach { Text(text = isolated(plainWords(it)), style = MaterialTheme.typography.bodyMedium) }
            }
        }
        if (changes.size > HISTORY_SHOWN) {
            StrideTextButton(
                text = stringResource(if (all) R.string.plan_history_less else R.string.plan_history_all),
                onClick = { all = !all },
                modifier = Modifier.testTag("plan.history.more")
            )
        }
    }
}

private const val HISTORY_SHOWN = 3

/** One changed day: what it was, and what it is now. */
@Composable
internal fun ChangedDay(day: String, before: String, after: String, modifier: Modifier = Modifier, reason: String? = null) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(text = isolated(day), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        MutedText(stringResource(R.string.plan_change_before, before))
        Text(text = isolated(stringResource(R.string.plan_change_after, after)), style = MaterialTheme.typography.bodyMedium)
        reason?.let { MutedText(plainWords(it)) }
    }
}
