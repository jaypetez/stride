package org.stride.feature.coach

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.CHAT_DAILY_QUESTIONS
import org.stride.core.shared.coach.CHAT_PRICES_AS_OF
import org.stride.core.shared.coach.formatUsd
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.formInsets

/** Before the first question with real data: Garmin's terms, who gets what, what it costs, then the key. */
@Composable
internal fun ChatOptIn(state: ChatUiState, onEvent: (ChatEvent) -> Unit, onOpenExplain: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.formInsets().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            stringResource(R.string.chat_optin_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            stringResource(if (state.askAgain) R.string.chat_optin_again else R.string.chat_optin_intro),
            style = MaterialTheme.typography.bodyLarge
        )
        StrideCard(title = stringResource(R.string.chat_garmin_title)) {
            Text(stringResource(R.string.chat_garmin_text), style = MaterialTheme.typography.bodyMedium)
        }
        StrideCard(title = stringResource(R.string.chat_sent_title)) {
            Text(stringResource(R.string.chat_sent_text), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.chat_never_sent_text), style = MaterialTheme.typography.bodyMedium)
            val example = state.example
            if (example == null) {
                StrideTextButton(
                    text = stringResource(R.string.chat_example_show),
                    onClick = { onEvent(ChatEvent.ShowExample) },
                    modifier = Modifier.testTag("coach.example")
                )
            } else {
                FactsText(example.ifEmpty { stringResource(R.string.chat_say_nothing) })
            }
        }
        CostCard(state)
        Consent(state, onEvent)
        // Kept from when the chat was on: it can go without agreeing to anything.
        if (state.turns.isNotEmpty()) {
            StrideCard(title = stringResource(R.string.chat_history_title)) {
                Text(stringResource(R.string.chat_history_text), style = MaterialTheme.typography.bodyMedium)
                DeleteConversation(state, onEvent)
            }
        }
        StrideTextButton(text = stringResource(R.string.chat_open_explain), onClick = onOpenExplain)
        Text(DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Consent(state: ChatUiState, onEvent: (ChatEvent) -> Unit) {
    val setup = state.setup
    StrideCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = setup.accepted, role = Role.Checkbox, onValueChange = { onEvent(ChatEvent.Accepted(it)) })
                .testTag("coach.accept"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = setup.accepted, onCheckedChange = null)
            Text(stringResource(R.string.chat_accept), modifier = Modifier.padding(start = 12.dp))
        }
        if (state.hasKey) {
            Text(stringResource(R.string.chat_key_saved), style = MaterialTheme.typography.bodyMedium)
            setup.error?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        } else {
            OutlinedTextField(
                value = setup.keyInput,
                onValueChange = { onEvent(ChatEvent.KeyChanged(it)) },
                label = { Text(stringResource(R.string.coach_key_label)) },
                singleLine = true,
                enabled = setup.accepted,
                visualTransformation = if (setup.keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    IconButton(onClick = { onEvent(ChatEvent.ToggleKeyVisible) }) {
                        Icon(
                            if (setup.keyVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = stringResource(
                                if (setup.keyVisible) CoreUiR.string.common_hide_key else CoreUiR.string.common_show_key
                            )
                        )
                    }
                },
                supportingText = { Text(setup.error?.resolve() ?: stringResource(R.string.coach_key_hint)) },
                isError = setup.error != null,
                modifier = Modifier.fillMaxWidth().testTag("coach.key")
            )
        }
        StrideButton(
            text = stringResource(R.string.chat_turn_on),
            onClick = { onEvent(ChatEvent.TurnOn) },
            enabled = setup.accepted,
            modifier = Modifier.fillMaxWidth().testTag("coach.turnOn")
        )
        if (state.askAgain) {
            if (state.offDeletesKey) KeyDeletedNote(R.string.chat_keep_off_deletes_key)
            StrideTextButton(
                text = stringResource(R.string.chat_keep_off),
                onClick = { onEvent(ChatEvent.TurnOff) },
                modifier = Modifier.testTag("coach.keepOff")
            )
        }
    }
}

