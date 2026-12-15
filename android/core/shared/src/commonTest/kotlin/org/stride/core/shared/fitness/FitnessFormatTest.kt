package org.stride.core.shared.fitness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Android `Format.number` / `signed` / `pace` text, in common Kotlin (IOS-044). jvmTest checks it against Java. */
class FitnessFormatTest {
    @Test
    fun numberRoundsTheShortestDigitsHalfUpAsJavaDoes() {
        assertEquals("2.68", FitnessFormat.number(2.675, 2))
        assertEquals("1.01", FitnessFormat.number(1.005, 2))
        assertEquals("0.2", FitnessFormat.number(0.15, 1))
        assertEquals("0.13", FitnessFormat.number(0.125, 2))
        assertEquals("3", FitnessFormat.number(2.5, 0))
        assertEquals("10.0", FitnessFormat.number(9.96, 1))
        assertEquals("100", FitnessFormat.number(99.5, 0))
        assertEquals("0.00", FitnessFormat.number(1e-7, 2))
        assertEquals("1234567.0", FitnessFormat.number(1234567.0, 1))
        assertEquals("-0.0", FitnessFormat.number(-0.04, 1))
        assertEquals("-1.3", FitnessFormat.number(-1.25, 1))
        assertEquals("120000000000000000000000", FitnessFormat.number(1.2e23, 0))
        assertEquals("NaN", FitnessFormat.number(Double.NaN, 1))
        assertFailsWith<IllegalArgumentException> { FitnessFormat.number(1.0, -1) }
    }

    @Test
    fun signedUsesPlusAndTrueMinusAndNoSignForZero() {
        assertEquals("+5", FitnessFormat.signed(4.6))
        assertEquals("−12", FitnessFormat.signed(-12.4))
        assertEquals("0", FitnessFormat.signed(-0.3))
        assertEquals("+1.2", FitnessFormat.signed(1.24, 1))
        assertEquals("0.0", FitnessFormat.signed(0.0, 1))
    }

    @Test
    fun paceIsMinutesPerKmOrMile() {
        assertEquals("5:00", FitnessFormat.pace(1000.0 / 300, imperial = false))
        assertEquals("8:03", FitnessFormat.pace(1000.0 / 300, imperial = true))
        assertEquals("–", FitnessFormat.pace(0.0, imperial = false))
        assertEquals("–", FitnessFormat.pace(null, imperial = false))
        assertEquals("/km", FitnessFormat.paceUnit(false))
        assertEquals("/mi", FitnessFormat.paceUnit(true))
    }

    @Test
    fun ticksAreNiceAndCoverTheRange() {
        val t = FitnessFormat.ticks(-23.4, 61.0)
        assertEquals(listOf(-25.0, 0.0, 25.0, 50.0, 75.0), t.map { it.value })
        assertEquals(listOf("-25", "0", "25", "50", "75"), t.map { it.label })
        val small = FitnessFormat.ticks(0.0, 1.6)
        assertEquals(listOf("0.0", "0.5", "1.0", "1.5", "2.0"), small.map { it.label })
        assertEquals(listOf("38", "39", "40", "41", "42"), FitnessFormat.ticks(40.0, 40.0).map { it.label })
        assertTrue(FitnessFormat.ticks(Double.NaN, 1.0).isEmpty())
    }
}
