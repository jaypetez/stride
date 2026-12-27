package org.stride.feature.fitness

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.SessionRoute
import org.stride.core.shared.review.ReviewNextRow
import org.stride.core.shared.review.ReviewPlanChange
import org.stride.core.shared.review.ReviewSessionRow
import org.stride.core.shared.review.WeekReviewModel
import org.stride.core.testing.MainDispatcherRule
import org.stride.core.ui.Format

/** The week review: moving between weeks, opening what it names, and the picture that is shared. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h2000dp-xhdpi")
class WeekReviewTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun ReceiveTurbine<WeekReviewUiState>.awaitWeek(monday: String): WeekReviewUiState {
        var item = awaitItem()
        while (item.monday != LocalDate.parse(monday)) item = awaitItem()
        return item
    }

    private fun viewModel(fx: DemoDataFixture, weekStart: String?) =
        main.closing(WeekReviewViewModel(weekStart, fx.runReviews, fx.progress, fx.clock))

    @Test
    fun itOpensOnThisWeekAndGoesBackAndForth() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = viewModel(fx, null)
        vm.uiState.test {
            val now = awaitWeek("2026-10-26")
            assertFalse(now.hasNext, "next week has not been run")
            assertTrue(now.hasPrevious)
            assertEquals("2026-10-26", now.review?.weekStart)

            vm.previousWeek()
            val before = awaitWeek("2026-10-19")
            assertTrue(before.hasNext)
            assertEquals("2026-10-19", before.review?.weekStart)
            assertEquals(false, before.review?.inProgress)

            vm.nextWeek()
            awaitWeek("2026-10-26")
            vm.nextWeek()
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anyDayOpensItsMondayAndABrokenDateOpensThisWeek() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        viewModel(fx, "2026-10-14").uiState.test {
            assertEquals("2026-10-12", awaitWeek("2026-10-12").review?.weekStart)
            cancelAndIgnoreRemainingEvents()
        }
        viewModel(fx, "soon").uiState.test {
            assertNotNull(awaitWeek("2026-10-26").review)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private val review = WeekReviewModel(
        weekStart = "2026-10-19",
        weekEnd = "2026-10-25",
        inProgress = false,
        hasPlan = true,
        headline = "You did the whole week as planned.",
        lines = emptyList(),
        keptText = "5 of 5 runs",
        keptFraction = 1.0,
        tiles = emptyList(),
        keySessions = listOf(
            ReviewSessionRow("2026-10-21.0", "2026-10-21", "Threshold", "Done", activityId = 42),
            ReviewSessionRow("2026-10-24.1", "2026-10-24", "Long run", "Not done")
        ),
        vitals = emptyList(),
        records = emptyList(),
        planChanges = emptyList(),
        nextWeekDistanceText = null,
        nextSessions = listOf(ReviewNextRow("2026-10-31.0", "2026-10-31", "Long run", "The long run of the week", null))
    )

    @Test
    fun aSessionOpensItsRunOrItsOwnPage() {
        val runs = mutableListOf<Long>()
        val sessions = mutableListOf<String>()
        var shares = 0
        compose.setContent {
            StrideTheme {
                WeekReviewScreen(
                    state = WeekReviewUiState(
                        isLoading = false,
                        monday = LocalDate.parse("2026-10-19"),
                        thisMonday = LocalDate.parse("2026-10-26"),
                        review = review
                    ),
                    onBack = {},
                    onPrevious = {},
                    onNext = {},
                    onShare = { shares++ },
                    onOpenRun = { runs += it },
                    onOpenSession = { sessions += it }
                )
            }
        }
        compose.onNodeWithTag(weekSessionTag("2026-10-21.0")).performScrollTo().performClick()
        compose.onNodeWithTag(weekSessionTag("2026-10-24.1")).performScrollTo().performClick()
        compose.onNodeWithTag(weekSessionTag("2026-10-31.0")).performScrollTo().performClick()
        assertEquals(listOf(42L), runs)
        assertEquals(listOf("2026-10-24.1", "2026-10-31.0"), sessions)
        compose.onNodeWithTag(WEEK_PREVIOUS_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(WEEK_NEXT_TAG).assertIsEnabled().assertHasClickAction()
        compose.onNodeWithTag(WEEK_SHARE_TAG).performClick()
        assertEquals(1, shares)
    }

    /** While training is stopped next week is one line, with nothing to open. */
    @Test
    fun aStopLeavesOneLineOfNextWeek() {
        compose.setContent {
            StrideTheme {
                WeekReviewScreen(
                    state = WeekReviewUiState(
                        isLoading = false,
                        monday = LocalDate.parse("2026-10-19"),
                        thisMonday = LocalDate.parse("2026-10-26"),
                        review = review.copy(nextSessions = emptyList(), nextWeekNote = "Training is paused.")
                    ),
                    onBack = {},
                    onPrevious = {},
                    onNext = {},
                    onShare = {},
                    onOpenRun = {},
                    onOpenSession = {}
                )
            }
        }
        compose.onNodeWithTag(WEEK_NEXT_NOTE_TAG).performScrollTo().assertTextEquals("Training is paused.")
        compose.onNodeWithTag(weekSessionTag("2026-10-31.0")).assertDoesNotExist()
    }

    @Test
    fun aSessionKeyIsItsDateAndIndex() {
        assertEquals(SessionRoute("2026-10-24", 1), sessionRoute("2026-10-24.1"))
        assertNull(sessionRoute("2026-10-24"))
    }

    @Test
    fun thePictureIsWrittenToTheCacheAndSharedReadOnly() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val image = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
        writeWeekImage(context, image, "2026-10-12")
        val file = writeWeekImage(context, image, "2026-10-19")
        assertEquals(listOf("stride-week-2026-10-19.png"), file.parentFile?.list()?.toList(), "only the last picture is kept")
        assertEquals(context.cacheDir, file.parentFile?.parentFile)
        assertEquals(4, BitmapFactory.decodeFile(file.path).width)

        val uri = Uri.parse("content://${weekImageAuthority(context)}/week-images/${file.name}")
        val chooser = weekShareIntent(uri, file.name, "Share")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = assertNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals("image/png", send.type)
        assertEquals(uri, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertNull(send.getStringExtra(Intent.EXTRA_TEXT), "nothing but the picture")
    }

    /** The plan's stored reasons carry ISO dates and book references; this card says them as the plan's page does. */
    @Test
    fun whatChangedInThePlanIsSaidInPlainWords() {
        val stored = "Low readiness on 2026-10-22: moved (deferral 1 of 2)."
        compose.setContent {
            StrideTheme {
                WeekReviewScreen(
                    state = WeekReviewUiState(
                        isLoading = false,
                        monday = LocalDate.parse("2026-10-19"),
                        thisMonday = LocalDate.parse("2026-10-26"),
                        review = review.copy(planChanges = listOf(ReviewPlanChange("2026-10-22", stored)))
                    ),
                    onBack = {},
                    onPrevious = {},
                    onNext = {},
                    onShare = {},
                    onOpenRun = {},
                    onOpenSession = {}
                )
            }
        }
        compose.onNodeWithText("Low readiness on ${Format.day("2026-10-22")}: moved.").assertExists()
        compose.onNodeWithText(stored).assertDoesNotExist()
    }
}
