package org.stride.feature.activities

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.zoneShares
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityDetail
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Route
import org.stride.core.science.route.RouteSplitUnit
import org.stride.core.science.route.RouteTracks
import org.stride.core.science.run.RunLap
import org.stride.core.science.run.runSplits
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.runs.RunDetailModel

@Immutable
data class ActivityDetailUiState(
    val isLoading: Boolean = true,
    /** Null once loaded means the activity no longer exists. */
    val detail: ActivityDetail? = null,
    /** The engine's words for the run: planned session, steps, splits, fade and how it felt. */
    val model: RunDetailModel? = null,
    val charts: StreamCharts? = null,
    /** Share of HR-zone time (0..1) per zone 1..5; empty without heart rate. */
    val zoneShares: List<Double> = emptyList(),
    val units: UnitSystem = UnitSystem.METRIC,
    /** The run could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /**
     * The run's GPS route with its pace colours and km marks; null for a run without GPS. The "Hide start and finish"
     * setting (MAP-003) is applied here, so the page draws the trimmed line and a run shorter than twice the trim has none.
     */
    val layers: RouteMapLayers? = null,
    /** Where the runner was at each point of [charts], on the trimmed line; null off it, empty when unknown. */
    val positions: List<LatLng?> = emptyList(),
    val splits: List<SplitView> = emptyList(),
    /** A race, after the user's verdicts. */
    val isRace: Boolean = false
) {
    val route: Route? get() = layers?.route
}

@HiltViewModel(assistedFactory = ActivityDetailViewModel.Factory::class)
class ActivityDetailViewModel @AssistedInject constructor(
    @Assisted val activityId: Long,
    activities: ActivityRepository,
    review: RunReviewRepository,
    races: RaceRepository,
    insights: InsightsRepository,
    private val feels: RunFeelRepository,
    prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) dispatcher: CoroutineDispatcher
) : ViewModel() {
    private val retryable = Retryable()

    /** The stored run and its reduced streams: hours of samples become a few hundred points once, not on every change. */
    private class Stored(val detail: ActivityDetail?) {
        val charts = detail?.streams?.let(::streamCharts)
        val route = detail?.route?.let { routeWithTimes(it, detail.streams) }
    }

    /** Everything here is worked out on [dispatcher], so a long run never holds up a frame. */
    val uiState: StateFlow<ActivityDetailUiState> = retryable.flow(onError = {
        ActivityDetailUiState(isLoading = false, loadFailed = true)
    }) {
        combine(
            activities.observeDetail(activityId).map(::Stored),
            review.observeRunDetail(activityId),
            races.observeRaceIds(),
            prefs.settings,
            insights.paceBandVdot()
        ) { stored, model, raceIds, settings, vdot ->
            ActivityDetailUiState(
                isLoading = false,
                detail = stored.detail,
                model = model,
                charts = stored.charts,
                zoneShares = stored.detail?.metrics?.hrZoneSeconds?.let(::zoneShares).orEmpty(),
                units = settings.unitSystem,
                layers = stored.route?.let { routeMapLayers(it, settings.routeTrimM, settings.unitSystem, vdot) },
                positions = stored.route?.let { route ->
                    stored.charts?.let { routePositions(route, settings.routeTrimM, it.timeSec) }
                }.orEmpty(),
                splits = splitViews(stored.detail, model, settings.unitSystem, vdot, TimeZone.of(clock.zone().id)),
                isRace = activityId in raceIds
            )
        }
    }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivityDetailUiState())

    fun retry() = retryable.retry()

    /** Keeps how the run felt; nothing entered removes it. The note stays on the phone. */
    fun saveFeel(effort: Int?, note: String?) {
        viewModelScope.launch { feels.save(activityId, effort, note) }
    }

    @AssistedFactory
    interface Factory {
        fun create(activityId: Long): ActivityDetailViewModel
    }
}

/** The engine's splits with the pace band of each: the same bands as the route's colours. */
internal fun splitViews(
    detail: ActivityDetail?,
    model: RunDetailModel?,
    units: UnitSystem,
    vdot: Double?,
    zone: TimeZone
): List<SplitView> {
    val rows = model?.splits.orEmpty()
    if (detail == null || vdot == null || rows.isEmpty()) return rows.map { SplitView(it) }
    val limits = RouteTracks.routePaceBandLimits(danielsPaces(vdot))
    val run = detail.activity.toScience(detail.streams, zone)
    val laps = detail.laps.map { RunLap(it.startOffsetSec, it.durationSec, it.distanceM, it.avgHr) }
    val splits = runSplits(run, laps, if (units == UnitSystem.IMPERIAL) RouteSplitUnit.MI.metres else RouteSplitUnit.KM.metres)
    return rows.mapIndexed { i, row ->
        SplitView(row, splits.getOrNull(i)?.let { RouteTracks.routePaceBand(it.paceSecPerKm, limits) })
    }
}
