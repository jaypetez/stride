package org.stride.core.data.readiness

import java.time.LocalDate
import java.time.ZoneId
import org.stride.core.data.metrics.toScience
import org.stride.core.data.repository.toModel
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.DailyLoadEntity
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.localDate
import org.stride.core.database.toModel
import org.stride.core.model.LoadMethod
import org.stride.core.science.model.LoadMethod as ScienceLoadMethod
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.plan.AdaptLoadRow
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.readiness.RecoverySources

/*
 * The Room rows readiness v2 and the two load series read, in one place, so the Today suggestion, the plan adaptation
 * and the readiness screen can never judge different data.
 */

internal fun DailyLoadEntity.toAdaptRow() = AdaptLoadRow(date, load, ctl, atl, tsb)

internal fun SelfReportEntity.toScience() = SelfReport(date, energy, soreness, stress)

/** Everything readiness v2 needs as of [today]. */
internal suspend fun StrideDatabase.recoverySources(today: LocalDate): RecoverySources {
    val from = today.minusDays(RecoveryReadiness.LOOKBACK_DAYS.toLong()).toString()
    val to = today.toString()
    return RecoveryReadiness.sources(
        wellness = wellnessDao().between(from, to).map { it.toModel() },
        loads = metricsDao().allDailyLoads().filter { it.date in from..to }.map { it.toAdaptRow() },
        selfReports = selfReportDao().between(from, to).map { it.toScience() }
    )
}

/** Every stored activity's load with its sport, oldest first: what total and running load are split from. */
internal suspend fun StrideDatabase.sportLoads(zone: ZoneId): List<SportLoad> {
    val metrics = metricsDao().allActivityMetrics().associateBy { it.activityId }
    return activityDao().allChronological().mapNotNull { entity ->
        val m = metrics[entity.id]?.toModel() ?: return@mapNotNull null
        val activity = entity.toModel()
        SportLoad(
            id = activity.id.toString(),
            date = activity.localDate(zone),
            sportType = activity.sport.toScience(),
            tss = m.load,
            durationSec = activity.movingTimeSec ?: activity.durationSec,
            distanceM = activity.distanceM,
            method = when (m.loadMethod) {
                LoadMethod.RTSS -> ScienceLoadMethod.RTSS
                LoadMethod.TRIMP -> ScienceLoadMethod.TRIMP
                LoadMethod.DURATION -> ScienceLoadMethod.DURATION
            }
        )
    }
}
