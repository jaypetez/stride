package org.stride.core.science.util

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * JVM-only oracle (IOS-011): the java.math / java.lang.Math implementation Js.kt used before it went
 * multiplatform, kept here verbatim, against the pure-Kotlin one on 1,000,000+ seeded doubles. Any
 * difference would change a golden pace string or plan text, so the bar is zero differences.
 */
class JsNumberOracleTest {
    private fun oracleToFixedString(x: Double, digits: Int): String {
        if (x.isNaN()) return "NaN"
        val negative = x < 0
        val abs = BigDecimal(kotlin.math.abs(x)).setScale(digits, RoundingMode.HALF_UP).toPlainString()
        return if (negative) "-$abs" else abs
    }

    private fun oracleToFixed(x: Double, digits: Int): Double = oracleToFixedString(x, digits).toDouble()

    private fun oracleJsRound(x: Double): Double = if (x.isNaN() || x.isInfinite()) x else Math.round(x).toDouble()

    private fun oracleJsString(n: Double): String = when {
        n.isNaN() -> "NaN"
        n.isInfinite() -> if (n > 0) "Infinity" else "-Infinity"
        n == Math.rint(n) && kotlin.math.abs(n) < 1e21 -> n.toLong().toString()
        else -> BigDecimal(n.toString()).stripTrailingZeros().toPlainString()
    }

    private val failures = mutableListOf<String>()

    private fun check(x: Double, digits: Int) {
        val fs = toFixedString(x, digits)
        val ofs = oracleToFixedString(x, digits)
        if (fs != ofs) failures += "toFixedString(${x.toRawBits()}=$x, $digits): $fs != $ofs"
        val f = toFixed(x, digits)
        val of = oracleToFixed(x, digits)
        if (f.toRawBits() != of.toRawBits()) failures += "toFixed(${x.toRawBits()}=$x, $digits): $f != $of"
        val s = jsString(x)
        val os = oracleJsString(x)
        if (s != os) failures += "jsString(${x.toRawBits()}=$x): $s != $os"
        val r = jsRound(x)
        val or = oracleJsRound(x)
        if (r.toRawBits() != or.toRawBits()) failures += "jsRound(${x.toRawBits()}=$x): $r != $or"
        if (jsRoundLong(x) != Math.round(x)) failures += "jsRoundLong($x): ${jsRoundLong(x)} != ${Math.round(x)}"
    }

    private fun sample(rnd: Random): Double {
        val sign = if (rnd.nextBoolean()) 1.0 else -1.0
        return sign * when (rnd.nextInt(9)) {
            // Any finite bit pattern: every exponent, normals and subnormals.
            0 -> Double.fromBits(rnd.nextLong() and Long.MAX_VALUE).takeIf { it.isFinite() } ?: 1.0

            // Subnormals.
            1 -> Double.fromBits(rnd.nextLong(1L, 1L shl 52))

            // Exact binary halves and quarters: k/2, k/4 ... k/2^10.
            2 -> rnd.nextLong(0, 1L shl 40).toDouble() / (1L shl rnd.nextInt(1, 11))

            // Decimal "ties" that are not exact in binary: n.dd5 style.
            3 -> ("${rnd.nextInt(0, 100_000)}." + "${rnd.nextInt(0, 1000)}".padStart(3, '0') + "5").toDouble()

            // Near 1e21, where JS switches to exponents, and around 2^63, where Long saturates.
            4 -> nearby(rnd, if (rnd.nextBoolean()) 1e21 else 9.223372036854775807E18)

            // Engine-like magnitudes: paces, distances, percentages, VDOTs.
            5 -> rnd.nextDouble(0.0, 1000.0)

            6 -> rnd.nextDouble(0.0, 1.0) * Math.pow(10.0, rnd.nextInt(-30, 30).toDouble())

            // Short decimals, as typed or as toFixed produces them.
            7 -> rnd.nextLong(0, 10_000_000).toDouble() / Math.pow(10.0, rnd.nextInt(0, 8).toDouble())

            // Powers of two and ten and their neighbours (unequal gaps, carries).
            else -> nearby(rnd, powerOfTwoOrTen(rnd))
        }
    }

    private fun powerOfTwoOrTen(rnd: Random): Double = if (rnd.nextBoolean()) {
        Math.pow(2.0, rnd.nextInt(-1074, 1024).toDouble())
    } else {
        Math.pow(10.0, rnd.nextInt(-323, 309).toDouble())
    }

    private fun nearby(rnd: Random, base: Double): Double {
        var v = base
        repeat(rnd.nextInt(0, 4)) { v = if (rnd.nextBoolean()) Math.nextUp(v) else Math.nextDown(v) }
        return if (v.isFinite() && v != 0.0) v else base.takeIf { it.isFinite() } ?: 1.0
    }

    @Test
    fun matchesTheBigDecimalImplementationOnAMillionSeededDoubles() {
        val rnd = Random(20261210)
        val edges = listOf(
            0.0, -0.0, Double.MIN_VALUE, -Double.MIN_VALUE, Double.MAX_VALUE, java.lang.Double.MIN_NORMAL,
            0.5, -0.5, 1.5, 2.5, -2.5, 0.49999999999999994, 1.005, 1e21, -1e21, Math.nextDown(1e21), 1e-7, 1e-6,
            9.223372036854775807E18, 123456789.125, 4.35, 0.1, 0.2, 0.3,
        )
        for (x in edges) {
            for (d in 0..20) check(x, d)
        }
        repeat(1_000_000) {
            val digits = if (rnd.nextInt(4) == 0) rnd.nextInt(0, 21) else rnd.nextInt(0, 4)
            check(sample(rnd), digits)
            if (failures.size > 20) fail(failures.joinToString("\n"))
        }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun integerDivisionMatchesJavaMath() {
        val rnd = Random(698)
        repeat(100_000) {
            val a = rnd.nextLong()
            val b = rnd.nextLong(1, 1000) * if (rnd.nextBoolean()) 1 else -1
            assertEquals(Math.floorDiv(a, b), a.floorDiv(b))
            assertEquals(Math.floorMod(a, b), a.mod(b))
            val i = rnd.nextInt()
            val j = rnd.nextInt(1, 100) * if (rnd.nextBoolean()) 1 else -1
            assertEquals(Math.floorDiv(i, j), i.floorDiv(j))
        }
    }
}
