package org.stride.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoGuard
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.export.CoachChatExport
import org.stride.core.data.export.DataExporter
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.data.local.RoomDataEraser
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.AdaptationLog
import org.stride.core.data.plan.AppliedAdaptation
import org.stride.core.data.plan.DayPain
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.KeptPain
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedCheckInStore
import org.stride.core.data.plan.checkInDataStore
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.data.repository.ShoeRepository
import org.stride.core.data.strength.StrengthDemoRows
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.SyncScheduler
import org.stride.core.database.entity.FuelProductEntity
import org.stride.core.database.entity.RaceChecklistEntity
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.datastore.DemoLockedException
import org.stride.core.datastore.HealthConnectCursor
import org.stride.core.datastore.HealthConnectData
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.SyncNotification
import org.stride.core.garmin.AccessToken
import org.stride.core.model.AthleteProfile
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.export.DataExport
import org.stride.core.shared.export.ExportedCoachTurn
import org.stride.core.shared.export.StrideExport
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.SickDays

/** Settings → Export (no key material, everything else present) and Delete all data (MVP-021). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExportAndWipeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Reversible but not identity, so plaintext keys never appear in the store either. */
    private object ReversingCipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = "enc:" + plaintext.reversed()

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.removePrefix("enc:").reversed()
    }

    /** The morning report's job and its notification (MVP-028). */
    private class FakeMorning {
        var jobsCancelled = 0
        var notificationsCancelled = 0

        val scheduling = object : MorningReportScheduling {
            override fun schedule(minuteOfDay: Int) = Unit

            override fun ensureScheduled(minuteOfDay: Int) = Unit

            override fun scheduleNext(at: Instant, windowStart: Instant) = Unit

            override fun cancel() {
                jobsCancelled++
            }
        }

        val notifier = object : MorningReportNotifier {
            override fun canNotify() = true

            override fun notify(report: MorningReport) = Unit

            override fun cancel() {
                notificationsCancelled++
            }
        }
    }

    private class FakeSync : SyncScheduler {
        var cancelled = 0
        override val progress: StateFlow<SyncProgress> = MutableStateFlow(SyncProgress.Idle)

        override fun schedulePeriodic() = Unit

        override fun syncNow() = Unit

        override fun cancelAll() {
            cancelled++
        }
    }

    @Test
    fun exportContainsActivitiesButNeverKeys() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val secrets =
            SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "s.preferences_pb") }, ReversingCipher)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        env.prefs.completeOnboarding(AthleteProfile(name = "Ada", birthYear = 1990), parqFlagged = false)
        secrets.saveGarminKey(GARMIN_KEY, null)
        secrets.put(AccessToken(TOKEN, Long.MAX_VALUE))
        secrets.saveAnthropicKey(ANTHROPIC_KEY)
        val run = env.db.activityDao().allChronological().first().id
        RunFeelRepository(env.holder, env.clock, dispatcher).save(run, 7, "Heavy legs")

        env.db.selfReportDao().upsert(SelfReportEntity("2026-11-01", 4, 2, 3, "2026-11-01T06:30:00Z"))
        val shoes = ShoeRepository(env.holder, env.clock, dispatcher)
        shoes.save(ShoeEntry(name = "Daily pair", startKm = 120.5, isDefault = true))
        shoes.pick(run, null)

        val json = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, dispatcher).exportJson()

        listOf(GARMIN_KEY, TOKEN, ANTHROPIC_KEY, GARMIN_KEY.reversed(), "api_key", "apiKey", "token").forEach {
            assertFalse(json.contains(it, ignoreCase = true), "export must not contain $it")
        }
        val root = Json.parseToJsonElement(json).jsonObject
        val activities = root.getValue("activities").jsonArray
        assertEquals(env.db.activityDao().count(), activities.size)
        assertTrue(activities.isNotEmpty())
        val first = activities.first().jsonObject
        assertTrue("activity" in first && "metrics" in first && "laps" in first)
        assertTrue(root.getValue("wellness").jsonArray.isNotEmpty())
        assertTrue(root.getValue("dailyLoads").jsonArray.isNotEmpty())
        val report = root.getValue("selfReports").jsonArray.single().jsonObject
        assertEquals(listOf("4", "2", "3"), listOf("energy", "soreness", "stress").map { report.getValue(it).toString() })
        assertTrue(json.contains("\"Ada\""))
        val feel = root.getValue("runFeels").jsonArray.single().jsonObject
        assertEquals(
            listOf("$run", "7", "Heavy legs"),
            listOf("activityId", "effort", "note").map {
                feel.getValue(it).jsonPrimitive.content
            }
        )
        val pairs = root.getValue("shoes").jsonObject
        val pair = pairs.getValue("shoes").jsonArray.single().jsonObject
        assertEquals("Daily pair" to "120.5", pair.getValue("name").jsonPrimitive.content to pair.getValue("startKm").toString())
        assertEquals(pair["id"], pairs.getValue("defaults").jsonArray.single().jsonObject["shoeId"])
        assertEquals("$run", pairs.getValue("runs").jsonArray.single().jsonObject.getValue("activityId").toString())
    }

    /** The coach keeps its own conversation; the export asks it for the side that is shown. */
    @Test
    fun exportHoldsTheCoachChat() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val turn = ExportedCoachTurn("2026-11-01", "How is my fitness?", "Steady.", "claude")
        val sides = mutableListOf<Boolean>()
        val chat = CoachChatExport { demo ->
            sides += demo
            listOf(turn)
        }
        val json = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, dispatcher, setOf(chat)).exportJson()
        assertEquals(listOf(turn), DataExport.JSON.decodeFromString(StrideExport.serializer(), json).coachChat)
        assertEquals(listOf(env.holder.isDemo), sides)
    }

    @Test
    fun exportHoldsThePlanItsMarksAndAnUnreadablePlansText() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val exporter = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, UnconfinedTestDispatcher(testScheduler))
        assertFalse(exporter.exportJson().contains("\"plan\""), "no plan, no entry")

        val plan = assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(8))).plan
        val day = plan.weeks.first().days.first { d -> d.sessions.any { it.type != WorkoutType.REST } }
        val key = "${day.date}.${day.sessions.indexOfFirst { it.type != WorkoutType.REST }}"
        env.progress.mark(key, PlanProgressAction.DONE)

        val export = DataExport.JSON.decodeFromString(StrideExport.serializer(), exporter.exportJson())
        val exported = assertNotNull(export.plan)
        assertEquals(plan, exported.plan)
        assertEquals(env.plans.current()?.context, exported.context)
        assertEquals(listOf(key), exported.progress?.overrides?.map { it.key })
        assertNull(export.unreadablePlan)
    }

    /** #1069: what changed the plan, what the athlete undid and what still waits. */
    @Test
    fun exportHoldsThePlansAdaptationLog() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val exporter = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, UnconfinedTestDispatcher(testScheduler))
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(8)))
        val log = AdaptationLog(
            checkedOn = "2026-11-13",
            lastAppliedOn = "2026-11-13",
            applied = listOf("gap:2026-11-09"),
            dismissed = listOf("vdot:2026-11-07"),
            lastChange = AppliedAdaptation("gap:2026-11-09", AdaptationKind.GAP, "2026-11-13", 2, listOf("4 days without running.")),
            pending = listOf("VDOT is not changed during the taper.")
        )
        val stored = assertNotNull(env.plans.current())
        assertTrue(env.plans.update(stored, stored.copy(adaptation = log)))

        val export = DataExport.JSON.decodeFromString(StrideExport.serializer(), exporter.exportJson())
        assertEquals(log, export.plan?.adaptation)
    }

    @Test
    fun wipeEverythingLeavesNothingBehind() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val secrets =
            SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "s.preferences_pb") }, ReversingCipher)
        val sync = FakeSync()
        val health = FakeHealthScheduling()
        env.prefs.setHealthConnectEnabled(true)
        env.prefs.setHealthConnectCursor(HealthConnectData.RUNS, HealthConnectCursor("token", "RUNS", "2026-05-06"))
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        env.db.selfReportDao().upsert(SelfReportEntity("2026-11-01", 4, 2, 3, "2026-11-01T06:30:00Z"))
        env.prefs.completeOnboarding(AthleteProfile(name = "Ada"), parqFlagged = true)
        RunFeelRepository(env.holder, env.clock, dispatcher).save(1, 7, "Heavy legs")
        val shoes = ShoeRepository(env.holder, env.clock, dispatcher)
        shoes.save(ShoeEntry(name = "Daily pair", isDefault = true))
        shoes.pick(1, null)
        env.prefs.setCoachEnabled(true)
        secrets.saveGarminKey(GARMIN_KEY, null)
        secrets.saveAnthropicKey(ANTHROPIC_KEY)

        val planStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "plan.preferences_pb") }
        planStore.edit { it[stringPreferencesKey("plan_json")] = "not a plan" }
        val plans = org.stride.core.data.plan.PlanRepository(
            planStore,
            env.holder,
            env.prefs,
            env.clock,
            env.recomputer,
            dispatcher
        )
        env.holder.db.fuelDao().upsertProduct(FuelProductEntity("p", "Gel", 25.0, "2026-05-06T08:00:00Z"))
        env.holder.db.fuelDao().upsertChecklistItem(RaceChecklistEntity("2026-06-07", "bib", doneAt = "2026-06-06T08:00:00Z"))
        val morning = FakeMorning()
        var cleaned = 0
        val checkInFile = checkInDataStore(backgroundScope) { File(tmp.root, "checkin.preferences_pb") }
        val checkIns = SavedCheckInStore(checkInFile)
        checkIns.write(CARDIAC, demo = false, sick = listOf(SickDays("2026-04-01", "2026-04-03")))
        checkIns.write(CARDIAC, demo = true)
        val sore = DayPain("2026-05-06", PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false))
        checkIns.writePain(KeptPain.Answer(sore.copy(earlier = listOf(PainDays("2026-05-01", "2026-05-02")))), demo = false)
        checkIns.writePain(KeptPain.None, demo = true, days = listOf(PainDays("2026-05-03", "2026-05-04")))
        RoomDataEraser(
            env.context,
            env.holder,
            env.prefs,
            secrets,
            sync,
            health,
            morning.scheduling,
            morning.notifier,
            plans,
            env.lock,
            dispatcher,
            setOf(LocalDataCleaner { cleaned++ }),
            checkIns
        ).wipeEverything()
        assertEquals(KeptCheckIn.None, checkIns.kept(demo = false).first())
        assertEquals(KeptCheckIn.None, checkIns.kept(demo = true).first())
        assertEquals(KeptPain.None, checkIns.keptPain(demo = false).first(), "nor the days of earlier answers")
        assertTrue(checkInFile.data.first().asMap().isEmpty(), "the runner's health answers are gone")
        assertEquals(1, cleaned, "data other modules own goes too")
        kotlin.test.assertNull(plans.plan.first())
        assertTrue(planStore.data.first().asMap().isEmpty(), "nor a kept copy of an unreadable plan")

        val db = env.db
        assertEquals(0, db.activityDao().count())
        assertTrue(db.wellnessDao().all().isEmpty())
        assertTrue(db.selfReportDao().all().isEmpty())
        assertTrue(db.runFeelDao().all().isEmpty())
        assertTrue(db.shoeDao().allShoes().isEmpty() && db.shoeDao().defaults().isEmpty() && db.shoeDao().picks().isEmpty())
        assertTrue(db.metricsDao().allActivityMetrics().isEmpty())
        assertTrue(db.metricsDao().allDailyLoads().isEmpty())
        assertNull(db.strengthDao().preferences())
        assertTrue(db.strengthDao().allLogs().isEmpty())
        assertNull(db.syncStateDao().get())
        assertTrue(db.fuelDao().observeProducts().first().isEmpty())
        assertTrue(db.fuelDao().allChecklists().isEmpty())
        val settings = env.prefs.current()
        assertFalse(settings.onboardingComplete)
        assertFalse(settings.coachEnabled)
        assertEquals(AthleteProfile(), settings.profile)
        assertFalse(secrets.garminConnection.first().connected)
        assertNull(secrets.apiKey())
        assertNull(secrets.anthropicKey())
        assertNull(secrets.get())
        assertEquals(1, sync.cancelled)
        assertEquals(1, health.cancelled)
        assertFalse(settings.healthConnectEnabled)
        assertEquals(HealthConnectCursor(), env.prefs.healthConnectCursor(HealthConnectData.RUNS))
        assertEquals(1, morning.jobsCancelled)
        assertEquals(1, morning.notificationsCancelled)
    }

    /** At startup the setting can say "demo" before the demo database is open: that already protects the real data. */
    @Test
    fun nothingIsDeletedWhileTheDemoSettingIsOn() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "s5.preferences_pb") }
        val secrets = SecretStore(store, ReversingCipher, demoLock = DemoGuard(env.holder, env.prefs))
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        secrets.saveGarminKey(GARMIN_KEY, null)
        secrets.saveAnthropicKey(ANTHROPIC_KEY)
        env.prefs.setDemoMode(true)
        val rows = env.db.activityDao().count()
        val sync = FakeSync()
        val morning = FakeMorning()
        val eraser = RoomDataEraser(
            env.context,
            env.holder,
            env.prefs,
            secrets,
            sync,
            FakeHealthScheduling(),
            morning.scheduling,
            morning.notifier,
            env.plans,
            env.lock,
            dispatcher
        )
        assertFailsWith<DemoLockedException> { eraser.wipeEverything() }
        assertFailsWith<DemoLockedException> { eraser.clearSyncedData() }
        assertFailsWith<DemoLockedException> { secrets.wipe() }
        assertFailsWith<DemoLockedException> { secrets.clearGarminKey() }
        assertFailsWith<DemoLockedException> { secrets.clearAnthropicKey() }
        assertEquals(rows, env.db.activityDao().count())
        assertEquals(GARMIN_KEY, secrets.apiKey())
        assertEquals(ANTHROPIC_KEY, secrets.anthropicKey())
        assertEquals(0, sync.cancelled)
        assertEquals(0, morning.jobsCancelled)

        env.prefs.setDemoMode(false)
        secrets.clearAnthropicKey()
        assertNull(secrets.anthropicKey())
        eraser.wipeEverything()
        assertEquals(0, env.db.activityDao().count())
        assertNull(secrets.apiKey())
    }

    /**
     * AUD-026: Delete all data while a sync is mid-flight (and ignores cancellation) still ends
     * with an empty database: the wipe waits for the sync lock, so the sync can't write rows back.
     */
    @Test
    fun wipeDuringSyncLeavesEmptyDatabase() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val secrets =
            SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "s.preferences_pb") }, ReversingCipher)
        val plans = org.stride.core.data.plan.PlanRepository(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "plan3.preferences_pb") },
            env.holder,
            env.prefs,
            env.clock,
            env.recomputer,
            dispatcher
        )
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val run = org.stride.core.model.Activity(
            id = 7,
            name = "Run",
            sport = org.stride.core.model.SportType.RUN,
            startEpochSec = env.clock.now().epochSecond - 3600,
            timeZone = "UTC",
            durationSec = 1800.0,
            movingTimeSec = 1800.0,
            distanceM = 5000.0,
            elevationGainM = null,
            avgHr = 140.0,
            maxHr = 160.0,
            avgSpeedMps = 2.8,
            maxSpeedMps = 3.2,
            avgCadenceSpm = 170.0,
            calories = null,
            source = org.stride.core.model.DataSource.GARMIN
        )
        val client = FakeGarminClient(listOf(run)).apply { this.gate = gate }
        val syncing = async { env.syncer(client).sync() }
        client.entered.await()
        val eraser = RoomDataEraser(
            env.context,
            env.holder,
            env.prefs,
            secrets,
            FakeSync(),
            FakeHealthScheduling(),
            FakeMorning().scheduling,
            FakeMorning().notifier,
            plans,
            env.lock,
            dispatcher
        )
        val wiping = async { eraser.wipeEverything() }
        // The wipe is queued behind the sync; now let Garmin answer and the sync write its rows.
        assertFalse(wiping.isCompleted)
        gate.complete(Unit)
        syncing.await()
        wiping.await()
        assertEquals(0, env.db.activityDao().count())
        assertTrue(env.db.metricsDao().allActivityMetrics().isEmpty())
        assertNull(env.db.syncStateDao().get())
    }

    @Test
    fun clearSyncedDataKeepsSettings() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val secrets =
            SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "s.preferences_pb") }, ReversingCipher)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher, setOf(StrengthDemoRows())).load(env.db)
        env.prefs.completeOnboarding(AthleteProfile(name = "Ada"), parqFlagged = false)
        val strength = kotlin.test.assertNotNull(env.db.strengthDao().preferences())
        val strengthLogs = env.db.strengthDao().allLogs()
        assertTrue(strengthLogs.isNotEmpty())
        val shoes = ShoeRepository(env.holder, env.clock, dispatcher)
        shoes.save(ShoeEntry(name = "Daily pair", isDefault = true))
        shoes.pick(1, null)

        val checkIns = SavedCheckInStore(checkInDataStore(backgroundScope) { File(tmp.root, "checkin.preferences_pb") })
        checkIns.write(CARDIAC, demo = false)
        val health = FakeHealthScheduling()
        val news = SyncAnnouncerTest.Notifier()
        env.prefs.setHealthConnectEnabled(true)
        env.prefs.setHealthConnectCursor(HealthConnectData.RUNS, HealthConnectCursor("token", "RUNS", "2026-05-06"))
        RoomDataEraser(
            env.context,
            env.holder,
            env.prefs,
            secrets,
            FakeSync(),
            health,
            FakeMorning().scheduling,
            FakeMorning().notifier,
            org.stride.core.data.plan.PlanRepository(
                PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "plan2.preferences_pb") },
                env.holder,
                env.prefs,
                env.clock,
                env.recomputer,
                dispatcher
            ),
            env.lock,
            dispatcher,
            checkIns = checkIns,
            news = news
        ).clearSyncedData()

        assertEquals(listOf(SyncNotification.RUN_SYNCED), news.cancelled, "its run is gone")
        assertEquals(0, env.db.activityDao().count())
        // RVP: the athlete's own strength preferences and log are not synced data.
        assertEquals(strength, env.db.strengthDao().preferences())
        assertEquals(strengthLogs, env.db.strengthDao().allLogs())
        assertEquals(1, env.db.shoeDao().allShoes().size, "nor are the shoes")
        assertEquals(listOf(1L), env.db.shoeDao().picks().map { it.activityId })
        assertEquals(CARDIAC, checkIns.kept(demo = false).first(), "the user typed it")
        // INTEG-015: while Health Connect is on, its data is read again from the start.
        assertEquals(HealthConnectCursor(), env.prefs.healthConnectCursor(HealthConnectData.RUNS))
        assertEquals(1, health.now)
        assertTrue(env.prefs.current().onboardingComplete)
    }

    private companion object {
        val CARDIAC = KeptCheckIn.Answer(CheckInAnswer(IllnessKind.CARDIAC, "2026-11-01", "2026-11-01"))
        const val GARMIN_KEY = "GARMIN-PERSONAL-KEY-0123456789"
        const val TOKEN = "eyJhbGciOiJIUzI1NiJ9.ACCESS-TOKEN.sig"
        const val ANTHROPIC_KEY = "sk-ant-api03-SECRET-KEY"
    }
}
