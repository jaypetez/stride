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

    @Test
    fun whatIsNotADistanceIsRefused() {
        for (text in listOf("", "far", "-5", "NaN", "Infinity")) assertNull(ShoeDistances.parseKm(text, UnitSystem.METRIC), text)
    }
}
