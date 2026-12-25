package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.describeSteps
import org.stride.core.science.plan.paceLadder

/** The plan facts JSON for [Samples.danielsPlan] on [PLAN_TODAY], pinned (PLAN-066). */
private const val PINNED_PLAN_FACTS =
    """{"subject":"plan","distance_unit":"km","plan":{"date":"2026-12-10","methodology":"daniels","week":5,""" +
        """"weeks_total":12,"phase":"Phase II (early quality)","week_focus":"Phase II, early quality: """ +
        """half-marathon rotation, Q1 an M run, Q2 threshold (T), Q3 intervals (I).","week_distance":48.0,""" +
        """"vdot":{"current":46.2,"source":"profile","age_days":39,"freshness":"fresh","plan_vdot":45.0},""" +
        """"paces":{"unit":"/km","paces":[{"zone":"E","pace":"6:03–5:23","per_400m":"2:25–2:09"},""" +
        """{"zone":"M","pace":"4:57","per_400m":"1:59"},{"zone":"T","pace":"4:38","per_400m":"1:51"},""" +
        """{"zone":"I","pace":"4:16","per_400m":"1:42"},{"zone":"R","pace":"3:55","per_400m":"1:34"}]},""" +
        """"today":[{"type":"interval","title":"7-8 × 2 min H w/1 min jg","zone":"I","library_id":"I-B1",""" +
        """"distance":7.53,"duration_min":39.0,""" +
        """"steps":"10 min E + 4 × 20 s R w/40 s jg + 5 × 2 min I w/1 min jg + 10 min E"}],""" +
        """"adaptations":["Re-planned after 5 days off"]}}"""

/** The FACTS payload holds computed metrics only — never streams, laps or raw data (MVP-019). */
class CoachFactsTest {
    private val activityKeys = setOf(
        "date", "sport", "distance", "duration_min", "avg_pace", "avg_hr_bpm", "max_hr_bpm", "elevation_gain_m", "load",
        "load_method", "intensity_factor", "hr_zone_minutes", "vdot", "efficiency_factor", "aerobic_decoupling_pct"
    )

    private fun keys(e: JsonElement): Set<String> = when (e) {
        is JsonObject -> e.keys + e.values.flatMap(::keys)
        is JsonArray -> e.flatMap(::keys).toSet()
        else -> emptySet()
    }

    private fun arrays(e: JsonElement): List<JsonArray> = when (e) {
        is JsonObject -> e.values.flatMap(::arrays)
        is JsonArray -> listOf(e) + e.flatMap(::arrays)
        else -> emptyList()
    }

    @Test
    fun activityPayloadContainsOnlyFactFields() {
        val json = buildActivityFacts(Samples.detail, UnitSystem.METRIC, TimeZone.UTC).toJson()
        val root = Json.parseToJsonElement(json)
        assertEquals(setOf("subject", "distance_unit", "activity"), root.jsonObject.keys)
        assertTrue(activityKeys.containsAll(root.jsonObject.getValue("activity").jsonObject.keys))
        val all = keys(root)
        listOf("streams", "laps", "timeSec", "time_sec", "heartRate", "speedMps", "name", "id", "calories").forEach {
            assertFalse(it in all, "payload must not contain $it")
        }
        assertFalse(json.contains("Morning Run"))
        // The only array is the five HR-zone minutes: no per-sample streams.
        val onlyArrays = arrays(root)
        assertEquals(1, onlyArrays.size)
        assertEquals(5, onlyArrays.single().size)
        assertTrue(json.length < 1_000, "facts stay small: ${json.length} chars")
    }

    @Test
    fun activityFactsAreRoundedComputedMetrics() {
        val a = buildActivityFacts(Samples.detail, UnitSystem.METRIC, TimeZone.UTC).activity!!
        assertEquals("2026-11-01", a.date)
        assertEquals(10.01, a.distance)
        assertEquals(50.0, a.durationMin)
        assertEquals("5:00", a.avgPace)
        assertEquals(68.4, a.load)
        assertEquals("rTSS (pace)", a.loadMethod)
        assertEquals(0.83, a.intensityFactor)
        assertEquals(listOf(2.0, 25.0, 18.0, 5.0, 0.0), a.hrZoneMinutes)
        assertEquals(48.3, a.vdot)
        assertEquals(1.32, a.efficiencyFactor)
        assertEquals(3.8, a.decouplingPct)
    }

