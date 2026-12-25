package org.stride.feature.today

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.DayPain
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.KeptPain
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.wellness.ReadinessSignalId
import org.stride.core.science.wellness.ReadinessSignalStatus
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags
import org.stride.core.ui.checkin.CheckInState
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
    fun aHaltShowsOnlyTheStopAndHowItEnds() {
        lateinit var title: String
        val state = todayState(tmp.root) {
            openPlanDay(::isQuality)
            title = assertNotNull(settled().answer.session).title
            adaptation.checkIn(CheckInSymptom.CARDIAC)
        }.justAnswered()
        assertEquals(TodayAnswerKind.HALTED, state.content?.answer?.kind)
        val done = mutableListOf<String>()
        show(state, TodayActions(onCleared = { done += "cleared" }, onTakeBack = { done += "back" }))
        compose.onNodeWithText("Stop and see a clinician").assertIsDisplayed()
        compose.onAllNodesWithText("emergency number", substring = true).assertCountEquals(1)
        compose.onAllNodesWithText(title, substring = true).assertCountEquals(0)
        val gone = listOf(TestTags.TODAY_CHECK_IN, OPEN_SESSION_TAG, OPEN_PLAN_TAG, ADJUST_TAG, COACH_TAG, ASK_COACH_TAG) +
            listOf(READINESS_TAG, FEEL_TAG, WEEK_TAG, LAST_RUN_TAG)
        gone.forEach { compose.onAllNodesWithTag(it).assertCountEquals(0) }
        for (tag in listOf(TestTags.CHECK_IN_CLEARED, TestTags.CHECK_IN_TAKE_BACK)) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(tag))
            compose.onNodeWithTag(tag).performClick()
            if (tag == TestTags.CHECK_IN_CLEARED) {
                assertEquals(emptyList(), done, "it asks first")
                compose.onNodeWithTag(TestTags.CHECK_IN_CONFIRM).performClick()
            }
        }
        assertEquals(listOf("cleared", "back"), done)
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

    /** RVP-023: the cards under the hero each open their own page. */
    @Test
    fun readinessTheWeekAndTheLastRunOpenTheirPages() {
        val state = todayState(tmp.root) { openPlanDay(::isQuality) }
        val run = assertNotNull(assertNotNull(state.content).screen.lastRun)
        val opened = mutableListOf<String>()
        show(
            state,
            TodayActions(
                onOpenReadiness = { opened += "readiness" },
                onOpenWeek = { opened += "week" },
                onOpenRun = { opened += "run/$it" }
            )
        )
        for (tag in listOf(READINESS_TAG, WEEK_TAG, LAST_RUN_TAG)) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(tag))
            compose.onNodeWithTag(tag).performClick()
        }
        assertEquals(listOf("readiness", "week", "run/${run.activityId}"), opened)
    }

    /** RVP-023: on a small phone the session and its button are whole before any scrolling. */
    @Test
    @Config(qualifiers = SMALL_PHONE)
    fun onASmallPhoneTheSessionShowsWithoutScrolling() {
        show(todayState(tmp.root) { openPlanDay(::isQuality) })
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        assertEquals(360f to 640f, screen.width.value to screen.height.value)
        for (tag in listOf(TestTags.TODAY_SESSION, OPEN_SESSION_TAG)) {
            val bounds = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(bounds.top >= screen.top && bounds.bottom <= screen.bottom, "$tag: $bounds")
        }
    }

    /**
     * A new process on the next day has only the saved answer: the stop still says once, first, when to call for help, and
     * is no longer a slip to take back.
     */
    @Test
    fun aCardiacStopSaysWhenToCallForHelpAfterARestart() = assertCallsForHelpOnce(restartedWithACardiacAnswer { openPlanDay(::isQuality) })

    /** The same before the first sync, when there is nothing else to show. */
    @Test
    fun aCardiacStopWithoutRunsSaysWhenToCallForHelpAfterARestart() = assertCallsForHelpOnce(restartedWithACardiacAnswer {})

    /** Should the hero ever not be the stop, the card says it instead. */
    @Test
    fun withoutTheStopHeroTheCardSaysWhenToCallForHelp() {
        val state = restartedWithACardiacAnswer { openPlanDay(::isQuality) }
        assertCallsForHelpOnce(state.copy(content = null))
    }

    private fun restartedWithACardiacAnswer(prepare: suspend DemoDataFixture.() -> Unit) = todayState(tmp.root) {
        prepare()
        val yesterday = clock.today().minusDays(1).toString()
        checkIns.write(KeptCheckIn.Answer(CheckInAnswer(IllnessKind.CARDIAC, yesterday, yesterday)), demo = holder.isDemo)
    }

    private fun assertCallsForHelpOnce(state: TodayUiState) {
        assertTrue(state.hold.stopped)
        show(state)
        compose.onNodeWithTag(TestTags.CHECK_IN_HOLD).assertIsDisplayed()
        compose.onAllNodesWithText("call your local emergency number", substring = true).assertCountEquals(1)
        compose.onAllNodesWithTag(TestTags.CHECK_IN_TAKE_BACK).assertCountEquals(0)
    }

    /** A check-in that cannot be read is the one stop that is answered again, from the hero. */
    @Test
    fun onlyAnUnreadableCheckInIsAnsweredAgain() {
        val stopped = todayState(tmp.root) {
            openPlanDay(::isQuality)
            adaptation.checkIn(CheckInSymptom.CARDIAC)
        }
        var opened = 0
        show(stopped.copy(hold = CheckInHoldState(unreadable = true)), TodayActions(onCheckInOpen = { opened++ }))
        compose.onNodeWithText("Please check in again").assertIsDisplayed()
        // The lost answer may have been a warning sign.
        compose.onNodeWithText("If you have chest pain, dizziness, fainting or a racing heart now", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("emergency number", substring = true).assertCountEquals(1)
        compose.onNodeWithTag(TestTags.CHECK_IN_AGAIN).performClick()
        assertEquals(1, opened)
        compose.onAllNodesWithTag(OPEN_SESSION_TAG).assertCountEquals(0)
    }

    /** After a restart the sheet's advice is gone: the card says what holds, and saves, asks again or forgets. */
    @Test
    fun theKeptPainAnswerIsOnItsOwnCard() {
        val state = todayState(tmp.root) {
            openPlanDay(::isQuality)
            adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false))
        }
        assertEquals(TodayAnswerKind.REST, state.content?.answer?.kind)
        val done = mutableListOf<String>()
        show(
            state,
            TodayActions(onApplyKeptPain = { done += "apply" }, onPainOpen = { done += "again" }, onDeletePain = { done += "delete" })
        )
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(TestTags.PAIN_HOLD))
        for (tag in listOf(TestTags.PAIN_APPLY, TestTags.PAIN_AGAIN, TestTags.PAIN_DELETE)) {
            compose.onNodeWithTag(tag).performScrollTo().performClick()
        }
        assertEquals(listOf("apply", "again"), done, "deleting asks first")
        compose.onNodeWithTag(TestTags.CHECK_IN_CONFIRM).performClick()
        assertEquals(listOf("apply", "again", "delete"), done)
    }

    private suspend fun DemoDataFixture.answered(symptom: IllnessKind?, daysAgo: Long) {
        openPlanDay(::isQuality)
        val then = clock.today().minusDays(daysAgo).toString()
        if (symptom != null) {
            checkIns.write(KeptCheckIn.Answer(CheckInAnswer(symptom, then, then)), demo = holder.isDemo)
        } else {
            val report = PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false)
            checkIns.writePain(KeptPain.Answer(DayPain(then, report)), demo = holder.isDemo)
        }
    }

    private fun deletesFromTheSheet(symptom: IllnessKind?) {
        val state = todayState(tmp.root) { answered(symptom, daysAgo = 30) }
        assertNull(state.hold.hold)
        assertNull(state.hold.painPhase)
        var deleted = 0
        show(state.copy(checkIn = CheckInState(open = true)), TodayActions(onDeleteAnswers = { deleted++ }))
        compose.onAllNodesWithTag(TestTags.CHECK_IN_HOLD).assertCountEquals(0)
        compose.onAllNodesWithTag(TestTags.PAIN_HOLD).assertCountEquals(0)
        compose.onNodeWithTag(TestTags.CHECK_IN_DELETE_ALL).performScrollTo().performClick()
        compose.onNodeWithText("Your runs today do not change", substring = true).assertIsDisplayed()
        assertEquals(0, deleted, "it asks first")
        compose.onNodeWithTag(TestTags.CHECK_IN_CONFIRM).performClick()
        assertEquals(1, deleted)
    }

    /** An answer whose days are over has no card, but it is still saved. */
    @Test
    fun anExpiredPainAnswerCanBeDeleted() = deletesFromTheSheet(symptom = null)

    @Test
    fun anExpiredHeadColdCanBeDeleted() = deletesFromTheSheet(IllnessKind.ABOVE_NECK)

    @Test
    fun aCardiacStopCannotBeDeleted() {
        val state = todayState(tmp.root) { answered(IllnessKind.CARDIAC, daysAgo = 30) }
        assertTrue(state.hold.stopped)
        show(state.copy(checkIn = CheckInState(open = true)))
        for (tag in listOf(TestTags.CHECK_IN_DELETE_ALL, TestTags.CHECK_IN_DELETE, TestTags.PAIN_DELETE)) {
            compose.onAllNodesWithTag(tag).assertCountEquals(0)
        }
    }

    /** "Severe pain" in the note stops training until the next answer, so the stop itself asks for one. */
    @Test
    fun aStopForPainIsAnsweredAgain() {
        val state = todayState(tmp.root) {
            openPlanDay(::isQuality)
            adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, note = "severe pain"))
        }
        assertEquals(TodayAnswerKind.HALTED, state.content?.answer?.kind)
        var opened = 0
        show(state, TodayActions(onPainOpen = { opened++ }))
        compose.onNodeWithTag(TestTags.CHECK_IN_AGAIN).performClick()
        assertEquals(1, opened)
        compose.onAllNodesWithTag(OPEN_SESSION_TAG).assertCountEquals(0)
        compose.onAllNodesWithTag(TestTags.CHECK_IN_CLEARED).assertCountEquals(0)
    }

    /** "One signal is outside your range" never stands over signals that are all normal: the one meant is on the card. */
    @Test
    fun theSignalThatIsOutIsAlwaysOnTheCard() {
        val model = assertNotNull(todayState(tmp.root).content).readiness
        val shown = mutableStateOf(model)
        compose.setContent { StrideTheme { ReadyCard(shown.value, onOpen = {}) } }
        for (id in ReadinessSignalId.entries) {
            val out = model.signals.single { it.id == id }.copy(
                status = ReadinessSignalStatus.STRAINED,
                statusWord = "Out",
                value = "7 of 12 (lower is better)",
                normal = "0 to 4"
            )
            shown.value = model.copy(signals = listOf(out) + model.signals.filter { it.id != id })
            compose.waitForIdle()
            assertEquals(id, shown.value.cardSignals.first().id)
            compose.onNodeWithTag("$READINESS_TAG.${id.name.lowercase()}", useUnmergedTree = true).assertIsDisplayed()
            compose.onAllNodesWithText("Out, normal 0 to 4", substring = true, useUnmergedTree = true).assertCountEquals(1)
        }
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
        var model by mutableStateOf(readinessWithNewest(daysAgo = 0))
        compose.setContent { StrideTheme { ReadyCard(model, onOpen = {}) } }
        compose.onNodeWithText("Ready to go").assertIsDisplayed()

        model = readinessWithNewest(daysAgo = 2)
        // Once: the pill does not repeat the title.
        compose.onAllNodesWithText("Waiting for today's reading").assertCountEquals(1)
        for (wrong in listOf("Ready to go", "Getting to know you")) compose.onAllNodesWithText(wrong).assertCountEquals(0)
    }

    /** The readiness page says it in the card's words. */
    @Test
    fun theReadinessPageWaitsInTheSameWords() {
        compose.setContent {
            StrideTheme { ReadinessScreen(ReadinessUiState(isLoading = false, model = readinessWithNewest(daysAgo = 2))) }
        }
        compose.onAllNodesWithText("Waiting for today's reading").assertCountEquals(1)
        for (wrong in listOf("Ready", "Not enough data yet")) compose.onAllNodesWithText(wrong).assertCountEquals(0)
    }
}
