package org.stride.core.science

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.proposeNextWorkout
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.CoachContext
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.enforceNextWorkoutReadiness
import org.stride.core.science.plan.validateNextWorkout
import org.stride.core.science.util.DateKeys
import org.stride.core.science.wellness.dedupeWellness
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.science.wellness.wellnessWindow

/** RACE-024: resting-HR trend, readiness and the next-workout readiness guardrail (beyond the goldens). */
class ReadinessTest {
    private val asOf = "2026-11-01"
    private val profile = AthleteProfile(id = "t", thresholdSpeedMps = 3.33)

    /** 30 steady baseline days at 50 ± 1, then [recent] for the last days (oldest first, ending on [asOf]). */
    private fun series(recent: List<Double>): List<WellnessDay> {
        val base = (0 until 30).map { i -> WellnessDay(DateKeys.addDays(asOf, -36 + i), if (i % 2 == 0) 49.0 else 51.0) }
        val tail = recent.mapIndexed { i, hr -> WellnessDay(DateKeys.addDays(asOf, i - recent.size + 1), hr) }
        return base + tail
    }

    @Test
    fun elevatedRestingHrMakesReadinessLowAndDowngradesTheSuggestion() {
        val trend = restingHrTrend(series(listOf(50.0, 51.0, 58.0)), asOf)
        assertEquals(RhrFlag.ELEVATED, trend.flag)
        val ready = readiness(trend, tsb = 2.0, acwrFlag = AcwrFlag.OK)
        assertEquals(55, ready.score)
        assertEquals(ReadinessLevel.LOW, ready.level)

        // Fresh with little hard work would otherwise be a threshold session.
        val context = CoachContext(generatedAt = asOf, profile = profile, fitness = PmcPoint(asOf, 40.0, 38.0, 2.0))
        assertEquals(WorkoutType.THRESHOLD, proposeNextWorkout(context, profile).type)
        val next = proposeNextWorkout(context.copy(readiness = ready), profile)
        assertEquals(WorkoutType.EASY, next.type)
        assertEquals(2400.0, next.targetDurationSec)
        assertTrue(next.rationale.startsWith("Your readiness is low (55/100)"))
    }

    @Test
    fun notEnoughReadingsIsNeutralAndNeverDowngrades() {
        val trend = restingHrTrend(listOf(WellnessDay(asOf, 70.0)), asOf)
        val ready = readiness(trend, tsb = 2.0)
        assertEquals(50, ready.score)
        assertEquals(ReadinessLevel.UNKNOWN, ready.level)
        assertTrue(ready.insufficientData)
        val context = CoachContext(generatedAt = asOf, profile = profile, fitness = PmcPoint(asOf, 40.0, 38.0, 2.0), readiness = ready)
        assertEquals(WorkoutType.THRESHOLD, proposeNextWorkout(context, profile).type)
    }

    @Test
    fun guardrailSwapsEveryHardOrLongSessionForAnEasyRunWhenReadinessIsLow() {
        val low = readiness(restingHrTrend(series(listOf(58.0)), asOf))
        val high = readiness(restingHrTrend(series(listOf(50.0)), asOf), tsb = 0.0)
        assertEquals(ReadinessLevel.LOW, low.level)
        assertEquals(ReadinessLevel.HIGH, high.level)
        for (type in WorkoutType.entries.filter { it != WorkoutType.REST }) {
            val session = makeSession(type, 50.0, 3.33, date = asOf)
            val blocked = type in QUALITY_TYPES || type == WorkoutType.LONG
            assertEquals(blocked, validateNextWorkout(session, low).isNotEmpty(), "$type with low readiness")
            assertTrue(validateNextWorkout(session, high).isEmpty(), "$type with high readiness")
            assertSame(session, enforceNextWorkoutReadiness(session, high))
            val enforced = enforceNextWorkoutReadiness(session, low)
            if (blocked) {
                assertEquals(WorkoutType.EASY, enforced.type)
                assertEquals(2400.0, enforced.targetDurationSec)
                assertEquals(asOf, enforced.date)
                // The easy pace comes from the athlete's own threshold, recovered from the swapped session.
                val easyPace = makeSession(WorkoutType.EASY, 40.0, 3.33).targetPaceSecPerKm!!
                assertEquals(easyPace, enforced.targetPaceSecPerKm!!, 2.0)
                assertTrue(validateNextWorkout(enforced, low).isEmpty())
            } else {
                assertSame(session, enforced)
            }
        }
    }

    @Test
    fun windowAndDedupeKeepOneReadingPerDayInsideTheLast37Days() {
        val days = listOf(
            WellnessDay(DateKeys.addDays(asOf, -40), 60.0),
            WellnessDay(DateKeys.addDays(asOf, -36), 50.0),
            WellnessDay("${asOf}T06:00:00Z", 52.0),
            WellnessDay(asOf, 53.0),
            WellnessDay(DateKeys.addDays(asOf, 1), 55.0)
        )
        val window = wellnessWindow(days, asOf)
        assertEquals(listOf(DateKeys.addDays(asOf, -36), asOf), window.map { it.date })
        assertEquals(53.0, window.last().restingHr)
        assertEquals(4, dedupeWellness(days).size)
        assertFalse(window.any { it.date > asOf })
    }
}
