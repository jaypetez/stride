package org.stride.core.shared.runs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.RoutePaceBand
import org.stride.core.science.route.RouteSplitUnit
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFixtures

/** IOS-042: the Runs screens' numbers and text, the same on every target (Android's FormatTest values). */
class RunsViewTest {
    @Test
    fun formatsDistancesPacesAndDurationsAsAndroidDoes() {
        assertEquals("10.23", RunsFormat.distance(10_234.0, UnitSystem.METRIC))
        assertEquals("6.36", RunsFormat.distance(10_234.0, UnitSystem.IMPERIAL))
        assertEquals("10.23 km", RunsFormat.distanceWithUnit(10_234.0, UnitSystem.METRIC))
        assertEquals("10.01", RunsFormat.distance(10_005.0, UnitSystem.METRIC))
        assertEquals("5:00", RunsFormat.pace(1000.0 / 300, UnitSystem.METRIC))
        assertEquals("8:03", RunsFormat.pace(1000.0 / 300, UnitSystem.IMPERIAL))
        assertEquals("8:03 /mi", RunsFormat.paceWithUnit(1000.0 / 300, UnitSystem.IMPERIAL))
        assertEquals("–", RunsFormat.pace(0.0, UnitSystem.METRIC))
        assertEquals("–", RunsFormat.pace(null, UnitSystem.METRIC))
        assertEquals("4:30", RunsFormat.paceFromSecPerKm(270.0, UnitSystem.METRIC))
        assertEquals("–", RunsFormat.paceFromSecPerKm(Double.NaN, UnitSystem.METRIC))
        assertEquals("54:12", RunsFormat.duration(3252.0))
        assertEquals("1:02:03", RunsFormat.duration(3723.0))
        assertEquals("0:00", RunsFormat.duration(-5.0))
        assertEquals("1h 2m", RunsFormat.durationShort(3723.0))
        assertEquals("42m", RunsFormat.durationShort(2520.0))
        assertEquals("123 m", RunsFormat.elevation(123.4, UnitSystem.METRIC))
        assertEquals("405 ft", RunsFormat.elevation(123.4, UnitSystem.IMPERIAL))
        assertEquals("1.06", RunsFormat.number(1.055, 2))
        assertEquals("42%", RunsFormat.percent(0.4215))
    }

    @Test
    fun groupsByMonthInTheActivityZoneNewestFirst() {
        // 2026-11-30T23:30Z is already December in Tokyo.
        val late = 1_796_081_400L
        val months = RunsView.months(
            listOf(
                RunStart(1, late, "UTC"),
                RunStart(2, late + 60, "Asia/Tokyo"),
                RunStart(3, late - 86_400 * 40, null),
                RunStart(4, late, "not a zone")
            ),
            fallbackZone = "UTC"
        )
        assertEquals(listOf("2026-12", "2026-11", "2026-10"), months.map { it.key })
        assertEquals(listOf(2L), months[0].activityIds)
        assertEquals(listOf(1L, 4L), months[1].activityIds)
        assertEquals(listOf(3L), months[2].activityIds)
    }

    @Test
    fun aRaceVerdictAlwaysWins() {
        val ids = RunsView.raceActivityIds(
            results = listOf(RaceFlag(1, true), RaceFlag(2, false), RaceFlag(3, true), RaceFlag(4, false)),
            overrides = listOf(
                RaceVerdictRow(2, "confirmed"),
                RaceVerdictRow(3, "rejected"),
                RaceVerdictRow(4, "maybe"),
                RaceVerdictRow(9, "confirmed")
            )
        )
        assertEquals(setOf(1L, 2L), ids)
    }

    @Test
    fun chartsDownsampleTheDemoStreams() {
        val run = DemoDataGenerator.generate(LocalDate.parse("2026-11-01")).activities.first { it.streams != null }
        val s = assertNotNull(run.streams)
        val charts = assertNotNull(RunsView.charts(s.timeSec.toList(), s.heartRate?.toList(), s.speedMps?.toList()))
        assertTrue(charts.timeSec.size <= RunsView.MAX_CHART_POINTS)
        assertEquals(charts.timeSec.size, charts.paceSecPerKm?.size)
        assertEquals(listOf(0, charts.timeSec.lastIndex), listOf(charts.ticks.first().index, charts.ticks.last().index))
        val range = assertNotNull(charts.heartRateRange)
        assertTrue(range.min <= range.max)
        assertNull(RunsView.charts(listOf(0.0), null, null))
        assertNull(RunsView.charts(listOf(0.0, 1.0), listOf(Double.NaN, Double.NaN), null))
    }

