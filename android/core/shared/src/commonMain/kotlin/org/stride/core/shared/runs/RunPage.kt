package org.stride.core.shared.runs

import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.model.Lap
import org.stride.core.model.RunFeel
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.ProjectedRoute
import org.stride.core.science.route.Route
import org.stride.core.science.route.RoutePaceBand
import org.stride.core.science.route.RouteTracks
import org.stride.core.science.run.RunLap
import org.stride.core.science.run.runSplits
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.notJudged

/*
 * The whole run page as text and places to draw, for an app that hands its rows over at once (iOS, IOS-130). Android's page
 * is made of the same parts: [RunDetails.build], [streamCharts], [traceRange], [routePositions], [splitPaceBands].
 */

/** The stored columns of a run's metrics that the page shows. */
@Serializable
data class RunPageMetrics(
    val load: Double,
    /** A `LoadMethod` name in any case. */
    val method: String,
    val intensityFactor: Double? = null,
    val efficiencyFactor: Double? = null,
    val decouplingPct: Double? = null,
    /** Seconds per zone with commas between them. */
    val hrZoneSeconds: String? = null
)

/** What is known on [today] of the days a check-in or tired readings asked for less than the plan: the answers and the plan's log. */
class RunPagePast(val kept: CheckInAnswers, val log: PlanDayLog, val today: String)

/** One run as stored. The streams, the route and the saved plan come beside it ([RunPage.build]). */
@Serializable
data class RunPageRequest(
    val activity: Activity,
    val metrics: RunPageMetrics? = null,
    val laps: List<Lap> = emptyList(),
    /** The stored progress of the saved plan. */
    val progress: List<PlanProgressRow> = emptyList(),
    val conditions: RaceConditions? = null,
    val feel: RunFeel? = null,
    /** A race, after the runner's verdicts. */
    val isRace: Boolean = false,
    /** The VDOT the pace colours are judged by; null leaves them out. */
    val vdot: Double? = null,
    /** A check-in rests today or stops training: nothing is said about the next runs. True until it is known. */
    val resting: Boolean = true,
    /** The phone's zone. */
    val zone: String,
    /** "Hide start and finish", in metres. */
    val trimMetres: Int = 0,
    val imperial: Boolean = false
) {
    val units: UnitSystem get() = if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
}

@Serializable
enum class RunFigureKind { DISTANCE, TIME, PACE, HEART_RATE, CLIMB, CADENCE, LOAD, INTENSITY, EFFICIENCY, DECOUPLING }

/** One number as text; the screen names it. [unit] is null where the name says enough. */
@Serializable
data class RunFigure(val kind: RunFigureKind, val value: String, val unit: String? = null)

/** How the load was worked out ([method]: "rtss", "trimp" or "duration"), and the numbers behind it. */
@Serializable
data class RunLoadDetails(val method: String, val figures: List<RunFigure>)

/** One heart-rate zone: its bar next to the longest one, its share and its time. */
@Serializable
data class RunZoneBar(val number: Int, val fraction: Double, val shareText: String, val timeText: String)

/** One lap from the watch. */
@Serializable
data class RunLapRow(val number: Int, val distance: String, val pace: String, val heartRate: String?, val climb: String?)

@Serializable
enum class RunTraceKind { PACE, HEART_RATE, ELEVATION }

@Serializable
data class RunTraceTick(val value: Double, val label: String)

/** One line over the run, a value per drawn moment. */
@Serializable
data class RunTrace(
    val kind: RunTraceKind,
    val unit: String?,
    /** Faster is higher: small values are at the top. */
    val inverted: Boolean,
    /** Kept to the scale: a stop at a crossing is drawn at its edge. Null is a gap. */
    val values: List<Double?>,
    /** What was measured, as text. */
    val texts: List<String?>,
    /** The range without the outliers, the slow, low end first. */
    val from: String,
    val to: String,
    /** They span the whole scale. */
    val ticks: List<RunTraceTick>
)

/** The label of a drawn moment on the time axis. */
@Serializable
data class RunTimeLabel(val index: Int, val text: String)

