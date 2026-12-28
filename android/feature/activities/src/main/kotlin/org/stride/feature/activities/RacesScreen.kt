package org.stride.feature.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.StatItem
import org.stride.core.designsystem.component.StatRow
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.shrinkToFit
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.model.PersonalRecordEntry
import org.stride.core.model.RaceEntry
import org.stride.core.model.RaceVerdict
import org.stride.core.model.RecordDistance
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.ProgressView
import org.stride.core.science.race.formatEffortTime
import org.stride.core.shared.races.MAX_REASONS
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.listContentPadding
import org.stride.core.ui.progress.ProgressTopBar

const val RECORDS_CONFIRM_TAG = "progress.records.confirm"
const val RECORDS_CONFIRM_YES_TAG = "progress.records.confirm.yes"
const val RECORDS_CONFIRM_NO_TAG = "progress.records.confirm.no"
const val RECORDS_REJECTED_TAG = "progress.records.rejected"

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
 * Progress → Records (RACE-016, NAV-021, RVP-042): the runs that may have been races, one question at a time; the newest
 * record and the others as badges; then every race. The scorer only proposes: the user's answer always wins.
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
                    icon = StrideIcon.Trophy.vector,
                    modifier = Modifier.padding(padding)
                )

                else -> RecordsList(state, actions, Modifier.fillMaxSize().padding(padding))
            }
        }
    }
}

@Composable
private fun RecordsList(state: RacesUiState, actions: RacesActions, modifier: Modifier = Modifier) {
    var showRejected by rememberSaveable { mutableStateOf(state.showRejected) }
    val listState = rememberLazyListState()
    ScrollToTopOnReselect(listState)
    // Badges sit side by side while their figures fit; large text gets a row each.
    val columns = if (LocalDensity.current.fontScale >= LARGE_TEXT) 1 else 2
    val latest = state.latest
    LazyColumn(
        state = listState,
        modifier = modifier.testTag(TestTags.RECORDS_LIST),
        contentPadding = listContentPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        state.toConfirm.firstOrNull()?.let { race ->
            item(key = "confirm-header", contentType = "header") {
                SectionHeader(
                    title = stringResource(R.string.races_confirm_title),
                    action = { CountBadge(state.toConfirm.size) }
                )
            }
            item(key = "confirm", contentType = "confirm") { ConfirmCard(race, actions) }
        }
        item(key = "records-header", contentType = "header") { SectionHeader(title = stringResource(R.string.races_records_title)) }
        if (latest == null) {
            item(key = "records-empty", contentType = "note") { Note(stringResource(R.string.races_records_empty)) }
        } else {
            item(key = "record-latest", contentType = "latest") { LatestRecord(latest, state.day(latest), actions.onOpenActivity) }
            items(
                state.records.records.filter { it !== latest }.chunked(columns),
                key = { row -> "pr-${row.first().distance.key}" },
                contentType = { "record" }
            ) { row -> RecordBadges(row, state::day, columns, actions.onOpenActivity) }
        }
        if (state.records.missing.isNotEmpty()) {
            item(key = "records-missing", contentType = "note") {
                val names = state.records.missing.map { stringResource(it.labelRes()) }.joinToString(", ")
                Note(stringResource(R.string.races_records_missing, names))
            }
        }
        item(key = "races-header", contentType = "header") { SectionHeader(title = stringResource(R.string.races_list_title)) }
        if (state.history.isEmpty()) {
            item(key = "races-empty", contentType = "note") { Note(stringResource(R.string.races_list_empty)) }
        }
        items(state.history, key = { "race-${it.activityId}" }, contentType = { "race" }) { RaceCard(it, actions) }
        if (state.rejected.isNotEmpty()) {
            item(key = "rejected-toggle", contentType = "toggle") {
                StrideTextButton(
                    text = if (showRejected) {
                        stringResource(R.string.races_hide_rejected)
                    } else {
                        pluralStringResource(R.plurals.races_show_rejected, state.rejected.size, state.rejected.size)
                    },
                    onClick = { showRejected = !showRejected },
                    modifier = Modifier.testTag(RECORDS_REJECTED_TAG)
                )
            }
            if (showRejected) {
                items(state.rejected, key = { "race-${it.activityId}" }, contentType = { "race" }) { RaceCard(it, actions) }
            }
        }
        item(key = "attribution", contentType = "note") {
            Note(stringResource(if (state.demo) R.string.run_attribution_demo else R.string.run_attribution_garmin))
        }
    }
}

/** From this font scale on, things side by side go under each other. */
internal const val LARGE_TEXT = 1.3f

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

/** How many questions wait. */
@Composable
private fun CountBadge(count: Int, modifier: Modifier = Modifier) {
    val spoken = pluralStringResource(R.plurals.races_confirm_count, count, count)
    Text(
        text = count.toString(),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier
            .clearAndSetSemantics { contentDescription = spoken }
            .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
            .padding(horizontal = 10.dp, vertical = 2.dp)
    )
}