    @Test
    fun downsamplingAveragesBucketsAndKeepsGaps() {
        assertEquals(listOf(1.5, 3.5), RunsView.downsample(listOf(1.0, 2.0, 3.0, 4.0), 2))
        assertEquals(listOf(Double.NaN, 4.0), RunsView.downsample(listOf(Double.NaN, Double.NaN, Double.NaN, 4.0), 2))
        assertTrue(RunsView.paceSecPerKm(0.2).isNaN())
        assertEquals(250.0, RunsView.paceSecPerKm(4.0))
        assertNull(RunsView.range(listOf(Double.NaN)))
    }

    @Test
    fun zoneBarsComeFromTheStoredColumn() {
        val bars = RunsView.zoneBars("60,180,60,0,0")
        assertEquals(listOf(1, 2, 3, 4, 5), bars.map { it.zoneNumber })
        assertEquals(listOf(0.2, 0.6, 0.2, 0.0, 0.0), bars.map { it.share })
        assertEquals(1.0, bars[1].fraction)
        assertEquals(180.0, bars[1].seconds)
        assertTrue(RunsView.zoneBars(null).isEmpty())
        assertTrue(RunsView.zoneBars("0,0,0,0,0").isEmpty())
    }

    @Test
    fun theRouteDrawingHonoursTheTrim() {
        val run = DemoDataGenerator.generate(LocalDate.parse("2026-11-01")).activities.first { it.route != null }
        val drawing = assertNotNull(RunsView.routeDrawing(run.route, 0, 300f, 200f, 16f))
        assertTrue(drawing.xs.all { it in 0f..300f } && drawing.ys.all { it in 0f..200f })
        assertTrue(RunsView.hasRouteDrawing(run.route, 1000))
        // About 111 m long: a 200 m trim at each end leaves nothing to draw.
        val short = Polyline.encode(listOf(LatLng(51.5, 0.0), LatLng(51.501, 0.0)))
        assertTrue(RunsView.hasRouteDrawing(short, 0))
        assertFalse(RunsView.hasRouteDrawing(short, 200))
        assertNull(RunsView.routeDrawing(short, 200, 300f, 200f, 16f))
        assertNull(RunsView.routeDrawing(null, 0, 300f, 200f, 16f))
        assertFalse(RunsView.hasRouteDrawing("", 0))
    }

    @Test
    fun theRouteMapIsTheTrimmedLineWithItsBounds() {
        val run = DemoDataGenerator.generate(LocalDate.parse("2026-11-01")).activities.first { it.route != null }
        val full = assertNotNull(RunsView.routeMap(run.route, 0))
        assertEquals(Polyline.route(run.route), full)
        val trimmed = assertNotNull(RunsView.routeMap(run.route, 500))
        assertTrue(trimmed != full && trimmed.start != full.start)
        assertEquals(Polyline.bounds(trimmed.points), trimmed.bounds)
        assertTrue(trimmed.points.all { it.lat in trimmed.bounds.south..trimmed.bounds.north })
        val short = Polyline.encode(listOf(LatLng(51.5, 0.0), LatLng(51.501, 0.0)))
        assertNull(RunsView.routeMap(short, 200))
        assertNull(RunsView.routeMap(null, 0))
        assertNull(RunsView.routeMap("", 0))
    }

    @Test
    fun sportsReadTheirLabels() {
        assertTrue(RunsView.isRun("TRAIL_RUN"))
        assertFalse(RunsView.isRun("CYCLE"))
        assertEquals("Ride", RunsView.sportLabel("CYCLE"))
        assertEquals("Other", RunsView.sportLabel("PADDLE"))
    }

    /** A 5 km straight line north with a fix every 50 m: 4 min/km, then 6 min/km, then 4 min/km again. */
    private object TimedLine {
        private const val FIXES = 101
        private const val STEP_M = 50.0
        val points = List(FIXES) { i -> LatLng(51.5 + i * STEP_M / 111_195.0, 0.0) }
        val polyline = Polyline.encode(points)
        val distanceM = List(FIXES) { i -> i * STEP_M }
        val timeSec = List(FIXES) { i -> (0 until i).sumOf { j -> if (j in 35 until 65) 18.0 else 12.0 } }
    }

