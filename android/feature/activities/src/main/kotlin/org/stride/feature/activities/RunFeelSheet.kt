package org.stride.feature.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideSheet
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.component.shrinkToFit
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.model.RunFeel
import org.stride.core.shared.runs.RunFeelView
import org.stride.core.shared.today.RunNoteNotice
import org.stride.core.ui.checkin.Emergency
import org.stride.core.ui.checkin.SignQuestionCard

const val RUN_FEEL_TAG = "run.feel"
const val RUN_FEEL_SHEET_TAG = "run.feel.sheet"
const val RUN_FEEL_SAVE_TAG = "run.feel.save"
const val RUN_FEEL_REMOVE_TAG = "run.feel.remove"
const val RUN_FEEL_NOTE_TAG = "run.feel.note"
const val RUN_FEEL_FAILED_TAG = "run.feel.failed"

/** What a warning sign in the note led to; the question's own tags are the check-in's. */
const val RUN_NOTE_SHEET_TAG = "run.note.sheet"
const val RUN_NOTE_ACTION_TAG = "run.note.action"
const val RUN_NOTE_UNSAVED_TAG = "run.note.unsaved"

/** The tag of one effort choice: `run.feel.effort.7`. */
fun runFeelEffortTag(effort: Int): String = "run.feel.effort.$effort"

/** How the run felt (RVP-041): an invitation while empty, then the runner's own words. It changes no number. */
@Composable
internal fun FeelCard(
    feel: RunFeelView?,
    onSave: (Int?, String?) -> Unit,
    modifier: Modifier = Modifier,
    state: FeelState = FeelState()
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val empty = feel?.effortText == null && feel?.note == null
    Surface(
        onClick = { open = true },
        modifier = modifier.fillMaxWidth().testTag(RUN_FEEL_TAG),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val effort = feel?.effort
            if (effort == null) {
                Icon(imageVector = Icons.Outlined.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            } else {
                Text(
                    text = effort.toString(),
                    style = StrideTheme.numerals.metric,
                    modifier = Modifier.shrinkToFit().clearAndSetSemantics {}
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = isolated(stringResource(R.string.run_feel_title)), style = MaterialTheme.typography.titleMedium)
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                feel?.effortText?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium, color = muted) }
                feel?.note?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
                if (empty) {
                    Text(text = stringResource(R.string.run_feel_empty), style = MaterialTheme.typography.bodyMedium, color = muted)
                }
                if (state.unsaved != null) {
                    Text(
                        text = stringResource(R.string.run_feel_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag(RUN_FEEL_FAILED_TAG).semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
        }
    }
    if (open) {
        FeelSheet(
            feel = feel,
            unsaved = state.unsaved,
            onSave = { effort, note ->
                open = false
                onSave(effort, note)
            },
            onDismiss = { open = false }
        )
    }
}

@Composable
private fun FeelSheet(feel: RunFeelView?, unsaved: FeelDraft?, onSave: (Int?, String?) -> Unit, onDismiss: () -> Unit) {
    StrideSheet(
        onDismiss = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.testTag(RUN_FEEL_SHEET_TAG)
    ) {
        FeelForm(feel, onSave, unsaved = unsaved)
    }
}

/**
 * What the note on the run led to: the question about a warning sign, with training stopped already, or what to do now. Alone
 * in its sheet; closing it without an answer leaves the stop.
 */
@Composable
internal fun RunNoteSheet(state: FeelState, actions: RunDetailActions) {
    if (state.asking == null && state.notice == null) return
    StrideSheet(onDismiss = actions.onCloseFeel, modifier = Modifier.testTag(RUN_NOTE_SHEET_TAG)) {
        RunNoteContent(state, actions)
    }
}

@Composable
internal fun RunNoteContent(state: FeelState, actions: RunDetailActions, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val asking = state.asking
        val notice = state.notice
        if (asking != null) {
            SignQuestionCard(asking, onAnswer = actions.onSign, busy = state.answering, failed = state.answerFailed)
            if (state.stopUnsaved) StopUnsaved()
        } else if (notice != null) {
            Column(
                modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = notice.title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() }
                )
                Emergency()
                Text(text = notice.text, style = MaterialTheme.typography.bodyLarge)
                if (state.stopUnsaved && notice == RunNoteNotice.STOPPED) StopUnsaved()
            }
            StrideButton(
                text = notice.action,
                onClick = {
                    actions.onCloseFeel()
                    when (notice) {
                        RunNoteNotice.STOPPED -> actions.onOpenToday()
                        RunNoteNotice.OLDER -> actions.onOpenCheckIn()
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag(RUN_NOTE_ACTION_TAG)
            )
        }
    }
}

/** The stop is not in the file (#1322). */
@Composable
private fun StopUnsaved() = Text(
    text = stringResource(R.string.run_note_unsaved),
    style = MaterialTheme.typography.bodyLarge,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.testTag(RUN_NOTE_UNSAVED_TAG).semantics { liveRegion = LiveRegionMode.Polite }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeelForm(
    feel: RunFeelView?,
    onSave: (Int?, String?) -> Unit,
    modifier: Modifier = Modifier,
    /** What the last try could not save, to go on from. */
    unsaved: FeelDraft? = null
) {
    val haptics = rememberStrideHaptics()
    val start = unsaved ?: FeelDraft(feel?.effort, feel?.note)
    var effort by rememberSaveable { mutableStateOf(start.effort) }
    var note by rememberSaveable { mutableStateOf(start.note.orEmpty()) }
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.run_feel_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            text = effort?.let { stringResource(R.string.run_feel_effort_value, it, RunFeel.effortWord(it)) }
                ?: stringResource(R.string.run_feel_effort_hint),
            style = MaterialTheme.typography.titleMedium,
            color = if (effort == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = EFFORTS_PER_ROW
        ) {
            for (value in RunFeel.MIN_EFFORT..RunFeel.MAX_EFFORT) {
                EffortChoice(
                    value = value,
                    selected = effort == value,
                    onClick = {
                        haptics.tick()
                        effort = if (effort == value) null else value
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(RunFeel.MAX_NOTE_LENGTH) },
            modifier = Modifier.fillMaxWidth().testTag(RUN_FEEL_NOTE_TAG),
            label = { Text(stringResource(R.string.run_feel_note)) },
            supportingText = { Text(stringResource(R.string.run_feel_note_hint)) },
            minLines = 2,
            maxLines = 5
        )
        StrideButton(
            text = stringResource(R.string.run_feel_save),
            onClick = {
                haptics.confirm()
                onSave(effort, note)
            },
            enabled = effort != null || note.isNotBlank(),
            modifier = Modifier.fillMaxWidth().testTag(RUN_FEEL_SAVE_TAG)
        )
        if (feel != null) {
            StrideTextButton(
                text = stringResource(R.string.run_feel_remove),
                onClick = { onSave(null, null) },
                modifier = Modifier.align(Alignment.CenterHorizontally).testTag(RUN_FEEL_REMOVE_TAG)
            )
        }
    }
}

private const val EFFORTS_PER_ROW = 5

@Composable
private fun EffortChoice(value: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val word = RunFeel.effortWord(value)
    Box(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(MaterialTheme.shapes.small)
            .background(if (selected) scheme.primary else scheme.surfaceContainerHighest)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "$value, $word" }
            .testTag(runFeelEffortTag(value)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = value.toString(),
            style = StrideTheme.numerals.stat,
            color = if (selected) scheme.onPrimary else scheme.onSurface,
            modifier = Modifier.clearAndSetSemantics {}
        )
    }
}
