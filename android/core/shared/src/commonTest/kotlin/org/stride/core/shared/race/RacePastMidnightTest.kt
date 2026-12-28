package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.metrics.RaceResultValues
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInStep
import org.stride.core.shared.today.DayReader
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession

/** #1325: a race that is on at midnight keeps its clock. A half marathon started at half past ten in the evening. */
class RacePastMidnightTest {
    private val pages = RacePageCases()
    private val race = pages.race
    private val next = pages.around(1)
    private val tapped = pages.entered.copy(startTime = "22:15", startedAt = "${race}T22:30:00Z", targetSec = TARGET_SEC)

    private fun at(time: String, inputs: RacePlanInputs = tapped, steps: List<CheckInStep> = emptyList(), day: String = next) =
        RacePageCases.Case(
            day,
            steps,
            inputs,
            goal = RaceGoal(RaceDistance.HALF, date = race, goalTimeSec = TARGET_SEC),
            at = "${day}T${time}Z"
        )

    private fun read(c: RacePageCases.Case, rows: AdaptRows = pages.days.rows): DayReader {
        val plan = pages.planOf(c)
        val answers = CheckInAnswers.read(pages.days.kept(c.steps).stored)
        return DayReader(c.today, plan, answers, c.imperial) {
            DaySession(DayRequest(pages.days.stateJson, rows, c.today, c.now, c.zone, c.racePlan), AdaptState(), plan, answers, c.imperial)
        }
    }

    private fun DayReader.clock(c: RacePageCases.Case): RaceClock =
        raceWeek(c.entries).clockAt(Instant.parse(c.now).epochSeconds)

    /** The page after the race, on the race page, the pacing page and race day. */
    private fun assertAfter(c: RacePageCases.Case, why: String, day: DayReader = read(c)) {
        assertEquals(RacePage.Kind.PASSED, day.racePage(c.entries).kind, why)
        assertEquals(RacePage.Kind.PASSED, day.pacingPage(c.entries).state.kind, why)
        assertNull(day.raceWeek(c.entries).ahead, why)
        assertEquals(RaceClock(RaceClockPhase.UNSET), day.clock(c), why)
    }

    @Test
    fun aRaceStartedByATapGoesOnPastMidnight() {
        val before = at("23:59:59", day = race)
        val after = at("00:30:00")
        val day = read(after)
        assertEquals("1:29:59", read(before).clock(before).elapsedText)
        val clock = day.clock(after)
        assertEquals(RaceClockPhase.RUNNING, clock.phase)
        assertEquals("2:00:00", clock.elapsedText)
        // The page is the one of a minute before midnight: the same splits, fuel, list and words.
        assertEquals(shown(before), shown(after))
        assertEquals(read(before).racePage(before.entries), day.racePage(after.entries))
        assertEquals(read(before).pacingPage(before.entries), day.pacingPage(after.entries))
        assertTrue(assertNotNull(day.raceWeek(after.entries).ahead).isRaceDay)
    }

    /** Race day without the time of its session: no page shows it, and this plan's saved race has none. */
    private fun shown(c: RacePageCases.Case): RaceWeekAhead {
        val ahead = assertNotNull(read(c).raceWeek(c.entries).ahead)
        val view = ahead.week.week
        val days = view.days.map { d -> d.copy(sessions = d.sessions.map { it.copy(targetDurationSec = null) }) }
        val race = ahead.week.race?.copy(targetDurationSec = null)
        return ahead.copy(week = ahead.week.copy(week = view.copy(days = days), race = race))
    }

    /** Today, the plan and the surfaces outside the app keep to the calendar day. */
    @Test
    fun everythingElseIsOfTheNewDay() {
        val on = read(at("00:30:00"))
        val asked = read(at("00:30:00", tapped.copy(startedAt = null)))
        assertEquals(asked.report(), on.report())
        assertNull(on.report().beside.race)
        assertEquals(asked.plan, on.plan)
        assertEquals(asked.widget(), on.widget())
        assertEquals(asked.morningReport(), on.morningReport())
        assertEquals(asked.fuelPage(RaceEntries(hasHealthFlags = false)), on.fuelPage(RaceEntries(hasHealthFlags = false)))
    }

