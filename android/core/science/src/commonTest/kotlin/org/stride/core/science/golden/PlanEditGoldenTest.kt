package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.D_START
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PlanEditOptions
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.ReplanOptions
import org.stride.core.science.plan.acceptedFindings
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.disruptionDanielsPlan
import org.stride.core.science.plan.disruptionHandPlan
import org.stride.core.science.plan.disruptionLived
import org.stride.core.science.plan.editPlan
import org.stride.core.science.plan.guardCtx
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.painCheckIn
import org.stride.core.science.plan.repairPlan
import org.stride.core.science.plan.replan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/** plan-edit.json: editing a plan, tune-up races and the pain check-in reproduce packages/core exactly. */
class PlanEditGoldenTest {
    private data class Scene(val plan: TrainingPlan, val progress: PlanProgress, val opts: PlanEditOptions)

    /** scripts/science-golden.mts#planEditFile: the plan lived to asOf, with the `first` edits saved. */
    private fun scene(c: GoldenCase): Scene {
        val start = if (c.arg<String>("kind") == "hand") {
            disruptionHandPlan(listOf("RQEQERL", "RQEQERL", "RQEQERL", "REEEERX"))
        } else {
            disruptionDanielsPlan()
        }
        val s = scene(start, c.arg("asOf"), c.arg("first"))
        return s.copy(opts = s.opts.copy(held = c.arg<List<HeldDays>?>("held").orEmpty()))
    }

    /** [start] lived to [asOf], with the [first] edits already saved. */
    private fun scene(start: TrainingPlan, asOf: String, first: List<PlanEditRequest>): Scene {
        var plan = start
        val lived = disruptionLived(plan, 50.0, asOf, 0)
        val opts = PlanEditOptions(asOf, AthleteProfile(), lived.runs, GivenVdot(50.0, VdotSource.RACE))
        for (q in first) plan = assertNotNull(editPlan(plan, lived.progress, q, opts).plan)
        return Scene(plan, lived.progress, opts)
    }

    private fun planView(p: TrainingPlan?): JsonElement = if (p == null) {
        JsonNull
    } else {
        JsonObject(
            replanPlanView(p) + mapOf(
                "goal" to encode(p.goal),
                "tuneUps" to encode(p.tuneUps),
                "holds" to encode(p.holds),
                "raceBuiltFor" to encode(p.raceBuiltFor)
            )
        )
    }

    private val edit: (GoldenCase) -> JsonElement = { c ->
        val s = scene(c)
        val r = editPlan(s.plan, s.progress, c.arg("request"), s.opts)
        JsonObject(
            mapOf(
                "status" to encode(r.status),
                "summary" to encode(r.summary),
                "reason" to encode(r.reason),
                "broken" to encode(r.broken),
                "changes" to encode(r.changes),
                "weeks" to encode(r.weeks),
                "notes" to encode(r.notes),
                "nearest" to encode(r.nearest),
                "accepted" to encode(
                    r.plan?.let {
                        acceptedFindings(it, s.progress, s.opts.asOf, guardCtx(s.opts.disruption, s.opts.asOf), s.plan)
                    }
                ),
                "plan" to planView(r.plan)
            )
        )
    }

    /** The words of a day shortened in a plan in miles (#1209). */
    private val shortenInMiles: (GoldenCase) -> JsonElement = { c ->
        val s = scene(c)
        val date: String = c.arg("date")
        val plan = s.plan.copy(goal = s.plan.goal.copy(preferences = PlanPreferences(units = "mi")))
        val next = assertNotNull(editPlan(plan, s.progress, PlanEditRequest.Shorten(date, c.arg("minutes")), s.opts).plan)
        encode(next.weeks.flatMap { it.days }.first { it.date == date }.sessions.map { listOf(it.title, it.description) })
    }

    private val replanNow: (GoldenCase) -> JsonElement = { c ->
        val asOf: String = c.arg("asOf")
        val s = scene(disruptionDanielsPlan(), asOf, c.arg("first"))
        val opts = ReplanOptions(asOf, AthleteProfile(), s.opts.runs, currentVdot = s.opts.currentVdot)
        planView(replan(s.plan, s.progress, opts).plan)
    }

