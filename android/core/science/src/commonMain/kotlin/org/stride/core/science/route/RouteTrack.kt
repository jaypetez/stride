package org.stride.core.science.route

import kotlin.math.max
import kotlin.math.min
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed
import org.stride.core.science.vdot.DanielsPaces

/**
 * Split markers and pace-coloured segments along a GPS route (MAP-002): the on-device port of
 * `packages/core/src/science/route-track.ts`, pinned by `contracts/science-golden/route-splits.json`.
 *
 * The input is a route's points with their cumulative distance and elapsed time (FIT records, or Strava's
 * `latlng` + `distance` + `time` streams), usually after [Polyline.simplifyRoute]. Both functions return plain
 * data; each platform maps a [RoutePaceBand] to a colour from `assets/brand/tokens.json` (`chart.<theme>.routeBands`).
 */
data class RouteTrack(val points: List<LatLng>, val distanceM: List<Double>, val timeSec: List<Double>)

/** The unit split markers are placed at. */
enum class RouteSplitUnit(val id: String, val metres: Double) {
    KM("km", 1000.0),
    MI("mi", 1609.344)
}

/** A whole-unit marker on the line. Mirrors route-track.ts#RouteSplitMarker. */
data class RouteSplitMarker(
    /** 1 for the first km (or mile), 2 for the second, ... */
    val n: Int,
    /** What the marker shows: "1", "2", ... */
    val label: String,
    val unit: RouteSplitUnit,
    /** Distance from the start of the activity, metres (1 decimal). */
    val distanceM: Double,
    /** Interpolated between the two fixes around it (6 decimals). */
    val position: LatLng,
    /** Elapsed time at the marker, seconds (1 decimal). */
    val elapsedSec: Double,
    /** Time for this unit, seconds (1 decimal). */
    val splitSec: Double
)

/** Pace bands, slow to fast: slower than easy, then the five Daniels paces. [id] is the core/token id. */
enum class RoutePaceBand(val id: String) {
    SLOW("slow"),
    E("E"),
    M("M"),
    T("T"),
    I("I"),
    R("R")
}

/** The pace range a band covers in s/km: slower than [slowSecPerKm] is a slower band, at or faster than [fastSecPerKm] a faster one. */
data class RoutePaceBandLimit(val band: RoutePaceBand, val slowSecPerKm: Double?, val fastSecPerKm: Double?)

/** A run of consecutive points sharing a pace band; neighbours share their boundary point. */
data class RoutePaceSegment(
    val band: RoutePaceBand,
    val startIndex: Int,
    val endIndex: Int,
    val points: List<LatLng>,
    /** Distance covered, metres (1 decimal). */
    val distanceM: Double,
    /** Moving time, seconds (1 decimal). */
    val movingSec: Double,
    /** Average moving pace, s/km (1 decimal); null when the segment never moved. */
    val secPerKm: Double?
)

object RouteTracks {
    /** Pace is the median over this much moving distance centred on each stretch (smooths GPS noise). */
    const val ROUTE_PACE_WINDOW_M = 200.0

    /** Slower than this (m/s, 16:40 /km) between two fixes is standing still, not running. */
    const val ROUTE_MIN_MOVING_SPEED_MPS = 1.0

    /**
     * The usable part of a track: the first min(lengths) entries, dropping a point with a non-finite coordinate,
     * distance or time, with distance and time made non-decreasing (running maxima).
     */
    fun cleanRouteTrack(track: RouteTrack): RouteTrack {
        val n = minOf(track.points.size, track.distanceM.size, track.timeSec.size)
        val points = ArrayList<LatLng>(n)
        val distanceM = ArrayList<Double>(n)
        val timeSec = ArrayList<Double>(n)
        for (i in 0 until n) {
            val p = track.points[i]
            val d = track.distanceM[i]
            val t = track.timeSec[i]
            if (!isUsable(p, d, t)) continue
            points += p
            distanceM += if (distanceM.isEmpty()) d else max(distanceM.last(), d)
            timeSec += if (timeSec.isEmpty()) t else max(timeSec.last(), t)
        }
        return RouteTrack(points, distanceM, timeSec)
    }

    /**
     * The track of decoded route points with index-aligned [distanceM] / [timeSec] (the stored route shape of
     * MAP-030 / MAP-004), or null when either is missing or does not line up. Mirrors route-track.ts#routeTrackOf.
     */
    fun routeTrackOf(points: List<LatLng>, distanceM: List<Double>?, timeSec: List<Double>?): RouteTrack? {
        if (distanceM == null || timeSec == null) return null
        if (distanceM.size != points.size || timeSec.size != points.size) return null
        return RouteTrack(points, distanceM, timeSec)
    }

    private fun isUsable(p: LatLng, d: Double, t: Double): Boolean = p.lat.isFinite() && p.lng.isFinite() && d.isFinite() && t.isFinite()

