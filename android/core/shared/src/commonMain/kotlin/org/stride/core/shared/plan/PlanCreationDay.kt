package org.stride.core.shared.plan

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.DateTimeComponents
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
import org.stride.core.science.model.TrainingPlan

/**
 * Earlier versions stored a plan's `createdAt` in UTC, and the VDOT checkpoints read its first ten characters as the day
 * it was made. A plan made on an evening in America was dated tomorrow, so a race on that day never counted. Such a plan
 * is read with its creation time in [zone].
 *
 * Only ever to an earlier day: that can let a result count, never lose one. East of UTC the stored day is early already.
 */
fun TrainingPlan.datedIn(zone: TimeZone): TrainingPlan {
    val stored = createdAt.takeIf { it.endsWith("Z") }?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return this
    val isEarlier = stored.toLocalDateTime(zone).date < stored.toLocalDateTime(TimeZone.UTC).date
    return if (isEarlier) copy(createdAt = stored.isoIn(zone)) else this
}

/** This instant as ISO text in [zone] ("2026-11-01T18:00:00-08:00"): its first ten characters are the day there. */
internal fun Instant.isoIn(zone: TimeZone): String = format(DateTimeComponents.Formats.ISO_DATE_TIME_OFFSET, zone.offsetAt(this))
