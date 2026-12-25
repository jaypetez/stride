package org.stride.feature.activities

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.expressions.dsl.asString
import org.maplibre.compose.expressions.dsl.case
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.format
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.span
import org.maplibre.compose.expressions.dsl.switch
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.AndroidRenderMode
import org.maplibre.compose.map.CameraConstraints
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MapUiOptions
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.DisappearingCompassButton
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.DpPadding
import org.maplibre.nativeffi.loadNativeLibrary
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.MultiLineString
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideColors
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Route
import org.stride.core.science.route.RouteBounds
import org.stride.core.science.route.RoutePaceBand

const val ROUTE_ATTRIBUTION_TAG = "route-attribution"
const val ROUTE_MAP_RECENTRE_TAG = "route-map-recentre"

/**
 * Tiles for the route map (MAP-011): OpenFreeMap's public, keyless vector tiles in Stride's own colours
 * ([StrideMapStyle]). Their data is OpenStreetMap's, so a shown map always carries both credits.
 */
object RouteMapTiles {
    /**
     * Whether MapLibre Native loads here. False on the JVM (Robolectric tests, so they never start a map
     * or touch the network) and on a device whose ABI it does not ship for; the route then stays a drawing.
     */
    val available: Boolean by lazy { runCatching { loadNativeLibrary() }.isSuccess }
}

/**
 * The run page's map: still (no pan, zoom or rotate, so the page scrolls over it and a tap opens the full-screen map),
 * on a TextureView so it scrolls, fades and clips with the page.
 */
internal val RouteCardUiOptions: MapUiOptions = MapUiOptions(MapUiOptions.None) { renderMode = AndroidRenderMode.Texture }

/**
 * The full-screen map's gestures (MAP-013): pan, pinch and double-tap zoom, and two-finger rotate; tilt is
 * off (no pitch gesture, and [RouteMapCameraConstraints] pins the pitch at 0). The run page's map stays still
 * ([RouteCardUiOptions]). A TextureView too, so the controls and the offline drawing layer over it.
 */
internal val RouteMapUiOptions: MapUiOptions = MapUiOptions(MapUiOptions.Standard) {
    renderMode = AndroidRenderMode.Texture
    bindings {
        drag { enabled = true }
        transform {
            pan { enabled = true }
            zoom { enabled = true }
            rotate { enabled = true }
            pitch { enabled = false }
        }
        doubleTap { enabled = true }
    }
}

/** Whatever the input (a mouse drag, keys), the full-screen map never tilts. */
internal val RouteMapCameraConstraints: CameraConstraints = CameraConstraints(CameraConstraints.Standard) {
    minPitch = 0.0
    maxPitch = 0.0
}

/*
 * Engine route -> GeoJSON for MapLibre: a change of type only. The points, start, finish and bounds all
 * come from core's Route (decoded, cleaned and bounded in core:science); nothing is computed here.
 */
internal fun Route.lineGeoJson(): LineString = LineString(points.map { it.position() })

internal fun LatLng.pointGeoJson(): Point = Point(position())

internal fun RouteBounds.boundingBox(): BoundingBox = BoundingBox(west = west, south = south, east = east, north = north)

internal fun LatLng.position(): Position = Position(longitude = lng, latitude = lat)

private fun RouteMapLayers.bandLines(band: RoutePaceBand): MultiLineString =
    MultiLineString(segments.filter { it.band == band }.map { s -> s.points.map { it.position() } })

private fun RouteMapLayers.markerFeatures() = FeatureCollection(
    markers.map { m -> Feature(Point(m.position.position()), buildJsonObject { put("label", JsonPrimitive(m.label)) }) }
)

/**
 * A run's route (MAP-011, MAP-012): the tiled map when [tiles] can load, else, and until every tile on screen is there,
 * [GlowingRoute]'s drawing of the same layers. Offline the drawing simply stays: no error and no blank map. [insets] keep
 * the line clear of what lies over the map. With [controls] the map takes gestures and shows re-centre and compass.
 */
