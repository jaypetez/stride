package org.stride.feature.today

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults

/** PLAN-064: once a cardiac check-in stops coaching, Today shows the safety message and no workout. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class TodayCheckInHaltTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val stop = "Stop and see a clinician first."

    private fun show(halted: Boolean) {
        lateinit var content: TodayContent
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            content = assertNotNull(
                todayContent(fx.insights.today(), fx.activities.observeActivities().first(), fx.wellness.observeLatest().first())
            )
        }
        assertNotNull(content.nextWorkout)
        val plan = PlanTodayUi(
            date = content.today,
            sessions = if (halted) emptyList() else listOf("Easy 45 min"),
            planned = emptyList(),
            deferredTitle = null,
            deferredTo = null,
            reasons = if (halted) listOf(stop) else emptyList(),
            halted = halted
        )
        val state = TodayUiState(isLoading = false, content = content, hasPlan = true, planToday = plan)
        compose.setContent { StrideTheme { TodayScreen(state = state, onRefresh = {}, onOpenActivity = {}) } }
    }

    @Test
    fun aHaltedPlanHidesTheNextWorkout() {
        show(halted = true)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(stop))
        compose.onAllNodesWithText("Next workout").assertCountEquals(0)
    }

    @Test
    fun aPlanThatIsNotHaltedKeepsTheNextWorkout() {
        show(halted = false)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Next workout"))
        compose.onAllNodesWithText("Next workout").assertCountEquals(1)
    }
}
