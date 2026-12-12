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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.expressions.dsl.asString
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.format
import org.maplibre.compose.expressions.dsl.span
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.AndroidRenderMode
import org.maplibre.compose.map.MapUiOptions
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.DpPadding
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.MultiLineString
import org.maplibre.spatialk.geojson.Point
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.icon.StrideArt
import org.stride.core.designsystem.theme.StrideColors
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.ProjectedRoute
import org.stride.core.science.route.Route
import org.stride.core.science.route.RoutePaceBand
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR

const val ROUTE_MAP_CANVAS_TAG = "route-map-canvas"
const val ROUTE_MAP_PACE_TAG = "route-map-pace"
const val ROUTE_MAP_PLAIN_TAG = "route-map-plain"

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
 * The full-screen route map (MAP-012): the trimmed line on an OpenFreeMap map (pan and zoom) with km or mile
 * markers, the pace-coloured line with a legend of its bands, and a toggle to the plain line. Offline, before the
 * style loads or without MapLibre the same layers are drawn on a plain background. Every position, band and
 * projection comes from core:science ([RouteMapLayers], [Polyline.project]); this file only draws them.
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
        Scaffold(
            modifier = modifier,
            topBar = { StrideTopAppBar(title = state.name ?: stringResource(R.string.route_map_title), onBack = onBack) }
        ) { padding ->
            val layers = state.layers
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> LoadingState(modifier = Modifier.padding(padding))

                layers == null -> EmptyState(
                    title = stringResource(R.string.route_map_none_title),
                    message = stringResource(R.string.route_map_none_message),
                    art = StrideArt.PersonRunning,
                    modifier = Modifier.padding(padding)
                )

                else -> {
                    val pace = state.paceColours && layers.segments.isNotEmpty()
                    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                        RouteMapView(layers, pace, tiles, Modifier.weight(1f).fillMaxWidth())
                        RouteMapControls(layers, pace, state.units, onPaceColours)
                    }
                }
            }
        }
    }
}

