package org.stride.feature.activities

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.icon.StrideArt
import org.stride.core.designsystem.icon.StrideArtImage
import org.stride.core.designsystem.theme.StatValueTextStyle
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.PersonalRecordEntry
import org.stride.core.model.RaceEntry
import org.stride.core.model.RaceVerdict
import org.stride.core.model.RecordDistance
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.ProgressView
import org.stride.core.science.race.formatEffortTime
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.listContentPadding
import org.stride.core.ui.progress.ProgressTopBar

/** How many of the scorer's reasons a race card shows. */
private const val MAX_REASONS = 3

/** Callbacks of the Records view. */
data class RacesActions(
    val onSelectView: (ProgressView) -> Unit = {},
    val onOpenActivity: (Long) -> Unit = {},
    val onConfirm: (Long) -> Unit = {},
    val onReject: (Long) -> Unit = {},
    val onUndo: (Long) -> Unit = {},
    val onRetry: () -> Unit = {}
)

@Composable
fun RacesFlow(modifier: Modifier = Modifier, viewModel: RacesViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    RacesScreen(
        state = state,
        actions = RacesActions(
            onSelectView = { navigator.navigate(it.route) },
            onOpenActivity = { navigator.navigate(ActivityDetailRoute(it)) },
            onConfirm = viewModel::confirm,
            onReject = viewModel::reject,
            onUndo = viewModel::undo,
            onRetry = viewModel::retry
        ),
        modifier = modifier
    )
}

/**
 * Progress → Records (RACE-016, NAV-021): personal records with medal art, then every race and near-miss the scorer
 * found. The user confirms or rejects each one, and their choice always wins over the scorer.
 */
@Composable
fun RacesScreen(state: RacesUiState, actions: RacesActions, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier,
            topBar = { ProgressTopBar(selected = ProgressView.Records, onSelect = actions.onSelectView) }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = actions.onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> LoadingState(modifier = Modifier.padding(padding))

                state.isEmpty -> EmptyState(
                    title = stringResource(R.string.races_empty_title),
                    message = stringResource(R.string.races_empty_message),
                    art = StrideArt.Trophy,
                    modifier = Modifier.padding(padding)
                )

                else -> RacesList(state, actions, Modifier.fillMaxSize().padding(padding))
            }
        }
    }
}

