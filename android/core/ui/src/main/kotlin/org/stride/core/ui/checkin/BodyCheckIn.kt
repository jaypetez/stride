package org.stride.core.ui.checkin

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.textColor
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.today.SignQuestionWords
import org.stride.core.ui.Format
import org.stride.core.ui.R
import org.stride.core.ui.feel.SelfReportForm

/** What the check-in is about. */
enum class CheckInTopic(@StringRes internal val label: Int) {
    ILLNESS(R.string.checkin_topic_illness),
    PAIN(R.string.checkin_topic_pain),
    ENERGY(R.string.checkin_topic_energy);

    internal val tag: String get() = "checkin.tab.${name.lowercase()}"
}

/** The pain check-in: [advice] once it ran. */
@Immutable
data class PainState(
    val running: Boolean = false,
    /** The question about a warning sign in the note (core:shared's `signQuestion`): training is stopped until it is answered. */
    val asking: SignQuestionWords? = null,
    /** The "no" to it could not be saved: training is still stopped and it is asked again. */
    val signFailed: Boolean = false,
    val advice: PainCheckIn? = null,
    val failed: Boolean = false,
    val applying: Boolean = false,
    /** The eased plan was saved. */
    val applied: Boolean = false,
    /** The plan changed since the last advice, so nothing was saved and this advice is new. */
    val planChanged: Boolean = false
)

/** How long the pain has been there, as the days before today the engine counts from. */
enum class PainDuration(@StringRes internal val label: Int, val days: Long) {
    TODAY(R.string.checkin_since_today, 0),
    DAYS(R.string.checkin_since_days, 3),
    WEEK(R.string.checkin_since_week, 7),
    LONGER(R.string.checkin_since_longer, 14)
}

/**
 * The words typed in the pain form's note. Whoever shows the sheet keeps this in memory, over a rotation too: they never go into
 * the saved instance state, which the system writes to disk. They are lost with the process.
 */
class PainNote(var text: String = "")

/** The parts of the sheet beyond illness; Today has them, the plan screen's illness check-in does not. */
class BodyCheckIn(
    val pain: PainState = PainState(),
    val report: SelfReport? = null,
    val reportFailed: Boolean = false,
    val start: CheckInTopic = CheckInTopic.ILLNESS,
    /** An answer already picked in the pain form. */
    val startPain: PainSeverity? = null,
    val note: PainNote = PainNote(),
    /** The kept pain answer could not be saved, as on [PainHoldCard]; [onSaveAnswers] tries again. */
    val painUnsaved: Boolean = false,
    val onSaveAnswers: () -> Unit = {},
    /** `since` is left out of the report: the screen turns [PainDuration] into a date with its clock. */
    val onPain: (PainReport, PainDuration) -> Unit = { _, _ -> },
    /** The answer to [PainState.asking]: whether the runner has or had the sign. */
    val onSign: (had: Boolean) -> Unit = {},
    val onApplyPain: () -> Unit = {},
    val onSelfReport: (energy: Int, soreness: Int, stress: Int) -> Unit = { _, _, _ -> }
) {
    internal val halted: Boolean get() = pain.advice?.level == PainLevel.HALT
}

