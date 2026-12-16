package org.stride.core.shared.today

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [TodayFormat] against the Java formatting Android's core:ui `Format` uses (`String.format(Locale.ROOT, ...)`), so
 * the iOS Today screen prints what the Android one does (IOS-041).
 */
class TodayFormatJavaParityTest {
    private val values = listOf(
        0.0, -0.0, 0.04, -0.04, 0.05, -0.05, 0.5, -0.5, 1.005, 2.675, 12.45, -12.45, 41.5, -41.5, 99.95, 123.456,
        -3.25, 1609.344, 10_234.0, 42_195.0, 4.999, -4.999, 5.0, 1e-7, -1e-7
    )

    /** Android core:ui `Format.signed`, verbatim. */
    private fun javaSigned(value: Double, decimals: Int): String {
        val s = "%.${decimals}f".format(Locale.ROOT, abs(value))
        return when {
            value > 0 && s.trim('0', '.').isNotEmpty() -> "+$s"
            value < 0 && s.trim('0', '.').isNotEmpty() -> "−$s"
            else -> s
        }
    }

    @Test
    fun numbersAndSignsMatchJava() {
        for (v in values) {
            for (d in 0..2) {
                assertEquals("%.${d}f".format(Locale.ROOT, v), TodayFormat.number(v, d), "number($v, $d)")
                assertEquals(javaSigned(v, d), TodayFormat.signed(v, d), "signed($v, $d)")
            }
        }
    }

    @Test
    fun distancesMatchJava() {
        for (m in listOf(0.0, 999.5, 5_000.0, 10_234.0, 21_097.5, 42_195.0, -3_550.0)) {
            assertEquals("%.2f".format(Locale.ROOT, m / 1000.0) + " km", TodayFormat.distanceWithUnit(m, false))
            assertEquals("%.1f".format(Locale.ROOT, m / 1609.344) + " mi", TodayFormat.distanceWithUnit(m, true, 1))
            assertEquals(javaSigned(m / 1000.0, 1), TodayFormat.signedDistance(m, false))
        }
    }

    @Test
    fun durationsAndPaces() {
        assertEquals("54:12", TodayFormat.duration(3252.0))
        assertEquals("1:02:03", TodayFormat.duration(3723.4))
        assertEquals("42m", TodayFormat.durationShort(2520.0))
        assertEquals("5h 20m", TodayFormat.durationShort(19_200.0))
        assertEquals("+42m", TodayFormat.signedDurationShort(2520.0))
        assertEquals("−1h 5m", TodayFormat.signedDurationShort(-3900.0))
        assertEquals("0m", TodayFormat.signedDurationShort(-20.0))
        assertEquals("5:00 /km", TodayFormat.paceWithUnit(1000.0 / 300.0, false))
        assertEquals("–", TodayFormat.pace(0.0, false))
        assertEquals("–", TodayFormat.pace(null, true))
        assertEquals("8:03", TodayFormat.paceFromSecPerKm(300.0, true))
        assertEquals("${(2520.0 / 60).roundToInt()}m", TodayFormat.durationShort(2520.0))
    }
}