/** "Was this a race?" about one run; answering brings the next one. */
@Composable
private fun ConfirmCard(race: RaceEntry, actions: RacesActions, modifier: Modifier = Modifier) {
    val haptics = rememberStrideHaptics()
    StrideCard(
        modifier = modifier.testTag(RECORDS_CONFIRM_TAG),
        title = race.name,
        subtitle = Format.day(race.date),
        onClick = { actions.onOpenActivity(race.activityId) }
    ) {
        StatRow(raceStats(race))
        race.reasons.take(MAX_REASONS).forEach { reason ->
            Text(
                text = stringResource(R.string.races_reason, reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val large = LocalDensity.current.fontScale >= LARGE_TEXT
        val yes: @Composable (Modifier) -> Unit = {
            StrideButton(
                text = stringResource(R.string.races_confirm),
                onClick = {
                    haptics.confirm()
                    actions.onConfirm(race.activityId)
                },
                modifier = it.testTag(RECORDS_CONFIRM_YES_TAG)
            )
        }
        val no: @Composable (Modifier) -> Unit = {
            StrideOutlinedButton(
                text = stringResource(R.string.races_reject),
                onClick = {
                    haptics.tick()
                    actions.onReject(race.activityId)
                },
                modifier = it.testTag(RECORDS_CONFIRM_NO_TAG)
            )
        }
        if (large) {
            yes(Modifier.fillMaxWidth())
            no(Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                yes(Modifier.weight(1f))
                no(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun raceStats(race: RaceEntry): List<StatItem> {
    val units = LocalUnitSystem.current
    return listOfNotNull(
        StatItem(stringResource(R.string.run_distance), Format.distance(race.distanceM, units), Format.distanceUnit(units)),
        StatItem(stringResource(R.string.run_time), formatEffortTime(race.raceTimeSec)),
        if (race.vdot > 0) StatItem(stringResource(R.string.races_vdot), Format.number(race.vdot, 1)) else null
    )
}

/** The record set last, as the page's hero. */
@Composable
private fun LatestRecord(record: PersonalRecordEntry, day: String, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) {
    val best = record.best
    StrideHero(
        modifier = modifier,
        tag = stringResource(if (record.isNew) R.string.races_record_new else R.string.races_record_latest),
        title = stringResource(record.distance.labelRes()),
        supporting = recordSource(record, day),
        onClick = { onOpen(best.activityId) },
        trailing = { Icon(imageVector = StrideIcon.Trophy.vector, contentDescription = null, modifier = Modifier.size(32.dp)) },
        number = { HeroNumber(value = formatEffortTime(best.timeSec), size = HeroNumberSize.Display) },
        content = {
            record.improvementSec?.takeIf { it > 0 }?.let { gain ->
                Text(
                    text = stringResource(R.string.races_record_improvement, formatEffortTime(gain)),
                    style = MaterialTheme.typography.titleSmall
                )
            }
        }
    )
}

@Composable
private fun recordSource(record: PersonalRecordEntry, day: String): String {
    val how = stringResource(if (record.best.isRace) R.string.races_record_race else R.string.races_record_segment)
    return stringResource(R.string.races_record_source, record.best.activityName, day, how)
}

@Composable
private fun RecordBadges(
    row: List<PersonalRecordEntry>,
    day: (PersonalRecordEntry) -> String,
    columns: Int,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.forEach { record -> RecordBadge(record, day(record), { onOpen(record.best.activityId) }, Modifier.weight(1f)) }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** One distance and its best time. */
@Composable
private fun RecordBadge(record: PersonalRecordEntry, day: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.runs_open_run), onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                imageVector = StrideIcon.Medal.vector,
                contentDescription = null,
                tint = StrideTheme.colors.positive,
                modifier = Modifier.size(20.dp)
            )
            Text(text = stringResource(record.distance.labelRes()), style = MaterialTheme.typography.titleSmall)
        }
        Text(
            text = formatEffortTime(record.best.timeSec),
            style = StrideTheme.numerals.metric,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.shrinkToFit()
        )
        Text(text = day, style = MaterialTheme.typography.bodySmall, color = muted)
        // The same height with and without the tag, so two badges side by side stay level.
        Box(modifier = Modifier.heightIn(min = 26.dp), contentAlignment = Alignment.CenterStart) {
            if (record.isNew) {
                LeanTag(stringResource(R.string.races_record_new))
            } else {
                Text(
                    text = stringResource(if (record.best.isRace) R.string.races_record_race else R.string.races_record_segment),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted
                )
            }
        }
    }
}

/** One race of the history, or a run the user said was none; either answer can be taken back. */
@Composable
private fun RaceCard(race: RaceEntry, actions: RacesActions, modifier: Modifier = Modifier) {
    StrideCard(
        modifier = modifier,
        title = race.name,
        subtitle = Format.dayWithYear(LocalDate.parse(race.date)),
        onClick = { actions.onOpenActivity(race.activityId) },
        trailing = if (race.isRace) {
            { LeanTag(stringResource(R.string.runs_race_badge)) }
        } else {
            null
        }
    ) {
        StatRow(raceStats(race))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = verdictText(race),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (race.decidedByUser) {
                StrideTextButton(text = stringResource(R.string.races_undo), onClick = { actions.onUndo(race.activityId) })
            } else {
                StrideTextButton(text = stringResource(R.string.races_reject), onClick = { actions.onReject(race.activityId) })
            }
        }
    }
}

@Composable
private fun verdictText(race: RaceEntry): String = when (race.override) {
    RaceVerdict.CONFIRMED -> stringResource(R.string.races_verdict_confirmed)
    RaceVerdict.REJECTED -> stringResource(R.string.races_verdict_rejected)
    null -> stringResource(R.string.races_verdict_detected, Format.percent(race.score))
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
