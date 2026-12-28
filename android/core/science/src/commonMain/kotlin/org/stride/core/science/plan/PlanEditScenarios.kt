package org.stride.core.science.plan

import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/*
 * The scenes of plan-edit.json and plan-edit-races.json (scripts/science-golden.mts: planEditFile), for the golden tests
 * here and the replay on iOS: plans of DisruptionScenarios.kt lived up to asOf, with edits saved. Never for the app.
 */

/** A plan lived to a day, and what its edits are worked out with. */
class EditScene(val plan: TrainingPlan, val progress: PlanProgress, val opts: PlanEditOptions) {
    /** The scene with [edits] saved one after the other. */
    fun saving(edits: List<PlanEditRequest>): EditScene = EditScene(edits.fold(plan, ::saved), progress, opts)

    /** The scene with the days a check-in holds from now on. */
    fun holding(held: List<HeldDays>): EditScene = EditScene(plan, progress, opts.copy(held = held))

    /** The plan after edits, and re-plans for a null step. */
    fun replaying(steps: List<PlanEditRequest?>): TrainingPlan =
        steps.fold(plan) { p, step -> if (step == null) replanned(p) else saved(p, step) }

    fun replanned(p: TrainingPlan = plan): TrainingPlan =
        replan(p, progress, ReplanOptions(opts.asOf, opts.profile, opts.runs, currentVdot = opts.currentVdot)).plan

    /** The title and text of every session on [date], shortened to [minutes] in a plan in miles (#1209). */
    fun shortenedInMiles(date: String, minutes: Double): List<List<String>> {
        val inMiles = plan.copy(goal = plan.goal.copy(preferences = PlanPreferences(units = "mi")))
        val next = saved(inMiles, PlanEditRequest.Shorten(date, minutes))
        return next.weeks.flatMap { it.days }.first { it.date == date }.sessions.map { listOf(it.title, it.description) }
    }

    /** The scene a day later than [report], given and saved. */
    fun afterPain(report: PainReport): EditScene {
        val before = opts.copy(asOf = DateKeys.addDays(opts.asOf, -1))
        return EditScene(checkNotNull(painCheckIn(plan, progress, report, before).plan), progress, opts)
    }

    /** The findings [edited] may keep, as the goldens list them; null when it may not be saved. */
    fun accepted(edited: TrainingPlan): List<AcceptedFinding>? =
        acceptedFindings(edited, progress, opts.asOf, guardCtx(opts.disruption, opts.asOf), plan)

    private fun saved(p: TrainingPlan, edit: PlanEditRequest): TrainingPlan = checkNotNull(editPlan(p, progress, edit, opts).plan)
}

private fun sceneOf(plan: TrainingPlan, km: Double, vdot: Double, asOf: String, missed: Int = 0): EditScene {
    val lived = disruptionLived(plan, km, asOf, missed)
    val opts = PlanEditOptions(asOf, AthleteProfile(), lived.runs, GivenVdot(vdot, VdotSource.RACE))
    return EditScene(plan, lived.progress, opts)
}

/** The hand-built plan ([kind] "hand") or the 12-week Daniels 10k, lived to [asOf]. */
fun editScene(kind: String, asOf: String): EditScene {
    val plan = if (kind == "hand") disruptionHandPlan(listOf("RQEQERL", "RQEQERL", "RQEQERL", "REEEERX")) else disruptionDanielsPlan()
    return sceneOf(plan, km = 50.0, vdot = 50.0, asOf = asOf)
}

/** The preferences of a runner who asks for longer long runs (#1219); null keeps the usual days. */
fun longerLongRuns(runDaysPerWeek: Int?, longRunDay: Int?): PlanPreferences {
    val usual = PlanPreferences(extraLongRuns = true)
    return usual.copy(
        runDaysPerWeek = runDaysPerWeek ?: usual.runDaysPerWeek,
        longRunDay = longRunDay ?: usual.longRunDay
    )
}

/**
 * A plan of [weeks] for a race over [distance], named [name], built from [km] a week and lived to [asOf] without the last
 * [missed] days.
 */
@Suppress("LongParameterList") // the fixture's inputs, passed explicitly
fun raceScene(
    distance: RaceDistance,
    name: String,
    km: Double,
    vdot: Double,
    weeks: Int,
    asOf: String,
    preferences: PlanPreferences? = null,
    missed: Int = 0
): EditScene {
    val start = disruptionLived(disruptionHandPlan(listOf("RQEEERL")), km, D_START, 0).runs
    val inputs = danielsPlanInputs(
        DanielsPlanInputsParams(
            AthleteProfile(),
            start,
            asOf = DateKeys.addDays(D_START, -1),
            currentVdot = GivenVdot(vdot, VdotSource.RACE)
        )
    )
    val params = AthletePlanParams(
        goal = RaceGoal(distance, name = name, date = DateKeys.addDays(D_START, weeks * 7 - 1), preferences = preferences),
        startDate = D_START,
        weeks = weeks,
        asOf = D_START,
        planId = "p"
    )
    return sceneOf(buildAthletePlan(inputs, params).result.plan, km, vdot, asOf, missed)
}
