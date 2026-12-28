package org.stride.core.science.golden

import kotlin.test.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.EditScene
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.editPlan
import org.stride.core.science.plan.editScene
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.longerLongRuns
import org.stride.core.science.plan.painCheckIn
import org.stride.core.science.plan.raceScene
import org.stride.core.science.plan.repairPlan

/** plan-edit.json: editing a plan, tune-up races and the pain check-in reproduce packages/core exactly. */
class PlanEditGoldenTest {
    /** The plan lived to asOf, with the `first` edits saved. */
    private fun scene(c: GoldenCase): EditScene =
        editScene(c.arg("kind"), c.arg("asOf")).saving(c.arg("first")).holding(c.arg<List<HeldDays>?>("held").orEmpty())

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
                "accepted" to encode(r.plan?.let(s::accepted)),
                "plan" to planView(r.plan)
            )
        )
    }

    /** The words of a day shortened in a plan in miles (#1209). */
    private val shortenInMiles: (GoldenCase) -> JsonElement = { c ->
        encode(scene(c).shortenedInMiles(c.arg("date"), c.arg("minutes")))
    }

    private val replanNow: (GoldenCase) -> JsonElement = { c ->
        planView(editScene("daniels", c.arg("asOf")).saving(c.arg("first")).replanned())
    }

    /** Edits and re-plans (a null step) on a plan of another distance. */
    private val replay: (GoldenCase) -> JsonElement = { c ->
        val scene = raceScene(
            distance = c.arg("distance"),
            name = c.arg("distance"),
            km = c.arg("km"),
            vdot = c.arg("vdot"),
            weeks = c.arg<Int?>("weeks") ?: 12,
            asOf = c.arg("asOf"),
            preferences = longerLongRuns(c.arg("runDaysPerWeek"), c.arg("longRunDay")).takeIf { c.arg<Boolean?>("longer") == true },
            missed = c.arg<Int?>("missed") ?: 0
        )
        planView(scene.holding(c.arg<List<HeldDays>?>("held").orEmpty()).replaying(c.arg("steps")))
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
                    val now = c.arg<PainReport?>("earlier")?.let(s::afterPain) ?: s
                    val r = painCheckIn(now.plan, now.progress, c.arg("report"), now.opts)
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