/** The map area: tiles when they load, else (and until then) the offline drawing. */
@Composable
private fun RouteMapView(layers: RouteMapLayers, pace: Boolean, tiles: Boolean, modifier: Modifier = Modifier) {
    var mapShown by remember(layers.route) { mutableStateOf(false) }
    var tilesFailed by remember(layers.route) { mutableStateOf(false) }
    val showMap = tiles && !tilesFailed
    val description = if (layers.markers.isEmpty()) {
        stringResource(R.string.route_map_description)
    } else {
        pluralStringResource(R.plurals.route_map_description_markers, layers.markers.size, layers.markers.size)
    }
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = description }
    ) {
        if (showMap) {
            RouteMapTileLayers(
                layers = layers,
                pace = pace,
                onShow = { mapShown = true },
                onFail = {
                    tilesFailed = true
                    mapShown = false
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (!(showMap && mapShown)) {
            RouteMapDrawing(layers, pace, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
        }
        if (showMap && mapShown) OsmAttribution(Modifier.align(Alignment.BottomEnd))
    }
}

/** Engine segment/marker data as GeoJSON: a change of type only. */
private fun RouteMapLayers.bandLines(band: RoutePaceBand): MultiLineString =
    MultiLineString(segments.filter { it.band == band }.map { s -> s.points.map { it.position() } })

private fun RouteMapLayers.markerFeatures() = FeatureCollection(
    markers.map { m -> Feature(Point(m.position.position()), buildJsonObject { put("label", JsonPrimitive(m.label)) }) }
)

@Composable
private fun RouteMapTileLayers(
    layers: RouteMapLayers,
    pace: Boolean,
    onShow: () -> Unit,
    onFail: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val line = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.surface
    val ink = MaterialTheme.colorScheme.onSurface
    val colors = StrideTheme.colors
    val route = layers.route
    val state = rememberMapState(baseStyle = BaseStyle.Uri(RouteMapTiles.styleUrl(dark))) {
        if (pace) {
            for (band in layers.bands) {
                val source = rememberGeoJsonSource(GeoJsonData.Features(layers.bandLines(band)))
                LineLayer(
                    id = "stride-route-pace-${band.id}",
                    source = source,
                    color = const(colors.routeBand(band.id)),
                    width = const(5.dp),
                    cap = const(LineCap.Round),
                    join = const(LineJoin.Round)
                )
            }
        } else {
            val source = rememberGeoJsonSource(GeoJsonData.Features(route.lineGeoJson()))
            LineLayer(
                id = "stride-route-line",
                source = source,
                color = const(line),
                width = const(4.dp),
                cap = const(LineCap.Round),
                join = const(LineJoin.Round)
            )
        }
        val startSource = rememberGeoJsonSource(GeoJsonData.Features(route.start.pointGeoJson()))
        CircleLayer(
            id = "stride-route-start",
            source = startSource,
            color = const(colors.positive),
            radius = const(8.dp),
            strokeColor = const(ring),
            strokeWidth = const(2.dp)
        )
        val finishSource = rememberGeoJsonSource(GeoJsonData.Features(route.finish.pointGeoJson()))
        CircleLayer(
            id = "stride-route-finish",
            source = finishSource,
            color = const(colors.warning),
            radius = const(4.dp),
            strokeColor = const(ring),
            strokeWidth = const(1.dp)
        )
        if (layers.markers.isNotEmpty()) {
            val markerSource = rememberGeoJsonSource(GeoJsonData.Features(layers.markerFeatures()))
            CircleLayer(
                id = "stride-route-markers",
                source = markerSource,
                color = const(ring),
                radius = const(9.dp),
                strokeColor = const(ink),
                strokeWidth = const(1.5.dp)
            )
            SymbolLayer(
                id = "stride-route-marker-labels",
                source = markerSource,
                textField = format(span(feature.get("label").asString())),
                textFont = const(listOf("Noto Sans Bold")),
                textSize = const(11.sp),
                textColor = const(ink),
                textAllowOverlap = const(true),
                textIgnorePlacement = const(true)
            )
        }
    }
    val show by rememberUpdatedState(onShow)
    val fail by rememberUpdatedState(onFail)
    var fitted by remember(state, route) { mutableStateOf(false) }
    LaunchedEffect(state, route) {
        state.fitCameraToBounds(route.bounds.boundingBox(), CameraFit(fitPadding = DpPadding(32.dp, 32.dp, 32.dp, 32.dp)))
        fitted = true
    }
    val load = state.style.loadState
    LaunchedEffect(load, fitted) {
        when {
            load is StyleLoadState.Failed -> fail()
            load == StyleLoadState.Ready && fitted -> show()
        }
    }
    MaplibreMap(
        // The map area's description speaks for it; the map surface itself is decorative.
        modifier = modifier.clearAndSetSemantics {},
        state = state,
        uiOptions = MapUiOptions(MapUiOptions.None) { renderMode = AndroidRenderMode.Texture },
        overlay = {}
    )
}

/**
 * The offline drawing: the plain or pace-coloured line, start and finish, and the markers, each projected by
 * [Polyline.project] into the frame of the trimmed route's bounds (no tiles, no network).
 */
@Composable
private fun RouteMapDrawing(layers: RouteMapLayers, pace: Boolean, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.surface
    val ink = MaterialTheme.colorScheme.onSurface
    val colors = StrideTheme.colors
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = ink, fontSize = 11.sp)
    Canvas(modifier = modifier.testTag(ROUTE_MAP_CANVAS_TAG)) {
        val pad = 32.dp.toPx()
        val route = layers.route
        val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (pace) {
            for (segment in layers.segments) {
                val p = Polyline.project(Route(segment.points, route.bounds), size.width, size.height, pad)
                drawRouteLine(p, colors, segment.band, stroke)
            }
        } else {
            val p = Polyline.project(route, size.width, size.height, pad)
            drawPath(path(p.xs, p.ys), line, style = stroke)
        }
        val ends = Polyline.project(route, size.width, size.height, pad)
        val s = Offset(ends.xs.first(), ends.ys.first())
        val f = Offset(ends.xs.last(), ends.ys.last())
        drawCircle(ring, radius = 10.dp.toPx(), center = s)
        drawCircle(colors.positive, radius = 8.dp.toPx(), center = s)
        drawCircle(ring, radius = 5.dp.toPx(), center = f)
        drawCircle(colors.warning, radius = 4.dp.toPx(), center = f)
        if (layers.markers.isNotEmpty()) {
            val m = Polyline.project(Route(layers.markers.map { it.position }, route.bounds), size.width, size.height, pad)
            layers.markers.forEachIndexed { i, marker ->
                drawMarker(Offset(m.xs[i], m.ys[i]), marker.label, ring, ink, measurer, labelStyle)
            }
        }
    }
}

private fun path(xs: List<Float>, ys: List<Float>) = Path().apply {
    moveTo(xs[0], ys[0])
    for (i in 1 until xs.size) lineTo(xs[i], ys[i])
}

private fun DrawScope.drawRouteLine(p: ProjectedRoute, colors: StrideColors, band: RoutePaceBand, stroke: Stroke) {
    drawPath(path(p.xs, p.ys), colors.routeBand(band.id), style = stroke)
}

private fun DrawScope.drawMarker(at: Offset, label: String, fill: Color, ink: Color, measurer: TextMeasurer, style: TextStyle) {
    val r = 9.dp.toPx()
    drawCircle(ink, radius = r + 1.5.dp.toPx(), center = at)
    drawCircle(fill, radius = r, center = at)
    val text = measurer.measure(label, style)
    drawText(text, topLeft = Offset(at.x - text.size.width / 2f, at.y - text.size.height / 2f))
}

/** Under the map: the pace/plain toggle, the legend of the bands the line uses, and what the markers mark. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteMapControls(
    layers: RouteMapLayers,
    pace: Boolean,
    units: UnitSystem,
    onPaceColours: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = StrideTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (layers.segments.isNotEmpty()) {
            Text(
                text = stringResource(R.string.route_map_colours),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = pace,
                    onClick = { onPaceColours(true) },
                    label = { Text(stringResource(R.string.route_map_pace)) },
                    modifier = Modifier.testTag(ROUTE_MAP_PACE_TAG)
                )
                FilterChip(
                    selected = !pace,
                    onClick = { onPaceColours(false) },
                    label = { Text(stringResource(R.string.route_map_plain)) },
                    modifier = Modifier.testTag(ROUTE_MAP_PLAIN_TAG)
                )
            }
            if (pace) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (band in layers.bands) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Key(colors.routeBand(band.id))
                            Text(stringResource(band.labelRes()), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            Text(
                text = stringResource(R.string.route_map_no_pace),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(colors.positive)
            Text(stringResource(R.string.run_route_start), style = MaterialTheme.typography.bodySmall)
            Key(colors.warning)
            Text(stringResource(R.string.run_route_finish), style = MaterialTheme.typography.bodySmall)
            if (layers.markers.isNotEmpty()) {
                Text(
                    text = stringResource(
                        if (units == UnitSystem.IMPERIAL) R.string.route_map_markers_mi else R.string.route_map_markers_km
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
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
