package org.stride.core.ui.checkin

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.easyMaxMin
import org.stride.core.ui.Format
import org.stride.core.ui.R
import org.stride.core.ui.TestTags

/** What the runner can do about a hold. */
class CheckInHoldActions(
    /** Confirmed in the card's own dialog: a clinician has cleared the runner. */
    val onCleared: () -> Unit,
    /** "I tapped this by mistake". */
    val onTakeBack: () -> Unit,
    /** Confirmed in the card's own dialog: delete the saved answer. */
    val onDelete: () -> Unit,
    /** Opens the check-in, when the saved answer could not be read. */
    val onCheckIn: () -> Unit,
    /** Saves an answer that could not be saved before. */
    val onSave: () -> Unit = {}
)

/**
 * The check-in's hold on today (#1134, #1135): what is paused, why, since when and how it ends. [hold] null with
 * [unreadable] asks again; with neither, nothing is drawn. For the app's own screens only: it names the symptoms, which
 * no notification or widget may. [emergency] false: the screen has just said what to do in an emergency.
 * [painToo] as in [holdWords]. [unsaved]: the answer holds only until the app closes, so nothing here says that it is saved.
 */
@Composable
fun CheckInHoldCard(
    hold: CheckInHold?,
    unreadable: Boolean,
    canTakeBack: Boolean,
    actions: CheckInHoldActions,
    modifier: Modifier = Modifier,
    emergency: Boolean = true,
    painToo: Boolean = false,
    unsaved: Boolean = false
) {
    if (unreadable) {
        StrideCard(modifier = modifier.testTag(TestTags.CHECK_IN_HOLD), title = stringResource(R.string.checkin_hold_unreadable_title)) {
            // The answer that is lost may have been a warning sign.
            Emergency(R.string.checkin_unreadable_emergency)
            Body(stringResource(R.string.checkin_hold_unreadable))
            StrideButton(
                text = stringResource(R.string.checkin_submit),
                onClick = actions.onCheckIn,
                modifier = Modifier.fillMaxWidth().testTag(TestTags.CHECK_IN_AGAIN)
            )
        }
        return
    }
    if (hold == null) return
    StrideCard(modifier = modifier.testTag(TestTags.CHECK_IN_HOLD), title = stringResource(hold.phase.title())) {
        // Read as one: what, why, since when, until when.
        Column(modifier = Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (emergency && hold.symptom == IllnessKind.CARDIAC) Emergency()
            Body(holdWords(hold, painToo))
            Body(stringResource(R.string.checkin_hold_why, stringResource(hold.symptom.reported()), Format.day(hold.since)))
            Body(ends(hold))
        }
        if (unsaved) NotSavedYet(actions.onSave)
        Actions(hold, canTakeBack, actions)
        if (!unsaved) {
            Text(
                text = stringResource(if (hold.symptom == IllnessKind.CARDIAC) R.string.checkin_saved_stopped else R.string.checkin_saved),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** An answer, or the stop for a note, that the phone could not save (#1322): it is lost when the app closes, unless [onSave] works. */
@Composable
fun NotSavedYet(onSave: () -> Unit, modifier: Modifier = Modifier, busy: Boolean = false) = Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp)
) {
    Text(
        text = stringResource(R.string.checkin_unsaved),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.testTag(TestTags.CHECK_IN_UNSAVED).semantics { liveRegion = LiveRegionMode.Polite }
    )
    StrideButton(
        text = stringResource(R.string.checkin_unsaved_save),
        onClick = onSave,
        loading = busy,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.CHECK_IN_SAVE)
    )
}

/** First on every cardiac stop, and where one may be hidden ([text] then names the signs). No number: it differs per country. */
@Composable
fun Emergency(@StringRes text: Int = R.string.checkin_emergency) = Text(
    text = stringResource(text),
    style = MaterialTheme.typography.bodyLarge,
    fontWeight = FontWeight.Bold,
    color = MaterialTheme.colorScheme.onSurface
)

@Composable
private fun Body(text: String) = Text(text = text, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun Actions(hold: CheckInHold, canTakeBack: Boolean, actions: CheckInHoldActions) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val cardiac = hold.symptom == IllnessKind.CARDIAC
    if (cardiac) {
        StrideButton(
            text = stringResource(R.string.checkin_cleared),
            onClick = { asking = true },
            modifier = Modifier.fillMaxWidth().testTag(TestTags.CHECK_IN_CLEARED)
        )
    }
    if (canTakeBack) {
        StrideTextButton(
            text = stringResource(R.string.checkin_take_back),
            onClick = actions.onTakeBack,
            modifier = Modifier.testTag(TestTags.CHECK_IN_TAKE_BACK)
        )
    }
    if (!cardiac) {
        StrideTextButton(
            text = stringResource(R.string.checkin_delete),
            onClick = { asking = true },
            modifier = Modifier.testTag(TestTags.CHECK_IN_DELETE)
        )
    }
    if (!asking) return
    if (cardiac) {
        Confirm(R.string.checkin_cleared_title, R.string.checkin_cleared_text, R.string.checkin_cleared_confirm, { asking = false }) {
            actions.onCleared()
        }
    } else {
        Confirm(R.string.checkin_delete_title, R.string.checkin_delete_text, R.string.checkin_delete_confirm, { asking = false }) {
            actions.onDelete()
        }
    }
}

@Composable
internal fun Confirm(
    @StringRes title: Int,
    @StringRes text: Int,
    @StringRes confirm: Int,
    onClose: () -> Unit,
    onConfirm: () -> Unit
) = Confirm(title, stringResource(text), confirm, onClose, onConfirm)

@Composable
internal fun Confirm(
    @StringRes title: Int,
    text: String,
    @StringRes confirm: Int,
    onClose: () -> Unit,
    onConfirm: () -> Unit
) = AlertDialog(
    onDismissRequest = onClose,
    // A window of its own: its tags are resource ids only when it says so too.
    modifier = Modifier.semantics { testTagsAsResourceId = true },
    title = { Text(stringResource(title)) },
    text = { Text(text) },
    confirmButton = {
        StrideTextButton(
            text = stringResource(confirm),
            onClick = {
                onClose()
                onConfirm()
            },
            modifier = Modifier.testTag(TestTags.CHECK_IN_CONFIRM)
        )
    },
    dismissButton = { StrideTextButton(text = stringResource(R.string.common_cancel), onClick = onClose) }
)

@StringRes
internal fun CheckInPhase.title(): Int = when (this) {
    CheckInPhase.STOPPED -> R.string.checkin_hold_stopped
    CheckInPhase.REST -> R.string.checkin_hold_rest
    CheckInPhase.EASY -> R.string.checkin_hold_easy
}

/**
 * What [hold] leaves of running today, with its minutes: the one place these sentences are filled in, for every screen. With
 * [painToo] a pain check-in shortens the run further, so the illness's minutes would be the wrong ones: none are named.
 */
@Composable
fun holdWords(hold: CheckInHold, painToo: Boolean = false): String {
    val restUntil = hold.restUntil
    val minutes = hold.symptom.easyMaxMin
    return when {
        hold.phase == CheckInPhase.STOPPED -> stringResource(R.string.checkin_hold_what_stopped)

        painToo && hold.phase == CheckInPhase.REST && restUntil != null ->
            stringResource(R.string.checkin_pain_what_rest, Format.day(restUntil))

        painToo -> stringResource(R.string.checkin_pain_what_easy)

        hold.phase == CheckInPhase.REST && restUntil != null ->
            pluralStringResource(R.plurals.checkin_hold_what_rest, minutes, Format.day(restUntil), minutes)

        else -> pluralStringResource(R.plurals.checkin_hold_what_easy, minutes, minutes)
    }
}

@StringRes
private fun IllnessKind.reported(): Int = when (this) {
    IllnessKind.CARDIAC -> R.string.checkin_hold_cardiac
    IllnessKind.SYSTEMIC -> R.string.checkin_hold_systemic
    IllnessKind.ABOVE_NECK, IllnessKind.NONE -> R.string.checkin_hold_above_neck
}

@Composable
private fun ends(hold: CheckInHold): String = hold.until?.let { stringResource(R.string.checkin_hold_ends_date, Format.day(it)) }
    ?: stringResource(R.string.checkin_hold_ends_cleared)
