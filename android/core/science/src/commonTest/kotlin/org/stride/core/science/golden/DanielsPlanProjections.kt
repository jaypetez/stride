package org.stride.core.science.golden

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DanielsPlanResult
import org.stride.core.science.plan.ExtraLongRunCheck
import org.stride.core.science.plan.TaperResult
import org.stride.core.science.plan.extraLongRunReason
import org.stride.core.science.plan.extraLongRunRefusal

/*
 * The golden generator's projections for the taper and Daniels-plan goldens (scripts/science-golden.mts:
 * taperRows / fromTaperRows / noProse / taperProjection / danielsPlanView).
 */

private val TAPER_PROSE = setOf("description", "rationale", "title", "focus")
private val TAPER_DROPPED = setOf("targetHrZone", "source", "date")

/** Blanks prose and drops targetHrZone, source and date at every depth (the generator's `noProse`). */
fun noProse(e: JsonElement): JsonElement = when (e) {
    is JsonObject -> JsonObject(
        e.filterKeys { it !in TAPER_DROPPED }.mapValues { (k, v) -> if (k in TAPER_PROSE) JsonPrimitive("") else noProse(v) }
    )

    is JsonArray -> JsonArray(e.map(::noProse))

    else -> e
}

private fun prim(x: Double?): JsonElement = x?.let(::JsonPrimitive) ?: JsonNull

private fun sessionRow(day: Int, s: WorkoutSuggestion): JsonArray = JsonArray(
    listOf(
        JsonPrimitive(day),
        encode(s.type),
        s.label?.let { encode(it) } ?: JsonNull,
        prim(s.targetDistanceM),
        prim(s.targetDurationSec),
        prim(s.targetPaceSecPerKm),
        prim(s.targetTss)
    )
)

/** A week as the generator's compact row (`taperRows`). */
fun taperRow(w: PlanWeek): JsonObject = buildJsonObject {
    put("weekNumber", w.weekNumber)
    put("phase", encode(w.phase))
    put("danielsPhase", w.danielsPhase?.let { encode(it) } ?: JsonNull)
    put("sessions", JsonArray(w.days.flatMap { d -> d.sessions.map { sessionRow(d.day, it) } }))
}

private fun JsonElement.doubleOrNullValue(): Double? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull

/** Rebuilds PlanWeeks from rows: days 1-7, prose blank, no dates (the generator's `fromTaperRows`). */
fun fromTaperRows(rows: JsonElement): List<PlanWeek> = rows.jsonArray.map { row ->
    val w = row.jsonObject
    val sessions = w.getValue("sessions").jsonArray.map { it.jsonArray }
    PlanWeek(
        weekNumber = w.getValue("weekNumber").jsonPrimitive.int,
        phase = goldenJson.decodeFromJsonElement(PlanPhase.serializer(), w.getValue("phase")),
        focus = "",
        danielsPhase = w["danielsPhase"]?.takeIf {
            it !is JsonNull
        }?.let { goldenJson.decodeFromJsonElement(DanielsPhase.serializer(), it) },
        days = (1..7).map { day ->
            PlanDay(
                day = day,
                sessions = sessions.filter { it[0].jsonPrimitive.int == day }.map { r ->
                    WorkoutSuggestion(
                        type = goldenJson.decodeFromJsonElement(WorkoutType.serializer(), r[1]),
                        label = r[2].jsonPrimitive.contentOrNull?.let {
                            goldenJson.decodeFromJsonElement(IntensityLabel.serializer(), r[2])
                        },
                        title = "",
                        description = "",
                        rationale = "",
                        targetDistanceM = r[3].doubleOrNullValue(),
                        targetDurationSec = r[4].doubleOrNullValue(),
                        targetPaceSecPerKm = r[5].doubleOrNullValue(),
                        targetTss = r[6].doubleOrNullValue()
                    )
                }
            )
        }
    )
}

