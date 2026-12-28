package org.stride.feature.fitness

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.ProgressOverview
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.insights.dates
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.calendar.CalendarHeatmap
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.pmc.LoadOverview
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.shared.metrics.MetricGroup
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricSpark
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.SeasonPoint
import org.stride.core.shared.metrics.WeekLoadSplit
import org.stride.core.shared.review.WeekReviewModel

/** One hub group: its tiles in catalogue order. */
@Immutable
data class MetricGroupTiles(val group: MetricGroup, val tiles: List<MetricTile>)

@Immutable
data class ProgressHubUiState(
    val isLoading: Boolean = true,
    /** The tiles could not be computed; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /** Every group in hub order with its tiles (none hidden: a metric without data shows its empty tile). */
    val groups: List<MetricGroupTiles> = emptyList(),
    /** The race-estimate tile's distance, for its name. */
    val predictionDistanceM: Double? = null,
    val units: UnitSystem = UnitSystem.METRIC,
    /** Runs are stored but their daily loads are not computed yet (a sync in flight, MVP-024). */
    val isCalculating: Boolean = false,
    /** The Garmin history backfill is still running; older runs are yet to arrive (MVP-024). */
    val importingHistory: Boolean = false,
    /** The hero's chart. */
    val season: List<SeasonPoint> = emptyList(),
    /** Each tile's trend with its normal range. */
    val sparks: Map<MetricId, MetricSpark> = emptyMap(),
    val calendar: CalendarHeatmap? = null,
    /** The main streak: weeks in a row on plan; null when there is nothing to say. */
    val weeksOnPlan: WeeksOnPlan? = null,
    /** Running load beside total load; null without any. */
    val load: LoadOverview? = null,
    val loadWeeks: List<WeekLoadSplit> = emptyList(),
    /** Null until the long runs have been read; the hub does not wait for them. */
    val durability: DurabilityTrend? = null,
    /** This week's review, for its card; null until it is ready. */
    val week: WeekReviewModel? = null,
    /** A check-in rests today or stops training: the hero gives no advice. */
    val resting: Boolean = false
) {
    /** Show the "still importing your history" banner above the groups. */
    val showImportingNote: Boolean get() = importingHistory && !isCalculating && !isLoading && !loadFailed

    /** Every tile by metric. */
    val tiles: Map<MetricId, MetricTile> get() = groups.flatMap { it.tiles }.associateBy { it.id }
}

/** The state of a computed hub, before the parts that arrive later. */
internal fun hubState(overview: ProgressOverview, units: UnitSystem = UnitSystem.METRIC) = ProgressHubUiState(
    isLoading = false,
    groups = groupTiles(overview.metrics.tiles.tiles),
    predictionDistanceM = overview.metrics.predictionDistanceM,
    units = units,
    season = overview.season,
    sparks = overview.sparks,
    calendar = overview.calendar,
    weeksOnPlan = overview.weeksOnPlan,
    load = overview.load,
    loadWeeks = overview.loadWeeks,
    resting = overview.metrics.resting
)

/** The Monday of the week holding [date]. */
internal fun mondayOf(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** The Fitness tab's Progress hub (NAV-020): the engine's metric tiles over the stored rows, grouped. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ProgressHubViewModel @Inject constructor(
    insights: InsightsRepository,
    progress: ProgressRepository,
    reviews: RunReviewRepository,
    prefs: UserPreferences,
    clock: StrideClock
) : ViewModel() {
    private val retryable = Retryable()

    val uiState: StateFlow<ProgressHubUiState> = retryable.flow(onError = { ProgressHubUiState(isLoading = false, loadFailed = true) }) {
        val week = clock.dates().map(::mondayOf).distinctUntilChanged().flatMapLatest(reviews::observeWeekReview)
        combine(
            progress.observeOverview(),
            insights.observeImportProgress(),
            prefs.settings,
            progress.observeDurability().later(),
            week.later()
        ) { overview, import, settings, durability, review ->
            hubState(overview, settings.unitSystem).copy(
                isCalculating = import.hasActivities && !overview.metrics.hasDailyLoads,
                importingHistory = import.backfillInProgress,
                durability = durability,
                week = review
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProgressHubUiState())

    fun retry() = retryable.retry()
}

/** This flow with null first, so what it is combined with does not wait for it. */
private fun <T : Any> Flow<T>.later(): Flow<T?> = map<T, T?> { it }.onStart { emit(null) }

/** The engine's tiles by group, groups in hub order (MetricGroup's), tiles in the engine's order. */
internal fun groupTiles(tiles: List<MetricTile>): List<MetricGroupTiles> =
    MetricGroup.entries.map { g -> MetricGroupTiles(g, tiles.filter { it.group == g }) }.filter { it.tiles.isNotEmpty() }
