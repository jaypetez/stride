package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.plan.UndoResult
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.danielsWeekTotals
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.validatePlan

/** What the app saves over a kept pain answer, a sync, a re-plan, an undo or a new plan, adds nothing to a day it holds. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HeldDaysRebuildTest : PainAppCase() {
    /** Five weeks of [week] and a race week (R rest, E easy, Q hard, X race) from the day after [DAY], in place of the saved plan. */
    private suspend fun PainApp.handPlan(week: String, easyMin: Double): TrainingPlan {
        val first = DAY.plusDays(1)
        val weeks = (List(5) { week } + "REEEERX").mapIndexed { w, days ->
            val made = days.mapIndexed { d, c ->
                val date = first.plusDays(w * 7L + d).toString()
                val session = when (c) {
                    'R' -> makeSession(WorkoutType.REST, 0.0, THRESHOLD_MPS, date = date)
                    'E' -> makeSession(WorkoutType.EASY, easyMin, THRESHOLD_MPS, date = date)
                    'Q' -> makeSession(WorkoutType.THRESHOLD, 50.0, THRESHOLD_MPS, date = date)
                    else -> makeSession(WorkoutType.RACE, 40.0, THRESHOLD_MPS, date = date)
                }
                PlanDay(day = d + 1, date = date, sessions = listOf(session))
            }
            danielsWeekTotals(PlanWeek(weekNumber = w + 1, phase = PlanPhase.BUILD, focus = "test", days = made))
        }
        val end = first.plusDays(41).toString()
        val hand = TrainingPlan(
            id = "hand",
            createdAt = "${first}T00:00:00Z",
            methodology = PlanMethodology.DANIELS,
            goal = RaceGoal(distance = RaceDistance.TEN_K, name = "10k", date = end),
            startDate = first.toString(),
            endDate = end,
            weeks = weeks
        )
        save(hand)
        return hand
    }

    /** [plan] as saved for the first time: nothing is known of any change to it. */
    private suspend fun PainApp.save(plan: TrainingPlan) {
        val stored = assertNotNull(env.plans.current())
        assertTrue(env.plans.update(stored, StoredPlan(plan, PlanGuardrailContext())))
        env.progress.refresh()
        assertEquals(plan, saved())
    }

    /** Every day of [plan] up to today was run, but for the [missed] ones. */
    private suspend fun PainApp.ran(plan: TrainingPlan, missed: ClosedRange<LocalDate>) {
        val runs = planRuns(plan, env.clock.today().plusDays(1)).filter {
            Instant.ofEpochSecond(it.startEpochSec).atZone(env.clock.zone()).toLocalDate() !in missed
        }
        env.db.activityDao().upsert(runs.map { it.toEntity(env.clock.zone()) })
        env.progress.refresh()
    }

    private fun TrainingPlan.minutes(day: LocalDate): Double =
        on(day).filter { it.type != WorkoutType.REST && it.type != WorkoutType.RACE }.sumOf { it.targetDurationSec ?: 0.0 } / 60

    /** What a sync saves for the [missed] days adds nothing to a day of any pain answer that the plan does not know of. */
    private suspend fun PainApp.assertNoSyncAddsToAPainDay(plan: TrainingPlan, rebuilt: Boolean) {
        val today = env.clock.today()
        val answers = listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE).map { pain(it) } +
            pain(PainSeverity.MILD, note = "severe pain")
        for (answer in answers) {
            val why = "${answer.severity} ${answer.note.orEmpty()}"
            save(plan)
            adaptation.checkInPain(answer.copy(since = today.toString()))
            val held = assertNotNull(hold().pain).unsavedDays
            adaptation.afterSync()
            if (rebuilt) assertEquals(AdaptationKind.GAP, env.plans.current()?.adaptation?.lastChange?.kind, why)
            val shown = shown().plan
            val until = LocalDate.parse(held.maxOf { it.to })
            assertTrue(until > today, why)
            generateSequence(today) { it.plusDays(1) }.takeWhile { it <= until }.forEach { d ->
                for ((name, now) in listOf("saved" to saved(), "shown" to shown)) {
                    assertTrue(now.minutes(d) <= plan.minutes(d) + 0.01, "$why, $name, $d: ${now.minutes(d)} of ${plan.minutes(d)}")
                    assertTrue(plan.on(d).any(::isPlannedQuality) || now.on(d).none(::isPlannedQuality), "$why, $name, $d")
                }
            }
            assertNoPain(storedText(), "$why: the reasons name none")
        }
    }

    @Test
    fun aMissedHardSessionIsNotSavedOntoAPainDay() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        app.at(DAY.plusDays(10))
        app.ran(plan, missed = DAY.plusDays(8)..DAY.plusDays(9))
        app.adaptation.afterSync()
        val next = DAY.plusDays(11)
        assertTrue(app.saved().on(next).any(::isPlannedQuality), "without pain it moves to the next day")

        app.assertNoSyncAddsToAPainDay(plan, rebuilt = false)
    }

    @Test
    fun aRebuildAfterEightDaysOffAddsNothingToAPainDay() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("EEREEEE", easyMin = 25.0)
        app.at(DAY.plusDays(16))
        app.ran(plan, missed = DAY.plusDays(8)..DAY.plusDays(15))
        app.adaptation.afterSync()
        val rest = DAY.plusDays(17)
        assertEquals(0.0, plan.minutes(rest))
        assertTrue(app.saved().minutes(rest) > 0, "without pain the rebuilt plan runs on a rest day")

        app.assertNoSyncAddsToAPainDay(plan, rebuilt = true)
    }

    /** The days from today on that the kept answers hold and the plan does not know of, and those on which [now] is harder or longer. */
    private suspend fun PainApp.worseThan(before: TrainingPlan, now: TrainingPlan, until: LocalDate): List<LocalDate> =
        generateSequence(env.clock.today()) { it.plusDays(1) }.takeWhile { it <= until }.filter { d ->
            now.on(d).any(::isPlannedQuality) || now.minutes(d) > before.minutes(d) + 0.01
        }.toList()

    private suspend fun PainApp.heldUntil(): LocalDate = LocalDate.parse(adaptation.heldDays().maxOf { it.to })

    private class Step(val name: String, val run: suspend () -> Unit)

    /** Every answer that leaves the runner training or resting; each is the only one kept. */
    private fun PainApp.answers(): List<Step> =
        listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE).map { s ->
            Step("$s pain") { adaptation.checkInPain(pain(s).copy(since = env.clock.today().toString())) }
        } + Step("a fever") { adaptation.checkIn(CheckInSymptom.SYSTEMIC) }

    private suspend fun PainApp.edit(request: PlanEditRequest) {
        assertIs<PlanSaveResult.Saved>(editing.apply(assertNotNull(editing.preview(request))), "$request")
    }

    /** "Re-plan now", new days and a new race all rebuild the plan: a held day gets no more than it had, and nothing hard. */
    @Test
    fun noRebuildTheRunnerAsksForAddsToAHeldDay() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(15)
        app.at(today)
        app.ran(plan, missed = today..today)
        val rebuilds = listOf(
            Step("a re-plan") { assertIs<ManualReplanResult.Replanned>(app.adaptation.replanNow()) },
            Step("new days") { app.edit(PlanEditRequest.Days(longRunDay = 6)) },
            Step("a later race") { app.edit(PlanEditRequest.Goal(date = DAY.plusDays(49).toString())) },
            Step("a longer race") { app.edit(PlanEditRequest.Goal(distance = RaceDistance.HALF)) }
        )
        for (rebuild in rebuilds) {
            app.save(plan)
            rebuild.run()
            assertTrue(app.worseThan(plan, app.saved(), today.plusDays(2)).isNotEmpty(), "${rebuild.name}: without an answer it does")
            for (answer in app.answers()) {
                val case = "${rebuild.name}, ${answer.name}"
                app.save(plan)
                answer.run()
                val until = app.heldUntil()
                assertTrue(until > today, case)
                rebuild.run()
                assertTrue(app.saved() != plan, "$case: rebuilt")
                assertEquals(emptyList(), app.worseThan(plan, app.saved(), until), case)
                assertNoPain(app.storedText(), case)
                app.adaptation.deleteAnswers()
            }
        }
    }

    /** Pain days saved in the plan are its own ceiling: no rebuild adds running to them, or anything hard. */
    @Test
    fun noRebuildAddsToAPainDaySavedInThePlan() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(15)
        app.at(today)
        app.ran(plan, missed = today..today)
        val rebuilds = listOf(
            Step("a re-plan") { assertIs<ManualReplanResult.Replanned>(app.adaptation.replanNow()) },
            Step("new days") { app.edit(PlanEditRequest.Days(longRunDay = 6)) }
        )
        for (rebuild in rebuilds) {
            for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
                val case = "${rebuild.name}, $severity"
                app.save(plan)
                app.adaptation.checkInPain(pain(severity).copy(since = today.toString()))
                assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain(), case)
                val eased = app.saved()
                val until = LocalDate.parse(assertNotNull(eased.holds, case).maxOf { it.to })
                rebuild.run()
                assertTrue(app.saved() != eased, "$case: rebuilt")
                assertEquals(emptyList(), app.worseThan(eased, app.saved(), until), case)
                // The plan's own words may name the pain while its answer is kept; the rebuild adds none.
                val stored = assertNotNull(app.env.plans.current(), case)
                assertNoPain("${stored.plan.replanReason} ${stored.adaptation?.lastChange}", case)
                assertTrue(app.adaptation.deleteAnswers(), case)
                assertNoPain(app.storedText(), "$case: deleted")
            }
        }
    }

    /** The hard session already run is too much for the eased week. That is history, so the undo is still made. */
    @Test
    fun aRebuildIsUndoneInAWeekWithAHardRunBehindIt() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(16)
        app.at(today)
        app.ran(plan, missed = today..today)
        assertTrue(app.saved().on(today.minusDays(1)).any(::isPlannedQuality), "the hard session was yesterday")
        val rebuilds = listOf(
            Step("a re-plan") { assertIs<ManualReplanResult.Replanned>(app.adaptation.replanNow()) },
            Step("new days") { app.edit(PlanEditRequest.Days(longRunDay = 6)) },
            // Rest on most of the held days: with the hard run that week is over its cap, also when the plan is brought back.
            Step("three days a week") { app.edit(PlanEditRequest.Days(runDaysPerWeek = 3)) }
        )
        var accepted = 0
        for (rebuild in rebuilds) {
            for (answer in app.answers()) {
                val case = "${rebuild.name}, ${answer.name}"
                app.save(plan)
                answer.run()
                val until = app.heldUntil()
                rebuild.run()
                val rebuilt = app.saved()
                assertIs<UndoResult.Restored>(app.editing.undo(), case)
                assertEquals(emptyList(), app.worseThan(rebuilt, app.saved(), until), case)
                val stored = assertNotNull(app.env.plans.current(), case)
                assertTrue(validatePlan(stored.plan, stored.context).valid, "$case: it can be read again")
                if (stored.context.accepted != null) accepted++
                app.adaptation.deleteAnswers()
            }
        }
        assertTrue(accepted > 0, "the eased week was over a cap")
    }

    /** Undoing a rebuild during a hold brings the plan back, but no held day gets longer or hard again. */
    @Test
    fun undoingARebuildAddsNothingToAHeldDay() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(15)
        app.at(today)
        app.ran(plan, missed = today..today)
        val rebuilds = listOf(
            Step("a re-plan") { assertIs<ManualReplanResult.Replanned>(app.adaptation.replanNow()) },
            Step("new days") { app.edit(PlanEditRequest.Days(longRunDay = 6)) }
        )
        for (rebuild in rebuilds) {
            app.save(plan)
            rebuild.run()
            assertIs<UndoResult.Restored>(app.editing.undo())
            assertEquals(plan, app.saved(), "without an answer it is exact")

            for (answer in app.answers()) {
                val case = "${rebuild.name}, ${answer.name}"
                app.save(plan)
                answer.run()
                val until = app.heldUntil()
                rebuild.run()
                val rebuilt = app.saved()
                assertIs<UndoResult.Restored>(app.editing.undo(), case)
                assertEquals(emptyList(), app.worseThan(rebuilt, app.saved(), until), case)
                val after = DAY.plusDays(40)
                assertTrue(after > until, case)
                assertEquals(plan.on(after), app.saved().on(after), "$case: the days after it are back")
                app.adaptation.deleteAnswers()
            }
        }
    }

    /**
     * The change was made before the answer. New days are undone with the held days eased. A move or a swap is undone whole or
     * not at all, so no run is lost between two days.
     */
    @Test
    fun undoingAnEarlierChangeAddsNothingToAHeldDay() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(14)
        app.at(today)
        app.ran(plan, missed = today..today)
        val hard = DAY.plusDays(15)
        val easy = DAY.plusDays(16)
        assertTrue(plan.on(hard).any(::isPlannedQuality), "a hard session tomorrow")
        assertEquals(30.0, plan.minutes(easy), 0.01)
        val changes = listOf(
            Step("new days") { app.edit(PlanEditRequest.Days(longRunDay = 6)) },
            Step("a move") { app.edit(PlanEditRequest.Move(hard.toString(), DAY.plusDays(19).toString())) },
            Step("a swap") { app.edit(PlanEditRequest.Swap(hard.toString(), DAY.plusDays(17).toString())) },
            Step(EASY_MOVE) { app.edit(PlanEditRequest.Move(easy.toString(), DAY.plusDays(19).toString())) }
        )
        for (change in changes) {
            for (answer in app.answers()) {
                val case = "${change.name}, ${answer.name}"
                app.save(plan)
                change.run()
                val changed = app.saved()
                assertTrue(changed != plan, case)
                answer.run()
                val until = app.heldUntil()
                val undone = app.editing.undo()
                val back = app.saved()
                when {
                    change.name == "new days" -> {
                        assertTrue(assertIs<UndoResult.Restored>(undone, case).daysHeld, "$case: a hard run tomorrow stays out")
                        generateSequence(today) { it.plusDays(1) }.takeWhile { it <= until }.forEach { d ->
                            val (was, now) = changed.minutes(d) to back.minutes(d)
                            assertTrue(now <= was + 0.01, "$case, $d: $now of $was")
                            assertTrue(changed.on(d).any(::isPlannedQuality) || back.on(d).none(::isPlannedQuality), "$case, $d")
                        }
                    }

                    // Both allow easy running that day; moderate pain only rests the two days before it.
                    change.name == EASY_MOVE && answer.name in listOf("${PainSeverity.MILD} pain", "${PainSeverity.MODERATE} pain") -> {
                        assertFalse(assertIs<UndoResult.Restored>(undone, case).daysHeld, case)
                        assertEquals(plan, back, case)
                    }

                    else -> {
                        assertEquals(UndoResult.Stays(HELD), undone, case)
                        assertEquals(changed, back, case)
                    }
                }
                app.adaptation.deleteAnswers()
            }
        }
    }

    /** Time off taken back while an answer holds some of its days: those stay easy, and every other day is as it was. */
    @Test
    fun undoingTimeOffGivesBackEveryDayThatIsNotHeld() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(14)
        app.at(today)
        app.ran(plan, missed = today..today)
        val off = DAY.plusDays(16) to DAY.plusDays(29)
        for (answer in app.answers()) {
            app.save(plan)
            app.edit(PlanEditRequest.TimeOff(off.first.toString(), off.second.toString()))
            assertTrue(app.saved().on(off.second).none { it.type != WorkoutType.REST }, "the days are off")
            answer.run()
            val until = app.heldUntil()
            assertTrue(until in off.first..off.second, answer.name)
            assertTrue(assertIs<UndoResult.Restored>(app.editing.undo(), answer.name).daysHeld, answer.name)
            val back = app.saved()
            val changed = generateSequence(DAY.plusDays(1)) { it.plusDays(1) }.takeWhile { it.toString() <= plan.endDate.orEmpty() }
                .filter { d -> plan.minutes(d) != back.minutes(d) || plan.on(d).map { it.type } != back.on(d).map { it.type } }
            assertEquals(emptyList(), changed.filterNot { it in today..until }.toList(), "${answer.name}: days outside the hold")
            assertEquals(emptyList(), app.worseThan(plan, back, until), answer.name)
            app.adaptation.deleteAnswers()
        }
    }

    /**
     * The rest days of severe pain are in the plan, and a milder answer two days later does not hold them: an undo would
     * bring a hard run back into them. After "no pain" it is exact.
     */
    @Test
    fun savedPainDaysStayWhileAnotherAnswerIsKept() = test { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(10)
        app.at(today)
        app.ran(plan, missed = today..DAY.plusDays(12))
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = today.toString()))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val eased = app.saved()
        app.at(DAY.plusDays(12))
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = today.toString()))
        assertEquals(UndoResult.Stays(HELD), app.editing.undo())
        assertEquals(eased, app.saved())
        // The mild answer is still kept, but has no day left. The rest days of the severe one still have.
        app.at(DAY.plusDays(15))
        assertTrue(assertNotNull(app.hold().pain).stages.all { it.to < DAY.plusDays(15).toString() })
        assertEquals(UndoResult.Stays(HELD), app.editing.undo())
        assertEquals(eased, app.saved())
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertFalse(assertIs<UndoResult.Restored>(app.editing.undo()).daysHeld)
        assertEquals(plan, app.saved())
    }

    /** The answer that eased the plan still holds the same days, so the plan itself comes back and stays eased by it. */
    @Test
    fun theSameKeptPainAnswerLetsTheEasedPlanBeUndone() = test { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(14)
        app.at(today)
        app.ran(plan, missed = today..today)
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = today.toString()))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val until = LocalDate.parse(assertNotNull(app.hold().pain).stages.maxOf { it.to })
        assertTrue(assertIs<UndoResult.Restored>(app.editing.undo()).daysHeld, "the held days are not as they were")
        assertEquals(plan, app.saved())
        assertEquals(emptyList(), app.worseThan(plan, app.shown().plan, until), "what is shown stays eased")
    }

    /** Once the days of the answer that eased the plan are over, the answer is still kept and stops no undo. */
    @Test
    fun theSamePainAnswerLetsThePlanBeUndoneAfterItsDays() = test { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(14)
        app.at(today)
        app.ran(plan, missed = today..today)
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = today.toString()))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val until = LocalDate.parse(assertNotNull(app.hold().pain).stages.maxOf { it.to })
        app.at(until.plusDays(1))
        assertNotNull(app.hold().pain, "it is still kept")
        assertFalse(assertIs<UndoResult.Restored>(app.editing.undo()).daysHeld)
        assertEquals(plan, app.saved())
    }

    /** The run a tune-up race replaced comes back on a held day as easy running, no longer than the race. */
    @Test
    fun undoingATuneUpOnAHeldDayGivesNoMoreThanTheRace() = test(5.minutes) { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 45.0)
        val today = DAY.plusDays(14)
        app.at(today)
        app.ran(plan, missed = today..today)
        val race = DAY.plusDays(20)
        val far = plan.on(race).sumOf { it.targetDistanceM ?: 0.0 }
        assertTrue(far > RACE_M * 2, "the run it replaces is much longer")
        for (severity in listOf(PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            app.save(plan)
            app.edit(PlanEditRequest.AddTuneUp(race.toString(), RACE_M))
            assertTrue(app.saved().on(race).any { it.type == WorkoutType.RACE }, "the race is in")
            app.adaptation.checkInPain(pain(severity).copy(since = today.toString()))
            assertTrue(app.heldUntil() >= race, "$severity holds the day")
            assertIs<UndoResult.Restored>(app.editing.undo(), "$severity")
            val back = app.saved().on(race)
            assertTrue(back.none { it.type == WorkoutType.RACE || isPlannedQuality(it) }, "$severity")
            assertTrue(back.sumOf { it.targetDistanceM ?: 0.0 } <= RACE_M * 1.02, "$severity: ${back.map { it.targetDistanceM }}")
            app.adaptation.deleteAnswers()
        }
    }

    /** What stayed can be undone once the hold is over, in the week after the change, when no other change came since. */
    @Test
    fun aRefusedUndoWorksOnceTheHoldIsOver() = test { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(14)
        app.at(today)
        app.ran(plan, missed = today..today)
        app.edit(PlanEditRequest.Move(DAY.plusDays(15).toString(), DAY.plusDays(19).toString()))
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = today.toString()))
        assertEquals(UndoResult.Stays(HELD), app.editing.undo())
        app.at(app.heldUntil().plusDays(1))
        assertIs<UndoResult.Restored>(app.editing.undo())
        assertEquals(plan, app.saved())
    }

    /** A stop refuses every undo, and a run left out on a held day stays out: the undo says why. */
    @Test
    fun anUndoThatMayBringNothingBackSaysWhy() = test { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(15)
        app.at(today)
        app.ran(plan, missed = today..today)
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = today.toString()))
        app.edit(PlanEditRequest.Skip(today.toString()))
        val skipped = app.saved()
        // Not "your plan is back": the run stays out while the answer holds the day.
        assertEquals(UndoResult.Stays(HELD), app.editing.undo())
        assertEquals(skipped, app.saved())
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertEquals(UndoResult.Stays("Training is paused."), app.editing.undo())
        assertEquals(skipped, app.saved())
    }

    /** A new plan in place of another one, also when the old one already had the pain's stages in it. */
    @Test
    fun aNewPlanGivesAHeldDayNoMoreThanTheOldOne() = test(5.minutes) { app ->
        app.plan()
        val old = app.handPlan("EEREEEE", easyMin = 25.0)
        val request = PlanRequest(RaceDistance.HALF, DAY.plusWeeks(12))
        app.adaptation.create(request)
        assertTrue(app.worseThan(old, app.saved(), DAY.plusDays(14)).isNotEmpty(), "without an answer it does")
        for (inPlan in listOf(false, true)) {
            app.save(old)
            app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
            val until = app.heldUntil()
            assertTrue(until > DAY.plusDays(7))
            if (inPlan) assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
            val before = app.saved()
            assertIs<PlanResult.Created>(app.adaptation.create(request))
            assertTrue(app.saved().id != old.id)
            assertEquals(emptyList(), app.worseThan(before, app.saved(), until), "the old plan had the stages: $inPlan")
            assertNoPain(app.storedText(), "the old plan had the stages: $inPlan")
            app.adaptation.deleteAnswers()
        }
    }

    /** With no plan before it there is nothing to compare with: the days rest or are eased as the answer says. */
    @Test
    fun theFirstPlanFollowsTheHoldItself() = test { app ->
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        val stages = assertNotNull(app.hold().pain).stages
        assertIs<PlanResult.Created>(app.adaptation.create(PlanRequest(RaceDistance.HALF, DAY.plusWeeks(12))))
        val saved = app.saved()
        val shown = app.shown().plan
        val until = app.heldUntil()
        var easy = 0
        for (d in generateSequence(DAY.plusDays(1)) { it.plusDays(1) }.takeWhile { it <= until }) {
            val stage = assertNotNull(holdOn(stages, d.toString()), "$d")
            assertTrue(saved.on(d).none(::isPlannedQuality), "$d: nothing hard is saved")
            assertTrue(shown.on(d).none(::isPlannedQuality), "$d")
            val most = if (stage.kind == PlanHoldKind.REST) 0.0 else saved.minutes(d) * (stage.share ?: 1.0)
            assertTrue(shown.minutes(d) <= most + 0.5, "$d: ${shown.minutes(d)} of $most")
            if (shown.minutes(d) > 0) easy++
        }
        assertTrue(easy > 0, "some easy days follow the rest")
    }

    /** An answer given between the preview and saving it holds other days: the change is shown again first. */
    @Test
    fun aPreviewFromBeforeAnAnswerIsNotSaved() = test { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        val today = DAY.plusDays(15)
        app.at(today)
        app.ran(plan, missed = today..today)
        val request = PlanEditRequest.Days(longRunDay = 6)
        val draft = assertNotNull(app.editing.preview(request))
        app.adaptation.checkInPain(pain(PainSeverity.MODERATE).copy(since = null))
        assertEquals(PlanSaveResult.PlanChanged, app.editing.apply(draft))
        assertEquals(plan, app.saved())
        val until = app.heldUntil()
        app.edit(request)
        assertEquals(emptyList(), app.worseThan(plan, app.saved(), until))
    }

    /** The goal race cannot be moved onto a held day. */
    @Test
    fun aRaceIsNotMovedOntoAHeldDay() = test { app ->
        app.plan()
        val plan = app.handPlan("QEEEREE", easyMin = 30.0)
        app.at(DAY.plusDays(25))
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = null))
        val draft = assertNotNull(app.editing.preview(PlanEditRequest.Goal(date = DAY.plusDays(35).toString())))
        assertEquals(PlanEditStatus.REFUSED, draft.preview.status)
        assertEquals(PlanSaveResult.NothingToSave, app.editing.apply(draft))
        assertEquals(plan, app.saved())
    }

    private companion object {
        const val THRESHOLD_MPS = 3.8

        /** A tune-up race of 3 km. */
        const val RACE_M = 3000.0
        const val HELD = "The days it changed are held to easier running or rest for now."
        const val EASY_MOVE = "a move of an easy run"
    }
}
