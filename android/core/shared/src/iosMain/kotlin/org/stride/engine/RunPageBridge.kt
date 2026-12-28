package org.stride.engine

import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.ProjectedRoute
import org.stride.core.shared.runs.RunPage
import org.stride.core.shared.runs.RunPagePast
import org.stride.core.shared.runs.RunPageRequest
import org.stride.core.shared.runs.RunPageRoute
import org.stride.core.shared.today.DayReader

/** The run's route for Swift: the layers of the whole map and of the page's top, and the drawn moments on the line. */
class EngineRunPageRoute internal constructor(private val route: RunPageRoute) {
    val layers = EngineRouteLayers(route.layers)
    val hero = EngineRouteLayers(route.hero)

    /** How many drawn moments there are; 0 when nobody knows when the runner was where. */
    val count: Int get() = route.positions.size

    /** Where the runner was at drawn moment [index]; null off the shown line. */
    fun position(index: Int): LatLng? = route.positions.getOrNull(index)

    /** The positions that are not null, in order, in the frame [RunsBridge.routeLayersDrawing] draws the line in. */
    @Throws(Throwable::class)
    fun spots(width: Double, height: Double, padding: Double): ProjectedRoute =
        route.spots(width.toFloat(), height.toFloat(), padding.toFloat())
}

/**
 * The run page for the iOS app (IOS-130; rules as [EngineBridge]): it only forwards to core:shared's [RunPage] and
 * [RunPageRoute]. The page crosses as JSON, decoded by the `StrideEngine` package (`RunPage.swift`).
 */
object RunPageBridge {
    /**
     * The [RunPage] of a [RunPageRequest] with the run's [streams], beside the saved [plan]. With the [log] of the plan's days it
     * is not compared with the session of a day until [today] that the log or the check-ins [kept] name.
     */
    @Throws(Throwable::class)
    fun page(
        requestJson: String,
        plan: TrainingPlan?,
        streams: ActivityStreams?,
        kept: EngineKeptCheckIns,
        log: String?,
        today: String
    ): String {
        val request = wireJson.decodeFromString(RunPageRequest.serializer(), requestJson)
        val past = log?.let { RunPagePast(CheckInAnswersBridge.read(kept), PlanEditBridge.read(it), today) }
        return wireJson.encodeToString(RunPage.serializer(), RunPage.build(request, plan, streams, past))
    }

    /** The run's stored route; null when "Hide start and finish" leaves nothing of it. */
    @Throws(Throwable::class)
    fun route(
        requestJson: String,
        polyline: String,
        timeSec: DoubleArray?,
        distanceM: DoubleArray?,
        streams: ActivityStreams?
    ): EngineRunPageRoute? {
        val request = wireJson.decodeFromString(RunPageRequest.serializer(), requestJson)
        val route = ActivityRoute(request.activity.id, polyline, timeSec, distanceM)
        return RunPageRoute.build(request, route, streams)?.let(::EngineRunPageRoute)
    }

    /** What is said of a run already done has no advice for the next ones: see [DayReader.resting]. */
    fun resting(day: DayReader): Boolean = day.resting

    /** The VDOT pace colours are judged by; null when it is not known. */
    fun currentVdot(day: DayReader): Double? = day.currentVdot
}
