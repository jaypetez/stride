package org.stride.feature.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Hiking
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Pool
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.R as DesignR
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.strideSharedElement
import org.stride.core.model.ActivityDetail
import org.stride.core.model.SportType
import org.stride.core.science.route.LatLng
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.labelRes

const val ROUTE_EXPAND_TAG = "route-expand"
const val RUN_COACH_TAG = "run.coach"

private val MAP_HEIGHT = 420.dp

/** How far the numbers reach up over the map, fading it out. */
private val MAP_OVERLAP = 88.dp
private val BAR_HEIGHT = 64.dp
private val HeroInsets = RouteInsets(side = 36.dp, top = 112.dp, bottom = 120.dp)

/** On its side the route fits between the buttons, not under them. */
private val LowHeroInsets = RouteInsets(side = 88.dp, top = 28.dp, bottom = 100.dp)

/** The map's height: less on a short window (a phone on its side), so the numbers still show under the route. */
@Composable
private fun heroHeight(): Dp {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    return (window * MAP_SHARE).coerceIn(MAP_MIN_HEIGHT, MAP_HEIGHT)
}

/** The map moves up at this share of the scroll, so the numbers slide over it. */
private const val PARALLAX = 0.4f

/**
 * The run's route, edge to edge under the bar, fading into its name and distance. A tap opens the full-screen map. The
 * numbers are laid out below the fade, so large text grows down the page and never over the line.
 */
@Composable
internal fun RouteHero(
    state: ActivityDetailUiState,
    detail: ActivityDetail,
    layers: RouteMapLayers,
    here: () -> LatLng?,
    scrolled: () -> Int,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    tiles: Boolean = RouteMapTiles.available
) {
    val page = MaterialTheme.colorScheme.background
    val shown = remember(layers) { layers.withMarkersEvery(layers.markerStep(HERO_MARKERS)) }
    val height = heroHeight()
    val insets = if (height < MAP_HEIGHT * 0.8f) LowHeroInsets else HeroInsets
    val still = StrideTheme.motion.isReduced
    val description = stringResource(R.string.run_route_description)
    val open = stringResource(R.string.run_route_open_map_action)
    Box(modifier = modifier.fillMaxWidth().clipToBounds()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .graphicsLayer { translationY = if (still) 0f else scrolled() * PARALLAX }
                .strideSharedElement(routeElementKey(detail.activity.id))
        ) {
            RouteView(
                layers = shown,
                // A run in one band has nothing to compare, so its line glows in the brand's colours instead.
                pace = layers.bands.size > 1,
                insets = insets,
                modifier = Modifier.fillMaxSize(),
                tiles = tiles,
                here = here
            )
            // Above the map, which takes no input itself: a tap anywhere on the route opens it.
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(onClickLabel = open, role = Role.Button, onClick = onExpand)
                    .semantics { contentDescription = description }
                    .testTag(ROUTE_EXPAND_TAG)
            )
            MapButton(
                icon = Icons.Outlined.OpenInFull,
                label = stringResource(R.string.run_route_open_map),
                onClick = onExpand,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = insets.bottom + 4.dp)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = height - MAP_OVERLAP)
                .drawBehind { drawRect(Brush.verticalGradient(listOf(page.copy(alpha = 0f), page), endY = FADE.toPx())) }
                .padding(start = 16.dp, end = 16.dp, top = FADE)
        ) {
            HeroText(state, detail)
        }
    }
}

private val FADE = 72.dp
private const val HERO_MARKERS = 5
private const val MAP_SHARE = 0.6f
private val MAP_MIN_HEIGHT = 280.dp

/** The shared element of a run's route: the list's thumbnail grows into the page's map. */
internal fun routeElementKey(activityId: Long): String = "run/$activityId/route"

