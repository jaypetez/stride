package org.stride.feature.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.StepLane
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.ThemePreviews
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.coach.PARQ_QUESTIONS
import org.stride.core.ui.TestTags
import org.stride.core.ui.formInsets
import org.stride.core.ui.fullScreenInsets

/** Stateful entry: wires [OnboardingViewModel] to [OnboardingScreen] and hands off to the shell when done. */
@Composable
fun OnboardingFlow(modifier: Modifier = Modifier, viewModel: OnboardingViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    LaunchedEffect(viewModel, navigator) {
        viewModel.destinations.collect { navigator.resetTo(it) }
    }
    LaunchedEffect(viewModel, navigator) {
        viewModel.pages.collect { navigator.navigate(it) }
    }
    BackHandler(enabled = state.step != OnboardingStep.WELCOME && !state.working) { viewModel.back() }
    OnboardingScreen(state = state, onEvent = viewModel::onEvent, modifier = modifier)
}

/** Stateless onboarding: the welcome page, then one question at a time with the way back above and the way on below. */
@Composable
fun OnboardingScreen(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit, modifier: Modifier = Modifier) {
    // testTagsAsResourceId lets the Maestro smoke flow target controls by id (android/maestro/demo-smoke.yaml).
    Surface(
        modifier = modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.background
    ) {
        if (state.step == OnboardingStep.WELCOME) {
            WelcomeStep(onNext = { onEvent(OnboardingEvent.Next) })
            return@Surface
        }
        Column(Modifier.fillMaxSize().fullScreenInsets().formInsets(), horizontalAlignment = Alignment.CenterHorizontally) {
            StepBar(state, onBack = { onEvent(OnboardingEvent.Back) })
            // Each step starts at its own top.
            key(state.step) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = MAX_WIDTH)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                        .testTag(state.step.tag),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    when (state.step) {
                        OnboardingStep.WELCOME -> Unit
                        OnboardingStep.SOURCE -> SourceStep(state, onEvent)
                        OnboardingStep.PROFILE -> ProfileStep(state, onEvent)
                        OnboardingStep.PARQ -> ParqStep(state, onEvent)
                        OnboardingStep.DISCLAIMER -> DisclaimerStep(state, onEvent)
                        OnboardingStep.GOAL -> GoalStep(state, onEvent)
                        OnboardingStep.FINISH -> FinishStep(state)
                    }
                }
            }
            Column(
                modifier = Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.error?.let {
                    Text(it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                val left = state.parqAnswers.count { it == null }
                if (state.step == OnboardingStep.PARQ && left > 0) {
                    // Says why Continue waits: a missed question may be out of sight.
                    Text(
                        pluralStringResource(R.plurals.onboarding_parq_left, left, left),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.step == OnboardingStep.FINISH) {
                    FinishActions(state, onEvent)
                } else {
                    StrideButton(
                        text = stringResource(R.string.onboarding_continue),
                        onClick = { onEvent(OnboardingEvent.Next) },
                        enabled = state.canContinue,
                        modifier = Modifier.fillMaxWidth().testTag(TestTags.ONBOARDING_NEXT)
                    )
                }
            }
        }
    }
}

private val MAX_WIDTH = 640.dp

/** Back, and how far along: the welcome page is not a step. */
@Composable
private fun StepBar(state: OnboardingUiState, onBack: () -> Unit) {
    val step = state.step.ordinal
    val count = OnboardingStep.entries.size - 1
    val progress = stringResource(R.string.onboarding_step_of, step, count)
    Row(
        modifier = Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(onClick = onBack, enabled = !state.working, modifier = Modifier.testTag(TestTags.ONBOARDING_BACK)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.onboarding_back))
        }
        StepLane(
            step = step,
            count = count,
            modifier = Modifier.weight(1f).clearAndSetSemantics { contentDescription = progress }
        )
    }
}

/** The step's test tag, on its content. */
private val OnboardingStep.tag: String
    get() = when (this) {
        OnboardingStep.WELCOME -> TestTags.ONBOARDING_WELCOME
        OnboardingStep.SOURCE -> TestTags.ONBOARDING_SOURCE
        OnboardingStep.PROFILE -> TestTags.ONBOARDING_PROFILE
        OnboardingStep.PARQ -> TestTags.ONBOARDING_HEALTH
        OnboardingStep.DISCLAIMER -> TestTags.ONBOARDING_DISCLAIMER
        OnboardingStep.GOAL -> TestTags.ONBOARDING_GOAL
        OnboardingStep.FINISH -> TestTags.ONBOARDING_FINISH
    }

@Composable
internal fun StepTitle(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** The way on from the last step: one main action that fits how the import stands, and a way out that always works. */
@Composable
private fun FinishActions(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    val import = state.import
    val connects = state.source == OnboardingSource.GARMIN || state.source == OnboardingSource.HEALTH_CONNECT
    val needsConnection = import == ImportState.NotConnected || (import is ImportState.Failed && import.reconnect)
    // Someone who should see a professional first is not led into a training plan from here.
    val planNext = state.screening.cleared && (import is ImportState.Done || state.source == OnboardingSource.NONE)
    val wide = Modifier.fillMaxWidth()
    when {
        state.source == OnboardingSource.DEMO -> StrideButton(
            text = stringResource(R.string.onboarding_open_demo),
            onClick = { onEvent(OnboardingEvent.TryDemo) },
            loading = state.working,
            modifier = wide.testTag(TestTags.ONBOARDING_DEMO)
        )

        connects && needsConnection -> StrideButton(
            text = stringResource(
                if (state.source == OnboardingSource.GARMIN) R.string.onboarding_connect_garmin else R.string.onboarding_connect_health
            ),
            onClick = { onEvent(OnboardingEvent.Connect) },
            loading = state.working,
            leadingIcon = (if (state.source == OnboardingSource.GARMIN) StrideIcon.Watch else StrideIcon.Heartbeat).vector,
            modifier = wide.testTag(TestTags.ONBOARDING_CONNECT)
        )

        connects && import is ImportState.Failed -> StrideButton(
            text = stringResource(R.string.onboarding_import_retry),
            onClick = { onEvent(OnboardingEvent.RetryImport) },
            enabled = !state.working,
            modifier = wide.testTag("onboarding.retry")
        )

        planNext -> StrideButton(
            text = stringResource(R.string.onboarding_create_plan),
            onClick = { onEvent(OnboardingEvent.CreatePlan) },
            loading = state.working,
            modifier = wide.testTag(TestTags.ONBOARDING_PLAN)
        )
    }
    if (state.source == OnboardingSource.DEMO) return
    StrideOutlinedButton(
        text = stringResource(if (connects && needsConnection) R.string.onboarding_connect_later else R.string.onboarding_go_today),
        onClick = { onEvent(OnboardingEvent.GoToToday) },
        enabled = !state.working,
        modifier = wide.testTag(TestTags.ONBOARDING_TODAY)
    )
    if (state.source == OnboardingSource.NONE) {
        StrideTextButton(
            text = stringResource(R.string.onboarding_try_demo),
            onClick = { onEvent(OnboardingEvent.TryDemo) },
            enabled = !state.working,
            modifier = wide.testTag(TestTags.ONBOARDING_DEMO)
        )
    }
}

@ThemePreviews
@Composable
private fun OnboardingParqPreview() {
    StrideTheme {
        OnboardingScreen(
            state = OnboardingUiState(step = OnboardingStep.PARQ, parqAnswers = List(PARQ_QUESTIONS.size) { it == 1 }),
            onEvent = {}
        )
    }
}
