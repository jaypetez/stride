package org.stride.core.shared.plan

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.edited

/** A marathon plan whose rebuild for a race three days later would start with far more than what was run (#1323). */
internal object FirstDaysScene {
    private val vdot = GivenVdot(55.0, VdotSource.RACE)
    private const val START = "2026-03-02"
    const val TODAY = "2026-04-27"
    val race = DateKeys.addDays(START, 14 * 7 - 1)

    /** Six weeks of 65 km before the plan. */
    val history = (1..42).filter { it % 7 !in listOf(0, 3) }
        .map { PlanHistoryRun(DateKeys.addDays(START, -it), (if (it % 7 == 1) 65 * 0.3 else 65 * 0.7 / 4) * 1000, "run") }

    val plan = buildAthletePlan(
        danielsPlanInputs(DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(START, -1), currentVdot = vdot)),
        AthletePlanParams(
            goal = RaceGoal(
                RaceDistance.MARATHON,
                name = "race",
                date = race,
                preferences = PlanPreferences(runDaysPerWeek = 4, longRunDay = 3)
            ),
            startDate = START,
            weeks = 14,
            asOf = START,
            planId = "p"
        )
    ).result.plan

    /** The runs before today, each as planned. */
    val done = planSessions(plan).filter { it.date < TODAY && (it.session.targetDistanceM ?: 0.0) > 0 }

    val request = PlanEditRequest.Goal(date = DateKeys.addDays(race, 3))

    /** The same as an app has it in its database: every run, and what it was matched to. */
    val rows: AdaptRows = run {
        val runs = history.map { it.date to it.distanceM } + done.map { it.date to (it.session.targetDistanceM ?: 0.0) }
        val ids = runs.sortedBy { it.first }.mapIndexed { i, run -> run to i + 1L }
        AdaptRows(
            activities = ids.map { (run, id) -> run(id, run.first, run.second) },
            profile = AppProfile(),
            entries = done.map { d ->
                PlanProgressRow(
                    planId = plan.id,
                    sessionKey = d.key,
                    date = d.date,
                    sessionIndex = d.index,
                    status = "completed",
                    activityId = ids.first { it.first.first == d.date }.second.toString(),
                    actualDistanceM = d.session.targetDistanceM,
                    overridden = false
                )
            },
            // VDOT 55.
            vdotInputs = VdotUserInputs(listOf(VdotTimeTrial("tt", DateKeys.addDays(TODAY, -14), 5_000.0, 1_102.0)))
        )
    }

    val state = AdaptState(context = PlanGuardrailContext())

    /** The move as the iOS app asks for it, without a check-in. */
    fun preview(): PlanEditPreview {
        val now = "${TODAY}T12:00:00Z"
        val inputs = PlanAdapt.inputs(plan, rows.sources(plan, TODAY, TimeZone.UTC), TODAY, now)
        val stored = AdaptPlan(plan, PlanGuardrailContext())
        return checkNotNull(CheckInAnswers().edited(request, TODAY, stored, inputs, imperial = false, nowIso = now)).preview
    }

    private fun run(id: Long, date: String, metres: Double) = Activity(
        id = id,
        name = "Run",
        sport = SportType.RUN,
        startEpochSec = LocalDate.parse(date).toEpochDays() * SECONDS_PER_DAY + SEVEN_AM,
        timeZone = "UTC",
        durationSec = metres / SPEED_MPS,
        movingTimeSec = null,
        distanceM = metres,
        elevationGainM = null,
        avgHr = null,
        maxHr = null,
        avgSpeedMps = SPEED_MPS,
        maxSpeedMps = null,
        avgCadenceSpm = null,
        calories = null,
        source = DataSource.DEMO
    )

    private const val SECONDS_PER_DAY = 86_400L
    private const val SEVEN_AM = 25_200L
    private const val SPEED_MPS = 3.0
}
