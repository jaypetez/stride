package org.stride.feature.today

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.wellness.LoadDay
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.RecoveryDay
import org.stride.core.shared.readiness.readinessScreen
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags
import org.stride.core.ui.feel.FeelQuestion
import org.stride.core.ui.feel.feelTag

/** What Today shows and offers: one answer, and after a safety stop nothing but the stop (PLAN-064, RVP-021). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class TodayScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun show(state: TodayUiState, actions: TodayActions = TodayActions()) =
        compose.setContent { StrideTheme { TodayScreen(state = state, actions = actions) } }

    @Test
    fun aHaltShowsOnlyTheStopAndTheWayToCheckInAgain() {
        lateinit var title: String
        val state = todayState(tmp.root) {
            openPlanDay(::isQuality)
            title = assertNotNull(settled().answer.session).title
            adaptation.checkIn(CheckInSymptom.CARDIAC)
        }
        assertEquals(TodayAnswerKind.HALTED, state.content?.answer?.kind)
        var opened = 0
        show(state, TodayActions(onCheckInOpen = { opened++ }))
        compose.onNodeWithText("Stop and see a clinician").assertIsDisplayed()
        compose.onAllNodesWithText(title, substring = true).assertCountEquals(0)
        val gone = listOf(OPEN_SESSION_TAG, OPEN_PLAN_TAG, ADJUST_TAG, COACH_TAG, ASK_COACH_TAG) +
            listOf(READINESS_TAG, FEEL_TAG, WEEK_TAG, LAST_RUN_TAG)
        gone.forEach { compose.onAllNodesWithTag(it).assertCountEquals(0) }
        compose.onNodeWithTag(TestTags.TODAY_CHECK_IN).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun thePlansSessionOpensItsPageAndAdjustOffersTheWaysToChangeIt() {
        val state = todayState(tmp.root) { openPlanDay(::isQuality) }
        val answer = assertNotNull(state.content).answer
        val opened = mutableListOf<String>()
        show(
            state,
            TodayActions(
                onOpenSession = { date, index -> opened += "$date/$index" },
                onEditPlan = { opened += "edit" },
                onCheckInOpen = { opened += "checkin" }
            )
        )
        compose.onAllNodesWithTag(TestTags.TODAY_SESSION).assertCountEquals(1)
        compose.onNodeWithTag(OPEN_SESSION_TAG).performClick()
        compose.onNodeWithTag(ADJUST_TAG).performClick()
        compose.onNodeWithTag("$ADJUST_TAG.plan").performClick()
        assertEquals(listOf("${answer.date}/${answer.session?.index}", "edit"), opened)
    }

    @Test
    fun theSelfReportSavesOnTheThirdAnswer() {
        val saved = mutableListOf<List<Int>>()
        show(todayState(tmp.root), TodayActions(onSelfReport = { e, s, t -> saved += listOf(e, s, t) }))
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(FEEL_TAG))
        compose.onNodeWithTag(feelTag(FeelQuestion.Energy, 4)).performClick()
        compose.onNodeWithTag(feelTag(FeelQuestion.Stress, 1)).performClick()
        assertEquals(emptyList(), saved)
        compose.onNodeWithTag(feelTag(FeelQuestion.Soreness, 2)).performClick()
        assertEquals(listOf(listOf(4, 2, 1)), saved)
    }

    /** No training jargon on this screen. */
    @Test
    fun plainWordsOnly() {
        show(todayState(tmp.root))
        for (jargon in listOf("TSB", "ACWR", "CTL", "ATL", "TSS", "VDOT")) {
            compose.onAllNodesWithText(jargon, substring = true).assertCountEquals(0)
        }
    }

    /** The watch has not synced today: older normal readings are no all-clear, and the runner is no beginner either. */
    @Test
    fun theReadyCardWaitsForTodaysReading() {
        val day = LocalDate.parse("2026-12-10")
        fun card(newest: Long) = readinessScreen(
            ReadinessV2Input(
                asOf = day.toString(),
                days = (newest..40L).map { RecoveryDay(day.minusDays(it).toString(), restingHr = 48.0, hrvMs = 60.0, sleepHours = 7.5) },
                loads = (1L..60L).map { LoadDay(day.minusDays(it).toString(), 50.0) }
            ),
            null,
            null,
            null
        )
        var model by mutableStateOf(card(newest = 0))
        compose.setContent { StrideTheme { ReadyCard(model, onOpen = {}) } }
        compose.onNodeWithText("Ready to go").assertIsDisplayed()

        model = card(newest = 2)
        compose.onNodeWithText("Waiting for today's reading").assertIsDisplayed()
        for (wrong in listOf("Ready to go", "Getting to know you")) compose.onAllNodesWithText(wrong).assertCountEquals(0)
    }
}
