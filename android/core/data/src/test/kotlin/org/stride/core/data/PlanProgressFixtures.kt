package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.planSessions

/** Before every test plan: plans start the Monday after this (a Sunday). */
val PLAN_CREATED_AT: Instant = Instant.parse("2026-11-01T07:00:00Z")

/** Monday of the plan's second week, 07:00: week 1 is over. */
val AFTER_WEEK_ONE: Instant = Instant.parse("2026-11-09T07:00:00Z")

/**
 * One Garmin run per matchable session of [plan] dated before [before], at the session's planned distance and
 * duration, 07:00 UTC on its day. Ids start at 5000.
 */
fun planRuns(plan: TrainingPlan, before: LocalDate): List<Activity> = planSessions(plan)
    .filter { LocalDate.parse(it.date) < before }
    .mapIndexed { i, s ->
        val distance = s.session.targetDistanceM ?: DEFAULT_DISTANCE_M
        val duration = s.session.targetDurationSec ?: DEFAULT_DURATION_SEC
        Activity(
            id = 5000L + i,
            name = "Run ${s.key}",
            sport = SportType.RUN,
            startEpochSec = LocalDate.parse(s.date).atTime(7, 0).toEpochSecond(ZoneOffset.UTC),
            timeZone = "UTC",
            durationSec = duration,
            movingTimeSec = duration,
            distanceM = distance,
            elevationGainM = 10.0,
            avgHr = null,
            maxHr = null,
            avgSpeedMps = distance / duration,
            maxSpeedMps = distance / duration * 1.2,
            avgCadenceSpm = 170.0,
            calories = 400.0,
            source = DataSource.GARMIN
        )
    }

private const val DEFAULT_DISTANCE_M = 8000.0
private const val DEFAULT_DURATION_SEC = 2700.0
