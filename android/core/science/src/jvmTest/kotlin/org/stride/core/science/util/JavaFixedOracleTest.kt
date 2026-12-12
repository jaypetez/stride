package org.stride.core.science.util

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * JVM-only oracle (IOS-042): [formatFixed] against `String.format(Locale.ROOT, "%.Nf", x)`, the call Android's
 * display formatting makes, on seeded doubles. iOS prints every distance, pace and percentage through
 * [formatFixed], so the bar is zero differences.
 */
class JavaFixedOracleTest {
    private val failures = mutableListOf<String>()

    private fun check(x: Double, decimals: Int) {
        val ours = formatFixed(x, decimals)
        val java = "%.${decimals}f".format(Locale.ROOT, x)
        if (ours != java) failures += "formatFixed(${x.toRawBits()}=$x, $decimals): $ours != $java"
    }

    private fun sample(rnd: Random): Double {
        val sign = if (rnd.nextInt(5) == 0) -1.0 else 1.0
        return sign * when (rnd.nextInt(6)) {
            // Distances in metres over 1000 or a mile, as the runs list divides them.
            0 -> rnd.nextLong(0, 100_000).toDouble() / if (rnd.nextBoolean()) 1000.0 else 1609.344

            // Decimal "ties" that are not exact in binary: n.dd5 style.
            1 -> ("${rnd.nextInt(0, 100_000)}." + "${rnd.nextInt(0, 1000)}".padStart(3, '0') + "5").toDouble()

            // Engine-like magnitudes: loads, heart rates, efficiency factors, percentages.
            2 -> rnd.nextDouble(0.0, 1000.0)

            3 -> rnd.nextDouble(0.0, 1.0) * Math.pow(10.0, rnd.nextInt(-12, 16).toDouble())

            // Short decimals, as typed or as toFixed produces them.
            4 -> rnd.nextLong(0, 10_000_000).toDouble() / Math.pow(10.0, rnd.nextInt(0, 8).toDouble())

            // Any finite bit pattern.
            else -> Double.fromBits(rnd.nextLong() and Long.MAX_VALUE).takeIf { it.isFinite() } ?: 1.0
        }
    }

    @Test
    fun matchesJavaFormatOnEdgesAndSeededDoubles() {
        val edges = listOf(
            0.0, -0.0, 0.5, -0.5, 1.5, 2.5, -2.5, 0.49999999999999994, 1.005, 2.675, 10.005, 0.045, -0.001, 9.995,
            99.995, 999.9999, 1e-7, 1e21, 123456789.125, 4.35, 0.1, 0.2, 0.3, Double.MIN_VALUE, Double.MAX_VALUE,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY
        )
        for (x in edges) {
            for (d in 0..6) check(x, d)
        }
        val rnd = Random(20261212)
        repeat(300_000) {
            check(sample(rnd), rnd.nextInt(0, 4))
            if (failures.size > 20) fail(failures.joinToString("\n"))
        }
        assertEquals(emptyList(), failures)
    }
}
