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
import org.stride.core.shared.plan.PlanAdapt

/** The stored rows readiness v2 reads. [rows] is the whole TOTAL load series, every sport, sorted by date. */
class RecoverySources(val days: List<RecoveryDay>, private val rows: List<AdaptLoadRow>, val selfReports: List<SelfReport>) {
    private val loads = rows.map { LoadDay(it.date, it.load) }

    /** The engine's input as of [asOf]. [withForm]: with that day's form and load ratio, as readiness v1 reads them. */
    fun input(asOf: String, illness: IllnessKind = IllnessKind.NONE, withForm: Boolean = true) = ReadinessV2Input(
        asOf = asOf,
        days = days,
        loads = loads,
        selfReports = selfReports,
        illness = illness,
        form = if (withForm) PlanAdapt.readinessForm(rows, DateKeys.toDateKey(asOf)) else null
    )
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
        rows = loads,
        selfReports = selfReports
    )

    fun recoveryDay(w: DailyWellness) = RecoveryDay(
        date = w.date,
        restingHr = w.restingHr?.toDouble(),
        hrvMs = w.hrvLastNightMs,
        sleepHours = w.sleepSec?.let { it / SECONDS_PER_HOUR }
    )

    fun day(sources: RecoverySources, asOf: String, withForm: Boolean = true): ReadinessV2 =
        readinessV2(sources.input(asOf, withForm = withForm))

    /**
     * The plan rules' readiness for the 7 days ending [asOf], each judged on what was known that day. A day Stride
     * cannot judge has no entry, so it never changes the plan. Form and load ratio count for [asOf] only, as in
     * [PlanAdapt.readinessByDate]: a past day's stored form already holds the run of that day.
     */
    fun byDate(sources: RecoverySources, asOf: String): Map<String, DayReadiness?> {
        val end = DateKeys.toDateKey(asOf)
        return (PLAN_DAYS - 1 downTo 0).map { day(sources, DateKeys.addDays(end, -it), withForm = it == 0) }
            .filter { it.verdict != ReadinessVerdict.UNKNOWN }
            .associate { it.asOf to DayReadiness(it.level) }
    }

    private const val SECONDS_PER_HOUR = 3600.0
}
