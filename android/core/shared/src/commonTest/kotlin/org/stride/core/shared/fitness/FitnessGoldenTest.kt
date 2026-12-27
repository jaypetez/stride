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
        // The VDOT card (IOS-045): the history, the plan's half-marathon goal with its band, and four estimates.
        val vdot = assertNotNull(screen.vdot)
        assertNotNull(vdot.currentVdotText)
        val progression = assertNotNull(vdot.progression)
        assertTrue(progression.steps.isNotEmpty())
        assertEquals("half", assertNotNull(progression.goal).race)
        assertNotNull(progression.prediction)
        assertTrue(progression.band.isNotEmpty())
        assertNotNull(assertNotNull(progression.chart).goalVdot)
        assertEquals(listOf("5k", "10k", "half", "marathon"), vdot.predictions.map { it.race })
        checkKotlinGolden(FitnessGolden.FILE, FitnessGolden.document(session))
    }

    /** While a check-in stops training: no pace, no race time and no goal; the VDOT, its steps and the rest stay. */
    @Test
    fun aStopLeavesWhatWasMeasured() {
        val session = FitnessGolden.session()
        val plain = session.screen(FitnessRange.THREE_MONTHS.name, imperial = false)
        val stopped = session.screen(FitnessRange.THREE_MONTHS.name, imperial = false, stopped = true)
        val card = assertNotNull(stopped.vdot)
        assertTrue(card.predictions.isEmpty())
        assertEquals(plain.vdot?.currentVdotText, card.currentVdotText)
        val history = assertNotNull(card.progression)
        assertEquals(plain.vdot?.progression?.steps, history.steps)
        assertTrue(history.prediction == null && history.goal == null && history.band.isEmpty())
        assertTrue(history.chart?.yTicks.orEmpty().all { it.endLabel == null })
        assertTrue(stopped.zones?.pace.orEmpty().isEmpty())
        assertEquals(plain.zones?.hr, stopped.zones?.hr)
        assertEquals(plain.copy(vdot = null, zones = null), stopped.copy(vdot = null, zones = null))
    }
}
