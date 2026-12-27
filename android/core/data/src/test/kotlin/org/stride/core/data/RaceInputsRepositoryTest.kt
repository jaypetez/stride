package org.stride.core.data

import java.io.InputStream
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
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
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.export.DataExporter
import org.stride.core.data.healthconnect.deleteActivity
import org.stride.core.data.healthconnect.replaceActivity
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.repository.CourseResult
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.RaceDayOutcome
import org.stride.core.shared.race.TimeTrialEntry
import org.stride.core.shared.race.TimeTrialOutcome

/** Typed-in time trials and race conditions over Room, and the race cockpit built from the store. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RaceInputsRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Setup(
        val env: TestEnv,
        val inputs: RaceInputsRepository,
        val cockpit: RaceCockpitRepository,
        val dispatcher: CoroutineDispatcher
    )

    private suspend fun TestScope.demo(): Setup {
        val d = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, d, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, d).load(env.db)
        return Setup(
            env,
            RaceInputsRepository(env.holder, env.clock, d),
            RaceCockpitRepository(env.holder, env.prefs, env.clock, env.recomputer, env.plans, env.progress, d),
            d
        )
    }

    @Test
    fun aTimeTrialIsSavedOnceAndMovesTheCurrentVdot() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        val before = assertNotNull(s.env.insights(s.dispatcher).fitness().currentVdot)
        val hub = s.env.insights(s.dispatcher).metrics().tiles
        val entry = TimeTrialEntry(s.env.clock.today().toString(), 5000.0, 1020.0)
        val saved = assertIs<TimeTrialOutcome.Valid>(s.inputs.addTimeTrial(entry)).trial
        s.inputs.addTimeTrial(entry)
        assertEquals(listOf(saved), s.inputs.observeTimeTrials().first())
        assertTrue(assertNotNull(s.env.insights(s.dispatcher).fitness().currentVdot) > before)
        assertNotEquals(hub, s.env.insights(s.dispatcher).metrics().tiles)

        s.inputs.deleteTimeTrial(saved.id)
        assertEquals(before, s.env.insights(s.dispatcher).fitness().currentVdot)
        assertIs<TimeTrialOutcome.Invalid>(s.inputs.addTimeTrial(entry.copy(distanceM = 10.0)))
        assertTrue(s.inputs.observeTimeTrials().first().isEmpty())
    }

    /** #1094: a typed-in mistake is put right in one step, the VDOT follows, and the undo brings both back. */
    @Test
    fun aTimeTrialIsChangedInOneStepAndUndone() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        suspend fun vdot() = assertNotNull(s.env.insights(s.dispatcher).fitness().currentVdot)
        val today = s.env.clock.today()
        val entry = TimeTrialEntry(today.toString(), 5000.0, 1020.0, RaceConditions(altitudeM = 300.0))
        val first = assertIs<TimeTrialOutcome.Valid>(s.inputs.addTimeTrial(entry)).trial
        val fast = vdot()

        val slower = entry.copy(date = today.minusDays(1).toString(), timeSec = 1050.0)
        val changed = assertIs<TimeTrialOutcome.Valid>(s.inputs.replaceTimeTrial(first, slower)).trial
        assertEquals(listOf(changed), s.inputs.observeTimeTrials().first(), "in place of the old one")
        assertEquals(1050.0 to 300.0, changed.timeSec to changed.altitudeM)
        assertTrue(vdot() < fast, "a slower time is a lower VDOT")

        assertIs<TimeTrialOutcome.Valid>(s.inputs.replaceTimeTrial(changed, entry))
        assertEquals(listOf(first), s.inputs.observeTimeTrials().first())
        assertEquals(fast, vdot())

        // Nothing changes when it cannot be used, or is a trial already logged.
        assertIs<TimeTrialOutcome.Invalid>(s.inputs.replaceTimeTrial(first, entry.copy(timeSec = 10.0)))
        val other = assertIs<TimeTrialOutcome.Valid>(s.inputs.addTimeTrial(slower)).trial
        assertIs<TimeTrialOutcome.Invalid>(s.inputs.replaceTimeTrial(first, slower))
        assertEquals(setOf(first, other), s.inputs.observeTimeTrials().first().toSet())
    }

    @Test
    fun raceConditionsAreCheckedClearedAndFollowTheRun() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        val conditions = RaceConditions(altitudeM = 1800.0, tempC = 20.0, dewPointC = 12.0)
        assertNull(s.inputs.setConditions(5, conditions))
        assertNotNull(s.inputs.setConditions(6, RaceConditions(dewPointC = 5.0)))
        assertEquals(mapOf(5L to conditions), s.inputs.observeConditions().first())
        s.env.db.replaceActivity(5, 8)
        assertEquals(mapOf(8L to conditions), s.inputs.observeConditions().first())
        s.env.db.deleteActivity(8)
        assertTrue(s.inputs.observeConditions().first().isEmpty())
        s.inputs.setConditions(9, conditions)
        assertNull(s.inputs.setConditions(9, RaceConditions()))
        assertTrue(s.inputs.observeConditions().first().isEmpty())
    }

    @Test
    fun theExportHoldsThemOnlyWhenThereAreSome() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        val exporter = DataExporter(s.env.holder, s.env.prefs, s.env.clock, s.env.plans, s.env.progress, s.dispatcher)
        val plain = exporter.exportJson()
        assertTrue("timeTrials" !in plain && "raceConditions" !in plain)
        s.inputs.addTimeTrial(TimeTrialEntry(s.env.clock.today().toString(), 5000.0, 1300.0))
        s.inputs.setConditions(5, RaceConditions(tempC = 20.0))
        val export = exporter.export(s.env.db)
        assertEquals(1, export.timeTrials.size)
        assertEquals(20.0, export.raceConditions.single().conditions.tempC)
    }

    @Test
    fun aMarathonPlanKeepsItsInfoThroughARevisionAndUndoAndBuildsTheCockpit() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        assertNull(s.cockpit.cockpit())
        val request = PlanRequest(RaceDistance.MARATHON, LocalDate.parse("2027-05-30"), goalTimeSec = 9_000.0)
        val created = assertIs<PlanResult.Created>(s.env.plans.create(request))
        val info = assertNotNull(created.marathon)
        val stored = assertNotNull(s.env.plans.current())
        assertEquals(info, stored.marathon)

        s.env.plans.saveRevision(stored.copy(plan = stored.plan.copy(revision = 2), marathon = null))
        assertEquals(info, s.env.plans.current()?.marathon, "a revision inherits it")
        s.env.plans.undo()
        assertEquals(info, s.env.plans.current()?.marathon)

        // The adaptation loop saves its revisions with update.
        val before = assertNotNull(s.env.plans.current())
        val revised = before.copy(plan = before.plan.copy(revision = 2), marathon = null)
        assertTrue(s.env.plans.update(from = before, next = revised, revision = true))
        assertEquals(info, s.env.plans.current()?.marathon, "an automatic revision inherits it too")

        val cockpit = assertNotNull(s.cockpit.observe().first())
        assertEquals("Marathon", cockpit.raceName)
        assertTrue(cockpit.advisories.isNotEmpty() && cockpit.checklist.isNotEmpty())
        val warm = ExpectedConditions(22.0, 15.0)
        val default = assertIs<RaceDayOutcome.Ready>(s.cockpit.raceDay(conditions = warm)).model
        assertEquals("unrealistic", cockpit.goal.rating)
        assertEquals(assertNotNull(cockpit.prediction).medianSec, default.goalSec, "a goal that is too fast is not the default")
        val day = assertIs<RaceDayOutcome.Ready>(s.cockpit.raceDay(targetSec = 12_600.0, conditions = warm)).model
        assertEquals(12_600.0, day.goalSec)
        assertTrue(day.targetSec > day.goalSec)
        assertNotNull(day.form)

        // #1172: the race page predicts from a newer, faster time trial, as the Progress tab does.
        s.inputs.addTimeTrial(TimeTrialEntry(s.env.clock.today().toString(), 5000.0, 1020.0))
        val faster = assertNotNull(assertNotNull(s.cockpit.cockpit()).prediction)
        assertTrue(faster.medianSec < cockpit.prediction!!.medianSec)
        assertTrue("time trial" in faster.basisText, faster.basisText)
    }

    @Test
    fun aCourseFileIsReadWithinItsLimit() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        fun pt(lat: String, ele: Int) = "<trkpt lat=\"$lat\" lon=\"1\"><ele>$ele</ele></trkpt>"
        val good = "<gpx><trk><trkseg>${pt("50.00", 10)}${pt("50.02", 30)}</trkseg></trk></gpx>"
        val course = assertIs<CourseResult.Course>(s.inputs.readCourse(good.byteInputStream()))
        assertEquals(0.0, course.profile.first().distanceM)
        assertIs<CourseResult.Unreadable>(s.inputs.readCourse("not a gpx".byteInputStream()))
        val endless = object : InputStream() {
            override fun read(): Int = ' '.code

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill(' '.code.toByte(), off, off + len)
                return len
            }
        }
        assertEquals("The GPX file is too large.", assertIs<CourseResult.Unreadable>(s.inputs.readCourse(endless)).message)
    }
}
