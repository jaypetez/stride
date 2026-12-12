package org.stride.feature.activities

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.icon.StrideArt
import org.stride.core.designsystem.icon.StrideArtImage
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.RacesRoute
import org.stride.core.science.route.Route
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.listContentPadding

@Composable
fun ActivitiesRoute(modifier: Modifier = Modifier, viewModel: ActivitiesViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ActivitiesScreen(
        state = state,
        onOpenActivity = { navigator.navigate(ActivityDetailRoute(it)) },
        onRetry = viewModel::retry,
        onOpenRaces = { navigator.navigate(RacesRoute) },
        modifier = modifier
    )
}

/** Runs (MVP-015): every synced activity, newest first, grouped by month. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ActivitiesScreen(
    state: ActivitiesUiState,
    onOpenActivity: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    onOpenRaces: () -> Unit = {}
) {
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier,
            topBar = {
                StrideTopAppBar(
                    title = stringResource(R.string.runs_title),
                    actions = {
                        IconButton(onClick = onOpenRaces) {
                            Icon(imageVector = StrideIcon.Trophy.vector, contentDescription = stringResource(R.string.runs_open_races))
                        }
                    }
                )
            }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> LoadingState(modifier = Modifier.padding(padding))

                state.months.isEmpty() -> EmptyState(
                    title = stringResource(R.string.runs_empty_title),
                    message = stringResource(R.string.runs_empty_message),
                    art = StrideArt.RunningShoe,
                    modifier = Modifier.padding(padding)
                )

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = listContentPadding()
                ) {
                    state.months.forEach { month ->
                        stickyHeader(key = "month-${month.key}", contentType = "header") {
                            Text(
                                text = Format.monthYear(month.month),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(vertical = 8.dp)
                            )
                        }
                        items(month.activities, key = { it.activity.id }, contentType = { "activity" }) { item ->
                            ActivityRow(
                                item = item,
                                isRace = item.activity.id in state.raceIds,
                                thumbnail = state.thumbnails[item.activity.id],
                                onClick = { onOpenActivity(item.activity.id) }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityRow(
    item: ActivityWithMetrics,
    isRace: Boolean,
    thumbnail: Route?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.runs_open_run), onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // MAP-012: a GPS run's route, drawn offline from core's projection; runs without GPS keep the full width.
        thumbnail?.let { RouteThumbnail(it) }
        ActivityRowText(item, isRace, Modifier.weight(1f))
    }
}

@Composable
private fun ActivityRowText(item: ActivityWithMetrics, isRace: Boolean, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val a = item.activity
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isRace) RaceBadge()
            Text(
                text = a.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = Format.dayTime(a.startEpochSec, a.timeZone, LocalIs24HourClock.current),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Metric(Format.distanceWithUnit(a.distanceM, units))
            Metric(Format.duration(a.movingTimeSec ?: a.durationSec))
            if (a.sport.isRun) Metric(Format.paceWithUnit(a.avgSpeedMps, units))
            item.metrics?.let { Metric(stringResource(R.string.runs_load, Format.number(it.load, 0))) }
        }
    }
}

/** The medal on a run that was a race (RACE-016); TalkBack reads "Race". */
@Composable
internal fun RaceBadge(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.runs_race_badge)
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(start = 2.dp, end = 8.dp, top = 2.dp, bottom = 2.dp)
            .clearAndSetSemantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        StrideArtImage(art = StrideArt.SportsMedal, size = 18.dp)
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun Metric(text: String, modifier: Modifier = Modifier) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
