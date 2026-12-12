package org.stride.feature.activities

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Retryable
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Route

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
    val thumbnails: Map<Long, Route> = emptyMap()
)

/** One month of runs; [month] is formatted for the device locale by the screen. */
@Immutable
data class MonthGroup(val month: YearMonth, val activities: List<ActivityWithMetrics>) {
    val key: String get() = month.toString()
}

@HiltViewModel
class ActivitiesViewModel @Inject constructor(
    activities: ActivityRepository,
    races: RaceRepository,
    prefs: UserPreferences
) : ViewModel() {
    private val retryable = Retryable()

    /** Decoded, trimmed and simplified off the main thread, and only again when a route or the trim changes. */
    private val thumbnails = combine(
        activities.observeRoutePolylines(),
        prefs.settings.map { it.routeTrimM }.distinctUntilChanged()
    ) { lines, trim ->
        buildMap { for ((id, line) in lines) thumbnailRoute(line, trim)?.let { put(id, it) } }
    }.flowOn(Dispatchers.Default)

    val uiState: StateFlow<ActivitiesUiState> = retryable.flow(onError = { ActivitiesUiState(isLoading = false, loadFailed = true) }) {
        combine(activities.observeActivities(), races.observeRaceIds(), prefs.settings, thumbnails) { list, raceIds, settings, routes ->
            ActivitiesUiState(
                isLoading = false,
                months = groupByMonth(list),
                units = settings.unitSystem,
                raceIds = raceIds,
                thumbnails = routes
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivitiesUiState())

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
