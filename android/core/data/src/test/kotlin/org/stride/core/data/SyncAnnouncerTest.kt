package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.changeRef
import org.stride.core.data.sync.SyncAnnouncer
import org.stride.core.data.sync.SyncNews
import org.stride.core.data.sync.SyncNewsNotifier
import org.stride.core.database.toEntity
import org.stride.core.datastore.SyncNotification
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planSessions

/** #1087: what a background sync tells, when, and that nothing about the runner's health is in it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncAnnouncerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    internal class Notifier : SyncNewsNotifier {
        var allowed = true
        var open = false
        val posted = mutableListOf<SyncNews>()
        val cancelled = mutableListOf<SyncNotification>()

        override fun canNotify() = allowed

        override fun isAppOpen() = open

        var onNotify: () -> Unit = {}

        override fun notify(news: SyncNews) {
            onNotify()
            posted += news
        }

        override fun cancel(kind: SyncNotification) {
            cancelled += kind
        }
    }

    private val notifier = Notifier()

    private fun TestScope.env() = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)

    private fun TestEnv.announcer() = SyncAnnouncer(holder, prefs, secrets, plans, progress, adaptation, clock, notifier)

    private suspend fun TestEnv.turnOn(vararg kinds: SyncNotification) =
        kinds.forEach { prefs.setSyncNotification(it, true, clock.now().epochSecond) }

    /** A plan, and its first session run this morning; the switch was turned on when the plan was made. */
    private suspend fun TestEnv.ranTheFirstSession(): String {
        clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
        turnOn(SyncNotification.RUN_SYNCED)
        val first = planSessions(plan).first { (it.session.targetDistanceM ?: 0.0) > 0 }
        val run = planRuns(plan, LocalDate.parse(first.date).plusDays(1)).first()
        clock.instant = Instant.ofEpochSecond(run.startEpochSec + 3 * 3600)
        db.activityDao().upsert(listOf(run.toEntity(clock.zone())))
        progress.refresh()
        return first.session.title
    }

    @Test
    fun aNewRunIsToldOnceWithItsSession() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val session = env.ranTheFirstSession()
        val news = env.announcer()
        news.announce(matched = false)
        assertEquals(emptyList(), notifier.posted, "the sync failed: not matched yet")

        news.announce(matched = true)
        val told = assertIs<SyncNews.RunSynced>(notifier.posted.single())
        assertEquals(session, told.session)
        assertEquals(1, told.runs)
        assertEquals(UnitSystem.METRIC, told.units)
        assertTrue((told.distanceM ?: 0.0) > 0)
        news.announce(matched = true)
        assertEquals(1, notifier.posted.size, "not twice")

        // Garmin's copy of the run the phone recorded has another id and starts a few seconds later.
        val stored = assertNotNull(env.db.activityDao().get(told.activityId))
        env.db.activityDao().upsert(listOf(stored.copy(id = 999_999, startEpochSec = stored.startEpochSec + 20)))
        news.announce(matched = true)
        assertEquals(1, notifier.posted.size, "the same run from the other source")
    }

    /** The demo withdrew the news just before this was posted. */
    @Test
    fun newsPostedWhileADemoStartsIsTakenAway() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        env.ranTheFirstSession()
        notifier.onNotify = { env.holder.switchTo(true) }
        env.announcer().announce(matched = true)
        assertEquals(1, notifier.posted.size)
        assertEquals(listOf(SyncNotification.RUN_SYNCED, SyncNotification.PLAN_CHANGED), notifier.cancelled)
    }

    @Test
    fun nothingIsToldWithoutTheSwitchThePermissionOrInDemoMode() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        env.ranTheFirstSession()
        val news = env.announcer()
        val watermark = env.prefs.syncMemory.told()

        notifier.allowed = false
        news.announce(true)
        notifier.allowed = true
        env.prefs.setDemoMode(true)
        news.announce(true)
        env.prefs.setDemoMode(false)
        assertEquals(watermark, env.prefs.syncMemory.told(), "nothing counts as told")

        env.prefs.setSyncNotification(SyncNotification.RUN_SYNCED, false, 0)
        news.announce(true)
        assertEquals(emptyList(), notifier.posted)

        // With Stride on screen the runner sees the run: it is not told later either.
        env.prefs.setSyncNotification(SyncNotification.RUN_SYNCED, true, checkNotNull(watermark.runsUntilEpochSec))
        notifier.open = true
        news.announce(true)
        notifier.open = false
        news.announce(true)
        assertEquals(emptyList(), notifier.posted)
    }

    @Test
    fun aHistoryThatFillsInIsNotNews() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        env.turnOn(SyncNotification.RUN_SYNCED)
        val before = env.clock.instant
        env.ranTheFirstSession()
        env.clock.instant = env.clock.instant.plusSeconds(5 * 86_400)
        env.announcer().announce(true)
        assertEquals(emptyList(), notifier.posted, "the run is days old; the switch was on since $before")
    }

    @Test
    fun aDayACheckInHoldsNamesNoSession() = runTest(UnconfinedTestDispatcher()) {
        for (hold in listOf("illness", "pain", "stop")) {
            val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.newFolder(hold))
            env.ranTheFirstSession()
            when (hold) {
                "illness" -> env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
                "pain" -> env.adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false))
                else -> env.adaptation.checkIn(CheckInSymptom.CARDIAC)
            }
            notifier.posted.clear()
            env.announcer().announce(true)
            assertNull(assertIs<SyncNews.RunSynced>(notifier.posted.single()).session, hold)
        }
    }

    /** Week 1 run in full, four days off, running again on Nov 13: the plan is eased by itself. */
    private suspend fun TestEnv.planEased() {
        clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
        val runs = planRuns(plan, LocalDate.parse("2026-11-09"))
        val back = runs.first().copy(id = 7001, startEpochSec = LocalDate.parse("2026-11-13").atTime(7, 0).toEpochSecond(ZoneOffset.UTC))
        db.activityDao().upsert((runs + back).map { it.toEntity(clock.zone()) })
        clock.instant = Instant.parse("2026-11-13T18:00:00Z")
        progress.refresh()
        assertNotNull(assertNotNull(adaptation.adapt()).applied)
    }

    @Test
    fun aPlanChangeIsToldOnceOnItsDay() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        env.turnOn(SyncNotification.PLAN_CHANGED)
        env.planEased()
        val news = env.announcer()
        news.announce(matched = false)
        val told = assertIs<SyncNews.PlanChanged>(notifier.posted.single())
        assertEquals(env.plans.current()?.changeRef, told.change)
        assertEquals(AdaptationKind.GAP, told.because)
        news.announce(matched = true)
        assertEquals(1, notifier.posted.size)
        assertFalse("days without running" in told.toString(), "never the plan's own reasons")
    }

    @Test
    fun anOldChangeOrOneUnderASafetyStopIsNotTold() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        env.turnOn(SyncNotification.PLAN_CHANGED)
        env.planEased()
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        env.announcer().announce(true)
        assertEquals(emptyList(), notifier.posted)
        env.adaptation.confirmClearedByClinician()
        env.clock.instant = Instant.parse("2026-11-14T08:00:00Z")
        env.announcer().announce(true)
        assertEquals(emptyList(), notifier.posted)
    }

    @Test
    fun theKeyIsToldAWeekBeforeOnceAndTakenBackWithANewKey() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        env.turnOn(SyncNotification.KEY_EXPIRES)
        val news = env.announcer()
        val expiry = env.clock.today().plusDays(SyncAnnouncer.KEY_WARNING_DAYS + 1)
        env.secrets.saveGarminKey("key", expiry)
        news.announce(false)
        assertEquals(emptyList(), notifier.posted, "more than a week left")

        env.clock.instant = env.clock.instant.plusSeconds(86_400)
        notifier.open = true
        news.announce(false)
        assertEquals(emptyList(), notifier.posted)
        notifier.open = false
        news.announce(false)
        news.announce(false)
        assertEquals(listOf<SyncNews>(SyncNews.KeyExpires(expiry, expired = false)), notifier.posted, "once, also after the app was open")

        notifier.cancelled.clear()
        env.secrets.saveGarminKey("new key", env.clock.today().plusYears(1))
        news.announce(true)
        assertEquals(listOf(SyncNotification.KEY_EXPIRES), notifier.cancelled)

        env.secrets.saveGarminKey("old key", env.clock.today().minusDays(1))
        news.announce(false)
        assertEquals(true, assertIs<SyncNews.KeyExpires>(notifier.posted.last()).expired)
    }
}
