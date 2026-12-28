package org.stride.core.ui.checkin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.shared.today.AfterDeleting
import org.stride.core.shared.today.DeletedAnswers
import org.stride.core.ui.R
import org.stride.core.ui.TestTags

/** Answers about illness and pain that are kept and can be deleted: what that does today, and [onDelete] once confirmed. */
class SavedAnswers(val then: DeletedAnswers, val onDelete: () -> Unit)

/** "Delete my saved answers", there for as long as any is kept, also when it no longer holds anything back. */
@Composable
fun DeleteSavedAnswers(saved: SavedAnswers?, modifier: Modifier = Modifier) {
    if (saved == null) return
    var asking by rememberSaveable { mutableStateOf(false) }
    StrideTextButton(
        text = stringResource(R.string.checkin_delete_all),
        onClick = { asking = true },
        modifier = modifier.testTag(TestTags.CHECK_IN_DELETE_ALL)
    )
    if (!asking) return
    val today = stringResource(
        when (saved.then.today) {
            AfterDeleting.SAME_RUNS -> R.string.checkin_delete_all_same
            AfterDeleting.RECOVERY_CHANGES -> R.string.checkin_delete_all_recovery
            AfterDeleting.SAVED_PLAN -> R.string.checkin_delete_all_plan
            AfterDeleting.STILL_STOPPED -> R.string.checkin_delete_all_stopped
            AfterDeleting.STILL_UNREADABLE -> R.string.checkin_delete_all_unreadable
        }
    )
    val strength = if (saved.then.strengthReturns) stringResource(R.string.checkin_delete_all_strength) else null
    Confirm(
        title = R.string.checkin_delete_all_title,
        text = listOfNotNull(today, strength, stringResource(R.string.checkin_delete_all_dates)).joinToString("\n\n"),
        confirm = R.string.checkin_delete_confirm,
        onClose = { asking = false },
        onConfirm = saved.onDelete
    )
}
