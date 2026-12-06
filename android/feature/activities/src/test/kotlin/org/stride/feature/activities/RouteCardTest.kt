package org.stride.feature.activities

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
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

/** RACE-006: the offline route drawing shows only when the run has a GPS route. */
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
    fun `a run without a route shows no map`() {
        val state = demoDetail()
        compose.setContent {
            StrideTheme { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
        }
        compose.onNodeWithTag(ROUTE_CANVAS_TAG).assertDoesNotExist()
    }
}
