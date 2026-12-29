package org.stride.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.AdaptationLog
import org.stride.core.data.plan.AppliedAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PreviousPlan
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.model.RaceGoal
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.plan.PLAN_MIN_START_WEEKLY_KM
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.sessionTotals
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.plan.withSteps
import org.stride.core.shared.plan.SafetyChange
import org.stride.core.shared.plan.SafetyReason

/** MVP-018: plans are generated from the demo athlete, saved as JSON and only ever returned when valid. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun createSavesAValidPlanAndRecordsTheGoal() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(tmp.root, "${PlanRepository.FILE_NAME}.preferences_pb")
        }
        val repo = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        assertNull(repo.plan.first())

        val ctx = repo.guardrailContext()
        assertNotNull(ctx.seedCtl, "demo history seeds the CTL ramp check")
        val race = LocalDate.parse("2027-02-28")
        val result = repo.create(PlanRequest(RaceDistance.HALF, race, goalTimeSec = 6000.0))
        val created = assertIs<PlanResult.Created>(result)

        val shown = assertNotNull(repo.plan.first())
        assertEquals(created.plan, shown)
        assertTrue(validatePlan(shown, created.context).valid)
        assertEquals(PlanMethodology.DANIELS, shown.methodology)
        assertTrue(shown.weeks.any { it.danielsPhase != null }, "Daniels phases survive the store")
        assertEquals(race.toString(), env.prefs.current().profile.raceGoal?.date)
        assertEquals(6000.0, env.prefs.current().profile.raceGoal?.targetTimeSec)

        repo.delete()
        assertNull(repo.plan.first())
    }

    /** A race's target and course are for its distance: another one on the same day starts without them, the same one keeps them. */
    @Test
    fun aNewDistanceOnTheSameDayForgetsTheTargetAndTheCourse() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val racePlans = RacePlanRepository(env.holder, dispatcher)
        val race = LocalDate.parse("2027-02-28")
        suspend fun create(distance: RaceDistance) = assertIs<PlanResult.Created>(env.plans.create(PlanRequest(distance, race)))
        suspend fun entered() = racePlans.observe(race.toString()).first()
        suspend fun enter() = racePlans.update(race.toString()) {
            val course = listOf(ElevationPoint(0.0, 10.0), ElevationPoint(5_000.0, 30.0))
            it.copy(targetSec = 5_700.0, startTime = "09:30", courseName = "City", course = course, splitsReady = true)
        }
        create(RaceDistance.HALF)
        enter()
        val half = entered()
        create(RaceDistance.HALF)
        assertEquals(half, entered(), "the same race")

        val forgotten = half.copy(targetSec = null, courseName = null, course = null, splitsReady = false)
        create(RaceDistance.TEN_K)
        assertEquals(forgotten, entered(), "the plan was replaced")

        enter()
        env.plans.delete()
        assertEquals(half, entered())
        create(RaceDistance.HALF)
        assertEquals(forgotten, entered(), "the plan was deleted before")

        enter()
        val saved = assertNotNull(env.plans.current())
        val longer = saved.plan.copy(goal = saved.plan.goal.copy(distance = RaceDistance.CUSTOM, customDistanceM = 21_000.0))
        assertTrue(env.plans.update(saved, saved.copy(plan = longer), revision = true))
        assertEquals(forgotten, entered(), "the goal was edited")
    }

    /** The profile form keeps a half as 21,097.5 m, a plan as 21,097: planning for the race entered there changes nothing. */
    @Test
    fun aPlanForTheProfilesOwnHalfKeepsTheTargetAndTheCourse() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val racePlans = RacePlanRepository(env.holder, dispatcher)
        val race = LocalDate.parse("2027-02-28")
        env.prefs.updateProfile(env.prefs.current().profile.copy(raceGoal = RaceGoal(21_097.5, race.toString())))
        racePlans.update(race.toString()) {
            it.copy(targetSec = 5_700.0, courseName = "City", course = listOf(ElevationPoint(0.0, 10.0), ElevationPoint(5_000.0, 30.0)))
        }
        val entered = racePlans.observe(race.toString()).first()
        assertNull(env.plans.current())

        assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.HALF, race)))
        assertEquals(entered, racePlans.observe(race.toString()).first())
    }

    /** MVP-025: the plan starts from the demo athlete's last 4 weeks, not fixed minutes. */
    @Test
    fun createSeedsThePlanFromRecentActivities() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "seed.preferences_pb") }
        val repo = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        assertNull(repo.fitnessSeed(), "no history, no seed")
        val unseeded = assertIs<PlanResult.Created>(repo.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        assertNull(unseeded.seed)

        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val seed = assertNotNull(repo.fitnessSeed(), "the demo history has recent runs")
        assertTrue(seed.runCount >= 3 && seed.weeklyMinutes > 0 && seed.longestRunMin > 0)
        val created = assertIs<PlanResult.Created>(repo.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"))))
        assertEquals(seed, created.seed)
        // PLAN-049: a Daniels plan whose inputs come from the same history (PLAN-026): the activities' last 4 weeks set
        // week 1's km and their last 30 days are the single-run spike baseline it is stored and re-validated with.
        assertEquals(PlanMethodology.DANIELS, created.plan.methodology)
        val unseededWeek1 = unseeded.plan.weeks.first().targetDistanceKm!!
        assertTrue(unseededWeek1 <= PLAN_MIN_START_WEEKLY_KM, "no history starts at the $PLAN_MIN_START_WEEKLY_KM km floor: $unseededWeek1")
        assertTrue(created.context.recentRuns!!.size > unseeded.context.recentRuns!!.size, "the demo runs are the spike baseline")
        assertTrue(validatePlan(created.plan, created.context).valid)
        assertEquals(created.plan, repo.plan.first())
    }

    @Test
    fun refusesToSaveAnInvalidPlan() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "plan.preferences_pb") }
        val repo = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        val plan = assertIs<PlanResult.Created>(repo.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))).plan
        val broken = plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(days = w.days.filter { d -> d.sessions.none { it.type.name == "REST" } })
            }
        )
        assertFailsWith<IllegalArgumentException> { repo.save(StoredPlan(broken, repo.guardrailContext())) }
        assertEquals(plan, repo.plan.first())
    }

    /**
     * PLAN-047: a plan saved before WorkoutSuggestion gained `steps`/`vdot`/`thresholdSpeedMps`/`libraryId`/`source`/`heat`
     * still decodes (the new fields default to null), and a structured session round-trips through the store.
     */
    @Test
    fun decodesAPlanSavedBeforeStructuredStepsAndRoundTripsSteps() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "legacy.preferences_pb") }
        store.edit { it[stringPreferencesKey("plan_json")] = LEGACY_PLAN_JSON }
        val repo = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)

        val legacy = assertNotNull(repo.plan.first(), "a plan saved by the pre-PLAN-047 app still loads")
        val sessions = legacy.weeks.single().days.flatMap { it.sessions }
        assertEquals(7, sessions.size)
        assertTrue(sessions.all { it.steps == null && it.vdot == null && it.thresholdSpeedMps == null && it.heat == null })
        assertTrue(sessions.all { it.libraryId == null && it.source == null })
        // PLAN-049: nor the Daniels fields (methodology, danielsPhase, goal preferences).
        assertNull(legacy.methodology)
        assertTrue(legacy.weeks.all { it.danielsPhase == null })
        assertNull(legacy.goal.preferences)
        // PLAN-060: nor the re-plan fields; a stored plan without a revision is revision 1.
        assertNull(legacy.revision)
        assertNull(legacy.replannedFrom)
        assertNull(legacy.replanReason)
        assertNull(legacy.checkpoints)
        val threshold = sessions.single { it.type == WorkoutType.THRESHOLD }
        assertEquals(241.0, threshold.targetPaceSecPerKm)

        val steps = listOf<WorkoutStep>(
            SimpleStep(StepKind.WARMUP, StepIntensity.E, durationSec = 600.0, paceRange = StepPaceRange(330.0, 360.0)),
            RepeatStep(
                3,
                listOf(
                    SimpleStep(StepKind.WORK, StepIntensity.T, durationSec = 480.0, paceRange = StepPaceRange(250.0, 254.0)),
                    SimpleStep(StepKind.RECOVERY, StepIntensity.JOG, durationSec = 90.0)
                )
            ),
            SimpleStep(StepKind.COOLDOWN, StepIntensity.E, durationSec = 600.0, paceRange = StepPaceRange(330.0, 360.0))
        )
        val structured = withSteps(threshold, steps).copy(vdot = 50.0, libraryId = "T-cruise-3x8", source = "DRF4 Table 4.2")
        val updated = legacy.copy(
            weeks = legacy.weeks.map { w ->
                w.copy(days = w.days.map { d -> d.copy(sessions = d.sessions.map { if (it == threshold) structured else it }) })
            },
            revision = 2,
            replannedFrom = legacy.startDate,
            replanReason = "Missed a week with a cold"
        )
        repo.save(StoredPlan(updated, PlanGuardrailContext()))
        val reloaded = assertNotNull(repo.plan.first())
        assertEquals(updated, reloaded)
        val reloadedThreshold = reloaded.weeks.single().days.flatMap { it.sessions }.single { it.type == WorkoutType.THRESHOLD }
        assertEquals(steps, reloadedThreshold.steps)
        assertEquals(sessionTotals(steps).durationSec, reloadedThreshold.targetDurationSec)
    }

    /** PLAN-063: a new revision keeps the previous one for a single undo, which restores it exactly. */
    @Test
    fun undoRestoresThePreviousRevisionExactlyOnce() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.clock.instant = PLAN_CREATED_AT
        assertEquals(UndoResult.NothingToUndo, env.plans.undo(), "no plan")
        val plan = assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(8))).plan
        val original = assertNotNull(env.plans.current())
        assertNull(original.previous)
        assertNull(original.adaptation)
        assertEquals(UndoResult.NothingToUndo, env.plans.undo(), "a new plan has nothing to undo")

        val change = AppliedAdaptation("gap:2026-11-09:2026-11-12", AdaptationKind.GAP, "2026-11-13", 2, listOf("Back after 4 days."))
        val revised = plan.copy(revision = 2, replannedFrom = "2026-11-13", replanReason = "Back after 4 days.")
        env.plans.saveRevision(
            StoredPlan(revised, original.context, adaptation = AdaptationLog(lastAppliedOn = "2026-11-13", lastChange = change))
        )
        val saved = assertNotNull(env.plans.current())
        assertEquals(revised, saved.plan)
        assertEquals(PreviousPlan(plan, original.context), saved.previous)

        // A second revision keeps only the one before it (one level).
        val third = revised.copy(revision = 3)
        env.plans.saveRevision(saved.copy(plan = third))
        assertEquals(revised, env.plans.current()?.previous?.plan)

        val undone = assertIs<UndoResult.Restored>(env.plans.undo())
        assertEquals(revised, undone.plan)
        assertEquals(change, undone.undone)
        val restored = assertNotNull(env.plans.current())
        assertEquals(revised, restored.plan)
        assertEquals(original.context, restored.context)
        assertNull(restored.previous)
        assertEquals(listOf(change.key), restored.adaptation?.dismissed)
        assertNull(restored.adaptation?.lastChange)
        assertEquals(UndoResult.NothingToUndo, env.plans.undo())
    }

    /** #1088: what was changed to keep the plan safe stays with it through every revision; a new plan starts its own list. */
    @Test
    fun theSafetyListStaysWithItsPlan() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.plans.create(PlanRequest.build(8))
        val new = assertNotNull(env.plans.current())
        assertNull(new.safety, "nothing had to change")
        val list = listOf(SafetyChange(2, null, listOf(SafetyReason.BUILD_UP), beforeM = 40_000.0, afterM = 35_000.0))
        env.plans.save(new.copy(safety = list))
        env.plans.saveRevision(StoredPlan(new.plan.copy(revision = 2), new.context))
        assertEquals(list, env.plans.current()?.safety, "a revision")
        assertIs<UndoResult.Restored>(env.plans.undo())
        val back = assertNotNull(env.plans.current())
        assertEquals(list, back.safety, "an undo")
        assertTrue(env.plans.update(back, StoredPlan(new.plan.copy(revision = 2), new.context), revision = true))
        assertEquals(list, env.plans.current()?.safety, "an update")
        // #1323: a rebuild that cut a run comes with the longer list.
        val cut = list + SafetyChange(1, "2026-10-01", listOf(SafetyReason.BUILD_UP), beforeM = 9_000.0, afterM = 7_000.0)
        assertTrue(env.plans.update(assertNotNull(env.plans.current()), back.copy(safety = cut), revision = true))
        assertEquals(cut, env.plans.current()?.safety, "a rebuild that cut a run")
        env.clock.instant = env.clock.instant.plusSeconds(60)
        env.plans.create(PlanRequest.build(6))
        assertNull(env.plans.current()?.safety, "another plan")
    }

    /** PLAN-063: a plan stored before StoredPlan gained `previous` and `adaptation` loads, and they are never written empty. */
    @Test
    fun storedPlansFromBeforeTheAdaptationLoopStillLoad() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "pre-063.preferences_pb") }
        store.edit { it[stringPreferencesKey("plan_json")] = LEGACY_PLAN_JSON }
        val repo = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        val stored = assertNotNull(repo.current())
        assertNull(stored.previous)
        assertNull(stored.adaptation)
        repo.save(stored)
        val raw = store.data.first()[stringPreferencesKey("plan_json")]!!
        assertTrue(
            "\"previous\":" !in raw && "\"adaptation\":" !in raw && "\"safety\":" !in raw,
            "absent fields stay absent: older app versions read it"
        )
        assertEquals(stored, repo.current())
    }

    /** MVP-026: a build plan is seeded, saved and leaves the profile's race goal alone. */
    @Test
    fun createBuildPlanIsSeededAndKeepsTheRaceGoal() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "build.preferences_pb") }
        val repo = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        val goalBefore = env.prefs.current().profile.raceGoal
        val seed = assertNotNull(repo.fitnessSeed())

        val created = assertIs<PlanResult.Created>(repo.create(PlanRequest.build(8)))
        assertEquals(PlanKind.BUILD, created.plan.kind)
        assertEquals(8, created.plan.weeks.size)
        assertEquals(seed, created.seed)
        assertEquals(created.plan, repo.plan.first())
        assertEquals(goalBefore, env.prefs.current().profile.raceGoal)
    }
}

