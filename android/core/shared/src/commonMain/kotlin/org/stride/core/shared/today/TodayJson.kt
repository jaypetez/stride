package org.stride.core.shared.today

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The Today screen as JSON: the shape of contracts/science-golden/today-screen.json, which Android's Room path
 * (core:data `TodayParityTest`) and the iOS app (`TodayParityTests`) are held to.
 */
fun todayScreenJson(model: TodayScreenModel): JsonObject = buildJsonObject {
    put("today", model.today)
    put("isEmpty", model.isEmpty)
    put(
        "form",
        buildJsonObject {
            put("date", model.form.date)
            put("tsb", model.form.tsb)
            put("band", model.form.band)
            put("ctl", model.form.ctl)
            put("atl", model.form.atl)
        }
    )
    put(
        "readiness",
        model.readiness?.let { r ->
            buildJsonObject {
                put("score", r.score)
                put("level", r.level)
                put("reasons", strings(r.reasons))
            }
        } ?: JsonNull
    )
    put("nextWorkout", model.nextWorkout?.let(::workoutJson) ?: JsonNull)
    put("hasPlan", model.hasPlan)
    put("plan", model.plan?.let(::planJson) ?: JsonNull)
    put("lastRun", model.lastRun?.let(::runJson) ?: JsonNull)
    put(
        "week",
        buildJsonObject {
            put("distanceUnit", model.week.distanceUnit)
            put("distance", rowJson(model.week.distance))
            put("time", rowJson(model.week.time))
            put("load", rowJson(model.week.weekLoad))
            put("runs", rowJson(model.week.runs))
        }
    )
    put(
        "wellness",
        model.wellness?.let { w ->
            buildJsonObject {
                put("date", w.date)
                put(
                    "tiles",
                    JsonArray(
                        w.tiles.map { t ->
                            buildJsonObject {
                                put("kind", t.kind)
                                put("value", t.value)
                                put("caption", t.caption)
                            }
                        }
                    )
                )
            }
        } ?: JsonNull
    )
}

private fun strings(list: List<String>): JsonElement = JsonArray(list.map(::JsonPrimitive))

private fun workoutJson(w: TodayWorkoutCard) = buildJsonObject {
    put("typeName", w.typeName)
    put("title", w.title)
    put("description", w.sessionDescription)
    put(
        "targets",
        JsonArray(
            w.targets.map { t ->
                buildJsonObject {
                    put("kind", t.kind)
                    put("value", t.value)
                }
            }
        )
    )
    put("rationale", w.rationale)
}

private fun planJson(p: TodayPlanCard) = buildJsonObject {
    put("sessions", strings(p.sessions))
    put("planned", strings(p.planned))
    put("deferredTitle", p.deferredTitle)
    put("deferredTo", p.deferredTo)
    put("deferredWhy", p.deferredWhy)
    put("reasons", strings(p.reasons))
    put("halted", p.halted)
    put("alreadyRun", p.alreadyRun)
    put("noRace", p.noRace)
}

private fun runJson(r: TodayRunCard) = buildJsonObject {
    put("activityId", r.activityId)
    put("name", r.name)
    put("startEpochSec", r.startEpochSec)
    put("timeZone", r.timeZone)
    put("distance", r.distance)
    put("time", r.time)
    put("pace", r.pace)
    put("load", r.runLoad)
}

private fun rowJson(r: TodayWeekRow) = buildJsonObject {
    put("current", r.current)
    put("previous", r.previous)
    put("change", r.change)
}
