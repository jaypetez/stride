package org.stride.app

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.PlanChangeRef
import org.stride.core.data.sync.SyncNews
import org.stride.core.datastore.SyncNotification
import org.stride.core.model.UnitSystem
import org.stride.core.testing.ScreenshotDefaults

/** #1087: channels, texts, links, buttons and the lock screen, on the oldest and the newest Android Stride runs on. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28, ScreenshotDefaults.SDK], application = Application::class)
class SyncNewsNotificationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val notifier = AndroidSyncNewsNotifier(app)
    private val change = PlanChangeRef("plan-1", 3, "gap:2026-11-09")
    private val run = SyncNews.RunSynced(42, 10_000.0, UnitSystem.METRIC, runs = 1, session = "Easy run (45 min)")
    private val all = listOf(
        run,
        run.copy(runs = 3, session = null),
        run.copy(distanceM = null, session = null),
        SyncNews.PlanChanged(change, AdaptationKind.GAP),
        SyncNews.PlanChanged(change, AdaptationKind.CHECKPOINT_RAISE),
        SyncNews.PlanChanged(change, AdaptationKind.EASED),
        SyncNews.KeyExpires(LocalDate.parse("2026-12-31"), expired = false),
        SyncNews.KeyExpires(LocalDate.parse("2026-12-01"), expired = true)
    )

    @Before
    fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun shown(kind: SyncNotification): Notification? =
        shadowOf(manager).getNotification(AndroidSyncNewsNotifier.notificationId(kind))

    private fun post(news: SyncNews): Notification {
        notifier.notify(news)
        return checkNotNull(shown(news.kind))
    }

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    private fun Notification.link(): String? = shadowOf(contentIntent).savedIntent.also {
        assertEquals(Intent.ACTION_VIEW, it.action)
        assertEquals(app.packageName, it.`package`)
    }.dataString

    /** Robolectric skips an SDK that the build does not enable without a word: this fails instead. */
    @Test
    fun theOldestAndroidReallyRuns() {
        assertTrue("28" in System.getProperty("robolectric.enabledSdks").orEmpty().split(','))
        println("notification tests ran on SDK ${android.os.Build.VERSION.SDK_INT}")
    }

    @Test
    fun aRunSaysHowFarAndWhichSessionAndOpensItself() {
        val one = post(run)
        assertTrue(one.title().startsWith("Run synced: 10"), one.title())
        assertEquals("It counts as your planned session: Easy run (45 min)", one.text())
        assertEquals("stride://progress/runs/42", one.link())
        val more = post(run.copy(runs = 3, session = null))
        assertEquals("3 runs synced", more.title())
        assertEquals("stride://progress/runs", more.link())
        assertEquals("stride://progress/runs", post(run.copy(activityId = -7)).link(), "no link can name a Health Connect run")
    }

    @Test
    fun aPlanChangeOffersUndoForExactlyThatChange() {
        val posted = post(SyncNews.PlanChanged(change, AdaptationKind.GAP))
        assertEquals("stride://plan", posted.link())
        val undo = posted.actions.single()
        assertEquals("Undo", undo.title.toString())
        val pending = shadowOf(undo.actionIntent)
        assertTrue(pending.isBroadcast)
        assertEquals(UndoPlanReceiver::class.java.name, pending.savedIntent.component?.className)
        assertEquals(change, UndoPlanReceiver.changeOf(pending.savedIntent))
        assertNull(UndoPlanReceiver.changeOf(Intent()))

        notifier.notifyUndone(UndoneFromNotification.REFUSED)
        val answer = checkNotNull(shown(SyncNotification.PLAN_CHANGED))
        assertEquals("Nothing was undone", answer.title())
        assertEquals(0, answer.actions.orEmpty().size, "nothing left to undo")
    }

    @Test
    fun anEasedPlanIsNotAnnouncedAsARaise() {
        assertEquals(
            "The next weeks were made easier for now. Your paces stay the same.",
            post(SyncNews.PlanChanged(change, AdaptationKind.EASED)).text()
        )
    }

    @Test
    fun theKeyOpensTheGarminPage() {
        assertEquals("stride://you/garmin", post(SyncNews.KeyExpires(LocalDate.parse("2026-12-31"), expired = false)).link())
    }

    @Test
    fun eachKindHasItsChannelAndALockScreenShowsOnlyItsName() {
        for (news in all) {
            val posted = post(news)
            assertEquals(AndroidSyncNewsNotifier.channelId(news.kind), posted.channelId)
            assertEquals(Notification.VISIBILITY_PRIVATE, posted.visibility)
            val public = posted.publicVersion
            assertEquals(manager.getNotificationChannel(posted.channelId).name.toString(), public.title())
            assertNull(public.text())
            assertEquals(0, public.actions.orEmpty().size)
        }
        assertEquals(3, manager.notificationChannels.size)
    }

    @Test
    fun noNotificationSaysAnythingAboutHealth() {
        val words = Regex("pain|ill|sick|fever|symptom|injur|hurt|chest|knee|heart|check-in", RegexOption.IGNORE_CASE)
        for (news in all) {
            val said = post(news).let { it.title() + " " + it.text() }
            assertFalse(words.containsMatchIn(said), said)
        }
    }

    @Test
    fun deletingAllDataTakesThemAway() = runTest {
        all.forEach(notifier::notify)
        notifier.clean()
        for (kind in SyncNotification.entries) assertNull(shown(kind))
    }
}
