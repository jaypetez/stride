package org.stride.feature.activities

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Polyline
import org.stride.core.testing.ScreenshotDefaults
import org.stride.feature.activities.RouteMapTest.Companion.timedRoute

/**
 * MAP-012: the full-screen map's toggle, legend and empty state, and the route card's way in. On the JVM MapLibre
 * never loads, so every map here is the offline drawing (no tiles, no network).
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
    fun `tapping the route card or its button opens the full-screen map`() {
        val route = Polyline.route(DEMO_ROUTE_POLYLINE)!!
        var opened = 0
        compose.setContent { StrideTheme { RouteCard(route = route, tiles = false, onExpand = { opened++ }) } }
        compose.onNodeWithTag(ROUTE_EXPAND_TAG).performClick()
        compose.onNodeWithText("Full-screen map").performClick()
        assertEquals(2, opened)
        compose.onNodeWithContentDescription("Route map of this run, with start and finish marked").assertIsDisplayed()
    }
}
