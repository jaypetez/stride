package org.stride.feature.coach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.component.ThemePreviews
import org.stride.core.designsystem.icon.StrideArt
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.checkin.Emergency
import org.stride.core.ui.formInsets
import org.stride.core.ui.progress.metricNameRes

/** Stateful entry of the one-tap explanations (MVP-019); [onOpenChat] goes back to the chat (RVP). */
@Composable
fun ExplainFlow(
    activityId: Long?,
    metricId: String?,
    onOpenChat: () -> Unit,
    modifier: Modifier = Modifier,
    plan: Boolean = false,
    viewModel: CoachViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    LaunchedEffect(viewModel, activityId, metricId, plan) { viewModel.setSubject(activityId, metricId, plan) }
    CoachScreen(
        state = state,
        onEvent = viewModel::onEvent,
        onBack = { navigator.goBack() },
        modifier = modifier,
        onOpenChat = onOpenChat
    )
}

@Composable
fun CoachScreen(
    state: CoachUiState,
    onEvent: (CoachEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenChat: (() -> Unit)? = null
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            StrideTopAppBar(
                title = stringResource(R.string.coach_title),
                onBack = onBack,
                actions = {
                    if (onOpenChat != null) {
                        StrideTextButton(
                            text = stringResource(R.string.chat_open),
                            onClick = onOpenChat,
                            modifier = Modifier.testTag("coach.openChat")
                        )
                    }
                }
            )
        }
    ) { padding ->
        if (state.loadFailed) {
            ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = { onEvent(CoachEvent.Retry) },
                modifier = Modifier.padding(padding)
            )
            return@Scaffold
        }
        if (state.loading) {
            LoadingState(Modifier.padding(padding).fillMaxSize())
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .formInsets()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.askNote && state.safetyStop == null) NoteConsent(onEvent)
            if (state.enabled) CoachContent(state, onEvent) else CoachSetup(state, onEvent)
            Text(DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CoachSetup(state: CoachUiState, onEvent: (CoachEvent) -> Unit) {
    StrideCard(title = stringResource(R.string.coach_setup_title), subtitle = stringResource(R.string.coach_setup_subtitle)) {
        Text(stringResource(R.string.coach_caveat), style = MaterialTheme.typography.bodyMedium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = state.caveatAccepted, role = Role.Checkbox, onValueChange = { onEvent(CoachEvent.CaveatAccepted(it)) })
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = state.caveatAccepted, onCheckedChange = null)
            Text(stringResource(R.string.coach_caveat_accept), modifier = Modifier.padding(start = 12.dp))
        }
        OutlinedTextField(
            value = state.keyInput,
            onValueChange = { onEvent(CoachEvent.KeyChanged(it)) },
            label = { Text(stringResource(R.string.coach_key_label)) },
            singleLine = true,
            enabled = state.caveatAccepted,
            visualTransformation = if (state.keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = {
                IconButton(onClick = { onEvent(CoachEvent.ToggleKeyVisible) }) {
                    Icon(
                        if (state.keyVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = stringResource(
                            if (state.keyVisible) CoreUiR.string.common_hide_key else CoreUiR.string.common_show_key
                        )
                    )
                }
            },
            supportingText = { Text(state.error?.resolve() ?: stringResource(R.string.coach_key_hint)) },
            isError = state.error != null,
            modifier = Modifier.fillMaxWidth()
        )
        StrideButton(
            text = stringResource(R.string.coach_turn_on),
            onClick = { onEvent(CoachEvent.Enable) },
            enabled = state.caveatAccepted,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Test tag of the button that agrees to the note as it is now. */
const val COACH_NOTE_ACCEPT_TAG = "coach.note.accept"

/** For a runner who accepted an older note: what it did not name is not sent until this one is accepted. */
@Composable
private fun NoteConsent(onEvent: (CoachEvent) -> Unit) {
    StrideCard(title = stringResource(R.string.coach_note_title)) {
        Text(stringResource(R.string.coach_note_text), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.coach_note_full), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.coach_caveat), style = MaterialTheme.typography.bodyMedium)
        StrideButton(
            text = stringResource(R.string.coach_note_accept),
            onClick = { onEvent(CoachEvent.AcceptNote) },
            modifier = Modifier.fillMaxWidth().testTag(COACH_NOTE_ACCEPT_TAG)
        )
    }
}

/** Test tag of the metric subject chip (NAV-022). */
const val COACH_METRIC_CHIP_TAG = "coach.subject.metric"

/** Test tag of the safety message shown instead of any explanation. */
const val COACH_SAFETY_STOP_TAG = "coach.safetyStop"

/** The value column of a "What Stride sends" row is wider than its label: step text and paces run long. */
private const val FACT_VALUE_WEIGHT = 1.6f

/** Nothing about training while the safety layer has stopped it, whatever the coach was opened about. */
@Composable
private fun CoachSafetyStop(stop: SafetyStop, onEvent: (CoachEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StrideCard(
            modifier = Modifier.testTag(COACH_SAFETY_STOP_TAG),
            title = stringResource(if (stop.unreadable) CoreUiR.string.checkin_hold_unreadable_title else CoreUiR.string.checkin_stop_title)
        ) {
            if (stop.unreadable) Emergency(CoreUiR.string.checkin_unreadable_emergency)
            Text(stop.message, style = MaterialTheme.typography.bodyLarge)
        }
        StrideTextButton(text = stringResource(R.string.coach_turn_off), onClick = { onEvent(CoachEvent.Disable) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoachContent(state: CoachUiState, onEvent: (CoachEvent) -> Unit) {
    state.safetyStop?.let {
        CoachSafetyStop(it, onEvent)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.metric?.let { metric ->
                // Names the metric the coach was opened about (NAV-022).
                FilterChip(
                    selected = state.subject == CoachSubject.METRIC,
                    onClick = { onEvent(CoachEvent.SubjectChosen(CoachSubject.METRIC)) },
                    label = { Text(stringResource(R.string.coach_subject_metric, stringResource(metricNameRes(metric)))) },
                    modifier = Modifier.testTag(COACH_METRIC_CHIP_TAG)
                )
            }
            if (state.activityId != null) {
                FilterChip(
                    selected = state.subject == CoachSubject.ACTIVITY,
                    onClick = { onEvent(CoachEvent.SubjectChosen(CoachSubject.ACTIVITY)) },
                    label = { Text(stringResource(R.string.coach_subject_activity)) }
                )
            }
            FilterChip(
                selected = state.subject == CoachSubject.TREND,
                onClick = { onEvent(CoachEvent.SubjectChosen(CoachSubject.TREND)) },
                label = { Text(stringResource(R.string.coach_subject_trend)) }
            )
            FilterChip(
                selected = state.subject == CoachSubject.PLAN,
                onClick = { onEvent(CoachEvent.SubjectChosen(CoachSubject.PLAN)) },
                label = { Text(stringResource(R.string.coach_subject_plan)) }
            )
        }
        val facts = state.facts
        if (facts == null) {
            // A metric that waits for the runner's yes is not missing: the card above asks for it.
            if (state.noData && !(state.askNote && state.subject == CoachSubject.METRIC)) {
                EmptyState(
                    title = stringResource(R.string.coach_no_data_title),
                    message = stringResource(
                        if (state.subject == CoachSubject.PLAN) R.string.coach_no_plan_message else R.string.coach_no_data_message
                    ),
                    art = StrideArt.SportsMedal
                )
            }
        } else {
            StrideCard(title = stringResource(R.string.coach_sends_title), subtitle = stringResource(R.string.coach_sends_subtitle)) {
                val limit = state.limit?.let {
                    val longest = if (it.rests) R.string.coach_fact_no_run else R.string.coach_fact_minutes
                    stringResource(R.string.coach_fact_limit) to stringResource(longest, "${it.maxMin}")
                }
                (facts.describe(LocalResources.current) + listOfNotNull(limit)).forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(FACT_VALUE_WEIGHT))
                    }
                }
            }
            StrideButton(
                text = stringResource(
                    when (state.subject) {
                        CoachSubject.ACTIVITY -> R.string.coach_explain_activity
                        CoachSubject.TREND -> R.string.coach_explain_trend
                        CoachSubject.PLAN -> R.string.coach_explain_plan
                        CoachSubject.METRIC -> R.string.coach_explain_metric
                    }
                ),
                onClick = { onEvent(CoachEvent.Ask) },
                loading = state.asking,
                enabled = !state.asking,
                leadingIcon = Icons.Outlined.AutoAwesome,
                modifier = Modifier.fillMaxWidth()
            )
        }
        state.error?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        state.answer?.let { answer ->
            StrideCard(title = stringResource(R.string.coach_title)) {
                Text(answer.text, style = MaterialTheme.typography.bodyLarge)
                if (answer.removed.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.coach_removed, answer.removed.size, answer.removed.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        StrideTextButton(text = stringResource(R.string.coach_turn_off), onClick = { onEvent(CoachEvent.Disable) })
    }
}

@ThemePreviews
@Composable
private fun CoachSetupPreview() {
    StrideTheme { CoachScreen(state = CoachUiState(loading = false), onEvent = {}, onBack = {}) }
}
