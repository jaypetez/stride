package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.plan.LongRunSwitch

/** #1219: the form's switch for longer long runs over the real repositories. What it says for each reason is in `LongRunSwitchTest`. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LongRunSwitchDataTest {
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

    /** Four weeks of 70 km up to Sunday 2026-11-01, the long run 21 km. */
    private suspend fun TestEnv.readyForLongerLongRuns() {
        clock.instant = PLAN_CREATED_AT
        val sunday = LocalDate.parse("2026-11-01")
        for (week in 0L..3L) {
            for ((back, km) in listOf(5L to 17.5, 3L to 17.5, 2L to 14.0, 0L to 21.0)) {
                val day = sunday.minusDays(week * 7 + back)
                runOn(day.toString(), day.toEpochDay(), km * 1000, speedMps = 3.6)
            }
        }
    }

    private fun marathon(asks: Boolean? = null) = PlanRequest(
        RaceDistance.MARATHON,
        LocalDate.parse("2027-03-07"),
        preferences = PlanPreferences(extraLongRuns = asks)
    )

    /** #1219: the switch knows what the plan would be, and saves nothing to find out. */
    @Test
    fun theSwitchSaysWhatThePlanWouldBe() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        assertFalse(assertNotNull(env.adaptation.longRunSwitch(marathon(), imperial = false)).available, "no runs yet")
        env.readyForLongerLongRuns()
        val off = assertNotNull(env.adaptation.longRunSwitch(marathon(), imperial = false))
        assertTrue(off.available, off.detail)
        assertFalse(off.on, "off until the runner asks")
        assertTrue(assertNotNull(env.adaptation.longRunSwitch(marathon(asks = true), imperial = false)).on)
        assertNull(env.plans.current())
        assertNull(env.adaptation.longRunSwitch(marathon().copy(distance = RaceDistance.HALF), imperial = false))

        val made = assertIs<PlanResult.Created>(env.adaptation.create(marathon(asks = true)))
        assertEquals(true, made.extraLongRuns?.on)
        assertTrue(made.plan.weeks.any { it.extraLongRun == true })
    }

    /** #1219: a deleted plan asks for nothing, so running on other days than it had is no break. */
    @Test
    fun theDaysAfterADeletedPlanAreNoBreak() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.readyForLongerLongRuns()
        val plan = env.buildPlan()
        env.runPlanBefore(plan, "2026-11-09")
        env.at("2026-11-09")
        env.progress.refresh()
        assertTrue(env.plans.deleteForUndo())

        val planned = planSessions(plan).filter { it.session.type != WorkoutType.REST }.map { it.date }.toSet()
        for (week in 0L..2L) {
            val days = (0L..6L).map { LocalDate.parse("2026-11-09").plusDays(week * 7 + it) }
            // The deleted plan had a run on two days in a row on which they rest.
            val off = days.dropLast(1).zipWithNext().first { (a, b) -> a.toString() in planned && b.toString() in planned }.toList()
            for (day in days - off.toSet()) {
                env.runOn(day.toString(), day.toEpochDay(), if (day == days.last()) 21_000.0 else 14_000.0, speedMps = 3.6)
            }
        }
        env.at("2026-11-29")
        val request = marathon(asks = true).copy(raceDate = LocalDate.parse("2027-04-04"))
        val switch = assertNotNull(env.adaptation.longRunSwitch(request, imperial = false))
        assertTrue(switch.on, switch.detail)
        // The switch says nothing of a wait that takes no longer run away, so the plan itself must have none.
        assertNull(assertIs<PlanResult.Created>(env.adaptation.create(request)).plan.longRunsNotUntil)
    }

    /** #1219: a check-in from before the first plan holds the longer long runs back, and the switch does not say why. */
    @Test
    fun theSwitchStaysOffAfterACheckIn() = runTest(UnconfinedTestDispatcher()) {
        val answers: List<suspend (TestEnv) -> Unit> = listOf(
            { it.adaptation.checkIn(CheckInSymptom.SYSTEMIC) },
            { it.adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false)) }
        )
        answers.forEachIndexed { i, answer ->
            val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.newFolder("$i"))
            env.readyForLongerLongRuns()
            answer(env)
            val off = assertNotNull(env.adaptation.longRunSwitch(marathon(asks = true), imperial = false))
            assertFalse(off.available, "$i")
            assertEquals(LongRunSwitch.WAITS, off.detail)
            val made = assertIs<PlanResult.Created>(env.adaptation.create(marathon(asks = true)))
            assertEquals(false, made.extraLongRuns?.on)
            assertTrue(made.plan.weeks.none { it.extraLongRun == true })
        }
    }
}
