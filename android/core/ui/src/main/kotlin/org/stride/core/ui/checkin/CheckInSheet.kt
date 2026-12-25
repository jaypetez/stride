package org.stride.core.ui.checkin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.ui.Format
import org.stride.core.ui.R
import org.stride.core.ui.TestTags

/** The illness check-in sheet's state (PLAN-064), shared by the plan screen and Today. */
@Immutable
data class CheckInState(
    val open: Boolean = false,
    val running: Boolean = false,
    /** The answer the shown [outcome] is for. */
    val selected: CheckInSymptom? = null,
    /** Today's plan after the check-in; null before one ran. */
    val outcome: CheckInOutcome? = null,
    /** The check-in could not be computed (no plan, or an error). */
    val failed: Boolean = false
)

/**
 * An earlier answer that still holds: its [card], and whether it [stopped] all training. The card gets false when the
 * sheet has already said what to do in an emergency.
 */
@Immutable
class CheckInHeld(val stopped: Boolean, val card: @Composable (emergency: Boolean) -> Unit)

/** The neck-check answers, in the order the sheet lists them. */
private val OPTIONS = listOf(
    CheckInSymptom.NONE to R.string.checkin_none,
    CheckInSymptom.ABOVE_NECK to R.string.checkin_above_neck,
    CheckInSymptom.SYSTEMIC to R.string.checkin_systemic,
    CheckInSymptom.CARDIAC to R.string.checkin_cardiac
)

/** The illness check-in as a modal bottom sheet (PLAN-064); [CheckInContent] is its body. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckInSheet(
    state: CheckInState,
    onCheckIn: (CheckInSymptom) -> Unit,
    onDismiss: () -> Unit,
    body: BodyCheckIn? = null,
    hold: CheckInHeld? = null,
    saved: SavedAnswers? = null
) {
    if (!state.open) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // A window of its own: its tags are resource ids only when it says so too.
        modifier = Modifier.testTag(TestTags.CHECK_IN_SHEET).semantics { testTagsAsResourceId = true }
    ) {
        CheckInContent(state = state, onCheckIn = onCheckIn, onClose = onDismiss, body = body, hold = hold, saved = saved)
    }
}

/**
 * The check-in body: the neck-check questions as one radio group, then what the check-in changed and why. A cardiac
 * red flag replaces everything with the safety message: no plan, no answers and no way to carry on, only Close.
 * The answer is kept on this phone for as long as it counts ([CheckInHoldCard] shows it). With [body] the sheet also
 * asks about pain and energy; a red flag in either check-in leaves only its message. While an earlier answer still holds,
 * [hold] says so and how it ends; one that stopped training is all there is, so a new answer cannot seem to end it.
 * [saved] deletes what is kept, in force or not.
 */
@Composable
fun CheckInContent(
    state: CheckInState,
    onCheckIn: (CheckInSymptom) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    body: BodyCheckIn? = null,
    hold: CheckInHeld? = null,
    saved: SavedAnswers? = null
) {
    var choice by rememberSaveable(state.selected) { mutableStateOf(state.selected) }
    var topic by rememberSaveable { mutableStateOf(body?.start ?: CheckInTopic.ILLNESS) }
    val outcome = state.outcome
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.checkin_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() }
        )
        val stop = outcome?.takeIf { it.halted }?.reasons ?: body?.takeIf { it.halted }?.pain?.advice?.messages
        if (stop != null || hold?.stopped == true) {
            stop?.let { SafetyMessage(it) }
            hold?.takeIf { it.stopped }?.card?.invoke(stop == null)
            DeleteSavedAnswers(saved.takeIf { stop == null })
            StrideTextButton(
                text = stringResource(R.string.checkin_close),
                onClick = onClose,
                modifier = Modifier.align(Alignment.End).testTag(TestTags.CHECK_IN_CLOSE)
            )
            return@Column
        }
        if (body != null) {
            SegmentedSwitch(
                options = CheckInTopic.entries,
                selected = topic,
                onSelect = { topic = it },
                label = { stringResource(it.label) },
                optionTag = { it.tag }
            )
        }
        if (body != null && topic != CheckInTopic.ILLNESS) {
            if (topic == CheckInTopic.PAIN) PainCheckInForm(body) else EnergyCheckIn(body)
            DeleteSavedAnswers(saved)
            return@Column
        }
        val held = hold?.takeIf { outcome == null }
        held?.card?.invoke(true)
        Text(text = stringResource(R.string.checkin_intro), style = MaterialTheme.typography.bodyMedium)
        Column(modifier = Modifier.selectableGroup()) {
            OPTIONS.forEach { (symptom, label) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(selected = choice == symptom, role = Role.RadioButton, onClick = { choice = symptom })
                        .testTag(TestTags.checkInOption(symptom.name))
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // The row is the radio button for TalkBack and touch; the circle is its picture.
                    RadioButton(selected = choice == symptom, onClick = null)
                    Text(text = stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
            }
        }
        StrideButton(
            text = stringResource(R.string.checkin_submit),
            onClick = { choice?.let(onCheckIn) },
            enabled = choice != null,
            loading = state.running,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.CHECK_IN_SUBMIT)
        )
        when {
            state.failed -> Text(
                text = stringResource(R.string.checkin_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )

            outcome != null -> CheckInResult(outcome)
        }
        // The card says it too.
        if (held == null) {
            Text(
                text = stringResource(R.string.checkin_saved),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DeleteSavedAnswers(saved)
    }
}

/** The STOP message and the clinician referral, alone (a cardiac red flag). Announced at once. */
@Composable
private fun SafetyMessage(messages: List<String>) {
    StrideCard(
        title = stringResource(R.string.checkin_stop_title),
        modifier = Modifier
            .testTag(TestTags.CHECK_IN_STOP)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }
    ) {
        Emergency()
        messages.forEach { reason ->
            Text(text = reason, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** What the check-in changed and why: today's session, the reasons, then each changed day (words, never colour). */
@Composable
private fun CheckInResult(outcome: CheckInOutcome) {
    StrideCard(
        title = stringResource(R.string.checkin_result_title),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        val today = if (outcome.today.isEmpty()) stringResource(R.string.checkin_today_rest) else outcome.today.joinToString(", ")
        Text(
            text = stringResource(R.string.checkin_today, today),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold
        )
        if (outcome.changes.isEmpty() && outcome.reasons.isEmpty()) {
            Text(text = stringResource(R.string.checkin_no_change), style = MaterialTheme.typography.bodyMedium)
        }
        outcome.reasons.forEach { reason ->
            Text(text = stringResource(R.string.checkin_reason, reason), style = MaterialTheme.typography.bodyMedium)
        }
        outcome.changes.forEach { c ->
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(text = Format.day(c.date), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(text = stringResource(R.string.checkin_change, c.before, c.after), style = MaterialTheme.typography.bodyMedium)
                Text(text = c.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
