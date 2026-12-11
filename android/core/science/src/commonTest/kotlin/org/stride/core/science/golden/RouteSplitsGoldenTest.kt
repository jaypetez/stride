package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.RouteSplitUnit
import org.stride.core.science.route.RouteTrack
import org.stride.core.science.route.RouteTracks
import org.stride.core.science.vdot.danielsPaces

/**
 * route-splits.json (MAP-002): whole-km / whole-mile split markers and the route cut into Daniels pace bands,
 * replayed against [RouteTracks] on the JVM and the iOS simulator. A null coordinate in an input is NaN.
 */
class RouteSplitsGoldenTest {
    @Test
    fun routeSplitsGolden() {
        val checked = runGoldenFile(
            "route-splits.json",
            mapOf(
                "routeSplitMarkers" runs { c ->
                    val unit = RouteSplitUnit.entries.first { it.id == c.input.getValue("unit").jsonPrimitive.content }
                    JsonArray(
                        RouteTracks.routeSplitMarkers(track(c), unit).map { m ->
                            buildJsonObject {
                                put("n", JsonPrimitive(m.n))
                                put("label", JsonPrimitive(m.label))
                                put("unit", JsonPrimitive(m.unit.id))
                                put("distanceM", JsonPrimitive(m.distanceM))
                                put("position", point(m.position))
                                put("elapsedSec", JsonPrimitive(m.elapsedSec))
                                put("splitSec", JsonPrimitive(m.splitSec))
                            }
                        }
                    )
                },
                "routePaceBandLimits" runs { c ->
                    JsonArray(
                        RouteTracks.routePaceBandLimits(danielsPaces(c.input.getValue("vdot").jsonPrimitive.double)).map { l ->
                            buildJsonObject {
                                put("band", JsonPrimitive(l.band.id))
                                put("slowSecPerKm", l.slowSecPerKm?.let(::JsonPrimitive) ?: JsonNull)
                                put("fastSecPerKm", l.fastSecPerKm?.let(::JsonPrimitive) ?: JsonNull)
                            }
                        }
                    )
                },
                "routePaceSegments" runs { c ->
                    val paces = danielsPaces(c.input.getValue("vdot").jsonPrimitive.double)
                    JsonArray(
                        RouteTracks.routePaceSegments(track(c), paces).map { s ->
                            buildJsonObject {
                                put("band", JsonPrimitive(s.band.id))
                                put("startIndex", JsonPrimitive(s.startIndex))
                                put("endIndex", JsonPrimitive(s.endIndex))
                                put("points", JsonArray(s.points.map(::point)))
                                put("distanceM", JsonPrimitive(s.distanceM))
                                put("movingSec", JsonPrimitive(s.movingSec))
                                put("secPerKm", s.secPerKm?.let(::JsonPrimitive) ?: JsonNull)
                            }
                        }
                    )
                },
                "cleanRouteTrack" runs { c ->
                    val t = RouteTracks.cleanRouteTrack(track(c))
                    buildJsonObject {
                        put("points", JsonArray(t.points.map(::point)))
                        put("distanceM", JsonArray(t.distanceM.map(::JsonPrimitive)))
                        put("timeSec", JsonArray(t.timeSec.map(::JsonPrimitive)))
                    }
                }
            )
        )
        assertEquals(true, checked >= 20, "route-splits.json needs at least 20 cases, got $checked")
    }

    private fun track(c: GoldenCase): RouteTrack {
        val t = c.input.getValue("track").jsonObject
        return RouteTrack(
            points = t.getValue("points").jsonArray.map {
                val p = it.jsonArray
                LatLng(num(p[0]), num(p[1]))
            },
            distanceM = t.getValue("distanceM").jsonArray.map(::num),
            timeSec = t.getValue("timeSec").jsonArray.map(::num)
        )
    }

    private fun num(e: JsonElement): Double = (e as? JsonPrimitive)?.doubleOrNull ?: Double.NaN

    private fun point(p: LatLng) = JsonArray(listOf(JsonPrimitive(p.lat), JsonPrimitive(p.lng)))
}