/** Everything on the run page but its route. */
@Serializable
data class RunPage(
    val activityId: Long,
    val name: String,
    /** The `SportType`'s name. */
    val sport: String,
    val sportLabel: String,
    val isRun: Boolean,
    val isRace: Boolean,
    val startEpochSec: Long,
    val timeZone: String?,
    /** The `DataSource`'s name. */
    val source: String,
    /** The big number: the distance, or the time of an activity without one. */
    val lead: RunFigure,
    val figures: List<RunFigure>,
    val detail: RunDetailModel,
    /** The pace band of each split of [detail]: the route's colours. Empty without one to judge by. */
    val splitBands: List<String>,
    val laps: List<RunLapRow>,
    val zones: List<RunZoneBar>,
    val load: RunLoadDetails?,
    val traces: List<RunTrace>,
    val timeLabels: List<RunTimeLabel>,
    /** "4.20 km · 23:10" for each drawn moment. */
    val moments: List<String>,
    /** The run as a shape, 0 to 1: pace, else heart rate, higher is faster or harder. Null is a gap. */
    val silhouette: List<Double?>
) {
    companion object {
        /** With the [past], the run is not compared with the session of a day that was eased, as on Android's page ([fair]). */
        fun build(request: RunPageRequest, plan: TrainingPlan?, streams: ActivityStreams?, past: RunPagePast? = null): RunPage {
            val rows = request.rows(plan, streams).let { past?.fair(it) ?: it }
            val charts = streams?.let(::streamCharts)
            val traces = charts?.let { runTraces(it, request.units) }.orEmpty()
            val a = request.activity
            return RunPage(
                activityId = a.id,
                name = a.name,
                sport = a.sport.name,
                sportLabel = a.sport.label,
                isRun = a.sport.isRun,
                isRace = request.isRace,
                startEpochSec = a.startEpochSec,
                timeZone = a.timeZone,
                source = a.source.name,
                lead = if (a.distanceM > 0) distance(a, request.units) else time(a),
                figures = figures(a, request.metrics?.load, request.units),
                detail = RunDetails.build(rows, request.units),
                splitBands = splitPaceBands(rows, request.units, request.vdot).map { it.id },
                laps = request.laps.map { lap(it, request.units) },
                zones = zones(request.metrics),
                load = request.metrics?.let(::loadDetails),
                traces = traces,
                timeLabels = if (traces.isEmpty()) emptyList() else timeLabels(charts?.timeSec.orEmpty()),
                moments = if (traces.isEmpty()) emptyList() else charts?.moments(request.units).orEmpty(),
                silhouette = charts?.let(::silhouette).orEmpty()
            )
        }
    }
}

/** The page's rows for [RunDetails]; a zone nobody knows is read as UTC. */
private fun RunPageRequest.rows(plan: TrainingPlan?, streams: ActivityStreams?) = RunDetailRows(
    activity = activity,
    zone = zoneOrNull(zone) ?: TimeZone.UTC,
    streams = streams,
    laps = laps,
    load = metrics?.load,
    plan = plan,
    progress = plan?.let { p -> PlanProgress(p.id, "", progress.filter { it.planId == p.id }.map { it.toModel() }) },
    conditions = conditions?.weather(),
    feel = feel,
    resting = resting
)

/** The rule needs only the page's own run: every other run's session is not on it. */
private fun RunPagePast.fair(rows: RunDetailRows): RunDetailRows =
    rows.fair(kept.notJudged(log, today, listOf(rows.activity), rows.zone), log, today)

/** The pace band of each split of the run page: the same bands as the route's colours. Empty without a [vdot] or splits. */
fun splitPaceBands(rows: RunDetailRows, units: UnitSystem, vdot: Double?): List<RoutePaceBand> {
    if (vdot == null || !rows.activity.sport.isRun) return emptyList()
    val limits = RouteTracks.routePaceBandLimits(danielsPaces(vdot))
    val laps = rows.laps.map { RunLap(it.startOffsetSec, it.durationSec, it.distanceM, it.avgHr) }
    return runSplits(rows.activity.toScience(rows.streams, rows.zone), laps, RunDetails.splitMetres(units))
        .map { RouteTracks.routePaceBand(it.paceSecPerKm, limits) }
}

private fun distance(a: Activity, units: UnitSystem) =
    RunFigure(RunFigureKind.DISTANCE, RunsFormat.distance(a.distanceM, units), RunsFormat.distanceUnit(units))

private fun time(a: Activity) = RunFigure(RunFigureKind.TIME, RunsFormat.duration(a.movingTimeSec ?: a.durationSec))

