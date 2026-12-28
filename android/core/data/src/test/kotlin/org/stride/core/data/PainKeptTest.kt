package org.stride.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.common.StrideClock
import org.stride.core.data.export.DataExporter
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.KeptPain
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.SavedCheckInStore
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.checkInDataStore
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.READINESS_EASY_MAX_MIN
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planSessions
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.shared.coach.easyLimit
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.today.AfterDeleting
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.DeletedAnswers
import org.stride.core.shared.today.TodayAnswerKind

/** A pain answer is kept until the runner ends it or the engine's stages do: what keeps it, what ends it, and what does neither. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PainKeptTest : PainAppCase() {
    /** "Nothing hurts" and a milder answer count only once they are saved: until then the hold and the plan's words stay. */
    @Test
    fun aMilderAnswerThatCannotBeSavedLiftsNothing() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val phase = assertNotNull(app.phase())
        val words = app.env.plans.current().toString()
        app.disk.full = true
        for (severity in listOf(PainSeverity.NONE, PainSeverity.MILD)) {
            assertFailsWith<IOException> { app.adaptation.checkInPain(pain(severity)) }
            assertEquals(phase, app.phase(), "$severity")
            assertEquals(PainSeverity.SEVERE, app.hold().pain?.given?.report?.severity, "$severity")
            assertEquals(words, app.env.plans.current().toString(), "$severity")
        }
        app.disk.full = false
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertNull(app.hold().pain?.given)
        assertNoPain(app.storedText(), "saved: the plan names it no more")
    }

    /** No hard session from today to the end of the stages, and today's answer agrees with the plan. */
    private suspend fun PainApp.assertHeld(what: CheckInPhase, why: String) {
        assertEquals(what, phase(), why)
        assertEquals(what, adaptation.holdToday().pain?.phase, why)
        val until = LocalDate.parse(assertNotNull(hold().pain?.until))
        val answer = today()
        assertTrue(answer.answer.kind != TodayAnswerKind.HALTED, why)
        if (what == CheckInPhase.REST) assertNull(answer.answer.session, why)
        assertFalse(answer.answer.session?.session?.let(::isPlannedQuality) == true, why)
        // Normal signals never send the runner out beside a held day.
        val ready = answer.readiness
        assertTrue(ready.verdict != ReadinessVerdict.READY, why)
        assertFalse((ready.reasons + ready.headline).any { "as planned" in it }, "$why: ${ready.headline} ${ready.reasons}")
        assertTrue(ready.change.kind != SessionChangeKind.KEPT || hold().pain?.inPlan == true, "$why: ${ready.change}")
        if (env.plans.current() == null) return
        val plan = shown().plan
        generateSequence(env.clock.today()) { it.plusDays(1) }.takeWhile { !it.isAfter(until) }.forEach { d ->
            assertFalse(plan.on(d).any(::isPlannedQuality), "$why: $d")
        }
    }

    @Test
    fun theStagesGoOnThroughRestartsAndMidnights() = test { app ->
        val plan = app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        // The engine's own stages after severe pain: 7 days of rest, then 3, 3 and 2 easy ones.
        for (n in 0L..14L) {
            app.at(DAY.plusDays(n))
            app.restart()
            app.assertHeld(if (n < 7) CheckInPhase.REST else CheckInPhase.EASY, "day $n")
            val hold = assertNotNull(app.hold().pain?.hold)
            assertEquals(n >= 7, hold.recheckDue, "day $n: only asked, nothing is lifted by it")
        }
        assertEquals(plan, app.saved(), "the saved plan is not touched")
        app.at(DAY.plusDays(15))
        assertNull(app.phase(), "the engine's stages are over")
        assertEquals(app.saved(), app.shown().plan)
        app.at(DAY.minusDays(1))
        assertEquals(CheckInPhase.REST, app.phase(), "a clock set back opens nothing")
    }

    /** Each answer adds its own days, one of the same day corrects it, "no pain" keeps them as dates alone, and deleting forgets them. */
    @Test
    fun theDaysItHurtOutliveTheNextAnswer() = test { app ->
        val next = DAY.plusDays(4)
        suspend fun hurt() = app.hold().pain?.hurt
        val first = PainDays(DAY.toString(), DAY.toString())
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = DAY.minusDays(9).toString()))
        app.adaptation.checkInPain(pain(PainSeverity.MILD))
        assertEquals(listOf(first), hurt(), "corrected")
        app.at(next)
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = next.toString()))
        app.restart()
        assertEquals(listOf(first, PainDays(next.toString(), next.toString())), hurt())
        val exporter = DataExporter(app.env.holder, app.env.prefs, app.env.clock, app.env.plans, app.env.progress, Dispatchers.Unconfined)
        val exported = exporter.exportJson()
        assertFalse(listOf("earlier", "severity", "changesStride").any { "\"$it\"" in exported }, "an export has no answer and no days")
        assertTrue("earlier" in file.readBytes().decodeToString(), "kept on this phone")

        app.at(next.plusDays(2))
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        app.restart()
        val both = listOf(first, PainDays(next.toString(), next.toString()))
        assertEquals(CheckInHoldState(hurt = both), app.hold(), "\"no pain\" keeps the days, and they hold nothing")
        val text = file.readBytes().decodeToString()
        assertFalse(listOf("knee", "mild", "severity", "area", "report").any { it in text }, text)
        assertFalse("pain_days" in exporter.exportJson())
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = null))
        assertEquals(both + PainDays(next.plusDays(2).toString(), next.plusDays(2).toString()), hurt(), "the next answer takes them over")
        assertEquals(emptyList(), app.hold().hurt, "once")
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertEquals(both, app.hold().hurt, "an answer corrected the same day left none")

        assertNotNull(app.hold().deletable)
        assertTrue(app.adaptation.deleteAnswers(), "without an answer too")
        app.restart()
        assertEquals(CheckInHoldState(), app.hold())
        assertFalse("pain" in file.readBytes().decodeToString(), "gone from the file")
        assertFalse(app.adaptation.deletePain(), "once")
        app.at(next)
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = null))
        assertEquals(listOf(PainDays(next.toString(), next.toString())), hurt())
    }

    /** As far back as the days of an illness: eight weeks, and today is what the new answer says. */
    @Test
    fun noPainKeepsTheDaysOfTheLastEightWeeks() = test { app ->
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = DAY.minusDays(70).toString()))
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertEquals(listOf(PainDays(DAY.minusDays(56).toString(), DAY.minusDays(1).toString())), app.hold().hurt)
        app.at(DAY.plusDays(55))
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertEquals(listOf(PainDays(DAY.minusDays(1).toString(), DAY.minusDays(1).toString())), app.hold().hurt)
        app.at(DAY.plusDays(56))
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertEquals(CheckInHoldState(), app.hold())
    }

    @Test
    fun aSyncARePlanAnotherPlanAndNoPlanDoNotEndIt() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        app.adaptation.afterSync()
        app.assertHeld(CheckInPhase.REST, "after a sync")
        app.at(DAY.plusDays(1))
        app.adaptation.adaptIfNewDay()
        app.assertHeld(CheckInPhase.REST, "the next day")
        assertIs<ManualReplanResult.Replanned>(app.adaptation.replanNow())
        app.assertHeld(CheckInPhase.REST, "after a re-plan")
        app.adaptation.undo()
        app.assertHeld(CheckInPhase.REST, "after an undo")
        app.env.plans.delete()
        app.assertHeld(CheckInPhase.REST, "without a plan")
        app.plan(RaceDistance.TEN_K)
        app.assertHeld(CheckInPhase.REST, "with another plan")
        assertTrue(app.adaptation.deletePain())
        assertNull(app.hold().pain)
        assertEquals(app.saved(), app.shown().plan)
        assertFalse(app.adaptation.deletePain(), "once")
    }

    @Test
    fun confirmingLaterHandsItToThePlanAndAnotherPlanTakesItBack() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.MODERATE))
        app.at(DAY.plusDays(3))
        app.restart()
        val shown = app.shown()
        assertEquals(true, app.hold().pain?.hold?.canApply)
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val pain = assertNotNull(app.hold().pain)
        assertTrue(pain.inPlan)
        assertEquals(false, pain.hold?.canApply)
        val saved = app.saved()
        assertEquals(saved, app.shown().plan, "not eased twice")
        for (n in 3L..7L) {
            fun TrainingPlan.day() = on(DAY.plusDays(n)).map { it.type to it.targetDurationSec }
            assertEquals(shown.plan.day(), saved.day(), "day $n is saved as it was shown")
        }
        app.assertHeld(CheckInPhase.EASY, "saved")
        assertEquals(PlanSaveResult.NothingToSave, app.editing.applyKeptPain())

        app.env.plans.delete()
        app.plan(RaceDistance.TEN_K)
        assertEquals(false, app.hold().pain?.inPlan)
        app.assertHeld(CheckInPhase.EASY, "a new plan does not know the stages")
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertNull(app.hold().pain, "no pain ends it")
    }

    /** Severe pain saved in the plan, then a mild answer: the card, today and the advice all keep the rest. */
    @Test
    fun aMilderAnswerDoesNotEndTheSavedRest() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        app.at(DAY.plusDays(1))
        app.adaptation.checkInPain(pain(PainSeverity.MILD))
        for (n in 1L..2L) {
            app.at(DAY.plusDays(n))
            val state = app.hold()
            val hold = assertNotNull(state.pain?.hold, "day $n")
            assertEquals(CheckInPhase.REST, state.painPhase, "day $n")
            assertEquals(state.painPhase, hold.phase, "day $n: the card says what today does")
            assertEquals(DAY.plusDays(6).toString(), hold.restUntil, "day $n")
            assertEquals(DAY.plusDays(6).toString(), hold.until, "day $n")
            assertEquals(false, state.pain?.advice?.runToday, "day $n")
            assertNull(app.today().answer.session, "day $n")
        }
    }

    /** The race on [day] has no targets and nothing to send. */
    private suspend fun PainApp.assertRaceHeld(day: LocalDate, why: String) {
        val held = shown()
        val race = held.plan.on(day).first { it.type == WorkoutType.RACE }
        assertTrue(race.targetDurationSec == null && race.targetPaceSecPerKm == null && race.steps == null, "$why: $race")
        assertEquals(true, held.days[day.toString()]?.race, why)
        assertNoPain("${race.title} ${race.description} ${race.rationale}", why)
        if (env.clock.today() != day) return
        val answer = today().answer
        assertEquals(TodayAnswerKind.REST, answer.kind, why)
        assertEquals("No racing today", answer.change?.word, why)
    }

    /** The goal race on a rest day, on the first easy day and on the last day of the stages; saving never brings it back. */
    @Test
    fun aRaceInsideTheStagesIsHeldBeforeAndAfterSaving() = test(timeout = 5.minutes) { app ->
        val days = mapOf(
            PainSeverity.MILD to listOf(1L, 2L),
            PainSeverity.MODERATE to listOf(1L, 2L),
            PainSeverity.SEVERE to listOf(3L, 7L, 14L)
        )
        for ((severity, offsets) in days) {
            for (offset in offsets) {
                app.adaptation.deleteAnswers()
                app.env.plans.delete()
                app.at(DAY)
                val race = LocalDate.parse(planSessions(app.plan()).last { it.session.type == WorkoutType.RACE }.date)
                val metres = app.saved().on(race).first { it.type == WorkoutType.RACE }.targetDistanceM
                app.at(race.minusDays(offset))
                val case = "$severity, $offset days before the race"
                app.adaptation.checkInPain(pain(severity).copy(since = null))
                app.assertRaceHeld(race, "$case: not saved")
                app.at(race)
                app.assertRaceHeld(race, "$case: race day, not saved")
                app.at(race.minusDays(offset))

                assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain(), case)
                app.assertRaceHeld(race, "$case: saved")
                app.at(race.minusDays(offset - 1))
                app.assertRaceHeld(race, "$case: the day after")
                app.at(race)
                app.assertRaceHeld(race, "$case: race day")
                app.adaptation.deletePain()
                app.restart()
                app.assertRaceHeld(race, "$case: the answer deleted")
                val saved = app.saved().on(race).first { it.type == WorkoutType.RACE }
                assertEquals(metres, saved.targetDistanceM, "$case: the race stays in the plan")
                assertNotNull(saved.targetDurationSec, "$case: the saved plan itself is not changed")
            }
        }
    }

    @Test
    fun severePainInTheNoteStopsUntilTheNextAnswer() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.MILD, note = "severe pain on the stairs"))
        for (n in listOf(0L, 1L, 40L)) {
            app.at(DAY.plusDays(n))
            app.restart()
            assertEquals(CheckInPhase.STOPPED, app.phase(), "day $n")
            assertTrue(app.hold().stopped)
            assertTrue(app.shown().stopped)
            assertEquals(TodayAnswerKind.HALTED, app.today().answer.kind, "day $n")
            assertEquals(ManualReplanResult.Paused, app.adaptation.replanNow())
        }
        assertEquals(IllnessKind.NONE, app.adaptation.illnessToday(), "it is no illness")
        assertFalse(app.adaptation.confirmClearedByClinician(), "and needs no clearance")
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = null))
        app.assertHeld(CheckInPhase.EASY, "answered again")
        assertFalse("stairs" in file.readBytes().decodeToString(), "the runner's words are never kept")
    }

    /** The eased plan cannot be worked out, or the screen is gone before it is: the answer holds all the same. */
    @Test
    fun aFailingDraftNeverLosesTheAnswer() = test { app ->
        app.plan()
        val broken = object : StrideClock by app.env.clock {
            override fun now(): Instant = error("no draft today")

            override fun today(): LocalDate = error("no draft today")
        }
        val editing = PlanEditing(app.env.plans, app.adaptation, app.env.progress, app.env.prefs, broken, UnconfinedTestDispatcher())
        val today = app.env.today(app.adaptation, editing)
        assertFailsWith<IllegalStateException> { today.checkInPain(pain(PainSeverity.SEVERE)) }
        app.restart()
        assertEquals(CheckInPhase.REST, app.phase())
        val again = app.env.today(app.adaptation, editing)
        assertFailsWith<IllegalStateException> { again.checkInPain(pain(PainSeverity.MILD, note = "chest pain when I run")) }
        app.restart()
        assertEquals(IllnessKind.CARDIAC, app.adaptation.illnessToday())
    }

    @Test
    fun aHeartSymptomInTheNoteNeedsClearance() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE, note = "chest pain when I run"))
        app.at(DAY.plusDays(2))
        app.restart()
        assertEquals(IllnessKind.CARDIAC, app.adaptation.illnessToday())
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        app.adaptation.deletePain()
        app.adaptation.deleteCheckIn()
        assertEquals(TodayAnswerKind.HALTED, app.today().answer.kind, "no other answer ends it")
        assertTrue(app.adaptation.confirmClearedByClinician())
        assertFalse(app.hold().stopped)
    }

    /** The card under an illness answer says what Today says: "no symptoms" ends nothing a kept pain answer rests or stops. */
    @Test
    fun noSymptomsNamesNoRunWhilePainHolds() = test { app ->
        app.plan()
        app.at(DAY.plusDays(1))
        while (app.saved().on(app.env.clock.today()).none { it.type != WorkoutType.REST }) app.at(app.env.clock.today().plusDays(1))
        val today = app.env.clock.today().toString()
        assertTrue(assertNotNull(app.adaptation.checkIn(CheckInSymptom.NONE)).today.isNotEmpty(), "a run without the pain")

        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = today))
        val rested = assertNotNull(app.adaptation.checkIn(CheckInSymptom.NONE))
        assertEquals(emptyList(), rested.today)
        assertTrue(!rested.halted && rested.reasons.isNotEmpty() && rested.changes.any { it.date == today }, "$rested")
        assertNull(app.today().answer.session)

        app.adaptation.checkInPain(pain(PainSeverity.MILD, note = "severe pain at night").copy(since = today))
        val stopped = assertNotNull(app.adaptation.checkIn(CheckInSymptom.NONE))
        assertTrue(stopped.halted && stopped.reasons.isNotEmpty(), "$stopped")
        assertTrue(stopped.today.isEmpty() && stopped.changes.isEmpty(), "$stopped")
        assertEquals(TodayAnswerKind.HALTED, app.today().answer.kind)

        app.env.plans.delete()
        assertTrue(app.env.today(app.adaptation).checkIn(CheckInSymptom.NONE).halted, "without a plan too")
    }

    @Test
    fun theOrderOfPainAndIllnessDoesNotMatter() = test { app ->
        app.plan()
        for (symptom in listOf(CheckInSymptom.ABOVE_NECK, CheckInSymptom.SYSTEMIC)) {
            for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
                val plans = listOf(true, false).map { painFirst ->
                    app.adaptation.deletePain()
                    app.adaptation.deleteCheckIn()
                    if (painFirst) app.adaptation.checkInPain(pain(severity))
                    app.adaptation.checkIn(symptom)
                    if (!painFirst) app.adaptation.checkInPain(pain(severity))
                    app.restart()
                    app.shown().plan to app.today().answer
                }
                assertEquals(plans[0], plans[1], "$symptom and $severity")
                assertFalse(plans[0].second.session?.session?.let(::isPlannedQuality) == true, "$symptom and $severity")
            }
        }
    }

    /** What the plan and Today show of [day] on, in seconds of running, and the longest run the coach may name. */
    private class Lengths(val plan: Map<LocalDate, Double>, val today: Double, val coach: Int, val answer: String)

    private suspend fun PainApp.lengths(): Lengths {
        val now = today()
        val sessions = listOfNotNull(now.answer.session) + now.answer.others
        val shown = shown().plan
        val days = generateSequence(env.clock.today()) { it.plusDays(1) }.take(14)
        return Lengths(
            plan = days.associateWith { d -> shown.on(d).filter { it.type != WorkoutType.RACE }.sumOf { it.targetDurationSec ?: 0.0 } },
            today = sessions.sumOf { it.session.targetDurationSec ?: 0.0 },
            coach = easyLimit(now.answer, now.hold.hold, painHeld = now.painHold != null).maxMin,
            answer = sessions.joinToString(prefix = "${now.answer.kind} ${now.answer.change?.word.orEmpty()} ") {
                "${it.title} ${it.session.targetDurationSec} s, done ${it.done}, skipped ${it.skipped}"
            }
        )
    }

    private fun assertNoLonger(before: Lengths, after: Lengths, case: String) {
        for ((day, sec) in after.plan) assertTrue(sec <= before.plan.getValue(day), "$case: $day is $sec s, was ${before.plan[day]}")
        assertTrue(after.today <= before.today, "$case: Today is ${after.today} s, was ${before.today}")
        val limits = "${after.coach} min (${after.answer}), was ${before.coach} (${before.answer})"
        assertTrue(after.coach <= before.coach, "$case: the coach allows $limits")
    }

    /** A bad morning today and on the two days before it: readiness is low. */
    private suspend fun PainApp.badMornings() {
        val days = (0L..2L).map { env.clock.today().minusDays(it).toString() }
        env.db.wellnessDao().upsert(days.map { DailyWellness(date = it, restingHr = BAD_RESTING_HR).toEntity() })
        adaptation.todayView()
    }

    private suspend fun PainApp.readinessIsLow(): Boolean =
        adaptation.inputs(saved()).readiness[env.clock.today().toString()]?.level == ReadinessLevel.LOW

    @Test
    fun savingTheEasedPlanMakesNoRunLonger() = savingMakesNoRunLonger(low = false)

    @Test
    fun savingTheEasedPlanAfterABadMorningMakesNoRunLonger() = savingMakesNoRunLonger(low = true)

    /** Low readiness and pain, no illness: the readiness rule's own longest easy run holds before and after saving. */
    @Test
    fun lowReadinessStillLimitsTodayOnceTheEasedPlanIsSaved() = test(timeout = 5.minutes) { app ->
        var checked = 0
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            for (later in 0L..6L) {
                app.adaptation.deleteAnswers()
                app.env.plans.delete()
                app.at(DAY)
                app.plan()
                app.at(DAY.plusDays(7))
                app.adaptation.checkInPain(pain(severity).copy(since = null))
                app.at(DAY.plusDays(7 + later))
                app.badMornings()
                if (app.hold().pain?.eased == null) continue
                assertTrue(app.readinessIsLow(), "$severity, $later days on")
                val case = "$severity, low readiness $later days on"
                val before = app.lengths()
                assertTrue(before.today <= READINESS_EASY_MAX_MIN * 60, "$case: ${before.today} s")
                assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain(), case)
                assertNoLonger(before, app.lengths(), "$case: saved")
                app.restart()
                assertNoLonger(before, app.lengths(), "$case: after a restart")
                app.adaptation.deletePain()
                assertNoLonger(before, app.lengths(), "$case: the answer is deleted")
                if (before.today > 0) checked++
            }
        }
        assertTrue(checked > 0, "no day had a run to check")
    }

    /** Saving, restarting, deleting the answer: no run gets longer. An undo brings back pain's share, never the illness's limit. */
    private fun savingMakesNoRunLonger(low: Boolean) = test(timeout = 5.minutes) { app ->
        for (symptom in listOf(CheckInSymptom.ABOVE_NECK, CheckInSymptom.SYSTEMIC)) {
            for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
                for (later in listOf(1L, 3L, 6L, 9L)) {
                    app.adaptation.deleteAnswers()
                    app.env.plans.delete()
                    app.at(DAY)
                    app.plan()
                    app.at(DAY.plusDays(1))
                    app.adaptation.checkInPain(pain(severity))
                    app.at(DAY.plusDays(later))
                    app.adaptation.checkIn(symptom)
                    if (low) app.badMornings()
                    if (app.hold().pain?.eased == null) continue
                    val case = "$severity, $symptom on day $later, low readiness $low"
                    val before = app.lengths()
                    assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain(), case)
                    assertNoLonger(before, app.lengths(), "$case: saved")
                    app.restart()
                    assertNoLonger(before, app.lengths(), "$case: after a restart")
                    app.adaptation.deletePain()
                    assertNoLonger(before, app.lengths(), "$case: the answer is deleted")
                    app.restart()
                    assertNoLonger(before, app.lengths(), "$case: deleted, after a restart")

                    assertIs<UndoResult.Restored>(app.editing.undo(), case)
                    val hold = assertNotNull(app.hold().hold, case)
                    val back = app.lengths()
                    val until = LocalDate.parse(assertNotNull(hold.until))
                    for ((day, sec) in back.plan) if (day <= until) assertTrue(sec <= 45 * 60, "$case: undone, $day is $sec s")
                    assertTrue(back.today <= 45 * 60 && back.coach <= 45, "$case: undone, ${back.today} s and ${back.coach} min")
                }
            }
        }
    }

    /** An undo with the answer still kept puts pain's share back on the days, not the longer runs. */
    @Test
    fun anUndoWithTheAnswerKeptMakesNoRunLonger() = test { app ->
        app.plan()
        app.at(DAY.plusDays(1))
        app.adaptation.checkInPain(pain(PainSeverity.MILD))
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        val before = app.lengths()
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        assertIs<UndoResult.Restored>(app.editing.undo())
        assertNoLonger(before, app.lengths(), "undone")
        assertNoLonger(app.lengths(), before, "undone, and the same as before")
    }

    /** Deleting works for as long as an answer is saved, says what it changes today, and never ends a cardiac stop. */
    @Test
    fun everySavedAnswerCanBeDeletedButNotACardiacStop() = test { app ->
        app.plan()
        assertNull(app.hold().deletable)
        assertFalse(app.adaptation.deleteAnswers())
        val given: List<suspend () -> Unit> = listOf(
            { app.adaptation.checkInPain(pain(PainSeverity.SEVERE)) },
            { app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK) }
        )
        for ((i, answer) in given.withIndex()) {
            app.at(DAY)
            answer()
            assertEquals(DeletedAnswers(AfterDeleting.SAVED_PLAN, strengthReturns = i == 0), app.hold().deletable, "in force, $i")
            app.at(DAY.plusDays(20))
            app.restart()
            assertNull(app.hold().painPhase)
            assertNull(app.hold().hold)
            assertEquals(DeletedAnswers(AfterDeleting.SAME_RUNS, strengthReturns = false), app.hold().deletable, "expired, $i")
            assertTrue(app.adaptation.deleteAnswers(), "expired, $i")
            app.restart()
            assertNull(app.hold().deletable, "gone from the file, $i")
        }

        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertNull(app.hold().deletable, "only clearance ends it")
        assertFalse(app.adaptation.deleteAnswers())
        app.adaptation.checkInPain(pain(PainSeverity.MILD))
        assertEquals(AfterDeleting.STILL_STOPPED, app.hold().deletable?.today)
        assertTrue(app.adaptation.deleteAnswers())
        assertNull(app.hold().pain)
        assertTrue(app.hold().stopped, "the stop stays")
        assertTrue(app.adaptation.confirmClearedByClinician())

        app.store.writePain(KeptPain.Unreadable, demo = app.env.holder.isDemo)
        assertNull(app.hold().deletable)
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        assertEquals(AfterDeleting.STILL_UNREADABLE, app.hold().deletable?.today)
        assertTrue(app.adaptation.deleteAnswers())
        assertTrue(app.hold().stopped, "it still asks for a new answer")
    }

    /** The saved plan keeps its eased days when the answer is deleted, so readiness still does not send the runner out. */
    @Test
    fun theEasedPlanStillHoldsWithoutItsAnswer() = test { app ->
        app.plan()
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        assertEquals(DeletedAnswers(AfterDeleting.SAME_RUNS, strengthReturns = true), app.hold().deletable)
        assertTrue(app.adaptation.deleteAnswers())
        for ((day, phase) in listOf(0L to CheckInPhase.REST, 8L to CheckInPhase.EASY, 20L to null)) {
            app.at(DAY.plusDays(day))
            assertNull(app.hold().pain)
            assertEquals(phase, app.hold().painPhase, "day $day")
            assertEquals(phase, app.today().painHold, "day $day")
            if (phase != null) assertFalse("as planned" in app.today().readiness.headline, "day $day")
        }
    }

    @Test
    fun theDemoHasItsOwnAnswer() = test { app ->
        app.env.holder.switchTo(true)
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        assertEquals(CheckInPhase.REST, app.phase())
        app.env.holder.switchTo(false)
        assertNull(app.hold().pain, "the real training goes on")
        app.adaptation.checkInPain(pain(PainSeverity.MILD))
        app.restart()
        app.env.holder.switchTo(true)
        assertEquals(CheckInPhase.REST, app.phase())
        assertTrue(app.adaptation.deletePain())
        app.env.holder.switchTo(false)
        assertEquals(CheckInPhase.EASY, app.phase())
        app.store.clear()
        assertNull(app.hold().pain, "deleting all data forgets it")
    }

    /** As it was written before the days of earlier answers were kept. */
    @Test
    fun anAnswerFromAnOlderVersionStillReads() = test { app ->
        app.stop()
        val job = Job()
        val raw = checkInDataStore(CoroutineScope(UnconfinedTestDispatcher(testScheduler) + job)) { file }
        val old = """{"date":"$DAY","report":{"area":"knee","severity":"mild","changesStride":false,"since":"2026-10-30"}}"""
        raw.edit { it[stringPreferencesKey("pain")] = old }
        job.cancelAndJoin()
        app.restart()
        assertEquals(CheckInPhase.EASY, app.phase())
        assertEquals(listOf(PainDays("2026-10-30", DAY.toString())), app.hold().pain?.hurt)
    }

    /** Eight weeks are the limit also for a runner who never answers again, with or without a plan. */
    @Test
    fun oldDaysGoWithoutAnotherAnswer() = test { app ->
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = DAY.minusDays(9).toString()))
        app.at(DAY.plusDays(1))
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertEquals(listOf(PainDays(DAY.minusDays(9).toString(), DAY.toString())), app.hold().hurt)
        app.at(DAY.plusDays(56))
        app.restart()
        assertNull(app.adaptation.adaptIfNewDay(), "there is no plan")
        assertEquals(listOf(PainDays(DAY.toString(), DAY.toString())), app.hold().hurt, "the last day of the eight weeks")
        app.at(DAY.plusDays(57))
        app.adaptation.adaptIfNewDay()
        assertEquals(CheckInHoldState(), app.hold())
        assertFalse("pain" in file.readBytes().decodeToString(), "gone from the file")

        // The same for the days that a kept answer carries.
        val next = DAY.plusDays(58)
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = null))
        app.at(next)
        app.adaptation.checkInPain(pain(PainSeverity.MILD).copy(since = null))
        assertEquals(2, app.hold().pain?.hurt?.size)
        app.at(DAY.plusDays(57 + 57))
        app.adaptation.afterSync()
        assertEquals(listOf(PainDays(next.toString(), next.toString())), app.hold().pain?.hurt)
        assertFalse("earlier" in file.readBytes().decodeToString())
    }

    @Test
    fun anAnswerThatCannotBeReadPausesUntilTheNextOne() = test { app ->
        app.plan()
        app.stop()
        val job = Job()
        val raw = checkInDataStore(CoroutineScope(UnconfinedTestDispatcher(testScheduler) + job)) { file }
        val noDate = """{"date":"soon","report":{"area":"knee","severity":"mild","changesStride":false}}"""
        for (text in listOf("", "{}", noDate)) {
            raw.edit { it[stringPreferencesKey("pain")] = text }
            assertEquals(KeptPain.Unreadable, SavedCheckInStore(raw).keptPain(demo = false).first(), text)
        }
        job.cancelAndJoin()
        app.restart()
        assertTrue(app.hold().stopped)
        assertEquals(TodayAnswerKind.HALTED, app.today().answer.kind)
        assertTrue(app.shown().stopped)
        assertFalse(app.adaptation.deletePain(), "it may have been a stop")
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertEquals(CheckInHoldState(), app.hold())
    }

    private companion object {
        /** Far above the demo season's mornings. */
        const val BAD_RESTING_HR = 64
    }
}
