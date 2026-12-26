package org.stride.core.shared.shoes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.stride.core.model.UnitSystem

class ShoeDistancesTest {
    @Test
    fun kilometresAndMilesAreReadAndShown() {
        assertEquals(700.0, ShoeDistances.parseKm(" 700 ", UnitSystem.METRIC))
        assertEquals(12.5, ShoeDistances.parseKm("12,5", UnitSystem.METRIC))
        assertEquals(160.9344, ShoeDistances.parseKm("100", UnitSystem.IMPERIAL)!!, 1e-9)
        assertEquals("700", ShoeDistances.fieldText(700.0, UnitSystem.METRIC))
        assertEquals("12.5", ShoeDistances.fieldText(12.5, UnitSystem.METRIC))
        assertEquals("435", ShoeDistances.fieldText(700.0, UnitSystem.IMPERIAL))
    }

    /** "1,000" is a thousand in one country and one in another, so it is asked for again rather than guessed. */
    @Test
    fun aThousandsSeparatorIsRefused() {
        for (text in listOf("1,000", "1.000", "12,345", "700.000", "1,000.5", "1,234,567", "1 000")) {
            assertNull(ShoeDistances.parseKm(text, UnitSystem.METRIC), text)
        }
        // Not one of those: other than three decimals, more than three digits before them, or nothing but a fraction.
        val fine = listOf("1000" to 1000.0, "12.34" to 12.34, "12,5" to 12.5, "700.0" to 700.0, "1234,567" to 1234.567, "0,500" to 0.5)
        for ((text, km) in fine) assertEquals(km, ShoeDistances.parseKm(text, UnitSystem.METRIC), text)
        assertNull(ShoeDistances.parseKm("5e2", UnitSystem.METRIC))
    }

    @Test
    fun whatIsNotADistanceIsRefused() {
        for (text in listOf("", "far", "-5", "NaN", "Infinity")) assertNull(ShoeDistances.parseKm(text, UnitSystem.METRIC), text)
    }
}
