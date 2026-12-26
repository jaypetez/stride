package org.stride.core.data

import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.datastore.SyncNotification
import org.stride.core.model.AthleteProfile

/** #868: demo data must never rewrite the real runner's profile, and it leaves no news about real runs or the real plan on the phone. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DemoModeProfileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun enteringDemoKeepsTheRealProfile() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        // A connected runner with no anchors yet: the demo season's recent race would recalibrate them.
        val mine = AthleteProfile(name = "Real runner", maxHr = 188, restingHr = 50)
        env.prefs.updateProfile(mine)

        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).enter()

        assertTrue(env.holder.isDemo)
        assertEquals(mine, env.prefs.current().profile)
    }

    /** Their links and "Undo" would meet the demo's data; the real plan and its undo are still there after the demo. */
    @Test
    fun enteringDemoWithdrawsTheNewsAboutTheRealRunsAndPlan() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(8)))
        val real = assertNotNull(env.plans.current())
        val news = SyncAnnouncerTest.Notifier()
        val demo = DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher, news = news)
        val withdrawn = listOf(SyncNotification.RUN_SYNCED, SyncNotification.PLAN_CHANGED)

        demo.enter()
        assertEquals(withdrawn, news.cancelled, "the key's own notification stays")
        demo.exit()
        assertEquals(real, env.plans.current())

        news.cancelled.clear()
        demo.enterScenario {}
        assertEquals(withdrawn, news.cancelled)
    }

    @Test
    fun recomputingTheDemoDatabaseKeepsTheRealProfile() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val mine = AthleteProfile(name = "Real runner", maxHr = 188, restingHr = 50)
        env.prefs.updateProfile(mine)
        val demo = DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        env.holder.switchTo(true)

        // The demo database is open but the flag is not written yet (the window `enter()` used to recompute in).
        demo.load(env.db)

        assertEquals(mine, env.prefs.current().profile)
    }
}
