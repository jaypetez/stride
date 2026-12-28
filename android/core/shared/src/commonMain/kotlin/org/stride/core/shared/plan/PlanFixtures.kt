package org.stride.core.shared.plan

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.demo.DemoDataGenerator

/**
 * The plan builder's shared fixtures: the demo season on a pinned day, and one request per kind of plan. Never for the app, as
 * [org.stride.core.shared.race.RaceFixtures].
 */
internal object PlanFixtures {
    /** A Thursday: plans start on Monday 2026-12-14. */
    const val TODAY = "2026-12-10"
    const val CREATED_AT = "2026-12-10T12:00:00Z"
    const val PLAN_ID = "plan-1796904000"

    /** The demo season ending on [today] as the store holds it: each activity on its local day. */
    fun demoRows(today: String = TODAY): List<PlanActivityRow> =
        DemoDataGenerator.generate(LocalDate.parse(today)).activities.map { demo ->
            val a = demo.activity
            val zone = a.timeZone?.let { TimeZone.of(it) } ?: TimeZone.UTC
            PlanActivityRow(
                id = a.id.toString(),
                localDate = Instant.fromEpochSeconds(a.startEpochSec).toLocalDateTime(zone).date.toString(),
                sport = a.sport.name,
                distanceM = a.distanceM,
                durationSec = a.durationSec,
                movingTimeSec = a.movingTimeSec
            )
        }

    fun context(today: String = TODAY): PlanBuildContext =
        PlanBuildContext(today = today, createdAt = CREATED_AT, planId = PLAN_ID, activities = demoRows(today))

    /** Every kind of plan the form makes, named. */
    val requests: List<Pair<String, PlanFormRequest>> = listOf(
        "5K race in 9 weeks" to PlanFormRequest(distance = RaceDistance.FIVE_K, raceDate = "2027-02-14"),
        "10K race with a goal time" to PlanFormRequest(
            distance = RaceDistance.TEN_K,
            raceDate = "2027-03-07",
            goalTimeSec = 2_700.0
        ),
        "half marathon, 4 run days, long run on Saturday" to PlanFormRequest(
            distance = RaceDistance.HALF,
            raceDate = "2027-04-10",
            preferences = PlanPreferences(runDaysPerWeek = 4, longRunDay = 6)
        ),
        "marathon over 24 weeks with a goal time" to PlanFormRequest(
            distance = RaceDistance.MARATHON,
            raceDate = "2027-05-30",
            goalTimeSec = 12_600.0
        ),
        "custom 15 km race" to PlanFormRequest(
            distance = RaceDistance.CUSTOM,
            customDistanceM = 15_000.0,
            raceDate = "2027-03-21"
        ),
        "8-week fitness build" to PlanFormRequest(kind = PlanKind.BUILD, weeks = 8)
    )
}
