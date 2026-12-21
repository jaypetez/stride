package org.stride.core.ui.watch

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.plan.FitWorkout

/** PLAN-069: "Send to watch" shares the session's FIT workout through a FileProvider, with no new permission. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
class SendToWatchTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val intervals = WorkoutSuggestion(
        type = WorkoutType.INTERVAL,
        title = "5 × 3 min I",
        description = "",
        rationale = "",
        steps = listOf(
            SimpleStep(StepKind.WARMUP, StepIntensity.E, durationSec = 900.0),
            RepeatStep(
                5,
                listOf(
                    SimpleStep(StepKind.WORK, StepIntensity.I, durationSec = 180.0, paceRange = StepPaceRange(230.0, 240.0)),
                    SimpleStep(StepKind.RECOVERY, StepIntensity.JOG, durationSec = 180.0)
                )
            ),
            SimpleStep(StepKind.COOLDOWN, StepIntensity.E, durationSec = 600.0)
        )
    )
    private val easyWithoutSteps = intervals.copy(type = WorkoutType.EASY, title = "Easy 40 min", steps = null)

    /** FileProvider caches its roots per authority in a static map; Robolectric moves the cache dir between tests. */
    @Before
    fun forgetFileProviderRoots() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    @Suppress("DEPRECATION") // getParcelableExtra(String) is the only form below API 33
    private fun Intent.inner(): Intent = assertNotNull(getParcelableExtra(Intent.EXTRA_INTENT))

    @Suppress("DEPRECATION")
    private fun Intent.stream(): Uri = assertNotNull(getParcelableExtra(Intent.EXTRA_STREAM))

    private fun assertSharesTheWorkout(chooser: Intent) {
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.inner()
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/vnd.ant.fit", send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0, "the receiving app gets a read grant")
        assertTrue(send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0, "and no write grant")
        val uri = send.stream()
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.workoutfiles", uri.authority)
        assertEquals(uri, send.clipData?.getItemAt(0)?.uri)
        assertTrue(uri.path!!.endsWith("/2026-07-14-5-x-3-min-i.fit"), "${uri.path}")
        val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
        assertContentEquals(FitWorkout.encode(intervals, "2026-07-14"), bytes, "the shared file is the engine's FIT bytes")
    }

    @Test
    fun theShareIsAFitFileThroughTheFileProvider() {
        assertSharesTheWorkout(assertNotNull(workoutShare(context, intervals, "2026-07-14", "Send")))
        assertNull(workoutShare(context, easyWithoutSteps, "2026-07-14", "Send"), "no workout, no file")
    }

    @Test
    fun theShareNeedsNoPermission() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions?.toList().orEmpty()
        assertTrue(requested.none { p -> listOf("STORAGE", "MEDIA", "USB", "BLUETOOTH").any { p.contains(it) } }, "$requested")
    }

    @Test
    fun aSessionWithoutStepsOffersNothing() {
        compose.setContent { StrideTheme { SendToWatchButton(easyWithoutSteps, "2026-07-14") } }
        compose.onAllNodesWithTag(SEND_TO_WATCH_TAG).assertCountEquals(0)
    }

    @Test
    fun theButtonExplainsTheUsbCopyThenShares() {
        compose.setContent { StrideTheme { SendToWatchButton(intervals, "2026-07-14") } }
        compose.onNodeWithText("Send to watch").performClick()
        compose.onNodeWithText("GARMIN/NewFiles", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(SEND_TO_WATCH_SHARE_TAG).performClick()
        compose.waitUntil(5_000) { shadowOf(compose.activity).peekNextStartedActivity() != null }
        assertSharesTheWorkout(assertNotNull(shadowOf(compose.activity).nextStartedActivity))
        compose.waitForIdle()
        compose.onAllNodesWithTag(SEND_TO_WATCH_SHARE_TAG).assertCountEquals(0)
    }
}
