package org.stride.feature.debug

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.stride.core.model.Activity
import org.stride.core.model.ActivityRoute
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DataSource
import org.stride.core.model.Lap
import org.stride.core.model.SportType
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.shared.demo.DemoActivity
import org.stride.core.shared.demo.DemoRoutes

/** Part of a run: [seconds] or [meters] at [speedMps], with the heart rate heading to [hrFraction] of the maximum. */
internal data class Segment(val speedMps: Double, val hrFraction: Double, val seconds: Double? = null, val meters: Double? = null)

/** What a simulated run is, besides its segments. */
internal data class RunSpec(
    val id: Long,
    val name: String,
    val startEpochSec: Long,
    val sport: SportType = SportType.RUN,
    val race: Boolean = false,
    /** Keep the samples, laps and route; without them the run is a summary only, as an old synced run is. */
    val detailed: Boolean = true,
    /** Which of the park's paths the route takes. */
    val routeSeq: Int = 0
)

/** A simulated run and, when it has one, its route with times and distances. */
internal class SimulatedRun(val demo: DemoActivity, val route: ActivityRoute?)

/** Turns segments into 5-second samples; the summary, laps and route all come from those samples, so they agree. */
internal object RunSimulator {
    const val MAX_HR = 189.0
    const val ZONE = "Europe/London"
    private const val SAMPLE_SEC = 5
    private const val LAP_M = 1000.0

    /** Rolling ground: height either side of the middle, and metres from one top to the next. */
    private class Terrain(val amplitudeM: Double, val periodM: Double) {
        fun altitude(d: Double) = BASE_ALTITUDE_M + amplitudeM * sin(2 * PI * d / periodM)

        fun grade(d: Double) = amplitudeM * 2 * PI / periodM * cos(2 * PI * d / periodM)
    }

    private const val BASE_ALTITUDE_M = 60.0
    private val ROAD = Terrain(amplitudeM = 9.0, periodM = 2_300.0)
    private val TRAIL = Terrain(amplitudeM = 32.0, periodM = 2_900.0)
    private val FLAT = Terrain(amplitudeM = 0.0, periodM = 1_000.0)

    private class Samples {
        val time = ArrayList<Double>()
        val hr = ArrayList<Double>()
        val speed = ArrayList<Double>()
        val distance = ArrayList<Double>()
        val altitude = ArrayList<Double>()
        val cadence = ArrayList<Double>()
        var totalM = 0.0
        var totalSec = 0
    }

    fun run(spec: RunSpec, segments: List<Segment>, random: Random): SimulatedRun {
        val terrain = when (spec.sport) {
            SportType.TREADMILL_RUN -> FLAT
            SportType.TRAIL_RUN -> TRAIL
            else -> ROAD
        }
        val s = sample(segments, terrain, random)
        val duration = s.totalSec.toDouble()
        val indoor = spec.sport == SportType.TREADMILL_RUN
        val activity = Activity(
            id = spec.id,
            name = spec.name,
            sport = spec.sport,
            startEpochSec = spec.startEpochSec,
            timeZone = ZONE,
            durationSec = duration,
            movingTimeSec = duration,
            distanceM = s.totalM.round(1),
            elevationGainM = if (indoor) 0.0 else gain(s.altitude, s.altitude.indices).round(1),
            avgHr = s.hr.average().round(1),
            maxHr = s.hr.max(),
            avgSpeedMps = (s.totalM / duration).round(3),
            maxSpeedMps = s.speed.max(),
            avgCadenceSpm = s.cadence.average().round(1),
            calories = (s.totalM / 1000 * 72).round(0),
            source = DataSource.DEMO,
            hasStreams = spec.detailed,
            isRaceFlagged = spec.race
        )
        if (!spec.detailed) return SimulatedRun(DemoActivity(activity, emptyList(), null), null)
        val streams = ActivityStreams(
            activityId = spec.id,
            timeSec = s.time.toDoubleArray(),
            heartRate = s.hr.toDoubleArray(),
            speedMps = s.speed.toDoubleArray(),
            distanceM = s.distance.toDoubleArray(),
            altitudeM = if (indoor) null else s.altitude.toDoubleArray(),
            cadenceSpm = s.cadence.toDoubleArray()
        )
        val route = if (indoor) null else route(spec, s)
        return SimulatedRun(DemoActivity(activity, laps(spec.id, s, indoor), streams, route?.polyline), route)
    }