private const val BPM = "bpm"
private const val SPM = "spm"

/** The numbers under the big one, which has the distance or, without one, the time. */
private fun figures(a: Activity, load: Double?, units: UnitSystem): List<RunFigure> = listOfNotNull(
    time(a).takeIf { a.distanceM > 0 },
    a.avgSpeedMps?.takeIf { a.sport.isRun }
        ?.let { RunFigure(RunFigureKind.PACE, RunsFormat.pace(it, units), RunsFormat.paceUnit(units)) },
    a.avgHr?.let { RunFigure(RunFigureKind.HEART_RATE, RunsFormat.number(it, 0), BPM) },
    a.elevationGainM?.let { metres ->
        val text = RunsFormat.elevation(metres, units)
        RunFigure(RunFigureKind.CLIMB, text.substringBefore(' '), text.substringAfter(' '))
    },
    a.avgCadenceSpm?.let { RunFigure(RunFigureKind.CADENCE, RunsFormat.number(it, 0), SPM) },
    load?.let { RunFigure(RunFigureKind.LOAD, RunsFormat.number(it, 0)) }
)

private fun lap(lap: Lap, units: UnitSystem) = RunLapRow(
    number = lap.index + 1,
    distance = RunsFormat.distance(lap.distanceM, units),
    pace = RunsFormat.pace(lap.avgSpeedMps, units),
    heartRate = lap.avgHr?.let { RunsFormat.number(it, 0) },
    climb = lap.elevationGainM?.let { RunsFormat.elevation(it, units) }
)

private fun zones(metrics: RunPageMetrics?): List<RunZoneBar> = RunsView.zoneBars(metrics?.hrZoneSeconds)
    .map { RunZoneBar(it.zoneNumber, it.fraction, RunsFormat.percent(it.share), RunsFormat.durationShort(it.seconds)) }

private fun loadDetails(m: RunPageMetrics) = RunLoadDetails(
    m.method.lowercase(),
    listOfNotNull(
        RunFigure(RunFigureKind.LOAD, RunsFormat.number(m.load, 0)),
        m.intensityFactor?.let { RunFigure(RunFigureKind.INTENSITY, RunsFormat.number(it, 2)) },
        m.efficiencyFactor?.let { RunFigure(RunFigureKind.EFFICIENCY, RunsFormat.number(it, 2)) },
        m.decouplingPct?.let { RunFigure(RunFigureKind.DECOUPLING, RunsFormat.number(it), "%") }
    )
)

// ---- The lines over the run -----------------------------------------------------------------------------------------

private const val METRES_PER_KM = 1000.0
private const val METRES_PER_MILE = 1609.344
private const val FEET_PER_METRE = 3.28084

/** Between the labels of a scale, in what the runner reads: seconds per km or mile, beats, metres or feet. */
private val PACE_STEPS = listOf(10.0, 20.0, 30.0, 60.0, 120.0, 300.0, 600.0)
private val PLAIN_STEPS = listOf(5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0)
private const val MAX_TRACE_TICKS = 4

private fun runTraces(charts: StreamCharts, units: UnitSystem): List<RunTrace> {
    val unitKm = if (units == UnitSystem.IMPERIAL) METRES_PER_MILE / METRES_PER_KM else 1.0
    val height = if (units == UnitSystem.IMPERIAL) FEET_PER_METRE else 1.0
    return listOfNotNull(
        charts.paceSecPerKm?.trace(RunTraceKind.PACE, RunsFormat.paceUnit(units), Scale(MIN_PACE_SPAN_SEC, PACE_STEPS, unitKm)) {
            RunsFormat.paceFromSecPerKm(it, units)
        },
        charts.heartRate?.trace(RunTraceKind.HEART_RATE, BPM, Scale(MIN_HR_SPAN, PLAIN_STEPS, 1.0)) { RunsFormat.number(it, 0) },
        charts.altitudeM?.trace(RunTraceKind.ELEVATION, null, Scale(MIN_CLIMB_SPAN_M, PLAIN_STEPS, height)) {
            RunsFormat.elevation(it, units)
        }
    )
}