/** A StoredPlan JSON exactly as the app saved it before PLAN-047 (no step, anchor, library or heat fields). */
internal val LEGACY_PLAN_JSON = listOf(
    "{\"plan\":{\"id\":\"plan-legacy\",\"createdAt\":\"2026-12-01T08:00:00Z\",\"goal\":{\"distance\":\"10k\",\"date\":\"2027-01-31\"},\"",
    "startDate\":\"2026-12-07\",\"endDate\":\"2026-12-13\",\"summary\":\"1-week 10k plan.\",\"weeks\":[{\"weekNumber\":1,\"phase\":\"",
    "base\",\"focus\":\"Aerobic base\",\"targetTss\":231.0,\"targetDistanceKm\":49.44,\"days\":[{\"day\":1,\"date\":\"2026-12-07\",\"",
    "sessions\":[{\"type\":\"rest\",\"title\":\"Rest day\",\"description\":\"Full rest. Recovery is when adaptation happens.\",\"",
    "date\":\"2026-12-07\",\"targetDurationSec\":0.0,\"targetTss\":0.0,\"rationale\":\"Rest days let fitness consolidate and ",
    "reduce injury risk.\"}]},{\"day\":2,\"date\":\"2026-12-08\",\"sessions\":[{\"type\":\"easy\",\"label\":\"E\",\"title\":\"Easy run ",
    "(45 min)\",\"description\":\"45 min at a conversational, aerobic pace.\",\"date\":\"2026-12-08\",\"targetDistanceM\":8100",
    ".0,\"targetDurationSec\":2700.0,\"targetPaceSecPerKm\":333.0,\"targetHrZone\":2,\"targetTss\":35.0,\"rationale\":\"Most w",
    "eekly volume should be easy (the ~80/20 principle) to build aerobic fitness while staying fresh.\"}]},{\"day\":3,",
    "\"date\":\"2026-12-09\",\"sessions\":[{\"type\":\"threshold\",\"label\":\"T\",\"title\":\"Threshold session (50 min)\",\"descript",
    "ion\":\"Warm up, then threshold intervals (e.g. 3-4 × 8 min at T pace, 90s jog), then cool down (~50 min total).",
    "\",\"date\":\"2026-12-09\",\"targetDistanceM\":11640.0,\"targetDurationSec\":3000.0,\"targetPaceSecPerKm\":241.0,\"targetH",
    "rZone\":4,\"targetTss\":65.0,\"rationale\":\"Targeted intensity to drive the specific adaptation for this phase; kee",
    "p the hard parts controlled.\"}]},{\"day\":4,\"date\":\"2026-12-10\",\"sessions\":[{\"type\":\"easy\",\"label\":\"E\",\"title\":\"",
    "Easy run (40 min)\",\"description\":\"40 min at a conversational, aerobic pace.\",\"date\":\"2026-12-10\",\"targetDistan",
    "ceM\":7200.0,\"targetDurationSec\":2400.0,\"targetPaceSecPerKm\":333.0,\"targetHrZone\":2,\"targetTss\":31.0,\"rationale",
    "\":\"Most weekly volume should be easy (the ~80/20 principle) to build aerobic fitness while staying fresh.\"}]},",
    "{\"day\":5,\"date\":\"2026-12-11\",\"sessions\":[{\"type\":\"rest\",\"title\":\"Rest day\",\"description\":\"Full rest. Recovery ",
    "is when adaptation happens.\",\"date\":\"2026-12-11\",\"targetDurationSec\":0.0,\"targetTss\":0.0,\"rationale\":\"Rest day",
    "s let fitness consolidate and reduce injury risk.\"}]},{\"day\":6,\"date\":\"2026-12-12\",\"sessions\":[{\"type\":\"easy\",",
    "\"label\":\"E\",\"title\":\"Easy run (45 min)\",\"description\":\"45 min at a conversational, aerobic pace.\",\"date\":\"2026",
    "-12-12\",\"targetDistanceM\":8100.0,\"targetDurationSec\":2700.0,\"targetPaceSecPerKm\":333.0,\"targetHrZone\":2,\"targe",
    "tTss\":35.0,\"rationale\":\"Most weekly volume should be easy (the ~80/20 principle) to build aerobic fitness whil",
    "e staying fresh.\"}]},{\"day\":7,\"date\":\"2026-12-13\",\"sessions\":[{\"type\":\"long\",\"label\":\"E\",\"title\":\"Long run (80",
    " min)\",\"description\":\"80 min steady long run to build aerobic durability.\",\"date\":\"2026-12-13\",\"targetDistance",
    "M\":14400.0,\"targetDurationSec\":4800.0,\"targetPaceSecPerKm\":333.0,\"targetHrZone\":2,\"targetTss\":65.0,\"rationale\"",
    ":\"Most weekly volume should be easy (the ~80/20 principle) to build aerobic fitness while staying fresh.\"}]}]}",
    "],\"kind\":\"race\"},\"context\":{\"experienceLevel\":\"intermediate\"}}"
).joinToString("")