/** Where, how bad, does it change the stride, since when and an optional note; then the advice. */
@Composable
internal fun PainCheckInForm(body: BodyCheckIn) {
    var area by rememberSaveable { mutableStateOf<PainArea?>(null) }
    var severity by rememberSaveable { mutableStateOf(body.startPain) }
    var changesStride by rememberSaveable { mutableStateOf(false) }
    var duration by rememberSaveable { mutableStateOf(PainDuration.TODAY) }
    val kept = remember { body.note }
    var note by remember { mutableStateOf(kept.text) }
    val state = body.pain
    val hurts = severity != PainSeverity.NONE
    // Once answered, the advice takes the form's place until the athlete wants to answer again.
    var again by remember(state.advice) { mutableStateOf(false) }
    if (state.advice != null && !again) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PainAdvice(state.advice, state, body.onApplyPain)
            if (body.painUnsaved) NotSavedYet(body.onSaveAnswers)
            StrideTextButton(
                text = stringResource(R.string.checkin_pain_again),
                onClick = { again = true },
                enabled = !state.applying,
                modifier = Modifier.testTag("checkin.pain.again")
            )
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Choices(R.string.checkin_pain_severity, PainSeverity.entries, severity, { it.label }, "checkin.pain.severity") { severity = it }
        if (severity != null && hurts) {
            Choices(R.string.checkin_pain_area, PainArea.entries, area, { it.label }, "checkin.pain.area") { area = it }
            Choices(R.string.checkin_pain_since, PainDuration.entries, duration, { it.label }, "checkin.pain.since") { duration = it }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = changesStride, role = Role.Switch, onValueChange = { changesStride = it })
                    .testTag("checkin.pain.stride"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.checkin_pain_stride), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(checked = changesStride, onCheckedChange = null)
            }
            OutlinedTextField(
                value = note,
                onValueChange = {
                    note = it.take(MAX_NOTE)
                    kept.text = note
                },
                label = { Text(stringResource(R.string.checkin_pain_note)) },
                supportingText = { Text(stringResource(R.string.checkin_pain_note_hint)) },
                modifier = Modifier.fillMaxWidth().testTag("checkin.pain.note")
            )
        }
        StrideButton(
            text = stringResource(R.string.checkin_pain_submit),
            onClick = {
                severity?.let { s ->
                    val report = PainReport(
                        area = area ?: PainArea.OTHER,
                        severity = s,
                        changesStride = hurts && changesStride,
                        note = note.trim().takeIf { hurts && it.isNotEmpty() }
                    )
                    body.onPain(report, duration)
                }
            },
            enabled = severity != null && (!hurts || area != null),
            loading = state.running,
            modifier = Modifier.fillMaxWidth().testTag("checkin.pain.submit")
        )
        // The answer holds, but not for long: that is what to do something about.
        if (body.painUnsaved) {
            NotSavedYet(body.onSaveAnswers)
        } else if (state.failed) {
            Failed(R.string.checkin_failed)
        }
        Text(
            text = stringResource(R.string.checkin_kept),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The advice, most important first, then what would change in the plan and the button that changes it. */
@Composable
private fun PainAdvice(advice: PainCheckIn, state: PainState, onApply: () -> Unit) {
    StrideCard(
        title = stringResource(
            when (advice.level) {
                PainLevel.CLEAR -> R.string.checkin_pain_clear
                PainLevel.EASE -> R.string.checkin_pain_ease
                PainLevel.DEFER -> R.string.checkin_pain_defer
                PainLevel.STOP, PainLevel.HALT -> R.string.checkin_pain_stop
            }
        ),
        modifier = Modifier.testTag("checkin.pain.advice").semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        advice.messages.forEachIndexed { i, message ->
            Text(message, style = if (i == 0) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium)
        }
        advice.recheckOn?.let {
            Text(stringResource(R.string.checkin_pain_recheck, Format.day(it)), style = MaterialTheme.typography.labelLarge)
        }
        advice.changes.take(SHOWN_CHANGES).forEach { c ->
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(Format.day(c.date), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.checkin_change, c.before, c.after), style = MaterialTheme.typography.bodyMedium)
            }
        }
        val more = advice.changes.size - SHOWN_CHANGES
        if (more > 0) Text(pluralStringResource(R.plurals.checkin_pain_more, more, more), style = MaterialTheme.typography.bodySmall)
        when {
            state.applied -> Text(stringResource(R.string.checkin_pain_applied), style = MaterialTheme.typography.labelLarge)

            advice.canApply -> {
                if (state.planChanged) {
                    Text(
                        text = stringResource(R.string.checkin_pain_plan_changed),
                        style = MaterialTheme.typography.bodyLarge,
                        color = StrideTone.Caution.textColor(),
                        modifier = Modifier.testTag("checkin.pain.changed").semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                StrideButton(
                    text = stringResource(R.string.checkin_pain_apply),
                    onClick = onApply,
                    loading = state.applying,
                    modifier = Modifier.fillMaxWidth().testTag("checkin.pain.apply")
                )
            }
        }
    }
}

/** The 10-second self-report, as on Today. It saves by itself. */
@Composable
internal fun EnergyCheckIn(body: BodyCheckIn) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.feel_intro), style = MaterialTheme.typography.bodyMedium)
        SelfReportForm(report = body.report, onSave = body.onSelfReport)
        if (body.reportFailed) {
            Failed(R.string.checkin_energy_failed)
        } else if (body.report != null) {
            Text(
                stringResource(R.string.checkin_energy_saved),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}

@Composable
internal fun Failed(@StringRes message: Int) = Text(
    text = stringResource(message),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
)

/** One question answered with one chip; a radio group for TalkBack. */
@Composable
private fun <T : Enum<T>> Choices(
    @StringRes question: Int,
    options: List<T>,
    selected: T?,
    label: (T) -> Int,
    tag: String,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(question), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(stringResource(label(option)), style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag.${option.name.lowercase()}")
                )
            }
        }
    }
}

@get:StringRes
private val PainSeverity.label: Int
    get() = when (this) {
        PainSeverity.NONE -> R.string.checkin_pain_none
        PainSeverity.MILD -> R.string.checkin_pain_mild
        PainSeverity.MODERATE -> R.string.checkin_pain_moderate
        PainSeverity.SEVERE -> R.string.checkin_pain_severe
    }

@get:StringRes
private val PainArea.label: Int
    get() = when (this) {
        PainArea.FOOT -> R.string.checkin_area_foot
        PainArea.ANKLE -> R.string.checkin_area_ankle
        PainArea.SHIN -> R.string.checkin_area_shin
        PainArea.CALF -> R.string.checkin_area_calf
        PainArea.KNEE -> R.string.checkin_area_knee
        PainArea.THIGH -> R.string.checkin_area_thigh
        PainArea.HIP -> R.string.checkin_area_hip
        PainArea.BACK -> R.string.checkin_area_back
        PainArea.OTHER -> R.string.checkin_area_other
    }

private const val MAX_NOTE = 300
private const val SHOWN_CHANGES = 4
