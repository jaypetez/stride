package org.stride.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.readiness.ReadinessSignalModel
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.listContentPadding

/** Everything the readiness page can do. */
class ReadinessActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onOpenMetric: (String) -> Unit = {},
    val onOpenMethods: () -> Unit = {},
    val onSelfReport: (energy: Int, soreness: Int, stress: Int) -> Unit = { _, _, _ -> }
)

@Composable
fun ReadinessRoute(modifier: Modifier = Modifier, viewModel: ReadinessViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ReadinessScreen(
        state = state,
        actions = ReadinessActions(
            onBack = { navigator.goBack() },
            onRetry = viewModel::retry,
            onOpenMetric = { navigator.navigate(MetricDetailRoute(it)) },
            onOpenMethods = { navigator.navigate(MethodsRoute(METHODS_ANCHOR)) },
            onSelfReport = viewModel::saveSelfReport
        ),
        modifier = modifier
    )
}

/**
 * Readiness (RVP-050): the verdict, what it did to today's session, each signal against the runner's own normal, the
 * self-report and how it is worked out. After a safety stop the hero says only that, and the session is never named.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadinessScreen(state: ReadinessUiState, modifier: Modifier = Modifier, actions: ReadinessActions = ReadinessActions()) {
    val scroll = rememberStrideTopBarScroll()
    val model = state.model
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            StrideLargeTopAppBar(
                title = stringResource(R.string.readiness_title),
                subtitle = model?.let { Format.day(it.date) },
                onBack = actions.onBack,
                scrollBehavior = scroll
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .then(if (model != null) Modifier.testTag(READINESS_PAGE_TAG) else Modifier),
            contentPadding = listContentPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when {
                state.loadFailed -> item(key = "error") {
                    ErrorState(
                        title = stringResource(CoreUiR.string.load_error_title),
                        message = stringResource(CoreUiR.string.load_error_message),
                        onRetry = actions.onRetry
                    )
                }

                model == null -> item(key = "loading") { SkeletonScreen(label = stringResource(R.string.readiness_loading)) }

                model.change.kind == SessionChangeKind.STOPPED -> item(key = "hero") { StoppedHero(model) }

                else -> readinessItems(model, state.selfReportFailed, actions)
            }
        }
    }
}

private fun LazyListScope.readinessItems(model: ReadinessScreenModel, failed: Boolean, actions: ReadinessActions) {
    item(key = "hero") {
        StrideHero(
            tone = when (model.verdict) {
                ReadinessVerdict.READY -> HeroTone.Go
                ReadinessVerdict.WATCH, ReadinessVerdict.EASE -> HeroTone.Caution
                ReadinessVerdict.UNKNOWN -> HeroTone.Calm
            },
            tag = stringResource(R.string.today_tag),
            // Waiting is no verdict, so it is said in words as on the Today card, not set as a figure.
            number = if (model.waitingForToday) null else ({ HeroNumber(value = model.word, size = HeroNumberSize.Metric) }),
            title = if (model.waitingForToday) stringResource(R.string.readiness_waiting) else model.headline,
            supporting = model.headline.takeIf { model.waitingForToday }
        )
    }
    item(key = "change") { ChangeCard(model) }
    item(key = "feel") { FeelCard(model.selfReport, failed = failed, onSave = actions.onSelfReport) }
    item(key = "signals") { SectionHeader(stringResource(R.string.readiness_signals)) }
    items(model.signals.size, key = { model.signals[it].id.name }) { i -> SignalCard(model.signals[i], actions.onOpenMetric) }
    item(key = "how") {
        StrideCard(title = stringResource(R.string.readiness_how)) {
            Text(text = ReadinessScreenModel.HOW_IT_WORKS, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = ReadinessScreenModel.DISCLAIMER,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StrideTextButton(
                text = stringResource(R.string.readiness_methods),
                onClick = actions.onOpenMethods,
                // The button's own padding would indent it; its text lines up with the card's.
                modifier = Modifier.offset(x = (-12).dp).testTag(METHODS_TAG)
            )
        }
    }
}

/** What readiness, or another rule, did to today's session. */
@Composable
private fun ChangeCard(model: ReadinessScreenModel, modifier: Modifier = Modifier) {
    val change = model.change
    StrideCard(modifier = modifier.testTag("readiness.change"), title = stringResource(R.string.readiness_today_changed)) {
        val planned = change.planned
        if (planned != null && planned !in change.sentence) {
            Text(
                text = stringResource(R.string.readiness_was, planned),
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(text = change.sentence, style = MaterialTheme.typography.bodyLarge)
    }
}

/** One signal: its lane, the runner's own normal range and what it says today. Opens its trend when it has one. */
@Composable
private fun SignalCard(signal: ReadinessSignalModel, onOpenMetric: (String) -> Unit, modifier: Modifier = Modifier) {
    val metric = signal.id.metric
    StrideCard(
        modifier = modifier.testTag("readiness.signal.${signal.id.name.lowercase()}"),
        onClick = metric?.let { { onOpenMetric(it.wire) } }
    ) {
        SignalLane(signal)
        signal.normal?.let {
            Text(
                text = stringResource(R.string.readiness_normal_range, it),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(text = signal.sentence, style = MaterialTheme.typography.bodyMedium)
        if (metric != null) {
            Text(
                text = stringResource(R.string.readiness_see_metric),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun StoppedHero(model: ReadinessScreenModel) {
    StrideHero(
        modifier = Modifier.testTag("readiness.stop"),
        tone = HeroTone.Stop,
        tag = stringResource(R.string.today_tag_stop),
        title = stringResource(CoreUiR.string.checkin_stop_title),
        content = {
            Text(text = stringResource(CoreUiR.string.checkin_emergency), style = MaterialTheme.typography.titleMedium)
            Text(text = model.change.sentence, style = MaterialTheme.typography.bodyLarge)
        }
    )
}

internal const val READINESS_PAGE_TAG = "readiness.page"
internal const val METHODS_TAG = "readiness.methods"
private const val METHODS_ANCHOR = "readiness"
