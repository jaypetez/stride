package org.stride.feature.activities

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Dispatcher
import org.stride.core.common.Retryable
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Route
import org.stride.core.shared.runs.PlannedSessionLink
import org.stride.core.shared.runs.RunPlanLinks

@Immutable
data class ActivitiesUiState(
    val isLoading: Boolean = true,
    /** Newest month first; activities newest first within a month. */
    val months: List<MonthGroup> = emptyList(),
    val units: UnitSystem = UnitSystem.METRIC,
    /** Runs that were races after the user's verdicts (RACE-016): they get a medal badge. */
    val raceIds: Set<Long> = emptySet(),
    /** The runs could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /** Runs-list route thumbnails by activity id (MAP-012), trimmed and simplified by core; GPS runs only. */
    val thumbnails: Map<Long, Route> = emptyMap(),
    /** The planned session each run was matched to, by activity id. */
    val sessions: Map<Long, PlannedSessionLink> = emptyMap(),
    /** The filters worth showing for what is stored; fewer than two means none are needed. */
    val filters: List<RunsFilter> = emptyList(),
    val filter: RunsFilter = RunsFilter.All
)

/** What the list shows. [key] is stable: it ends the filter's test tag. */
@Immutable
sealed interface RunsFilter {
    val key: String

    data object All : RunsFilter {
        override val key = "all"
    }

    data object Runs : RunsFilter {
        override val key = "runs"
    }

    data object Races : RunsFilter {
        override val key = "races"
    }

    /** One sport other than running. */
    data class Sport(val sport: SportType) : RunsFilter {
        override val key = sport.name.lowercase()
    }
}

/** All, runs, races and each other sport, but only those that would change the list. */
internal fun runsFilters(activities: List<ActivityWithMetrics>, raceIds: Set<Long>): List<RunsFilter> {
    val others = activities.map { it.activity.sport }.filter { !it.isRun }.distinct().sorted()
    val hasRuns = activities.any { it.activity.sport.isRun }
    return buildList {
        add(RunsFilter.All)
        if (hasRuns && others.isNotEmpty()) add(RunsFilter.Runs)
        if (activities.any { it.activity.id in raceIds }) add(RunsFilter.Races)
        if (hasRuns || others.size > 1) others.forEach { add(RunsFilter.Sport(it)) }
    }
}

internal fun RunsFilter.matches(item: ActivityWithMetrics, raceIds: Set<Long>): Boolean = when (this) {
    RunsFilter.All -> true
    RunsFilter.Runs -> item.activity.sport.isRun
    RunsFilter.Races -> item.activity.id in raceIds
    is RunsFilter.Sport -> item.activity.sport == sport
}

/** A month's totals over its runs; over everything it holds when there is no run among it ([ofRuns] is false). */
@Immutable
data class MonthTotals(val count: Int, val distanceM: Double, val timeSec: Double, val ofRuns: Boolean)

internal fun monthTotals(activities: List<ActivityWithMetrics>): MonthTotals {
    val runs = activities.filter { it.activity.sport.isRun }
    val counted = runs.ifEmpty { activities }
    return MonthTotals(
        count = counted.size,
        distanceM = counted.sumOf { it.activity.distanceM },
        timeSec = counted.sumOf { it.activity.movingTimeSec ?: it.activity.durationSec },
        ofRuns = runs.isNotEmpty()
    )
}

/** One month of runs; [month] is formatted for the device locale by the screen. */
@Immutable
data class MonthGroup(val month: YearMonth, val activities: List<ActivityWithMetrics>) {
    val key: String get() = month.toString()

    /** Worked out once with the group, off the main thread. */
    val totals: MonthTotals = monthTotals(activities)
}

@HiltViewModel
class ActivitiesViewModel @Inject constructor(
    activities: ActivityRepository,
    races: RaceRepository,
    plans: PlanRepository,
    progress: PlanProgressRepository,
    prefs: UserPreferences,
    @Dispatcher(StrideDispatchers.Default) dispatcher: CoroutineDispatcher
) : ViewModel() {
    private val retryable = Retryable()
    private val filter = MutableStateFlow<RunsFilter>(RunsFilter.All)

    /** Decoded, trimmed and simplified off the main thread, and only again when a route or the trim changes. */
    private val thumbnails = combine(
        activities.observeRoutePolylines(),
        prefs.settings.map { it.routeTrimM }.distinctUntilChanged()
    ) { lines, trim ->
        buildMap { for ((id, line) in lines) thumbnailRoute(line, trim)?.let { put(id, it) } }
    }

    private val sessions = combine(plans.stored, progress.progress) { stored, done ->
        done?.entries.orEmpty().mapNotNull { it.activityId?.toLongOrNull() }
            .mapNotNull { id -> RunPlanLinks.sessionOf(id, stored?.plan, done)?.let { id to it } }
            .toMap()
    }

    private val stored = combine(
        activities.observeActivities(),
        races.observeRaceIds(),
        prefs.settings,
        thumbnails,
        sessions
    ) { list, raceIds, settings, routes, links ->
        list to ActivitiesUiState(
            isLoading = false,
            units = settings.unitSystem,
            raceIds = raceIds,
            thumbnails = routes,
            sessions = links,
            filters = runsFilters(list, raceIds)
        )
    }

    val uiState: StateFlow<ActivitiesUiState> = retryable.flow(onError = { ActivitiesUiState(isLoading = false, loadFailed = true) }) {
        combine(stored, filter) { (list, state), wanted ->
            // A filter whose last activity was deleted, or whose race was rejected, falls back to everything.
            val shown = wanted.takeIf { it in state.filters } ?: RunsFilter.All
            state.copy(months = groupByMonth(list.filter { shown.matches(it, state.raceIds) }), filter = shown)
        }
    }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivitiesUiState())

    fun show(filter: RunsFilter) {
        this.filter.value = filter
    }

    fun retry() = retryable.retry()
}

/** Groups by the month the activity happened in (its own time zone), newest first. */
internal fun groupByMonth(activities: List<ActivityWithMetrics>): List<MonthGroup> = activities
    .sortedByDescending { it.activity.startEpochSec }
    .groupBy { a ->
        val zone = a.activity.timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        YearMonth.from(Instant.ofEpochSecond(a.activity.startEpochSec).atZone(zone))
    }
    .map { (month, list) -> MonthGroup(month, list) }
