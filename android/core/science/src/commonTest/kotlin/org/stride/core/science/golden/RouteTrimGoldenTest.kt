package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.Route

/**
 * route-trim.json (MAP-003): the start/finish privacy trim and the setting's choices, replayed against
 * `Polyline` on the JVM and the iOS simulator. Includes a route shorter than twice the trim (no map).
 */
class RouteTrimGoldenTest {
    @Test
    fun routeTrimGolden() {
        val checked = runGoldenFile(
            "route-trim.json",
            mapOf(
                "trimRoute" runs { c -> points(Polyline.trimRoute(parsePoints(c.input.getValue("points")), c.metres())) },
                "trimmedRoute" runs { c ->
                    val route = Polyline.route(c.input.getValue("polyline").jsonPrimitive.content)
                    route(route?.let { Polyline.trimmedRoute(it, c.metres()) })
                },
                "routeTrimOptions" runs { _ ->
                    buildJsonObject {
                        put("label", JsonPrimitive(Polyline.ROUTE_TRIM_SETTING_LABEL))
                        put(
                            "options",
                            JsonArray(
                                Polyline.ROUTE_TRIM_OPTIONS.map {
                                    buildJsonObject {
                                        put("label", JsonPrimitive(it.label))
                                        put("metres", JsonPrimitive(it.metres))
                                    }
                                }
                            )
                        )
                    }
                }
            )
        )
        assertEquals(true, checked >= 15, "route-trim.json needs at least 15 cases, got $checked")
    }

    /** A route shorter than twice the trim leaves nothing to draw, in both engines. */
    @Test
    fun shortRouteShowsNoMap() {
        val short = loadGolden("route-trim.json").first { it.name.contains("shorter than twice the trim") }
        assertEquals(JsonArray(emptyList()), short.output)
        assertEquals(emptyList(), Polyline.trimRoute(parsePoints(short.input.getValue("points")), short.metres()))
    }

    private fun GoldenCase.metres(): Double = input.getValue("metres").jsonPrimitive.double

    private fun parsePoints(e: JsonElement): List<LatLng> = e.jsonArray.map {
        val p = it.jsonArray
        LatLng(p[0].jsonPrimitive.double, p[1].jsonPrimitive.double)
    }

    private fun point(p: LatLng) = JsonArray(listOf(JsonPrimitive(p.lat), JsonPrimitive(p.lng)))

    private fun points(ps: List<LatLng>) = JsonArray(ps.map(::point))

    private fun route(r: Route?): JsonElement = r?.let {
        buildJsonObject {
            put("points", points(it.points))
            put(
                "bounds",
                buildJsonObject {
                    put("south", JsonPrimitive(it.bounds.south))
                    put("west", JsonPrimitive(it.bounds.west))
                    put("north", JsonPrimitive(it.bounds.north))
                    put("east", JsonPrimitive(it.bounds.east))
                }
            )
            put("start", point(it.start))
            put("finish", point(it.finish))
        }
    } ?: JsonNull
}
