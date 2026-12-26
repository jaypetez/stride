package org.stride.core.data.plan

import java.time.ZoneId
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.shared.plan.datedIn

/** This plan, and the one an undo brings back, dated on the day they were made in [zone] (core:shared [datedIn]). */
internal fun StoredPlan.datedWhereTheRunnerIs(zone: ZoneId): StoredPlan {
    val here = zone.toKotlinTimeZone()
    return copy(plan = plan.datedIn(here), previous = previous?.let { it.copy(plan = it.plan.datedIn(here)) })
}
