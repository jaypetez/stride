package org.stride.feature.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.textColor
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.session.SessionMoveDay
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.ui.Format

/** What the edit sheet can do. */
class SessionEditActions(
    val onClose: () -> Unit = {},
    val onMoveTo: (SessionMoveDay) -> Unit = {},
    val onShorten: (minutes: Int) -> Unit = {},
    val onApply: () -> Unit = {},
    val onAlternative: () -> Unit = {}
)

/** Move or shorten: pick, see what it does to the plan, then confirm. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionEditSheet(edit: SessionEditState, model: SessionScreenModel, actions: SessionEditActions) {
    ModalBottomSheet(
        onDismissRequest = actions.onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // A window of its own: its tags are resource ids only when it says so too.
        modifier = Modifier.testTag("session.edit").semantics { testTagsAsResourceId = true }
    ) { SessionEditContent(edit, model, actions) }
}

@Composable
internal fun SessionEditContent(
    edit: SessionEditState,
    model: SessionScreenModel,
    actions: SessionEditActions,
    modifier: Modifier = Modifier
) {
    val preview = edit.preview
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when {
            edit.checking -> Row(
                modifier = Modifier.padding(vertical = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                CircularProgressIndicator()
                Text(stringResource(R.string.session_edit_checking), style = MaterialTheme.typography.bodyLarge)
            }

            preview != null -> {
                if (edit.planChanged) {
                    Text(
                        text = stringResource(R.string.session_edit_plan_changed),
                        style = MaterialTheme.typography.bodyLarge,
                        color = StrideTone.Caution.textColor(),
                        modifier = Modifier.testTag("session.edit.changed").semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                Preview(preview, edit.applying, moves = edit.kind == SessionEditKind.MOVE, actions)
            }

            edit.kind == SessionEditKind.MOVE -> {
                Title(stringResource(R.string.session_move_title))
                Hint(stringResource(R.string.session_move_hint))
                model.moveDays.forEach { day ->
                    Pick(
                        title = Format.day(day.date),
                        hint = stringResource(if (day.taken) R.string.session_move_swap else R.string.session_move_free),
                        tag = "session.move.${day.date}",
                        onClick = { actions.onMoveTo(day) }
                    )
                }
            }

            else -> {
                Title(stringResource(R.string.session_shorten_title))
                Hint(stringResource(R.string.session_shorten_hint))
                model.shorterMinutes.forEach { minutes ->
                    Pick(
                        title = pluralStringResource(R.plurals.session_shorten_to, minutes, minutes),
                        hint = null,
                        tag = "session.shorten.$minutes",
                        onClick = { actions.onShorten(minutes) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Pick(title: String, hint: String?, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Column(modifier = Modifier.heightIn(min = 56.dp).padding(16.dp), verticalArrangement = Arrangement.Center) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            hint?.let { Hint(it) }
        }
    }
}

/** The change in the engine's words: does it fit, what it touches, and the closest one that fits when it does not. */
@Composable
private fun Preview(preview: PlanEditPreview, applying: Boolean, moves: Boolean, actions: SessionEditActions) {
    val adjusted = preview.status == PlanEditStatus.ADJUSTED
    Text(
        text = stringResource(
            when (preview.status) {
                PlanEditStatus.READY -> R.string.session_edit_fits
                PlanEditStatus.ADJUSTED -> R.string.session_edit_adjusted
                PlanEditStatus.REFUSED -> R.string.session_edit_refused
            }
        ),
        style = MaterialTheme.typography.labelLarge,
        color = (if (preview.status == PlanEditStatus.READY) StrideTone.Positive else StrideTone.Caution).textColor(),
        modifier = Modifier.testTag("session.edit.status").semantics { liveRegion = LiveRegionMode.Polite }
    )
    Title(preview.title)
    Text(preview.message, style = MaterialTheme.typography.bodyLarge)
    preview.limits.filter { it != preview.message }.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    preview.changes.take(SHOWN_DAYS).forEach { day ->
        Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Text(Format.day(day.date), style = MaterialTheme.typography.labelLarge)
            Text(
                day.before,
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(day.after, style = MaterialTheme.typography.bodyLarge)
        }
    }
    val more = preview.changes.size - SHOWN_DAYS
    if (more > 0) Hint(pluralStringResource(R.plurals.session_edit_more, more, more))
    preview.notes.forEach { Hint(it) }
    if (moves && preview.canApply) Hint(stringResource(R.string.session_move_lost))
    if (preview.canApply) {
        StrideButton(
            text = stringResource(if (adjusted) R.string.session_edit_apply_eased else R.string.session_edit_apply),
            onClick = actions.onApply,
            loading = applying,
            modifier = Modifier.fillMaxWidth().testTag("session.edit.apply")
        )
    }
    preview.alternative?.let {
        StrideOutlinedButton(
            text = it.text,
            onClick = actions.onAlternative,
            enabled = !applying,
            modifier = Modifier.fillMaxWidth().testTag("session.edit.alternative")
        )
    }
    StrideTextButton(
        text = stringResource(R.string.session_edit_cancel),
        onClick = actions.onClose,
        enabled = !applying,
        modifier = Modifier.testTag("session.edit.cancel")
    )
}

private const val SHOWN_DAYS = 4
