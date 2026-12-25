package org.stride.feature.activities

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Dispatcher
import org.stride.core.common.Retryable
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityRoute
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.Route
import org.stride.core.science.route.RoutePaceBand
import org.stride.core.science.route.RoutePaceSegment
import org.stride.core.science.route.RouteSplitMarker
import org.stride.core.science.route.RouteSplitUnit
import org.stride.core.science.route.RouteTracks
import org.stride.core.science.vdot.danielsPaces

/**
 * What the full-screen route map draws (MAP-012), all from core:science: the line with the privacy trim
 * (MAP-003) applied, its pace-band segments and whole km (or mile) markers (MAP-002) on the same trimmed part.
 * The screen only maps these to layers or a Canvas.
 */
@Immutable
data class RouteMapLayers(
    /** The trimmed line; its bounds frame the map. */
    val route: Route,
    /** The trimmed line cut into pace bands; empty without timing, distance or a VDOT. */
    val segments: List<RoutePaceSegment> = emptyList(),
    /** Whole-unit markers on the trimmed line; empty without timing and distance. */
    val markers: List<RouteSplitMarker> = emptyList()
) {
    /** The bands the line uses, slow to fast: the legend. */
    val bands: List<RoutePaceBand> get() = RoutePaceBand.entries.filter { band -> segments.any { it.band == band } }
}

/** Steps between shown markers: numbers a runner counts in. */
private val MARKER_STEPS = listOf(1, 2, 5, 10, 20, 50, 100)

/** Every how many km (or miles) a marker is shown so that at most [max] are: a long run's would cover its line. */
internal fun RouteMapLayers.markerStep(max: Int): Int = MARKER_STEPS.firstOrNull { markers.size / it <= max } ?: MARKER_STEPS.last()

internal fun RouteMapLayers.withMarkersEvery(step: Int): RouteMapLayers =
    if (step == 1) this else copy(markers = markers.filter { it.n % step == 0 })

@Immutable
data class RouteMapUiState(
    val isLoading: Boolean = true,
    /** The run's name for the top bar; null until loaded or when the run is gone. */
    val name: String? = null,
    /** Null once loaded: no GPS route, or the trim leaves nothing. */
    val layers: RouteMapLayers? = null,
    val units: UnitSystem = UnitSystem.METRIC,
    /** Pace colours (true) or the plain line (false); only offered when there are segments. */
    val paceColours: Boolean = true,
    val loadFailed: Boolean = false
)

/**
 * The layers for a stored route: decode, trim, then markers and pace segments on the trimmed track
 * ([RouteTracks.trimRouteTrack], [RouteTracks.trimmedRouteSplitMarkers]). Null when the trim leaves no line.
 * Markers need the stored distance and time; pace colours also need a [vdot].
 */
internal fun routeMapLayers(stored: ActivityRoute, trimM: Int?, units: UnitSystem, vdot: Double?): RouteMapLayers? {
    val full = Polyline.route(stored.polyline) ?: return null
    val metres = Polyline.routeTrimSetting(trimM).toDouble()
    val route = Polyline.trimmedRoute(full, metres) ?: return null
    val track = RouteTracks.routeTrackOf(full.points, stored.distanceM?.toList(), stored.timeSec?.toList())
        ?: return RouteMapLayers(route)
    val unit = if (units == UnitSystem.IMPERIAL) RouteSplitUnit.MI else RouteSplitUnit.KM
    val segments = vdot?.let { v ->
        RouteTracks.trimRouteTrack(track, metres)?.let { RouteTracks.routePaceSegments(it, danielsPaces(v)) }
    }.orEmpty()
    return RouteMapLayers(route, segments, RouteTracks.trimmedRouteSplitMarkers(track, unit, metres))
}

/**
 * The resolved current VDOT (Fitness's, PLAN-004) for the pace bands. Starts empty so the line shows at once; if it
 * cannot be worked out the route stays plain instead of failing.
 */
internal fun InsightsRepository.paceBandVdot(): Flow<Double?> = observeFitness()
    .map { it.currentVdot }
    .onStart { emit(null) }
    .catch { emit(null) }
    .distinctUntilChanged()

@HiltViewModel(assistedFactory = RouteMapViewModel.Factory::class)
class RouteMapViewModel @AssistedInject constructor(
    @Assisted val activityId: Long,
    activities: ActivityRepository,
    insights: InsightsRepository,
    prefs: UserPreferences,
    @Dispatcher(StrideDispatchers.Default) dispatcher: CoroutineDispatcher
) : ViewModel() {
    private val retryable = Retryable()
    private val paceColours = MutableStateFlow(true)

    val uiState: StateFlow<RouteMapUiState> = retryable.flow(onError = { RouteMapUiState(isLoading = false, loadFailed = true) }) {
        combine(activities.observeDetail(activityId), prefs.settings, insights.paceBandVdot(), paceColours) { detail, settings, v, pace ->
            RouteMapUiState(
                isLoading = false,
                name = detail?.activity?.name,
                layers = detail?.route?.let {
                    routeMapLayers(routeWithTimes(it, detail.streams), settings.routeTrimM, settings.unitSystem, v)
                },
                units = settings.unitSystem,
                paceColours = pace
            )
        }
    }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RouteMapUiState())

    fun setPaceColours(on: Boolean) {
        paceColours.value = on
    }

    fun retry() = retryable.retry()

    @AssistedFactory
    interface Factory {
        fun create(activityId: Long): RouteMapViewModel
    }
}
