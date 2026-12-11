package org.stride.core.model

/**
 * An activity's stored GPS route (MAP-010): the simplified line plus, per kept point, the elapsed
 * time and cumulative distance that km markers and pace segments (MAP-002) need.
 *
 * - [polyline]: Google encoded polyline, precision 5, already cleaned and simplified by core:science
 *   (`Polyline.routeFromPoints`, at most `Polyline.ROUTE_MAX_POINTS` points). Decode it with `Polyline.route`.
 * - [timeSec]: seconds since the activity's first record, one per decoded point, ascending; null when the
 *   route has no timing (the synthetic demo routes, MAP-004).
 * - [distanceM]: cumulative device distance in metres, one per decoded point (NaN where the record had
 *   none), or null when the file has no distance channel at all.
 * - [size]: the number of points [polyline] decodes to.
 *
 * This is the web's stored route shape (`{ polyline, distanceM?, timeSec? }`, MAP-030/#788): both arrays,
 * when present, align 1:1 with the decoded points.
 */
data class ActivityRoute(
    val activityId: Long,
    val polyline: String,
    val timeSec: DoubleArray?,
    val distanceM: DoubleArray?,
    val size: Int = timeSec?.size ?: distanceM?.size ?: 0
) {
    init {
        require(timeSec == null || timeSec.size == size) { "timeSec must align 1:1 with the route's points" }
        require(distanceM == null || distanceM.size == size) { "distanceM must align 1:1 with the route's points" }
    }

    override fun equals(other: Any?): Boolean = other is ActivityRoute &&
        activityId == other.activityId &&
        polyline == other.polyline &&
        size == other.size &&
        timeSec.contentEquals(other.timeSec) &&
        distanceM.contentEquals(other.distanceM)

    override fun hashCode(): Int {
        var result = activityId.hashCode()
        result = 31 * result + polyline.hashCode()
        result = 31 * result + size
        return result
    }
}
