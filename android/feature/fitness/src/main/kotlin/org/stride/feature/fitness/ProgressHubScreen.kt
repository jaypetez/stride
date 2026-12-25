package org.stride.feature.fitness

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.progress.ProgressTopBar

/** Page side padding: 16 dp on phones, 24 dp from 600 dp up (docs/design/progress.md, Columns). */
internal val PHONE_PADDING = 16.dp
internal val WIDE_PADDING = 24.dp
private val WIDE_WIDTH = 600.dp

@Composable
fun FitnessRoute(modifier: Modifier = Modifier, viewModel: ProgressHubViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ProgressHubScreen(
        state = state,
        onOpenMetric = { navigator.navigate(MetricDetailRoute(it.id.wire)) },
        onRetry = viewModel::retry,
        onSelectView = { navigator.navigate(it.route) },
        modifier = modifier
    )
}

/**
 * Progress → Overview, the Progress hub (NAV-020, NAV-021, docs/design/progress.md §2): the engine's metric tiles in
 * four groups in a fixed order, each tile opening its metric's page, under the tab's view switch.
 */
@Composable
fun ProgressHubScreen(
    state: ProgressHubUiState,
    onOpenMetric: (MetricTile) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    onSelectView: (ProgressView) -> Unit = {}
) {
    val scroll = rememberScrollState()
    ScrollToTopOnReselect(scroll)
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier,
            topBar = { ProgressTopBar(selected = ProgressView.Overview, onSelect = onSelectView) }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> LoadingState(modifier = Modifier.padding(padding), label = stringResource(R.string.progress_loading))

                // Runs are stored but their daily loads are still being computed (a sync in flight, MVP-024).
                state.isCalculating -> LoadingState(
                    modifier = Modifier.padding(padding),
                    label = stringResource(R.string.fitness_calculating)
                )

                else -> BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
                    val side = if (maxWidth < WIDE_WIDTH) PHONE_PADDING else WIDE_PADDING
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(TestTags.PROGRESS_OVERVIEW)
                            .verticalScroll(scroll)
                            .padding(horizontal = side, vertical = 8.dp)
                    ) {
                        if (state.showImportingNote) ImportingHistoryNote()
                        state.groups.forEach { g ->
                            GroupHeading(stringResource(groupTitleRes(g.group)))
                            MetricTileGrid(
                                tiles = g.tiles,
                                units = state.units,
                                predictionDistanceM = state.predictionDistanceM,
                                onOpen = onOpenMetric
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A group or section heading: a heading for assistive tech. */
@Composable
internal fun GroupHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 24.dp, bottom = 8.dp)
            .semantics { heading() }
    )
}

/** The backfill is still running: older runs will fill the tiles in (MVP-024). */
@Composable
private fun ImportingHistoryNote(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.fitness_importing_history),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
    )
}
