package org.stride.feature.coach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.metrics.MetricId
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.formInsets
import org.stride.core.ui.progress.metricNameRes

/** What the coach destination shows. */
private enum class CoachPage { CHAT, SETTINGS, EXPLAIN }

/**
 * The coach (MVP-019, NAV-022, RVP): the chat, and behind it the one-tap explanations. With only the explanations turned
 * on, those open first, as they always did.
 */
@Composable
fun CoachFlow(
    activityId: Long?,
    metricId: String?,
    modifier: Modifier = Modifier,
    sessionDate: String? = null,
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    var chosen by rememberSaveable { mutableStateOf<CoachPage?>(null) }
    LaunchedEffect(viewModel, activityId, metricId, sessionDate) { viewModel.setEntry(ChatEntry.of(activityId, metricId, sessionDate)) }
    LaunchedEffect(viewModel, navigator) { viewModel.effects.collect { navigator.navigate(PlanEditRoute) } }

    when (chosen ?: if (state.explainOnly) CoachPage.EXPLAIN else CoachPage.CHAT) {
        CoachPage.EXPLAIN -> ExplainFlow(activityId, metricId, onOpenChat = { chosen = CoachPage.CHAT }, modifier = modifier)

        CoachPage.SETTINGS -> ChatSettingsScreen(
            state = state,
            onEvent = viewModel::onEvent,
            onBack = { chosen = CoachPage.CHAT },
            onOpenExplain = { chosen = CoachPage.EXPLAIN },
            modifier = modifier
        )

        CoachPage.CHAT -> ChatScreen(
            state = state,
            onEvent = viewModel::onEvent,
            onBack = { navigator.goBack() },
            onOpenSettings = { chosen = CoachPage.SETTINGS },
            onOpenExplain = { chosen = CoachPage.EXPLAIN },
            modifier = modifier
        )
    }
}

@Composable
fun ChatScreen(
    state: ChatUiState,
    onEvent: (ChatEvent) -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenExplain: () -> Unit,
    modifier: Modifier = Modifier
) {
    val open = state.demo || state.enabled
    Scaffold(
        modifier = modifier,
        topBar = {
            StrideTopAppBar(
                title = stringResource(R.string.coach_title),
                onBack = onBack,
                actions = {
                    if (open && !state.loading && !state.loadFailed) {
                        IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("coach.settings")) {
                            Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.chat_settings_title))
                        }
                    }
                }
            )
        }
    ) { padding ->
        val content = Modifier.padding(padding).fillMaxSize()
        when {
            state.loadFailed -> ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = { onEvent(ChatEvent.RetryLoad) },
                modifier = Modifier.padding(padding)
            )

            state.loading -> LoadingState(content)

            open -> Conversation(state, onEvent, content)

            else -> ChatOptIn(state, onEvent, onOpenExplain, content)
        }
    }
}

@Composable
private fun Conversation(state: ChatUiState, onEvent: (ChatEvent) -> Unit, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val pending = state.pending
    // Bring the newest question to the top, with its answer below it. The introduction is item 0.
    LaunchedEffect(state.turns.size, pending?.question, pending?.error) {
        val newest = state.turns.size + if (pending != null) 1 else 0
        if (newest > 0) list.animateScrollToItem(newest)
    }
    Column(modifier.formInsets()) {
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("coach.conversation"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "intro") { Intro(state.demo) }
            items(state.turns, key = { it.id }) { turn ->
                // No plan change is offered while a check-in holds, earlier suggestions included.
                Turn(if (state.halted) turn.copy(proposal = null) else turn, onEvent)
            }
            if (pending != null && !state.halted) item(key = "pending") { Pending(pending, onEvent) }
            if (state.proposalGone) {
                item(key = "gone") { Text(stringResource(R.string.chat_card_gone), style = MaterialTheme.typography.bodyMedium) }
            }
            if (pending == null && !state.halted) item(key = "suggestions") { Suggestions(state, onEvent) }
        }
        if (state.halted) {
            HaltCard(cardiac = state.hold == IllnessKind.CARDIAC, onEvent, Modifier.padding(16.dp))
        } else {
            Composer(state, onEvent)
        }
    }
}

@Composable
private fun Intro(demo: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(if (demo) R.string.chat_intro_demo else R.string.chat_intro),
            style = MaterialTheme.typography.bodyLarge
        )
        Text(DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Suggestions(state: ChatUiState, onEvent: (ChatEvent) -> Unit) {
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.suggestions.forEach { question ->
            val text = questionText(question, state.entry.metric)
            SuggestionChip(
                onClick = { onEvent(ChatEvent.Suggested(question, text)) },
                label = { Text(text) },
                modifier = Modifier.testTag("coach.suggestion.${question.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun questionText(question: CoachQuestion, metric: MetricId?): String =
    if (question == CoachQuestion.THIS_METRIC && metric != null) {
        stringResource(questionRes(question), stringResource(metricNameRes(metric)))
    } else {
        stringResource(questionRes(question))
    }

@Composable
private fun Composer(state: ChatUiState, onEvent: (ChatEvent) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.input,
                onValueChange = { onEvent(ChatEvent.InputChanged(it)) },
                label = { Text(stringResource(R.string.chat_input_label)) },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onEvent(ChatEvent.Send) }),
                modifier = Modifier.weight(1f).testTag("coach.input")
            )
            if (state.busy) {
                FilledIconButton(onClick = { onEvent(ChatEvent.Cancel) }, modifier = Modifier.testTag("coach.stop")) {
                    Icon(Icons.Outlined.Stop, contentDescription = stringResource(R.string.chat_stop))
                }
            } else {
                FilledIconButton(
                    onClick = { onEvent(ChatEvent.Send) },
                    enabled = state.input.isNotBlank(),
                    modifier = Modifier.testTag("coach.send")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = stringResource(R.string.chat_send))
                }
            }
        }
    }
}

@Composable
private fun HaltCard(cardiac: Boolean, onEvent: (ChatEvent) -> Unit, modifier: Modifier = Modifier) {
    StrideCard(
        modifier = modifier.testTag("coach.halted"),
        title = stringResource(if (cardiac) R.string.chat_halted_title else R.string.chat_ill_title)
    ) {
        Text(
            stringResource(if (cardiac) R.string.chat_halted_message else R.string.chat_ill_message),
            style = MaterialTheme.typography.bodyMedium
        )
        StrideTextButton(
            text = stringResource(if (cardiac) R.string.chat_halted_clear else R.string.chat_ill_clear),
            onClick = { onEvent(ChatEvent.ClearHalt) },
            modifier = Modifier.testTag("coach.halted.clear")
        )
    }
}

@Composable
private fun Pending(pending: ChatPending, onEvent: (ChatEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QuestionBubble(pending.question)
        StrideCard {
            val error = pending.error
            if (error != null) {
                Text(
                    error.resolve(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("coach.error")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StrideButton(
                        text = stringResource(R.string.chat_retry),
                        onClick = { onEvent(ChatEvent.RetryQuestion) },
                        modifier = Modifier.testTag("coach.retry")
                    )
                    StrideTextButton(text = stringResource(R.string.chat_edit_question), onClick = { onEvent(ChatEvent.DismissError) })
                }
            } else {
                if (pending.text.isNotEmpty()) Text(pending.text, style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(if (pending.reading) R.string.chat_reading else R.string.chat_thinking),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
    }
}