/** [shown] turns a stored value into what the runner reads, which the labels are whole [steps] of. */
private class Scale(val minSpan: Double, val steps: List<Double>, val shown: Double) {
    /** At most [MAX_TRACE_TICKS] labels from at or below the start of [range] to at or above its end. */
    fun ticks(range: ClosedFloatingPointRange<Double>, text: (Double) -> String): List<RunTraceTick> {
        fun first(step: Double) = floor(range.start * shown / step).toInt()
        fun last(step: Double) = ceil(range.endInclusive * shown / step).toInt()
        val step = steps.firstOrNull { last(it) - first(it) < MAX_TRACE_TICKS } ?: steps.last()
        return (first(step)..last(step)).map { it * step / shown }.map { RunTraceTick(it, text(it)) }
    }
}

private fun List<Double>.trace(kind: RunTraceKind, unit: String?, scale: Scale, text: (Double) -> String): RunTrace? {
    val range = traceRange(this, scale.minSpan) ?: return null
    // Without the outliers the scale leaves off, and without its padding.
    val told = traceRange(this, 0.0) ?: range
    val inverted = kind == RunTraceKind.PACE
    return RunTrace(
        kind = kind,
        unit = unit,
        inverted = inverted,
        values = map { v -> v.takeIf { it.isFinite() }?.coerceIn(range) },
        texts = map { v -> v.takeIf { it.isFinite() }?.let(text) },
        from = text(if (inverted) told.endInclusive else told.start),
        to = text(if (inverted) told.start else told.endInclusive),
        ticks = scale.ticks(range, text)
    )
}

private fun timeLabels(timeSec: List<Double>): List<RunTimeLabel> =
    listOf(0, timeSec.lastIndex / 2, timeSec.lastIndex).distinct().map { RunTimeLabel(it, RunsFormat.duration(timeSec[it])) }

private fun StreamCharts.moments(units: UnitSystem): List<String> = timeSec.mapIndexed { i, sec ->
    val metres = distanceM?.getOrNull(i)?.takeIf { it.isFinite() }
    listOfNotNull(metres?.let { RunsFormat.distanceWithUnit(it, units) }, RunsFormat.duration(sec)).joinToString(" · ")
}

private fun silhouette(charts: StreamCharts): List<Double?> {
    fun heights(values: List<Double>?, minSpan: Double, height: (Double) -> Double): List<Double?>? {
        val range = values?.let { traceRange(it, minSpan) } ?: return null
        val span = range.endInclusive - range.start
        return values.map { v -> v.takeIf { it.isFinite() }?.let { height((it.coerceIn(range) - range.start) / span) } }
    }
    return heights(charts.paceSecPerKm, MIN_PACE_SPAN_SEC) { 1 - it } ?: heights(charts.heartRate, MIN_HR_SPAN) { it } ?: emptyList()
}

// ---- The route ------------------------------------------------------------------------------------------------------

/** The run's route for every place the page draws it; [positions] are the drawn moments of its lines on it. */
class RunPageRoute(
    /** The whole map. */
    val layers: RunRouteLayers,
    /** As [layers], with few enough markers for the top of the page. */
    val hero: RunRouteLayers,
    /** Null off the shown line; empty when nobody knows when the runner was where. */
    val positions: List<LatLng?>
) {
    /** The [positions] in the frame [RunsView.routeLayersDrawing] draws the line in, in the same order. */
    fun spots(width: Float, height: Float, padding: Float): ProjectedRoute =
        Polyline.project(Route(positions.filterNotNull(), layers.route.bounds), width, height, padding)

    companion object {
        /** So many that they do not cover the line. */
        private const val HERO_MARKERS = 5

        /** Null without a stored route, and when "Hide start and finish" leaves nothing of it. */
        fun build(request: RunPageRequest, route: ActivityRoute, streams: ActivityStreams?): RunPageRoute? {
            val timed = routeWithTimes(route, streams)
            val layers = RunsView.routeLayers(
                timed.polyline,
                timed.distanceM?.toList(),
                timed.timeSec?.toList(),
                request.trimMetres,
                request.imperial,
                request.vdot
            ) ?: return null
            val step = markerStep(layers.markers.size, HERO_MARKERS)
            val positions = streams?.let(::streamCharts)?.let { routePositions(timed, request.trimMetres, it.timeSec) }.orEmpty()
            return RunPageRoute(
                layers = layers,
                hero = layers.copy(markers = layers.markers.filter { it.n % step == 0 }),
                positions = if (positions.any { it != null }) positions else emptyList()
            )
        }
    }
}