    @Test
    fun aPlannedStartAloneEndsAtMidnight() {
        assertAfter(at("00:30:00", tapped.copy(startedAt = null, startTime = "22:30")), "planned")
        assertAfter(at("00:30:00", tapped.copy(startedAt = "soon")), "a start that cannot be read")
    }

    /** Still racing: the clock and its end count from the corrected time, the planned one too. */
    @Test
    fun aTapPutRightAfterMidnightIsStillATap() {
        val typedAt = Instant.parse("${next}T00:30:00Z").epochSeconds

        fun typed(time: String) = RaceClocks.startingAt(tapped, time, typedAt, TimeZone.UTC)
        assertEquals(tapped.copy(startedAt = "${race}T22:25:00Z"), typed("22:25"))
        assertEquals(tapped.copy(startedAt = "${next}T00:05:00Z"), typed("00:05"))
        val on = at("00:30:00", typed("22:25"))
        assertEquals("2:05:00", read(on).clock(on).elapsedText)
        assertAfter(at("01:55:01", typed("22:25")), "three and a half hours after the corrected start")
        val asPlanned = at("00:30:00", typed("22:15"))
        assertEquals("2:15:00", read(asPlanned).clock(asPlanned).elapsedText, "the planned start")
    }

    /** Before midnight a time still to come is a plan, and without a tap a typed time always is. */
    @Test
    fun aTypedTimeIsOnlyAStartAfterATap() {
        val evening = Instant.parse("${race}T22:40:00Z").epochSeconds
        assertEquals(tapped.copy(startTime = "23:30", startedAt = null), RaceClocks.startingAt(tapped, "23:30", evening, TimeZone.UTC))
        val early = Instant.parse("${race}T22:10:00Z").epochSeconds
        val planned = tapped.copy(startedAt = null)
        assertEquals(planned, RaceClocks.startingAt(tapped, "22:15", early, TimeZone.UTC), "a tap by mistake, before the start")
        assertEquals(planned.copy(startTime = "22:25"), RaceClocks.startingAt(planned, "22:25", evening, TimeZone.UTC))
    }

    /** Twice the target: half past ten and three and a half hours. */
    @Test
    fun theClocksOwnEndTurnsThePage() {
        val last = at("02:00:00")
        assertEquals("3:30:00", read(last).clock(last).elapsedText)
        assertAfter(at("02:00:01"), "over by the clock")
        assertAfter(at("07:00:00"), "the morning after")
        assertAfter(at("22:45:00"), "a day later")
    }

    @Test
    fun theRunnersWordEndsIt() {
        for (outcome in RaceOutcome.entries) assertAfter(at("00:30:00", tapped.copy(outcome = outcome)), "$outcome")
    }

    /** Reported just after midnight: only the stop is left, with no number of the race. */
    @Test
    fun aStopTakesTheClockAwayAtOnce() {
        val stops = mapOf(
            "a warning sign" to pages.ill(IllnessKind.CARDIAC, next),
            "a warning sign before midnight" to pages.ill(IllnessKind.CARDIAC, race),
            "an answer that cannot be read" to CheckInStep(next, CheckInStep.Act.DAMAGED, stored = "not a check-in")
        )
        for ((why, step) in stops) {
            val c = at("00:15:00", steps = listOf(step))
            assertAfter(c, why)
            assertTrue(read(c).raceWeek(c.entries).state.messages.isNotEmpty(), why)
        }
    }

