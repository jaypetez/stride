package org.stride.core.science.route

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import org.stride.core.science.util.jsRoundLong

/**
 * Route geometry (RACE-006): the on-device port of `packages/core/src/science/polyline.ts`.
 * Decodes Google encoded polylines, bounds a route and projects it into a box for the
 * offline (no-tiles) route drawing. Same algorithm and the same fixtures as the TS tests.
 */
data class LatLng(val lat: Double, val lng: Double)

data class RouteBounds(val south: Double, val west: Double, val north: Double, val east: Double)

/** A decoded route ready to draw. Null-returning builders mean "no route, no map". */
data class Route(val points: List<LatLng>, val bounds: RouteBounds) {
    val start: LatLng get() = points.first()
    val finish: LatLng get() = points.last()
}

/** A route projected into a box; `x`/`y` pairs, north up. */
data class ProjectedRoute(val xs: List<Float>, val ys: List<Float>)

object Polyline {
    const val PRECISION = 5

    /** Decodes a Google encoded polyline. Throws [IllegalArgumentException] on malformed input. */
    fun decode(encoded: String, precision: Int = PRECISION): List<LatLng> {
        val factor = 10.0.pow(precision)
        val points = ArrayList<LatLng>()
        var index = 0
        var lat = 0L
        var lng = 0L

        fun next(): Long {
            var result = 0L
            var shift = 0
            var byte: Int
            do {
                require(index < encoded.length) { "Malformed polyline: truncated value" }
                byte = encoded[index++].code - 63
                require(byte in 0..63) { "Malformed polyline: invalid character" }
                result = result or ((byte and 0x1f).toLong() shl shift)
                shift += 5
            } while (byte >= 0x20)
            return if (result and 1L == 1L) (result shr 1).inv() else result shr 1
        }

        while (index < encoded.length) {
            lat += next()
            lng += next()
            points += LatLng(round(lat / factor, precision), round(lng / factor, precision))
        }
        return points
    }

    /** Encodes points (inverse of [decode]). */
    fun encode(points: List<LatLng>, precision: Int = PRECISION): String {
        val factor = 10.0.pow(precision)
        val out = StringBuilder()
        var prevLat = 0L
        var prevLng = 0L
        for (p in points) {
            val iLat = (p.lat * factor).roundToLong()
            val iLng = (p.lng * factor).roundToLong()
            encodeValue(iLat - prevLat, out)
            encodeValue(iLng - prevLng, out)
            prevLat = iLat
            prevLng = iLng
        }
        return out.toString()
    }

    /** Bounds of [points], or null when there are none. */
    fun bounds(points: List<LatLng>): RouteBounds? {
        if (points.isEmpty()) return null
        return RouteBounds(
            south = points.minOf { it.lat },
            west = points.minOf { it.lng },
            north = points.maxOf { it.lat },
            east = points.maxOf { it.lng }
        )
    }

    /** The drawable route of [encoded], or null: missing, malformed, out of range or under two points. */
    fun route(encoded: String?): Route? = encoded?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { decode(it) }.getOrNull() }
        ?.let(::route)

    /** The drawable route of raw GPS points (e.g. FIT records), or null when there is nothing to draw. */
    fun route(points: List<LatLng>): Route? {
        val valid = points.all { abs(it.lat) <= 90 && abs(it.lng) <= 180 && (it.lat + it.lng).isFinite() }
        if (!valid || points.size < 2) return null
        return Route(points, bounds(points)!!)
    }

    /**
     * Projects [route] into a [width] x [height] box with [padding]: equirectangular with the
     * longitude scaled by cos(mid-latitude), centred, north up. Mirrors `projectRoute` in core.
     */
    fun project(route: Route, width: Float, height: Float, padding: Float = 0f): ProjectedRoute {
        val b = route.bounds
        val kx = cos((b.south + b.north) / 2 * PI / 180)
        val spanX = (b.east - b.west) * kx
        val spanY = b.north - b.south
        val innerW = maxOf(width - 2 * padding, 0f).toDouble()
        val innerH = maxOf(height - 2 * padding, 0f).toDouble()
        val scale = if (spanX == 0.0 && spanY == 0.0) {
            0.0
        } else {
            min(
                if (spanX > 0) innerW / spanX else Double.POSITIVE_INFINITY,
                if (spanY > 0) innerH / spanY else Double.POSITIVE_INFINITY
            )
        }
        val offX = (width - spanX * scale) / 2
        val offY = (height - spanY * scale) / 2
        return ProjectedRoute(
            xs = route.points.map { (offX + (it.lng - b.west) * kx * scale).toFloat() },
            ys = route.points.map { (offY + (b.north - it.lat) * scale).toFloat() }
        )
    }

    private fun encodeValue(delta: Long, out: StringBuilder) {
        var v = if (delta < 0) (delta shl 1).inv() else delta shl 1
        while (v >= 0x20) {
            out.append(((0x20L or (v and 0x1f)) + 63).toInt().toChar())
            v = v shr 5
        }
        out.append((v + 63).toInt().toChar())
    }

    private fun round(n: Double, places: Int): Double {
        val f = 10.0.pow(places)
        return jsRoundLong(n * f) / f
    }
}
