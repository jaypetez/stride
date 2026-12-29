package org.stride.feature.plan

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PreviewAlternative
import org.stride.core.shared.plan.PreviewDay
import org.stride.core.shared.plan.PreviewWeek
import org.stride.core.shared.plan.SessionState
import org.stride.core.testing.ScreenshotDefaults

/** Moving a run by drag and by menu, the sections, and the preview's buttons. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h2400dp-xxhdpi")
class PlanEditScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.parse("2026-11-24")
    private val week = checkNotNull(PlanModels.week(AdaptSamples.plan, null, "$today", imperial = false))
    private val state = PlanEditUiState(
        isLoading = false,
        today = today,
        hasPlan = true,
        hasRace = true,
        week = week,
        firstWeek = 4,
        lastWeek = 12,
        raceDate = LocalDate.parse("2027-01-24"),
        distance = RaceDistance.HALF,
        form = EditForm(timeOffFrom = today.plusDays(1), timeOffTo = today.plusDays(7))
    )
    private val from = week.days.first { d -> d.canEdit && d.sessions.any { it.state != SessionState.REST } }
    private val to = week.days[week.days.indexOf(from) + 1]

    private fun show(state: PlanEditUiState = this.state, actions: PlanEditActions) =
        compose.setContent { StrideTheme { PlanEditScreen(state = state, actions = actions) } }

    @Test
    fun aRunMovesByTheMenu() {
        val moves = mutableListOf<Pair<String, String>>()
        show(actions = PlanEditActions(onMove = { a, b -> moves += a to b }))
        compose.onNodeWithTag("plan.move.${from.date}").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("plan.move.to.${to.date}").performClick()
        assertEquals(listOf(from.date to to.date), moves)
    }

    @Test
    fun aRunMovesByDraggingItsHandleOntoAnotherDay() {
        val moves = mutableListOf<Pair<String, String>>()
        show(actions = PlanEditActions(onMove = { a, b -> moves += a to b }))
        val handle = compose.onNodeWithTag("plan.move.handle.${from.date}", useUnmergedTree = true)
        val rowHeight = handle.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        handle.performTouchInput {
            down(center)
            // Slowly past the touch slop, then one row down.
            repeat(STEPS) { moveBy(Offset(0f, (rowHeight + 24.dp).toPx() / STEPS)) }
            up()
        }
        assertEquals(listOf(from.date to to.date), moves)
    }

    @Test
    fun aTuneUpRaceMovesFromItsRow() {
        val moves = mutableListOf<Pair<String, LocalDate>>()
        val race = TuneUpRow("2026-12-20", "Christmas 10K", 10_000.0)
        show(state.copy(tuneUps = listOf(race)), PlanEditActions(onMoveTuneUp = { from, to -> moves += from to to }))
        compose.onNodeWithTag(EditSection.TUNE_UP.tag).performScrollTo().performClick()
        compose.onNodeWithTag("plan.tuneUp.move.2026-12-20").performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Move Christmas 10K to another day")
            .performClick()
        compose.onNodeWithTag("plan.date.ok").performClick()
        assertEquals(listOf(race.date to LocalDate.parse(race.date)), moves)
    }

    @Test
    fun oneSectionIsOpenAtATimeAndNothingChangedCannotBePreviewed() {
        show(actions = PlanEditActions())
        compose.onNodeWithTag(EditSection.DAYS.tag).performScrollTo().performClick()
        compose.onNodeWithTag("plan.days.preview").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithTag("plan.move.${from.date}").assertDoesNotExist()
    }

    @Test
    fun aRefusalOffersWhatWouldWork() {
        var alternatives = 0
        var cancels = 0
        val refused = PlanEditPreview(
            status = PlanEditStatus.REFUSED,
            title = "Move the threshold run to Sunday",
            message = "Two hard days in a row are too much.",
            limits = emptyList(),
            changes = emptyList(),
            weeks = emptyList(),
            notes = emptyList(),
            alternative = PreviewAlternative("Move it to Friday", PlanEditRequest.Move(from.date, to.date)),
            canApply = false
        )
        show(state.copy(preview = refused), PlanEditActions(onAlternative = { alternatives++ }, onCancel = { cancels++ }))
        compose.onNodeWithText("Two hard days in a row are too much.").assertExists()
        compose.onNodeWithTag("plan.preview.apply").assertDoesNotExist()
        compose.onNodeWithTag("plan.preview.alternative").performClick()
        compose.onNodeWithTag("plan.preview.cancel").performClick()
        assertEquals(1 to 1, alternatives to cancels)
    }

    @Test
    fun aLongListOfWeeksOpens() {
        val eased = PlanEditPreview(
            status = PlanEditStatus.READY,
            title = "Run four days a week",
            message = "This fits your plan.",
            limits = emptyList(),
            changes = emptyList(),
            weeks = (1..6).map { PreviewWeek(it, "Week $it", "50 km", "40 km") },
            notes = emptyList(),
            alternative = null,
            canApply = true
        )
        show(state.copy(preview = eased), PlanEditActions())
        compose.onNodeWithText("Week 4").assertExists()
        compose.onNodeWithText("Week 5").assertDoesNotExist()
        compose.onNodeWithTag("plan.preview.weeks.all").performScrollTo().performClick()
        compose.onNodeWithText("Week 6").assertExists()
        compose.onNodeWithTag("plan.preview.weeks.all").assertDoesNotExist()
    }

    /** #1323: a day held close to what was run lately says why, although nothing had to be eased to fit. */
    @Test
    fun aDayThatWasCutSaysWhyInAReadyPreview() {
        val ready = PlanEditPreview(
            status = PlanEditStatus.READY,
            title = "Move the race",
            message = "This fits your plan.",
            limits = emptyList(),
            changes = listOf(
                PreviewDay(from.date, "Mon", "Easy run, 9 km", "Easy run, 6 km", "Held close.", saysWhy = true),
                PreviewDay(to.date, "Tue", "Easy run, 8 km", "Rest day", "Rebuilt.")
            ),
            weeks = emptyList(),
            notes = emptyList(),
            alternative = null,
            canApply = true
        )
        show(state.copy(preview = ready), PlanEditActions())
        compose.onNodeWithText("Held close.", substring = true).assertExists()
        compose.onNodeWithText("Rebuilt.", substring = true).assertDoesNotExist()
    }

    private companion object {
        const val STEPS = 12
    }
}
