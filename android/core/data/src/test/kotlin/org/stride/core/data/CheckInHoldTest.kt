package org.stride.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.common.StrideClock
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedCheckInStore
import org.stride.core.data.plan.checkInDataStore
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.today.AfterDeleting
import org.stride.core.shared.today.CHECK_IN_UNREADABLE
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.SickDays

/** A check-in belongs to the runner: what keeps it, what ends it, and what does neither (#1134, #1135). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CheckInHoldTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class MovingClock(var instant: Instant, var zone: ZoneId = ZoneId.of("UTC")) : StrideClock {
        override fun now(): Instant = instant

        override fun zone(): ZoneId = zone
    }

    /** The app: [restart] is a new process over the same files. */
    private class App(val env: TestEnv, private val file: File, private val dispatcher: CoroutineDispatcher) {
        private var process = Job()
        val clock = MovingClock(env.clock.instant)
        lateinit var store: SavedCheckInStore
        lateinit var adaptation: PlanAdaptation

        init {
            start()
        }

        private fun start() {
            store = SavedCheckInStore(checkInDataStore(CoroutineScope(dispatcher + process)) { file })
            adaptation = PlanAdaptation(env.plans, env.progress, env.holder, clock, env.recomputer, dispatcher, store)
        }

        suspend fun restart() {
            stop()
            process = Job()
            start()
        }

        suspend fun stop() = process.cancelAndJoin()

        fun at(day: String) {
            clock.instant = Instant.parse("${day}T09:00:00Z")
            env.clock.instant = clock.instant
        }

        suspend fun hold(): CheckInHoldState = adaptation.hold.first()

        suspend fun plan(distance: RaceDistance = RaceDistance.HALF) = assertIs<PlanResult.Created>(
            env.plans.create(PlanRequest(distance, env.clock.today().plusWeeks(12)))
        ).plan

        suspend fun types() = adaptation.todayView()?.today?.map { it.type }.orEmpty()
    }

    private val file: File get() = File(tmp.root, "checkin.preferences_pb")

    private fun test(block: suspend TestScope.(App) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val app = App(env, file, dispatcher)
        app.at(DAY)
        block(app)
        app.stop()
    }

    private suspend fun App.assertStopped(why: String) {
        assertTrue(hold().stopped, why)
        assertEquals(IllnessKind.CARDIAC, adaptation.illnessToday(), why)
        adaptation.todayView()?.let {
            assertTrue(it.halted, why)
            assertNull(it.plan, why)
        }
    }

    @Test
    fun aCardiacHoldOutlivesEverythingButClearance() = test { app ->
        app.plan()
        assertEquals(true, app.adaptation.checkIn(CheckInSymptom.CARDIAC)?.halted)
        app.adaptation.afterSync()
        app.assertStopped("after a sync")
        app.restart()
        app.assertStopped("after a restart")
        app.at("2026-11-03")
        app.adaptation.adaptIfNewDay()
        app.assertStopped("after midnight")
        assertEquals(ManualReplanResult.Paused, app.adaptation.replanNow(), "nothing is rebuilt while training is stopped")
        app.assertStopped("after a re-plan")
        app.adaptation.undo()
        app.assertStopped("after an undo")
        app.env.plans.delete()
        app.assertStopped("without a plan")
        app.plan(RaceDistance.TEN_K)
        app.assertStopped("with another plan")
        app.at("2027-11-03")
        app.assertStopped("a year later")

        assertFalse(app.adaptation.deleteCheckIn(), "deleting is not clearance")
        app.assertStopped("after a delete")
        assertTrue(app.adaptation.confirmClearedByClinician())
        // Only the dates of the last eight weeks are left of it.
        val days = SickDays("2027-09-08", "2027-11-02")
        assertEquals(CheckInHoldState(sick = listOf(days), canDelete = true), app.hold())
        app.restart()
        assertEquals(CheckInHoldState(sick = listOf(days), canDelete = true), app.hold())
    }

    /** What ends a hold does not undo the days before it; deleting does. The file then says when, never what. */
    @Test
    fun theDaysOfAnIllnessOutliveItsAnswerUntilTheyAreDeleted() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertEquals(emptyList(), app.hold().sick, "the answer has its own days")
        app.at("2026-11-10")
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        val fever = SickDays(DAY, "2026-11-04")
        assertEquals(listOf(fever), app.hold().sick, "a newer answer")
        assertTrue(app.adaptation.takeBackCheckIn())
        assertEquals(emptyList(), app.hold().sick, "taken back")
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.at("2026-11-12")
        assertFalse(app.adaptation.deleteCheckIn(), "a stop stays, and so do the days")
        assertTrue(app.adaptation.confirmClearedByClinician())
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        app.adaptation.checkIn(CheckInSymptom.NONE)
        app.restart()
        val kept = listOf(fever, SickDays("2026-11-10", "2026-11-11"))
        assertEquals(kept, app.hold().sick, "a head cold taken back the same day left none")
        assertEquals(IllnessKind.NONE, app.adaptation.illnessToday())
        val text = file.readBytes().decodeToString()
        assertFalse(listOf("symptom", "cardiac", "systemic", "above").any { it in text }, text)

        assertNotNull(app.hold().deletable)
        assertTrue(app.adaptation.deleteAnswers())
        app.restart()
        assertEquals(CheckInHoldState(), app.hold())
        assertFalse("sick" in file.readBytes().decodeToString(), "gone from the file")
        assertFalse(app.adaptation.deleteCheckIn(), "once")
    }

    /** Eight weeks are the limit also without a new answer, and with one that changes nothing else. */
    @Test
    fun theDaysOfAnIllnessGoAfterEightWeeks() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        app.at("2026-11-10")
        app.adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(listOf(SickDays(DAY, "2026-11-04")), app.hold().sick)
        val last = listOf(SickDays("2026-11-04", "2026-11-04"))
        app.at("2026-12-30")
        app.restart()
        app.adaptation.adaptIfNewDay()
        assertEquals(last, app.hold().sick)
        app.at("2026-12-31")
        app.adaptation.afterSync()
        assertEquals(CheckInHoldState(), app.hold())
        assertFalse("sick" in file.readBytes().decodeToString(), "gone from the file")

        app.store.write(KeptCheckIn.None, demo = app.env.holder.isDemo, sick = last)
        app.adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(CheckInHoldState(), app.hold(), "\"I feel fine\" once more")
    }

    /** An answer that cannot be read stays, but the days before it can be deleted. */
    @Test
    fun theDaysBeforeAnUnreadableAnswerCanBeDeleted() = test { app ->
        app.store.write(KeptCheckIn.Unreadable, demo = app.env.holder.isDemo, sick = listOf(SickDays("2026-10-01", "2026-10-03")))
        assertEquals(AfterDeleting.STILL_UNREADABLE, app.hold().deletable?.today)
        assertTrue(app.adaptation.deleteAnswers())
        app.restart()
        assertEquals(CheckInHoldState(unreadable = true), app.hold())
        assertFalse("sick" in file.readBytes().decodeToString(), "gone from the file")
        assertNull(app.hold().deletable)
        assertFalse(app.adaptation.deleteCheckIn(), "once")
    }

    @Test
    fun noMilderAnswerOrNoteLiftsACardiacHold() = test { app ->
        app.plan()
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.at("2026-11-05")
        for (milder in listOf(CheckInSymptom.NONE, CheckInSymptom.ABOVE_NECK, CheckInSymptom.SYSTEMIC)) {
            assertEquals(true, app.adaptation.checkIn(milder)?.halted, milder.name)
            app.assertStopped(milder.name)
            assertFalse(app.hold().canTakeBack, "nothing changed, so nothing to take back")
        }
        assertTrue(assertNotNull(app.adaptation.todayView("head cold")).halted)
        assertEquals(DAY, app.hold().hold?.since)
    }

    @Test
    fun aFeverRestsThenEasesWhateverThePlan() = test { app ->
        app.plan()
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        app.adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(CheckInPhase.REST, app.hold().hold?.phase, "fine again does not shorten the recovery")
        app.restart()
        app.at("2026-11-02")
        assertTrue(app.types().all { it == WorkoutType.REST }, app.types().toString())
        app.env.plans.delete()
        app.plan(RaceDistance.TEN_K)
        for (day in listOf("2026-11-03", "2026-11-04")) {
            app.at(day)
            assertEquals(CheckInPhase.EASY, app.hold().hold?.phase, day)
            assertTrue(app.types().all { it in EASY }, "$day: ${app.types()}")
        }
        app.at("2026-11-05")
        assertNull(app.hold().hold)
        assertEquals(IllnessKind.NONE, app.adaptation.illnessToday())
        assertTrue(app.hold().canDelete, "still saved, so it can be deleted")
        assertTrue(app.adaptation.deleteCheckIn())
        assertEquals(KeptCheckIn.None, app.store.kept(demo = false).first())
    }

    @Test
    fun aHeadColdLastsForTheDay() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        assertEquals(IllnessKind.ABOVE_NECK, app.adaptation.illnessToday())
        app.at("2026-11-02")
        assertEquals(IllnessKind.NONE, app.adaptation.illnessToday())
    }

    @Test
    fun aMistakeCanBeTakenBackOnlyRightAfterIt() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        // The natural next tap does not lift it, and does not use the way back up either.
        app.adaptation.checkIn(CheckInSymptom.NONE)
        app.assertStopped("until it is taken back")
        // Not from the flow: while Room reads on its own thread, virtual time runs through the ten minutes.
        assertTrue(app.adaptation.holdToday().canTakeBack)
        assertTrue(app.adaptation.takeBackCheckIn())
        assertEquals(IllnessKind.ABOVE_NECK, app.adaptation.illnessToday(), "the answer before it is back")
        assertFalse(app.adaptation.takeBackCheckIn(), "once")

        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.clock.instant = app.clock.instant.plusSeconds(601)
        assertFalse(app.hold().canTakeBack)
        assertFalse(app.adaptation.takeBackCheckIn(), "ten minutes later only clearance ends it")
        app.assertStopped("too late")
    }

    /** A warning sign of the heart in a pain check-in was written, not tapped by mistake. */
    @Test
    fun aStopFromAPainNoteCannotBeTakenBack() = test { app ->
        val note = PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = "chest pain on the stairs")
        // Also what was tapped a moment before it, the same stop included, is not a way back any more.
        for (before in listOf(null, CheckInSymptom.SYSTEMIC, CheckInSymptom.CARDIAC)) {
            for (minutes in listOf(0L, 9L)) {
                val case = "after $before, $minutes minutes later"
                app.at(DAY)
                before?.let { app.adaptation.checkIn(it) }
                app.adaptation.checkInPain(note)
                app.clock.instant = app.clock.instant.plusSeconds(minutes * 60)
                assertFalse(app.adaptation.holdToday().canTakeBack, case)
                assertFalse(app.adaptation.takeBackCheckIn(), case)
                app.assertStopped(case)

                app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
                assertFalse(app.adaptation.holdToday().canTakeBack, "a fever answer changes nothing, $case")
                assertFalse(app.adaptation.takeBackCheckIn(), "a fever answer changes nothing, $case")
                app.assertStopped("a fever answer changes nothing, $case")
                assertTrue(app.adaptation.confirmClearedByClinician(), "clearance ends it, $case")
            }
        }

        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.clock.instant = app.clock.instant.plusSeconds(9 * 60)
        assertTrue(app.adaptation.holdToday().canTakeBack, "one that was tapped still can be")
        assertTrue(app.adaptation.takeBackCheckIn())
        assertEquals(IllnessKind.NONE, app.adaptation.illnessToday())
    }

    /** Training stops before the question: only a clear "no" to it, in the same process, ends that. */
    @Test
    fun aNoToTheQuestionEndsTheStopFromAPainNote() = test { app ->
        val note = PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = "I fainted on Tuesday")
        suspend fun ask() = assertNotNull(app.adaptation.checkInPain(note))
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val question = ask()
        app.assertStopped("while it is asked")
        assertTrue(app.adaptation.denySign(question))
        assertEquals(IllnessKind.SYSTEMIC, app.adaptation.illnessToday(), "the fever is back")
        assertNotNull(app.hold().pain, "the pain holds as answered")
        assertFalse(app.adaptation.takeBackCheckIn())
        assertFalse(app.adaptation.denySign(question), "once")

        val left = ask()
        app.restart()
        app.assertStopped("closed before the answer")
        assertFalse(app.adaptation.denySign(left))
        assertNull(app.adaptation.checkInPain(note), "a stop that is kept is not asked about")
        assertTrue(app.adaptation.confirmClearedByClinician())

        val open = ask()
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertFalse(app.adaptation.denySign(open), "a tapped answer came after it")
        app.assertStopped("tapped")
        assertTrue(app.adaptation.confirmClearedByClinician())

        val real = ask()
        app.env.holder.switchTo(true)
        assertFalse(app.adaptation.denySign(real), "a demo answers nothing of the runner's")
        app.env.holder.switchTo(false)
        app.assertStopped("the real one")
    }

    /** "Fever and dizzy" to the coach: after a "no" the fever holds as if it had been typed alone, and only it can be taken back. */
    @Test
    fun aFeverInTheMessageHoldsAfterANo() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        // Read once: waiting on the flow can pass the ten minutes on the test's clock.
        val alone = app.adaptation.holdToday()
        assertTrue(alone.canTakeBack)
        assertTrue(app.adaptation.takeBackCheckIn())

        val question = assertNotNull(app.adaptation.stopForWords().question)
        app.assertStopped("while it is asked")
        assertTrue(app.adaptation.denySign(question, IllnessKind.SYSTEMIC))
        assertEquals(alone, app.adaptation.holdToday())
        app.restart()
        assertEquals(IllnessKind.SYSTEMIC, app.adaptation.illnessToday(), "kept")

        // A cold next to the sign does not shorten the fever that was already kept.
        val again = assertNotNull(app.adaptation.stopForWords().question)
        assertTrue(app.adaptation.denySign(again, IllnessKind.ABOVE_NECK))
        assertEquals(IllnessKind.SYSTEMIC, app.adaptation.illnessToday())
    }

    /** Pain without such a sign is no illness answer, so it leaves the way back alone. */
    @Test
    fun aPlainPainAnswerLeavesTheWayBackOpen() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.adaptation.checkInPain(PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = "sore"))
        assertTrue(app.adaptation.holdToday().canTakeBack)
        assertTrue(app.adaptation.takeBackCheckIn())
    }

    @Test
    fun aRestartEndsTheWayBack() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.restart()
        assertFalse(app.hold().canTakeBack)
        assertFalse(app.adaptation.takeBackCheckIn())
        app.assertStopped("after a restart")
    }

    @Test
    fun takingBackARepeatedStopKeepsTheFirst() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.at("2026-11-04")
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertTrue(app.adaptation.takeBackCheckIn())
        app.assertStopped("the earlier stop still holds")
        assertEquals(DAY, app.hold().hold?.answeredOn)
    }

    @Test
    fun aDamagedAnswerPausesUntilTheRunnerAnswersAgain() = test { app ->
        app.plan()
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.stop()
        file.writeBytes(byteArrayOf(9, 9, 9))
        app.restart()
        assertTrue(app.hold().unreadable)
        app.assertStopped("nothing silently resumes")
        assertEquals(listOf(CHECK_IN_UNREADABLE), app.adaptation.todayView()?.reasons)
        assertFalse(app.adaptation.deleteCheckIn())
        assertFalse(app.adaptation.confirmClearedByClinician(), "there is no answer to clear")
        app.restart()
        app.assertStopped("the question stays open after a restart")

        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertEquals(IllnessKind.SYSTEMIC, app.adaptation.illnessToday())
        assertTrue(app.adaptation.takeBackCheckIn())
        app.assertStopped("taking that back asks again")
        app.adaptation.checkIn(CheckInSymptom.NONE)
        assertTrue(app.hold().stopped, "the file may have held a stop for pain too")
        app.adaptation.checkInPain(PainReport(PainArea.OTHER, PainSeverity.NONE, changesStride = false))
        assertEquals(CheckInHoldState(), app.hold())
    }

    @Test
    fun textThatIsNoAnswerIsUnreadable() = test { app ->
        app.stop()
        val job = Job()
        val raw = checkInDataStore(CoroutineScope(UnconfinedTestDispatcher(testScheduler) + job)) { file }
        for (text in listOf("", "{}", """{"symptom":"cardiac","answeredOn":"soon","since":"soon"}""", """{"symptom":"new"}""")) {
            raw.edit { it[stringPreferencesKey("answer")] = text }
            assertEquals(KeptCheckIn.Unreadable, SavedCheckInStore(raw).kept(demo = false).first(), text)
        }
        job.cancelAndJoin()
    }

    /** A disk that fails: reads and writes throw. */
    private object BrokenDisk : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw IOException("disk") }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = throw IOException("disk")
    }

    @Test
    fun anAnswerThatCannotBeSavedStillHolds() = test { app ->
        val adaptation = with(app) {
            PlanAdaptation(
                env.plans,
                env.progress,
                env.holder,
                clock,
                env.recomputer,
                UnconfinedTestDispatcher(testScheduler),
                SavedCheckInStore(BrokenDisk)
            )
        }
        assertTrue(adaptation.hold.first().unreadable)
        assertFailsWith<IOException> { adaptation.checkIn(CheckInSymptom.CARDIAC) }
        assertEquals(IllnessKind.CARDIAC, adaptation.hold.first().hold?.symptom)
    }

    /** The one answer that ends a stop counts only once it is saved, whether the stop itself was saved or not. */
    @Test
    fun aNoThatCannotBeSavedEndsNothing() {
        for (stopSaved in listOf(true, false)) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test { app ->
                app.stop()
                val job = Job()
                val dispatcher = UnconfinedTestDispatcher(testScheduler)
                val disk = FullDisk(checkInDataStore(CoroutineScope(dispatcher + job)) { file })
                val store = SavedCheckInStore(disk)
                val adaptation = with(app) { PlanAdaptation(env.plans, env.progress, env.holder, clock, env.recomputer, dispatcher, store) }
                adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
                val question = assertNotNull(adaptation.stopForWords().question)
                if (!stopSaved) {
                    // As when the stop itself did not reach the file: only this process knows it.
                    disk.full = true
                    assertFailsWith<IOException> { store.write(store.kept(demo = false).first(), demo = false) }
                }
                disk.full = true
                repeat(2) {
                    assertFailsWith<IOException> { adaptation.denySign(question, IllnessKind.SYSTEMIC) }
                    assertTrue(adaptation.holdToday().stopped, "stop saved $stopSaved")
                    assertEquals(IllnessKind.CARDIAC, adaptation.hold.first().hold?.symptom)
                    assertFalse(adaptation.holdToday().canTakeBack)
                }
                suspend fun inTheFile() = assertIs<KeptCheckIn.Answer>(SavedCheckInStore(disk).kept(demo = false).first()).answer.symptom
                assertEquals(IllnessKind.CARDIAC, inTheFile())
                disk.full = false
                assertTrue(adaptation.denySign(question, IllnessKind.SYSTEMIC))
                assertEquals(IllnessKind.SYSTEMIC, adaptation.illnessToday())
                assertEquals(IllnessKind.SYSTEMIC, inTheFile())
                job.cancelAndJoin()
            }
        }
    }

    /** What ends a hold counts only once it is saved; what adds one counts at once, also over an answer that was not saved. */
    @Test
    fun anAnswerThatCannotBeSavedEasesNothing() = test { app ->
        app.stop()
        val job = Job()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val disk = FullDisk(checkInDataStore(CoroutineScope(dispatcher + job)) { file })
        val adaptation =
            with(app) { PlanAdaptation(env.plans, env.progress, env.holder, clock, env.recomputer, dispatcher, SavedCheckInStore(disk)) }
        adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        disk.full = true
        assertFailsWith<IOException> { adaptation.checkIn(CheckInSymptom.NONE) }
        assertEquals(IllnessKind.ABOVE_NECK, adaptation.illnessToday(), "feeling fine was not saved")
        assertFailsWith<IOException> { adaptation.checkIn(CheckInSymptom.CARDIAC) }
        assertTrue(adaptation.holdToday().stopped, "a stop holds without the file")
        assertFailsWith<IOException> { adaptation.takeBackCheckIn() }
        assertFailsWith<IOException> { adaptation.confirmClearedByClinician() }
        assertTrue(adaptation.holdToday().stopped, "nothing that ends it was saved")
        disk.full = false
        assertTrue(adaptation.confirmClearedByClinician())
        assertEquals(IllnessKind.NONE, adaptation.illnessToday())
        job.cancelAndJoin()
    }

    @Test
    fun aClockOrTimeZoneThatMovesBackNeverEndsAHold() = test { app ->
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        app.at("2026-10-20")
        assertEquals(CheckInPhase.REST, app.hold().hold?.phase, "the clock was set back")
        app.at("2026-12-20")
        assertNull(app.hold().hold)
        app.at("2026-11-02")
        assertEquals(CheckInPhase.REST, app.hold().hold?.phase, "a wrong clock erased nothing")

        // Late in the evening in Auckland it is still the day before in Los Angeles.
        app.clock.instant = Instant.parse("2026-11-10T11:30:00Z")
        app.clock.zone = ZoneId.of("Pacific/Auckland")
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        assertEquals("2026-11-11", app.hold().hold?.answeredOn)
        app.clock.zone = ZoneId.of("America/Los_Angeles")
        assertEquals(IllnessKind.ABOVE_NECK, app.adaptation.illnessToday())
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.clock.zone = ZoneId.of("Pacific/Auckland")
        app.assertStopped("in any time zone")
    }

    @Test
    fun demoModeHasItsOwnCopy() = test { app ->
        app.env.holder.switchTo(true)
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        app.assertStopped("in the demo")
        app.env.holder.switchTo(false)
        assertEquals(CheckInHoldState(), app.hold(), "the real training goes on")
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        app.restart()
        app.env.holder.switchTo(true)
        app.assertStopped("the demo's answer is its own")
        assertTrue(app.adaptation.confirmClearedByClinician())
        app.env.holder.switchTo(false)
        assertEquals(IllnessKind.SYSTEMIC, app.adaptation.illnessToday())
        app.store.clear()
        assertEquals(CheckInHoldState(), app.hold())
    }

    /** Counted with the clearance itself, so a stop the chat kept can tell whether one came after it. */
    @Test
    fun onlyAConfirmedClearanceIsCounted() = test { app ->
        assertEquals(0, app.adaptation.clearances())
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertTrue(app.adaptation.takeBackCheckIn())
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        assertTrue(app.adaptation.deleteCheckIn())
        assertFalse(app.adaptation.confirmClearedByClinician(), "there is nothing to clear")
        assertEquals(0, app.adaptation.clearances(), "a mistake and a deletion are none")

        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertTrue(app.adaptation.confirmClearedByClinician())
        app.at("2026-10-01")
        app.restart()
        assertEquals(1, app.adaptation.clearances(), "whatever the clock says")
        app.env.holder.switchTo(true)
        assertEquals(0, app.adaptation.clearances(), "the demo counts its own")
        app.env.holder.switchTo(false)
        assertNull(SavedCheckInStore(BrokenDisk).clearances(demo = false), "unknown, not none")
        app.store.clear()
        assertEquals(0, app.adaptation.clearances())
    }

    private companion object {
        /** A Sunday; the plans here start the next day. */
        const val DAY = "2026-11-01"
        val EASY = setOf(WorkoutType.REST, WorkoutType.EASY, WorkoutType.RECOVERY)
    }
}
