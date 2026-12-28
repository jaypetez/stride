package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.UndoResult
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.neverAddsLoad
import org.stride.core.science.plan.plainDate
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.plan.SessionAction
import org.stride.core.shared.plan.SessionState

/** The athlete's own plan changes over the real repositories: week one is run, today is the plan's second Monday. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanEditingTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val severe = PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false)

    private fun TestScope.env() = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)

    private fun TestScope.editing(env: TestEnv) =
        PlanEditing(env.plans, env.adaptation, env.progress, env.prefs, env.clock, UnconfinedTestDispatcher(testScheduler))

    private suspend fun TestEnv.plan(): TrainingPlan {
        clock.instant = PLAN_CREATED_AT
        val created = plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-10")))
        val plan = assertIs<PlanResult.Created>(created).plan
        clock.instant = Instant.parse("${TODAY}T07:00:00Z")
        db.activityDao().upsert(planRuns(plan, LocalDate.parse(TODAY)).map { it.toEntity(clock.zone()) })
        progress.refresh()
        return plan
    }

    private fun TrainingPlan.nextRun() = planSessions(this).first { it.date > TODAY }

    /** A fever: no run goes onto its days, and when it is taken back the week is the saved one again. */
    @Test
    fun noRunMovesOntoAHeldDayAndTheOriginalReturns() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val before = editing.week(null).first()
        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val until = assertNotNull(env.adaptation.holdToday().hold?.until)

        assertTrue(assertNotNull(editing.week(null).first()).totals != before?.totals, "the week is drawn eased")
        val later = planSessions(plan).first { it.date > until }.date
        for (request in listOf(PlanEditRequest.Move(later, until), PlanEditRequest.AddTuneUp(until, 5_000.0))) {
            val preview = assertNotNull(editing.preview(request)).preview
            assertEquals(PlanEditStatus.REFUSED, preview.status)
            assertFalse(preview.canApply)
        }
        assertEquals(plan, env.plans.current()?.plan, "the saved plan never changes")

        assertTrue(env.adaptation.takeBackCheckIn())
        assertEquals(before, editing.week(null).first())
    }

    /** A cardiac stop: no week, no preview, nothing applied and nothing rebuilt, until a clinician has cleared the runner. */
    @Test
    fun aStopPausesEveryChange() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val before = editing.week(null).first()
        val draft = assertNotNull(editing.preview(PlanEditRequest.Skip(plan.nextRun().date)))
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)

        assertNull(editing.week(null).first())
        assertNull(editing.preview(PlanEditRequest.Skip(plan.nextRun().date)))
        assertEquals(PlanSaveResult.NothingToSave, editing.apply(draft))
        assertEquals(ManualReplanResult.Paused, env.adaptation.replanNow())
        assertEquals(plan, env.plans.current()?.plan)

        assertTrue(env.adaptation.confirmClearedByClinician())
        assertEquals(before, editing.week(null).first())
    }

    @Test
    fun anEditIsSavedOnlyOnConfirmationAndUndone() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val run = plan.nextRun()

        val draft = assertNotNull(editing.preview(PlanEditRequest.Skip(run.date)))
        assertTrue(draft.preview.canApply, draft.preview.message)
        assertEquals(plan, env.plans.current()?.plan, "a preview saves nothing")

        val saved = assertIs<PlanSaveResult.Saved>(editing.apply(draft)).plan
        assertEquals(2, saved.revision)
        assertEquals(saved, env.plans.current()?.plan)
        assertTrue(neverAddsLoad(plan, saved, env.progress.progress.first(), TODAY))
        assertEquals(planSessions(plan).filter { it.date < TODAY }, planSessions(saved).filter { it.date < TODAY })
        // The same draft again is stale, and so is one made before another change.
        assertEquals(PlanSaveResult.PlanChanged, editing.apply(draft))
        assertEquals(saved, env.plans.current()?.plan)

        assertIs<UndoResult.Restored>(editing.undo())
        assertEquals(plan, env.plans.current()?.plan)
    }

    /** Shown before midnight and confirmed after it: a day of it can be over by then. */
    @Test
    fun aPreviewOfYesterdayIsNotSaved() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val request = PlanEditRequest.Skip(planSessions(plan).filter { it.date > TODAY }[2].date)
        env.clock.instant = Instant.parse("${TODAY}T23:58:00Z")
        val draft = assertNotNull(editing.preview(request))
        assertTrue(draft.preview.canApply, draft.preview.message)
        env.clock.instant = Instant.parse("${TODAY}T23:59:00Z")
        assertIs<PlanSaveResult.Saved>(editing.apply(draft), "still the same day")
        assertIs<UndoResult.Restored>(editing.undo())

        val again = assertNotNull(editing.preview(request))
        env.clock.instant = Instant.parse("${LocalDate.parse(TODAY).plusDays(1)}T00:01:00Z")
        assertEquals(PlanSaveResult.PlanChanged, editing.apply(again))
        assertEquals(plan, env.plans.current()?.plan)
        assertIs<PlanSaveResult.Saved>(editing.apply(assertNotNull(editing.preview(request))), "shown again on the new day")
    }

    /** A sync between the preview and the tap: today's run is done, and the change may put a hard day next to it. */
    @Test
    fun aPreviewFromBeforeARunIsNotSaved() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val request = PlanEditRequest.Skip(plan.nextRun().date)
        val draft = assertNotNull(editing.preview(request))
        env.progress.refresh()
        assertIs<PlanSaveResult.Saved>(editing.apply(draft), "a sync that brings nothing new")
        assertIs<UndoResult.Restored>(editing.undo())

        val again = assertNotNull(editing.preview(request))
        val run = env.db.activityDao().allChronological().last()
        val today = LocalDate.parse(TODAY).toEpochDay() * 86_400 + 3_600
        env.db.activityDao().upsert(listOf(run.copy(id = run.id + 1_000, localDate = TODAY, startEpochSec = today)))
        env.progress.refresh()
        assertEquals(PlanSaveResult.PlanChanged, editing.apply(again))
        assertEquals(plan, env.plans.current()?.plan)
    }

    /** Undo takes back the change the athlete saw, never a later one, and the earlier change stays in the history. */
    @Test
    fun undoNeverTakesBackALaterChange() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val runs = planSessions(plan).filter { it.date > TODAY }
        val first = assertIs<PlanSaveResult.Saved>(editing.apply(assertNotNull(editing.preview(PlanEditRequest.Skip(runs[0].date))))).plan
        val second = assertIs<PlanSaveResult.Saved>(editing.apply(assertNotNull(editing.preview(PlanEditRequest.Skip(runs[1].date))))).plan

        assertEquals(UndoResult.TooLate, editing.undo(first))
        assertEquals(second, env.plans.current()?.plan)
        assertEquals(listOf(first.revision), assertNotNull(env.adaptation.state.first()).history.map { it.revision })

        assertIs<UndoResult.Restored>(editing.undo(second))
        assertEquals(first, env.plans.current()?.plan)
        val state = assertNotNull(env.adaptation.state.first())
        assertFalse(state.canUndo, "one level")
        assertEquals(listOf(first.revision), state.history.map { it.revision })
    }

    /** #1336: an undo gives the revision number back. The next change gets it, but not the undo of the one before. */
    @Test
    fun anUndoneChangeIsNotTakenForTheNextOne() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val runs = planSessions(plan).filter { it.date > TODAY }
        suspend fun skip(n: Int) =
            assertIs<PlanSaveResult.Saved>(editing.apply(assertNotNull(editing.preview(PlanEditRequest.Skip(runs[n].date))))).plan
        val firsts: List<suspend () -> TrainingPlan> =
            listOf({ skip(0) }, { assertIs<ManualReplanResult.Replanned>(env.adaptation.replanNow()).plan })
        for (change in firsts) {
            val first = change()
            assertIs<UndoResult.Restored>(editing.undo(first))
            assertEquals(plan, env.plans.current()?.plan)
            val second = skip(1)
            assertEquals(first.revision, second.revision)

            assertEquals(UndoResult.TooLate, editing.undo(first))
            assertEquals(second, env.plans.current()?.plan, "refused: nothing is written")
            assertIs<UndoResult.Restored>(editing.undo(second))
            assertEquals(plan, env.plans.current()?.plan)
        }
    }

    /** #1330: a moved run that is done would be planned again. A rebuild is still undone, whatever was run. */
    @Test
    fun aMovedRunThatIsDoneIsNotPlannedAgain() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val long = planSessions(plan).first { it.date > TODAY && it.session.type == WorkoutType.LONG }.date
        val (to, draft) = generateSequence(LocalDate.parse(TODAY).plusDays(1)) { it.plusDays(1) }.map { it.toString() }
            .takeWhile { it < long }.toList()
            .firstNotNullOf { day ->
                editing.preview(PlanEditRequest.Move(long, day))?.takeIf { it.preview.canApply }?.let { day to it }
            }
        val moved = assertIs<PlanSaveResult.Saved>(editing.apply(draft)).plan
        assertTrue(env.adaptation.state.first { it?.plan == moved }?.canUndo == true)

        env.ranUntil(moved, to)
        assertFalse(assertNotNull(env.adaptation.state.first { it?.canUndo == false }).canUndo, "not offered")
        val stays = assertIs<UndoResult.Stays>(editing.undo(moved))
        assertEquals("You already ran on ${plainDate(to)}, one of the days this change is about.", stays.why)
        assertEquals(moved, env.plans.current()?.plan)

        val rebuilt = assertIs<ManualReplanResult.Replanned>(env.adaptation.replanNow()).plan
        val next = planSessions(rebuilt).first { it.date > to && it.session.type != WorkoutType.REST }.date
        env.ranUntil(rebuilt, next)
        assertTrue(env.adaptation.state.first { it?.plan == rebuilt }?.canUndo == true)
        assertIs<UndoResult.Restored>(editing.undo(rebuilt))
    }

    /** The day after [last], with every run of [plan] until then done and matched. */
    private suspend fun TestEnv.ranUntil(plan: TrainingPlan, last: String) {
        val today = LocalDate.parse(last).plusDays(1)
        clock.instant = Instant.parse("${today}T07:00:00Z")
        db.activityDao().upsert(planRuns(plan, today).map { it.toEntity(clock.zone()) })
        progress.refresh()
    }

    /** Weeks later a change is history: it is not shown first, and undoing it would bring back days that are over. */
    @Test
    fun anOldChangeIsHistoryAndCannotBeUndone() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val run = env.plan().nextRun()
        val saved = assertIs<PlanSaveResult.Saved>(editing.apply(assertNotNull(editing.preview(PlanEditRequest.Skip(run.date))))).plan
        assertNotNull(assertNotNull(env.adaptation.state.first()).news)

        env.clock.instant = Instant.parse("${LocalDate.parse(TODAY).plusDays(8)}T07:00:00Z")
        val state = assertNotNull(env.adaptation.state.first())
        assertNull(state.news)
        assertFalse(state.canUndo)
        assertEquals(listOf(saved.revision), state.history.map { it.revision })
        assertEquals(UndoResult.TooLate, editing.undo())
        assertEquals(saved, env.plans.current()?.plan)
    }

    /** Corrections of the race date count from the date the plan was built for, and undo gives the days back. */
    @Test
    fun undoGivesTheDaysOfARaceCorrectionBack() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val today = LocalDate.parse("2027-01-04")
        env.clock.instant = Instant.parse("${today}T07:00:00Z")
        env.db.activityDao().upsert(planRuns(plan, today).map { it.toEntity(env.clock.zone()) })
        env.progress.refresh()
        val before = assertNotNull(env.plans.current()).plan
        suspend fun preview(date: String) = assertNotNull(editing.preview(PlanEditRequest.Goal(date = date)))

        val saved = assertIs<PlanSaveResult.Saved>(editing.apply(preview("2027-01-08"))).plan
        assertEquals("2027-01-10", saved.raceBuiltFor)
        assertEquals(saved, env.plans.current()?.plan)
        assertEquals(PlanEditStatus.REFUSED, preview("2027-01-06").preview.status, "four days in total")

        assertIs<UndoResult.Restored>(editing.undo())
        assertEquals(before, env.plans.current()?.plan)
        assertNull(env.plans.current()?.plan?.raceBuiltFor)
        assertTrue(preview("2027-01-07").preview.canApply, "three days are allowed again")
    }

    /** A new name and "Re-plan now" between two corrections leave the limit where it was. */
    @Test
    fun aReplanDoesNotGiveTheDaysOfARaceCorrectionBack() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val today = LocalDate.parse("2027-01-03")
        env.clock.instant = Instant.parse("${today}T07:00:00Z")
        env.db.activityDao().upsert(planRuns(plan, today).map { it.toEntity(env.clock.zone()) })
        env.progress.refresh()
        suspend fun preview(r: PlanEditRequest) = assertNotNull(editing.preview(r))
        val fourDays = PlanEditRequest.Goal(date = "2027-01-06")

        assertIs<PlanSaveResult.Saved>(editing.apply(preview(PlanEditRequest.Goal(date = "2027-01-07"))))
        val named = assertIs<PlanSaveResult.Saved>(editing.apply(preview(PlanEditRequest.Goal(name = "City 10k")))).plan
        assertEquals("City 10k", named.goal.name)
        assertEquals(PlanEditStatus.REFUSED, preview(fourDays).preview.status)

        env.adaptation.replanNow()
        assertEquals("2027-01-10", env.plans.current()?.plan?.raceBuiltFor)
        assertEquals(PlanEditStatus.REFUSED, preview(fourDays).preview.status)
    }

    @Test
    fun aRefusedEditHasNothingToSave() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        assertNull(editing.preview(PlanEditRequest.Skip(TODAY)), "no plan")
        env.plan()
        val draft = assertNotNull(editing.preview(PlanEditRequest.Skip("2026-11-03")))
        assertEquals(PlanEditStatus.REFUSED, draft.preview.status)
        assertEquals(PlanSaveResult.NothingToSave, editing.apply(draft))
    }

    /** The past stays as it was when a race on the way moves or goes, and no race goes onto a day a fever holds. */
    @Test
    fun aTuneUpRaceMovesAndGoesWithoutTouchingThePast() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        env.plan()
        fun TrainingPlan.past() = weeks.flatMap { it.days }.filter { it.date.orEmpty() < TODAY }
        editing.apply(assertNotNull(editing.preview(PlanEditRequest.AddTuneUp("2026-12-06", 5_000.0))))
        val added = assertNotNull(env.plans.current()).plan
        assertEquals(listOf("2026-12-06"), added.tuneUps.orEmpty().map { it.date })

        val move = assertNotNull(editing.preview(PlanEditRequest.MoveTuneUp("2026-12-06", "2026-12-13")))
        assertTrue(move.preview.canApply, move.preview.message)
        val moved = assertIs<PlanSaveResult.Saved>(editing.apply(move)).plan
        assertEquals(listOf("2026-12-13"), moved.tuneUps.orEmpty().map { it.date })
        assertEquals(added.past(), moved.past())

        val off = assertIs<PlanSaveResult.Saved>(
            editing.apply(assertNotNull(editing.preview(PlanEditRequest.RemoveTuneUp("2026-12-13"))))
        ).plan
        assertEquals(added.past(), off.past())
        editing.undo()
        assertEquals(moved, env.plans.current()?.plan)

        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val until = assertNotNull(env.adaptation.holdToday().hold?.until)
        val held = assertNotNull(editing.preview(PlanEditRequest.MoveTuneUp("2026-12-13", until))).preview
        assertEquals(PlanEditStatus.REFUSED, held.status)
        assertFalse(held.canApply)
    }

    @Test
    fun aRaceDateThatIsTooCloseIsRefusedAndSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val plan = env.plan()
        val close = LocalDate.parse(TODAY).plusDays(5).toString()
        val draft = assertNotNull(editing.preview(PlanEditRequest.Goal(date = close)))
        assertEquals(PlanEditStatus.REFUSED, draft.preview.status)
        assertTrue(draft.preview.message.startsWith("That is too close: leave at least 10 days"), draft.preview.message)
        assertNotNull(draft.preview.alternative)
        assertEquals(PlanSaveResult.NothingToSave, editing.apply(draft))
        assertEquals(plan, env.plans.current()?.plan)
    }

    @Test
    fun aNewRaceDateFollowsOnTheProfileAndBack() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        env.plan()
        val draft = assertNotNull(editing.preview(PlanEditRequest.Goal(date = "2027-01-17")))
        assertTrue(draft.preview.canApply, draft.preview.message)
        editing.apply(draft)
        assertEquals("2027-01-17", env.prefs.current().profile.raceGoal?.date)
        assertEquals("2027-01-17", env.plans.current()?.plan?.endDate)
        editing.undo()
        assertEquals("2027-01-10", env.prefs.current().profile.raceGoal?.date)
    }

    /** A race of any distance is the profile's goal too, not a 10 km one. */
    @Test
    fun aCustomRaceDistanceReachesTheProfile() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        env.clock.instant = PLAN_CREATED_AT
        val request = PlanRequest(RaceDistance.CUSTOM, LocalDate.parse("2027-01-10"), customDistanceM = 15_000.0)
        assertIs<PlanResult.Created>(env.plans.create(request))
        assertEquals(15_000.0, env.prefs.current().profile.raceGoal?.distanceM)
    }

    @Test
    fun aPainCheckInRestsThePlanAndAReplanKeepsTheRest() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        val none = editing.previewPain(severe)
        assertEquals(PainLevel.STOP, none.checkIn.level)
        assertEquals(PlanSaveResult.NothingToSave, editing.apply(none), "advice without a plan")

        val plan = env.plan()
        val draft = editing.previewPain(severe)
        assertFalse(draft.checkIn.runToday)
        assertTrue(draft.checkIn.canApply)
        val saved = assertIs<PlanSaveResult.Saved>(editing.apply(draft)).plan
        assertTrue(neverAddsLoad(plan, saved, env.progress.progress.first(), TODAY))

        env.adaptation.replanNow()
        val week = assertNotNull(editing.week().first())
        assertTrue(week.days.all { d -> d.sessions.all { it.state == SessionState.REST } }, "a re-plan keeps the rest: $week")
        assertEquals("Resting because of pain", week.days.first().note)
    }

    @Test
    fun aDeletedPlanComesBackWithItsProgress() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        assertFalse(editing.delete(), "no plan")
        val plan = env.plan()
        val key = planSessions(plan).first().key
        env.progress.mark(key, PlanProgressAction.SKIPPED)
        val stored = env.plans.current()
        val progress = env.progress.progress.first()

        assertTrue(editing.delete())
        assertNull(env.plans.current())
        assertTrue(env.db.planProgressDao().entries(plan.id).isEmpty())
        assertTrue(editing.canRestoreDeleted.first())
        assertEquals(plan, editing.restoreDeleted())
        assertEquals(stored, env.plans.current())
        assertEquals(progress, env.progress.progress.first())
        assertFalse(editing.canRestoreDeleted.first())

        // A new plan, or deleting for good, drops the kept copy.
        editing.delete()
        env.plan()
        assertFalse(editing.canRestoreDeleted.first())
        assertNull(editing.restoreDeleted())
        editing.delete()
        env.plans.delete()
        assertFalse(editing.canRestoreDeleted.first())
    }

    @Test
    fun wipingTheAppDropsTheKeptDeletedPlan() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        env.plan()
        editing.delete()
        assertTrue(editing.canRestoreDeleted.first())

        env.plans.wipe()
        assertFalse(editing.canRestoreDeleted.first())
        assertNull(editing.restoreDeleted())
        assertNull(env.plans.current())
    }

    @Test
    fun theWeekAndSessionFollowThePlan() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val editing = editing(env)
        assertNull(editing.week().first())
        val plan = env.plan()
        val week = assertNotNull(editing.week().first())
        assertEquals(2, week.weekNumber)
        assertTrue(week.isCurrent)
        val last = assertNotNull(editing.week(1).first())
        assertTrue(last.totals.doneRuns > 0)

        val done = assertNotNull(editing.session(planSessions(plan).first().key) { "hint" }.first())
        assertEquals(SessionState.DONE, done.state)
        assertNotNull(done.matchedRunId)
        assertEquals("hint", done.fuelHint)
        assertFalse(SessionAction.MOVE in done.actions)
        val ahead = assertNotNull(editing.session(plan.nextRun().key).first())
        assertTrue(ahead.actions.containsAll(listOf(SessionAction.MOVE, SessionAction.SHORTEN, SessionAction.SKIP)))
    }

    private companion object {
        /** The plan's second Monday. */
        const val TODAY = "2026-11-09"
    }
}
