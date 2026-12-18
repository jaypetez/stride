package org.stride.core.data

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
import org.stride.core.science.model.RaceDistance

/** #911: a plan made, re-planned or deleted in demo mode never replaces the real plan or the profile's race goal. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DemoModePlanTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun aPlanMadeInDemoLeavesTheRealPlanAndRaceGoal() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val race = PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"), goalTimeSec = 6000.0)
        assertIs<PlanResult.Created>(env.plans.create(race))
        val real = assertNotNull(env.plans.current())
        val goal = assertNotNull(env.prefs.current().profile.raceGoal)
        val demo = DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)

        demo.enter()
        assertNull(env.plans.current(), "demo starts without a plan of its own")
        val made = assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))))
        assertEquals(made.plan, env.plans.current()?.plan, "demo shows the plan made in demo")
        assertNotEquals(real.plan, made.plan)
        assertEquals(goal, env.prefs.current().profile.raceGoal, "a demo race plan keeps the real race goal")
        env.adaptation.replanNow("demo")
        demo.exit()

        assertEquals(real, env.plans.current())
        assertEquals(goal, env.prefs.current().profile.raceGoal)

        demo.enter()
        assertNull(env.plans.current(), "a new demo session does not bring back the last demo plan")
    }

    @Test
    fun deletingThePlanInDemoKeepsTheRealPlan() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        val real = assertNotNull(env.plans.current())
        val demo = DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)

        demo.enter()
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))))
        env.plans.delete()
        assertNull(env.plans.current())
        demo.exit()

        assertEquals(real, env.plans.current())
    }
}
