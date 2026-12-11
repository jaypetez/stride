package org.stride.spike

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sqrt

/*
 * THROWAWAY spike copy of the parts of android/core/science vdot/Vdot.kt and util/Js.kt that
 * Daniels.kt needs, made multiplatform (IOS-001). The real move is IOS-010/011/012.
 */

private const val A = 0.000104
private const val B = 0.182258
private const val C = -4.6

fun percentVo2Max(timeMin: Double): Double = 0.8 + 0.1894393 * exp(-0.012778 * timeMin) + 0.2989558 * exp(-0.1932605 * timeMin)

fun vo2FromVelocity(vMetersPerMin: Double): Double = C + B * vMetersPerMin + A * vMetersPerMin * vMetersPerMin

fun vdotFromEffort(distanceM: Double, timeSec: Double): Double {
    if (distanceM <= 0 || timeSec <= 0) return 0.0
    val timeMin = timeSec / 60
    val vMetersPerMin = distanceM / timeMin
    return vo2FromVelocity(vMetersPerMin) / percentVo2Max(timeMin)
}

fun velocityAtPercentVo2(vdot: Double, pct: Double): Double {
    val target = pct * vdot
    val disc = B * B - 4 * A * (C - target)
    if (disc < 0) return 0.0
    return (-B + sqrt(disc)) / (2 * A)
}

fun predictRaceTimeSec(vdot: Double, distanceM: Double): Double {
    if (vdot <= 0 || distanceM <= 0) return 0.0
    var lo = 60.0
    var hi = 6 * 3600.0
    repeat(60) {
        val mid = (lo + hi) / 2
        if (vdotFromEffort(distanceM, mid) > vdot) lo = mid else hi = mid
    }
    return (lo + hi) / 2
}

/**
 * Stub of util/Js.kt `jsRound` on kotlin.math only: JS `Math.round`, ties toward +Infinity.
 * (`floor(x + 0.5)` is wrong for 0.49999999999999994, so compare against the floor instead.)
 */
internal fun jsRound(x: Double): Double {
    if (x.isNaN() || x.isInfinite()) return x
    val f = floor(x)
    return if (x - f >= 0.5) f + 1 else f
}
