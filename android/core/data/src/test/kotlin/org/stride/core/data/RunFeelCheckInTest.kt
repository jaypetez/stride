package org.stride.core.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.repository.RunFeelCheckIn
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DataSource
import org.stride.core.model.RunFeel
import org.stride.core.model.SportType
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.RunNoteScreen

/** #1313: the note on how a run felt is screened as the check-in's note is, over Room and the saved check-in file. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RunFeelCheckInTest : PainAppCase() {
    private val sign = "Chest pain in the last 2 km, nearly passed out"

    private fun PainApp.feels() = Dispatchers.Unconfined.let { d ->
        RunFeelCheckIn(RunFeelRepository(env.holder, env.clock, d), adaptation, env.holder, env.clock, d)
    }

    private suspend fun PainApp.note(run: Long = RUN) = env.db.runFeelDao().get(run)?.note

    /** A run [daysAgo] days before [DAY]. */
    private suspend fun PainApp.run(id: Long = RUN, daysAgo: Long = 1) {
        val base = env.db.activityDao().allChronological().first { it.sport == SportType.RUN.name }
        val day: LocalDate = DAY.minusDays(daysAgo)
        env.db.activityDao().upsert(
            listOf(base.copy(id = id, localDate = day.toString(), startEpochSec = day.toEpochDay() * 86_400 + 30_000))
        )
    }

    @Test
    fun aWarningSignStopsTrainingAndIsAskedAbout() = test { app ->
        app.plan()
        app.run()
        val heard = mutableListOf<CheckInSymptom>()
        val listening = launch(UnconfinedTestDispatcher(testScheduler)) { app.adaptation.answered.collect { heard += it } }
        val result = app.feels().save(RUN, 7, sign)
        listening.cancel()
        assertEquals(RunNoteScreen.STOPS, result.screen)
        assertTrue(result.saved)
        assertEquals(listOf(CheckInSymptom.CARDIAC), heard, "the widget and the report follow")
        assertTrue(app.hold().stopped)
        assertFalse(app.hold().canTakeBack)
        assertEquals(true, app.adaptation.todayView()?.halted)
        assertEquals(sign, app.note())

        // A new effort, another note and none at all: nothing of that ends the stop.
        assertNull(app.feels().save(RUN, 5, sign).question)
        for (note in listOf("Fine after all", null)) {
            assertEquals(RunNoteScreen.CLEAR, app.feels().save(RUN, null, note).screen)
            assertTrue(app.hold().stopped, "note: $note")
        }
        assertNull(app.note())
        app.restart()
        assertTrue(app.hold().stopped, "after a restart")
    }

    @Test
    fun onlyAClearNoEndsItAndOnlyInTheSameProcess() = test { app ->
        app.run()
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val feels = app.feels()
        val question = assertNotNull(feels.save(RUN, null, sign).question)
        assertTrue(feels.stopped())
        assertTrue(feels.denySign(question))
        assertFalse(feels.stopped())
        assertEquals(IllnessKind.SYSTEMIC, app.adaptation.illnessToday(), "the fever is back")
        // The same note with another effort was answered already.
        assertEquals(RunNoteScreen.CLEAR, feels.save(RUN, 8, sign).screen)
        assertFalse(feels.stopped())

        val again = assertNotNull(feels.save(RUN, 8, "$sign. Windy").question)
        app.restart()
        assertFalse(app.feels().denySign(again), "closed before the answer")
        assertTrue(app.hold().stopped)
        assertTrue(app.adaptation.confirmClearedByClinician())
    }

    @Test
    fun severePainStopsUntilTheNextCheckIn() = test { app ->
        app.run()
        val feels = app.feels()
        assertNull(feels.save(RUN, null, "severe pain in my shin").question)
        assertEquals(IllnessKind.NONE, app.adaptation.illnessToday())
        assertTrue(app.hold().stopped)
        assertTrue(app.adaptation.deletePain())

        val question = assertNotNull(feels.save(RUN, null, "severe pain and dizzy").question)
        assertTrue(feels.denySign(question))
        assertTrue(feels.stopped(), "the pain was not asked about")
        app.adaptation.checkInPain(pain(PainSeverity.NONE))
        assertFalse(feels.stopped())
    }

    @Test
    fun anOlderRunStopsNothing() = test { app ->
        app.run(daysAgo = 29)
        val old = app.feels().save(RUN, null, sign)
        assertEquals(RunNoteScreen.OLDER, old.screen)
        assertNull(old.question)
        assertEquals(sign, app.note())
        assertFalse(app.hold().stopped)
        app.run(id = 2, daysAgo = 28)
        assertEquals(RunNoteScreen.STOPS, app.feels().save(2, null, sign).screen)
        assertTrue(app.hold().stopped)
    }

    /** The stop holds, the note waits to be saved again, and then the stop is in the file too. */
    @Test
    fun aStopThatCannotBeSavedStillHolds() = test { app ->
        app.run()
        app.disk.full = true
        val failed = app.feels().save(RUN, null, sign)
        assertFalse(failed.saved)
        assertTrue(failed.stopUnsaved, "it ends when the app is closed")
        assertEquals(RunNoteScreen.STOPS, failed.screen)
        assertTrue(app.hold().stopped)
        assertNull(app.note(), "a note without its stop would not be screened again")
        app.disk.full = false
        val again = app.feels().save(RUN, null, sign)
        assertTrue(again.saved)
        assertFalse(again.stopUnsaved)
        val question = assertNotNull(again.question, "it was never asked")
        assertNull(app.feels().save(RUN, 5, "$sign. Windy").question, "asked once")
        assertTrue(app.feels().denySign(question))
        assertFalse(app.hold().stopped)

        app.disk.full = true
        assertFalse(app.feels().save(RUN, null, "I fainted").saved)
        app.disk.full = false
        assertNull(app.feels().save(RUN, null, "short of breath").question, "a no to that says nothing of the fainting")
        app.restart()
        assertTrue(app.hold().stopped, "saved the second time")
        assertEquals("short of breath", app.note())
    }

    /** #1322: illness and pain each count alone, and a stop that is on file, or no stop at all, says nothing. */
    @Test
    fun aStopOnFileIsASavedStop() = test { app ->
        app.run()
        assertFalse(app.feels().save(RUN, null, "Windy").stopUnsaved, "no stop at all")
        app.disk.full = true
        assertTrue(app.feels().save(RUN, null, "severe pain in my shin").stopUnsaved, "pain")
        app.restart()
        assertFalse(app.hold().stopped, "gone, as it said")

        assertFalse(app.feels().save(RUN, null, "severe pain in my shin").stopUnsaved)
        app.disk.full = true
        assertTrue(app.feels().save(RUN, null, sign).stopUnsaved, "the stop for pain does not keep this one")
        assertTrue(app.hold().unsaved)
        assertFalse(app.hold().painUnsaved)
        app.restart()
        assertEquals(IllnessKind.NONE, app.adaptation.illnessToday(), "gone, as it said")
        assertTrue(app.hold().stopped, "the pain is still there")

        val question = assertNotNull(app.feels().save(RUN, null, sign).question)
        app.feels().confirmSign(question)
        app.disk.full = true
        assertFalse(app.feels().save(RUN, null, "$sign. Windy").stopUnsaved, "it is on file")
        assertFalse(app.hold().unsaved)

        app.restart()
        app.store.write(KeptCheckIn.Unreadable, demo = false)
        assertFalse(app.feels().stopUnsaved(), "an answer that cannot be read is a stop")
    }

    /** #1322: "Try again" with the note itself, which the page still has. */
    @Test
    fun tryingAgainWithTheNoteKeepsTheStop() = test { app ->
        app.run()
        app.disk.full = true
        assertTrue(app.feels().save(RUN, null, "I fainted").stopUnsaved)
        assertTrue(app.feels().save(RUN, null, "I fainted").stopUnsaved, "still full")
        app.disk.full = false
        val again = app.feels().save(RUN, null, "I fainted")
        assertTrue(again.saved && !again.stopUnsaved)
        assertNotNull(again.question)
        app.restart()
        assertTrue(app.hold().stopped)
        assertFalse(app.hold().unsaved)
    }

    /** #1322: "Try again" after a "yes" that could not be saved, when the note was kept long ago. */
    @Test
    fun tryingAgainAfterAYesKeepsTheStop() = test { app ->
        app.run()
        val feels = app.feels()
        val question = assertNotNull(feels.save(RUN, null, "I fainted").question)
        // Something else ended the stop while the question was open.
        assertTrue(app.adaptation.confirmClearedByClinician())
        app.disk.full = true
        assertFailsWith<IOException> { feels.confirmSign(question) }
        assertTrue(feels.stopUnsaved())
        assertFalse(feels.saveStop(), "still full")
        assertTrue(app.hold().stopped)
        app.disk.full = false
        assertTrue(feels.saveStop())
        assertFalse(app.hold().unsaved)
        app.restart()
        assertTrue(app.hold().stopped)
    }

    /** #1322: the same answer once more changes nothing, but it is written when the file does not have it; so is a milder one. */
    @Test
    fun theSameAnswerAgainIsSavedWhenTheFirstWasNot() = test { app ->
        for (second in listOf(CheckInSymptom.CARDIAC, CheckInSymptom.SYSTEMIC, null)) {
            app.disk.full = true
            assertFailsWith<IOException> { app.adaptation.checkIn(CheckInSymptom.CARDIAC) }
            assertTrue(app.hold().unsaved, "$second")
            app.disk.full = false
            if (second == null) app.adaptation.saveAnswers() else app.adaptation.checkIn(second)
            assertFalse(app.hold().unsaved, "$second")
            app.restart()
            assertEquals(IllnessKind.CARDIAC, app.adaptation.illnessToday(), "$second")
            assertTrue(app.adaptation.confirmClearedByClinician())
        }
        for (again in listOf(true, false)) {
            app.disk.full = true
            assertFailsWith<IOException> { app.adaptation.checkInPain(pain(PainSeverity.SEVERE)) }
            assertTrue(app.hold().painUnsaved)
            assertFalse(app.hold().unsaved)
            app.disk.full = false
            if (again) app.adaptation.checkInPain(pain(PainSeverity.SEVERE)) else app.adaptation.saveAnswers()
            assertFalse(app.hold().painUnsaved)
            app.restart()
            assertEquals(CheckInPhase.REST, app.hold().painPhase)
            assertTrue(app.adaptation.deletePain())
        }
    }

    /** The same illness or pain a day later ends later: that end is not saved until it is in the file. */
    @Test
    fun aLaterEndIsNotSavedUntilItIsOnFile() = test { app ->
        for (isPain in listOf(false, true)) {
            suspend fun answer() {
                if (isPain) app.adaptation.checkInPain(pain(PainSeverity.SEVERE)) else app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            }
            suspend fun end() = app.hold().let { hold -> if (isPain) hold.pain?.given?.stages?.last()?.to else hold.hold?.until }
            app.at(DAY)
            answer()
            app.at(DAY.plusDays(1))
            val first = assertNotNull(end())
            app.disk.full = true
            assertFailsWith<IOException> { answer() }
            val second = assertNotNull(end())
            assertTrue(second > first, "$first, $second")
            assertEquals(!isPain to isPain, app.hold().let { it.unsaved to it.painUnsaved })

            app.disk.full = false
            app.adaptation.saveAnswers()
            assertEquals(false to false, app.hold().let { it.unsaved to it.painUnsaved })
            app.restart()
            assertEquals(second, end())
            if (isPain) assertTrue(app.adaptation.deletePain()) else app.adaptation.deleteCheckIn()
        }
    }

    /** Left before the "no" is written: the question cannot be asked again, so the answer has to arrive. */
    @Test
    fun aNoIsFinishedOnceItWasSaid() = test { app ->
        app.run()
        val feels = app.feels()
        val question = assertNotNull(feels.save(RUN, null, sign).question)
        val disk = CompletableDeferred<Unit>()
        app.disk.gate = disk
        val answer = launch(UnconfinedTestDispatcher(testScheduler)) { feels.denySign(question) }
        app.disk.reached.await()
        answer.cancel()
        app.disk.gate = null
        disk.complete(Unit)
        answer.join()
        assertFalse(app.hold().stopped)
        app.restart()
        assertFalse(app.hold().stopped)
    }

    /** Whatever ended the stop in the meantime, a "yes" says the sign was there. */
    @Test
    fun aYesStopsTrainingAgain() = test { app ->
        app.run()
        val feels = app.feels()
        val question = assertNotNull(feels.save(RUN, null, sign).question)
        assertTrue(app.adaptation.confirmClearedByClinician())
        app.env.holder.switchTo(true)
        feels.confirmSign(question)
        assertFalse(app.hold().stopped, "the demo has nothing to do with it")
        app.env.holder.switchTo(false)
        feels.confirmSign(question)
        assertTrue(app.hold().stopped)
        assertFalse(feels.denySign(question), "answered")
    }

    /** The note is screened also when the run it is about cannot be read; it may be a recent one. */
    @Test
    fun aRunThatCannotBeReadStopsTraining() = test { app ->
        app.run()
        val sql = app.env.db.openHelper.writableDatabase
        sql.execSQL("ALTER TABLE activity RENAME TO away")
        val result = app.feels().save(RUN, null, sign)
        sql.execSQL("ALTER TABLE away RENAME TO activity")
        assertEquals(RunNoteScreen.STOPS, result.screen)
        assertNotNull(result.question)
        assertFalse(result.saved)
        assertTrue(app.hold().stopped)
        assertNull(app.note())
    }

    @Test
    fun aDemoAndTheRunnersOwnAnswersStayApart() = test { app ->
        app.run()
        app.env.holder.switchTo(true)
        val other = app.feels().save(RUN, null, sign)
        assertFalse(other.saved, "a run of the other side")
        assertFalse(app.hold().stopped)
        app.env.holder.db.activityDao().upsert(listOf(demoRun(app)))
        val question = assertNotNull(app.feels().save(DEMO_RUN, null, sign).question)
        assertTrue(app.hold().stopped, "the demo")
        app.env.holder.switchTo(false)
        assertFalse(app.hold().stopped, "the runner's own training")
        assertFalse(app.feels().denySign(question))
    }

    /** Only the type of a failure is logged, and the words of the note are in no log. */
    @Test
    fun theNoteIsInNoLog() = test { app ->
        app.run()
        val out = ByteArrayOutputStream()
        ShadowLog.stream = PrintStream(out)
        try {
            app.feels().save(RUN, null, sign)
            app.disk.full = true
            app.feels().save(RUN, null, "$sign again")
            app.feels().save(404, null, sign)
        } finally {
            ShadowLog.stream = null
        }
        val logged = out.toString().lowercase()
        for (word in listOf("chest", "passed out", "pain")) assertFalse(word in logged, word)
        assertEquals(RunFeel.of(RUN, null, sign, "")?.note, app.note())
    }

    private fun demoRun(app: PainApp) = Activity(
        id = DEMO_RUN, name = "Demo run", sport = SportType.RUN, startEpochSec = DAY.toEpochDay() * 86_400, timeZone = "UTC",
        durationSec = 3_000.0, movingTimeSec = 3_000.0, distanceM = 10_000.0, elevationGainM = null, avgHr = null, maxHr = null,
        avgSpeedMps = null, maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = DataSource.DEMO
    ).toEntity(app.env.clock.zone())

    private companion object {
        const val RUN = 4_242L
        const val DEMO_RUN = 77L
    }
}
