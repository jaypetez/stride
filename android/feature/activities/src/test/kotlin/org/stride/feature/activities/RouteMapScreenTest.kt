package org.stride.feature.activities

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.compose.map.AndroidRenderMode
import org.maplibre.compose.map.MapUiOptions
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Polyline
import org.stride.core.testing.ScreenshotDefaults
import org.stride.feature.activities.RouteMapTest.Companion.timedRoute

/**
 * MAP-012: the full-screen map's toggle, legend and empty state, and the route card's way in; MAP-013: its gestures.
 * On the JVM MapLibre never loads, so every map here is the offline drawing (no tiles, no network).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class RouteMapScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the full-screen map draws offline with a legend, and the toggle and back reach the caller`() {
        val layers = routeMapLayers(timedRoute(1L), 0, UnitSystem.METRIC, 50.0)!!
        val toggles = mutableListOf<Boolean>()
        var back = 0
        compose.setContent {
            StrideTheme {
                RouteMapScreen(
                    state = RouteMapUiState(isLoading = false, name = "Tempo loop", layers = layers),
                    onBack = { back++ },
                    onPaceColours = { toggles += it },
                    tiles = false
                )
            }
        }
        compose.onNodeWithTag(ROUTE_MAP_CANVAS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(ROUTE_MAP_PACE_TAG).assertIsSelected()
        compose.onNodeWithText("E · Easy").assertIsDisplayed()
        compose.onNodeWithText("Markers every kilometre").assertIsDisplayed()
        compose.onNodeWithContentDescription(
            "Full-screen route map of this run, with start, finish and ${layers.markers.size} distance markers"
        ).assertExists()
        compose.onNodeWithTag(ROUTE_MAP_PLAIN_TAG).performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf(false), toggles)
        assertEquals(1, back)
    }

    @Test
    fun `the plain line hides the legend, and a route without pace data says why`() {
        val untimed = routeMapLayers(timedRoute(1L).copy(timeSec = null), 0, UnitSystem.METRIC, 50.0)!!
        compose.setContent {
            StrideTheme {
                RouteMapScreen(state = RouteMapUiState(isLoading = false, layers = untimed), onBack = {}, onPaceColours = {}, tiles = false)
            }
        }
        compose.onNodeWithTag(ROUTE_MAP_CANVAS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(ROUTE_MAP_PACE_TAG).assertDoesNotExist()
        compose.onNodeWithText("E · Easy").assertDoesNotExist()
        compose.onNodeWithText(
            "Pace colours need a run recorded with time and distance, and a training pace (VDOT)."
        ).assertIsDisplayed()
    }

    @Test
    fun `no line left shows an empty state, not a blank map`() {
        compose.setContent {
            StrideTheme { RouteMapScreen(state = RouteMapUiState(isLoading = false), onBack = {}, onPaceColours = {}, tiles = false) }
        }
        compose.onNodeWithText("No route to show").assertIsDisplayed()
        compose.onNodeWithTag(ROUTE_MAP_CANVAS_TAG).assertDoesNotExist()
    }

    @Test
    fun `the full-screen map pans, zooms and rotates but never tilts, and the route card stays still`() {
        val still = MapUiOptions(MapUiOptions.None) { renderMode = AndroidRenderMode.Texture }
        val standard = MapUiOptions(MapUiOptions.Standard) { renderMode = AndroidRenderMode.Texture }
        val tilting = MapUiOptions(RouteMapUiOptions) { bindings { transform { pitch { enabled = true } } } }
        // The card takes no gestures, so the activity page scrolls over it (MAP-011/012).
        assertEquals(still, RouteCardUiOptions)
        // The full-screen map takes gestures, but not the standard set: its pitch gesture is off...
        assertNotEquals(still, RouteMapUiOptions)
        assertNotEquals(standard, RouteMapUiOptions)
        assertNotEquals(tilting, RouteMapUiOptions)
        // ...and the camera cannot tilt by any other input either.
        assertEquals(0.0, RouteMapCameraConstraints.minPitch)
        assertEquals(0.0, RouteMapCameraConstraints.maxPitch)
    }

    @Test
    fun `offline, a swipe and a pinch leave the still drawing in place`() {
        val layers = routeMapLayers(timedRoute(1L), 0, UnitSystem.METRIC, 50.0)!!
        compose.setContent {
            StrideTheme {
                RouteMapScreen(state = RouteMapUiState(isLoading = false, layers = layers), onBack = {}, onPaceColours = {}, tiles = false)
            }
        }
        compose.onNodeWithTag(ROUTE_MAP_CANVAS_TAG).performTouchInput { swipeLeft() }
        compose.onNodeWithTag(ROUTE_MAP_CANVAS_TAG).performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(80f, 0f), center + Offset(20f, 0f), center + Offset(80f, 0f))
        }
        compose.onNodeWithTag(ROUTE_MAP_CANVAS_TAG).assertIsDisplayed()
        // The re-centre control belongs to the tiled map only.
        compose.onNodeWithTag(ROUTE_MAP_RECENTRE_TAG).assertDoesNotExist()
    }

    @Test
    fun `tapping the route or its button opens the full-screen map`() {
        val layers = RouteMapLayers(Polyline.route(DEMO_ROUTE_POLYLINE)!!)
        val state = ActivitySamples.detail.copy(layers = layers)
        var opened = 0
        compose.setContent {
            StrideTheme {
                RouteHero(state, state.detail!!, layers, here = { null }, scrolled = { 0 }, onExpand = { opened++ }, tiles = false)
            }
        }
        compose.onNodeWithTag(ROUTE_EXPAND_TAG).performClick()
        compose.onNodeWithContentDescription("Full-screen map").performClick()
        assertEquals(2, opened)
        compose.onNodeWithContentDescription("Route map of this run, with start and finish marked").assertIsDisplayed()
    }
}