    private fun sample(segments: List<Segment>, terrain: Terrain, random: Random): Samples {
        val s = Samples()
        var hr = 96.0
        var wobble = 0.0
        for (segment in segments) {
            // A segment ends by time when it has one, else by distance.
            val endSec = segment.seconds?.let { s.totalSec + it } ?: Double.MAX_VALUE
            val endM = segment.meters?.takeIf { segment.seconds == null }?.let { s.totalM + it } ?: Double.MAX_VALUE
            while (s.totalSec < endSec && s.totalM < endM) {
                // Pace drifts around the target instead of jumping every sample, and hills slow it.
                wobble = wobble * 0.92 + random.nextDouble(-0.012, 0.012)
                val v = (segment.speedMps * (1 + wobble) * (1 - 2.5 * terrain.grade(s.totalM))).coerceAtLeast(0.5)
                // Heart rate lags the effort and drifts up slowly over a long run.
                val target = MAX_HR * segment.hrFraction * (1 + 0.03 * minOf(1.0, s.totalSec / 9_000.0))
                hr = (hr + (target - hr) * 0.11 + random.nextDouble(-0.9, 0.9)).coerceIn(60.0, MAX_HR - 1)
                s.time += s.totalSec.toDouble()
                s.hr += hr.round(0)
                s.speed += v.round(3)
                s.distance += s.totalM.round(1)
                s.altitude += terrain.altitude(s.totalM).round(1)
                s.cadence += (164 + 11 * (v - 2.8) + random.nextDouble(-1.5, 1.5)).coerceIn(100.0, 200.0).round(0)
                s.totalM += v * SAMPLE_SEC
                s.totalSec += SAMPLE_SEC
            }
        }
        return s
    }

    private fun laps(id: Long, s: Samples, indoor: Boolean): List<Lap> {
        val laps = ArrayList<Lap>()
        var from = 0
        for (i in s.distance.indices) {
            val last = i == s.distance.lastIndex
            if (i == from || (s.distance[i] - s.distance[from] < LAP_M && !last)) continue
            val range = from..i
            val seconds = s.time[i] - s.time[from]
            val meters = s.distance[i] - s.distance[from]
            laps += Lap(
                activityId = id,
                index = laps.size,
                startOffsetSec = s.time[from],
                durationSec = seconds,
                distanceM = meters.round(1),
                avgHr = range.map { s.hr[it] }.average().round(1),
                maxHr = range.maxOf { s.hr[it] },
                avgSpeedMps = (meters / seconds).round(3),
                elevationGainM = if (indoor) null else gain(s.altitude, range).round(1),
                avgCadenceSpm = range.map { s.cadence[it] }.average().round(1)
            )
            from = i
        }
        return laps
    }

    private fun gain(altitude: List<Double>, range: IntRange): Double =
        (range.first + 1..range.last).sumOf { (altitude[it] - altitude[it - 1]).coerceAtLeast(0.0) }

    /**
     * The run's line through the demo's invented park ([DemoRoutes]) with the time and distance at each kept point, as a
     * route from a FIT file has. Trail runs take the same paths turned a quarter, so they look like another place.
     */
    private fun route(spec: RunSpec, s: Samples): ActivityRoute? {
        val raw = DemoRoutes.points(spec.routeSeq, s.totalM)
        if (raw.size < 2) return null
        val points = if (spec.sport == SportType.TRAIL_RUN) raw.map(::quarterTurn) else raw
        val kept = Polyline.simplifyRouteIndices(points)
        if (kept.size < 2) return null
        val step = s.totalM / (points.size - 1)
        val distances = DoubleArray(kept.size) { kept[it] * step }
        var i = 0
        val times = DoubleArray(kept.size) { k ->
            while (i < s.distance.lastIndex && s.distance[i + 1] <= distances[k]) i++
            s.time[i] + if (s.speed[i] > 0) (distances[k] - s.distance[i]) / s.speed[i] else 0.0
        }
        return ActivityRoute(spec.id, Polyline.encode(kept.map { points[it] }), times, distances)
    }

    private fun quarterTurn(p: LatLng): LatLng {
        val north = (p.lat - DemoRoutes.PARK_GATE.lat) * DemoRoutes.M_PER_DEG_LAT
        val east = (p.lng - DemoRoutes.PARK_GATE.lng) * DemoRoutes.M_PER_DEG_LNG
        val gate = DemoRoutes.PARK_GATE
        return LatLng(gate.lat + east / DemoRoutes.M_PER_DEG_LAT, gate.lng - north / DemoRoutes.M_PER_DEG_LNG)
    }
}

internal fun Double.round(decimals: Int): Double {
    var scale = 1.0
    repeat(decimals) { scale *= 10 }
    return (this * scale).roundToInt() / scale
}
