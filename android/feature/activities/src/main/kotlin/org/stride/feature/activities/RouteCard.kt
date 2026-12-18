package org.stride.feature.activities

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.map.AndroidRenderMode
import org.maplibre.compose.map.MapUiOptions
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.DpPadding
import org.maplibre.nativeffi.loadNativeLibrary
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.Route
import org.stride.core.science.route.RouteBounds

const val ROUTE_CANVAS_TAG = "route-canvas"
const val ROUTE_ATTRIBUTION_TAG = "route-attribution"
const val ROUTE_EXPAND_TAG = "route-expand"

/**
 * Tiles for the route map (MAP-011): OpenFreeMap's public, keyless vector styles, the same as web's
 * `RouteMapGl` (dark on Night track, positron on light). Their data is OpenStreetMap's, so a shown map
 * always carries the "© OpenStreetMap contributors" credit.
 */
object RouteMapTiles {
    const val DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"
    const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/positron"

    fun styleUrl(dark: Boolean): String = if (dark) DARK_STYLE else LIGHT_STYLE

    /**
     * Whether MapLibre Native loads here. False on the JVM (Robolectric tests, so they never start a map
     * or touch the network) and on a device whose ABI it does not ship for; the card then stays offline.
     */
    val available: Boolean by lazy { runCatching { loadNativeLibrary() }.isSuccess }
}

/**
 * The inline card's map: still (no pan, zoom or rotate, so the page scrolls over it and a tap opens the
 * full-screen map), on a TextureView so the card's rounded clip applies and it scrolls with the page.
 */
internal val RouteCardUiOptions: MapUiOptions = MapUiOptions(MapUiOptions.None) { renderMode = AndroidRenderMode.Texture }

/*
 * Engine route -> GeoJSON for MapLibre: a change of type only. The points, start, finish and bounds all
 * come from core's Route (decoded, cleaned and bounded in core:science); nothing is computed here.
 */
internal fun Route.lineGeoJson(): LineString = LineString(points.map { it.position() })

internal fun LatLng.pointGeoJson(): Point = Point(position())

internal fun RouteBounds.boundingBox(): BoundingBox = BoundingBox(west = west, south = south, east = east, north = north)

internal fun LatLng.position(): Position = Position(longitude = lng, latitude = lat)

/**
 * The run's route (RACE-006, MAP-011). With [tiles] (MapLibre available) it is drawn on an OpenFreeMap
 * map, fitted to the route's bounds, with start and finish marked and the OpenStreetMap credit shown.
 * Until the map's style has loaded, offline, or when the style fails, the route is drawn on a plain
 * background from core's projected points instead: no tiles, no network, no error. Callers show this
 * card only when the activity has a GPS route; no route means no card.
 */