    @Test
    fun aHoldOfTheNewDayTakesTheClockAwayAtOnce() {
        val holds = mapOf(
            "a fever" to pages.ill(IllnessKind.SYSTEMIC, next),
            "a head cold" to pages.ill(IllnessKind.ABOVE_NECK, next),
            "severe pain" to pages.sore(PainSeverity.SEVERE, next),
            "moderate pain" to pages.sore(PainSeverity.MODERATE, next)
        )
        for ((why, step) in holds) assertAfter(at("00:15:00", steps = listOf(step)), why)
    }

    /** A hold whose last day was race day took the clock away: midnight does not bring it back. */
    @Test
    fun aHoldThatEndedWithRaceDayDoesNotBringTheClockBack() {
        val step = pages.ill(IllnessKind.ABOVE_NECK, race)
        val evening = at("23:59:59", steps = listOf(step), day = race)
        assertEquals(RacePage.Kind.HELD, read(evening).racePage(evening.entries).kind)
        val c = at("00:15:00", steps = listOf(step))
        assertNull(CheckInAnswers.read(pages.days.kept(c.steps).stored).state(next).hold, "the hold is over")
        assertAfter(c, "a cold")
    }

    /** One that was over before the race says nothing. */
    @Test
    fun aHoldBeforeTheRaceDoesNotEndIt() {
        val c = at("00:15:00", steps = listOf(pages.ill(IllnessKind.ABOVE_NECK, pages.around(-10))))
        assertEquals(RaceClockPhase.RUNNING, read(c).clock(c).phase)
    }

    @Test
    fun theRunOfTheRaceEndsItOnceItIsFound() {
        val c = at("00:40:00")
        assertAfter(c, "the whole distance", read(c, withRun(21_100.0)))
        assertEquals(RaceClockPhase.RUNNING, read(c, withRun(5_000.0)).clock(c).phase, "a watch that stopped short")
    }

    /** The clock counts seconds that passed, so a night the clocks change is no hour longer or shorter. */
    @Test
    fun aNightTheClocksChangeChangesNothing() {
        val nights = listOf(
            // The hour from two is skipped, or comes twice; in Beirut it is midnight itself.
            Triple("America/Chicago", LocalDate(2027, 3, 13), -1),
            Triple("America/Chicago", LocalDate(2027, 11, 6), 1),
            Triple("Asia/Beirut", LocalDate(2027, 3, 27), -1)
        )
        for ((id, day, shift) in nights) {
            val zone = TimeZone.of(id)
            val why = "$id, $day"
            val start = day.atTime(22, 30).toInstant(zone)
            val inputs = RacePlanInputs("$day", startedAt = "$start")
            val nextDay = day.plus(1, DateTimeUnit.DAY)

            fun on(now: Instant) = RaceHubs.goesOn(
                "$day",
                "${now.toLocalDateTime(zone).date}",
                inputs,
                finish = null,
                pacing = null,
                nowEpochSec = now.epochSeconds,
                stops = false
            )
            assertTrue(on(start + 2.hours), why)
            assertTrue(on(start + 8.hours), why)
            assertFalse(on(start + 8.hours + 1.seconds), why)
            // Without a target it stops after eight hours: half past six, an hour off by a clock that changed.
            assertEquals(nextDay.atTime(6 - shift, 30), (start + 8.hours).toLocalDateTime(zone), why)
        }
    }

    private fun withRun(metres: Double): AdaptRows = pages.days.rows.copy(
        races = pages.days.rows.races + RaceResultValues(
            activityId = 1,
            date = race,
            startDate = "${race}T22:30:00Z",
            startEpochSec = Instant.parse("${race}T22:30:00Z").epochSeconds,
            name = "Night half",
            sport = "Run",
            distanceM = metres,
            movingTimeSec = 7_200.0,
            elapsedTimeSec = 7_200.0,
            vdot = 40.0,
            score = 1.0,
            isRace = true,
            reasons = "[]",
            detectedAt = "${next}T00:40:00Z"
        )
    )

    private companion object {
        const val TARGET_SEC = 6_300.0
    }
}
