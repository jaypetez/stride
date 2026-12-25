package org.stride.feature.fitness

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import org.stride.core.data.insights.MetricSpark
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.WeekRoute
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.run.DurabilityDirection
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.science.run.durabilityRunsMissing
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricEmptyReason
import org.stride.core.shared.metrics.MetricGroup
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricTone
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.shared.metrics.metricTone
import org.stride.core.shared.review.WeekReviewModel
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.progress.ProgressTopBar

/** Page side padding: 16 dp on phones, 24 dp from 600 dp up (docs/design/progress.md, Columns). */
internal val PHONE_PADDING = 16.dp
internal val WIDE_PADDING = 24.dp
internal val WIDE_WIDTH = 600.dp

/** Weeks of the calendar on the hub; its page shows all of them. */
private const val HUB_CALENDAR_WEEKS = 16

/** Test tag of the hub's week review card. */
internal const val WEEK_CARD_TAG = "progress.week"

@Composable
fun FitnessRoute(modifier: Modifier = Modifier, viewModel: ProgressHubViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ProgressHubScreen(
        state = state,
        onOpenPage = { navigator.navigate(MetricDetailRoute(it)) },
        onOpenWeek = { navigator.navigate(WeekRoute()) },
        onRetry = viewModel::retry,
        onSelectView = { navigator.navigate(it.route) },
        modifier = modifier
    )
}

/**
 * Progress → Overview, the Progress hub: what your training adds up to today, this week's review, and every metric in
 * four groups, each opening its page ([onOpenPage] gets a `MetricDetailRoute` id), under the tab's view switch.
 */
@Composable
fun ProgressHubScreen(
    state: ProgressHubUiState,
    onOpenPage: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenWeek: () -> Unit = {},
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

                state.isLoading -> SkeletonScreen(
                    modifier = Modifier.padding(padding),
                    label = stringResource(R.string.progress_loading),
                    heroHeight = 360.dp
                )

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
                            .padding(horizontal = side, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        HubContent(state, onOpenPage, onOpenWeek)
                    }
                }
            }
        }
    }
}

@Composable
private fun HubContent(state: ProgressHubUiState, onOpenPage: (String) -> Unit, onOpenWeek: () -> Unit) {
    if (state.showImportingNote) ImportingHistoryNote()
    FitnessHero(tiles = state.tiles, season = state.season, units = state.units, onOpen = { onOpenPage(it.id.wire) })
    WeekCard(state.week, onOpenWeek)
    state.groups.forEach { g ->
        GroupHeading(stringResource(groupTitleRes(g.group)))
        // The calendar says what the streak tile would, and shows the days behind it.
        val calendar = state.calendar.takeIf { g.group == MetricGroup.HISTORY }
        val streaks = state.streaks
        val hasCalendar = calendar != null && streaks != null
        if (calendar != null && streaks != null) {
            CalendarTile(calendar.lastWeeks(HUB_CALENDAR_WEEKS), streaks, state.tiles[MetricId.STREAK], state.units, onOpenPage)
        }
        val shown = g.tiles.filter { it.id !in HERO_METRICS && !(hasCalendar && it.id == MetricId.STREAK) }
        val tiles = shown.map { progressTile(it, state.units, state.predictionDistanceM, state.sparks[it.id]) }
        val extra = when (g.group) {
            MetricGroup.FORM_LOAD -> runningLoadTile(state)
            MetricGroup.PERFORMANCE -> durabilityTile(state.durability)
            else -> null
        }
        ProgressTileGrid(tiles = tiles + listOfNotNull(extra), onOpen = onOpenPage)
    }
}

/** The status word of the load ratio [flag], in the catalogue's words. */
internal fun ratioStatus(flag: AcwrFlag?): Pair<String?, MetricTone> {
    val key = flag?.name?.lowercase()
    return metricStatusWord(MetricId.LOAD_RATIO, key) to metricTone(MetricId.LOAD_RATIO, key)
}

@Composable
private fun runningLoadTile(state: ProgressHubUiState): ProgressTile {
    val name = stringResource(R.string.page_running_load)
    val load = state.load
    if (load == null) {
        val reason = METRIC_EMPTY_TEXT.getValue(MetricEmptyReason.NO_ACTIVITIES)
        val spoken = listOf(name, stringResource(R.string.metric_tile_no_data), reason).joinToString(", ")
        return ProgressTile(MetricDetailRoute.RUNNING_LOAD, name, spoken, empty = reason)
    }
    val (word, tone) = ratioStatus(load.runningRatio?.flag)
    val value = Format.number(load.running7, 0)
    val detail = stringResource(R.string.running_load_of_total, Format.number(load.total7, 0))
    return ProgressTile(
        pageId = MetricDetailRoute.RUNNING_LOAD,
        name = name,
        spoken = listOfNotNull(name, value, word, detail).joinToString(", "),
        value = value,
        status = word,
        tone = tone,
        detail = detail,
        spark = MetricSpark(state.loadWeeks.map { it.running })
    )
}

/** The word for where long-run durability is heading. */
@Composable
internal fun durabilityWord(direction: DurabilityDirection): String = stringResource(
    when (direction) {
        DurabilityDirection.IMPROVING -> R.string.durability_improving
        DurabilityDirection.STEADY -> R.string.durability_steady
        DurabilityDirection.SLIPPING -> R.string.durability_slipping
        DurabilityDirection.NOT_ENOUGH -> R.string.durability_not_enough
    }
)

@Composable
private fun durabilityTile(trend: DurabilityTrend?): ProgressTile {
    val name = stringResource(R.string.page_durability)
    val last = trend?.points?.lastOrNull()
    if (last == null) {
        val why = trend?.text ?: stringResource(R.string.durability_reading)
        return ProgressTile(MetricDetailRoute.DURABILITY, name, listOf(name, why).joinToString(", "), empty = why)
    }
    val value = Format.number(abs(last.lossPct), 1)
    val percent = stringResource(R.string.metric_unit_percent)
    val word = durabilityWord(trend.direction)
    val lastRun = stringResource(if (last.lossPct < 0) R.string.durability_tile_gained else R.string.durability_tile_detail)
    val missing = durabilityRunsMissing(trend.points.size)
    val detail = if (missing > 0) pluralStringResource(R.plurals.durability_missing, missing, lastRun, missing) else lastRun
    return ProgressTile(
        pageId = MetricDetailRoute.DURABILITY,
        name = name,
        spoken = listOf(name, stringResource(R.string.metric_spoken_percent, value), detail, word).joinToString(", "),
        value = value,
        unit = percent,
        status = word,
        tone = if (trend.direction == DurabilityDirection.IMPROVING) MetricTone.ACCENT2 else MetricTone.NEUTRAL,
        detail = detail,
        // Less lost is better, so the line is flipped: up is better.
        spark = MetricSpark(trend.points.map { -it.lossPct })
    )
}

/** This week in one line, opening the week review. */
@Composable
private fun WeekCard(week: WeekReviewModel?, onOpen: () -> Unit) {
    StrideCard(modifier = Modifier.testTag(WEEK_CARD_TAG), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = stringResource(R.string.week_card_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = week?.headline ?: stringResource(R.string.week_card_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** A group or section heading: a heading for assistive tech. */
@Composable
internal fun GroupHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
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
