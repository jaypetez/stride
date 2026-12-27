package org.stride.feature.coach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.shared.coach.CHAT_DAILY_QUESTIONS
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.metrics.MetricId
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.checkin.Emergency
import org.stride.core.ui.checkin.SignQuestionCard
import org.stride.core.ui.checkin.holdWords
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
    plan: Boolean = false,
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    var chosen by rememberSaveable { mutableStateOf<CoachPage?>(null) }
    LaunchedEffect(viewModel, activityId, metricId, sessionDate, plan) {
        viewModel.setEntry(ChatEntry.of(activityId, metricId, sessionDate, plan))
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    LaunchedEffect(viewModel, navigator) { viewModel.effects.collect { navigator.navigate(PlanEditRoute) } }

    val page = chosen ?: if (state.explainOnly) CoachPage.EXPLAIN else CoachPage.CHAT
    // The explanations are Claude's and need a key, so a demo has only the chat.
    when (if (state.demo && page == CoachPage.EXPLAIN) CoachPage.CHAT else page) {
        CoachPage.EXPLAIN -> ExplainFlow(
            activityId = activityId,
            metricId = metricId,
            onOpenChat = { chosen = CoachPage.CHAT },
            modifier = modifier,
            plan = plan
        )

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
            modifier = modifier,
            onOpenToday = { navigator.navigate(TodayRoute) }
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
    modifier: Modifier = Modifier,
    onOpenToday: () -> Unit = {}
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

            open -> Conversation(state, onEvent, onOpenToday, content)

            else -> ChatOptIn(state, onEvent, onOpenExplain, content)
        }
    }
}

@Composable
private fun Conversation(state: ChatUiState, onEvent: (ChatEvent) -> Unit, onOpenToday: () -> Unit, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val pending = state.pending
    // Bring the newest question to the top, with its answer below it. The introduction is item 0.
    LaunchedEffect(state.turns.size, pending?.question, pending?.error) {
        val newest = state.turns.size + if (pending != null) 1 else 0
        if (newest > 0) list.animateScrollToItem(newest)
    }
    BoxWithConstraints(modifier.formInsets()) {
        val roomy = maxHeight >= ROOMY
        ConversationColumn(state, onEvent, onOpenToday, list, roomy)
    }
}

/** What leaves room for the hold's whole message above the conversation; a lying phone with its keyboard open does not. */
private val ROOMY = 400.dp

@Composable
private fun ConversationColumn(
    state: ChatUiState,
    onEvent: (ChatEvent) -> Unit,
    onOpenToday: () -> Unit,
    list: LazyListState,
    roomy: Boolean
) {
    val pending = state.pending
    Column(Modifier.fillMaxSize()) {
        // First, and always in view.
        if (state.hold == ChatHold.EASY || state.hold == ChatHold.REST) HoldBanner(state, roomy, onEvent)
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("coach.conversation"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "intro") { Intro(state.demo) }
            items(state.turns, key = { it.id }) { turn ->
                // A change suggested before a check-in may add what its hold took out.
                Turn(if (state.hold == turn.hold) turn else turn.copy(proposal = null), onEvent, outdated = turn.id in state.outdated)
            }
            if (pending != null && !state.halted) item(key = "pending") { Pending(pending, onEvent) }
            if (state.proposalGone) {
                item(key = "gone") { Text(stringResource(R.string.chat_card_gone), style = MaterialTheme.typography.bodyMedium) }
            }
            if (pending == null && !state.halted) {
                // A suggested question is always one to send.
                if (state.limitReached) {
                    item(key = "limit") { LimitCard() }
                } else {
                    item(key = "suggestions") { Suggestions(state, onEvent) }
                }
            }
        }
        val asking = state.signQuestion
        if (state.halted && asking != null) {
            // Its answers stay in reach with large text.
            val modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)
            SignQuestionCard(asking, { onEvent(ChatEvent.SignAnswered(it)) }, modifier, busy = state.signSaving, failed = state.signFailed)
        } else if (state.halted) {
            HaltCard(state, onEvent, onOpenToday, Modifier.padding(16.dp))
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
private fun HoldBanner(state: ChatUiState, roomy: Boolean, onEvent: (ChatEvent) -> Unit) {
    val rest = state.hold == ChatHold.REST
    val checkIn = state.checkIn
    val until = checkIn?.until
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag("coach.hold")
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(if (rest) CoreUiR.string.checkin_hold_rest else CoreUiR.string.checkin_hold_easy),
                style = MaterialTheme.typography.titleMedium
            )
            if (roomy) {
                val ends = when {
                    rest && checkIn?.restUntil != null -> holdWords(checkIn, state.painToo)
                    until != null -> stringResource(CoreUiR.string.checkin_hold_ends_date, Format.day(until))
                    else -> null
                }
                ends?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(stringResource(R.string.chat_hold_ask), style = MaterialTheme.typography.bodyMedium)
            }
            if (state.canTakeBack) TakeBack(onEvent)
        }
    }
}

@Composable
private fun TakeBack(onEvent: (ChatEvent) -> Unit) = StrideTextButton(
    text = stringResource(R.string.chat_take_back),
    onClick = { onEvent(ChatEvent.TakeBack) },
    modifier = Modifier.testTag("coach.takeBack")
)

/** In place of the input while nothing is answered. A stop ends on Today, never here. */
@Composable
private fun HaltCard(state: ChatUiState, onEvent: (ChatEvent) -> Unit, onOpenToday: () -> Unit, modifier: Modifier = Modifier) {
    val unreadable = state.hold == ChatHold.UNREADABLE
    StrideCard(
        modifier = modifier.testTag("coach.halted"),
        title = stringResource(if (unreadable) CoreUiR.string.checkin_hold_unreadable_title else R.string.chat_halted_title)
    ) {
        if (unreadable) Emergency(CoreUiR.string.checkin_unreadable_emergency)
        Text(
            stringResource(if (unreadable) CoreUiR.string.checkin_hold_unreadable else R.string.chat_halted_message),
            style = MaterialTheme.typography.bodyMedium
        )
        if (state.canTakeBack) {
            TakeBack(onEvent)
        } else {
            if (!unreadable) Text(stringResource(R.string.chat_halted_ends), style = MaterialTheme.typography.bodyMedium)
            StrideOutlinedButton(
                text = stringResource(R.string.chat_open_today),
                onClick = onOpenToday,
                modifier = Modifier.testTag("coach.openToday")
            )
        }
    }
}

/** The day's questions are used up. The input below stays, for a warning sign. */
@Composable
private fun LimitCard() {
    StrideCard(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("coach.limit"),
        title = stringResource(R.string.chat_limit_title)
    ) {
        Text(
            pluralStringResource(R.plurals.chat_limit_message, CHAT_DAILY_QUESTIONS, CHAT_DAILY_QUESTIONS),
            style = MaterialTheme.typography.bodyMedium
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
