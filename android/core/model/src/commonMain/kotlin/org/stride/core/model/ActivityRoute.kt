package org.stride.core.model

/**
 * An activity's stored GPS route (MAP-010): the simplified line plus, per kept point, the elapsed
 * time and cumulative distance that km markers and pace segments (MAP-002) need.
 *
 * - [polyline]: Google encoded polyline, precision 5, already cleaned and simplified by core:science
 *   (`Polyline.routeFromPoints`, at most `Polyline.ROUTE_MAX_POINTS` points). Decode it with `Polyline.route`.
 * - [timeSec]: seconds since the activity's first record, one per decoded point, ascending.
 * - [distanceM]: cumulative device distance in metres, one per decoded point (NaN where the record had
 *   none), or null when the file has no distance channel at all.
 */
data class ActivityRoute(
    val activityId: Long,
    val polyline: String,
    val timeSec: DoubleArray,
    val distanceM: DoubleArray?
) {
    /** The number of points in [polyline]. */
    val size: Int get() = timeSec.size

    override fun equals(other: Any?): Boolean = other is ActivityRoute &&
        activityId == other.activityId &&
        polyline == other.polyline &&
        timeSec.contentEquals(other.timeSec) &&
        distanceM.contentEquals(other.distanceM)

    override fun hashCode(): Int {
        var result = activityId.hashCode()
        result = 31 * result + polyline.hashCode()
        result = 31 * result + timeSec.contentHashCode()
        return result
    }
}
