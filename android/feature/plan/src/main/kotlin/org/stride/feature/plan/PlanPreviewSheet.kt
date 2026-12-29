package org.stride.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideSheet
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.textColor
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.shared.plan.MovedNote
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.ui.Format

/** What a change would do, before it is made. */
@Composable
internal fun PreviewSheet(state: PlanEditUiState, actions: PlanEditActions) {
    StrideSheet(onDismiss = actions.onCancel, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        val preview = state.preview
        if (preview == null) {
            Row(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                CircularProgressIndicator()
                Text(text = stringResource(R.string.plan_edit_checking), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            PreviewContent(preview, applying = state.applying, actions = actions, movedNote = state.movedNote, isNew = state.previewIsNew)
        }
    }
}

/**
 * The change in plain words: what was asked, whether it fits, the days and weeks it touches. A change that does not fit
 * says why and offers the closest one that does.
 */
@Composable
internal fun PreviewContent(
    preview: PlanEditPreview,
    applying: Boolean,
    actions: PlanEditActions,
    modifier: Modifier = Modifier,
    movedNote: MovedNote? = null,
    isNew: Boolean = false
) {
    val refused = preview.status == PlanEditStatus.REFUSED
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("plan.preview")
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (isNew) {
            Text(
                text = stringResource(R.string.plan_edit_stale),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("plan.preview.new")
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = isolated(
                    stringResource(
                        when (preview.status) {
                            PlanEditStatus.READY -> R.string.plan_preview_ready
                            PlanEditStatus.ADJUSTED -> R.string.plan_preview_adjusted
                            PlanEditStatus.REFUSED -> R.string.plan_preview_refused
                        }
                    )
                ),
                style = MaterialTheme.typography.labelLarge,
                color = when (preview.status) {
                    PlanEditStatus.READY -> StrideTone.Positive.textColor()
                    PlanEditStatus.ADJUSTED, PlanEditStatus.REFUSED -> StrideTone.Caution.textColor()
                }
            )
            Text(
                text = isolated(preview.title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
        }
        Text(text = isolated(preview.message), style = MaterialTheme.typography.bodyLarge)
        // The message already carries a lone reason.
        preview.limits.filter { it != preview.message }.forEach { Text(text = isolated(it), style = MaterialTheme.typography.bodyMedium) }
        if (!refused) {
            PreviewWeeks(preview)
            PreviewDays(preview)
            preview.notes.forEach { MutedText(it) }
            when (movedNote) {
                MovedNote.UNTIL_REBUILD -> MutedText(stringResource(R.string.plan_moved_until_rebuild))
                MovedNote.GOES_BACK -> Text(stringResource(R.string.plan_moved_goes_back), style = MaterialTheme.typography.bodyMedium)
                null -> Unit
            }
        }
        PreviewButtons(preview, applying, actions)
    }
}

/** Each week whose distance changes, before and after; a long list opens on demand. */
@Composable
private fun PreviewWeeks(preview: PlanEditPreview) {
    if (preview.weeks.isEmpty()) return
    val none = stringResource(R.string.plan_preview_nothing)
    var all by rememberSaveable(preview.title) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FieldLabel(stringResource(R.string.plan_preview_weeks))
        (if (all) preview.weeks else preview.weeks.take(SHOWN_WEEKS)).forEach { w ->
            Row(modifier = Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text = isolated(w.title), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(
                    text = isolated(stringResource(R.string.plan_preview_from_to, w.beforeText ?: none, w.afterText ?: none)),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (!all && preview.weeks.size > SHOWN_WEEKS) {
            StrideTextButton(
                text = pluralStringResource(R.plurals.plan_preview_all_weeks, preview.weeks.size, preview.weeks.size),
                onClick = { all = true },
                modifier = Modifier.testTag("plan.preview.weeks.all")
            )
        }
    }
}

private const val SHOWN_WEEKS = 4
private const val SHOWN_DAYS = 4

/** The days that change; a long list opens on demand. */
@Composable
private fun PreviewDays(preview: PlanEditPreview) {
    if (preview.changes.isEmpty()) return
    var all by rememberSaveable(preview.title) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FieldLabel(stringResource(R.string.plan_preview_days))
        val shown = if (all) preview.changes else preview.changes.take(SHOWN_DAYS)
        // With some easing, each day says why it changes: the move itself, or eased to make room for it.
        // A day held close to what was run lately says so in any case (#1323).
        val eased = preview.status == PlanEditStatus.ADJUSTED
        shown.forEach { day ->
            ChangedDay(Format.day(day.date), day.before, day.after, reason = day.reason.takeIf { eased || day.saysWhy })
        }
        if (!all && preview.changes.size > SHOWN_DAYS) {
            StrideTextButton(
                text = pluralStringResource(R.plurals.plan_preview_all_days, preview.changes.size, preview.changes.size),
                onClick = { all = true },
                modifier = Modifier.testTag("plan.preview.all")
            )
        }
    }
}

@Composable
private fun PreviewButtons(preview: PlanEditPreview, applying: Boolean, actions: PlanEditActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (preview.canApply) {
            StrideButton(
                text = stringResource(
                    if (preview.status == PlanEditStatus.ADJUSTED) R.string.plan_preview_apply_eased else R.string.plan_preview_apply
                ),
                onClick = actions.onApply,
                loading = applying,
                modifier = Modifier.fillMaxWidth().testTag("plan.preview.apply")
            )
        }
        preview.alternative?.let {
            FieldLabel(stringResource(if (preview.canApply) R.string.plan_preview_or else R.string.plan_preview_instead))
            OpenRow(
                title = it.text,
                onClick = actions.onAlternative,
                enabled = !applying,
                modifier = Modifier.testTag("plan.preview.alternative")
            )
        }
        StrideTextButton(
            text = stringResource(R.string.plan_preview_cancel),
            onClick = actions.onCancel,
            enabled = !applying,
            modifier = Modifier.fillMaxWidth().testTag("plan.preview.cancel")
        )
    }
}
