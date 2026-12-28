package org.stride.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.export.DataExporter
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.AdaptationLog
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.changeRef
import org.stride.core.data.plan.gapKey
import org.stride.core.data.plan.inTaper
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.toEntity
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CheckpointAction
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.neverAddsLoad
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.planTrainingVdot
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.shared.today.PAUSED_FOR_NOW

/**
 * PLAN-063: the plan adaptation loop on Android, over the real repositories (in-memory Room, temp-file DataStores)
 * and a fake clock. Every plan starts Monday 2026-11-02 (created on Sunday 2026-11-01).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanAdaptationTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun TestEnv.at(date: String) {
        clock.instant = Instant.parse("${date}T18:00:00Z")
    }

    private suspend fun TestEnv.buildPlan(): TrainingPlan {
        clock.instant = PLAN_CREATED_AT
        return assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
    }

    /** One run per planned session dated before [before], as Garmin would have synced them. */
    private suspend fun TestEnv.runPlanBefore(plan: TrainingPlan, before: String) {
        db.activityDao().upsert(planRuns(plan, LocalDate.parse(before)).map { it.toEntity(clock.zone()) })
    }

    private suspend fun TestEnv.runOn(date: String, id: Long, distanceM: Double = 5000.0, speedMps: Double = 2.8) {
        val duration = distanceM / speedMps
        val run = Activity(
            id = id,
            name = "Run $date",
            sport = SportType.RUN,
            startEpochSec = LocalDate.parse(date).atTime(7, 0).toEpochSecond(ZoneOffset.UTC),
            timeZone = "UTC",
            durationSec = duration,
            movingTimeSec = duration,
            distanceM = distanceM,
            elevationGainM = 10.0,
            avgHr = null,
            maxHr = null,
            avgSpeedMps = speedMps,
            maxSpeedMps = 3.2,
            avgCadenceSpm = 170.0,
            calories = 300.0,
            source = DataSource.GARMIN
        )
        db.activityDao().upsert(listOf(run.toEntity(clock.zone())))
    }

    /** A confirmed 5 km race (and its run) [pct] faster than the plan's training VDOT. */
    private suspend fun TestEnv.raceFaster(plan: TrainingPlan, date: String, pct: Double = 0.05) {
        val vdot = planTrainingVdot(plan, date)!! * (1 + pct)
        val time = predictRaceTimeSec(vdot, 5000.0)
        runOn(date, 9001L)
        db.raceDao().upsertResults(
            listOf(
                RaceResultEntity(
                    activityId = 9001L,
                    date = date,
                    startDate = "${date}T08:00:00Z",
                    startEpochSec = LocalDate.parse(date).atTime(8, 0).toEpochSecond(ZoneOffset.UTC),
                    name = "Parkrun",
                    sport = "RUN",
                    distanceM = 5000.0,
                    movingTimeSec = time,
                    elapsedTimeSec = time,
                    vdot = vdot,
                    score = 0.95,
                    isRace = true,
                    reasons = "Named as a race",
                    detectedAt = "${date}T09:00:00Z"
                )
            )
        )
    }

    /** As the sync does it: re-match progress, then adapt. */
    private suspend fun TestEnv.sync(note: String? = null) = run {
        progress.refresh()
        adaptation.adapt(note)
    }

    /** Week 1 run in full, then four days off (Nov 9-12), back running on Nov 13. */
    private suspend fun TestEnv.backFromAFourDayBreak(): TrainingPlan {
        val plan = buildPlan()
        runPlanBefore(plan, "2026-11-09")
        runOn("2026-11-13", 7001L)
        at("2026-11-13")
        return plan
    }

    @Test
    fun aBreakIsAdaptedOnceAndUndoRestoresThePlanExactly() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.backFromAFourDayBreak()

        val first = assertNotNull(env.sync())
        // Nov 12's session is matched to the Nov 13 run (the ±1 day window), so the break is Nov 9-11.
        assertEquals(GapBand.RESUME, first.gap.band)
        assertEquals("2026-11-09", first.gap.firstDay)
        val change = assertNotNull(first.applied)
        assertEquals(AdaptationKind.GAP, change.kind)
        assertEquals(2, change.revision)
        assertTrue(change.reasons.first().contains("${first.gap.days} days without running"), change.reasons.first())
        assertTrue(change.changes.isNotEmpty())

        val stored = assertNotNull(env.plans.current())
        assertEquals(2, stored.plan.revision)
        assertEquals(plan, stored.previous?.plan, "the previous revision is kept for undo")
        val progress = env.progress.progress.first()
        assertTrue(neverAddsLoad(plan, stored.plan, progress, "2026-11-13"), "a break never adds load")
        assertTrue(gapKey(first.gap) in stored.adaptation!!.applied)

        // Re-running the sync (same data, later the same day) is idempotent.
        env.clock.instant = Instant.parse("2026-11-13T20:00:00Z")
        val again = assertNotNull(env.sync())
        assertNull(again.applied)
        assertEquals(stored, env.plans.current())
        // Today's view does not reduce the saved break a second time.
        val view = assertNotNull(again.today)
        assertEquals(first.gap, view.gap)
        assertTrue(view.reasons.none { it.contains("without running") }, view.reasons.toString())
        assertTrue(view.changes.isEmpty(), view.changes.toString())

        // Undo restores the previous revision exactly, and the break is not applied again.
        val undone = assertIs<UndoResult.Restored>(env.adaptation.undo())
        assertEquals(AdaptationKind.GAP, undone.undone?.kind)
        val restored = assertNotNull(env.plans.current())
        assertEquals(plan, restored.plan)
        assertNull(restored.previous)
        assertNull(restored.adaptation?.lastChange)
        assertTrue(gapKey(first.gap) in restored.adaptation!!.dismissed)
        assertEquals(UndoResult.NothingToUndo, env.plans.undo(), "one level of undo")
        assertNull(assertNotNull(env.sync()).applied)
        assertEquals(plan, env.plans.current()?.plan)
    }

    /** Starts the loop, runs [change] once it has read the saved plan and before it saves, then lets it finish. */
    private suspend fun TestScope.changePlanDuringTheLoop(env: TestEnv, change: suspend () -> Unit) {
        val reading = CompletableDeferred<Unit>()
        val carryOn = CompletableDeferred<Unit>()
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "slow-prefs.preferences_pb") }
        val slow = object : DataStore<Preferences> by store {
            override val data = flow {
                reading.complete(Unit)
                carryOn.await()
                emitAll(store.data)
            }
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val recomputer = ScienceMetricsRecomputer(env.holder, UserPreferences(slow), env.clock, dispatcher)
        val adaptation = PlanAdaptation(env.plans, env.progress, env.holder, env.clock, recomputer, dispatcher)
        val loop = launch { adaptation.afterSync() }
        reading.await()
        change()
        carryOn.complete(Unit)
        loop.join()
    }

    @Test
    fun aPlanCreatedWhileTheLoopRunsIsKept() = runTest(UnconfinedTestDispatcher()) {
        // The loop saved the plan it had read when the sync ended, over the one created meanwhile.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.backFromAFourDayBreak()
        var created: TrainingPlan? = null
        changePlanDuringTheLoop(env) { created = assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(10))).plan }
        assertEquals(assertNotNull(created), env.plans.current()?.plan)
    }

    @Test
    fun aPlanDeletedWhileTheLoopRunsStaysDeleted() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.backFromAFourDayBreak()
        changePlanDuringTheLoop(env) { env.plans.delete() }
        assertNull(env.plans.current())
    }

    /** #1087: "Undo" on the notification names one change of one plan. */
    @Test
    fun undoFromANotificationUndoesThatChangeOnceAndNothingElse() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.backFromAFourDayBreak()
        assertNotNull(assertNotNull(env.sync()).applied)
        val changed = assertNotNull(env.plans.current())
        val change = assertNotNull(changed.changeRef)

        // Another plan's change with the same revision, and another change of this plan.
        assertEquals(UndoResult.TooLate, env.adaptation.undo(change.copy(planId = "another plan")))
        assertEquals(UndoResult.TooLate, env.adaptation.undo(change.copy(key = "vdot:2026-11-13")))
        assertEquals(UndoResult.TooLate, env.adaptation.undo(change.copy(revision = change.revision + 1)))
        assertEquals(changed, env.plans.current(), "refused: nothing is written")

        assertIs<UndoResult.Restored>(env.adaptation.undo(change))
        assertEquals(plan, env.plans.current()?.plan)
        val restored = env.plans.current()
        assertEquals(UndoResult.TooLate, env.adaptation.undo(change), "a second tap")
        assertEquals(restored, env.plans.current())
    }

    @Test
    fun undoFromANotificationIsRefusedOnceThePlanMovedOnOrTrainingIsStopped() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.backFromAFourDayBreak()
        assertNotNull(assertNotNull(env.sync()).applied)
        val change = assertNotNull(env.plans.current()?.changeRef)

        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        val stopped = env.plans.current()
        assertEquals(UndoResult.Stays(PAUSED_FOR_NOW), env.adaptation.undo(change), "not that it is too late: it is not")
        assertEquals(stopped, env.plans.current())
        env.adaptation.confirmClearedByClinician()

        assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(8)))
        val fresh = env.plans.current()
        assertEquals(UndoResult.TooLate, env.adaptation.undo(change), "a new plan")
        assertEquals(fresh, env.plans.current())
    }

    /** The plan of before the change had full days: those a check-in holds stay eased. */
    @Test
    fun undoFromANotificationKeepsHeldDaysHeld() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.backFromAFourDayBreak()
        assertNotNull(assertNotNull(env.sync()).applied)
        env.adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false))
        val now = assertNotNull(env.plans.current())
        val change = assertNotNull(now.changeRef)
        assertIs<UndoResult.Restored>(env.adaptation.undo(change))
        val after = assertNotNull(env.plans.current())
        fun minutes(p: TrainingPlan) = p.weeks.flatMap { it.days }.single { it.date == "2026-11-13" }
            .sessions.sumOf { it.targetDurationSec ?: 0.0 }
        assertTrue(minutes(after.plan) <= minutes(now.plan), "today gets no more running than it had")
    }

    /** #1219: with longer long runs asked for, an undo keeps the wait after an illness that only the day log still knows. */
    @Test
    fun undoKeepsTheWaitForLongerLongRunsAfterAnIllness() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.buildPlan()
        val built = assertNotNull(env.plans.current())
        val goal = built.plan.goal
        val asks = goal.copy(preferences = (goal.preferences ?: PlanPreferences()).copy(extraLongRuns = true))
        env.at("2026-11-10")
        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        env.at("2026-11-13")
        env.adaptation.checkIn(CheckInSymptom.NONE)
        env.plans.saveRevision(built.copy(plan = built.plan.copy(goal = asks)))
        val wishes = assertNotNull(env.plans.current())
        env.plans.saveRevision(wishes.copy(plan = wishes.plan.copy(revision = 2), adaptation = null))
        val back = assertIs<UndoResult.Restored>(env.adaptation.undo())
        assertTrue(assertNotNull(back.plan.longRunsNotUntil) >= "2026-11-24", "${back.plan.longRunsNotUntil}")

        // Without the option the plan comes back as it was.
        env.plans.saveRevision(built)
        env.plans.saveRevision(built.copy(plan = built.plan.copy(revision = 3)))
        assertEquals(built.plan, assertIs<UndoResult.Restored>(env.adaptation.undo()).plan)
    }

    private suspend fun TestEnv.askForLongerLongRuns(until: String? = null) {
        val stored = assertNotNull(plans.current())
        val preferences = (stored.plan.goal.preferences ?: PlanPreferences()).copy(extraLongRuns = true)
        val goal = stored.plan.goal.copy(preferences = preferences)
        plans.save(stored.copy(plan = stored.plan.copy(goal = goal, longRunsNotUntil = until)))
    }

    private suspend fun TestEnv.marathonWithLongerLongRuns(): TrainingPlan {
        val asks = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, extraLongRuns = true)
        val request = PlanRequest(RaceDistance.MARATHON, LocalDate.parse("2027-02-28"), preferences = asks)
        return assertIs<PlanResult.Created>(adaptation.create(request)).plan
    }

    /** #1219: a new plan waits after what the plan it replaces knows of, also when it is refused the longer runs meanwhile. */
    @Test
    fun aNewPlanWaitsLikeTheOneItReplaces() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        // Two runs missed in 4 days: only the old plan's progress tells of it, not the runs.
        env.backFromAFourDayBreak()
        env.askForLongerLongRuns()
        env.progress.refresh()
        val first = env.marathonWithLongerLongRuns()
        assertTrue(assertNotNull(first.longRunsNotUntil) >= "2026-11-25", "${first.longRunsNotUntil}")
        // The one after it takes the day from there.
        assertEquals(first.longRunsNotUntil, env.marathonWithLongerLongRuns().longRunsNotUntil)
        env.askForLongerLongRuns(until = "2027-01-10")
        assertEquals("2027-01-10", env.marathonWithLongerLongRuns().longRunsNotUntil)
    }

    /** #1219: the form is only there once the old plan is deleted, and the new plan still waits after what that one knew of. */
    @Test
    fun aPlanMadeAfterDeletingTheOldOneWaitsToo() = runTest(UnconfinedTestDispatcher()) {
        for (forGood in listOf(false, true)) {
            val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.newFolder("$forGood"))
            env.backFromAFourDayBreak()
            env.progress.refresh()
            // Deleted for good, only the day log is left to tell.
            if (forGood) env.plans.delete() else assertTrue(env.plans.deleteForUndo())
            val until = assertNotNull(env.marathonWithLongerLongRuns().longRunsNotUntil, "$forGood")
            assertTrue(until >= "2026-11-25", "$forGood: $until")
        }
    }

    /** What the deleted plan was eased for is not in the runs either. */
    @Test
    fun aPlanMadeAfterDeletingAnEasedOneWaitsToo() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        env.runPlanBefore(plan, "2026-11-13")
        env.at("2026-11-13")
        env.askForLongerLongRuns()
        val stored = assertNotNull(env.plans.current())
        env.plans.save(stored.copy(adaptation = AdaptationLog(easedUntil = "2026-11-12")))
        assertTrue(env.plans.deleteForUndo())
        assertEquals("2026-11-26", env.marathonWithLongerLongRuns().longRunsNotUntil)
    }

    /** #1219: no longer long run comes beside one of the plan just deleted, here still ahead when the new one is made. */
    @Test
    fun aPlanMadeAfterDeletingOneKeepsItsEasierWeek() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.clock.instant = PLAN_CREATED_AT
        val plan = env.marathonWithLongerLongRuns()
        // The last week before the taper: its long run is 21 days before the race.
        val week = plan.weeks[plan.weeks.size - 4]
        val long = assertNotNull(week.days.first { d -> d.sessions.any { it.type == WorkoutType.LONG } }.date)
        val stored = assertNotNull(env.plans.current())
        val marked = plan.weeks.map { if (it == week) it.copy(extraLongRun = true) else it }
        env.plans.save(stored.copy(plan = plan.copy(weeks = marked)))
        val friday = LocalDate.parse(long).minusDays(2).toString()
        env.runPlanBefore(plan, friday)
        env.at(friday)
        env.progress.refresh()
        assertTrue(env.plans.deleteForUndo())
        val asks = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, extraLongRuns = true)
        val request = PlanRequest(RaceDistance.MARATHON, LocalDate.parse(long).plusWeeks(12), preferences = asks)
        val next = assertIs<PlanResult.Created>(env.adaptation.create(request)).plan
        assertEquals(LocalDate.parse(long).plusDays(8).toString(), next.longRunsNotUntil)
    }

    /** #1219: a sync between a stop and its undo kept the stop's day; the undo puts the day from before back. */
    @Test
    fun anAnswerTakenBackLeavesNoDayToWaitFor() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        env.runPlanBefore(plan, "2026-11-13")
        env.at("2026-11-13")
        env.askForLongerLongRuns()
        val stored = assertNotNull(env.plans.current())
        env.plans.save(stored.copy(adaptation = AdaptationLog(easedUntil = "2026-10-01")))
        suspend fun until() = env.plans.current()?.adaptation?.easedUntil

        assertNotNull(env.adaptation.checkIn(CheckInSymptom.SYSTEMIC))
        env.adaptation.afterSync()
        assertTrue(assertNotNull(until()) >= "2026-11-13", until())
        assertTrue(env.adaptation.takeBackCheckIn())
        assertEquals("2026-10-01", until())

        // "No, I have not had it".
        val question = assertNotNull(env.adaptation.stopForWords().question)
        env.adaptation.afterSync()
        assertTrue(assertNotNull(until()) >= "2026-11-13", until())
        assertTrue(env.adaptation.denySign(question))
        assertEquals("2026-10-01", until())
        env.adaptation.afterSync()
        assertEquals("2026-10-01", until())
    }

    /** Without the option a new plan is the same whatever the deleted one knew. */
    @Test
    fun withoutTheOptionADeletedPlanChangesNothing() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.backFromAFourDayBreak()
        env.progress.refresh()
        assertTrue(env.plans.deleteForUndo())
        val request = PlanRequest(RaceDistance.MARATHON, LocalDate.parse("2027-02-28"))
        val after = assertIs<PlanResult.Created>(env.adaptation.create(request)).plan
        env.plans.delete()
        val again = assertIs<PlanResult.Created>(env.adaptation.create(request)).plan
        assertNull(after.longRunsNotUntil)
        assertEquals(after, again)
    }

    /** The rest days of a deleted plan are no limit for a sore knee's days in the next one; core:shared's PlanFormTest is the iOS twin. */
    @Test
    fun aDeletedPlanEasesNoDayOfTheNextOne() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.buildPlan()
        val stored = assertNotNull(env.plans.current())
        val rested = stored.plan.weeks.map { w -> w.copy(days = w.days.map { it.copy(sessions = emptyList()) }) }
        env.plans.save(stored.copy(plan = stored.plan.copy(weeks = rested)))
        assertTrue(env.plans.deleteForUndo())
        env.adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = true))
        val request = PlanRequest(RaceDistance.MARATHON, LocalDate.parse("2027-02-28"))
        val after = assertIs<PlanResult.Created>(env.adaptation.create(request)).plan
        env.plans.delete()
        assertEquals(assertIs<PlanResult.Created>(env.adaptation.create(request)).plan, after)
    }

    /** #1219: a deleted plan comes back with the wait its deleted progress tells of. */
    @Test
    fun aRestoredPlanWaitsAfterItsBreaks() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.backFromAFourDayBreak()
        env.askForLongerLongRuns()
        env.progress.refresh()
        assertTrue(env.plans.deleteForUndo())
        val back = assertNotNull(env.adaptation.restoreDeleted())
        assertTrue(assertNotNull(back.longRunsNotUntil) >= "2026-11-25", "${back.longRunsNotUntil}")
    }

    /** A plan that asks for longer long runs, [symptom] for 2 days, the answer deleted, and a re-plan 3 days later. */
    private suspend fun TestScope.exportAfter(symptom: CheckInSymptom, name: String): Pair<StoredPlan, JsonObject> {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.newFolder(name))
        val plan = env.buildPlan()
        val built = assertNotNull(env.plans.current())
        val asks = (plan.goal.preferences ?: PlanPreferences()).copy(extraLongRuns = true)
        env.plans.save(built.copy(plan = plan.copy(goal = plan.goal.copy(preferences = asks))))
        // They ran on, so no break makes the plan wait too.
        env.runPlanBefore(plan, "2026-11-14")
        for (day in listOf("2026-11-10", "2026-11-11")) {
            env.at(day)
            env.adaptation.checkIn(symptom)
            env.sync()
        }
        env.adaptation.deleteCheckIn()
        env.at("2026-11-14")
        assertIs<ManualReplanResult.Replanned>(env.adaptation.replanNow())
        val exporter = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, UnconfinedTestDispatcher(testScheduler))
        val exported = Json.parseToJsonElement(exporter.exportJson()).jsonObject.getValue("plan").jsonObject
        return assertNotNull(env.plans.current()) to exported
    }

    /** #1219: with the answer deleted, the export of a runner who was ill is that of one who was not, but for the plan's days. */
    @Test
    fun theExportDoesNotTellThatTheRunnerWasIll() = runTest(UnconfinedTestDispatcher()) {
        val (ill, exported) = exportAfter(CheckInSymptom.SYSTEMIC, "ill")
        assertNotNull(ill.adaptation?.easedUntil, "the phone still knows it")
        assertNotNull(ill.plan.longRunsNotUntil)
        for (key in listOf("easedUntil", "longRunsNotUntil")) assertFalse(key in exported.toString(), key)
        val (well, other) = exportAfter(CheckInSymptom.NONE, "well")
        assertNull(well.adaptation?.easedUntil)
        // It waits too, but only for the days before the first known run.
        assertTrue(assertNotNull(well.plan.longRunsNotUntil) < assertNotNull(ill.plan.longRunsNotUntil))
        fun JsonObject.butDays() = this + ("plan" to JsonObject(getValue("plan").jsonObject - "weeks"))
        assertEquals(other.butDays(), exported.butDays())
    }

    @Test
    fun atMostOneAutomaticReplanPerDay() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.backFromAFourDayBreak()
        // A re-plan was already applied today: the break waits for tomorrow.
        val stored = assertNotNull(env.plans.current())
        env.plans.save(stored.copy(adaptation = AdaptationLog(lastAppliedOn = "2026-11-13")))

        val today = assertNotNull(env.sync())
        assertNull(today.applied)
        assertTrue(today.pending.single().startsWith("Tomorrow: the plan adapts to "), today.pending.toString())
        assertEquals(plan, env.plans.current()?.plan)
        assertEquals(today.pending, env.plans.current()?.adaptation?.pending)

        env.runOn("2026-11-14", 7002L)
        env.at("2026-11-14")
        val tomorrow = assertNotNull(env.sync())
        assertEquals(AdaptationKind.GAP, tomorrow.applied?.kind)
        assertEquals(2, env.plans.current()?.plan?.revision)
        assertTrue(env.plans.current()!!.adaptation!!.pending.isEmpty())
    }

    @Test
    fun aFasterRaceRaisesVdotOnceAndIsRecorded() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        env.runPlanBefore(plan, "2026-11-09")
        env.raceFaster(plan, "2026-11-07")
        env.at("2026-11-09")
        val from = planTrainingVdot(plan, "2026-11-09")!!

        val run = assertNotNull(env.sync())
        assertEquals(CheckpointAction.RAISE, run.checkpoint?.action)
        assertEquals(AdaptationKind.CHECKPOINT_RAISE, run.applied?.kind)
        val stored = assertNotNull(env.plans.current())
        val cp = stored.plan.checkpoints!!.single()
        assertEquals("2026-11-09", cp.date)
        assertEquals(from, cp.from)
        assertTrue(cp.to > from && cp.to <= from * 1.03 + 0.05, "capped at 3%: $from -> ${cp.to}")
        assertEquals(cp.to, planTrainingVdot(stored.plan, "2026-11-09"))
        assertEquals(plan, stored.previous?.plan)
        assertEquals(run.today?.date, "2026-11-09")

        // The next sync sees the raise in plan.checkpoints and changes nothing.
        env.clock.instant = Instant.parse("2026-11-09T21:00:00Z")
        val again = assertNotNull(env.sync())
        assertEquals(CheckpointAction.NONE, again.checkpoint?.action)
        assertNull(again.applied)
        assertEquals(stored, env.plans.current())
    }

    /** The log is exported and outlives the answer: it never says that the runner was ill. */
    @Test
    fun aRaiseThatWaitsForAnIllnessDoesNotNameIt() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val plan = env.buildPlan()
        env.runPlanBefore(plan, "2026-11-09")
        env.raceFaster(plan, "2026-11-07")
        env.at("2026-11-09")
        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)

        val run = assertNotNull(env.sync())
        assertNull(run.applied)
        assertTrue(run.pending.single().startsWith("VDOT waits for now. "), run.pending.toString())
        val stored = assertNotNull(env.plans.current())
        assertEquals(run.pending, stored.adaptation?.pending)

        // What an earlier version left in the log goes with the answer, and is never exported.
        val old = run.pending.map { it.replace("for now", "until you are well") }
        env.plans.save(stored.copy(adaptation = assertNotNull(stored.adaptation).copy(pending = old)))
        val exporter = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, dispatcher)
        assertFalse("until you are well" in exporter.exportJson())
        assertEquals(old, env.plans.current()?.adaptation?.pending, "an export changes nothing")
        assertTrue(env.adaptation.deleteCheckIn())
        assertEquals(run.pending, env.plans.current()?.adaptation?.pending)
    }

    /** A raise waits while pain holds today or later, in the plan or not, and while pain has stopped training; then it comes. */
    @Test
    fun aRaiseWaitsForAPainAnswerWithoutNamingIt() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        env.runPlanBefore(plan, "2026-11-09")
        env.raceFaster(plan, "2026-11-07")
        env.at("2026-11-09")
        val answers = listOf(PainSeverity.MILD to null, PainSeverity.SEVERE to null, PainSeverity.MILD to "severe pain on the stairs")
        for ((severity, note) in answers) {
            val case = "$severity, ${note != null}"
            env.adaptation.checkInPain(PainReport(PainArea.KNEE, severity, changesStride = false, note = note))
            assertEquals(note != null, env.adaptation.holdToday().stopped, case)

            val run = assertNotNull(env.sync(), case)
            assertNull(run.applied, case)
            assertTrue(run.pending.single().startsWith("VDOT waits for now. "), "$case: ${run.pending}")
            assertFalse(run.pending.single().contains(Regex("(?i)pain|knee|hurt|injur")), "$case: ${run.pending}")
            assertEquals(plan, env.plans.current()?.plan, case)
        }
        assertTrue(env.adaptation.deletePain())
        // The same once the days are saved in the plan, today's or only later ones.
        suspend fun save(next: TrainingPlan) {
            val stored = assertNotNull(env.plans.current())
            assertTrue(env.plans.update(stored, stored.copy(plan = next)))
        }
        for (from in listOf("2026-11-09", "2026-11-12")) {
            val held = plan.copy(holds = listOf(PlanHold(from, "2026-11-14", PlanHoldKind.EASY, share = 0.7, cause = PlanHoldCause.PAIN)))
            save(held)
            val run = assertNotNull(env.sync(), from)
            assertNull(run.applied, from)
            assertTrue(run.pending.single().startsWith("VDOT waits for now. "), "$from: ${run.pending}")
            assertEquals(held, env.plans.current()?.plan, from)
        }
        save(plan)
        assertEquals(AdaptationKind.CHECKPOINT_RAISE, assertNotNull(env.sync()).applied?.kind)
    }

    @Test
    fun noRaiseInsideTheTaper() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(
            env.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2026-12-27")))
        ).plan
        val taperIdx = plan.weeks.sortedBy { it.weekNumber }.indexOfFirst { it.phase == PlanPhase.TAPER }
        assertTrue(taperIdx > 0, "a race plan ends with a taper")
        val taperTue = LocalDate.parse(plan.startDate).plusDays(taperIdx * 7L + 1).toString()
        assertTrue(inTaper(plan, taperTue))
        env.runPlanBefore(plan, taperTue)
        env.raceFaster(plan, LocalDate.parse(taperTue).minusDays(1).toString())
        env.at(taperTue)

        val run = assertNotNull(env.sync())
        assertEquals(CheckpointAction.RAISE, run.checkpoint?.action)
        assertNull(run.applied)
        assertTrue(run.pending.any { it.startsWith("VDOT is not changed during the taper.") }, run.pending.toString())
        assertEquals(plan, env.plans.current()?.plan)
    }

    @Test
    fun twoSignalsOutsideTheirBandDeferTodayReadOnlyAndNeverAddLoad() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        val qDay = planSessions(plan).first { it.date >= "2026-11-10" && isPlannedQuality(it.session) }.date
        env.runPlanBefore(plan, qDay)
        // Weeks of steady resting HR and HRV, then three mornings well off both.
        val today = LocalDate.parse(qDay)
        env.db.wellnessDao().upsert(
            (0L..34L).map { back ->
                val d = today.minusDays(back)
                wellness(d.toString(), if (back <= 2) 64 else 48, hrv = if (back <= 2) 25.0 else 60.0)
            }
        )
        env.at(qDay)

        val run = assertNotNull(env.sync())
        val view = assertNotNull(run.today)
        assertNull(run.applied, "readiness is never saved")
        assertEquals(plan, env.plans.current()?.plan)
        assertTrue(view.deferred != null || view.deload, "low readiness defers or deloads: ${view.reasons}")
        assertTrue(view.today != view.planned)
        assertTrue(neverAddsLoad(plan, view.plan!!, env.progress.progress.first(), qDay), "readiness never adds load")

        // The state the plan screen reads carries today's view.
        val state = assertNotNull(env.adaptation.state.first())
        assertEquals(view, state.today)
        assertTrue(!state.canUndo && state.lastChange == null)
    }

    @Test
    fun lowHrvAloneKeepsTheSessionButARaisedRestingHrAloneDoesNot() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        val qDay = planSessions(plan).first { it.date >= "2026-11-10" && isPlannedQuality(it.session) }.date
        env.runPlanBefore(plan, qDay)
        val today = LocalDate.parse(qDay)
        fun mornings(rhr: Int, hrv: Double) =
            (0L..34L).map { back -> wellness(today.minusDays(back).toString(), if (back <= 2) rhr else 48, if (back <= 2) hrv else 60.0) }
        env.db.wellnessDao().upsert(mornings(rhr = 48, hrv = 25.0))
        env.at(qDay)

        val view = assertNotNull(assertNotNull(env.sync()).today)
        assertNull(view.deferred)
        assertEquals(view.planned, view.today)
        // A raised resting HR alone moves or eases it, as readiness v1 did.
        env.db.wellnessDao().upsert(mornings(rhr = 64, hrv = 60.0))
        val raised = assertNotNull(env.adaptation.todayView())
        assertTrue(raised.deferred != null || raised.deload, raised.reasons.toString())
        assertTrue(neverAddsLoad(plan, raised.plan!!, env.progress.progress.first(), qDay))
        // So does a clear self-report.
        env.db.wellnessDao().upsert(mornings(rhr = 48, hrv = 60.0))
        env.db.selfReportDao().upsert(SelfReportEntity(qDay, energy = 1, soreness = 2, stress = 2, recordedAt = "${qDay}T06:00:00Z"))
        val eased = assertNotNull(env.adaptation.todayView())
        assertTrue(eased.deferred != null || eased.deload, eased.reasons.toString())
        assertTrue(neverAddsLoad(plan, eased.plan!!, env.progress.progress.first(), qDay))
    }

    @Test
    fun aCardiacRedFlagHaltsAndChangesNothing() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        env.runPlanBefore(plan, "2026-11-09")
        env.raceFaster(plan, "2026-11-07")
        env.at("2026-11-09")

        val run = assertNotNull(env.sync(note = "had chest pain on the hill yesterday"))
        assertTrue(run.halted)
        assertNull(run.applied)
        assertNull(run.checkpoint, "nothing is evaluated once halted")
        val view = assertNotNull(run.today)
        assertTrue(view.halted)
        assertEquals(IllnessKind.CARDIAC, view.illness)
        assertNull(view.today)
        assertTrue(view.reasons.any { it.contains("clinician") }, view.reasons.toString())
        assertEquals(plan, env.plans.current()?.plan)
    }

    @Test
    fun aLegacyPlanStillLoadsAndIsNeverChangedAutomatically() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "legacy-adapt.preferences_pb") }
        store.edit { it[stringPreferencesKey("plan_json")] = LEGACY_PLAN_JSON }
        val plans = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        val progress = PlanProgressRepository(plans, env.holder, env.clock, env.recomputer, dispatcher)
        val adaptation = PlanAdaptation(plans, progress, env.holder, env.clock, env.recomputer, dispatcher)
        val legacy = assertNotNull(plans.current()).plan
        // Back on Thursday after missing the start of the legacy week: a break the athlete is back from.
        env.runOn("2026-12-10", 7100L)
        env.at("2026-12-10")
        progress.refresh()

        val run = assertNotNull(adaptation.adapt())
        assertTrue(run.gap.band != GapBand.NONE && !run.gap.ongoing, run.gap.toString())
        assertNull(run.applied)
        assertNull(run.checkpoint)
        assertNotNull(run.today, "today's view still works on a legacy plan")
        val stored = assertNotNull(plans.current())
        assertEquals(legacy, stored.plan)
        assertNull(stored.previous)
        assertEquals("2026-12-10", stored.adaptation?.checkedOn)
    }

    /** 22:00 in Los Angeles is tomorrow in UTC, 06:00 in Auckland is yesterday: Today shows the phone's day, and settles. */
    @Test
    fun todayIsThePhonesDayWhereUtcHasAnother() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.buildPlan()
        val session = planSessions(plan).first { it.date > plan.startDate }
        for ((zone, hour) in listOf("America/Los_Angeles" to 22, "Pacific/Auckland" to 6)) {
            env.clock.zoneId = ZoneId.of(zone)
            env.clock.instant = LocalDate.parse(session.date).atTime(hour, 0).atZone(env.clock.zoneId).toInstant()
            env.runPlanBefore(plan, session.date)
            val today = assertNotNull(env.adaptation.todayView(), zone)
            assertEquals(session.date, today.date, zone)
            assertEquals(today, assertNotNull(env.adaptation.state.first()).today, "the screens get it in $zone")
        }
    }

    @Test
    fun theFirstOpenOfANewDayRunsTheLoopOnce() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.backFromAFourDayBreak()
        env.progress.refresh()

        assertEquals(AdaptationKind.GAP, env.adaptation.adaptIfNewDay()?.applied?.kind)
        assertNull(env.adaptation.adaptIfNewDay(), "already checked today")
        env.at("2026-11-14")
        assertNotNull(env.adaptation.adaptIfNewDay())
    }

    private fun wellness(date: String, rhr: Int, hrv: Double? = null) =
        DailyWellness(date = date, restingHr = rhr, hrvLastNightMs = hrv).toEntity()
}