@Composable
private fun CostCard(state: ChatUiState) {
    StrideCard(title = stringResource(R.string.chat_cost_title)) {
        val estimate = if (state.questions == 0) R.string.chat_cost_estimate else R.string.chat_cost_average
        Text(stringResource(estimate, formatUsd(state.nextQuestionNanoUsd)), style = MaterialTheme.typography.bodyMedium)
        if (state.questions > 0) {
            Text(
                pluralStringResource(R.plurals.chat_cost_total, state.questions, formatUsd(state.spentNanoUsd), state.questions),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("coach.cost.total")
            )
        }
        Text(
            if (state.enabled) {
                stringResource(R.string.chat_limit_used, state.askedToday, CHAT_DAILY_QUESTIONS)
            } else {
                pluralStringResource(R.plurals.chat_limit_about, CHAT_DAILY_QUESTIONS, CHAT_DAILY_QUESTIONS)
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("coach.limit.used")
        )
        Text(
            stringResource(R.string.chat_cost_note, CHAT_PRICES_AS_OF),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Answer length, spending, the stored conversation, and the way out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatSettingsScreen(
    state: ChatUiState,
    onEvent: (ChatEvent) -> Unit,
    onBack: () -> Unit,
    onOpenExplain: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    Scaffold(
        modifier = modifier,
        topBar = { StrideTopAppBar(title = stringResource(R.string.chat_settings_title), onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!state.demo) {
                StrideCard(title = stringResource(R.string.chat_style_title)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnswerStyle.entries.forEach { style ->
                            FilterChip(
                                selected = state.style == style,
                                onClick = { onEvent(ChatEvent.StyleChosen(style)) },
                                label = { Text(stringResource(styleRes(style))) },
                                modifier = Modifier.testTag("coach.style.${style.name.lowercase()}")
                            )
                        }
                    }
                }
                CostCard(state)
            }
            StrideCard(title = stringResource(R.string.chat_history_title)) {
                Text(stringResource(R.string.chat_history_text), style = MaterialTheme.typography.bodyMedium)
                DeleteConversation(state, onEvent)
            }
            if (!state.demo) StrideTextButton(text = stringResource(R.string.chat_open_explain), onClick = onOpenExplain)
            if (state.enabled && !state.demo) {
                if (state.offDeletesKey) KeyDeletedNote(R.string.chat_turn_off_deletes_key)
                StrideTextButton(
                    text = stringResource(R.string.chat_turn_off),
                    onClick = {
                        onEvent(ChatEvent.TurnOff)
                        onBack()
                    },
                    modifier = Modifier.testTag("coach.turnOff")
                )
            }
        }
    }
}

/** Above the button that does it, so it is read first. */
@Composable
private fun KeyDeletedNote(@StringRes text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("coach.keyDeleted"))
}

/** The button that deletes the kept conversation, and its question. */
@Composable
private fun DeleteConversation(state: ChatUiState, onEvent: (ChatEvent) -> Unit) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    StrideTextButton(
        text = stringResource(R.string.chat_history_delete),
        onClick = { confirmDelete = true },
        enabled = state.turns.isNotEmpty(),
        modifier = Modifier.testTag("coach.history.delete")
    )
    if (confirmDelete) {
        DeleteDialog(
            onConfirm = {
                confirmDelete = false
                onEvent(ChatEvent.DeleteConversation)
            },
            onDismiss = { confirmDelete = false }
        )
    }
}

@Composable
private fun DeleteDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_history_confirm_title)) },
        text = { Text(stringResource(R.string.chat_history_confirm_text)) },
        confirmButton = {
            StrideTextButton(
                text = stringResource(R.string.chat_history_confirm),
                onClick = onConfirm,
                modifier = Modifier.testTag("coach.history.confirm")
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(R.string.chat_history_keep), onClick = onDismiss) }
    )
}

private fun styleRes(style: AnswerStyle): Int = when (style) {
    AnswerStyle.BRIEF -> R.string.chat_style_brief
    AnswerStyle.NORMAL -> R.string.chat_style_normal
    AnswerStyle.DETAILED -> R.string.chat_style_detailed
}
