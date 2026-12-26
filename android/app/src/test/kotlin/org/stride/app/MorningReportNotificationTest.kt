package org.stride.app

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.stride.core.shared.morning.MorningReport
import org.stride.core.testing.ScreenshotDefaults

/** The morning report's buttons: what they open, and that a safety stop leaves no workout and no way to one. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28, ScreenshotDefaults.SDK], application = Application::class)
class MorningReportNotificationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val notifier = AndroidMorningReportNotifier(app)
    private val report = MorningReport("2026-12-24", true, "Readiness 82 · High", "7h 12m sleep. Today: Tempo 6 km.", planSession = true)

    @Before
    fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun post(report: MorningReport): Notification {
        notifier.notify(report)
        return shadowOf(app.getSystemService(NotificationManager::class.java))
            .getNotification(AndroidMorningReportNotifier.NOTIFICATION_ID)
    }

    private fun Notification.links(): List<Pair<String, String>> = actions.orEmpty().map { action ->
        val pending = shadowOf(action.actionIntent)
        assertTrue(pending.isActivity, "a button must open the app itself, or it does nothing with the app closed")
        val intent = pending.savedIntent
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(app.packageName, intent.`package`)
        assertTrue(intent.getBooleanExtra(AndroidMorningReportNotifier.EXTRA_DISMISS, false))
        action.title.toString() to intent.dataString.orEmpty()
    }

    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TITLE).toString() + " " +
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT) + " " + extras.getCharSequence(Notification.EXTRA_TEXT)

    @Test
    fun offersTheSessionTheCheckInAndTheCoach() {
        val posted = post(report)
        assertEquals(
            listOf(
                "Open session" to "stride://plan/day/2026-12-24",
                "Check in" to "stride://today/checkin",
                "Ask coach" to "stride://coach"
            ),
            posted.links()
        )
        val tap = shadowOf(posted.contentIntent).savedIntent
        assertEquals("stride://today", tap.dataString)
        assertFalse(tap.hasExtra(AndroidMorningReportNotifier.EXTRA_DISMISS))
    }

    @Test
    fun aLockScreenThatHidesContentShowsNoSessionAndNoNumber() {
        val posted = post(report)
        assertEquals(Notification.VISIBILITY_PRIVATE, posted.visibility)
        val shown = posted.publicVersion
        assertEquals("Your morning report is ready", shown.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(null, shown.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(0, shown.actions.orEmpty().size)
    }

    @Test
    fun withoutAPlannedSessionThereIsNoneToOpen() {
        assertEquals(listOf("Check in", "Ask coach"), post(report.copy(planSession = false)).links().map { it.first })
    }

    @Test
    fun aHaltedPlanShowsNoWorkout() {
        val halted = post(report.copy(planSession = false, halted = true, body = "7h 12m sleep. Chest pain is a red flag."))
        assertEquals(listOf("Check in"), halted.links().map { it.first })
        assertTrue("Coaching is paused today Open Stride to see why." in halted.text(), halted.text())
        assertFalse("Chest pain" in halted.text(), "no reason on the lock screen")
        assertFalse("Readiness" in halted.text())
    }
}
