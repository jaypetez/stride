package org.stride.feature.debug

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.Optional
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toEntity
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.RaceDistance
import org.stride.core.testing.FakeStrideClock

/** Scenarios on the app's real databases and files: they load, and the real data comes back exactly as it was. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScenarioIsolationTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var env: Env

    @Before
    fun setUp() {
        env = Env()
    }

    @After
    fun tearDown() {
        env.holder.db.close()
        scope.cancel()
    }

    private class FakeMorningReport : MorningReportScheduling {
        val calls = mutableListOf<String>()

        override fun schedule(minuteOfDay: Int) {
            calls += "schedule $minuteOfDay"
        }

        override fun ensureScheduled(minuteOfDay: Int) {
            calls += "ensure $minuteOfDay"
        }

        override fun scheduleNext(at: Instant, windowStart: Instant) = Unit

        override fun cancel() {
            calls += "cancel"
        }
    }

    private inner class Env {
        val context: Context = ApplicationProvider.getApplicationContext()
        val clock = FakeStrideClock()
        val holder = DatabaseHolder.forContext(context, initialDemo = false)
        val realPrefsFile = File(tmp.root, "real.preferences_pb")
        val planFile = File(tmp.root, "plan.preferences_pb")
        val scenarioStore = store(File(tmp.root, "scenario.preferences_pb"))
        val overlay = ScenarioPrefs(scenarioStore) { holder.switchTo(true) }
        val realStore = store(realPrefsFile)
        val prefs = UserPreferences(overlay.over(realStore))
        val recomputer = ScienceMetricsRecomputer(holder, prefs, clock, Dispatchers.Default)
        val plans = PlanRepository(store(planFile), holder, prefs, clock, recomputer, Dispatchers.Default)
        val progress = PlanProgressRepository(plans, holder, clock, recomputer, Dispatchers.Default)
        val adaptation = PlanAdaptation(plans, progress, holder, clock, recomputer, Dispatchers.Default)
        val report = FakeMorningReport()
        val scenarios =
            LoadedScenarios(overlay, clock, { plans }, { progress }, { adaptation }, { report }, Dispatchers.Default)
        val rowsSeen = mutableListOf<String?>()
        val rows = DemoRows { target ->
            assertTrue(target.db === holder.db && target.db.activityDao().count() > 0, "rows come after the activities")
            rowsSeen += target.scenario
        }
        val demo =
            DemoMode(context, holder, prefs, clock, recomputer, Dispatchers.IO, setOf(rows), Optional.of(scenarios))
        val switch = DemoSwitch(demo, scenarios, overlay, scope)

        fun store(file: File): DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = scope) { file }

        suspend fun enter(scenario: DemoScenario) {
            switch.enter(scenario).join()
            assertEquals(DemoSwitchState(active = scenario), switch.state.first())
        }
    }

    private suspend fun seedRealData() {
        env.prefs.completeOnboarding(AthleteProfile(name = "Real runner", maxHr = 180), parqFlagged = false)
        env.prefs.setUnitSystem(UnitSystem.IMPERIAL)
        env.prefs.setMorningReportEnabled(true)
        val start = env.clock.now().epochSecond
        val runs = (1L..6L).map { n ->
            Activity(
                id = n, name = "Mine $n", sport = SportType.RUN, startEpochSec = start - n * 2 * 86_400, timeZone = "UTC",
                durationSec = 2_400.0, movingTimeSec = 2_400.0, distanceM = 7_000.0, elevationGainM = 20.0, avgHr = 140.0, maxHr = 155.0,
                avgSpeedMps = 2.9, maxSpeedMps = 3.4, avgCadenceSpm = 166.0, calories = 480.0, source = DataSource.GARMIN
            )
        }
        env.holder.db.activityDao().upsert(runs.map { it.toEntity(env.clock.zone()) })
        env.holder.db.wellnessDao().upsert(listOf(DailyWellness(date = "2026-10-31", restingHr = 51).toEntity()))
        env.recomputer.recompute(null, null)
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        env.progress.refresh()
    }

    private suspend fun rows(db: StrideDatabase): List<Any> = listOf(
        db.activityDao().allChronological(),
        db.wellnessDao().all(),
        db.metricsDao().allDailyLoads(),
        db.metricsDao().allActivityMetrics(),
        db.raceDao().allResults()
    )

    @Test
    fun leavingAScenarioBringsBackExactlyTheRealData() = runBlocking {
        seedRealData()
        val rowsBefore = rows(env.holder.db)
        val planBefore = assertNotNull(env.plans.current())
        val settingsBefore = env.prefs.current()
        val prefsBytes = env.realPrefsFile.readBytes()
        val planBytes = env.planFile.readBytes()

        env.enter(DemoScenario.LOADED)
        assertTrue(env.holder.isDemo && env.prefs.current().demoMode)
        assertNotEquals(settingsBefore.profile.name, env.prefs.current().profile.name)
        assertEquals(UnitSystem.IMPERIAL, env.prefs.current().unitSystem, "the scenario starts in the runner's own units")
        assertEquals("plan-demo-loaded", env.plans.current()?.plan?.id)

        // Everything a tester may change in the demo.
        env.prefs.setUnitSystem(UnitSystem.METRIC)
        env.prefs.updateProfile(AthleteProfile(name = "Changed"))
        env.prefs.setMorningReportEnabled(false)
        env.prefs.setRouteTrimM(500)
        env.adaptation.undo()
        env.plans.delete()
        env.holder.db.activityDao().upsert(emptyList())

        // From one scenario straight into another, then out.
        env.enter(DemoScenario.NEW_USER)
        assertNull(env.plans.current(), "a new runner has no plan")
        assertEquals(7, env.holder.db.activityDao().count())
        env.demo.exit()

        assertFalse(env.holder.isDemo)
        assertEquals(settingsBefore, env.prefs.current())
        assertEquals(planBefore, env.plans.current())
        assertEquals(rowsBefore, rows(env.holder.db))
        assertContentEquals(prefsBytes, env.realPrefsFile.readBytes(), "the preferences file is untouched")
        assertContentEquals(planBytes, env.planFile.readBytes(), "the plan file is untouched")
        assertFalse(env.context.getDatabasePath(StrideDatabase.DEMO_NAME).exists(), "the demo database is gone")
        assertEquals(listOf("ensure ${settingsBefore.morningReportMinute}"), env.report.calls, "the real report is scheduled again")
        assertEquals(listOf<String?>("loaded", "new-user"), env.rowsSeen)
    }

    @Test
    fun aScenarioOnAFreshInstallLeavesTheAppNotSetUp() = runBlocking {
        env.enter(DemoScenario.NEW_USER)
        assertTrue(env.prefs.current().onboardingComplete)
        env.switch.exit().join()
        assertFalse(env.prefs.current().onboardingComplete)
        assertFalse(env.prefs.current().demoMode)
        assertFalse(env.realPrefsFile.exists(), "nothing was ever written to the real preferences")
    }

    @Test
    fun theOrdinaryDemoIsLeftTooWhenAScenarioReplacedIt() = runBlocking {
        env.prefs.completeOnboarding(AthleteProfile(name = "Real runner"), parqFlagged = false)
        env.demo.enter()
        assertEquals(listOf<String?>(null), env.rowsSeen, "the ordinary demo gets the extra rows too")
        env.enter(DemoScenario.NEW_USER)
        env.demo.exit()
        assertFalse(env.holder.isDemo)
        assertFalse(env.prefs.current().demoMode)
        assertEquals("Real runner", env.prefs.current().profile.name)
    }

    @Test
    fun everyScenarioLoadsThroughTheRealPipeline() = runBlocking {
        for (scenario in DemoScenario.entries) {
            env.enter(scenario)
            assertTrue(env.holder.db.metricsDao().allDailyLoads().isNotEmpty(), scenario.id)
            val summary = env.progress.refresh()
            if (scenario == DemoScenario.NEW_USER) {
                assertNull(summary)
            } else {
                assertNotNull(summary, scenario.id)
                assertTrue(summary.completed > 30 && summary.missed > 0 && summary.partial > 0, "${scenario.id}: $summary")
                assertEquals(scenario == DemoScenario.PLAN_FINISHED, summary.pending == 0, "${scenario.id}: $summary")
            }
            if (scenario == DemoScenario.ILL) {
                val view = assertNotNull(env.adaptation.state.first()?.today, "the check-in is already in")
                assertTrue(view.changes.isNotEmpty() || view.reasons.isNotEmpty())
            }
        }
        env.demo.exit()
    }

    @Test
    fun aRestartKeepsTheScenarioAndNeverPairsItWithTheRealDatabase() = runBlocking {
        env.enter(DemoScenario.LOADED)
        val plan = env.plans.current()
        val progress = env.progress.progress.first()?.entries

        // A new process: the real database is open, and only the files know that a scenario is on.
        env.holder.switchTo(false)
        val overlay = ScenarioPrefs(env.scenarioStore) { env.holder.switchTo(true) }
        val prefs = UserPreferences(overlay.over(env.realStore))
        assertTrue(prefs.current().demoMode)
        assertTrue(env.holder.isDemo, "the first read of a scenario's preferences opens the demo database")

        assertNull(env.plans.current(), "demo plans live in memory")
        env.demo.restore()
        assertEquals(plan, env.plans.current())
        assertEquals(progress, env.progress.progress.first()?.entries)
        env.demo.exit()
    }

    @Test
    fun onlyExactLinksDoAnything() {
        assertEquals("loaded", DemoSwitch.scenarioName("stride://debug/demo/loaded"))
        listOf(
            "stride://debug",
            "stride://debug/demo",
            "stride://debug/demo/",
            "stride://debug/demo/loaded/x",
            "stride://debug/wipe/loaded",
            "stride://debug/demo/loaded?x=1",
            "stride://debug/demo/loaded#x",
            "stride://user@debug/demo/loaded",
            "https://debug/demo/loaded",
            "stride://today",
            "not a link",
            ""
        ).forEach { assertNull(DemoSwitch.scenarioName(it), it) }
        assertFalse(env.switch.intercept("stride://debug/demo/unknown"), "an unknown scenario is left to the app")
        assertFalse(env.holder.isDemo)
    }
}
