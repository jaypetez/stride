package org.stride.feature.activities

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.YearMonth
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
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.DataSource
import org.stride.core.shared.strava.StravaImport
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.POWERED_BY_STRAVA_TAG
import org.stride.core.ui.VIEW_ON_STRAVA_TAG

/** INTEG-016: every screen that shows a Strava run carries "View on Strava" and "Powered by Strava", and no coach. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class StravaAttributionTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = mutableListOf<String>()
    private val uri = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    private fun stravaDetail(): ActivityDetailUiState {
        lateinit var state: ActivityDetailUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            val id = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
            val detail = fx.activities.observeDetail(id).first()!!
            state = ActivityDetailUiState(
                isLoading = false,
                detail = detail.copy(activity = detail.activity.copy(id = StravaImport.activityId(42), source = DataSource.STRAVA))
            )
        }
        return state
    }

    @Test
    fun aStravaRunLinksToStravaAndHasNoAskCoach() {
        val state = stravaDetail()
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uri) {
                StrideTheme { ActivityDetailScreen(state = state, onBack = {}, onAskCoach = {}) }
            }
        }
        compose.onNodeWithTag(POWERED_BY_STRAVA_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(VIEW_ON_STRAVA_TAG).performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("https://www.strava.com/activities/42"), opened)
        compose.onNodeWithText("Ask the coach about this run", substring = true).assertDoesNotExist()
    }

    @Test
    fun theRunsListCarriesStravaAttributionOnlyWithStravaRuns() {
        val state = stravaDetail()
        val strava = ActivityWithMetrics(state.detail!!.activity, null)
        val garmin = strava.copy(activity = strava.activity.copy(id = 7, source = DataSource.GARMIN))
        fun list(vararg runs: ActivityWithMetrics) =
            ActivitiesUiState(isLoading = false, months = listOf(MonthGroup(YearMonth.of(2026, 10), runs.toList())))
        val shown = mutableStateOf(list(garmin, strava))
        compose.setContent { StrideTheme { ActivitiesScreen(state = shown.value, onOpenActivity = {}) } }
        compose.onNodeWithTag(POWERED_BY_STRAVA_TAG).assertExists()
        shown.value = list(garmin)
        compose.onNodeWithTag(POWERED_BY_STRAVA_TAG).assertDoesNotExist()
    }
}
