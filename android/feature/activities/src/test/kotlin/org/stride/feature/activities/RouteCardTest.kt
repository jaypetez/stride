package org.stride.feature.activities

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.route.Polyline
import org.stride.core.testing.ScreenshotDefaults

/**
 * RACE-006 / MAP-011: the route card shows only when the run has a GPS route. Tests never start MapLibre or
 * touch the network: on the JVM MapLibre Native does not load, so the card draws the route offline.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class RouteCardTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun demoDetail(): ActivityDetailUiState {
        lateinit var state: ActivityDetailUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
            state = ActivityDetailUiState(isLoading = false, detail = fx.activities.observeDetail(id).first()!!)
        }
        return state
    }

    @Test
    fun `the demo route fixture matches core`() {
        val route = Polyline.route(DEMO_ROUTE_POLYLINE)!!
        assertEquals(121, route.points.size)
        assertEquals(route.start, route.finish)
    }

    @Test
    fun `a run with a route draws it offline on a plain background`() {
        val state = demoDetail().copy(route = Polyline.route(DEMO_ROUTE_POLYLINE))
        compose.setContent {
            StrideTheme { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
        }
        compose.onNodeWithTag(ROUTE_CANVAS_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("Route map of this run, with start and finish marked").assertExists()
    }

    @Test
    fun `tests never start a tiled map, so no tile or style request leaves the JVM`() {
        assertFalse(RouteMapTiles.available, "MapLibre Native must not load under Robolectric")
    }

    @Test
    fun `the map uses the keyless OpenFreeMap styles, dark on Night track and positron on light`() {
        assertEquals("https://tiles.openfreemap.org/styles/dark", RouteMapTiles.styleUrl(dark = true))
        assertEquals("https://tiles.openfreemap.org/styles/positron", RouteMapTiles.styleUrl(dark = false))
    }

    @Test
    fun `the map draws core's route as is, in GeoJSON longitude-latitude order`() {
        val route = Polyline.route(DEMO_ROUTE_POLYLINE)!!
        val line = route.lineGeoJson().coordinates
        assertEquals(route.points.size, line.size)
        route.points.zip(line).forEach { (p, pos) ->
            assertEquals(p.lng, pos.longitude)
            assertEquals(p.lat, pos.latitude)
        }
        val start = route.start.pointGeoJson()
        assertEquals(route.start.lng, start.longitude)
        assertEquals(route.start.lat, start.latitude)
        val box = route.bounds.boundingBox()
        assertEquals(route.bounds.west, box.west)
        assertEquals(route.bounds.south, box.south)
        assertEquals(route.bounds.east, box.east)
        assertEquals(route.bounds.north, box.north)
    }

    @Test
    fun `without tiles the card draws the route offline, credits no map and reads a route summary`() {
        val route = Polyline.route(DEMO_ROUTE_POLYLINE)!!
        compose.setContent { StrideTheme { RouteCard(route = route, tiles = false) } }
        compose.onNodeWithTag(ROUTE_CANVAS_TAG).assertIsDisplayed()
        compose.onNodeWithText("GPS track · drawn offline").assertIsDisplayed()
        compose.onNodeWithTag(ROUTE_ATTRIBUTION_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Route map of this run, with start and finish marked").assertIsDisplayed()
    }

    @Test
    fun `a run without a route shows no map`() {
        val state = demoDetail()
        compose.setContent {
            StrideTheme { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
        }
        compose.onNodeWithTag(ROUTE_CANVAS_TAG).assertDoesNotExist()
    }
}