    @Test
    fun theRouteLayersCarryMarkersAndPaceBandsOnTheTrimmedLine() {
        val layers = assertNotNull(
            RunsView.routeLayers(TimedLine.polyline, TimedLine.distanceM, TimedLine.timeSec, 0, false, 50.0)
        )
        assertEquals(Polyline.route(TimedLine.polyline), layers.route)
        assertEquals(listOf("1", "2", "3", "4", "5"), layers.markers.map { it.label })
        assertTrue(layers.markers.all { it.unit == RouteSplitUnit.KM })
        assertTrue(layers.segments.size >= 2, "a slow middle between two fast ends")
        assertEquals(RoutePaceBand.entries.filter { b -> layers.segments.any { it.band == b } }, layers.bands)
        // Miles, and the trim keeps only the markers on what is left.
        val miles = assertNotNull(
            RunsView.routeLayers(TimedLine.polyline, TimedLine.distanceM, TimedLine.timeSec, 1000, true, 50.0)
        )
        assertEquals(listOf("1", "2"), miles.markers.map { it.label })
        assertTrue(miles.route.points.size < layers.route.points.size)
        // No VDOT: markers but no pace colours. No timing: the line only.
        val plain = assertNotNull(
            RunsView.routeLayers(TimedLine.polyline, TimedLine.distanceM, TimedLine.timeSec, 0, false, null)
        )
        assertTrue(plain.segments.isEmpty() && plain.bands.isEmpty() && plain.markers.size == 5)
        val untimed = assertNotNull(RunsView.routeLayers(TimedLine.polyline, null, null, 0, false, 50.0))
        assertTrue(untimed.segments.isEmpty() && untimed.markers.isEmpty())
        assertNull(RunsView.routeLayers(null, null, null, 0, false, null))
    }

    @Test
    fun theLayersDrawingSharesTheLinesFrame() {
        val layers = assertNotNull(
            RunsView.routeLayers(TimedLine.polyline, TimedLine.distanceM, TimedLine.timeSec, 0, false, 50.0)
        )
        val drawing = RunsView.routeLayersDrawing(layers, 300f, 400f, 16f)
        assertEquals(Polyline.project(layers.route, 300f, 400f, 16f), drawing.line)
        assertEquals(layers.segments.map { it.band }, drawing.segments.map { it.band })
        val first = drawing.segments.first().drawing
        assertEquals(drawing.line.xs.first(), first.xs.first())
        assertEquals(drawing.line.ys.first(), first.ys.first())
        assertEquals(layers.markers.size, assertNotNull(drawing.markers).xs.size)
        val untimed = assertNotNull(RunsView.routeLayers(TimedLine.polyline, null, null, 0, false, null))
        assertNull(RunsView.routeLayersDrawing(untimed, 300f, 400f, 16f).markers)
    }

    @Test
    fun theThumbnailIsTheTrimmedLineSimplified() {
        val run = DemoDataGenerator.generate(LocalDate.parse("2026-11-01")).activities.first { it.route != null }
        val thumb = assertNotNull(RunsView.routeThumbnail(run.route, 0, 48f, 48f, 6f))
        assertTrue(thumb.xs.size in 2..RunsView.THUMBNAIL_MAX_POINTS)
        assertTrue(thumb.xs.all { it in 0f..48f } && thumb.ys.all { it in 0f..48f })
        val short = Polyline.encode(listOf(LatLng(51.5, 0.0), LatLng(51.501, 0.0)))
        assertNull(RunsView.routeThumbnail(short, 200, 48f, 48f, 6f))
        assertNull(RunsView.routeThumbnail(null, 0, 48f, 48f, 6f))
    }

    @Test
    fun aDanielsPlanGivesItsVdot() {
        val (_, request) = PlanFixtures.requests.first()
        val plan = assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context())).plan
        val vdot = assertNotNull(RunsView.planVdot(plan))
        assertTrue(vdot in 30.0..85.0)
        assertNull(RunsView.planVdot(plan.copy(weeks = emptyList())))
    }
}