    @Test
    fun imperialUnitsConvertDistanceAndPace() {
        val f = buildActivityFacts(Samples.detail, UnitSystem.IMPERIAL, TimeZone.UTC)
        assertEquals("mi", f.distanceUnit)
        assertEquals(6.22, f.activity!!.distance)
        assertEquals("8:02", f.activity?.avgPace)
    }

    @Test
    fun trendPayloadHasPmcAcwrAndWeeklyVolume() {
        val f = buildTrendFacts(Samples.today, vdot = 48.27, units = UnitSystem.METRIC)
        assertNull(f.activity)
        val fit = f.fitness!!
        assertEquals(52.4, fit.ctl)
        assertEquals(61.0, fit.atl)
        assertEquals(-8.7, fit.tsb)
        assertEquals("Neutral", fit.formBand)
        assertEquals(1.16, fit.acwr)
        assertEquals("ok", fit.acwrFlag)
        assertEquals(WeekFacts(32.4, 180.0, 210.5, 4), fit.thisWeek)
        assertEquals(48.3, fit.vdot)
        assertTrue(arrays(Json.parseToJsonElement(f.toJson())).isEmpty())
    }

    // ---- PLAN-066: Daniels plan facts ----

    private fun planFacts(units: UnitSystem = UnitSystem.METRIC, adaptations: List<String> = emptyList()) =
        buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, units, Samples.vdotResolution, adaptations)

    @Test
    fun planFactsJsonIsPinnedForTheFixturePlan() {
        assertEquals(PINNED_PLAN_FACTS, planFacts(adaptations = listOf("Re-planned after 5 days off")).toJson())
    }

    @Test
    fun planFactsCarryVdotProvenancePacesStepsAndPhase() {
        val p = assertNotNull(planFacts().plan)
        assertEquals("plan", planFacts().subject)
        assertEquals(5, p.week)
        assertEquals(12, p.weeksTotal)
        val week = Samples.danielsPlan.weeks.first { it.weekNumber == 5 }
        assertEquals(danielsPhaseLabel(assertNotNull(week.danielsPhase)), p.phase)
        // The phase names are core:science's own: its week focus starts "Phase X, <name>".
        assertTrue(week.focus.startsWith("Phase ${week.danielsPhase?.name}, ${DANIELS_PHASE_NAME[week.danielsPhase]}"), week.focus)
        val vdot = assertNotNull(p.vdot)
        assertEquals(Samples.vdotResolution.vdot, vdot.current)
        assertEquals("profile", vdot.source)
        assertEquals(planVdot(Samples.danielsPlan), vdot.planVdot)
        // The paces are the pace ladder's, lane for lane.
        val ladder = paceLadder(45.0, Units.METRIC)
        assertEquals(ladder.lanes.map { PaceFact(it.zone.name, it.label, it.per400Label) }, assertNotNull(p.paces).paces)
        assertEquals("/km", p.paces?.unit)
        // Today's sessions with their steps in words.
        val sessions = Samples.danielsPlan.weeks.flatMap { it.days }.filter { it.date == PLAN_TODAY }.flatMap { it.sessions }
        assertEquals(sessions.size, p.today.size)
        sessions.zip(p.today).forEach { (s, f) ->
            assertEquals(s.title, f.title)
            assertEquals(s.steps?.let { describeSteps(it, Units.METRIC) }, f.steps)
        }
        assertTrue(p.today.any { it.steps != null }, "the fixture day is a structured session")
    }

    @Test
    fun planFactsUseMilesAndKeepAdaptationReasons() {
        val p = assertNotNull(planFacts(UnitSystem.IMPERIAL, listOf("VDOT raised to 46 after a 10k")).plan)
        assertEquals("/mi", p.paces?.unit)
        assertEquals(paceLadder(45.0, Units.IMPERIAL).lanes.first().label, p.paces?.paces?.first()?.pace)
        assertEquals(listOf("VDOT raised to 46 after a 10k"), p.adaptations)
    }

    @Test
    fun planPayloadHoldsDerivedFactsOnly() {
        val json = planFacts().toJson()
        val all = keys(Json.parseToJsonElement(json))
        listOf("streams", "laps", "heartRate", "speedMps", "name", "id", "rationale", "description", "candidates").forEach {
            assertFalse(it in all, "payload must not contain $it")
        }
        assertTrue(json.length < 2_000, "facts stay small: ${json.length} chars")
    }

    @Test
    fun aReplannedPlanNamesWhy() {
        val replanned = Samples.danielsPlan.copy(replanReason = "5 days off with a cold")
        val p = assertNotNull(buildPlanFacts(replanned, PLAN_TODAY, UnitSystem.METRIC, null, listOf("5 days off with a cold")).plan)
        assertEquals(listOf("5 days off with a cold"), p.adaptations, "listed once")
    }

    @Test
    fun legacyPlanHasNoPacesOrVdot() {
        val legacy = Samples.danielsPlan.copy(methodology = null)
        val p = assertNotNull(buildPlanFacts(legacy, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution).plan)
        assertEquals("legacy", p.methodology)
        assertNull(p.paces)
        assertNull(p.vdot)
    }

    @Test
    fun currentWeekClampsToThePlan() {
        assertEquals(1, currentPlanWeekNumber(Samples.danielsPlan, "2026-10-01"))
        assertEquals(1, currentPlanWeekNumber(Samples.danielsPlan, "2026-11-09"))
        assertEquals(2, currentPlanWeekNumber(Samples.danielsPlan, "2026-11-16"))
        assertEquals(12, currentPlanWeekNumber(Samples.danielsPlan, "2027-06-01"))
    }

    @Test
    fun theDateIsTheActivitysZoneOrElseTheGivenOne() {
        // 2026-11-01T08:00Z is still 31 October in Honolulu; an unknown or missing zone id falls back to the given zone.
        val unknown = Samples.detail.copy(activity = Samples.activity.copy(timeZone = "Not/AZone"))
        assertEquals("2026-10-31", buildActivityFacts(unknown, UnitSystem.METRIC, TimeZone.of("Pacific/Honolulu")).activity?.date)
        val none = Samples.detail.copy(activity = Samples.activity.copy(timeZone = null))
        assertEquals("2026-11-01", buildActivityFacts(none, UnitSystem.METRIC, TimeZone.UTC).activity?.date)
    }

    @Test
    fun paceIsZeroPaddedAndMissingWithoutSpeed() {
        val fast = Samples.detail.copy(activity = Samples.activity.copy(avgSpeedMps = 1000.0 / 245))
        assertEquals("4:05", buildActivityFacts(fast, UnitSystem.METRIC, TimeZone.UTC).activity?.avgPace)
        val still = Samples.detail.copy(activity = Samples.activity.copy(avgSpeedMps = 0.0))
        assertNull(buildActivityFacts(still, UnitSystem.METRIC, TimeZone.UTC).activity?.avgPace)
    }

    // ---- Today as the Today screen shows it ----

    private fun factsFor(view: TodayAdaptation) =
        buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution, adapted = view)

    @Test
    fun aMovedSessionIsExplainedAsTodayShowsIt() {
        val view = Samples.adapted(tired = true)
        val facts = factsFor(view)
        val p = assertNotNull(facts.plan)
        val saved = assertNotNull(planFacts().plan)
        assertEquals(assertNotNull(view.today).filter { it.type != WorkoutType.REST }.map { it.title }, p.today.map { it.title })
        assertEquals(saved.today, p.plannedToday, "what was planned")
        assertTrue(p.today.none { it.type == "interval" }, "the interval session is not today's any more: ${p.today}")
        assertTrue(assertNotNull(p.todayReasons).any { "Low readiness" in it }, "${p.todayReasons}")
        assertNull(p.safetyStop)
        assertTrue("replaces what was planned" in coachUserPrompt(facts))
        assertTrue(coachFactLines(facts).any { it.key == "planned_today" } && coachFactLines(facts).any { it.key == "today_reasons" })
    }

    @Test
    fun anUnchangedDayKeepsTheSameFactsAndPrompt() {
        val facts = factsFor(Samples.adapted())
        assertEquals(planFacts().toJson(), facts.toJson())
        assertEquals(coachUserPrompt(planFacts()), coachUserPrompt(facts))
    }

    @Test
    fun aSafetyStopLeavesOnlyItsMessage() {
        val facts = factsFor(Samples.adapted(note = "chest pain on the stairs"))
        val message = assertNotNull(facts.safetyMessage())
        assertTrue("medical professional" in message, message)
        val p = assertNotNull(facts.plan)
        assertTrue(p.today.isEmpty() && p.adaptations.isEmpty() && p.weekFocus.isEmpty())
        assertNull(p.paces)
        assertNull(p.plannedToday)
        val prompt = coachUserPrompt(facts)
        assertTrue("Do not explain, describe or suggest any session" in prompt)
        assertFalse("Explain today" in prompt)
        assertNull(planFacts().safetyMessage())
    }
}
