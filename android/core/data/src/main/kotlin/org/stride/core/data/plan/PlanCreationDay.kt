package org.stride.core.data.plan

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.stride.core.science.model.TrainingPlan

/**
 * Earlier versions stored a plan's `createdAt` in UTC, and the VDOT checkpoints read its first ten characters as the day
 * it was made. A plan made on an evening in America was dated tomorrow, so a race on that day never counted. Such a plan
 * is read with its creation time in [zone].
 *
 * Only ever to an earlier day: that can let a result count, never lose one. East of UTC the stored day is early already.
 */
internal fun StoredPlan.datedWhereTheRunnerIs(zone: ZoneId): StoredPlan =
    copy(plan = plan.datedIn(zone), previous = previous?.let { it.copy(plan = it.plan.datedIn(zone)) })

private fun TrainingPlan.datedIn(zone: ZoneId): TrainingPlan {
    val stored = createdAt.takeIf { it.endsWith("Z") }?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return this
    val local = stored.atZone(zone)
    val isEarlier = local.toLocalDate() < stored.atOffset(ZoneOffset.UTC).toLocalDate()
    return if (isEarlier) copy(createdAt = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(local)) else this
}
