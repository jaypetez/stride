package org.stride.core.shared.coach

import org.stride.core.model.Activity
import org.stride.core.model.ActivityDetail
import org.stride.core.model.ActivityMetrics
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DataSource
import org.stride.core.model.FormBand
import org.stride.core.model.Lap
import org.stride.core.model.LoadMethod
import org.stride.core.model.SportType
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.DayReadiness
import org.stride.core.science.plan.DisruptionOptions
import org.stride.core.science.plan.GapOptions
import org.stride.core.science.plan.TodayAdaptationInput
import org.stride.core.science.plan.adaptPlanForToday
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.resolveCurrentVdot

/** The coach-facts fixtures; feature:coach's test `Samples` has the same ones over core:data's TodayInsights. */
object Samples {
    val activity = Activity(
        id = 42,
        name = "Morning Run",
        sport = SportType.RUN,
        startEpochSec = 1_793_520_000, // 2026-11-01T08:00Z
        timeZone = "Europe/London",
        durationSec = 3010.0,
        movingTimeSec = 3000.0,
        distanceM = 10_012.0,
        elevationGainM = 84.0,
        avgHr = 151.4,
        maxHr = 176.0,
        avgSpeedMps = 3.337,
        maxSpeedMps = 4.4,
        avgCadenceSpm = 172.0,
        calories = 690.0,
        source = DataSource.GARMIN
    )

    val metrics = ActivityMetrics(
        activityId = 42,
        load = 68.43,
        loadMethod = LoadMethod.RTSS,
        ngpMps = 3.36,
        intensityFactor = 0.8312,
        trimp = 101.2,
        hrZoneSeconds = listOf(120.0, 1500.0, 1080.0, 300.0, 0.0),
        efficiencyFactor = 1.3219,
        decouplingPct = 3.84,
        vdot = 48.27
    )

    val detail = ActivityDetail(
        activity = activity,
        metrics = metrics,
        laps = List(10) { Lap(42, it, it * 300.0, 300.0, 1000.0, 150.0, 160.0, 3.33, 8.0, 172.0) },
        streams = ActivityStreams(
            activityId = 42,
            timeSec = DoubleArray(3000) { it.toDouble() },
            heartRate = DoubleArray(3000) { 140.0 + it % 20 },
            speedMps = DoubleArray(3000) { 3.3 }
        )
    )

    val today = TrendInputs(
        today = "2026-11-01",
        form = DailyLoadPoint(date = "2026-11-01", load = 68.4, ctl = 52.37, atl = 61.04, tsb = -8.67, acwr = 1.16),
        band = FormBand.NEUTRAL,
        acwr = 1.1634,
        acwrFlag = AcwrFlag.OK,
        thisWeek = WeekTotals(distanceM = 32_400.0, durationSec = 10_800.0, load = 210.5, runs = 4),
        lastWeek = WeekTotals(distanceM = 28_100.0, durationSec = 9_600.0, load = 180.0, runs = 3)
    )

    /** PLAN-066: a 12-week Daniels half-marathon plan at VDOT 45 (the plan-UI fixture of PlanVisualModelTest). */
    val danielsParams = DanielsPlanParams(
        goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-01-31", goalTimeSec = 6_300.0),
        vdot = 45.0,
        recentWeeklyKm = 40.0,
        weeks = 12,
        startDate = "2026-11-09",
        asOf = "2026-11-05T07:00:00Z",
        planId = "coach-facts"
    )

    val danielsPlan = buildDanielsPlan(danielsParams).plan

    /** The resolver's VDOT on [PLAN_TODAY]: a 46.2 profile VDOT set on 1 November. */
    val vdotResolution = resolveCurrentVdot(
        ResolveVdotInput(asOf = PLAN_TODAY, profile = VdotProfileInput(46.2, "2026-11-01"))
    )

    /** Today's view of the fixture plan with [note] and a low-readiness morning when [tired]. */
    fun adapted(note: String? = null, tired: Boolean = false) = adaptPlanForToday(
        TodayAdaptationInput(
            plan = danielsPlan,
            progress = null,
            gap = GapOptions(DisruptionOptions(PLAN_TODAY), AthleteProfile()),
            dailyLoads = emptyList(),
            note = note,
            readiness = if (tired) mapOf(PLAN_TODAY to DayReadiness(ReadinessLevel.LOW, 30)) else emptyMap()
        )
    )
}

/** A Thursday in week 5 (phase II) of [Samples.danielsPlan]: its I-family (H) session. */
const val PLAN_TODAY = "2026-12-10"
