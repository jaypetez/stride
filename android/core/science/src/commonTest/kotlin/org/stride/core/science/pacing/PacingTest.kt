package org.stride.core.science.pacing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.applyHeatToWorkout
import org.stride.core.science.coach.makeSession
import org.stride.core.science.heat.heatAdjustPace
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.validateNextWorkoutHeat

/** Guardrails of the pacing plan, the heat adjustment and the GPX reader beyond the goldens. */
class PacingTest {
    private val marathon = PacingInput(distanceM = 42_195.0, targetSec = 12_600.0)
    private val conditions = (-10..45 step 5).flatMap { t ->
        listOf(-5, 0, 10, 20, 30).filter { it <= t }.map { t.toDouble() to it.toDouble() }
    }

    @Test
    fun bothSplitTablesSumToTheTargetInEveryCase() {
        val hills = List(200) { ElevationPoint(it * 212.0, 50.0 + (it % 7) * 9) }
        for (strategy in PacingStrategy.entries) {
            for (profile in listOf(null, hills)) {
                val plan = pacingPlan(marathon.copy(strategy = strategy.wire, profile = profile, tempC = 24.0, dewPointC = 16.0))
                for (table in listOf(plan.km, plan.mile)) {
                    assertEquals(plan.targetSec, table.sumOf { it.timeSec })
                    assertEquals(plan.targetSec, table.last().cumulativeSec)
                    assertTrue(table.all { it.timeSec > 0 })
                }
            }
        }
    }

    @Test
    fun theFirstFiveKilometresAreNeverFasterThanTheAverage() {
        for (strategy in PacingStrategy.entries) {
            val plan = pacingPlan(marathon.copy(strategy = strategy.wire))
            assertTrue(plan.km.take(5).all { it.paceSecPerKm >= plan.avgPaceSecPerKm }, strategy.wire)
        }
    }

    @Test
    fun heatOnlyEverSlows() {
        val interval = makeSession(WorkoutType.INTERVAL, 50.0, 3.9)
        for ((t, d) in conditions) {
            val heat = heatAdjustmentPct(t, d)
            val race = pacingPlan(marathon.copy(tempC = t, dewPointC = d))
            assertTrue(race.targetSec >= marathon.targetSec, "$t/$d")
            val pace = heatAdjustPace(300.0, t, d).paceSecPerKm
            assertTrue(if (heat.notRecommended) pace == null else pace!! >= 300.0, "$t/$d")
            val session = applyHeatToWorkout(interval, heat)
            assertTrue(validateNextWorkoutHeat(session, heat).isEmpty(), "$t/$d")
            session.targetPaceSecPerKm?.let { assertTrue(it >= interval.targetPaceSecPerKm!!, "$t/$d") }
            assertTrue(session.targetTss!! <= interval.targetTss!!, "$t/$d")
        }
    }

    private fun gpx(body: String) = "<gpx><trk><trkseg>$body</trkseg></trk></gpx>"

    private fun pt(lat: String, ele: String?) = "<trkpt lat=\"$lat\" lon=\"1\">" + (ele?.let { "<ele>$it</ele>" } ?: "") + "</trkpt>"

    @Test
    fun gpxReadsTracksRoutesPrefixesAndSelfClosingPoints() {
        val plain = parseGpxProfile(gpx(pt("50.00", "10") + pt("50.01", null) + pt("50.02", "20")))
        assertEquals(listOf(10.0, 20.0), plain.map { it.elevationM })
        assertEquals(2224.0, plain.last().distanceM, 1.0)
        assertEquals(plain, parseGpxProfile(gpx(pt("50.00", "10") + "<trkpt lat='50.01' lon='1'/>" + pt("50.02", "20"))))
        val prefixed = gpx(pt("50.00", "10") + pt("50.01", null) + pt("50.02", "20"))
            .replace("</trkpt", "</g:trkpt").replace("<trkpt", "<g:trkpt")
        assertEquals(plain, parseGpxProfile(prefixed))
        assertEquals(2, parseGpxProfile((pt("50.00", "10") + pt("50.02", "20")).replace("trkpt", "rtept")).size)
    }

    @Test
    fun gpxIgnoresCommentsAndPointsThatAreNotOnEarth() {
        val good = pt("50.00", "10") + pt("50.02", "20")
        val expected = parseGpxProfile(gpx(good))
        val noise = "<!--" + pt("10", "1") + "-->"
        assertEquals(expected, parseGpxProfile(gpx(noise + good + pt("NaN", "5") + pt("91", "5") + pt("1e999", "5"))))
        assertEquals(1, parseGpxProfile(gpx(good + pt("50.03", "0x10"))).count { it.elevationM == 20.0 })
    }

    @Test
    fun hostileGpxFilesAreRefusedWithoutExpandingAnything() {
        val doctype = "<?xml version=\"1.0\"?><!DOCTYPE gpx [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
        val xxe = doctype + gpx(pt("50", "&x;") + pt("51", "&x;"))
        assertFailsWith<IllegalArgumentException> { parseGpxProfile(xxe) }
        assertFailsWith<IllegalArgumentException> { parseGpxProfile(gpx(pt("50", "&x;") + pt("51", "&x;"))) }
        assertFailsWith<IllegalArgumentException> { parseGpxProfile(" ".repeat(GPX_MAX_CHARS + 1)) }
        assertFailsWith<IllegalArgumentException> { parseGpxProfile("<trkpt lat=\"1\" lon=\"1\">".repeat(GPX_MAX_POINTS + 1)) }
        assertFailsWith<IllegalArgumentException> { parseGpxProfile("") }
        // Unclosed tags, points, comments and quotes: linear work, a plain refusal.
        for (junk in listOf("<", "<trkpt ", "<ele>", "<trkpt lat=\"", "<!--", "</trkpt")) {
            assertFailsWith<IllegalArgumentException>(junk) { parseGpxProfile(junk.repeat(200_000)) }
            assertFailsWith<IllegalArgumentException>(junk) { parseGpxProfile(junk.repeat(200_000) + ">") }
        }
    }

    @Test
    fun anImpossibleProfileIsNamedNotPaced() {
        assertEquals(
            "Course profile elevations must be between -500 and 9000 m.",
            pacingInputError(marathon.copy(profile = listOf(ElevationPoint(0.0, 0.0), ElevationPoint(1.0, 99_999.0))))
        )
        assertFailsWith<IllegalArgumentException> { pacingPlan(marathon.copy(targetSec = Double.NaN)) }
        assertNull(pacingInputError(marathon))
    }
}
