package org.stride.core.data.plan

import java.time.ZoneId
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlannedSession
import org.stride.core.shared.today.raceSessions as sharedRaceSessions
import org.stride.core.shared.today.racesRun as sharedRacesRun

/** A plan's progress as stored and as run (core:shared, shared with iOS since IOS-116). */
typealias PlanDone = org.stride.core.shared.today.PlanDone

internal fun TrainingPlan.raceSessions(): List<PlannedSession> = sharedRaceSessions()

/** This without the races of [plan] that are not run on [today] (core:shared). */
internal fun PlanProgress.racesRun(plan: TrainingPlan, today: String, zone: ZoneId, startedOn: Map<String, String>): PlanProgress =
    sharedRacesRun(plan, today, zone.toKotlinTimeZone(), startedOn)
