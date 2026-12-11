package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.Route

/**
 * route-simplify.json (MAP-001): GPS route simplification, bad-fix filtering and the storable route of raw
 * fixes, replayed against `Polyline` on the JVM and the iOS simulator. Point lists must match exactly (the
 * simplified route is a subset of the cleaned fixes), and so must the encoded polylines.
 */
class RouteSimplifyGoldenTest {
    @Test
    fun routeSimplifyGolden() {
        val checked = runGoldenFile(
            "route-simplify.json",
            mapOf(
                "simplifyRoute" runs { c ->
                    val o = options(c)
                    points(Polyline.simplifyRoute(c.points("points"), o.toleranceM, o.maxPoints, o.timesSec))
                },
                "simplifyRouteIndices" runs { c ->
                    val o = options(c)
                    JsonArray(Polyline.simplifyRouteIndices(c.points("points"), o.toleranceM, o.maxPoints, o.timesSec).map(::JsonPrimitive))
                },
                "cleanGpsFixes" runs { c -> points(Polyline.cleanGpsFixes(c.points("points"), times(c.input["timesSec"]))) },
                "routeFromPoints" runs { c ->
                    val o = options(c)
                    route(Polyline.routeFromPoints(c.points("points"), o.toleranceM, o.maxPoints, o.timesSec))
                },
                "encodePolyline" runs { c -> JsonPrimitive(Polyline.encode(c.points("points"))) },
                "simplifyRouteIndices" runs { c ->
                    val o = options(c)
                    JsonArray(Polyline.simplifyRouteIndices(c.points("points"), o.toleranceM, o.maxPoints, o.timesSec).map(::JsonPrimitive))
                },
                "gpsDistanceM" runs { c ->
                    val (a, b) = parsePoints(JsonArray(listOf(c.input.getValue("a"), c.input.getValue("b"))))
                    JsonPrimitive(Polyline.gpsDistanceM(a, b))
                }
            )
        )
        assertEquals(true, checked >= 8, "route-simplify.json needs at least 8 cases, got $checked")
    }

    /** Every simplifyRoute output equals the golden exactly (no numeric tolerance) and round-trips at precision 5. */
    @Test
    fun simplifiedRoutesAreExactAndRoundTrip() {
        for (c in loadGolden("route-simplify.json").filter { it.fn == "simplifyRoute" }) {
            val o = options(c)
            val out = Polyline.simplifyRoute(c.points("points"), o.toleranceM, o.maxPoints, o.timesSec)
            assertEquals(parsePoints(c.output), out, c.name)
            assertEquals(out, Polyline.decode(Polyline.encode(out)), "${c.name}: round-trip")
        }
    }

    private class Options(val toleranceM: Double, val maxPoints: Int, val timesSec: List<Double?>?)

    private fun options(c: GoldenCase): Options {
        val o = c.input["options"]?.takeIf { it !is JsonNull }?.jsonObject ?: JsonObject(emptyMap())
        return Options(
            toleranceM = o["toleranceM"]?.jsonPrimitive?.double ?: Polyline.ROUTE_TOLERANCE_M,
            maxPoints = o["maxPoints"]?.jsonPrimitive?.int ?: Polyline.ROUTE_MAX_POINTS,
            timesSec = times(o["timesSec"])
        )
    }

    private fun times(e: JsonElement?): List<Double?>? =
        e?.takeIf { it !is JsonNull }?.jsonArray?.map { (it as? JsonPrimitive)?.doubleOrNull }

    private fun GoldenCase.points(key: String): List<LatLng> = parsePoints(input.getValue(key))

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