@Composable
private fun HeroText(state: ActivityDetailUiState, detail: ActivityDetail, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (state.isRace) LeanTag(stringResource(R.string.runs_race_badge))
        Text(
            text = detail.activity.name,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            text = isolated(whenAndWhat(detail)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // The number is trimmed to its digits, so it needs its own air.
        Spacer(Modifier.height(8.dp))
        MainFigure(detail)
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun whenAndWhat(detail: ActivityDetail): String {
    val a = detail.activity
    return "${Format.dayTime(a.startEpochSec, a.timeZone, LocalIs24HourClock.current)} · ${stringResource(a.sport.labelRes)}"
}

/** The distance, or the time of an activity that covers none (strength, yoga). */
@Composable
private fun MainFigure(detail: ActivityDetail, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val a = detail.activity
    if (a.distanceM > 0) {
        HeroNumber(value = Format.distance(a.distanceM, units), unit = Format.distanceUnit(units), modifier = modifier)
    } else {
        HeroNumber(value = Format.duration(a.movingTimeSec ?: a.durationSec), modifier = modifier)
    }
}

/** A treadmill run, or one without GPS: the numbers on the brand gradient, over the shape of the run itself. */
@Composable
internal fun PlainHero(state: ActivityDetailUiState, detail: ActivityDetail, modifier: Modifier = Modifier) {
    val charts = state.charts
    Column(modifier = modifier) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Spacer(Modifier.height(BAR_HEIGHT))
        StrideHero(
            modifier = Modifier.padding(horizontal = 16.dp),
            tag = if (state.isRace) stringResource(R.string.runs_race_badge) else null,
            title = detail.activity.name,
            supporting = whenAndWhat(detail),
            trailing = {
                Icon(imageVector = detail.activity.sport.icon(), contentDescription = null, modifier = Modifier.size(28.dp))
            },
            number = { MainFigure(detail) },
            visual = if (charts == null) null else ({ RunSilhouette(charts) })
        )
    }
}

/** Back and the coach on the page itself; the bar's colour and the run's name come in as the hero scrolls away. */
@Composable
internal fun RunTopBar(title: String, scrolled: () -> Int, actions: RunDetailActions, modifier: Modifier = Modifier) {
    val height = heroHeight()
    val solidAt = with(LocalDensity.current) { (height - MAP_OVERLAP - BAR_HEIGHT).toPx() }
    val shown = { ((scrolled() - solidAt / 2) / (solidAt / 2)).coerceIn(0f, 1f) }
    val bar = MaterialTheme.colorScheme.surfaceContainer
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind { drawRect(bar, alpha = shown()) }
            .windowInsetsPadding(WindowInsets.statusBars)
            .heightIn(min = BAR_HEIGHT)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MapButton(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            label = stringResource(DesignR.string.ds_back),
            onClick = actions.onBack
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // The page's own heading says the name; this copy is only for the eye.
            modifier = Modifier.weight(1f).graphicsLayer { alpha = shown() }.clearAndSetSemantics {}
        )
        MapButton(
            icon = Icons.AutoMirrored.Outlined.Chat,
            label = stringResource(R.string.run_ask_coach),
            onClick = actions.onAskCoach,
            modifier = Modifier.testTag(RUN_COACH_TAG)
        )
    }
}

/** The activity's sport as an icon; the word is always beside it or in the row's description. */
@Composable
internal fun SportType.icon(): ImageVector = when (this) {
    SportType.RUN -> StrideIcon.Run.vector
    SportType.TRAIL_RUN -> StrideIcon.Mountains.vector
    SportType.TREADMILL_RUN -> StrideIcon.SneakerMove.vector
    SportType.WALK -> Icons.AutoMirrored.Outlined.DirectionsWalk
    SportType.HIKE -> Icons.Outlined.Hiking
    SportType.CYCLE -> Icons.AutoMirrored.Outlined.DirectionsBike
    SportType.SWIM -> Icons.Outlined.Pool
    SportType.STRENGTH -> Icons.Outlined.FitnessCenter
    SportType.OTHER -> StrideIcon.Pulse.vector
}
