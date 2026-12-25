package org.stride.feature.strength

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.strength.StrengthRepository
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.strength.StrengthSession
import org.stride.core.science.strength.StrengthStep
import org.stride.core.science.strength.StrengthStepKind

/** What the session's controls do. */
class StrengthSessionActions(
    val onStart: () -> Unit = {},
    val onSetDone: () -> Unit = {},
    val onPauseOrResume: () -> Unit = {},
    val onSkip: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onLevel: (String, StrengthLevel) -> Unit = { _, _ -> },
    val onStop: () -> Unit = {},
    val onHurts: () -> Unit = {},
    val onFeel: (StrengthFeel) -> Unit = {},
    val onSave: () -> Unit = {},
    val onKeepGoing: () -> Unit = {},
    val onDiscard: () -> Unit = {}
)

@Composable
fun StrengthSessionFlow(sessionId: String, modifier: Modifier = Modifier) {
    val viewModel = hiltViewModel<StrengthSessionViewModel, StrengthSessionViewModel.Factory>(
        key = "strength-$sessionId",
        creationCallback = { it.create(sessionId) }
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    LaunchedEffect(state.stage) { if (state.stage == SessionStage.CLOSED) navigator.goBack() }
    KeepScreenOn(state.stage == SessionStage.ACTIVE && !state.paused)
    StepHaptics(state)
    // Leaving a running session asks how it went first, so nothing is lost by a stray swipe.
    BackHandler(enabled = state.stage == SessionStage.ACTIVE) { viewModel.stop() }
    BackHandler(enabled = state.stage == SessionStage.FEEL && !state.finished) { viewModel.keepGoing() }
    StrengthSessionScreen(
        state = state,
        actions = StrengthSessionActions(
            onStart = viewModel::start,
            onSetDone = viewModel::setDone,
            onPauseOrResume = viewModel::pauseOrResume,
            onSkip = viewModel::skip,
            onPrevious = viewModel::previous,
            onLevel = viewModel::setLevel,
            onStop = { viewModel.stop() },
            onHurts = { viewModel.stop(hurts = true) },
            onFeel = viewModel::setFeel,
            onSave = viewModel::save,
            onKeepGoing = viewModel::keepGoing,
            onDiscard = viewModel::discard
        ),
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** Felt without looking: a set or a rest ended. */
@Composable
private fun StepHaptics(state: StrengthSessionUiState) {
    val haptics = rememberStrideHaptics()
    var felt by remember { mutableIntStateOf(state.index) }
    LaunchedEffect(state.index, state.finished) {
        if (state.index != felt || state.finished) haptics.confirm()
        felt = state.index
    }
}

/** One session (RVP): what it holds, then step by step, then how it felt. */
@Composable
fun StrengthSessionScreen(
    state: StrengthSessionUiState,
    actions: StrengthSessionActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val session = state.session
    val active = state.stage == SessionStage.ACTIVE
    Scaffold(
        modifier = modifier,
        topBar = {
            StrideTopAppBar(
                title = session?.name ?: stringResource(R.string.strength_title),
                onBack = when (state.stage) {
                    SessionStage.PREVIEW, SessionStage.CLOSED -> onBack
                    SessionStage.ACTIVE -> actions.onStop
                    SessionStage.FEEL -> if (state.finished) null else actions.onKeepGoing
                }
            )
        },
        bottomBar = { if (active) SessionControls(state, actions) }
    ) { padding ->
        val step = state.step
        when {
            session == null -> ErrorState(
                message = stringResource(R.string.strength_session_missing),
                retryLabel = null,
                modifier = Modifier.padding(padding)
            )

            active && step != null -> Page(padding) { ActiveStep(session, state, step, actions) }

            state.stage == SessionStage.PREVIEW -> Page(padding) { Preview(session, actions.onStart) }

            else -> Page(padding) { After(state, actions) }
        }
    }
}

@Composable
private fun Page(padding: PaddingValues, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(StrideTheme.spacing.screen),
        verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.lg),
        content = content
    )
}

@Composable
private fun Preview(session: StrengthSession, onStart: () -> Unit) {
    val count = session.items.size
    StrideHero(
        supporting = pluralStringResource(R.plurals.strength_exercise_count, count, count),
        number = { HeroNumber(value = session.minutes.toString(), unit = stringResource(R.string.strength_minutes_unit)) },
        actions = { HeroButton(stringResource(R.string.strength_start), onStart, Modifier.testTag("strength.start")) }
    )
    Text(
        text = stringResource(R.string.strength_safety),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    SectionHeader(stringResource(R.string.strength_exercises))
    StrideCard {
        session.items.forEach { item ->
            Column(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(text = exerciseAt(item.exerciseId, null).name, style = MaterialTheme.typography.bodyLarge)
                Text(text = doseText(item), style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = item.effort,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ActiveStep(session: StrengthSession, state: StrengthSessionUiState, step: StrengthStep, actions: StrengthSessionActions) {
    val resting = step.kind == StrengthStepKind.REST
    // While resting, everything is about the set to come.
    val shown = if (resting) state.steps.getOrNull(state.index + 1) ?: step else step
    val item = session.items[shown.item]
    val level = state.levels[item.exerciseId] ?: StrengthLevel.STANDARD
    val exercise = exerciseAt(item.exerciseId, level)

    Text(
        text = stringResource(R.string.strength_progress, shown.item + 1, session.items.size),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    LinearProgressIndicator(
        progress = { state.index.toFloat() / state.steps.size },
        // The line above says it in words.
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {}
    )
    StrideHero(
        modifier = Modifier.testTag("strength.step"),
        tone = if (resting) HeroTone.Calm else HeroTone.Go,
        tag = stringResource(
            when {
                resting -> R.string.strength_tag_rest
                state.preparing -> R.string.strength_tag_ready
                else -> R.string.strength_tag_reps
            }
        ),
        number = { StepNumber(state, step) }
    ) {
        Text(
            text = if (resting) stringResource(R.string.strength_next, exercise.name) else exercise.name,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            }
        )
        setText(shown)?.let { Text(text = it, style = MaterialTheme.typography.titleMedium, color = StrideTheme.colors.onHeroMuted) }
    }
    Text(text = exercise.cue, style = MaterialTheme.typography.titleLarge)
    Text(text = item.effort, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SegmentedSwitch(
        options = StrengthLevel.entries,
        selected = level,
        onSelect = { actions.onLevel(item.exerciseId, it) },
        label = { stringResource(it.labelRes) },
        optionTag = { "strength.level.${it.name.lowercase()}" }
    )
    StrideTextButton(
        text = stringResource(R.string.strength_hurts),
        onClick = actions.onHurts,
        modifier = Modifier.testTag("strength.hurts")
    )
}

private val StrengthLevel.labelRes: Int
    get() = when (this) {
        StrengthLevel.EASIER -> R.string.strength_level_easier
        StrengthLevel.STANDARD -> R.string.strength_level_standard
        StrengthLevel.HARDER -> R.string.strength_level_harder
    }

@Composable
private fun StepNumber(state: StrengthSessionUiState, step: StrengthStep) {
    val left = state.remainingSec
    if (left != null) {
        HeroNumber(
            value = left.toString(),
            unit = stringResource(R.string.strength_seconds_unit),
            contentDescription = pluralStringResource(R.plurals.strength_seconds_left, left, left),
            animateChanges = false
        )
    } else {
        HeroNumber(value = (step.reps ?: 0).toString(), unit = stringResource(R.string.strength_reps_unit), animateChanges = false)
    }
}

/** Always in reach at the bottom: the one main action, then back and skip. */
@Composable
private fun SessionControls(state: StrengthSessionUiState, actions: StrengthSessionActions) {
    val resting = state.step?.kind == StrengthStepKind.REST
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(StrideTheme.spacing.screen),
            verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.sm)
        ) {
            if (state.remainingSec == null) {
                StrideButton(
                    text = stringResource(R.string.strength_set_done),
                    onClick = actions.onSetDone,
                    modifier = Modifier.fillMaxWidth().testTag("strength.setDone")
                )
            } else {
                StrideButton(
                    text = stringResource(if (state.paused) R.string.strength_resume else R.string.strength_pause),
                    onClick = actions.onPauseOrResume,
                    modifier = Modifier.fillMaxWidth().testTag("strength.pause")
                )
            }
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StrideTextButton(
                    text = stringResource(R.string.strength_previous),
                    onClick = actions.onPrevious,
                    modifier = Modifier.testTag("strength.previous"),
                    enabled = state.index > 0
                )
                StrideTextButton(
                    text = stringResource(if (resting) R.string.strength_skip_rest else R.string.strength_skip),
                    onClick = actions.onSkip,
                    modifier = Modifier.testTag("strength.skip")
                )
            }
        }
    }
}

@Composable
private fun After(state: StrengthSessionUiState, actions: StrengthSessionActions) {
    Text(
        text = stringResource(R.string.strength_after_title),
        style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier.semantics { heading() }
    )
    Text(
        text = pluralStringResource(R.plurals.strength_after_sets, state.totalSets, state.done.size, state.totalSets),
        style = MaterialTheme.typography.bodyLarge
    )
    if (!StrengthRepository.countsAsDone(state.done.size, state.totalSets)) {
        Text(
            text = stringResource(R.string.strength_after_short),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Column(modifier = Modifier.selectableGroup()) {
        StrengthFeel.entries.forEach { feel -> FeelRow(feel, selected = state.feel == feel, onSelect = { actions.onFeel(feel) }) }
    }
    if (state.feel == StrengthFeel.HURT) {
        Text(
            text = stringResource(R.string.strength_feel_hurt_text),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
    if (state.saveFailed) {
        Text(
            text = stringResource(R.string.strength_save_failed),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
    StrideButton(
        text = stringResource(R.string.strength_save),
        onClick = actions.onSave,
        modifier = Modifier.fillMaxWidth().testTag("strength.save"),
        loading = state.saving
    )
    if (!state.finished) {
        StrideTextButton(stringResource(R.string.strength_keep_going), actions.onKeepGoing, Modifier.testTag("strength.keepGoing"))
    }
    StrideTextButton(stringResource(R.string.strength_discard), actions.onDiscard, Modifier.testTag("strength.discard"))
}

@Composable
private fun FeelRow(feel: StrengthFeel, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 56.dp)
            .testTag("strength.feel.${feel.wire}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StrideTheme.spacing.md)
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text = stringResource(feel.labelRes), style = MaterialTheme.typography.titleMedium)
    }
}

private val StrengthFeel.labelRes: Int
    get() = when (this) {
        StrengthFeel.EASY -> R.string.strength_feel_easy
        StrengthFeel.RIGHT -> R.string.strength_feel_right
        StrengthFeel.HARD -> R.string.strength_feel_hard
        StrengthFeel.HURT -> R.string.strength_feel_hurt
    }
