package org.stride.feature.today

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags

/** The cards under Today's hero say what the hero says. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class TodayCardsAgreeTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun show(state: TodayUiState) = compose.setContent { StrideTheme { TodayScreen(state = state) } }

    private suspend fun DemoDataFixture.hurt() {
        adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false))
    }

    /** How often [text] is on the readiness card. */
    private fun onReadiness(text: String): Int {
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(READINESS_TAG))
        val inside = hasTestTag(READINESS_TAG) or hasAnyAncestor(hasTestTag(READINESS_TAG))
        return compose.onAllNodes(hasText(text) and inside, useUnmergedTree = true).fetchSemanticsNodes().size
    }

    private fun assertRest(state: TodayUiState) {
        assertEquals(TodayAnswerKind.REST, state.content?.answer?.kind)
        show(state)
        assertEquals(listOf(1, 1, 0, 0), listOf("Rest today", "Rest", "Go easy today", "Ease off").map(::onReadiness))
    }

    @Test
    fun aFeverRestsOnTheReadinessCardToo() = assertRest(
        todayState(tmp.root) {
            openPlanDay(::isQuality)
            adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        }
    )

    @Test
    fun painRestsOnTheReadinessCardToo() = assertRest(
        todayState(tmp.root) {
            openPlanDay(::isQuality)
            hurt()
        }
    )

    @Test
    fun aHeadColdStillGoesEasy() {
        show(
            todayState(tmp.root) {
                openPlanDay(::isQuality)
                adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
            }
        )
        assertEquals(listOf(0, 1), listOf("Rest today", "Go easy today").map(::onReadiness))
    }

    @Test
    fun theCheckInThatHoldsMoreComesFirst() {
        val state = todayState(tmp.root) {
            openPlanDay(::isQuality)
            adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
            hurt()
        }
        assertTrue(state.hold.painHoldsMore)
        show(state)
        val pain = compose.onNodeWithTag(TestTags.PAIN_HOLD).getUnclippedBoundsInRoot()
        val cold = compose.onNodeWithTag(TestTags.CHECK_IN_HOLD).getUnclippedBoundsInRoot()
        assertTrue(pain.bottom <= cold.top, "$pain, $cold")
    }

    private fun normal(kind: TodayAnswerKind, askIfDone: Boolean = false, ranToday: Boolean = false): TodayUiState {
        val state = todayState(tmp.root) { openPlanDay(::isQuality) }
        val content = assertNotNull(state.content)
        return state.copy(
            content = content.copy(
                answer = content.answer.copy(kind = kind),
                readiness = readinessWithNewest(daysAgo = 0),
                askIfDone = askIfDone,
                ranToday = ranToday
            )
        )
    }

    private fun assertNothingLeftToTrain(state: TodayUiState) {
        show(state)
        assertEquals(1, onReadiness("Your signals look normal."))
        compose.onAllNodesWithText("Train as planned", substring = true).assertCountEquals(0)
    }

    @Test
    fun aSessionAheadIsTrainedAsPlanned() {
        val state = normal(TodayAnswerKind.SESSION)
        assertFalse(assertNotNull(state.content).runBehind)
        show(state)
        assertEquals(1, onReadiness("Your signals look normal. Train as planned."))
    }

    @Test
    fun nothingSaysToTrainOnceTheSessionIsDone() = assertNothingLeftToTrain(normal(TodayAnswerKind.DONE))

    @Test
    fun nothingSaysToTrainOnceTheSessionIsSkipped() = assertNothingLeftToTrain(normal(TodayAnswerKind.SKIPPED))

    @Test
    fun nothingSaysToTrainWhileTodaysRunIsAskedAbout() =
        assertNothingLeftToTrain(normal(TodayAnswerKind.SESSION, askIfDone = true, ranToday = true))

    @Test
    fun nothingSaysToTrainWhenOnlyTheNextRunIsLeft() = assertNothingLeftToTrain(normal(TodayAnswerKind.SUGGESTED, ranToday = true))
}
