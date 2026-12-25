package org.stride.core.shared.readiness

import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.DayReadiness
import org.stride.core.science.util.DateKeys
import org.stride.core.science.wellness.LoadDay
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.RecoveryDay
import org.stride.core.science.wellness.SelfReport
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.plan.AdaptLoadRow

/** The stored rows readiness v2 reads. [loads] is TOTAL load, every sport. */
class RecoverySources(val days: List<RecoveryDay>, val loads: List<LoadDay>, val selfReports: List<SelfReport>) {
    /** The engine's input as of [asOf]. */
    fun input(asOf: String, illness: IllnessKind = IllnessKind.NONE) = ReadinessV2Input(asOf, days, loads, selfReports, illness)
}

/**
 * Readiness v2 from the app's rows. [byDate] is the one place that decides which readiness the plan rules read: Android
 * passes it as `AdaptSources.readiness`; iOS passes nothing and keeps v1.
 */
object RecoveryReadiness {
    /** Days of rows needed: a week of verdicts, each with a 7-day week and 6 earlier weeks of load. */
    const val LOOKBACK_DAYS = 60

    /** The plan rules count low days over a week. */
    private const val PLAN_DAYS = 7

    fun sources(wellness: List<DailyWellness>, loads: List<AdaptLoadRow>, selfReports: List<SelfReport>) = RecoverySources(
        days = wellness.map(::recoveryDay),
        loads = loads.map { LoadDay(it.date, it.load) },
        selfReports = selfReports
    )

    fun recoveryDay(w: DailyWellness) = RecoveryDay(
        date = w.date,
        restingHr = w.restingHr?.toDouble(),
        hrvMs = w.hrvLastNightMs,
        sleepHours = w.sleepSec?.let { it / SECONDS_PER_HOUR }
    )

    fun day(sources: RecoverySources, asOf: String): ReadinessV2 = readinessV2(sources.input(asOf))

    /**
     * The plan rules' readiness for the 7 days ending [asOf], each judged on what was known that day. A day Stride
     * cannot judge has no entry, so it never changes the plan.
     */
    fun byDate(sources: RecoverySources, asOf: String): Map<String, DayReadiness?> {
        val end = DateKeys.toDateKey(asOf)
        return (PLAN_DAYS - 1 downTo 0).map { day(sources, DateKeys.addDays(end, -it)) }
            .filter { it.verdict != ReadinessVerdict.UNKNOWN }
            .associate { it.asOf to DayReadiness(it.level) }
    }

    private const val SECONDS_PER_HOUR = 3600.0
}