    private fun longerLongRuns(c: GoldenCase): PlanPreferences {
        val usual = PlanPreferences(extraLongRuns = true)
        return usual.copy(
            runDaysPerWeek = c.arg<Int?>("runDaysPerWeek") ?: usual.runDaysPerWeek,
            longRunDay = c.arg<Int?>("longRunDay") ?: usual.longRunDay
        )
    }

    /** Edits and re-plans (a null step) on a plan of another distance. */
    private val replay: (GoldenCase) -> JsonElement = { c ->
        val asOf: String = c.arg("asOf")
        val km: Double = c.arg("km")
        val vdot = GivenVdot(c.arg("vdot"), VdotSource.RACE)
        val distance: RaceDistance = c.arg("distance")
        val weeks = c.arg<Int?>("weeks") ?: 12
        val start = disruptionLived(disruptionHandPlan(listOf("RQEEERL")), km, D_START, 0).runs
        var plan = buildAthletePlan(
            danielsPlanInputs(
                DanielsPlanInputsParams(AthleteProfile(), start, asOf = DateKeys.addDays(D_START, -1), currentVdot = vdot)
            ),
            AthletePlanParams(
                goal = RaceGoal(
                    distance,
                    name = c.arg("distance"),
                    date = DateKeys.addDays(D_START, weeks * 7 - 1),
                    preferences = if (c.arg<Boolean?>("longer") == true) longerLongRuns(c) else null
                ),
                startDate = D_START,
                weeks = weeks,
                asOf = D_START,
                planId = "p"
            )
        ).result.plan
        val lived = disruptionLived(plan, km, asOf, c.arg<Int?>("missed") ?: 0)
        val edits = PlanEditOptions(asOf, AthleteProfile(), lived.runs, vdot, held = c.arg<List<HeldDays>?>("held").orEmpty())
        for (q in c.arg<List<PlanEditRequest?>>("steps")) {
            plan = if (q == null) {
                replan(plan, lived.progress, ReplanOptions(asOf, AthleteProfile(), lived.runs, currentVdot = vdot)).plan
            } else {
                assertNotNull(editPlan(plan, lived.progress, q, edits).plan)
            }
        }
        planView(plan)
    }

    /** Every repair next to a race: the race stays as it is. */
    private val repair: (GoldenCase) -> JsonElement = { c ->
        val r = repairPlan(c.arg("plan"), c.arg("ctx"))
        JsonObject(mapOf("plan" to JsonObject(replanPlanView(r.plan)), "fixed" to JsonArray(r.fixed.map(::violationRow))))
    }

    /** Moving a tune-up race in one step, a new race date that is too close or a correction, and repairs around races. */
    @Test
    fun planEditRacesGolden() {
        runGoldenFile(
            "plan-edit-races.json",
            mapOf("editPlan" to edit, "repairPlan" to repair, "replanNow" to replanNow, "replay" to replay)
        )
    }

    @Test
    fun planEditGolden() {
        runGoldenFile(
            "plan-edit.json",
            mapOf(
                "editPlan" to edit,
                "shortenInMiles" to shortenInMiles,
                "painCheckIn" runs { c ->
                    val s = scene(c)
                    // A report given and saved the day before.
                    val plan = c.arg<PainReport?>("earlier")?.let {
                        val before = s.opts.copy(asOf = DateKeys.addDays(s.opts.asOf, -1))
                        assertNotNull(painCheckIn(s.plan, s.progress, it, before).plan)
                    } ?: s.plan
                    val r = painCheckIn(plan, s.progress, c.arg("report"), s.opts)
                    JsonObject(
                        mapOf(
                            "level" to encode(r.level),
                            "runToday" to encode(r.runToday),
                            "referral" to encode(r.referral),
                            "messages" to encode(r.messages),
                            "recheckOn" to encode(r.recheckOn),
                            "changes" to encode(r.changes),
                            "weeks" to encode(r.weeks),
                            "plan" to planView(r.plan)
                        )
                    )
                },
                "holdOn" runs { c -> encode(holdOn(c.arg<List<PlanHold>>("holds"), c.arg("date"))) }
            )
        )
    }
}
