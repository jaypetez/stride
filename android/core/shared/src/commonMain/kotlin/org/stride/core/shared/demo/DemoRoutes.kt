package org.stride.core.shared.demo

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt
import org.stride.core.model.SportType
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline

/**
 * Synthetic demo GPS routes (MAP-004): the Kotlin twin of `packages/core/src/demo/routes.ts`.
 *
 * The routes are **made up**: loops and out-and-backs around an invented park ("Larkfield Park", which does not
 * exist), drawn from a fixed table of path vertices in metres. They are not anyone's real run, and none starts at a
 * home: every route starts and ends at the park gate. `contracts/science-golden/demo-season.json` pins the route of
 * every demo run, and a TypeScript test replays each `(seq, distanceM)` there, so web, Android and iOS draw the same
 * line. To keep both engines bit-identical the geometry uses only `+ - * /`, `sqrt`, `floor` and `%` (no
 * trigonometry), a 32-bit xorshift for the GPS jitter, then MAP-001's [Polyline.simplifyRoute] and [Polyline.encode].
 */
object DemoRoutes {
    /** The park gate every demo route starts from: invented coordinates, not a real address. */
    val PARK_GATE = LatLng(51.4642, -0.1586)

    /** Metres per degree of latitude at the park (a constant, so no trigonometry runs). */
    const val M_PER_DEG_LAT = 111_257.0

    /** Metres per degree of longitude at the park's latitude (111 320 x cos 51.46 deg). */
    const val M_PER_DEG_LNG = 69_365.0

    /** A fix is sampled about every this many metres along the route before simplification. */
    const val STEP_M = 20.0

    /** GPS jitter: each fix moves up to this many metres east and north. */
    const val JITTER_M = 3.0

    /** At or above this distance a run takes a long route (the river path or the lake loop). */
    const val LONG_RUN_M = 15_000.0

    /** Runs shorter than this get no route. */
    const val MIN_ROUTE_M = 200.0

    /** One path in the invented park, as `[east, north]` metre pairs from the gate. */
    class Path(val name: String, val loop: Boolean, val vertices: List<Pair<Int, Int>>)

    private fun path(name: String, loop: Boolean, vararg xy: Int) = Path(name, loop, xy.toList().chunked(2) { (x, y) -> x to y })

    /** The park's paths: fixed integer vertices, identical to `DEMO_PATHS` in TypeScript. */
    val PATHS: List<Path> = listOf(
        path(
            "Park perimeter loop", true,
            0, 0, 360, 0, 395, 9, 421, 35, 430, 70, 430, 310, 421, 345, 395, 371,
            360, 380, -360, 380, -395, 371, -421, 345, -430, 310, -430, 70, -421, 35,
            -395, 9, -360, 0
        ),
        path(
            "Meadow loop", true,
            0, 0, -303, -41, -183, 92, -147, 257, -103, 362, 16, 439, 136, 560,
            151, 714, 68, 848, -48, 953, -183, 1028, -339, 1038, -480, 990, -599, 963,
            -755, 993, -956, 993, -1094, 882, -1089, 708, -1008, 560, -954, 445,
            -923, 328, -857, 217, -755, 127, -635, 34
        ),
        path(
            "Lake loop", true,
            0, 0, 120, -10, 240, 10, 330, 40, 426, 183, 377, 276, 354, 372, 372, 467,
            441, 554, 554, 630, 694, 691, 838, 734, 976, 757, 1108, 758, 1245, 738,
            1389, 697, 1530, 638, 1648, 564, 1723, 477, 1747, 384, 1727, 288, 1680, 193,
            1619, 106, 1543, 30, 1444, -31, 1311, -74, 1148, -97, 972, -98, 807, -78,
            670, -37, 567, 22, 489, 96, 426, 183, 240, 10, 120, -10
        ),
        path(
            "River path out-and-back", false,
            0, 0, 0, -120, 60, -210, 360, -281, 660, -331, 960, -351, 1260, -341,
            1560, -317, 1860, -295, 2160, -291, 2460, -307, 2760, -334, 3060, -354,
            3360, -350, 3660, -313, 3960, -250, 4260, -177, 4560, -115, 4860, -79,
            5160, -76, 5460, -94, 5760, -118, 6060, -130, 6360, -122, 6660, -97,
            6960, -70, 7260, -60, 7560, -80, 7860, -132, 8160, -203, 8460, -273,
            8760, -322, 9060, -341, 9360, -332, 9660, -309, 9960, -291, 10260, -292,
            10560, -312, 10860, -342, 11160, -363, 11460, -358, 11760, -321, 12060, -257
        )
    )

