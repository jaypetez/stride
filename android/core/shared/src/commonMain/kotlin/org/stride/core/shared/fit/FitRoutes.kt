package org.stride.core.shared.fit

import org.stride.core.model.ActivityRoute
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline

/**
 * Turns a decoded FIT file's GPS fixes into the route both apps store (MAP-010): Android's Room `activity_route`
 * and, through the iOS facade's `fitActivity` (MAP-020), the GRDB table that mirrors it.
 *
 * All route maths is core:science's [Polyline]: it drops bad fixes, simplifies the line to at most
 * [Polyline.ROUTE_MAX_POINTS] points and encodes it. [Polyline.simplifyRouteIndices] says which records
 * survived, so each stored point carries its own record's elapsed time and cumulative distance, copied
 * from the streams and not recomputed (for km markers and pace segments, MAP-002). The same shape as
 * web's stored route (MAP-030): an encoded polyline plus distance/time arrays aligned 1:1 with its points.
 */
object FitRoutes {
    /** The stored route of [fit], or null when it has no usable GPS (treadmill, indoor, or under two good fixes). */
    fun from(fit: FitActivity): ActivityRoute? {
        val positions = fit.positions ?: return null
        val streams = fit.streams
        val points = List(positions.size) { LatLng(positions.latDeg[it], positions.lngDeg[it]) }
        val times = streams.timeSec.toList()
        val route = Polyline.routeFromPoints(points, timesSec = times) ?: return null
        val kept = Polyline.simplifyRouteIndices(points, timesSec = times)
        check(kept.size == route.points.size) { "simplifyRouteIndices and routeFromPoints disagree" }
        return ActivityRoute(
            activityId = streams.activityId,
            polyline = Polyline.encode(route.points),
            timeSec = DoubleArray(kept.size) { streams.timeSec[kept[it]] },
            distanceM = streams.distanceM?.let { d -> DoubleArray(kept.size) { d[kept[it]] } }
        )
    }
}
