package org.stride.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.EditScene
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.editPlan
import org.stride.core.science.plan.editScene
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.longerLongRuns
import org.stride.core.science.plan.mergePlanDays
import org.stride.core.science.plan.painCheckIn
import org.stride.core.science.plan.raceScene
import org.stride.core.science.plan.repairPlan
import org.stride.core.science.plan.validatePlan

/**
 * The cases of plan-edit.json, plan-edit-races.json and weeks-on-plan.json that have no call of their own in the facade, for
 * the Swift bridge tests (IOS-115) and never for the app, as [EngineGoldenFixtures]. The app has no edit that does not
 * ask the check-ins first ([PlanEditBridge.preview]): one here would be a way around a stop. Every plan comes back whole;
 * Swift keeps what the goldens list of it.
 */
object PlanEditGoldenFixtures {
    /** The output of the golden function [fn] for the case's [inputJson], as JSON. */
    @Throws(Throwable::class)
    fun output(fn: String, inputJson: String): String {
        val input = Input(wireJson.parseToJsonElement(inputJson).jsonObject)
        val out = when (fn) {
            "editPlan" -> edit(input)
            "shortenInMiles" -> json(scene(input).shortenedInMiles(input.of("date"), input.of("minutes")))
            "painCheckIn" -> pain(input)
            "holdOn" -> json(holdOn(input.of<List<PlanHold>>("holds"), input.of("date")))
            "repairPlan" -> repair(input)
            "replanNow" -> plan(editScene("daniels", input.of("asOf")).saving(input.of("first")).replanned())
            "replay" -> replay(input)
            "mergePlanDays" -> json(mergePlanDays(input.of<List<PlanDayRecord>>("a"), input.of("b")))
            else -> throw IllegalArgumentException("no golden function $fn")
        }
        return wireJson.encodeToString(JsonElement.serializer(), out)
    }

    /** The training limits [plan] breaks with the guardrail context of its [stateJson]. */
    @Throws(Throwable::class)
    fun brokenLimits(plan: String, stateJson: String?): List<String> = validatePlan(
        wireJson.decodeFromString(TrainingPlan.serializer(), plan),
        PlanAdaptBridge.decodeState(stateJson).context ?: PlanGuardrailContext()
    ).let { check -> if (check.valid) emptyList() else check.violations.map { it.message } }

    private class Input(val values: JsonObject) {
        inline fun <reified T> of(key: String): T = wireJson.decodeFromJsonElement(serializer<T>(), values[key] ?: JsonNull)
    }

    private inline fun <reified T> json(value: T): JsonElement = wireJson.encodeToJsonElement(serializer<T>(), value)

    private fun plan(plan: TrainingPlan?): JsonElement = json(plan)

    private fun scene(c: Input): EditScene =
        editScene(c.of("kind"), c.of("asOf")).saving(c.of("first")).holding(c.of<List<HeldDays>?>("held").orEmpty())

    private fun edit(c: Input): JsonElement {
        val s = scene(c)
        val r = editPlan(s.plan, s.progress, c.of("request"), s.opts)
        return JsonObject(
            mapOf(
                "status" to json(r.status),
                "summary" to json(r.summary),
                "reason" to json(r.reason),
                "broken" to json(r.broken),
                "changes" to json(r.changes),
                "weeks" to json(r.weeks),
                "notes" to json(r.notes),
                "nearest" to json(r.nearest),
                "accepted" to json(r.plan?.let(s::accepted)),
                "plan" to plan(r.plan)
            )
        )
    }

    private fun pain(c: Input): JsonElement {
        val now = scene(c).let { s -> c.of<PainReport?>("earlier")?.let(s::afterPain) ?: s }
        val r = painCheckIn(now.plan, now.progress, c.of("report"), now.opts)
        return JsonObject(
            mapOf(
                "level" to json(r.level),
                "runToday" to json(r.runToday),
                "referral" to json(r.referral),
                "messages" to json(r.messages),
                "recheckOn" to json(r.recheckOn),
                "changes" to json(r.changes),
                "weeks" to json(r.weeks),
                "plan" to plan(r.plan)
            )
        )
    }

    private fun repair(c: Input): JsonElement {
        val r = repairPlan(c.of("plan"), c.of("ctx"))
        val fixed = r.fixed.map { v -> JsonPrimitive("${v.severity} ${v.rule}@${v.weekNumber ?: "-"}: ${v.message}") }
        return JsonObject(mapOf("plan" to plan(r.plan), "fixed" to JsonArray(fixed)))
    }

    private fun replay(c: Input): JsonElement = plan(
        raceScene(
            distance = c.of("distance"),
            name = c.of("distance"),
            km = c.of("km"),
            vdot = c.of("vdot"),
            weeks = c.of<Int?>("weeks") ?: 12,
            asOf = c.of("asOf"),
            preferences = longerLongRuns(c.of("runDaysPerWeek"), c.of("longRunDay")).takeIf { c.of<Boolean?>("longer") == true },
            missed = c.of<Int?>("missed") ?: 0
        ).holding(c.of<List<HeldDays>?>("held").orEmpty()).replaying(c.of("steps"))
    )
}
