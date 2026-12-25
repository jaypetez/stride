package org.stride.feature.today

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.today.stoppedToday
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

    /** The demo data still suggests a workout; [halted] decides whether Today may show it. Returns the workout's title. */
    private fun show(halted: Boolean): String {
        lateinit var title: String
        val state = todayState(tmp.root) {
            loadDemo()
            title = PlanModels.titleOf(assertNotNull(insights.today().nextWorkout))
        }.answerWith { data ->
            val plan = stoppedToday(data.today)
            val shown = if (halted) plan.copy(reasons = listOf(stop)) else plan.copy(halted = false, scheduled = false)
            data.copy(hasPlan = true, plan = shown)
        }
        compose.setContent { StrideTheme { TodayScreen(state = state) } }
        return title
    }

    @Test
    fun aHaltedPlanHidesTheNextWorkout() {
        val title = show(halted = true)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(stop))
        compose.onAllNodesWithText(title, substring = true).assertCountEquals(0)
        compose.onAllNodesWithTag(OPEN_SESSION_TAG).assertCountEquals(0)
    }

    @Test
    fun aPlanThatIsNotHaltedKeepsTheNextWorkout() {
        val title = show(halted = false)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(title))
        compose.onAllNodesWithTag(OPEN_SESSION_TAG).assertCountEquals(1)
    }
}
