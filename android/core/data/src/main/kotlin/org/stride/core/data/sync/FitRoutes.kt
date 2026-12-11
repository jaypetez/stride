package org.stride.core.data.sync

import org.stride.core.garmin.fit.FitActivity
import org.stride.core.model.ActivityRoute
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline

/**
 * Turns a decoded FIT file's GPS fixes into the route Room stores (MAP-010).
 *
 * All route maths is core:science's [Polyline]: it drops bad fixes, simplifies the line to at most
 * [Polyline.ROUTE_MAX_POINTS] points and encodes it. This only lines the kept points back up with the
 * records they came from, so each stored point carries its elapsed time and cumulative distance
 * (for km markers and pace segments, MAP-002).
 */
object FitRoutes {
    /** The stored route of [fit], or null when it has no usable GPS (treadmill, indoor, or under two good fixes). */
    fun from(fit: FitActivity): ActivityRoute? {
        val positions = fit.positions ?: return null
        val streams = fit.streams
        // Records with a fix, in time order (FitParser already sorted them).
        val records = (0 until positions.size).filter { positions.latDeg[it].isFinite() && positions.lngDeg[it].isFinite() }
        val points = records.map { LatLng(positions.latDeg[it], positions.lngDeg[it]) }
        val route = Polyline.routeFromPoints(points, timesSec = records.map { streams.timeSec[it] }) ?: return null
        val kept = alignToFixes(route.points, points) ?: return null
        val recordOf = IntArray(kept.size) { records[kept[it]] }
        return ActivityRoute(
            activityId = streams.activityId,
            polyline = Polyline.encode(route.points),
            timeSec = DoubleArray(recordOf.size) { streams.timeSec[recordOf[it]] },
            distanceM = streams.distanceM?.let { d -> DoubleArray(recordOf.size) { d[recordOf[it]] } }
        )
    }

    /**
     * The index in [fixes] of each point of [simplified], which is an in-order subsequence of [fixes] after the
     * engine snapped them (the engine's own [Polyline.cleanGpsFixes] snaps each candidate here too). Null if a
     * point can't be found, which would mean the engine's contract changed.
     */
    internal fun alignToFixes(simplified: List<LatLng>, fixes: List<LatLng>): IntArray? {
        val out = IntArray(simplified.size)
        var j = 0
        simplified.forEachIndexed { k, target ->
            while (j < fixes.size && Polyline.cleanGpsFixes(listOf(fixes[j])).singleOrNull() != target) j++
            if (j == fixes.size) return null
            out[k] = j++
        }
        return out
    }
}