@Composable
internal fun RouteView(
    layers: RouteMapLayers,
    pace: Boolean,
    insets: RouteInsets,
    modifier: Modifier = Modifier,
    tiles: Boolean = RouteMapTiles.available,
    controls: Boolean = false,
    here: () -> LatLng? = { null }
) {
    var mapShown by remember(layers.route) { mutableStateOf(false) }
    var tilesFailed by remember(layers.route) { mutableStateOf(false) }
    val showMap = tiles && !tilesFailed
    Box(modifier = modifier) {
        if (showMap) {
            RouteTiles(
                layers = layers,
                pace = pace,
                insets = insets,
                shown = mapShown,
                controls = controls,
                here = here,
                onShow = { mapShown = true },
                onFail = {
                    tilesFailed = true
                    mapShown = false
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        // Drawn over the map until it is ready, so loading never shows a blank (or world-wide) frame.
        AnimatedVisibility(
            visible = !(showMap && mapShown),
            enter = EnterTransition.None,
            exit = fadeOut(StrideTheme.motion.timed())
        ) {
            GlowingRoute(
                layers = layers,
                pace = pace,
                insets = insets,
                modifier = Modifier.fillMaxSize().testTag(if (controls) ROUTE_MAP_CANVAS_TAG else ROUTE_CANVAS_TAG),
                here = here
            )
        }
        if (showMap && mapShown) {
            MapAttribution(Modifier.align(Alignment.BottomEnd).padding(bottom = if (controls) 8.dp else insets.bottom - 24.dp))
        }
    }
}

/**
 * Whether the tiles came. A tile that fails before the map was first shown leaves the drawing in its place; one that fails
 * later, while panning with a poor connection, only leaves a gap that the map fills by itself.
 */
internal class RouteTileLoad {
    enum class Outcome { WAIT, SHOW, FALL_BACK }

    private var missing = false
    private var shown = false

    fun tileFailed() {
        missing = true
    }

    /** The map is at rest; [fitted] once the camera is on the route. */
    fun idle(fitted: Boolean): Outcome {
        if (!fitted) return Outcome.WAIT
        val failed = missing && !shown
        missing = false
        if (failed) return Outcome.FALL_BACK
        shown = true
        return Outcome.SHOW
    }
}

/** The tiled map with the route as MapLibre layers, so line, colours, ends and marks move with it. */
@Composable
private fun RouteTiles(
    layers: RouteMapLayers,
    pace: Boolean,
    insets: RouteInsets,
    shown: Boolean,
    controls: Boolean,
    here: () -> LatLng?,
    onShow: () -> Unit,
    onFail: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val style = remember(dark) { BaseStyle.Json(StrideMapStyle.json(dark)) }
    val fit = remember(insets) {
        CameraFit(fitPadding = DpPadding(insets.side, insets.top, insets.side, insets.bottom))
    }
    val route = layers.route
    // Read here: the map composes its layers outside this theme.
    val scheme = MaterialTheme.colorScheme
    val colors = StrideTheme.colors
    val state = rememberMapState(baseStyle = style) { RouteLayers(layers, pace, scheme, colors, here) }
    val show by rememberUpdatedState(onShow)
    val fail by rememberUpdatedState(onFail)
    var fitted by remember(state, route) { mutableStateOf(false) }
    LaunchedEffect(state, route, fit) {
        state.fitCameraToBounds(route.bounds.boundingBox(), fit)
        fitted = true
    }
    LaunchedEffect(state, route) {
        // The style is on the device, so it loads offline too: the map is ready only once it is idle with its tiles.
        val load = RouteTileLoad()
        state.events.collect { event ->
            when (event) {
                is MapEvent.StyleLoadFailed -> fail()

                is MapEvent.SourceDataFailed -> load.tileFailed()

                is MapEvent.Idle -> when (load.idle(fitted)) {
                    RouteTileLoad.Outcome.SHOW -> show()
                    RouteTileLoad.Outcome.FALL_BACK -> fail()
                    RouteTileLoad.Outcome.WAIT -> Unit
                }

                else -> Unit
            }
        }
    }
    val scope = rememberCoroutineScope()
    val recentre = stringResource(R.string.route_map_recentre)
    val north = stringResource(R.string.route_map_north)
    val interactive = controls && shown
    MaplibreMap(
        // The caller's description speaks for the route. With controls, the map keeps its own semantics so re-centre and
        // the compass reach TalkBack; until then, and on the run page, the surface is decorative.
        modifier = if (interactive) modifier else modifier.clearAndSetSemantics {},
        state = state,
        cameraConstraints = RouteMapCameraConstraints,
        // Still while the drawing covers it, so no gesture moves a map nobody can see yet.
        uiOptions = if (interactive) RouteMapUiOptions else RouteCardUiOptions,
        overlay = {
            if (interactive) {
                Column(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Shows once the map is rotated; a tap turns it back to north.
                    DisappearingCompassButton(contentDescription = north)
                    MapButton(
                        icon = StrideIcon.Target.vector,
                        label = recentre,
                        onClick = { scope.launch { state.animateCameraToBounds(route.bounds.boundingBox(), fit) } },
                        modifier = Modifier.testTag(ROUTE_MAP_RECENTRE_TAG)
                    )
                }
            }
        }
    )
}

/** The route as map layers, from the bottom: glow, casing, line, marks, ends and the scrubbed point. */
@Composable
private fun RouteLayers(
    layers: RouteMapLayers,
    pace: Boolean,
    scheme: ColorScheme,
    colors: StrideColors,
    here: () -> LatLng?
) {
    val whole = rememberGeoJsonSource(GeoJsonData.Features(layers.route.lineGeoJson()))
    val lines = if (pace) {
        layers.bands.map { it.id to (colors.routeBand(it.id) to rememberGeoJsonSource(GeoJsonData.Features(layers.bandLines(it)))) }
    } else {
        listOf("plain" to (scheme.primary to whole)) // i18n-ignore
    }
    lines.forEach { (id, line) ->
        LineLayer(
            id = "stride-route-glow-$id",
            source = line.second,
            color = const(line.first),
            width = const(20.dp),
            blur = const(12.dp),
            opacity = const(0.55f),
            join = const(LineJoin.Round)
        )
    }
    LineLayer(
        id = "stride-route-casing",
        source = whole,
        color = const(scheme.surface),
        width = const(9.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round)
    )
    lines.forEach { (id, line) ->
        LineLayer(
            id = "stride-route-line-$id",
            source = line.second,
            color = const(line.first),
            width = const(5.dp),
            cap = const(LineCap.Round),
            join = const(LineJoin.Round)
        )
    }
    if (layers.markers.isNotEmpty()) {
        val marks = rememberGeoJsonSource(GeoJsonData.Features(layers.markerFeatures()))
        CircleLayer(
            id = "stride-route-markers",
            source = marks,
            color = const(scheme.surface),
            radius = const(9.dp),
            strokeColor = const(scheme.onSurface),
            strokeWidth = const(1.dp)
        )
        SymbolLayer(
            id = "stride-route-marker-labels",
            source = marks,
            textField = format(span(feature.get("label").asString())),
            textFont = const(listOf("Noto Sans Bold")),
            textSize = const(11.sp),
            // Per feature on purpose: see StrideMapStyle on what the renderer does to a colour given to the whole layer.
            textColor = switch(
                feature.get("label").asString(),
                case("", const(scheme.onSurface)),
                fallback = const(scheme.onSurface)
            ),
            textAllowOverlap = const(true),
            textIgnorePlacement = const(true)
        )
    }
    RoutePoint("start", layers.route.start, colors.positive, scheme.surface, 8.dp)
    // On a loop the ends coincide: the smaller finish leaves the start visible as a ring around it.
    FinishPoint(layers.route.finish, scheme.surface, scheme.onSurface)
    here()?.let { RoutePoint("here", it, scheme.surface, scheme.onSurface, 6.dp) }
}

@Composable
private fun RoutePoint(id: String, at: LatLng, fill: Color, ring: Color, radius: Dp) {
    val source = rememberGeoJsonSource(GeoJsonData.Features(at.pointGeoJson()))
    CircleLayer(
        id = "stride-route-$id",
        source = source,
        color = const(fill),
        radius = const(radius),
        strokeColor = const(ring),
        strokeWidth = const(3.dp)
    )
}

/** The finish, checkered as in the drawing and in the key. */
@Composable
private fun FinishPoint(at: LatLng, light: Color, dark: Color) {
    val source = rememberGeoJsonSource(GeoJsonData.Features(at.pointGeoJson()))
    val flag = remember(light, dark) { FinishPainter(light, dark) }
    SymbolLayer(
        id = "stride-route-finish",
        source = source,
        iconImage = image(flag, DpSize(FINISH_SIZE, FINISH_SIZE)),
        iconAllowOverlap = const(true),
        iconIgnorePlacement = const(true)
    )
}

private val FINISH_SIZE = 16.dp

private class FinishPainter(private val light: Color, private val dark: Color) : Painter() {
    override val intrinsicSize: Size = Size.Unspecified

    override fun DrawScope.onDraw() = drawFinish(center, size.minDimension / 2f - 2.dp.toPx(), light, dark)
}

/** A round button that stays readable over a map. */
@Composable
internal fun MapButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

/** The OpenFreeMap, OpenMapTiles and OpenStreetMap credit, always readable over the map (their terms, and the ODbL's). */
@Composable
internal fun MapAttribution(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.run_route_attribution),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag(ROUTE_ATTRIBUTION_TAG)
    )
}
