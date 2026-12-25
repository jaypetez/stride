package org.stride.feature.plan

import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The notice on the plan says why in plain words: no ISO dates, book references or "deferral 1 of 2". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB")
class PlanWordingTest {
    @Test
    fun datesReferencesAndJargonBecomeWords() {
        val saturday = org.stride.core.ui.Format.day("2026-11-14")
        assertEquals("A 5 km race on $saturday proved a fitness score of 46.3.", plainWords("A 5 km race on 2026-11-14 proved VDOT 46.3."))
        assertEquals("Low readiness on $saturday: moved.", plainWords("Low readiness on 2026-11-14: moved (deferral 1 of 2)."))
        assertEquals("The plan steps up to 47.", plainWords("The plan steps up to 47 (DRF4 ch. 2)."))
        assertEquals("Your fitness score waits until you are well.", plainWords("VDOT waits until you are well."))
        assertEquals("Take a lighter week.", plainWords("Take a deload week."))
        assertEquals("Easy days after a break.", plainWords("Easy days after a break."))
    }
}
