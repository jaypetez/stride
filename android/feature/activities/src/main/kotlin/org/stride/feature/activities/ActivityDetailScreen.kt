package org.stride.feature.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StatItem
import org.stride.core.designsystem.component.StatRow
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.model.ActivityDetail
import org.stride.core.navigation.ActivityRouteMapRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.LocalOpenCheckIn
import org.stride.core.navigation.SessionRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.route.LatLng
import org.stride.core.shared.runs.PlannedSessionLink
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags

/** What the run page can ask for. */
@Immutable
data class RunDetailActions(
    val onBack: () -> Unit = {},
    val onAskCoach: () -> Unit = {},
    val onRetry: () -> Unit = {},
    /** Fetch the detail Garmin did not give before. */
    val onRetryDetails: () -> Unit = {},
    val onOpenRouteMap: () -> Unit = {},
    val onOpenSession: (PlannedSessionLink) -> Unit = {},
    val onSaveFeel: (Int?, String?) -> Unit = { _, _ -> },
    /** The answer to the question about a warning sign in the note: whether they had it. */
    val onSign: (had: Boolean) -> Unit = {},
    val onCloseFeel: () -> Unit = {},
    /** Saves the stop for a note once more. */
    val onSaveStop: () -> Unit = {},
    val onOpenToday: () -> Unit = {},
    val onOpenCheckIn: () -> Unit = {},
    val onLogFuel: (StomachComfort, Double) -> Unit = { _, _ -> },
    val onOpenFuel: () -> Unit = {},
    val onChooseShoe: (ShoeChoice) -> Unit = {}
)

@Composable
fun ActivityDetailFlow(activityId: Long, modifier: Modifier = Modifier) {
    val viewModel = hiltViewModel<ActivityDetailViewModel, ActivityDetailViewModel.Factory>(
        key = "activity-$activityId",
        creationCallback = { it.create(activityId) }
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ActivityDetailScreen(
        state = state,
        actions = RunDetailActions(
            onBack = { navigator.goBack() },
            onAskCoach = { navigator.navigate(CoachRoute(activityId)) },
            onRetry = viewModel::retry,
            onRetryDetails = viewModel::retryDetails,
            onOpenRouteMap = { navigator.navigate(ActivityRouteMapRoute(activityId)) },
            onOpenSession = { session -> session.route()?.let { navigator.navigate(it) } },
            onSaveFeel = viewModel::saveFeel,
            onSign = viewModel::answerSign,
            onCloseFeel = viewModel::closeFeel,
            onSaveStop = viewModel::saveStop,
            onOpenToday = { navigator.navigate(TodayRoute) },
            onOpenCheckIn = LocalOpenCheckIn.current,
            onLogFuel = viewModel::logFuel,
            onOpenFuel = { navigator.navigate(FuelRoute) },
            onChooseShoe = viewModel::chooseShoe
        ),
        modifier = modifier
    )
}

/** The page of the session a run was done as: its key is `<date>.<index>`. */
internal fun PlannedSessionLink.route(): SessionRoute? = key.substringAfterLast('.').toIntOrNull()?.let { SessionRoute(date, it) }

/**
 * One run (MVP-015, RVP-040): the route as the hero, then how it went against the plan, how it felt, the linked charts,
 * splits, zones and load. A run without a route gets its numbers and pace shape as the hero instead.
 */
@Composable
fun ActivityDetailScreen(state: ActivityDetailUiState, actions: RunDetailActions, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        val detail = state.detail
        if (detail != null && !state.loadFailed && !state.isLoading) {
            RunPage(state, detail, actions, modifier)
            return@CompositionLocalProvider
        }
        Scaffold(
            modifier = modifier,
            topBar = { StrideTopAppBar(title = stringResource(R.string.run_title), onBack = actions.onBack) }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = actions.onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> SkeletonScreen(modifier = Modifier.padding(padding), heroHeight = 320.dp)

                else -> EmptyState(
                    title = stringResource(R.string.run_not_found_title),
                    message = stringResource(R.string.run_not_found_message),
                    modifier = Modifier.padding(padding)
                )
            }
        }
    }
}

