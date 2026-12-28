package org.stride.core.ui.checkin

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold
import org.stride.core.ui.TestTags

/** What a check-in that still holds says and offers (#1134, #1135). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
class CheckInHoldCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private val actions =
        CheckInHoldActions({ done += "cleared" }, { done += "back" }, { done += "deleted" }, { done += "again" }) {
            done +=
                "saved"
        }

    private fun show(
        symptom: IllnessKind?,
        today: String = DAY,
        canTakeBack: Boolean = false,
        painToo: Boolean = false,
        unsaved: Boolean = false,
        fontScale: Float = 1f,
        direction: LayoutDirection = LayoutDirection.Ltr
    ) {
        val hold = symptom?.let { assertNotNull(checkInHold(CheckInAnswer(it, DAY, DAY), today)) }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
                LocalLayoutDirection provides direction
            ) {
                StrideTheme {
                    Surface {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            CheckInHoldCard(
                                hold,
                                unreadable = symptom == null,
                                canTakeBack = canTakeBack,
                                painToo = painToo,
                                unsaved = unsaved,
                                actions = actions
                            )
                        }
                    }
                }
            }
        }
    }

    private fun gone(tag: String) = assertTrue(compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty(), "$tag is shown")

    /** Pain on the same day shortens the run further, so the illness's 45 minutes would be wrong. */
    @Test
    fun withPainTooTheCardNamesNoMinutes() {
        show(IllnessKind.ABOVE_NECK, painToo = true)
        compose.onNodeWithText("Hard sessions wait until this ends.", substring = true).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("minute", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aCardiacStopEndsOnlyInItsOwnDialog() {
        show(IllnessKind.CARDIAC)
        compose.onNodeWithText("Training is paused").assertIsDisplayed()
        compose.onNodeWithText("chest pain, dizziness", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Thu 24 Dec", substring = true).assertIsDisplayed()
        compose.onNodeWithText("does not end by itself", substring = true).assertIsDisplayed()
        val words = compose.onNodeWithText(EMERGENCY, substring = true).fetchSemanticsNode()
        assertEquals(EMERGENCY, words.config[SemanticsProperties.Text].first().text, "what to do now is said first")
        val button = compose.onNodeWithTag(TestTags.CHECK_IN_CLEARED).fetchSemanticsNode()
        assertTrue(words.boundsInRoot.bottom <= button.boundsInRoot.top, "before any button")
        gone(TestTags.CHECK_IN_TAKE_BACK)
        gone(TestTags.CHECK_IN_DELETE)
        compose.onNodeWithText("It is deleted when you confirm", substring = true).assertIsDisplayed()

        compose.onNodeWithTag(TestTags.CHECK_IN_CLEARED).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(emptyList(), done, "it asks first")
        compose.onNodeWithText("Cancel").performClick()
        gone(TestTags.CHECK_IN_CONFIRM)
        assertEquals(emptyList(), done)
        compose.onNodeWithTag(TestTags.CHECK_IN_CLEARED).performClick()
        compose.onNodeWithTag(TestTags.CHECK_IN_CONFIRM).performClick()
        assertEquals(listOf("cleared"), done)
    }

    /** #1322: a stop in memory only never says that it is saved, and can be saved from here. */
    @Test
    fun aStopThatIsNotSavedSaysSoAndCanBeSaved() {
        show(IllnessKind.CARDIAC, unsaved = true)
        compose.onNodeWithText("Your answer is saved", substring = true).assertDoesNotExist()
        compose.onNodeWithText("If you close Stride now, it is lost", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.CHECK_IN_SAVE).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("saved"), done)
    }

    @Test
    fun aMistakeIsItsOwnAction() {
        show(IllnessKind.CARDIAC, canTakeBack = true)
        compose.onNodeWithText("I tapped this by mistake").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("back"), done)
    }

    @Test
    fun aFeverSaysWhenItEndsAndCanBeDeleted() {
        show(IllnessKind.SYSTEMIC)
        compose.onNodeWithText("No running for now").assertIsDisplayed()
        compose.onNodeWithText(EMERGENCY, substring = true).assertDoesNotExist()
        compose.onNodeWithText("Rest until the end of Fri 25 Dec", substring = true).assertIsDisplayed()
        compose.onNodeWithText("This ends after Sun 27 Dec", substring = true).assertIsDisplayed()
        gone(TestTags.CHECK_IN_CLEARED)
        compose.onNodeWithTag(TestTags.CHECK_IN_DELETE).performClick()
        assertEquals(emptyList(), done, "it asks first")
        compose.onNodeWithTag(TestTags.CHECK_IN_CONFIRM).performClick()
        assertEquals(listOf("deleted"), done)
    }

    @Test
    fun anUnreadableAnswerAsksAgain() {
        show(symptom = null)
        compose.onNodeWithText("Please check in again").assertIsDisplayed()
        // It may hide a warning sign: when to call for help comes first, once.
        val help = compose.onNodeWithText("If you have chest pain, dizziness, fainting or a racing heart now", substring = true)
        val text = compose.onNodeWithText("could not read your last health check-in", substring = true)
        assertTrue(help.getUnclippedBoundsInRoot().top < text.getUnclippedBoundsInRoot().top)
        compose.onAllNodesWithText("emergency number", substring = true).assertCountEquals(1)
        compose.onNodeWithTag(TestTags.CHECK_IN_AGAIN).performClick()
        assertEquals(listOf("again"), done)
        gone(TestTags.CHECK_IN_DELETE)
    }

    @Test
    fun everyActionCanBeReachedWithLargeTextRightToLeft() {
        show(IllnessKind.CARDIAC, canTakeBack = true, fontScale = 2f, direction = LayoutDirection.Rtl)
        for (tag in listOf(TestTags.CHECK_IN_CLEARED, TestTags.CHECK_IN_TAKE_BACK)) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
    }

    private companion object {
        /** A Thursday. */
        const val DAY = "2026-12-24"
        const val EMERGENCY = "If you have these symptoms now, call your local emergency number."
    }
}
