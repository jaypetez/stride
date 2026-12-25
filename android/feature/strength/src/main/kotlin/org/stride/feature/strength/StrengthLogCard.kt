package org.stride.feature.strength

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.strength.StrengthLogEntry
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.strength.strengthSession
import org.stride.core.ui.Format

/** The last two weeks' sessions. One opens at a time ([openId]) to correct how it felt or delete it; changes apply at once. */
@Composable
internal fun LogCard(
    log: List<StrengthLogEntry>,
    openId: Long?,
    onOpen: (Long?) -> Unit,
    actions: StrengthOverviewActions,
    modifier: Modifier = Modifier
) {
    StrideCard(modifier = modifier.testTag("strength.log")) {
        log.forEach { entry ->
            val isOpen = entry.id == openId
            LogRow(entry, isOpen, onClick = { onOpen(if (isOpen) null else entry.id) })
            if (isOpen) {
                // Opened from the hero, the entry can be below the fold.
                val view = remember { BringIntoViewRequester() }
                LaunchedEffect(entry.id) { view.bringIntoView() }
                FeelChoices(
                    selected = entry.feel,
                    onSelect = { actions.onFeel(entry.id, it) },
                    modifier = Modifier.bringIntoViewRequester(view)
                )
                if (entry.feel == StrengthFeel.HURT) {
                    Text(text = stringResource(R.string.strength_log_hurt), style = MaterialTheme.typography.bodyMedium)
                }
                DeleteEntry(entry.id, actions.onDeleteLog)
            }
        }
    }
}

@Composable
private fun LogRow(entry: StrengthLogEntry, isOpen: Boolean, onClick: () -> Unit) {
    val name = strengthSession(entry.sessionId)?.name ?: stringResource(R.string.strength_title)
    val feel = stringResource(entry.feel?.labelRes ?: R.string.strength_log_no_feel)
    val stoppedEarly = stringResource(R.string.strength_log_short)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .testTag("strength.log.${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StrideTheme.spacing.md)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.strength_log_line, Format.day(entry.date), name),
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = if (entry.completed) feel else stringResource(R.string.strength_log_line, feel, stoppedEarly),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = stringResource(if (isOpen) R.string.strength_log_close else R.string.strength_log_change),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/** Asks once more, since a deleted session is gone. */
@Composable
private fun DeleteEntry(id: Long, onDelete: (Long) -> Unit) {
    var asking by rememberSaveable(id) { mutableStateOf(false) }
    if (!asking) {
        StrideTextButton(stringResource(R.string.strength_log_delete), { asking = true }, Modifier.testTag("strength.log.delete"))
        return
    }
    Text(text = stringResource(R.string.strength_log_delete_ask), style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(StrideTheme.spacing.sm)) {
        StrideOutlinedButton(
            text = stringResource(R.string.strength_log_delete),
            onClick = { onDelete(id) },
            modifier = Modifier.testTag("strength.log.deleteConfirm")
        )
        StrideTextButton(stringResource(R.string.strength_log_keep), { asking = false }, Modifier.testTag("strength.log.keep"))
    }
}
