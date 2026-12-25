package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PlanEditOptions
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.acceptedFindings
import org.stride.core.science.plan.disruptionDanielsPlan
import org.stride.core.science.plan.disruptionHandPlan
import org.stride.core.science.plan.disruptionLived
import org.stride.core.science.plan.editPlan
import org.stride.core.science.plan.guardCtx
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.painCheckIn
import org.stride.core.science.plan.repairPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotSource

/** plan-edit.json: editing a plan, tune-up races and the pain check-in reproduce packages/core exactly. */
class PlanEditGoldenTest {
    private class Scene(val plan: TrainingPlan, val progress: PlanProgress, val opts: PlanEditOptions)

    /** scripts/science-golden.mts#planEditFile: the plan lived to asOf, with the `first` edits saved. */
    private fun scene(c: GoldenCase): Scene {
        val asOf: String = c.arg("asOf")
        var plan = if (c.arg<String>("kind") == "hand") {
            disruptionHandPlan(listOf("RQEQERL", "RQEQERL", "RQEQERL", "REEEERX"))
        } else {
            disruptionDanielsPlan()
        }
        val lived = disruptionLived(plan, 50.0, asOf, 0)
        val opts = PlanEditOptions(asOf, AthleteProfile(), lived.runs, GivenVdot(50.0, VdotSource.RACE))
        for (q in c.arg<List<PlanEditRequest>>("first")) plan = assertNotNull(editPlan(plan, lived.progress, q, opts).plan)
        return Scene(plan, lived.progress, opts.copy(held = c.arg<List<HeldDays>?>("held").orEmpty()))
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

    /** Every repair next to a race: the race stays as it is. */
    private val repair: (GoldenCase) -> JsonElement = { c ->
        val r = repairPlan(c.arg("plan"), c.arg("ctx"))
        JsonObject(mapOf("plan" to JsonObject(replanPlanView(r.plan)), "fixed" to JsonArray(r.fixed.map(::violationRow))))
    }

    /** Moving a tune-up race in one step, a new race date that is too close or a correction, and repairs around races. */
    @Test
    fun planEditRacesGolden() {
        runGoldenFile("plan-edit-races.json", mapOf("editPlan" to edit, "repairPlan" to repair))
    }

    @Test
    fun planEditGolden() {
        runGoldenFile(
            "plan-edit.json",
            mapOf(
                "editPlan" to edit,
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
