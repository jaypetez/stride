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
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RecentActivity
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.SportType
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.wellness.LoadDay
import org.stride.core.science.wellness.ReadinessForm
import org.stride.core.science.wellness.ReadinessRule
import org.stride.core.science.wellness.ReadinessSignalStatus
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.RecoveryDay
import org.stride.core.science.wellness.SelfReport
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.readinessV2
import org.stride.core.science.wellness.restingHrTrend

/**
 * Readiness v2 is never less careful than v1: over v1's input range, where v1 eases, v2 eases at least as much.
 * Mirrors packages/core/test/readiness-v2.guardrail.test.ts.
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

    /** Every form and workload v1 reads, for one resting-HR history; returns the low v1 days: raised resting HR, load alone. */
    private fun check(days: List<RecoveryDay>, at: String): Pair<Int, Int> {
        val trend = restingHrTrend(days.map { WellnessDay(it.date, it.restingHr!!) }, asOf)
        val known = inputs(days)
        var raised = 0
        var byLoad = 0
        for (tsb in listOf(null, 15.0, -9.9, -10.1, -20.0, -20.1, -24.0, -25.1, -30.0, -30.1, -45.0)) {
            for (flag in AcwrFlag.entries) {
                val v1 = readiness(trend, tsb, flag)
                if (v1.level != ReadinessLevel.LOW) continue
                if (trend.flag == RhrFlag.ELEVATED) raised++ else byLoad++
                for (input in known) {
                    val v2 = readinessV2(input.copy(form = ReadinessForm(tsb, flag)))
                    // The low level is what the plan rules read to move or ease a session.
                    assertEquals(ReadinessVerdict.EASE to ReadinessLevel.LOW, v2.verdict to v2.level, "$at tsb $tsb $flag")
                    checkSuggestions(v1, v2, tsb, flag, "$at tsb $tsb $flag ${v2.rule}")
                }
            }
        }
        return raised to byLoad
    }

    /** The suggested workout: v1's own path against v2's. */
    private fun checkSuggestions(v1: Readiness, v2: ReadinessV2, tsb: Double?, flag: AcwrFlag, at: String) {
        for (recent in listOf(null, run(1, 8.0, 1200.0), run(4, 18.0, 0.0))) {
            val old = enforceNextWorkoutReadiness(proposeNextWorkout(context(tsb, flag, recent).copy(readiness = v1), profile), v1)
            // The app's v2 suggestion takes its load ratio from runs alone: worst case, that one is low.
            for (running in listOf(flag, AcwrFlag.LOW)) {
                assertNoHarder(easeWorkout(proposeNextWorkout(context(tsb, running, recent), profile), v2), old, at)
            }
        }
    }

    @Test
    fun whereV1EasesV2EasesAtLeastAsMuch() {
        var raised = 0
        var byLoad = 0
        for (spread in listOf(0.0, 1.0, 4.0)) {
            for (latest in listOf(-6.0, 0.0, 3.0, 3.1, 5.0, 5.1, 15.0)) {
                for (week in listOf(0.0, 3.5, 6.0)) {
                    for (gap in listOf(0, 1, 6, 7)) {
                        val (r, l) = check(heart(spread, latest, week, gap), "spread $spread latest $latest week $week gap $gap")
                        raised += r
                        byLoad += l
                    }
                }
            }
        }
        assertTrue(raised > 1000 && byLoad > 100, "the grid reaches both kinds of low v1 day, got $raised and $byLoad")
    }

    /** Anything that asks for care wins over a missing reading from today; only the all-clear needs one. */
    @Test
    fun aMissingReadingFromTodayOnlyTakesTheAllClearAway() {
        val rules = HashSet<ReadinessRule>()
        for (latest in listOf(-6.0, 0.0, 3.1, 15.0)) {
            for (gap in listOf(0, 1, 6, 7)) {
                val known = inputs(heart(1.0, latest, 0.0, gap))
                for (form in listOf(null, ReadinessForm(5.0, AcwrFlag.OK), ReadinessForm(-45.0, AcwrFlag.VERY_HIGH))) {
                    for (input in known) rules += checkToday(input.copy(form = form), gap, "latest $latest gap $gap $form")
                }
            }
        }
        assertTrue(rules.containsAll(listOf(ReadinessRule.NO_READING_TODAY, ReadinessRule.ALL_NORMAL)), "$rules")
    }

    private fun checkToday(input: ReadinessV2Input, gap: Int, at: String): ReadinessRule {
        val r = readinessV2(input)
        val care = r.strained > 0 || r.backOff || input.illness != IllnessKind.NONE
        assertEquals(care, r.verdict == ReadinessVerdict.EASE || r.verdict == ReadinessVerdict.WATCH, at)
        val body = r.signals.take(3).any { it.status != ReadinessSignalStatus.NO_DATA }
        if (gap > 0 && body) assertTrue(r.verdict != ReadinessVerdict.READY, at)
        if (r.rule == ReadinessRule.NO_READING_TODAY) assertTrue(gap > 0 && body, at)
        return r.rule
    }
}
