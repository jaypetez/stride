package org.stride.core.science.route

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt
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

/** One choice of the "Hide start and finish" privacy trim setting (MAP-003): metres trimmed from each end. */
data class RouteTrimOption(val metres: Int, val label: String)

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

    // -----------------------------------------------------------------------------------------
    // GPS route simplification (MAP-001): mirrors simplifyRoute / cleanGpsFixes / routeFromPoints
    // in packages/core/src/science/polyline.ts, pinned by contracts/science-golden/route-simplify.json.
    // -----------------------------------------------------------------------------------------

    /** Mean Earth radius in metres (IUGG), for the local equirectangular projection. */
    const val EARTH_RADIUS_M = 6_371_008.8

    /** Default simplification tolerance in metres. */
    const val ROUTE_TOLERANCE_M = 5.0

    /** Default upper bound on the points a simplified route keeps. */
    const val ROUTE_MAX_POINTS = 500

    /** A jump between two GPS fixes faster than this (m/s) is a bad fix, not running. */
    const val GPS_MAX_SPEED_MPS = 15.0

    private const val DEG = PI / 180
    private const val NULL_ISLAND_DEG = 1e-5

    /** A cleaned fix: its snapped point, its time (if any) and its index in the input. */
    private class Fix(val p: LatLng, val t: Double?, val i: Int)

    /**
     * Drops obviously bad GPS fixes and snaps the rest to [PRECISION] decimals so an encoded route
     * round-trips exactly. Bad: non-finite or out of range, null island, or (with [timesSec], parallel
     * to [points]) a jump from the last kept fix faster than [GPS_MAX_SPEED_MPS]. A leading fix that is
     * itself the spike (too fast to the next fix while the next two agree) is dropped too.
     */
    fun cleanGpsFixes(points: List<LatLng>, timesSec: List<Double?>? = null): List<LatLng> = cleanFixes(points, timesSec).map { it.p }

    private fun cleanFixes(points: List<LatLng>, timesSec: List<Double?>?): List<Fix> {
        val fixes = ArrayList<Fix>(points.size)
        points.forEachIndexed { i, p ->
            if (!isUsableFix(p)) return@forEachIndexed
            val t = timesSec?.getOrNull(i)?.takeIf { it.isFinite() }
            fixes += Fix(LatLng(round(p.lat, PRECISION), round(p.lng, PRECISION)), t, i)
        }
        var start = 0
        while (start + 2 < fixes.size && tooFast(fixes[start], fixes[start + 1]) && !tooFast(fixes[start + 1], fixes[start + 2])) {
            start++
        }
        val kept = ArrayList<Fix>()
        var last: Fix? = null
        for (i in start until fixes.size) {
            val f = fixes[i]
            if (last != null && tooFast(last, f)) continue
            kept += f
            last = f
        }
        return kept
    }

    /**
     * Simplifies a GPS route for storage and drawing: [cleanGpsFixes], then Ramer–Douglas–Peucker on an
     * equirectangular projection around the route's mean latitude with [toleranceM], tightened (the
     * tolerance raised) until at most [maxPoints] remain. The first and last kept fixes always stay.
     */
    fun simplifyRoute(
        points: List<LatLng>,
        toleranceM: Double = ROUTE_TOLERANCE_M,
        maxPoints: Int = ROUTE_MAX_POINTS,
        timesSec: List<Double?>? = null
    ): List<LatLng> = simplifyRouteFixes(points, toleranceM, maxPoints, timesSec).map { it.p }

    /**
     * The indices into [points] of the fixes [simplifyRoute] keeps, in order (the TS `simplifyRouteIndices`,
     * MAP-030). Use them to carry per-fix data (FIT or Strava distance and time) onto the simplified line
     * without re-deriving anything.
     */
    fun simplifyRouteIndices(
        points: List<LatLng>,
        toleranceM: Double = ROUTE_TOLERANCE_M,
        maxPoints: Int = ROUTE_MAX_POINTS,
        timesSec: List<Double?>? = null
    ): List<Int> = simplifyRouteFixes(points, toleranceM, maxPoints, timesSec).map { it.i }

    private fun simplifyRouteFixes(points: List<LatLng>, toleranceM: Double, maxPoints: Int, timesSec: List<Double?>?): List<Fix> {
        val tol = maxOf(0.0, toleranceM)
        val cap = maxOf(2, maxPoints)
        val clean = cleanFixes(points, timesSec)
        val n = clean.size
        if (n <= 2) return clean

        var meanLat = 0.0
        for (f in clean) meanLat += f.p.lat
        meanLat /= n
        val kx = cos(meanLat * DEG) * DEG * EARTH_RADIUS_M
        val ky = DEG * EARTH_RADIUS_M
        val xs = DoubleArray(n) { clean[it].p.lng * kx }
        val ys = DoubleArray(n) { clean[it].p.lat * ky }

        val sig = DoubleArray(n)
        val order = IntArray(n) { n }
        rdpSignificance(xs, ys, sig, order)
        var keep = (0 until n).filter { sig[it] > tol }
        if (keep.size > cap) {
            keep = keep.sortedWith { i, j ->
                when {
                    sig[i] == sig[j] -> order[i].compareTo(order[j])
                    sig[j] > sig[i] -> 1
                    else -> -1
                }
            }.take(cap).sorted()
        }
        return keep.map { clean[it] }
    }

    /**
     * The drawable, storable route of raw GPS fixes (FIT records, a Strava `latlng` stream):
     * [simplifyRoute], or null when fewer than two points survive. Store it with [encode].
     */
    fun routeFromPoints(
        points: List<LatLng>,
        toleranceM: Double = ROUTE_TOLERANCE_M,
        maxPoints: Int = ROUTE_MAX_POINTS,
        timesSec: List<Double?>? = null
    ): Route? {
        val simplified = simplifyRoute(points, toleranceM, maxPoints, timesSec)
        if (simplified.size < 2) return null
        return Route(simplified, bounds(simplified)!!)
    }

    private fun isUsableFix(p: LatLng): Boolean {
        if (!p.lat.isFinite() || !p.lng.isFinite()) return false
        if (abs(p.lat) > 90 || abs(p.lng) > 180) return false
        return !(abs(p.lat) < NULL_ISLAND_DEG && abs(p.lng) < NULL_ISLAND_DEG)
    }

    /** Local equirectangular distance in metres between two fixes (polyline.ts#gpsDistanceM). */
    fun gpsDistanceM(a: LatLng, b: LatLng): Double = fixDistanceM(a, b)

    private fun fixDistanceM(a: LatLng, b: LatLng): Double {
        val kx = cos((a.lat + b.lat) / 2 * DEG)
        val dx = (b.lng - a.lng) * kx * DEG * EARTH_RADIUS_M
        val dy = (b.lat - a.lat) * DEG * EARTH_RADIUS_M
        return sqrt(dx * dx + dy * dy)
    }

    private fun tooFast(a: Fix, b: Fix): Boolean {
        val ta = a.t ?: return false
        val tb = b.t ?: return false
        val dt = tb - ta
        val d = fixDistanceM(a.p, b.p)
        return if (dt > 0) d / dt > GPS_MAX_SPEED_MPS else d > GPS_MAX_SPEED_MPS
    }

    /** RDP significance (the TS `rdpSignificance`): each point's pick distance capped by its parent's. */
    private fun rdpSignificance(xs: DoubleArray, ys: DoubleArray, sig: DoubleArray, order: IntArray) {
        val n = xs.size
        sig[0] = Double.POSITIVE_INFINITY
        sig[n - 1] = Double.POSITIVE_INFINITY
        order[0] = 0
        order[n - 1] = 1
        var seq = 2
        val stackA = ArrayList<Int>()
        val stackB = ArrayList<Int>()
        val stackCap = ArrayList<Double>()
        stackA += 0
        stackB += n - 1
        stackCap += Double.POSITIVE_INFINITY
        while (stackA.isNotEmpty()) {
            val a = stackA.removeAt(stackA.lastIndex)
            val b = stackB.removeAt(stackB.lastIndex)
            val capD = stackCap.removeAt(stackCap.lastIndex)
            if (b - a < 2) continue
            val ax = xs[a]
            val ay = ys[a]
            val dx = xs[b] - ax
            val dy = ys[b] - ay
            val len2 = dx * dx + dy * dy
            var best = -1
            var bestD = -1.0
            for (i in a + 1 until b) {
                var px = xs[i] - ax
                var py = ys[i] - ay
                if (len2 > 0) {
                    val t = min(1.0, maxOf(0.0, (px * dx + py * dy) / len2))
                    px -= t * dx
                    py -= t * dy
                }
                val d = sqrt(px * px + py * py)
                if (d > bestD) {
                    bestD = d
                    best = i
                }
            }
            val s = min(bestD, capD)
            sig[best] = s
            order[best] = seq++
            stackA += best
            stackB += b
            stackCap += s
            stackA += a
            stackB += best
            stackCap += s
        }
    }

    // -----------------------------------------------------------------------------------------
    // Privacy trim (MAP-003): mirrors trimRoute / trimmedRoute / ROUTE_TRIM_OPTIONS in
    // packages/core/src/science/polyline.ts, pinned by contracts/science-golden/route-trim.json.
    // -----------------------------------------------------------------------------------------

    /** The privacy trim setting's title, the same on web, Android and iOS. */
    const val ROUTE_TRIM_SETTING_LABEL = "Hide start and finish"

    /** The default privacy trim: Off, while route data never leaves the device. */
    const val ROUTE_TRIM_DEFAULT_M = 0

    /** The setting's choices in order (metres trimmed from each end) with the wording every app shows. */
    val ROUTE_TRIM_OPTIONS: List<RouteTrimOption> = listOf(
        RouteTrimOption(0, "Off"),
        RouteTrimOption(200, "200 m"),
        RouteTrimOption(500, "500 m"),
        RouteTrimOption(1000, "1 km")
    )

    /** The setting's value for a stored number: one of [ROUTE_TRIM_OPTIONS], else Off. */
    fun routeTrimSetting(value: Int?): Int = value?.takeIf { v -> ROUTE_TRIM_OPTIONS.any { it.metres == v } } ?: ROUTE_TRIM_DEFAULT_M

    /**
     * Hides the start and finish of a route: removes everything within [metres] of either end, measured along
     * the line ([gpsDistanceM] between consecutive points). The new ends are interpolated on the line at exactly
     * [metres] from each end, at [PRECISION] decimals. [metres] <= 0 (or not finite) is Off and returns the points
     * unchanged; a route no longer than twice the trim, or under two points, leaves nothing: an empty list (no map).
     * Display only: stored routes and distance totals never change.
     */
    fun trimRoute(points: List<LatLng>, metres: Double): List<LatLng> {
        if (!(metres > 0) || !metres.isFinite()) return points.toList()
        val n = points.size
        if (n < 2) return emptyList()
        val cum = DoubleArray(n)
        for (i in 1 until n) cum[i] = cum[i - 1] + gpsDistanceM(points[i - 1], points[i])
        val total = cum[n - 1]
        if (!(total > 2 * metres)) return emptyList()

        fun at(d: Double): LatLng {
            var j = 1
            while (j < n - 1 && cum[j] < d) j++
            val span = cum[j] - cum[j - 1]
            val f = if (span > 0) (d - cum[j - 1]) / span else 0.0
            val a = points[j - 1]
            val b = points[j]
            return LatLng(round(a.lat + (b.lat - a.lat) * f, PRECISION), round(a.lng + (b.lng - a.lng) * f, PRECISION))
        }
        val lo = metres
        val hi = total - metres
        val out = ArrayList<LatLng>()
        out += at(lo)
        for (i in 0 until n) if (cum[i] > lo && cum[i] < hi) out += points[i]
        out += at(hi)
        return out
    }

    /**
     * The route to draw with the privacy trim applied: [trimRoute] on its points with fresh bounds and ends,
     * null when nothing is left (no map). Off ([metres] <= 0) returns [route] as it is.
     */
    fun trimmedRoute(route: Route, metres: Double): Route? {
        if (!(metres > 0) || !metres.isFinite()) return route
        val points = trimRoute(route.points, metres)
        if (points.size < 2) return null
        return Route(points, bounds(points)!!)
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
