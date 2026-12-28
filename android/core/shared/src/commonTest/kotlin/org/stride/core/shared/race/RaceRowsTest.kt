package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.shared.export.StoredChecklistItem
import org.stride.core.shared.export.StoredFuelLog
import org.stride.core.shared.export.StoredFuelSettings
import org.stride.core.shared.export.StoredRacePlan

class RaceRowsTest {
    private fun prediction(low: Double, median: Double, high: Double) =
        CockpitPrediction(median, low, high, "", "", "", "", null)

    @Test
    fun everyRowIsRead() {
        val entries = StoredRaceRows(
            racePlan = StoredRacePlan("2027-01-31"),
            raceChecklist = listOf(StoredChecklistItem("2027-01-31", "bib", doneAt = "2027-01-28T08:00:00Z")),
            fuelProducts = listOf(FuelProduct("gel", "Gel", 25.0)),
            fuelLog = listOf(StoredFuelLog("a", "2026-12-06", 110.0, 60.0, 55.0, "awful")),
            fuelSettings = StoredFuelSettings(60.0)
        ).entries(hasHealthFlags = true)
        assertEquals("bib", entries.checklist.single().itemId)
        assertEquals("Gel", entries.products.single().name)
        assertEquals(StomachComfort.MILD, entries.fuelLog.single().comfort, "an unknown answer never counts as good")
        assertEquals(60.0, entries.gPerHour)
        assertEquals(true, entries.hasHealthFlags)
    }

    @Test
    fun theLaneHoldsTheRangeAndTheGoal() {
        val between = RaceRange.of(prediction(100.0, 150.0, 200.0), 150.0)
        assertEquals(between.median, between.goal)
        assertEquals(1.0, between.low + between.high, 1e-9)
        val fast = RaceRange.of(prediction(100.0, 150.0, 200.0), 20.0)
        val goal = fast.goal!!
        assertEquals(true, 0 < goal && goal < fast.low && fast.low < fast.median && fast.median < fast.high && fast.high < 1)
        val slow = RaceRange.of(prediction(100.0, 150.0, 200.0), 400.0)
        assertEquals(true, slow.high < slow.goal!! && slow.goal!! < 1)
        val none = RaceRange.of(prediction(100.0, 100.0, 100.0), null)
        assertNull(none.goal)
        assertEquals(0.5, none.median)
    }
}