    /** First index whose value is >= [x] (values non-decreasing), or the size. */
    private fun lowerBound(values: List<Double>, x: Double): Int {
        var lo = 0
        var hi = values.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (values[mid] < x) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * A marker at each whole km (or mile) of the track's distance, interpolated between the two fixes around it,
     * with the elapsed time there and the time for that unit. Needs two usable points; the finish gets a marker
     * only when it is a whole unit. Mirrors route-track.ts#routeSplitMarkers.
     */
    fun routeSplitMarkers(track: RouteTrack, unit: RouteSplitUnit): List<RouteSplitMarker> {
        val clean = cleanRouteTrack(track)
        val points = clean.points
        val d = clean.distanceM
        val t = clean.timeSec
        if (points.size < 2) return emptyList()
        val total = d.last()

        fun at(x: Double): Pair<LatLng, Double> {
            val j = lowerBound(d, x)
            if (j == 0) return points[0] to t[0]
            val f = (x - d[j - 1]) / (d[j] - d[j - 1])
            val a = points[j - 1]
            val b = points[j]
            return LatLng(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f) to t[j - 1] + (t[j] - t[j - 1]) * f
        }

        val markers = ArrayList<RouteSplitMarker>()
        var prevTime = at(0.0).second
        var n = 1
        while (n * unit.metres <= total) {
            val x = n * unit.metres
            val (position, time) = at(x)
            markers += RouteSplitMarker(
                n = n,
                label = n.toString(),
                unit = unit,
                distanceM = toFixed(x, 1),
                position = LatLng(toFixed(position.lat, 6), toFixed(position.lng, 6)),
                elapsedSec = toFixed(time, 1),
                splitSec = toFixed(time - prevTime, 1)
            )
            prevTime = time
            n++
        }
        return markers
    }

    /**
     * The pace range of each band for [paces], in whole s/km as the pace ladder shows them (JS Math.round).
     * Slower than easy's slow end is [RoutePaceBand.SLOW]; between two paces the boundary is their midpoint.
     * Mirrors route-track.ts#routePaceBandLimits.
     */
    fun routePaceBandLimits(paces: DanielsPaces): List<RoutePaceBandLimit> {
        val m = jsRound(paces.marathon.secPerKm)
        val tp = jsRound(paces.threshold.secPerKm)
        val i = jsRound(paces.interval.secPerKm)
        val r = jsRound(paces.repetition.secPerKm)
        val edges = doubleArrayOf(
            jsRound(paces.easy.slow.secPerKm),
            (jsRound(paces.easy.fast.secPerKm) + m) / 2,
            (m + tp) / 2,
            (tp + i) / 2,
            (i + r) / 2
        )
        for (k in 1 until edges.size) edges[k] = min(edges[k], edges[k - 1])
        return RoutePaceBand.entries.mapIndexed { k, band ->
            RoutePaceBandLimit(
                band = band,
                slowSecPerKm = if (k == 0) null else edges[k - 1],
                fastSecPerKm = if (k == edges.size) null else edges[k]
            )
        }
    }

    /** The band of a pace (s/km) under [limits]. */
    fun routePaceBand(secPerKm: Double, limits: List<RoutePaceBandLimit>): RoutePaceBand =
        limits.firstOrNull { it.fastSecPerKm == null || secPerKm > it.fastSecPerKm }?.band ?: limits.last().band

    private class Part(val pace: Double, val w: Double, val s: Int)

    /** Per stretch s (points s, s+1): moving or not and its raw pace; cumulative moving distance / time per point. */
    private class Stretches(d: List<Double>, t: List<Double>) {
        val count = d.size - 1
        val moving = BooleanArray(count)
        val rawPace = DoubleArray(count)
        val md = DoubleArray(d.size)
        val mt = DoubleArray(d.size)

        init {
            for (s in 0 until count) {
                val dd = d[s + 1] - d[s]
                val dt = t[s + 1] - t[s]
                val isMoving = dt > 0 && dd / dt >= ROUTE_MIN_MOVING_SPEED_MPS
                moving[s] = isMoving
                rawPace[s] = if (isMoving) dt / dd * 1000 else 0.0
                md[s + 1] = md[s] + if (isMoving) dd else 0.0
                mt[s + 1] = mt[s] + if (isMoving) dt else 0.0
            }
        }

        val total: Double get() = md[count]

        /** Distance-weighted median of the moving paces overlapping [lo, hi], gathered outward from stretch [s]. */
        fun medianPace(s: Int, lo: Double, hi: Double): Double {
            val parts = ArrayList<Part>()
            fun add(j: Int) {
                val w = min(hi, md[j + 1]) - max(lo, md[j])
                if (moving[j] && w > 0) parts += Part(rawPace[j], w, j)
            }
            var j = s
            while (j >= 0 && md[j + 1] > lo) add(j--)
            j = s + 1
            while (j < count && md[j] < hi) add(j++)
            parts.sortWith(compareBy<Part> { it.pace }.thenBy { it.s })
            var weight = 0.0
            for (p in parts) weight += p.w
            var acc = 0.0
            for (p in parts) {
                acc += p.w
                if (acc >= weight / 2) return p.pace
            }
            return parts.last().pace
        }

        /** The band of every stretch; a non-moving one takes the band before it (the first moving band at the start). */
        fun bands(limits: List<RoutePaceBandLimit>): List<RoutePaceBand> {
            val width = min(ROUTE_PACE_WINDOW_M, total)
            val bands = arrayOfNulls<RoutePaceBand>(count)
            for (s in 0 until count) {
                if (!moving[s]) continue
                val centre = (md[s] + md[s + 1]) / 2
                val lo = min(max(centre - width / 2, 0.0), total - width)
                bands[s] = routePaceBand(toFixed(medianPace(s, lo, lo + width), 1), limits)
            }
            var carry: RoutePaceBand = bands.first { it != null }!!
            return bands.map { b ->
                if (b != null) carry = b
                carry
            }
        }
    }

    /**
     * The line cut into runs of points that share a pace band (`slow` + Daniels E/M/T/I/R). A stretch moves when
     * time passes and it covers distance at [ROUTE_MIN_MOVING_SPEED_MPS] or more; its pace is the distance-weighted
     * median of the moving paces over [ROUTE_PACE_WINDOW_M] of moving distance centred on it, rounded to 0.1 s/km.
     * A non-moving stretch takes the band before it, so a pause never creates a band. Mirrors
     * route-track.ts#routePaceSegments.
     */
    fun routePaceSegments(track: RouteTrack, paces: DanielsPaces): List<RoutePaceSegment> {
        val clean = cleanRouteTrack(track)
        val points = clean.points
        val d = clean.distanceM
        if (points.size < 2) return emptyList()
        val st = Stretches(d, clean.timeSec)
        if (st.total <= 0) return emptyList()
        val bands = st.bands(routePaceBandLimits(paces))

        val segments = ArrayList<RoutePaceSegment>()
        var start = 0
        for (s in 0 until st.count) {
            if (s < st.count - 1 && bands[s + 1] == bands[s]) continue
            val end = s + 1
            val dist = st.md[end] - st.md[start]
            val sec = st.mt[end] - st.mt[start]
            segments += RoutePaceSegment(
                band = bands[s],
                startIndex = start,
                endIndex = end,
                points = points.subList(start, end + 1).toList(),
                distanceM = toFixed(d[end] - d[start], 1),
                movingSec = toFixed(sec, 1),
                secPerKm = if (dist > 0) toFixed(sec / dist * 1000, 1) else null
            )
            start = end
        }
        return segments
    }

    /**
     * The part of a track the privacy trim (MAP-003) keeps, for pace colours on a trimmed map (MAP-012): the track
     * is cleaned ([cleanRouteTrack]), its points are exactly [Polyline.trimRoute] of them and the distance and time
     * of the two new ends are interpolated by the same along-line fraction (1 decimal). Interior points keep their own
     * distance and time, so distances stay those of the activity. [metres] <= 0 (or not finite) is Off: [track] as it
     * is. Null when nothing is left to draw. Mirrors route-track.ts#trimRouteTrack.
     */
    fun trimRouteTrack(track: RouteTrack, metres: Double): RouteTrack? {
        if (!(metres > 0) || !metres.isFinite()) return track
        val clean = cleanRouteTrack(track)
        val points = clean.points
        val d = clean.distanceM
        val t = clean.timeSec
        val kept = Polyline.trimRoute(points, metres)
        if (kept.size < 2) return null
        val n = points.size
        val cum = DoubleArray(n)
        for (i in 1 until n) cum[i] = cum[i - 1] + Polyline.gpsDistanceM(points[i - 1], points[i])
        val total = cum[n - 1]

        fun at(x: Double): Pair<Double, Double> {
            var j = 1
            while (j < n - 1 && cum[j] < x) j++
            val span = cum[j] - cum[j - 1]
            val f = if (span > 0) (x - cum[j - 1]) / span else 0.0
            return toFixed(d[j - 1] + (d[j] - d[j - 1]) * f, 1) to toFixed(t[j - 1] + (t[j] - t[j - 1]) * f, 1)
        }
        val lo = metres
        val hi = total - metres
        val (d0, t0) = at(lo)
        val (d1, t1) = at(hi)
        val distanceM = arrayListOf(d0)
        val timeSec = arrayListOf(t0)
        for (i in 0 until n) {
            if (cum[i] > lo && cum[i] < hi) {
                distanceM += d[i]
                timeSec += t[i]
            }
        }
        distanceM += d1
        timeSec += t1
        return RouteTrack(kept, distanceM, timeSec)
    }

    /**
     * The split markers to show on a trimmed map (MAP-012): [routeSplitMarkers] of the whole track (numbers and split
     * times are those of the run), keeping only those on the part [trimRouteTrack] keeps (distance within its first
     * and last distance, inclusive). Off: every marker; nothing left: none. Mirrors route-track.ts#trimmedRouteSplitMarkers.
     */
    fun trimmedRouteSplitMarkers(track: RouteTrack, unit: RouteSplitUnit, metres: Double): List<RouteSplitMarker> {
        val markers = routeSplitMarkers(track, unit)
        if (!(metres > 0) || !metres.isFinite()) return markers
        val kept = trimRouteTrack(track, metres) ?: return emptyList()
        val from = kept.distanceM.first()
        val to = kept.distanceM.last()
        return markers.filter { it.distanceM >= from && it.distanceM <= to }
    }
}