    /** True for a sport run outdoors with GPS; treadmill runs and other sports get no route. */
    fun isOutdoorRun(sport: SportType): Boolean = sport == SportType.RUN || sport == SportType.TRAIL_RUN

    /** Index into [PATHS] of the path the run with this [seq] and distance takes. */
    fun pathIndex(seq: Int, distanceM: Double): Int {
        val s = abs(seq)
        if (distanceM >= LONG_RUN_M) return if (s % 2 == 0) 3 else 2
        return s % PATHS.size
    }

    /** xorshift32 over 32-bit integers, the same sequence as the TypeScript `jitterSource`. */
    private class Jitter(seq: Int) {
        private var state = (seq * GOLDEN_GAMMA + JITTER_OFFSET).let { if (it == 0) 1 else it }

        fun next(): Double {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            return (state.toLong() and 0xffffffffL).toDouble() / 4_294_967_296.0
        }
    }

    private const val GOLDEN_GAMMA = -0x61c8864f // 0x9e3779b1 as a signed Int
    private const val JITTER_OFFSET = 0x6d2b79f5

    private fun pointAlong(xs: DoubleArray, ys: DoubleArray, cumulative: DoubleArray, along: Double): Pair<Double, Double> {
        val last = xs.lastIndex
        if (along <= 0) return xs[0] to ys[0]
        if (along >= cumulative[last]) return xs[last] to ys[last]
        var i = 1
        while (cumulative[i] < along) i++
        val seg = cumulative[i] - cumulative[i - 1]
        val f = if (seg > 0) (along - cumulative[i - 1]) / seg else 0.0
        return (xs[i - 1] + (xs[i] - xs[i - 1]) * f) to (ys[i - 1] + (ys[i] - ys[i - 1]) * f)
    }

    /**
     * The raw (unsimplified) synthetic GPS fixes of a demo run: its path from [pathIndex], scaled so the route
     * measures [distanceM], sampled about every [STEP_M] metres with a few metres of jitter. A loop is run in whole
     * laps (scaled to fit); an out-and-back turns at half the distance. Empty below [MIN_ROUTE_M].
     */
    fun points(seq: Int, distanceM: Double): List<LatLng> {
        if (!distanceM.isFinite() || distanceM < MIN_ROUTE_M) return emptyList()
        val path = PATHS[pathIndex(seq, distanceM)]
        val vertices = if (path.loop) path.vertices + path.vertices.first() else path.vertices
        val xs = DoubleArray(vertices.size) { vertices[it].first.toDouble() }
        val ys = DoubleArray(vertices.size) { vertices[it].second.toDouble() }
        val cumulative = DoubleArray(vertices.size)
        for (i in 1 until vertices.size) {
            val dx = xs[i] - xs[i - 1]
            val dy = ys[i] - ys[i - 1]
            cumulative[i] = cumulative[i - 1] + sqrt(dx * dx + dy * dy)
        }
        val length = cumulative.last()

        val scale: Double
        val at: (Double) -> Double
        if (path.loop) {
            val laps = maxOf(1.0, floor(distanceM / length + 0.5))
            scale = distanceM / (laps * length)
            val lap = length * scale
            at = { s -> (if (s >= distanceM) lap else s % lap) / scale }
        } else {
            val half = distanceM / 2
            scale = if (half > length) half / length else 1.0
            at = { s -> (if (s <= half) s else distanceM - s) / scale }
        }

        val steps = maxOf(2.0, floor(distanceM / STEP_M))
        val random = Jitter(seq)
        val out = ArrayList<LatLng>(steps.toInt() + 1)
        var k = 0.0
        while (k <= steps) {
            val s = (k * distanceM) / steps
            val (x, y) = pointAlong(xs, ys, cumulative, at(s))
            val jx = (random.next() - 0.5) * 2 * JITTER_M
            val jy = (random.next() - 0.5) * 2 * JITTER_M
            out += LatLng(PARK_GATE.lat + (y * scale + jy) / M_PER_DEG_LAT, PARK_GATE.lng + (x * scale + jx) / M_PER_DEG_LNG)
            k += 1.0
        }
        return out
    }

    /**
     * The encoded polyline of a demo run's route: [points] simplified with MAP-001's defaults, or null when the run
     * is too short for one. Deterministic in `(seq, distanceM)` and identical to the TypeScript `demoRoute`.
     */
    fun polyline(seq: Int, distanceM: Double): String? {
        val simplified = Polyline.simplifyRoute(points(seq, distanceM))
        return if (simplified.size < 2) null else Polyline.encode(simplified)
    }
}
