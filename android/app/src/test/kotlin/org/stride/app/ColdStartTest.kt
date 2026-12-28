package org.stride.app

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.stride.core.common.StrideClock
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.AdaptationLog
import org.stride.core.data.plan.AppliedAdaptation
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanChangeRef
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PreviousPlan
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.plan.changeRef
import org.stride.core.data.sync.SyncNews
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.AthleteProfile
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.RecentRun
import org.stride.core.science.plan.ReplanPast
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.ScenarioGoal
import org.stride.core.science.plan.livedPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags

/** #1087: a shortcut, a notification and "Undo" do what they say when Stride was not running. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28, ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE, application = HiltTestApplication::class)
class ColdStartTest {
    private val hilt = HiltAndroidRule(this)
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(compose)

    @Inject lateinit var demoMode: DemoMode

    @Inject lateinit var prefs: UserPreferences

    @Inject lateinit var plans: PlanRepository

    @Inject lateinit var adaptation: PlanAdaptation

    @Inject lateinit var clock: StrideClock

    @Inject lateinit var notifier: AndroidSyncNewsNotifier

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    /** Opens [link] in a new process's first activity and waits for a node with one of [tags]. */
    private fun opens(link: String, vararg tags: String, withPlan: Boolean = false) {
        hilt.inject()
        runBlocking {
            prefs.completeOnboarding(AthleteProfile(name = "Cold", birthYear = 1990), parqFlagged = false)
            demoMode.enter()
            if (withPlan) assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8)))
        }
        val intent = Intent(Intent.ACTION_VIEW, link.toUri(), app, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil("$link shows ${tags.toList()}", 20_000) {
                tags.any { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
            }
        }
    }

    @Test fun todaysSession() = opens("stride://plan/day/today", "session.page")

    /** Without a plan the link says that a check-in needs one. */
    @Test fun theCheckIn() = opens("stride://today/checkin", TestTags.CHECK_IN_SHEET, withPlan = true)

    @Test fun theCoach() = opens("stride://coach", "coach.settings")

    @Test fun theRace() = opens("stride://race", "race.hero", "race.createPlan")

    @Test fun thePlan() = opens("stride://plan", TestTags.PLAN_SCREEN, TestTags.PLAN_CREATE)

    @Test fun theRuns() = opens("stride://progress/runs", TestTags.RUNS_LIST)

    @Test fun theGarminKey() = opens("stride://you/garmin", "connect.open", "connect.key")

    /** A saved plan that changed by itself today: the plan before, and the change. */
    private suspend fun changedPlan(): Pair<TrainingPlan, PlanChangeRef> {
        prefs.completeOnboarding(AthleteProfile(name = "Cold", birthYear = 1990), parqFlagged = false)
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
        val stored = assertNotNull(plans.current())
        val today = clock.today().toString()
        val log = AdaptationLog(lastChange = AppliedAdaptation("gap:$today", AdaptationKind.GAP, today, 2, listOf("A break.")))
        val changed = stored.copy(plan = plan.copy(revision = 2), previous = PreviousPlan(plan, stored.context), adaptation = log)
        assertTrue(plans.update(stored, changed))
        return plan to assertNotNull(plans.current()?.changeRef)
    }

    /** As [changedPlan], for a marathon plan whose longer long runs (#1219) may not all come back yet; [key] is the change's. */
    private suspend fun changedLongRuns(key: String = "gap:${clock.today()}"): PlanChangeRef {
        prefs.completeOnboarding(AthleteProfile(name = "Cold", birthYear = 1990), parqFlagged = false)
        val goal = RaceGoal(
            distance = RaceDistance.MARATHON,
            name = "marathon",
            preferences = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, extraLongRuns = true)
        )
        val scenario = ReplanScenario(ScenarioGoal(goal), 18, 75.0, 50.0, 61, ReplanPast.DONE, seeded = false, todayDone = false)
        val lived = livedPlan(scenario)
        val today = clock.today().toString()
        // The same plan, whole weeks later, so that today is in its 9th or 10th week.
        val shift = DateKeys.daysBetween(lived.asOf, today).floorDiv(7) * 7
        val text = Json.encodeToString(TrainingPlan.serializer(), lived.plan)
            .replace(Regex("""\d{4}-\d{2}-\d{2}""")) { DateKeys.addDays(it.value, shift) }
        val plan = Json.decodeFromString(TrainingPlan.serializer(), text).copy(longRunsNotUntil = DateKeys.addDays(today, 60))
        val context = PlanGuardrailContext(recentRuns = lived.runs.map { RecentRun(DateKeys.addDays(it.date, shift), it.distanceM) })
        val log = AdaptationLog(lastChange = AppliedAdaptation(key, AdaptationKind.GAP, today, 2, listOf("A break.")))
        plans.save(StoredPlan(plan.copy(revision = 2), context, previous = PreviousPlan(plan, context), adaptation = log))
        return assertNotNull(plans.current()?.changeRef)
    }

    /**
     * Two taps before the first is answered: both broadcasts run. The second says that the change is undone, and never that
     * all of the plan is back: only the first knows.
     */
    private fun twoQuickTaps(change: suspend () -> PlanChangeRef): List<UndoneFromNotification> {
        hilt.inject()
        return runBlocking {
            val ref = change()
            List(2) { async { undoFromNotification(ref, adaptation, plans, prefs) } }.awaitAll()
        }
    }

    @Test
    fun twoQuickTapsOnUndoSayItIsUndone() {
        val undone = twoQuickTaps { changedPlan().second }
        assertEquals(setOf(UndoneFromNotification.DONE, UndoneFromNotification.ALREADY), undone.toSet())
    }

    @Test
    fun aSecondTapDoesNotSayThatShorterLongRunsAreAllBack() {
        val undone = twoQuickTaps { changedLongRuns() }
        assertEquals(setOf(UndoneFromNotification.LESS, UndoneFromNotification.ALREADY), undone.toSet())
    }

    /** A stop is not "too late", and says nothing of long runs. No word names a check-in: anyone can read a lock screen. */
    @Test
    fun undoDuringAStopSaysThatThePlanStaysForNow() {
        hilt.inject()
        val (undone, longRuns) = runBlocking {
            val change = changedPlan().second
            adaptation.checkIn(CheckInSymptom.CARDIAC)
            val during = undoFromNotification(change, adaptation, plans, prefs)
            assertEquals(2, plans.current()?.plan?.revision, "nothing is undone")
            adaptation.confirmClearedByClinician()
            val limits = changedLongRuns(key = "long_runs:test")
            during to undoFromNotification(limits, adaptation, plans, prefs)
        }
        assertEquals(UndoneFromNotification.STAYS, undone)
        assertEquals("Your plan stays as it is for now. Open Stride to see why.", app.getString(undone.text))
        assertEquals(UndoneFromNotification.LONG_RUNS, longRuns)
    }

    /** Posts the notification for [change] and taps its "Undo"; returns what the notification says then. */
    private fun tapUndo(change: PlanChangeRef): String {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
        fun posted() = shown.getNotification(AndroidSyncNewsNotifier.notificationId(SyncNotification.PLAN_CHANGED))
        notifier.notify(SyncNews.PlanChanged(change, AdaptationKind.GAP))
        posted().actions.single().actionIntent.send()
        val until = System.nanoTime() + 20_000_000_000
        while (posted().actions.orEmpty().isNotEmpty()) {
            assertTrue(System.nanoTime() < until, "Undo never answered")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        return posted().extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    }

    @Test
    fun undoBringsThePlanBackWithoutAnActivityAndASecondTapChangesNothing() {
        hilt.inject()
        val (before, change) = runBlocking { changedPlan() }
        assertEquals("Nothing was undone", tapUndo(change.copy(key = "vdot:other")), "the plan has changed since")
        assertEquals(2, runBlocking { plans.current() }?.plan?.revision)
        assertEquals("Change undone", tapUndo(change))
        val after = assertNotNull(runBlocking { plans.current() })
        assertEquals(before, after.plan)
        assertNull(after.previous)
        assertEquals("Change undone", tapUndo(change), "a second tap does not take the answer back")
        assertEquals(after, runBlocking { plans.current() })
    }

    @Test
    fun undoIsRefusedInDemoMode() {
        hilt.inject()
        runBlocking {
            prefs.completeOnboarding(AthleteProfile(name = "Cold", birthYear = 1990), parqFlagged = false)
            demoMode.enter()
        }
        assertEquals("Nothing was undone", tapUndo(PlanChangeRef("any", 2, "gap:any")))
    }
}
