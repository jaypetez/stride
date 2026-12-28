package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.RaceGoal as ProfileGoal
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.shared.today.DayGoldenCases

class PacingViewsTest {
    private val goal = RaceGoal(RaceDistance.TEN_K, date = "2027-01-31", goalTimeSec = 3_000.0)
    private val hills = List(11) { ElevationPoint(it * 1_000.0, if (it < 5) 10.0 + it * 20 else 110.0 - (it - 5) * 20) }

    private fun model(conditions: ExpectedConditions? = null, targetSec: Double = 3_000.0): RaceDayModel {
        val request = RaceDayRequest(goal = goal, targetSec = targetSec, profile = hills, conditions = conditions, imperial = false)
        return assertNotNull((RaceDays.build(request) as? RaceDayOutcome.Ready)?.model)
    }

    @Test
    fun theCourseFillsItsPicture() {
        val shown = assertNotNull(CoursePicture.of(hills, model(), imperial = false))
        assertEquals(listOf(0.0, 1.0), listOf(shown.hills.first().x, shown.hills.last().x))
        assertEquals(listOf(0.0, 1.0), listOf(shown.hills.minOf { it.height }, shown.hills.maxOf { it.height }))
        assertEquals(listOf("10 m", "110 m"), listOf(shown.lowText, shown.highText))
        assertEquals(1.0, shown.pace.last().end)
        // Slower uphill, faster downhill.
        assertTrue(shown.pace.first().height < shown.pace.last().height)
        assertTrue(shown.slowestText != shown.fastestText)
        assertEquals("33 ft", CoursePicture.of(hills, model(), imperial = true)?.lowText)
    }

    @Test
    fun aFlatCourseIsNoMountainAndTooHotHasNoPace() {
        val flat = List(3) { ElevationPoint(it * 5_000.0, 10.0 + it) }
        assertEquals(0.05, assertNotNull(CoursePicture.of(flat, null, imperial = false)).hills.maxOf { it.height })
        val hot = model(ExpectedConditions(36.0, 30.0))
        val shown = assertNotNull(CoursePicture.of(hills, hot, imperial = false))
        assertTrue(shown.pace.isEmpty() && shown.slowestText == null && shown.fastestText == null)
        assertNull(CoursePicture.of(hills.take(1), hot, imperial = false))
        assertNull(PaceBand.of(hot), "nothing to print")
    }

    /** The parts say what the shared text says, and the last row is the target. */
    @Test
    fun theBandIsItsText() {
        val model = model()
        val band = assertNotNull(PaceBand.of(model))
        val lines = listOf(band.title, band.strategyText) + band.rows.map { "${it.label}  ${it.timeText}" }
        assertEquals(model.bandText, lines.joinToString("\n"))
        assertEquals(PaceBand.Row("Finish", model.targetText), band.rows.last())
        assertEquals(PaceBand.Row("1 km", model.splits.first().cumulativeText), band.rows.first())
    }

    /** Every step the page offers can be paced with, so the forecast never leads to a page without its steppers. */
    @Test
    fun theForecastStopsWhereTheEngineDoes() {
        var now = WeatherSteps.FIRST
        while (true) now = WeatherSteps.of(now).warmer ?: break
        assertEquals("60 °C", WeatherSteps.of(now).tempText)
        while (true) now = WeatherSteps.of(now).moreHumid ?: break
        assertEquals(now.tempC, now.dewPointC, "never more humid than the air can hold")
        assertNull(HeatViews.problem(assertNotNull(WeatherSteps.of(now).cooler)), "the dew point comes down with it")
        while (true) now = WeatherSteps.of(now).cooler ?: break
        assertNull(HeatViews.problem(now))
        assertNotNull(WeatherSteps.of(now).warmer)
    }

    private val halfPlan = plan(RaceGoal(RaceDistance.HALF, date = "2027-01-31"))

    private fun plan(goal: RaceGoal): TrainingPlan = DayGoldenCases().plan.copy(goal = goal)

    @Test
    fun onlyAnotherDistanceOnTheSameDayForgets() {
        val tenK = plan(goal)
        assertTrue(RaceDistances.changed(tenK, halfPlan, null))
        assertFalse(RaceDistances.changed(halfPlan, halfPlan, null), "the same race")
        assertFalse(RaceDistances.changed(halfPlan, null, ProfileGoal(21_097.5, "2027-01-31")), "the profile's half is the same race")
        assertTrue(RaceDistances.changed(tenK, null, ProfileGoal(21_097.5, "2027-01-31")))
        assertFalse(RaceDistances.changed(tenK, halfPlan.copy(goal = halfPlan.goal.copy(date = "2027-02-28")), null), "another day")
        assertFalse(RaceDistances.changed(tenK.copy(kind = PlanKind.BUILD), halfPlan, null), "no race")
        assertFalse(RaceDistances.changed(tenK, null, null))
    }
}
