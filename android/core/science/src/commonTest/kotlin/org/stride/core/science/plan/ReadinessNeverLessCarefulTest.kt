package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.coach.proposeNextWorkout
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AcwrPoint
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.CoachContext
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RecentActivity
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.SportType
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.wellness.LoadDay
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.RecoveryDay
import org.stride.core.science.wellness.SelfReport
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.readinessV2
import org.stride.core.science.wellness.restingHrTrend

/**
 * Readiness v2 is never less careful than v1 about a raised resting HR: over v1's input range, where v1 eases, v2 eases at
 * least as much. Mirrors packages/core/test/readiness-v2.guardrail.test.ts.
 */
class ReadinessNeverLessCarefulTest {
    private val asOf = "2026-12-10"
    private val profile = AthleteProfile(id = "t", thresholdSpeedMps = 3.33)

    /** 37 days around 50 bpm; the last week [week] above it and the newest reading, [gap] days ago, [latest] above it. */
    private fun heart(spread: Double, latest: Double, week: Double, gap: Int): List<RecoveryDay> = (gap until 37)
        .filter { n -> gap < 2 || n % 3 == 0 || n < 7 }
        .map { n ->
            val over = when {
                n == gap && n < 7 -> latest
                n < 7 -> week
                n % 2 == 1 -> spread
                else -> -spread
            }
            RecoveryDay(DateKeys.addDays(asOf, -n), restingHr = 50 + over)
        }

    /** What else v2 can know: nothing, everything good, everything bad, a cold. */
    private fun inputs(days: List<RecoveryDay>): List<ReadinessV2Input> {
        val measured = days.map { it.copy(hrvMs = 60.0, sleepHours = 8.0) }
        fun loads(recent: Double) = (1..49).map { LoadDay(DateKeys.addDays(asOf, -it), if (it <= 7) 40 * recent else 40.0) }
        return listOf(
            ReadinessV2Input(asOf, days, emptyList()),
            ReadinessV2Input(asOf, measured, loads(1.0), listOf(SelfReport(asOf, 5, 1, 1))),
            ReadinessV2Input(asOf, measured, loads(4.0), listOf(SelfReport(asOf, 1, 5, 5))),
            ReadinessV2Input(asOf, days, loads(0.2), illness = IllnessKind.ABOVE_NECK)
        )
    }

    private fun context(tsb: Double?, flag: AcwrFlag, recent: RecentActivity?) = CoachContext(
        generatedAt = "${asOf}T08:00:00Z",
        today = asOf,
        profile = profile,
        fitness = tsb?.let { PmcPoint(asOf, 50.0, 50 - it, it) },
        acwr = AcwrPoint(asOf, 1.0, 1.0, 1.0, flag),
        recentActivities = listOfNotNull(recent)
    )

    private fun run(daysAgo: Int, km: Double, hardSec: Double) =
        RecentActivity(DateKeys.addDays(asOf, -daysAgo), "Run", SportType.RUN, km, 3000.0, 50.0, LoadMethod.RTSS, hardSec = hardSec)

    private fun assertNoHarder(now: WorkoutSuggestion, old: WorkoutSuggestion, at: String) {
        assertFalse(now.type in QUALITY_TYPES || now.type == WorkoutType.LONG, at)
        assertTrue(old.type != WorkoutType.RECOVERY || now.type == WorkoutType.RECOVERY, at)
        assertTrue((now.targetDurationSec ?: 0.0) <= (old.targetDurationSec ?: 0.0), at)
        assertTrue((now.targetTss ?: 0.0) <= (old.targetTss ?: 0.0), at)
        // v2 reads the threshold back from a pace in whole seconds: 1% for rounding.
        assertTrue((now.targetDistanceM ?: 0.0) <= (old.targetDistanceM ?: 0.0) * 1.01, at)
    }

    /** Every form and workload v1 reads, for one resting-HR history; returns how many low v1 days it met. */
    private fun check(days: List<RecoveryDay>, at: String): Int {
        val trend = restingHrTrend(days.map { WellnessDay(it.date, it.restingHr!!) }, asOf)
        val v2s = inputs(days).map(::readinessV2)
        var low = 0
        for (tsb in listOf(null, 15.0, -9.9, -10.1, -20.1, -24.0, -25.1, -30.1, -45.0)) {
            for (flag in AcwrFlag.entries) {
                val v1 = readiness(trend, tsb, flag)
                if (v1.level != ReadinessLevel.LOW) continue
                low++
                if (trend.flag == RhrFlag.ELEVATED) {
                    // The low level is what the plan rules read to move or ease a session.
                    for (v2 in v2s) assertEquals(ReadinessVerdict.EASE to ReadinessLevel.LOW, v2.verdict to v2.level, at)
                }
                // The suggested workout, load alone included: v1's own path against v2's.
                for (recent in listOf(null, run(1, 8.0, 1200.0), run(4, 18.0, 0.0))) {
                    val plain = context(tsb, flag, recent)
                    val old = enforceNextWorkoutReadiness(proposeNextWorkout(plain.copy(readiness = v1), profile), v1)
                    val suggested = proposeNextWorkout(plain, profile)
                    for (v2 in v2s) assertNoHarder(easeWorkout(suggested, v2), old, "$at tsb $tsb $flag ${v2.rule}")
                }
            }
        }
        return low
    }

    @Test
    fun whereV1EasesV2EasesAtLeastAsMuch() {
        var low = 0
        for (spread in listOf(0.0, 1.0, 2.0, 4.0)) {
            for (latest in listOf(-6.0, 0.0, 2.0, 3.0, 3.1, 4.0, 5.0, 5.1, 8.0, 15.0, 30.0)) {
                for (week in listOf(-3.0, 0.0, 3.0, 3.5, 6.0)) {
                    for (gap in listOf(0, 1, 3, 6, 7)) {
                        low += check(heart(spread, latest, week, gap), "spread $spread latest $latest week $week gap $gap")
                    }
                }
            }
        }
        assertTrue(low > 1000, "the grid reaches the low v1 days, got $low")
    }
}
