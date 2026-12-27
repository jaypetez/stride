package org.stride.core.shared.export

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import org.stride.core.model.AthleteProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.LoadMethod
import org.stride.core.model.RunFeel
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.shared.demo.DemoDataGenerator

/** The export both apps write (MVP-021, IOS-050): one schema, built from the stored rows. */
class DataExportTest {
    private val season = DemoDataGenerator.generate(LocalDate.parse("2026-11-01"))
    private val firstRun = season.activities.first { it.laps.isNotEmpty() }

    private fun request() = DataExportRequest(
        exportedAt = "2026-11-01T12:00:00Z",
        demo = true,
        profile = AthleteProfile(name = "Ada", birthYear = 1990),
        activities = season.activities.map { it.activity },
        metrics = listOf(
            StoredMetricsColumns(
                activityId = firstRun.activity.id,
                load = 64.5,
                loadMethod = "rtss",
                hrZoneSeconds = "60.0,120.0,600.0,30.0,0.0",
                vdot = 48.2
            )
        ),
        laps = season.activities.flatMap { it.laps }.reversed(),
        wellness = season.wellness,
        dailyLoads = listOf(DailyLoadPoint("2026-11-01", 64.5, 40.0, 50.0, -10.0, acwr = 1.1)),
        raceOverrides = listOf(ExportedRaceOverride(firstRun.activity.id, "confirmed", "2026-11-01T10:00:00Z")),
        entered = EnteredRows(
            runFeels = listOf(RunFeel(firstRun.activity.id, effort = 7, note = "Heavy legs", updatedAt = "2026-11-01T10:00:00Z"))
        )
    )

    @Test
    fun buildsEachActivityWithItsMetricsAndLapsInOrder() {
        val export = DataExport.build(request())
        assertEquals(StrideExport.FORMAT, export.format)
        assertEquals(StrideExport.VERSION, export.version)
        assertEquals(season.activities.map { it.activity }, export.activities.map { it.activity })
        val first = export.activities.first { it.activity.id == firstRun.activity.id }
        assertEquals(firstRun.laps, first.laps, "laps back in lap order")
        assertEquals(LoadMethod.RTSS, first.metrics?.loadMethod)
        assertEquals(listOf(60.0, 120.0, 600.0, 30.0, 0.0), first.metrics?.hrZoneSeconds)
        assertNull(export.activities.first { it.activity.id != firstRun.activity.id }.metrics)
    }

    @Test
    fun readsStoredLoadMethodsAsAndroidDoes() {
        fun method(stored: String) = StoredMetricsColumns(1, 1.0, stored).toModel().loadMethod
        assertEquals(LoadMethod.RTSS, method("rtss"))
        assertEquals(LoadMethod.TRIMP, method("trimp"))
        assertEquals(LoadMethod.DURATION, method("duration"))
        assertEquals(LoadMethod.DURATION, method("anything else"))
    }

    @Test
    fun theWrittenExportReadsBackWithTheStrictSchema() {
        val json = DataExport.encode(DataExport.build(request()))
        assertTrue(json.contains("\"format\": \"stride-export\""), "pretty-printed")
        val summary = DataExport.summarize(json)
        assertEquals(season.activities.size, summary.activityCount)
        assertEquals(season.activities.sumOf { it.laps.size }, summary.lapCount)
        assertEquals(season.wellness.size, summary.wellnessCount)
        assertEquals(1, summary.dailyLoadCount)
        assertEquals(1, summary.raceOverrideCount)
        assertEquals(1, summary.runFeelCount)
        assertTrue(summary.demo)
        assertEquals(DataExport.build(request()), DataExport.JSON.decodeFromString(StrideExport.serializer(), json))
    }

    /** Left out when there is none, so an export without a chat, and every iOS one, is unchanged. */
    @Test
    fun theCoachChatIsWrittenOnlyWhenThereIsOne() {
        val export = DataExport.build(request())
        assertFalse("coachChat" in DataExport.encode(export))
        val turn = ExportedCoachTurn("2026-11-01", "How is my fitness?", "Steady.", "claude")
        val json = DataExport.encode(export.copy(coachChat = listOf(turn)))
        assertEquals(listOf(turn), DataExport.JSON.decodeFromString(StrideExport.serializer(), json).coachChat)
    }

    @Test
    fun theDateACorrectedRaceWasPlannedForIsNotWritten() {
        val goal = RaceGoal(RaceDistance.TEN_K, date = "2026-05-22")
        val plan = TrainingPlan("p", "2026-03-02", goal, "2026-03-02", weeks = emptyList(), raceBuiltFor = "2026-05-24")
        val text = Json.encodeToString(ExportedPlan.serializer(), ExportedPlan(plan, PlanGuardrailContext()))
        assertFalse("raceBuiltFor" in text, text)
        assertEquals(plan.copy(raceBuiltFor = null), Json.decodeFromString(ExportedPlan.serializer(), text).plan)
    }

    @Test
    fun anythingElseIsNotAnExport() {
        assertFailsWith<IllegalArgumentException> { DataExport.summarize("{\"format\":\"x\"}") }
        val export = DataExport.encode(DataExport.build(request())).replace("stride-export", "other")
        assertFailsWith<IllegalArgumentException> { DataExport.summarize(export) }
        assertFalse(DataExport.encode(DataExport.build(request())).contains("apiKey"))
    }
}
