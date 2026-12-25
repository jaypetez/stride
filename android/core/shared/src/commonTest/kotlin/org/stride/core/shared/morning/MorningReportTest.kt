package org.stride.core.shared.morning

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.stride.core.model.DailyWellness
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayPlan
import org.stride.core.shared.today.TodayRequest
import org.stride.core.shared.today.TodaySession
import org.stride.core.shared.today.TodayVolume

class MorningReportTest {
    private val none = TodayVolume(0.0, 0.0, 0.0, 0)
    private val easy = WorkoutSuggestion(type = WorkoutType.EASY, title = "Easy run (45 min)", description = "", rationale = "")

    private fun data(
        readiness: Readiness? = Readiness(82, ReadinessLevel.HIGH, listOf("Resting HR is normal."), insufficientData = false),
        next: WorkoutSuggestion? = easy,
        plan: TodayPlan? = null
    ) = TodayData(
        today = "2026-12-10",
        isEmpty = false,
        form = null,
        band = null,
        acwr = null,
        acwrFlag = null,
        lastRun = null,
        thisWeek = none,
        lastWeek = none,
        wellness = null,
        nextWorkout = next,
        readiness = readiness,
        hasPlan = plan != null,
        plan = plan
    )

    private fun plan(sessions: List<String>, halted: Boolean = false) =
        TodayPlan("2026-12-10", sessions, emptyList(), null, null, emptyList(), halted)

    private val lastNight = DailyWellness(date = "2026-12-10", sleepSec = 7 * 3600 + 12 * 60, sleepScore = 80)

    @Test
    fun sleepAndTheSuggestedWorkout() {
        val report = morningReport(data(), listOf(lastNight), imperial = false)
        assertEquals(MorningReport("2026-12-10", true, "Readiness 82 · High", "7h 12m sleep. Today: Easy run (45 min)."), report)
    }

    @Test
    fun onlyTheNightEndingOnTheDateCounts() {
        val yesterday = DailyWellness(date = "2026-12-09", sleepSec = 8 * 3600)
        val restingHrOnly = DailyWellness(date = "2026-12-10", restingHr = 48)
        val zero = DailyWellness(date = "2026-12-10", sleepSec = 0)
        for (rows in listOf(emptyList(), listOf(yesterday), listOf(yesterday, restingHrOnly), listOf(zero))) {
            val report = morningReport(data(), rows, imperial = false)
            assertFalse(report.sleepArrived, "$rows")
            assertEquals("Last night's sleep isn't in yet. Today: Easy run (45 min).", report.body)
        }
    }

    @Test
    fun thePlanWinsOverTheSuggestion() {
        val report = morningReport(data(plan = plan(listOf("Tempo 6 km", "Strides"))), listOf(lastNight), imperial = true)
        assertEquals("7h 12m sleep. Today: Tempo 6 km + Strides.", report.body)
        assertTrue(report.planSession)
        assertFalse(report.halted)
    }

    @Test
    fun restDays() {
        assertEquals("7h 12m sleep. Today: rest day.", morningReport(data(plan = plan(emptyList())), listOf(lastNight), false).body)
        assertFalse(morningReport(data(plan = plan(emptyList())), listOf(lastNight), false).planSession)
        val rest = WorkoutSuggestion(type = WorkoutType.REST, title = "Rest day", description = "", rationale = "")
        assertEquals("7h 12m sleep. Today: rest day.", morningReport(data(next = rest), listOf(lastNight), false).body)
    }

    @Test
    fun haltedCoachingSaysSo() {
        val report = morningReport(data(plan = plan(emptyList(), halted = true)), listOf(lastNight), false)
        assertEquals("7h 12m sleep. Coaching is paused today. Open Stride to see why.", report.body)
        assertTrue(report.halted)
        assertFalse(report.planSession)
    }

    @Test
    fun missingReadinessAndWorkoutDegrade() {
        val unknown = Readiness(50, ReadinessLevel.UNKNOWN, emptyList(), insufficientData = true)
        assertEquals(GENERIC_TITLE, morningReport(data(readiness = null), listOf(lastNight), false).title)
        assertEquals(GENERIC_TITLE, morningReport(data(readiness = unknown), listOf(lastNight), false).title)
        val low = Readiness(31, ReadinessLevel.LOW, emptyList(), insufficientData = false)
        assertEquals("Readiness 31 · Low", morningReport(data(readiness = low), listOf(lastNight), false).title)
        assertEquals("7h 12m sleep.", morningReport(data(next = null), listOf(lastNight), false).body)
        val nothingKnown = readinessV2(ReadinessV2Input("2026-12-10", emptyList(), emptyList()))
        val v2 = data(readiness = null).copy(recovery = nothingKnown)
        assertEquals(GENERIC_TITLE, morningReport(v2, listOf(lastNight), false).title)
        val ease = v2.copy(recovery = nothingKnown.copy(level = ReadinessLevel.LOW))
        assertEquals("Readiness · Low", morningReport(ease, listOf(lastNight), false).title)
    }

    @Test
    fun anEmptyDatabaseHasNoSleepAndNoSession() {
        val session = TodaySession(TodayRequest(today = "2026-12-10", now = "2026-12-10T05:00:00Z", zone = "UTC"), plan = null)
        val report = session.morningReport(imperial = false)
        assertEquals(MorningReport("2026-12-10", false, GENERIC_TITLE, "Last night's sleep isn't in yet."), report)
        val withSleep = TodaySession(
            TodayRequest(wellness = listOf(lastNight), today = "2026-12-10", now = "2026-12-10T05:00:00Z", zone = "UTC"),
            plan = null
        )
        assertTrue(withSleep.morningReport(imperial = false).sleepArrived)
    }
}