@Composable
private fun RacesList(state: RacesUiState, actions: RacesActions, modifier: Modifier = Modifier) {
    var showPossible by rememberSaveable { mutableStateOf(state.showPossible) }
    val listState = rememberLazyListState()
    ScrollToTopOnReselect(listState)
    LazyColumn(
        state = listState,
        modifier = modifier.testTag(TestTags.RECORDS_LIST),
        contentPadding = listContentPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "records-header", contentType = "header") { SectionHeader(title = stringResource(R.string.races_records_title)) }
        if (state.records.records.isEmpty()) {
            item(key = "records-empty", contentType = "note") { Note(stringResource(R.string.races_records_empty)) }
        }
        items(state.records.records, key = { "pr-${it.distance.key}" }, contentType = { "record" }) { record ->
            RecordRow(record = record, onClick = { actions.onOpenActivity(record.best.activityId) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (state.records.missing.isNotEmpty()) {
            item(key = "records-missing", contentType = "note") {
                val names = state.records.missing.map { stringResource(it.labelRes()) }.joinToString(", ")
                Note(stringResource(R.string.races_records_missing, names))
            }
        }
        item(key = "races-header", contentType = "header") { SectionHeader(title = stringResource(R.string.races_list_title)) }
        if (state.races.isEmpty()) {
            item(key = "races-empty", contentType = "note") { Note(stringResource(R.string.races_list_empty)) }
        }
        // Races and runs the user decided on are always shown; the scorer's near-misses only on request.
        val shown = if (showPossible) state.races else state.races.filter { it.isRace || it.decidedByUser }
        items(shown, key = { "race-${it.activityId}" }, contentType = { "race" }) { race ->
            RaceCard(race = race, actions = actions)
        }
        val possible = state.races.size - state.races.count { it.isRace || it.decidedByUser }
        if (possible > 0) {
            item(key = "possible-toggle", contentType = "toggle") {
                StrideTextButton(
                    text = if (showPossible) {
                        stringResource(R.string.races_hide_possible)
                    } else {
                        pluralStringResource(R.plurals.races_show_possible, possible, possible)
                    },
                    onClick = { showPossible = !showPossible }
                )
            }
        }
        item(key = "attribution", contentType = "note") {
            Note(stringResource(if (state.demo) R.string.run_attribution_demo else R.string.run_attribution_garmin))
        }
    }
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

@Composable
private fun RecordRow(record: PersonalRecordEntry, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val best = record.best
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.runs_open_run), onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StrideArtImage(art = if (record.isNew) StrideArt.Trophy else StrideArt.SportsMedal, size = 40.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = stringResource(record.distance.labelRes()), style = MaterialTheme.typography.titleMedium)
            val how = stringResource(if (best.isRace) R.string.races_record_race else R.string.races_record_segment)
            Text(
                text = stringResource(R.string.races_record_source, best.activityName, Format.shortDate(best.date), how),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            record.improvementSec?.takeIf { it > 0 }?.let { gain ->
                Text(
                    text = stringResource(R.string.races_record_improvement, formatEffortTime(gain)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = formatEffortTime(best.timeSec), style = StatValueTextStyle)
            if (record.isNew) StatusPill(text = stringResource(R.string.races_record_new), color = StrideTheme.colors.positive)
        }
    }
}

@Composable
private fun RaceCard(race: RaceEntry, actions: RacesActions, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    StrideCard(
        modifier = modifier,
        title = race.name,
        subtitle = Format.day(race.date),
        onClick = { actions.onOpenActivity(race.activityId) },
        trailing = if (race.isRace) {
            { StrideArtImage(art = StrideArt.SportsMedal, size = 32.dp) }
        } else {
            null
        }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Metric(Format.distanceWithUnit(race.distanceM, units))
            Metric(formatEffortTime(race.raceTimeSec))
            if (race.vdot > 0) Metric(stringResource(R.string.races_vdot, Format.number(race.vdot, 1)))
        }
        Text(text = verdictText(race), style = MaterialTheme.typography.labelLarge, color = verdictColor(race))
        race.reasons.take(MAX_REASONS).forEach { reason ->
            Text(
                text = stringResource(R.string.races_reason, reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row {
            when {
                race.decidedByUser -> StrideTextButton(text = stringResource(R.string.races_undo), onClick = {
                    actions.onUndo(race.activityId)
                })

                race.isRace -> StrideOutlinedButton(text = stringResource(R.string.races_reject), onClick = {
                    actions.onReject(race.activityId)
                })

                else -> StrideButton(text = stringResource(R.string.races_confirm), onClick = { actions.onConfirm(race.activityId) })
            }
        }
    }
}

@Composable
private fun verdictText(race: RaceEntry): String = when (race.override) {
    RaceVerdict.CONFIRMED -> stringResource(R.string.races_verdict_confirmed)

    RaceVerdict.REJECTED -> stringResource(R.string.races_verdict_rejected)

    null -> stringResource(
        if (race.isRace) R.string.races_verdict_detected else R.string.races_verdict_possible,
        Format.percent(race.score)
    )
}

@Composable
private fun verdictColor(race: RaceEntry) = when {
    race.decidedByUser -> MaterialTheme.colorScheme.onSurface
    race.isRace -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun Metric(text: String, modifier: Modifier = Modifier) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

internal fun RecordDistance.labelRes(): Int = when (this) {
    RecordDistance.M400 -> R.string.races_distance_400m
    RecordDistance.K1 -> R.string.races_distance_1k
    RecordDistance.MILE -> R.string.races_distance_mile
    RecordDistance.K5 -> R.string.races_distance_5k
    RecordDistance.K10 -> R.string.races_distance_10k
    RecordDistance.HALF -> R.string.races_distance_half
    RecordDistance.MARATHON -> R.string.races_distance_marathon
}
