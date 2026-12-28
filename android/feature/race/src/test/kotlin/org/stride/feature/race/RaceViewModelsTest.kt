package org.stride.feature.race

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.RACE_CHECKLIST
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceClockPhase
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RaceTargetSource
import org.stride.core.testing.MainDispatcherRule

/** The race view models over the real repositories. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RaceViewModelsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val main = MainDispatcherRule()

    private fun test(block: suspend TestScope.(RaceSeason) -> Unit) = runTest(main.testDispatcher) {
        val data = DemoDataFixture(this, tmp.root)
        data.loadDemo()
        block(RaceSeason(data))
    }

    /** Keeps the state flowing for the test; [until] waits for a state on real Room threads. */
    private fun <T> CoroutineScope.keep(
        state: StateFlow<T>
    ) = launch(UnconfinedTestDispatcher(main.testDispatcher.scheduler)) { state.collect { } }

    private suspend fun <T> StateFlow<T>.until(wanted: (T) -> Boolean): T = first(wanted)

    @Test
    fun theRacePageAsksHowItWentAndKeepsTheAnswer() = test { s ->
        s.marathon()
        s.until("2027-02-02")
        val vm = main.closing(RaceViewModel(s.data.raceHub, s.data.racePlans))
        backgroundScope.keep(vm.state)
        assertNull(assertIs<RaceHub.Passed>(vm.state.until { it.hub != null }.hub).outcome)
        vm.setOutcome(RaceOutcome.FINISHED)
        assertNotNull(vm.state.until { (it.hub as? RaceHub.Passed)?.recovery != null })
        vm.setRecovery(false)
        vm.state.until { (it.hub as? RaceHub.Passed)?.recovery == null }
    }

    @Test
    fun pacingKeepsTheTargetWeatherAndCourse() = test { s ->
        s.marathon(RaceSeason.TOO_FAST_SEC)
        val vm = pacing(s)
        backgroundScope.keep(vm.state)
        // The goal is too fast for now, so it is not used until the runner picks it.
        val likely = vm.state.until { it.race.ahead?.pacing != null }.race.ahead
        assertEquals(RaceTargetSource.PREDICTION, likely?.target?.source)
        vm.setTarget(RaceSeason.TOO_FAST_SEC)
        vm.state.until { it.race.ahead?.target?.source == RaceTargetSource.GOAL }
        vm.stepTarget(-1)
        vm.state.until { it.race.ahead?.pacing?.goalSec == RaceSeason.TOO_FAST_SEC - 60 }
        vm.setConditions(ExpectedConditions(tempC = 10.0, dewPointC = 20.0))
        vm.setConditions(ExpectedConditions(tempC = 37.0, dewPointC = 31.0))
        vm.state.until { it.race.ahead?.pacing?.byEffort == true }
        vm.setConditions(null)
        vm.setReady(true)
        val ready = vm.state.until { it.race.ahead?.inputs?.splitsReady == true && it.race.ahead?.pacing?.byEffort == false }
        assertNull(ready.race.ahead?.inputs?.conditions)
        vm.state.until { state ->
            state.race.ahead?.week?.week?.days.orEmpty().flatMap { it.items }.any { it.id == "pace_plan" && it.done }
        }

        vm.importCourse("half.gpx") { gpx(points = 211).byteInputStream() }
        val wrong = vm.state.until { it.courseError != null }
        assertTrue(assertNotNull(wrong.courseError).args.single().toString().startsWith("This course is"))
        assertNull(wrong.race.ahead?.inputs?.course)
        vm.importCourse("race.gpx") { gpx(points = 422).byteInputStream() }
        val used = vm.state.until { it.race.ahead?.inputs?.course != null && it.race.ahead?.pacing?.course != null }
        assertEquals("race.gpx", used.race.ahead?.inputs?.courseName)
        vm.removeCourse()
        vm.state.until { it.race.ahead?.inputs?.course == null }
        vm.importCourse("gone.gpx") { throw IOException("gone") }
        assertEquals(R.string.pacing_course_unopened, vm.state.until { it.courseError != null }.courseError?.res)
        vm.importCourse("no.txt") { "not a course".byteInputStream() }
        assertEquals(R.string.race_verbatim, vm.state.until { it.courseError?.res == R.string.race_verbatim }.courseError?.res)
    }

    private fun pacing(s: RaceSeason) =
        main.closing(PacingViewModel(s.data.raceHub, s.data.racePlans, s.data.raceInputs, s.data.fuel, s.data.prefs, s.data.dispatcher))

    /** The app was closed behind the file picker: the file comes back to a new view model before the race is loaded. */
    @Test
    fun aCourseThatArrivesBeforeTheRaceIsUsed() = test { s ->
        s.marathon()
        val vm = pacing(s)
        assertNull(vm.state.value.race.hub)
        vm.importCourse("race.gpx") { gpx(points = 422).byteInputStream() }
        backgroundScope.keep(vm.state)
        val used = vm.state.until { it.race.ahead?.inputs?.course != null && !it.isImporting }
        assertEquals("race.gpx", used.race.ahead?.inputs?.courseName)
        assertNull(used.courseError)
    }

    @Test
    fun aCourseWithoutARaceSaysSo() = test { s ->
        val vm = pacing(s)
        vm.importCourse("race.gpx") { gpx(points = 422).byteInputStream() }
        backgroundScope.keep(vm.state)
        val shown = vm.state.until { it.courseError != null }
        assertIs<RaceHub.NoRace>(shown.race.hub)
        assertEquals(R.string.pacing_course_no_race, shown.courseError?.res)
    }

    /** A straight line north with a gentle hill, a point every 100 m. */
    private fun gpx(points: Int): String {
        val track = (0 until points).joinToString("") { i ->
            "<trkpt lat=\"${10 + i * 100 / 111_195.0}\" lon=\"5\"><ele>${20 + i % 40}</ele></trkpt>"
        }
        return "<?xml version=\"1.0\"?><gpx version=\"1.1\"><trk><trkseg>$track</trkseg></trk></gpx>"
    }

    /** The clocks go forward on race morning: the countdown is the time that really passes, not the wall clock's difference. */
    @Test
    fun theCountdownAllowsForAClockChangeOnRaceMorning() = test { s ->
        s.data.clock.zoneId = ZoneId.of("Europe/Berlin")
        s.data.plans.create(PlanRequest(RaceDistance.MARATHON, LocalDate.parse("2027-03-28"), goalTimeSec = RaceSeason.GOAL_SEC))
        s.data.clock.instant = Instant.parse("2027-03-27T23:30:00Z")
        val vm = main.closing(RaceDayViewModel(s.data.raceHub, s.data.racePlans, s.data.fuel, s.data.shoes, s.data.clock))
        backgroundScope.keep(vm.state)
        vm.state.until { it.isRaceDay }
        vm.setStartTime(LocalTime.of(9, 30))
        assertEquals("8 h", vm.state.until { it.clock.phase == RaceClockPhase.BEFORE }.clock.toStartText, "from 00:30 to 09:30")
    }

    /** RVP-082: race week shows the pairs kept for races, and no others. */
    @Test
    fun raceWeekHasThePairsKeptForRaces() = test { s ->
        s.marathon()
        s.data.shoes.save(ShoeEntry(name = "Daily pair", isDefault = true))
        s.data.shoes.save(ShoeEntry(name = "Race pair", startKm = 84.0, forRaces = true))
        val vm = main.closing(RaceDayViewModel(s.data.raceHub, s.data.racePlans, s.data.fuel, s.data.shoes, s.data.clock))
        backgroundScope.keep(vm.state)
        val shoe = vm.state.until { it.shoes.isNotEmpty() && !it.race.isLoading }.shoes.single().mileage
        assertEquals("Race pair" to 84.0, shoe.name to shoe.distanceKm)
        s.data.shoes.retire(shoe.id)
        vm.state.until { it.shoes.isEmpty() }
    }

    /** #1325: the runner who puts the start right after midnight is still racing, and the clock counts from the new time. */
    @Test
    fun aStartPutRightAfterMidnightKeepsTheClock() = test { s ->
        assertEquals("2:05:00", corrected(s, "2027-02-01T00:30:00Z") { it.setStartTime(LocalTime.of(22, 25)) })
    }

    /** "Use the planned start" is a time put right too: the race went on from there. */
    @Test
    fun thePlannedStartPickedAfterMidnightKeepsTheClock() = test { s ->
        assertEquals("2:30:00", corrected(s, "2027-02-01T00:30:00Z") { it.undoStart() })
    }

    @Test
    fun thePlannedStartPickedInTheRaceKeepsTheClockPastMidnight() = test { s ->
        assertEquals("2:30:00", corrected(s, "${RACE_DATE}T23:00:00Z") { it.undoStart() })
    }

    /**
     * The race clock at 00:30, on a page opened then, after [correct] at [instant]: planned for 22:00, tapped at 22:30. The page
     * [correct] is on shows the new time for a moment also when it then ends the race.
     */
    private suspend fun TestScope.corrected(s: RaceSeason, instant: String, correct: (RaceDayViewModel) -> Unit): String? {
        s.marathon()
        s.until(RACE_DATE)
        val tapped = "${RACE_DATE}T22:30:00Z"
        s.data.racePlans.update(RACE_DATE) { it.copy(startTime = "22:00", startedAt = tapped) }
        s.data.clock.instant = Instant.parse(instant)
        val page = raceDay(s)
        page.state.until { it.race.ahead?.inputs?.startedAt == tapped }
        correct(page)
        s.data.racePlans.observe(RACE_DATE).first { it.startTime != "22:00" || it.startedAt != tapped }
        s.data.clock.instant = Instant.parse("2027-02-01T00:30:00Z")
        return raceDay(s).state.until { !it.race.isLoading }.clock.elapsedText
    }

    private fun TestScope.raceDay(s: RaceSeason) =
        main.closing(RaceDayViewModel(s.data.raceHub, s.data.racePlans, s.data.fuel, s.data.shoes, s.data.clock))
            .also { backgroundScope.keep(it.state) }

    @Test
    fun raceDayTicksStartsAndFinishes() = test { s ->
        s.marathon()
        s.until(RACE_DATE)
        val vm = main.closing(RaceDayViewModel(s.data.raceHub, s.data.racePlans, s.data.fuel, s.data.shoes, s.data.clock))
        backgroundScope.keep(vm.state)
        assertEquals(RaceClockPhase.UNSET, vm.state.until { it.isRaceDay }.clock.phase)
        vm.setStartTime(LocalTime.of(9, 30))
        assertEquals("2 h 30 min", vm.state.until { it.clock.phase == RaceClockPhase.BEFORE }.clock.toStartText)
        vm.start()
        assertEquals("0:00", vm.state.until { it.clock.phase == RaceClockPhase.RUNNING }.clock.elapsedText)
        vm.undoStart()
        vm.state.until { it.clock.phase == RaceClockPhase.BEFORE }
        vm.start()
        vm.state.until { it.clock.phase == RaceClockPhase.RUNNING }
        vm.setStartTime(LocalTime.of(6, 30))
        assertEquals("30:00", vm.state.until { it.clock.elapsedText != "0:00" }.clock.elapsedText, "typed beats tapped")
        val inputs = assertNotNull(vm.state.value.race.ahead?.inputs)
        assertEquals("09:30" to "${RACE_DATE}T06:30:00Z", inputs.startTime to inputs.startedAt, "it stays a start that was made")
        vm.setStartTime(LocalTime.of(9, 30))
        vm.state.until { it.clock.phase == RaceClockPhase.BEFORE }

        fun items(state: RaceDayUiState) = state.race.ahead?.week?.week?.days.orEmpty().flatMap { it.items }
        vm.tick("bib", true)
        vm.addItem("Meet the others", 0)
        val own = vm.state.until { state ->
            items(state).any { it.text == "Meet the others" } &&
                items(state).any { it.id == "bib" && it.done }
        }
        vm.removeItem(items(own).first { it.text == "Meet the others" }.id, own = true)
        vm.removeItem("travel", own = false)
        vm.state.until { state -> items(state).none { it.text == "Meet the others" || it.id == "travel" } }
        vm.finish()
        vm.state.until { it.race.hub is RaceHub.Passed }
    }

    @Test
    fun theFuelLogTakesTheAnswerOnceAndCanBeChanged() = test { s ->
        s.marathon()
        s.products()
        s.until("2026-12-21")
        val vm = main.closing(FuelViewModel(s.data.fuelHub, s.data.fuel))
        backgroundScope.keep(vm.state)
        val planned = assertNotNull(vm.state.until { it.hub?.draft != null }.hub?.draft).plannedG
        vm.log(StomachComfort.MILD)
        vm.log(StomachComfort.GOOD)
        val logged = vm.state.until { it.justLogged != null && it.hub?.model?.log?.isNotEmpty() == true }
        val entry = assertNotNull(logged.hub).model.log.single()
        assertEquals(planned, entry.takenG)
        vm.saveEntry(entry.copy(takenG = 10.0))
        vm.state.until { it.hub?.model?.log?.singleOrNull()?.takenG == 10.0 }
        vm.saveEntry(FuelLogEntry("", "2026-12-01", 90.0, 0.0, 30.0, StomachComfort.GOOD))
        vm.state.until { state -> state.hub?.model?.log.orEmpty().any { it.date == "2026-12-01" && it.takenG == 30.0 } }
        vm.deleteEntry(vm.state.value.hub?.model?.log.orEmpty().first { it.date == "2026-12-01" }.id)
        vm.deleteEntry(entry.id)
        vm.state.until { it.hub?.model?.log?.isEmpty() == true }
        vm.setRate(75.0)
        vm.state.until { it.hub?.model?.race?.goalGPerHour == 75.0 }
    }

    @Test
    fun everyDefaultChecklistItemHasItsWords() {
        assertEquals(emptyList(), RACE_CHECKLIST.map { it.id }.filterNot(::hasWording))
    }
}