@Composable
private fun RunPage(state: ActivityDetailUiState, detail: ActivityDetail, actions: RunDetailActions, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val positions by rememberUpdatedState(state.positions)
    val here = remember { { selected?.let { positions.getOrNull(it) } } }
    Scaffold(modifier = modifier, contentWindowInsets = WindowInsets.navigationBars) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(modifier = Modifier.fillMaxSize().testTag(TestTags.RUN_DETAIL).verticalScroll(scroll)) {
                val layers = state.layers
                if (layers == null) {
                    PlainHero(state, detail)
                } else {
                    RouteHero(state, detail, layers, here, { scroll.value }, actions.onOpenRouteMap)
                }
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    RunStats(detail)
                    RunBody(state, detail, selected, { selected = it }, here, actions)
                }
            }
            RunTopBar(detail.activity.name, { scroll.value }, actions)
        }
        RunNoteSheet(state.feel, actions)
    }
}

/** Under the hero, in the order a runner asks: did I hit it, how did it feel, what happened when. */
@Composable
private fun ColumnScope.RunBody(
    state: ActivityDetailUiState,
    detail: ActivityDetail,
    selected: Int?,
    onSelect: (Int) -> Unit,
    here: () -> LatLng?,
    actions: RunDetailActions
) {
    val model = state.model
    state.missing?.let { MissingDetailsCard(it, onRetry = actions.onRetryDetails) }
    model?.execution?.let { ExecutionCard(it) }
    model?.session?.let { session -> SessionLinkCard(session, onOpen = { actions.onOpenSession(session) }) }
    if (detail.activity.sport.isRun) FeelCard(model?.feel, actions.onSaveFeel, state = state.feel)
    state.shoe?.let { RunShoeCard(it, detail.activity.sport.isRun, actions.onChooseShoe) }
    state.fuel?.let { RunFuelCard(it, actions.onLogFuel, actions.onOpenFuel) }
    state.charts?.let { charts ->
        // The small route shows the moment too, but only when the app knows where the runner was.
        RunTraces(charts, selected, onSelect, route = state.route.takeIf { state.positions.any { it != null } }, here = here)
    }
    if (state.splits.isNotEmpty() || detail.laps.isNotEmpty()) {
        SplitsCard(
            splits = state.splits,
            unit = model?.splitUnit ?: Format.distanceUnit(state.units),
            laps = detail.laps,
            modifier = Modifier.testTag(TestTags.RUN_SPLITS)
        )
    }
    model?.fade?.let { FadeCard(it) }
    if (state.zoneShares.isNotEmpty()) HrZonesCard(state.zoneShares, detail.metrics?.hrZoneSeconds.orEmpty())
    detail.metrics?.let { LoadDetailsCard(it) }
    StrideOutlinedButton(
        text = stringResource(R.string.run_ask_coach),
        onClick = actions.onAskCoach,
        leadingIcon = Icons.AutoMirrored.Outlined.Chat,
        modifier = Modifier.fillMaxWidth()
    )
    Attribution(detail.activity.source)
}

/** The figures under the hero. The hero has the distance (or, without one, the time). */
@Composable
private fun RunStats(detail: ActivityDetail, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val res = LocalResources.current
    val a = detail.activity
    val stats = buildList {
        if (a.distanceM > 0) add(StatItem(res.getString(R.string.run_time), Format.duration(a.movingTimeSec ?: a.durationSec)))
        if (a.sport.isRun && a.avgSpeedMps != null) {
            add(StatItem(res.getString(R.string.run_pace), Format.pace(a.avgSpeedMps, units), Format.paceUnit(units)))
        }
        a.avgHr?.let { add(StatItem(res.getString(R.string.run_avg_hr), Format.number(it, 0), res.getString(R.string.run_bpm))) }
        a.elevationGainM?.let { add(StatItem(res.getString(R.string.run_climb), Format.elevation(it, units))) }
        a.avgCadenceSpm?.let { add(StatItem(res.getString(R.string.run_cadence), Format.number(it, 0), res.getString(R.string.run_spm))) }
        detail.metrics?.let { add(StatItem(res.getString(R.string.run_load), Format.number(it.load, 0))) }
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        stats.chunked(STATS_PER_ROW).forEach { StatRow(it) }
    }
}

private const val STATS_PER_ROW = 3
