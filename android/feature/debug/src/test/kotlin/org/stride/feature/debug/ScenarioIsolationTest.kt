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
import kotlin.test.assertFailsWith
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoGuard
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.demo.FuelDemoRows
import org.stride.core.data.demo.RunFeelDemoRows
import org.stride.core.data.demo.SelfReportDemoRows
import org.stride.core.data.demo.ShoeDemoRows
import org.stride.core.data.healthconnect.HealthConnectScheduling
import org.stride.core.data.local.RoomDataEraser
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.repository.ShoeRepository
import org.stride.core.data.strength.StrengthDemoRows
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.SyncLock
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.SyncScheduler
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StoredTables
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toEntity
import org.stride.core.datastore.DemoLockedException
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.science.shoes.ShoeStatus
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthInput
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.strengthWeek
import org.stride.core.shared.morning.MorningReport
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

    private object PlainCipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = plaintext

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext
    }

    private object NoSync : SyncScheduler {
        override val progress = MutableStateFlow<SyncProgress>(SyncProgress.Idle)

        override fun syncNow() = Unit

        override fun schedulePeriodic() = Unit

        override fun cancelAll() = Unit
    }

    private object NoHealthConnect : HealthConnectScheduling {
        override fun syncNow() = Unit

        override fun schedulePeriodic() = Unit

        override fun cancelAll() = Unit
    }

    private object NoNotifier : MorningReportNotifier {
        override fun canNotify() = true

        override fun notify(report: MorningReport) = Unit

        override fun cancel() = Unit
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
        val realRows =
            setOf(FuelDemoRows(), SelfReportDemoRows(), RunFeelDemoRows(), ShoeDemoRows(), StrengthDemoRows(), ScenarioRaceRows(context))
        val shoes = ShoeRepository(holder, clock, Dispatchers.Default)
        val demo =
            DemoMode(context, holder, prefs, clock, recomputer, Dispatchers.IO, setOf(rows) + realRows, Optional.of(scenarios))
        val switch = DemoSwitch(demo, scenarios, overlay, scope)
        val secretsFile = File(tmp.root, "secrets.preferences_pb")
        val secrets = SecretStore(store(secretsFile), PlainCipher, demoLock = DemoGuard(holder, prefs))
        val eraser = RoomDataEraser(
            context,
            holder,
            prefs,
            secrets,
            NoSync,
            NoHealthConnect,
            report,
            NoNotifier,
            plans,
            SyncLock(),
            Dispatchers.IO
        )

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

    /** RVP-082: three pairs with runs, and only the default one close to its limit. */
    @Test
    fun everyDemoButTheNewRunnersHasThreeShoesWithRuns() = runBlocking {
        for (scenario in DemoScenario.entries) {
            env.enter(scenario)
            val shoes = env.shoes.shoes.first().map { it.mileage }
            if (scenario == DemoScenario.NEW_USER) {
                assertTrue(shoes.isEmpty())
                continue
            }
            assertEquals(3, shoes.size, "$scenario")
            assertTrue(shoes.all { it.activityCount > 0 }, "$scenario: $shoes")
            assertEquals(listOf(ShoeStatus.WARN, ShoeStatus.OK, ShoeStatus.OK), shoes.map { it.status }, "$scenario: $shoes")
            assertTrue(shoes.first().primary)
        }
    }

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

    /** No page is empty in the loaded demo: everything a runner can type in is there, and the same on every load. */
    @Test
    fun theLoadedDemoFillsEveryTableTheRunnerTypesIn() = runBlocking {
        // A race verdict and a marked session are answers to a question the demo leaves open.
        val open = setOf("race_override", "plan_progress_override")

        suspend fun contents(): Map<String, List<List<String?>>> = withContext(Dispatchers.IO) {
            (StoredTables.TYPED - open).associateWith { table ->
                env.holder.db.query("SELECT * FROM `$table`", null).use { c ->
                    buildList { while (c.moveToNext()) add((0 until c.columnCount).map(c::getString)) }
                }
            }
        }
        env.enter(DemoScenario.LOADED)
        val first = contents()
        first.forEach { (table, rows) -> assertTrue(rows.isNotEmpty(), "$table is empty") }
        env.enter(DemoScenario.LOADED)
        assertEquals(first, contents())
        env.enter(DemoScenario.NEW_USER)
        contents().forEach { (table, rows) -> assertTrue(rows.isEmpty(), "a new runner has typed nothing into $table") }
        env.demo.exit()
    }

    /** The demo's strength log follows its running plan, so the week and "Done lately" name the same days. */
    @Test
    fun theLoadedDemosStrengthIsDoneOnTheDaysItWasPlannedFor() = runBlocking {
        env.enter(DemoScenario.LOADED)
        val today = env.clock.today()
        val dao = env.holder.db.strengthDao()
        val stored = assertNotNull(dao.preferences())
        val logged = dao.allLogs().map { it.date }
        val input = StrengthInput(
            asOf = today.toString(),
            preferences = StrengthPreferences(
                sessionsPerWeek = stored.sessionsPerWeek,
                equipment = StrengthEquipment.LIGHT,
                minutes = stored.minutes,
                startedOn = stored.startedOn
            ),
            plan = assertNotNull(env.plans.current()).plan,
            doneDates = logged
        )
        val due = listOf(today.minusWeeks(1), today).flatMap { strengthWeek(input, it.toString()).days }
            .filter { it.date < today.toString() }
        assertTrue(due.isNotEmpty())
        assertEquals(due.map { it.date }, logged)
        assertTrue(due.all { it.doneOn == it.date }, "$due")
        env.demo.exit()
    }

    /** "How did it feel?" fits the session: a threshold run is never "easy". In every scenario and in "Try demo". */
    @Test
    fun theDemosEffortFitsTheKindOfSession() = runBlocking {
        val expected = mapOf(
            WorkoutType.EASY to 2..4,
            WorkoutType.RECOVERY to 2..4,
            WorkoutType.LONG to 4..6,
            WorkoutType.TEMPO to 6..8,
            WorkoutType.THRESHOLD to 6..8,
            WorkoutType.INTERVAL to 7..9,
            WorkoutType.REPETITION to 7..9,
            WorkoutType.RACE to 8..10
        )
        // null is "Try demo".
        for (scenario in DemoScenario.entries + null) {
            if (scenario == null) env.demo.enter() else env.enter(scenario)
            val name = scenario?.id ?: "try-demo"
            val db = env.holder.db
            val planned = env.plans.current()?.plan?.let(::planSessions).orEmpty().filter { it.index == 0 }.associateBy { it.date }
            val runs = db.activityDao().allChronological().associateBy { it.id }
            val feels = db.runFeelDao().all()
            assertEquals(name == DemoScenario.NEW_USER.id, feels.isEmpty(), name)
            val kinds = feels.map { feel ->
                val run = runs.getValue(feel.activityId)
                val type = when {
                    run.isRaceFlagged -> WorkoutType.RACE

                    // The first day back after being ill is an easy run, whatever the plan had.
                    run.name.startsWith("Easy run, back") -> WorkoutType.EASY

                    planned[run.localDate] != null -> planned.getValue(run.localDate).session.type

                    "×" in run.name -> WorkoutType.INTERVAL

                    "Tempo" in run.name -> WorkoutType.TEMPO

                    "Long" in run.name -> WorkoutType.LONG

                    else -> WorkoutType.EASY
                }
                expected[type]?.let { assertTrue(feel.effort in it, "$name, ${run.localDate} ${run.name}: ${feel.effort} for $type") }
                type
            }
            if (feels.isNotEmpty()) assertTrue(kinds.toSet().size >= 4, "$name covers easy, long, hard and race days: ${kinds.toSet()}")
        }
        env.demo.exit()
    }

    /** The race page of every race scenario finds its race: the rows are for the plan's own race day. */
    @Test
    fun theRacePlanIsForTheRaceOfTheSavedPlan() = runBlocking {
        for (scenario in listOf(DemoScenario.LOADED, DemoScenario.RACE_WEEK, DemoScenario.RACE_DAY, DemoScenario.PLAN_FINISHED)) {
            env.enter(scenario)
            val date = assertNotNull(env.plans.current()?.plan?.goal?.date, scenario.id)
            val stored = env.holder.db.racePlanDao().all().single()
            assertEquals(date, stored.raceDate, scenario.id)
            assertTrue(stored.splitsReady, scenario.id)
            assertTrue(env.holder.db.fuelDao().allChecklists().all { it.raceDate == date }, scenario.id)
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

    /** "Delete all data" and removing keys are for the runner's own data: refused in every demo, working outside one. */
    @Test
    fun aDemoCannotDeleteTheRealDataOrKeys() = runBlocking {
        seedRealData()
        env.secrets.saveGarminKey("garmin", null)
        env.secrets.saveAnthropicKey("anthropic")
        val rowsBefore = rows(env.holder.db)
        val planBefore = assertNotNull(env.plans.current())
        val settingsBefore = env.prefs.current()
        val secretBytes = env.secretsFile.readBytes()

        val demos = listOf<suspend () -> Unit>({ env.demo.enter() }, { env.enter(DemoScenario.LOADED) })
        for (enterDemo in demos) {
            enterDemo()
            assertFailsWith<DemoLockedException> { env.eraser.wipeEverything() }
            assertFailsWith<DemoLockedException> { env.eraser.clearSyncedData() }
            assertFailsWith<DemoLockedException> { env.secrets.clearGarminKey() }
            assertFailsWith<DemoLockedException> { env.secrets.clearAnthropicKey() }
            assertTrue(env.holder.isDemo, "the demo goes on")
            env.demo.exit()
            assertEquals(rowsBefore, rows(env.holder.db))
            assertEquals(planBefore, env.plans.current())
            assertEquals(settingsBefore, env.prefs.current())
            assertContentEquals(secretBytes, env.secretsFile.readBytes())
        }

        env.secrets.clearAnthropicKey()
        assertNull(env.secrets.anthropicKey())
        env.eraser.wipeEverything()
        assertEquals(0, env.holder.db.activityDao().count())
        assertNull(env.plans.current())
        assertNull(env.secrets.apiKey())
        assertFalse(env.prefs.current().onboardingComplete)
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
