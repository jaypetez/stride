package org.stride.core.data

import kotlin.test.assertEquals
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
import org.stride.core.model.AthleteProfile

/** #868: demo data must never rewrite the real runner's profile. */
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
