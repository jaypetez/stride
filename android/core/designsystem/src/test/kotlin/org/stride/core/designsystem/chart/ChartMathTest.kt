package org.stride.core.designsystem.chart

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

class ChartMathTest {
    @Test
    fun scaleCoversValuesAndIncludesWithNiceTicks() {
        val s = ChartMath.scale(listOf(-12.3, 47.9, Double.NaN), include = listOf(0.0))
        assertTrue(s.min <= -12.3 && s.max >= 47.9)
        assertEquals(listOf(-20.0, 0.0, 20.0, 40.0, 60.0), s.ticks)
    }

    @Test
    fun scaleOfConstantOrEmptySeriesIsNonDegenerate() {
        assertTrue(ChartMath.scale(listOf(5.0, 5.0)).span > 0)
        assertEquals(AxisScale(0.0, 1.0, listOf(0.0, 1.0)), ChartMath.scale(emptyList()))
    }

    @Test
    fun scaleIncludesBandEdges() {
        val s = ChartMath.scale(listOf(1.0, 1.1), include = listOf(0.8, 1.3, 1.5))
        assertTrue(s.min <= 0.8 && s.max >= 1.5)
    }

    @Test
    fun niceSteps() {
        assertEquals(1.0, ChartMath.niceStep(0.9))
        assertEquals(2.5, ChartMath.niceStep(2.3))
        assertEquals(50.0, ChartMath.niceStep(41.0))
        assertEquals(0.2, ChartMath.niceStep(0.17), 1e-12)
    }

    @Test
    fun downsampleAveragesBucketsAndKeepsGaps() {
        val values = doubleArrayOf(1.0, 3.0, Double.NaN, Double.NaN, 5.0, Double.NaN, 7.0)
        assertEquals(2, ChartMath.downsampleStride(values.size, 4))
        val out = ChartMath.downsample(values, 4)
        assertEquals(4, out.size)
        assertEquals(2.0, out[0])
        assertTrue(out[1].isNaN())
        assertEquals(5.0, out[2])
        assertEquals(7.0, out[3])
    }

    @Test
    fun downsampleIsIdentityWhenSmall() {
        assertEquals(listOf(1.0, 2.0), ChartMath.downsample(doubleArrayOf(1.0, 2.0), 500))
        val big = DoubleArray(10_000) { it.toDouble() }
        assertTrue(ChartMath.downsample(big, 300).size <= 300)
    }

    @Test
    fun defaultLabels() {
        assertEquals("40", ChartMath.defaultLabel(40.0))
        assertEquals("1.5", ChartMath.defaultLabel(1.5))
        assertEquals("0.25", ChartMath.defaultLabel(0.25))
    }

    @Test
    fun thinKeepsRealSamplesTheEndsAndThePeak() {
        val values = List(3600) { if (it == 1777) 190.0 else 140.0 + it % 5 }
        val kept = ChartMath.thin(values, 100)
        assertEquals(100, kept.size)
        assertEquals(0, kept.first())
        assertEquals(3599, kept.last())
        assertTrue(1777 in kept, "the spike is drawn")
        assertEquals(kept.sorted().distinct(), kept.toList())
        assertEquals(listOf(0, 1, 2), ChartMath.thin(listOf(1.0, 2.0, 3.0), 100).toList())
        for (n in 3..60) {
            for (max in 3..20) {
                val indices = ChartMath.thin(List(n) { it.toDouble() }, max).toList()
                assertEquals(indices.sorted().distinct(), indices)
            }
        }
    }

    @Test
    fun curveIsFlatAtPeaksAndNeverOvershoots() {
        val xs = floatArrayOf(0f, 1f, 2f, 3f, 4f)
        val tangents = MonotoneCurve.tangents(xs, floatArrayOf(0f, 1f, 1f, 5f, 2f))
        assertEquals(0f, tangents[1])
        assertEquals(0f, tangents[2])
        assertEquals(0f, tangents[3])
        assertEquals(1f, MonotoneCurve.tangents(floatArrayOf(0f, 1f, 2f), floatArrayOf(0f, 1f, 2f))[1], 1e-6f)
    }

    @Test
    fun labelsSpreadApartInsideThePlotAndKeepTheirOrder() {
        val out = spreadLabels(listOf(50f, 52f, 98f), gap = 10f, top = 0f, bottom = 100f)
        assertEquals(listOf(50f, 60f, 95f), out)
        val low = spreadLabels(listOf(99f, 98f), gap = 10f, top = 0f, bottom = 100f)
        assertEquals(listOf(95f, 85f), low)
    }

    @Test
    fun plotMapsTouchesBackToSamplesInBothDirections() {
        for (rtl in listOf(false, true)) {
            val area = PlotArea(400f, 100f, PlotInsets(start = 40f, end = 10f, top = 5f, bottom = 15f), rtl)
            for (i in 0 until 30) {
                assertEquals(i, area.pointAt(area.pointX(i, 30), 30))
                assertEquals(i, area.slotAt(area.slotX(i, 30), 30))
            }
            assertEquals(0, area.pointAt(if (rtl) 9_999f else -9_999f, 30))
        }
    }
}
