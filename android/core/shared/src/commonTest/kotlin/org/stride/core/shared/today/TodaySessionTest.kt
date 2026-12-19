package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.FormBand
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.ReadinessDeferral
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TrainingGap
import org.stride.core.shared.metrics.SyncRecomputeGolden

class TodaySessionTest {
    private fun empty(today: String = "2026-12-10") = TodayRequest(today = today, now = "${today}T12:00:00Z", zone = "UTC")

    @Test
    fun noRunsAndNoFormIsTheEmptyState() {
        val screen = TodaySession(empty(), plan = null).screen(imperial = false)
        assertTrue(screen.isEmpty)
        assertNull(screen.form.tsb)
        assertNull(screen.nextWorkout)
        assertNull(screen.lastRun)
        assertNull(screen.readiness)
        assertNull(screen.wellness)
        assertFalse(screen.hasPlan)
        assertNull(screen.plan)
        assertEquals(TodayWeekRow("0.0", "0.0", "0.0"), screen.week.distance)
        assertEquals(TodayWeekRow("0m", "0m", "0m"), screen.week.time)
        assertEquals(TodayWeekRow("0", "0", "0"), screen.week.runs)
    }

    @Test
    fun formWithoutRunsIsNotEmptyAndHasNoReadinessWithoutRestingHr() {
        val request = empty().copy(
            dailyLoads = listOf(DailyLoadPoint("2026-12-09", 50.0, 40.4, 52.6, -12.2)),
            wellness = listOf(
                DailyWellness(date = "2026-12-09", stressAvg = 30),
                DailyWellness(date = "2026-12-10", sleepSec = 27_000, sleepScore = 81)
            )
        )
        val screen = TodaySession(request, plan = null).screen(imperial = false)
        assertFalse(screen.isEmpty)
        // Yesterday's row carried through today's rest day (#916): CTL 40.4 → 39.45, ATL 52.6 → 45.6, TSB 40.4 − 52.6.
        assertEquals(TodayFormCard("2026-12-10", "−12", "PRODUCTIVE", "39", "46"), screen.form)
        assertNull(screen.readiness)
        // Only the tiles with a value; the sleep score is the caption's number.
        assertEquals(listOf(TodayWellnessTile("sleep", "7h 30m", "81")), screen.wellness?.tiles)
    }

    @Test
    fun formBandsFollowTsb() {
        assertEquals(FormBand.FRESH, formBand(5.0))
        assertEquals(FormBand.NEUTRAL, formBand(4.9))
        assertEquals(FormBand.NEUTRAL, formBand(-10.0))
        assertEquals(FormBand.PRODUCTIVE, formBand(-10.1))
        assertEquals(FormBand.PRODUCTIVE, formBand(-30.0))
        assertEquals(FormBand.OVERREACHING, formBand(-30.1))
    }

    @Test
    fun theDemoSeasonFillsEveryCardAndMilesChangeOnlyUnits() {
        val session = TodayGolden.session()
        val metric = session.screen(imperial = false)
        val imperial = session.screen(imperial = true)
        assertEquals("km", metric.week.distanceUnit)
        assertEquals("mi", imperial.week.distanceUnit)
        assertTrue(metric.lastRun!!.distance.endsWith(" km"))
        assertTrue(imperial.lastRun!!.distance.endsWith(" mi"))
        assertEquals(metric.form, imperial.form)
        assertEquals(metric.plan, imperial.plan)
        assertEquals(SyncRecomputeGolden.TODAY, metric.today)
    }

    @Test
    fun theWeekSplitReadsOnlyTheLastSevenDaysWithStreams() {
        val session = TodayGolden.session()
        val request = TodayGolden.request()
        val since = kotlin.time.Instant.parse(request.now).epochSeconds - 7 * 24 * 3600
        val expected = request.activities.filter { it.startEpochSec >= since && it.hasStreams }.map { it.id }.sorted()
        assertEquals(expected, session.streamIds.sorted())
        assertTrue(expected.isNotEmpty())
    }

    @Test
    fun thePlanCardHidesSessionsWhenHaltedAndPlannedWhenUnchanged() {
        val easy = WorkoutSuggestion(type = WorkoutType.EASY, title = "Easy 8 km", description = "", rationale = "")
        val rest = WorkoutSuggestion(type = WorkoutType.REST, title = "Rest", description = "", rationale = "")
        val tempo = WorkoutSuggestion(type = WorkoutType.TEMPO, title = "Tempo 6 km", description = "", rationale = "")
        fun view(planned: List<WorkoutSuggestion>, today: List<WorkoutSuggestion>?, halted: Boolean, deferred: ReadinessDeferral?) =
            TodayAdaptation(
                date = "2026-12-10",
                planned = planned,
                today = today,
                plan = null,
                gap = TrainingGap(0, GapBand.NONE, null, null, ongoing = false, missedKeys = emptyList()),
                illness = IllnessKind.NONE,
                deferred = deferred,
                deload = false,
                halted = halted,
                reasons = listOf("Why."),
                changes = emptyList(),
                vdot = null,
                predictionWidenPct = 0
            )
        val same = planTodayView(view(listOf(easy, rest), listOf(easy, rest), halted = false, deferred = null))
        assertEquals(listOf("Easy 8 km"), same.sessions)
        assertEquals(emptyList(), same.planned)
        val moved = planTodayView(
            view(listOf(tempo), listOf(easy), halted = false, deferred = ReadinessDeferral("2026-12-10", "2026-12-12", "Tempo 6 km", 1))
        )
        assertEquals(listOf("Easy 8 km"), moved.sessions)
        assertEquals(listOf("Tempo 6 km"), moved.planned)
        assertEquals("2026-12-12", moved.deferredTo)
        val halted = planTodayView(view(listOf(tempo), null, halted = true, deferred = null))
        assertTrue(halted.halted)
        assertEquals(emptyList(), halted.sessions)
        assertEquals(emptyList(), halted.planned)
        assertEquals(listOf("Why."), halted.reasons)
    }
}
