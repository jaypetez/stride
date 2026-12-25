package org.stride.feature.activities

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.R as DesignR
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.route.RoutePaceBand
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR

const val ROUTE_MAP_CANVAS_TAG = "route-map-canvas"
const val ROUTE_MAP_PACE_TAG = "route-map-pace"
const val ROUTE_MAP_PLAIN_TAG = "route-map-plain"

/** The route framed with a margin, clear of the back button: the first view and what re-centre returns to. */
private val MapInsets = RouteInsets(side = 40.dp, top = 112.dp, bottom = 40.dp)
private const val MAP_MARKERS = 12

@Composable
fun RouteMapFlow(activityId: Long, modifier: Modifier = Modifier) {
    val viewModel = hiltViewModel<RouteMapViewModel, RouteMapViewModel.Factory>(
        key = "route-map-$activityId",
        creationCallback = { it.create(activityId) }
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    RouteMapScreen(
        state = state,
        onBack = { navigator.goBack() },
        onPaceColours = viewModel::setPaceColours,
        onRetry = viewModel::retry,
        modifier = modifier
    )
}

/**
 * The full-screen route map (MAP-012): the trimmed line, glowing in its pace colours, on Stride's own map with km or
 * mile markers, a labelled key of its bands and a switch to the plain line. The map pans, zooms and rotates (MAP-013); a
 * button re-centres on the route and a compass shows once rotated. Offline, before the tiles are there or without
 * MapLibre the same layers are drawn, still. Every position, band and projection comes from core:science.
 */
@Composable
fun RouteMapScreen(
    state: RouteMapUiState,
    onBack: () -> Unit,
    onPaceColours: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    tiles: Boolean = RouteMapTiles.available
) {
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        val layers = state.layers
        if (layers != null && !state.isLoading && !state.loadFailed) {
            RouteMapPage(state, layers, onBack, onPaceColours, tiles, modifier)
            return@CompositionLocalProvider
        }
        Scaffold(
            modifier = modifier,
            topBar = { StrideTopAppBar(title = state.name ?: stringResource(R.string.route_map_title), onBack = onBack) }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> LoadingState(modifier = Modifier.padding(padding))

                else -> EmptyState(
                    title = stringResource(R.string.route_map_none_title),
                    message = stringResource(R.string.route_map_none_message),
                    modifier = Modifier.padding(padding)
                )
            }
        }
    }
}

@Composable
private fun RouteMapPage(
    state: RouteMapUiState,
    layers: RouteMapLayers,
    onBack: () -> Unit,
    onPaceColours: (Boolean) -> Unit,
    tiles: Boolean,
    modifier: Modifier = Modifier
) {
    val pace = state.paceColours && layers.segments.isNotEmpty()
    val step = layers.markerStep(MAP_MARKERS)
    val shown = remember(layers, step) { layers.withMarkersEvery(step) }
    val description = if (layers.markers.isEmpty()) {
        stringResource(R.string.route_map_description)
    } else {
        pluralStringResource(R.plurals.route_map_description_markers, shown.markers.size, shown.markers.size)
    }
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                RouteView(
                    layers = shown,
                    pace = pace,
                    insets = MapInsets,
                    modifier = Modifier.fillMaxSize().semantics { contentDescription = description },
                    tiles = tiles,
                    controls = true
                )
                Row(
                    modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MapButton(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        label = stringResource(DesignR.string.ds_back),
                        onClick = onBack
                    )
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)) {
                        Text(
                            text = state.name ?: stringResource(R.string.route_map_title),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).semantics { heading() }
                        )
                    }
                }
            }
            RouteMapControls(layers, pace, markersText(step, state.units), onPaceColours)
        }
    }
}

/** Under the map: the pace or plain switch, the key of the bands the line uses, and what the marks are. */
@Composable
private fun RouteMapControls(
    layers: RouteMapLayers,
    pace: Boolean,
    markers: String,
    onPaceColours: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (layers.segments.isEmpty()) {
                Text(text = stringResource(R.string.route_map_no_pace), style = MaterialTheme.typography.bodyMedium, color = muted)
            } else {
                SegmentedSwitch(
                    options = listOf(true, false),
                    selected = pace,
                    onSelect = onPaceColours,
                    label = { stringResource(if (it) R.string.route_map_pace else R.string.route_map_plain) },
                    optionTag = { if (it) ROUTE_MAP_PACE_TAG else ROUTE_MAP_PLAIN_TAG }
                )
                if (pace) BandKey(layers.bands)
            }
            EndsKey(if (layers.markers.isEmpty()) null else markers)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndsKey(markers: String?, modifier: Modifier = Modifier) {
    val start = StrideTheme.colors.positive
    val ink = MaterialTheme.colorScheme.onSurface
    val page = MaterialTheme.colorScheme.surface
    val small = MaterialTheme.typography.bodySmall
    FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        KeyItem(stringResource(R.string.run_route_start)) { drawCircle(start) }
        KeyItem(stringResource(R.string.run_route_finish)) { drawFinish(center, 5.dp.toPx(), page, ink) }
        if (markers != null) Text(text = markers, style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun markersText(step: Int, units: UnitSystem): String = when {
    step > 1 -> stringResource(R.string.route_map_markers_step, step, Format.distanceUnit(units))
    units == UnitSystem.IMPERIAL -> stringResource(R.string.route_map_markers_mi)
    else -> stringResource(R.string.route_map_markers_km)
}

@Composable
private fun KeyItem(text: String, modifier: Modifier = Modifier, mark: DrawScope.() -> Unit) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(13.dp)) { mark() }
        Text(text = text, style = MaterialTheme.typography.bodySmall)
    }
}

@StringRes
internal fun RoutePaceBand.labelRes(): Int = when (this) {
    RoutePaceBand.SLOW -> R.string.route_band_slow
    RoutePaceBand.E -> R.string.route_band_e
    RoutePaceBand.M -> R.string.route_band_m
    RoutePaceBand.T -> R.string.route_band_t
    RoutePaceBand.I -> R.string.route_band_i
    RoutePaceBand.R -> R.string.route_band_r
}