/** applyTaper output as pinned (the generator's `taperProjection`). */
fun taperProjection(r: TaperResult): JsonObject = buildJsonObject {
    put("summary", encode(r.summary))
    put(
        "weeks",
        JsonArray(
            r.weeks.map { w ->
                JsonObject(
                    taperRow(w) + mapOf(
                        "targetDistanceKm" to prim(w.targetDistanceKm),
                        "targetTss" to prim(w.targetTss),
                        "steps" to JsonArray(
                            w.days.flatMap { d ->
                                d.sessions.mapNotNull { x ->
                                    x.steps?.let { steps ->
                                        buildJsonObject {
                                            put("day", d.day)
                                            put("steps", encode(steps))
                                        }
                                    }
                                }
                            }
                        )
                    )
                )
            }
        )
    )
}

/** A compact projection of a Daniels plan (the generator's `danielsPlanView`). */
fun danielsPlanView(r: DanielsPlanResult): JsonObject = buildJsonObject {
    val plan = r.plan
    put("summary", plan.summary)
    put("kind", plan.kind?.let { encode(it) } ?: JsonNull)
    put("methodology", plan.methodology?.let { encode(it) } ?: JsonNull)
    put("startDate", plan.startDate)
    put("endDate", plan.endDate)
    put("repairs", JsonArray(r.repairs.map { JsonPrimitive(it.rule) }))
    r.unrepaired?.let { u ->
        put("unrepairedM", JsonArray(u.weeks.map { w -> JsonArray(w.days.map { JsonPrimitive(it.sessions[0].targetDistanceM) }) }))
    }
    put("warnings", JsonArray(r.validation.violations.map { JsonPrimitive("${it.rule}@${it.weekNumber ?: "-"}") }))
    r.marathon?.let { m ->
        put(
            "marathon",
            buildJsonObject {
                put("goalVdot", m.goalVdot)
                put("trainingVdot", encode(m.trainingVdot))
                put("mPaceSecPerKm", encode(m.mPaceSecPerKm))
                put("vickersMarathonSec", prim(m.vickersMarathonSec))
                put("baseWeeks", m.baseWeeks)
                put("longRuns30k", encode(m.longRuns30k))
                put("longestFinalWeeksM", m.longestFinalWeeksM)
                put("volumeTier", encode(m.volumeTier))
                put("advisories", encode(m.advisories))
            }
        )
    }
    r.extraLongRuns?.let { put("extraLongRuns", encode(it)) }
    put(
        "weeks",
        JsonArray(
            plan.weeks.map { w ->
                buildJsonObject {
                    put("weekNumber", w.weekNumber)
                    w.extraLongRun?.let { put("extraLongRun", it) }
                    put("phase", encode(w.phase))
                    put("danielsPhase", w.danielsPhase?.let { encode(it) } ?: JsonNull)
                    put("focus", w.focus)
                    put("targetDistanceKm", prim(w.targetDistanceKm))
                    put("targetTss", prim(w.targetTss))
                    put(
                        "days",
                        JsonArray(
                            w.days.map { d ->
                                val s = d.sessions[0]
                                if (s.type == WorkoutType.REST) {
                                    JsonArray(listOf(JsonPrimitive(d.day), JsonPrimitive("rest")))
                                } else {
                                    JsonArray(
                                        listOf(
                                            JsonPrimitive(d.day),
                                            encode(s.type),
                                            s.libraryId?.let(::JsonPrimitive) ?: JsonNull,
                                            prim(s.targetDistanceM),
                                            prim(s.targetDurationSec),
                                            prim(s.targetTss),
                                            if (s.steps != null) JsonPrimitive(s.description) else JsonNull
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

/** Why a runner cannot have longer long runs, as the golden stores it; null when they can (#1219). */
internal fun extraLongRunView(check: ExtraLongRunCheck): JsonElement {
    val refusal = extraLongRunRefusal(check) ?: return JsonNull
    return buildJsonObject {
        put("refusal", encode(refusal))
        put("reason", extraLongRunReason(refusal, check))
    }
}
