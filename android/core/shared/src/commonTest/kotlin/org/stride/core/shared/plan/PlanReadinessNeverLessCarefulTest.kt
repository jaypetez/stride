package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.stride.core.model.DailyWellness
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.util.DateKeys
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.readiness.RecoveryReadiness

/**
 * Planned sessions as the apps adapt them: wherever readiness v1 (iOS) moves, eases or stops one, readiness v2 (Android)
 * does at least as much. Every day of the plan's first three weeks meets every resting-HR state, form and load ratio.
 */
class PlanReadinessNeverLessCarefulTest {
    private val built = assertIs<PlanBuildOutcome.Built>(
        PlanBuilder.build(PlanFixtures.requests.toMap().getValue("10K race with a goal time"), PlanFixtures.context())
    )
    private val stored = AdaptPlan(built.plan, built.context)

    /** The resting HR of the last days, newest first; 48 to 49 bpm before them. */
    private val hearts = mapOf(
        "normal" to emptyList(),
        "raised today" to listOf(64),
        "raised for 3 days" to listOf(64, 64, 64),
        "raised for 6 days" to listOf(60, 60, 60, 60, 60, 60)
    )

    /** Total load: [recent] on each of the last 7 days after two steady months of 40, with [tsb] stored for every day. */
    private fun loads(today: String, recent: Double, tsb: Double) = (60 downTo 0).map {
        AdaptLoadRow(DateKeys.addDays(today, -it), if (it < 7) recent else 40.0, 50.0, 50.0 - tsb, tsb)
    }

    private fun view(
        today: String,
        heart: List<Int>,
        rows: List<AdaptLoadRow>,
        note: String?,
        reports: List<SelfReport>,
        v2: Boolean
    ): TodayAdaptation {
        val wellness = (0..45).map { DailyWellness(DateKeys.addDays(today, -it), restingHr = heart.getOrNull(it) ?: (48 + it % 2)) }
        val sources = AdaptSources(
            profile = AthleteProfile(id = "t", thresholdSpeedMps = 3.6),
            activities = emptyList(),
            progress = null,
            races = emptyList(),
            wellness = wellness.map { WellnessDay(it.date, it.restingHr!!.toDouble()) },
            dailyLoads = rows,
            readiness = if (v2) RecoveryReadiness.byDate(RecoveryReadiness.sources(wellness, rows, reports), today) else null
        )
        val now = "${today}T07:00:00Z"
        return PlanAdapt.view(stored, PlanAdapt.inputs(stored.plan, sources, today, now), note, today, now)
    }

    private fun TodayAdaptation.hard() = today.orEmpty().count { isPlannedQuality(it) || it.type == WorkoutType.LONG }

    private fun TodayAdaptation.seconds() = today.orEmpty().sumOf { it.targetDurationSec ?: 0.0 }

    private fun assertAtLeastAsCareful(v1: TodayAdaptation, v2: TodayAdaptation, at: String) {
        assertEquals(v1.halted, v2.halted, at)
        assertTrue(!v1.deload || v2.deload, "$at: v1 deloads the week")
        assertTrue(v1.deferred == null || v2.deferred != null || v2.deload, "$at: v1 defers")
        assertTrue(v2.hard() <= v1.hard(), "$at: harder today")
        // Whole-second rounding can differ after a deload.
        assertTrue(v2.seconds() <= v1.seconds() + 5, "$at: longer today, ${v2.seconds()} against ${v1.seconds()}")
    }

    @Test
    fun aPlannedSessionIsEasedAtLeastAsMuchAsByV1() {
        var loadAlone = 0
        for (day in 0..20) {
            val today = DateKeys.addDays(built.plan.startDate, day)
            for ((heart, bpm) in hearts) {
                for (recent in listOf(40.0, 70.0, 160.0)) {
                    for (tsb in listOf(5.0, -20.0, -20.1, -30.0, -30.1)) {
                        val rows = loads(today, recent, tsb)
                        for (note in listOf(null, "head cold")) {
                            val at = "$today, resting HR $heart, load $recent, TSB $tsb, note $note"
                            val v1 = view(today, bpm, rows, note, emptyList(), v2 = false)
                            if (bpm.isEmpty() && v1.deferred != null) loadAlone++
                            assertAtLeastAsCareful(v1, view(today, bpm, rows, note, emptyList(), v2 = true), at)
                            val well = listOf(SelfReport(today, 5, 1, 1))
                            assertAtLeastAsCareful(v1, view(today, bpm, rows, note, well, v2 = true), "$at, feeling well")
                        }
                    }
                }
            }
        }
        assertTrue(loadAlone > 0, "v1 defers on form and load ratio with a normal resting HR, and so does v2")
    }
}
