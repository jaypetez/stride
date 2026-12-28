package org.stride.feature.activities

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.strideSharedElement
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.SportType
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.ProgressView
import org.stride.core.science.route.Route
import org.stride.core.shared.runs.PlannedSessionLink
import org.stride.core.shared.runs.RunsFilter
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.labelRes
import org.stride.core.ui.listContentPadding
import org.stride.core.ui.progress.ProgressTopBar

/** The tag of one filter chip: `progress.runs.filter.races`. */
fun runsFilterTag(filter: RunsFilter): String = "progress.runs.filter.${filter.key}"

/** Callbacks of the Runs view. */
@Immutable
data class ActivitiesActions(
    val onOpenActivity: (Long) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSelectView: (ProgressView) -> Unit = {},
    val onFilter: (RunsFilter) -> Unit = {}
)

@Composable
fun ActivitiesFlow(modifier: Modifier = Modifier, viewModel: ActivitiesViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ActivitiesScreen(
        state = state,
        actions = ActivitiesActions(
            onOpenActivity = { navigator.navigate(ActivityDetailRoute(it)) },
            onRetry = viewModel::retry,
            onSelectView = { navigator.navigate(it.route) },
            onFilter = viewModel::show
        ),
        modifier = modifier
    )
}

/** Progress → Runs (MVP-015, NAV-021, RVP-042): every activity, newest first, by month with its totals. */
@Composable
fun ActivitiesScreen(state: ActivitiesUiState, actions: ActivitiesActions, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier,
            topBar = { ProgressTopBar(selected = ProgressView.Runs, onSelect = actions.onSelectView) }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = actions.onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> LoadingState(modifier = Modifier.padding(padding))

                state.months.isEmpty() -> EmptyState(
                    title = stringResource(R.string.runs_empty_title),
                    message = stringResource(R.string.runs_empty_message),
                    modifier = Modifier.padding(padding)
                )

                else -> RunsList(state, actions, Modifier.fillMaxSize().padding(padding))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RunsList(state: ActivitiesUiState, actions: ActivitiesActions, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    ScrollToTopOnReselect(listState)
    LazyColumn(
        state = listState,
        modifier = modifier.testTag(TestTags.RUNS_LIST),
        contentPadding = listContentPadding()
    ) {
        if (state.filters.size > 1) {
            item(key = "filters", contentType = "filters") { FilterChips(state.filters, state.filter, actions.onFilter) }
        }
        state.months.forEach { month ->
            stickyHeader(key = "month-${month.key}", contentType = "header") { MonthHeader(month) }
            itemsIndexed(month.activities, key = { _, item -> item.activity.id }, contentType = { _, _ -> "activity" }) { i, item ->
                val id = item.activity.id
                ActivityRow(
                    item = item,
                    look = RowLook(
                        isRace = id in state.raceIds,
                        thumbnail = state.thumbnails[id],
                        session = state.sessions[id],
                        shape = segmentShape(first = i == 0, last = i == month.activities.lastIndex)
                    ),
                    onClick = { actions.onOpenActivity(id) },
                    modifier = Modifier.padding(bottom = 2.dp).testTag(TestTags.RUN_ROW)
                )
            }
        }
    }
}

/** Rows of a group read as one card: round at its ends, nearly square between rows. */
private fun segmentShape(first: Boolean, last: Boolean): Shape {
    val top = if (first) 20.dp else 4.dp
    val bottom = if (last) 20.dp else 4.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

@Composable
private fun FilterChips(
    filters: List<RunsFilter>,
    selected: RunsFilter,
    onSelect: (RunsFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        filters.forEach { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = { Text(filter.label()) },
                leadingIcon = if (filter is RunsFilter.Sport) {
                    { Icon(imageVector = filter.sport.icon(), contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else {
                    null
                },
                modifier = Modifier.testTag(runsFilterTag(filter))
            )
        }
    }
}

@Composable
private fun RunsFilter.label(): String = when (this) {
    RunsFilter.All -> stringResource(R.string.runs_filter_all)
    RunsFilter.Runs -> stringResource(R.string.runs_filter_runs)
    RunsFilter.Races -> stringResource(R.string.runs_filter_races)
    is RunsFilter.Sport -> stringResource(sport.labelRes)
}

/** "November 2026" and, on the same line when it fits, "14 runs · 128.4 km · 11h 20m". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthHeader(month: MonthGroup, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val totals = month.totals
    val count = pluralStringResource(
        if (totals.ofRuns) R.plurals.runs_month_runs else R.plurals.runs_month_activities,
        totals.count,
        totals.count
    )
    val parts = listOfNotNull(
        count,
        if (totals.distanceM > 0) Format.distanceWithUnit(totals.distanceM, units, decimals = 1) else null,
        Format.durationShort(totals.timeSec)
    )
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .semantics(mergeDescendants = true) { heading() }
            .padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = Format.monthYear(month.month),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = isolated(parts.joinToString(" · ")),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** What a row shows besides the activity itself. */
@Immutable
private data class RowLook(val isRace: Boolean, val thumbnail: Route?, val session: PlannedSessionLink?, val shape: Shape)

@Composable
private fun ActivityRow(item: ActivityWithMetrics, look: RowLook, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val open = stringResource(R.string.runs_open_run)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(look.shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(role = Role.Button, onClickLabel = open, onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // MAP-012: a GPS run's route, drawn offline from core's projection; anything else shows its sport in its place.
        val thumbnail = look.thumbnail
        if (thumbnail == null) {
            SportTile(item.activity.sport)
        } else {
            RouteThumbnail(thumbnail, Modifier.strideSharedElement(routeElementKey(item.activity.id)))
        }
        ActivityRowText(item, look, Modifier.weight(1f))
    }
}

@Composable
private fun SportTile(sport: SportType, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(64.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = sport.icon(),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(28.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityRowText(item: ActivityWithMetrics, look: RowLook, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val a = item.activity
    val time = Format.duration(a.movingTimeSec ?: a.durationSec)
    val day = Format.dayTime(a.startEpochSec, a.timeZone, LocalIs24HourClock.current)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = a.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (a.distanceM > 0) Format.distanceWithUnit(a.distanceM, units) else time,
                style = StrideTheme.numerals.row
            )
            val rest = listOfNotNull(
                time.takeIf { a.distanceM > 0 },
                if (a.sport.isRun && a.avgSpeedMps != null) Format.paceWithUnit(a.avgSpeedMps, units) else null
            )
            if (rest.isNotEmpty()) {
                Text(text = isolated(rest.joinToString(" · ")), style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        }
        Text(
            text = if (a.sport == SportType.RUN) day else "$day · ${stringResource(a.sport.labelRes)}",
            style = MaterialTheme.typography.bodySmall,
            color = muted
        )
        if (look.isRace || look.session != null) {
            FlowRow(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (look.isRace) LeanTag(stringResource(R.string.runs_race_badge))
                look.session?.let { SessionWord(it) }
            }
        }
    }
}

/** How the planned session went, in its word: "Done", "Partly done". */
@Composable
private fun SessionWord(session: PlannedSessionLink, modifier: Modifier = Modifier) {
    val spoken = stringResource(R.string.runs_session, session.statusText)
    StatusPill(text = spoken, color = StrideTheme.colors.fitness, modifier = modifier)
}
