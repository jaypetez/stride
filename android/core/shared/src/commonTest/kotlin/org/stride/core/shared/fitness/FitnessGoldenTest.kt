package org.stride.core.shared.fitness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.shared.golden.checkKotlinGolden

/** Writes and checks contracts/science-golden/fitness-screen.json (IOS-044); see [FitnessGolden]. */
class FitnessGoldenTest {
    @Test
    fun fitnessScreenGolden() {
        val session = FitnessGolden.session()
        val screen = session.screen(FitnessRange.THREE_MONTHS.name, imperial = false)
        // The fixture shows every card Android's Fitness screen shows for the demo season.
        assertEquals(FitnessRange.THREE_MONTHS.days, assertNotNull(screen.pmc).days)
        assertNotNull(screen.acwr)
        assertNotNull(screen.restingHr)
        assertTrue(assertNotNull(screen.intensity).weeks.size in 1..ZONE_WEEKS)
        assertEquals(CALENDAR_WEEKS, assertNotNull(screen.calendar).weeks.size)
        assertTrue(assertNotNull(screen.zones).hr.isNotEmpty())
        checkKotlinGolden(FitnessGolden.FILE, FitnessGolden.document(session))
    }
}
