package org.stride.core.ui.checkin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.PainHold
import org.stride.core.ui.Format
import org.stride.core.ui.R
import org.stride.core.ui.TestTags

/** What the runner can do about a kept pain answer. */
class PainHoldActions(
    /** Save the eased plan the screens already show. */
    val onApply: () -> Unit = {},
    /** Confirmed in the card's own dialog: delete the saved answer. */
    val onDelete: () -> Unit = {},
    /** Opens the pain check-in; null on a screen without one. */
    val onCheckIn: (() -> Unit)? = null,
    /** Saves an answer that could not be saved before. */
    val onSave: () -> Unit = {}
)

/**
 * The kept pain answer: what it holds back, since when, when to answer again, and the ways to end it. Shown until the
 * engine's stages are over, also once the eased plan is saved. [hold] null with [unreadable] asks again; with neither,
 * nothing is drawn. [unsaved] as for [CheckInHoldCard]. For the app's own screens only: no notification or widget may say it.
 */
@Composable
fun PainHoldCard(
    hold: PainHold?,
    unreadable: Boolean,
    actions: PainHoldActions,
    modifier: Modifier = Modifier,
    unsaved: Boolean = false
) {
    if (unreadable) {
        StrideCard(modifier = modifier.testTag(TestTags.PAIN_HOLD), title = stringResource(R.string.checkin_hold_unreadable_title)) {
            // The answer that is lost may have been a warning sign.
            Emergency(R.string.checkin_unreadable_emergency)
            Line(stringResource(R.string.checkin_pain_unreadable))
            Again(actions)
        }
        return
    }
    if (hold == null) return
    var asking by rememberSaveable { mutableStateOf(false) }
    StrideCard(modifier = modifier.testTag(TestTags.PAIN_HOLD), title = stringResource(hold.phase.title())) {
        // Read as one: what, why, since when, until when.
        Column(modifier = Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val rest = hold.restUntil
            Line(
                when {
                    hold.phase == CheckInPhase.STOPPED -> stringResource(R.string.checkin_hold_what_stopped)
                    hold.phase == CheckInPhase.REST && rest != null -> stringResource(R.string.checkin_pain_what_rest, Format.day(rest))
                    else -> stringResource(R.string.checkin_pain_what_easy)
                }
            )
            Line(stringResource(R.string.checkin_pain_why, Format.day(hold.answeredOn)))
            Line(
                hold.until?.let { stringResource(R.string.checkin_pain_ends_date, Format.day(it)) }
                    ?: stringResource(R.string.checkin_pain_ends_answer)
            )
            hold.recheckOn?.let {
                Line(
                    if (hold.recheckDue) {
                        stringResource(R.string.checkin_pain_recheck_now)
                    } else {
                        stringResource(R.string.checkin_pain_recheck, Format.day(it))
                    }
                )
            }
            if (hold.seeSomeone) Line(stringResource(R.string.checkin_pain_see_someone))
            if (hold.inPlan) Line(stringResource(R.string.checkin_pain_applied))
        }
        if (unsaved) NotSavedYet(actions.onSave)
        if (hold.canApply) {
            StrideButton(
                text = stringResource(R.string.checkin_pain_apply),
                onClick = actions.onApply,
                modifier = Modifier.fillMaxWidth().testTag(TestTags.PAIN_APPLY)
            )
        }
        Again(actions)
        StrideTextButton(
            text = stringResource(R.string.checkin_delete),
            onClick = { asking = true },
            modifier = Modifier.testTag(TestTags.PAIN_DELETE)
        )
        if (!unsaved) {
            Text(
                text = stringResource(R.string.checkin_saved),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (asking) {
        Confirm(R.string.checkin_delete_title, R.string.checkin_pain_delete_text, R.string.checkin_delete_confirm, { asking = false }) {
            actions.onDelete()
        }
    }
}

@Composable
private fun Again(actions: PainHoldActions) {
    val open = actions.onCheckIn
    if (open == null) {
        Line(stringResource(R.string.checkin_pain_on_today))
    } else {
        StrideTextButton(
            text = stringResource(R.string.checkin_pain_again),
            onClick = open,
            modifier = Modifier.testTag(TestTags.PAIN_AGAIN)
        )
    }
}

@Composable
private fun Line(text: String) = Text(text = text, style = MaterialTheme.typography.bodyLarge)
