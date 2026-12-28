package org.stride.core.science.golden

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.RecentRun
import org.stride.core.science.plan.ReplanException
import org.stride.core.science.plan.ReplanResult
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.livedPlan
import org.stride.core.science.plan.metresRunByDay
import org.stride.core.science.plan.replan
import org.stride.core.science.plan.scenarioOptions

/* The generator's projections for replan.json (scripts/science-golden.mts: replanPlanView / violationRow). */

private fun prim(x: Double?): JsonElement = x?.let(::JsonPrimitive) ?: JsonNull

internal fun violationRow(v: GuardrailViolation) = JsonPrimitive("${v.severity} ${v.rule}@${v.weekNumber ?: "-"}: ${v.message}")

/** A compact projection of a re-planned plan: one row per session. */
fun replanPlanView(p: TrainingPlan): JsonObject = buildJsonObject {
    put("revision", p.revision)
    put("replannedFrom", p.replannedFrom)
    put("replanReason", p.replanReason)
    put("methodology", p.methodology?.let { encode(it) } ?: JsonNull)
    put("kind", p.kind?.let { encode(it) } ?: JsonNull)
    put("startDate", p.startDate)
    put("endDate", p.endDate)
    put("summary", p.summary)
    put(
        "weeks",
        JsonArray(
            p.weeks.map { w ->
                buildJsonObject {
                    put("weekNumber", w.weekNumber)
                    put("phase", encode(w.phase))
                    put("danielsPhase", w.danielsPhase?.let { encode(it) } ?: JsonNull)
                    put("targetDistanceKm", prim(w.targetDistanceKm))
                    put("targetTss", prim(w.targetTss))
                    if (w.extraLongRun == true) put("extraLongRun", true)
                    put(
                        "sessions",
                        JsonArray(
                            w.days.flatMap { d ->
                                d.sessions.map { s ->
                                    JsonArray(
                                        listOf(
                                            JsonPrimitive(d.day),
                                            encode(s.type),
                                            s.libraryId?.let(::JsonPrimitive) ?: JsonNull,
                                            prim(s.targetDistanceM),
                                            prim(s.targetDurationSec),
                                            prim(s.targetTss)
                                        )
                                    )
                                }
                            }
                        )
                    )
                }
            }
        )
    )
}

private fun replanView(r: ReplanResult): JsonObject = buildJsonObject {
    put("plan", replanPlanView(r.plan))
    val progress = r.progress?.entries?.map { JsonPrimitive("${it.key} ${encode(it.status).jsonPrimitive.content}") }
    put("progress", progress?.let(::JsonArray) ?: JsonNull)
    put(
        "validation",
        buildJsonObject {
            put("valid", r.validation.valid)
            put("repaired", r.validation.repaired)
            put("violations", JsonArray(r.validation.violations.map(::violationRow)))
        }
    )
    put(
        "inputs",
        buildJsonObject {
            put("vdot", r.inputs.vdot)
            put("vdotSource", encode(r.inputs.vdotSource))
            put("recentWeeklyKm", r.inputs.recentWeeklyKm)
            put("measuredWeeklyKm", r.inputs.measuredWeeklyKm)
            put("recentRuns", r.inputs.recentRuns.size)
        }
    )
    put("replannedFrom", r.replannedFrom)
    put("fromWeek", r.fromWeek)
    put("savedPlanEased", r.savedPlanEased)
    r.extraLongRuns?.let { put("extraLongRuns", encode(it)) }
    put("keptDays", encode(r.keptDays))
    put("regeneratedDays", encode(r.regeneratedDays))
    put("repairs", JsonArray(r.repairs.map { JsonPrimitive("${it.rule}@${it.weekNumber ?: "-"}") }))
}

/** Runs a replan.json scenario and projects the result as the generator does. */
fun replanScenarioView(c: ReplanScenario): JsonObject {
    val lived = livedPlan(c)
    return try {
        replanView(replan(lived.plan, lived.progress, scenarioOptions(c, lived)))
    } catch (e: ReplanException) {
        buildJsonObject {
            put("error", encode(e.code))
            put("violations", JsonArray(e.violations.map(::violationRow)))
        }
    }
}

/** What was run on each day, and the sessions done on another one. */
fun metresRunView(plan: TrainingPlan, progress: PlanProgress, runs: List<RecentRun>): JsonObject {
    val r = metresRunByDay(plan, progress, runs)
    return buildJsonObject {
        put("byDay", encode(r.byDay))
        put("doneElsewhere", encode(r.doneElsewhere.keys.sorted()))
    }
}
