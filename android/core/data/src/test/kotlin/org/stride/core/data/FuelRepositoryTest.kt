package org.stride.core.data

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.export.DataExporter
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.shared.export.StrideExport
import org.stride.core.shared.fuel.FuelLogEntry

/** Fuel products, log, goal and race checklists: stored, exported and wiped (Android revamp, lane fuel). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FuelRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val entry = FuelLogEntry(
        id = "",
        date = "2026-11-01",
        durationMin = 120.0,
        plannedG = 80.0,
        takenG = 75.0,
        comfort = StomachComfort.GOOD,
        note = " fine ",
        activityId = 7,
        sessionKey = "2026-11-01.0",
        sweatLossMlPerHour = 640
    )

    @Test
    fun productsLogAndGoalRoundTrip() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val fuel = FuelRepository(env.holder, env.clock, UnconfinedTestDispatcher(testScheduler))

        assertTrue(fuel.saveProduct(" Gel ", 25.0))
        assertFalse(fuel.saveProduct(" ", 25.0))
        assertFalse(fuel.saveProduct("Zero", 0.0))
        val gel = fuel.products.first().single()
        assertEquals("Gel" to 25.0, gel.name to gel.carbsG)
        assertTrue(fuel.saveProduct("Big gel", 40.0, gel.id))
        assertEquals(40.0, fuel.products.first().single().carbsG)

        assertTrue(fuel.saveLog(entry))
        assertFalse(fuel.saveLog(entry.copy(durationMin = 0.0)))
        val saved = fuel.log.first().single()
        assertEquals(entry.copy(id = saved.id, note = "fine"), saved)
        assertTrue(fuel.saveLog(saved.copy(comfort = StomachComfort.BAD)))
        assertEquals(StomachComfort.BAD, fuel.log.first().single().comfort)
        fuel.deleteLog(saved.id)
        fuel.deleteProduct(gel.id)
        assertTrue(fuel.log.first().isEmpty() && fuel.products.first().isEmpty())

        assertNull(fuel.goalGPerHour.first())
        fuel.setGoal(200.0)
        assertEquals(90.0, fuel.goalGPerHour.first())
        fuel.setGoal(null)
        assertNull(fuel.goalGPerHour.first())
    }

    @Test
    fun checklistKeepsTicksAndEditsPerRace() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val fuel = FuelRepository(env.holder, env.clock, UnconfinedTestDispatcher(testScheduler))

        fuel.editItem(RACE, "bib", "Expo hall", daysBefore = 40)
        fuel.setDone(RACE, "bib", done = true)
        val bib = fuel.checklist(RACE).first().single()
        assertEquals("Expo hall", bib.text, "a tick keeps the wording")
        assertEquals(7, bib.daysBefore)
        assertEquals(env.clock.now().toString(), bib.doneAt)
        fuel.setDone(RACE, "bib", done = false)
        assertNull(fuel.checklist(RACE).first().single().doneAt)

        fuel.setHidden(RACE, "travel", hidden = true)
        assertTrue(fuel.addItem(RACE, "Ask for a lift", daysBefore = 1))
        assertFalse(fuel.addItem(RACE, "  ", daysBefore = 1))
        assertEquals(listOf("bib", "travel"), fuel.checklist(RACE).first().map { it.itemId }.take(2))
        assertTrue(fuel.checklist("2027-04-18").first().isEmpty(), "the next race starts clean")
        fuel.removeItem(RACE, "travel")
        assertEquals(2, fuel.checklist(RACE).first().size)
    }

    @Test
    fun everythingIsExportedAndWiped() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        val fuel = FuelRepository(env.holder, env.clock, dispatcher)
        fuel.saveProduct("Gel", 25.0)
        fuel.saveLog(entry)
        fuel.setGoal(70.0)
        fuel.setDone(RACE, "bib", done = true)

        val json = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, dispatcher).exportJson()
        val exported = checkNotNull(DataExporter.EXPORT_JSON.decodeFromString(StrideExport.serializer(), json).fuel)
        assertEquals("Gel", exported.products.single().name)
        assertEquals(75.0, exported.log.single().takenG)
        assertEquals(70.0, exported.goalGPerHour)
        assertEquals(RACE to "bib", exported.raceChecklists.single().let { it.raceDate to it.items.single().itemId })

        // What RoomDataEraser runs on the real database (ExportAndWipeTest covers the eraser itself).
        env.db.clearAllTables()
        assertTrue(fuel.products.first().isEmpty())
        assertTrue(fuel.log.first().isEmpty())
        assertNull(fuel.goalGPerHour.first())
        assertTrue(fuel.checklist(RACE).first().isEmpty())
    }

    private companion object {
        const val RACE = "2026-11-08"
    }
}