@Composable
fun RouteCard(route: Route, modifier: Modifier = Modifier, tiles: Boolean = RouteMapTiles.available, onExpand: (() -> Unit)? = null) {
    var mapShown by remember(route) { mutableStateOf(false) }
    var tilesFailed by remember(route) { mutableStateOf(false) }
    val showMap = tiles && !tilesFailed
    val start = StrideTheme.colors.positive
    val finish = StrideTheme.colors.warning
    val description = stringResource(R.string.run_route_description)
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.run_route),
        subtitle = stringResource(if (showMap && mapShown) R.string.run_route_subtitle_map else R.string.run_route_subtitle)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                // Expandable, the tap target below carries the description with its action.
                .then(if (onExpand == null) Modifier.semantics { contentDescription = description } else Modifier)
        ) {
            if (showMap) {
                RouteTileMap(
                    route = route,
                    onShow = { mapShown = true },
                    onFail = {
                        tilesFailed = true
                        mapShown = false
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            // Drawn over the map until it is ready, so loading never shows a blank (or world-wide) frame.
            if (!(showMap && mapShown)) RouteDrawing(route, Modifier.fillMaxSize(), coverMap = showMap)
            if (showMap && mapShown) OsmAttribution(Modifier.align(Alignment.BottomEnd))
            // Over the map (which takes no gestures here): a tap anywhere on it opens the full-screen map (MAP-012).
            if (onExpand != null) {
                val action = stringResource(R.string.run_route_open_map_action)
                Box(
                    Modifier
                        .matchParentSize()
                        .clickable(onClickLabel = action, role = Role.Button, onClick = onExpand)
                        .semantics { contentDescription = description }
                        .testTag(ROUTE_EXPAND_TAG)
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(start)
            Text(stringResource(R.string.run_route_start), style = MaterialTheme.typography.bodySmall)
            Key(finish)
            Text(stringResource(R.string.run_route_finish), style = MaterialTheme.typography.bodySmall)
            if (onExpand != null) {
                Spacer(Modifier.weight(1f))
                StrideTextButton(text = stringResource(R.string.run_route_open_map), onClick = onExpand)
            }
        }
    }
}

/** The tiled map: the route line in the brand cyan and the start/finish dots, all as MapLibre layers. */
@Composable
private fun RouteTileMap(route: Route, onShow: () -> Unit, onFail: () -> Unit, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val line = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.surface
    val start = StrideTheme.colors.positive
    val finish = StrideTheme.colors.warning
    val state = rememberMapState(baseStyle = BaseStyle.Uri(RouteMapTiles.styleUrl(dark))) {
        val lineSource = rememberGeoJsonSource(GeoJsonData.Features(route.lineGeoJson()))
        LineLayer(
            id = "stride-route-line",
            source = lineSource,
            color = const(line),
            width = const(4.dp),
            cap = const(LineCap.Round),
            join = const(LineJoin.Round)
        )
        // On a loop the ends coincide: the larger start dot stays visible as a ring around the finish dot.
        val startSource = rememberGeoJsonSource(GeoJsonData.Features(route.start.pointGeoJson()))
        CircleLayer(
            id = "stride-route-start",
            source = startSource,
            color = const(start),
            radius = const(7.dp),
            strokeColor = const(ring),
            strokeWidth = const(2.dp)
        )
        val finishSource = rememberGeoJsonSource(GeoJsonData.Features(route.finish.pointGeoJson()))
        CircleLayer(
            id = "stride-route-finish",
            source = finishSource,
            color = const(finish),
            radius = const(3.5.dp),
            strokeColor = const(ring),
            strokeWidth = const(1.dp)
        )
    }
    val show by rememberUpdatedState(onShow)
    val fail by rememberUpdatedState(onFail)
    var fitted by remember(state, route) { mutableStateOf(false) }
    LaunchedEffect(state, route) {
        state.fitCameraToBounds(route.bounds.boundingBox(), CameraFit(fitPadding = DpPadding(24.dp, 24.dp, 24.dp, 24.dp)))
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
        // The card's own description speaks for the map; the map surface itself is decorative.
        modifier = modifier.clearAndSetSemantics {},
        state = state,
        // A static preview inside a scrolling screen: no pan or zoom to fight the scroll.
        interactions = MapInteractions.None,
        uiOptions = RouteCardUiOptions,
        overlay = {}
    )
}

/** "© OpenStreetMap contributors", always expanded over the map's corner (the OpenFreeMap/ODbL terms). */
@Composable
internal fun OsmAttribution(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.run_route_attribution),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(topStart = 8.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag(ROUTE_ATTRIBUTION_TAG)
    )
}

/**
 * The offline drawing (RACE-006) from core's projected points: no tiles, no network. With [coverMap] it paints
 * its own background to hide a map that is still loading; otherwise the card's background shows through.
 */
@Composable
private fun RouteDrawing(route: Route, modifier: Modifier = Modifier, coverMap: Boolean = false) {
    val line = MaterialTheme.colorScheme.primary
    val start = StrideTheme.colors.positive
    val finish = StrideTheme.colors.warning
    val ring = MaterialTheme.colorScheme.surface
    val background = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier = modifier.then(if (coverMap) Modifier.background(background) else Modifier).testTag(ROUTE_CANVAS_TAG)) {
        val pad = 16.dp.toPx()
        val p = Polyline.project(route, size.width, size.height, pad)
        val path = Path().apply {
            moveTo(p.xs[0], p.ys[0])
            for (i in 1 until p.xs.size) lineTo(p.xs[i], p.ys[i])
        }
        drawPath(path, line, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // On a loop the ends coincide: the larger start dot stays visible as a ring
        // around the finish dot drawn on top of it.
        val s = Offset(p.xs.first(), p.ys.first())
        val f = Offset(p.xs.last(), p.ys.last())
        drawCircle(ring, radius = 9.dp.toPx(), center = s)
        drawCircle(start, radius = 7.dp.toPx(), center = s)
        drawCircle(ring, radius = 4.5.dp.toPx(), center = f)
        drawCircle(finish, radius = 3.5.dp.toPx(), center = f)
    }
}

@Composable
internal fun Key(color: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(10.dp).clip(CircleShape).background(color))
}
