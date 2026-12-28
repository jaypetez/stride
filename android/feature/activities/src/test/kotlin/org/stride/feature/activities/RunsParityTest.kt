package org.stride.feature.activities

import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.insights.zoneShares
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.database.entity.RaceOverrideEntity
import org.stride.core.model.ActivityDetail
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Polyline
import org.stride.core.shared.runs.RaceFlag
import org.stride.core.shared.runs.RaceVerdictRow
import org.stride.core.shared.runs.RunFigureKind
import org.stride.core.shared.runs.RunPage
import org.stride.core.shared.runs.RunPageMetrics
import org.stride.core.shared.runs.RunPageRequest
import org.stride.core.shared.runs.RunStart
import org.stride.core.shared.runs.RunsFormat
import org.stride.core.shared.runs.RunsListRequest
import org.stride.core.shared.runs.RunsView
import org.stride.core.shared.runs.matches
import org.stride.core.shared.runs.runsFilters
import org.stride.core.shared.runs.runsList
import org.stride.core.ui.Format

/**
 * IOS-042: the iOS Runs screens read their numbers and text from core:shared's [RunsFormat] and [RunsView]; this
 * holds them to what this app's Runs screens show for the whole demo season, so both apps print the same values.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RunsParityTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun everyDemoRunFormatsAsTheAndroidScreensDo() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val list = fx.activities.observeActivities().first()
        assertTrue(list.isNotEmpty())
        for (units in UnitSystem.entries) {
            for (item in list) {
                val a = item.activity
                assertEquals(Format.distanceWithUnit(a.distanceM, units), RunsFormat.distanceWithUnit(a.distanceM, units))
                assertEquals(Format.distance(a.distanceM, units), RunsFormat.distance(a.distanceM, units))
                assertEquals(Format.duration(a.movingTimeSec ?: a.durationSec), RunsFormat.duration(a.movingTimeSec ?: a.durationSec))
                assertEquals(Format.paceWithUnit(a.avgSpeedMps, units), RunsFormat.paceWithUnit(a.avgSpeedMps, units))
                a.elevationGainM?.let { assertEquals(Format.elevation(it, units), RunsFormat.elevation(it, units)) }
                a.avgHr?.let { assertEquals(Format.number(it, 0), RunsFormat.number(it, 0)) }
                item.metrics?.let { m ->
                    assertEquals(Format.number(m.load, 0), RunsFormat.number(m.load, 0))
                    m.intensityFactor?.let { assertEquals(Format.number(it, 2), RunsFormat.number(it, 2)) }
                    m.efficiencyFactor?.let { assertEquals(Format.number(it, 2), RunsFormat.number(it, 2)) }
                    m.decouplingPct?.let { assertEquals(Format.number(it, 1), RunsFormat.number(it, 1)) }
                }
                assertEquals(a.sport.isRun, RunsView.isRun(a.sport.name))
            }
        }
    }

    @Test
    fun theMonthGroupsMatch() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val list = fx.activities.observeActivities().first()
        val android = groupByMonth(list).map { g -> g.key to g.activities.map { it.activity.id } }
        val shared = RunsView.months(
            list.map { RunStart(it.activity.id, it.activity.startEpochSec, it.activity.timeZone) },
            ZoneId.systemDefault().id
        ).map { it.key to it.activityIds }
        assertEquals(android, shared)
    }

    /** IOS-131: every filter's months and totals, and every row, as this app's list draws them. */
    @Test
    fun theWholeListMatches() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val list = fx.activities.observeActivities().first()
        val results = fx.holder.db.raceDao().allResults().map { RaceFlag(it.activityId, it.isRace) }
        val raceIds = fx.races.observeRaceIds().first()
        val filters = runsFilters(list.map { it.activity }, raceIds)
        for (units in UnitSystem.entries) {
            val request = RunsListRequest(
                list.map { it.activity },
                results,
                zone = ZoneId.systemDefault().id,
                imperial = units == UnitSystem.IMPERIAL
            )
            val shared = runsList(request, plan = null)
            assertEquals(filters.map { it.key }, shared.filters.map { it.key })
            assertTrue(filters.size > 2, "the demo season has races and other sports")
            for ((filter, months) in filters.zip(shared.filters.map { it.months })) {
                val android = groupByMonth(list.filter { filter.matches(it.activity, raceIds) })
                assertEquals(android.map { m -> m.key to m.activities.map { it.activity.id } }, months.map { it.key to it.activityIds })
                for ((a, s) in android.map { it.totals }.zip(months)) {
                    assertEquals(a.count to a.ofRuns, s.count to s.ofRuns)
                    assertEquals(if (a.distanceM > 0) Format.distanceWithUnit(a.distanceM, units, decimals = 1) else null, s.distance)
                    assertEquals(Format.durationShort(a.timeSec), s.time)
                }
            }
            val rows = shared.rows.associateBy { it.id }
            for (a in list.map { it.activity }) {
                val row = rows.getValue(a.id)
                assertEquals(Format.distanceWithUnit(a.distanceM, units), "${row.lead} ${row.leadUnit}")
                assertEquals(Format.duration(a.movingTimeSec ?: a.durationSec), row.time)
                assertEquals(if (a.sport.isRun) a.avgSpeedMps?.let { Format.paceWithUnit(it, units) } else null, row.pace)
                assertEquals(a.id in raceIds, row.isRace)
            }
        }
    }

    @Test
    fun theDetailFiguresZonesAndSplitsMatch() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        for (item in fx.activities.observeActivities().first()) {
            val detail = assertNotNull(fx.activities.observeDetail(item.activity.id).first())
            for (units in UnitSystem.entries) theFiguresMatch(detail, units)
            detail.metrics?.hrZoneSeconds?.let { seconds ->
                val bars = RunsView.zoneBars(seconds.joinToString(","))
                assertEquals(zoneShares(seconds), bars.map { it.share })
                bars.forEach { assertEquals(Format.percent(it.share), RunsFormat.percent(it.share)) }
                bars.forEach { assertEquals(Format.durationShort(it.seconds), RunsFormat.durationShort(it.seconds)) }
            }
            for (lap in detail.laps) {
                for (units in UnitSystem.entries) {
                    assertEquals(Format.distance(lap.distanceM, units), RunsFormat.distance(lap.distanceM, units))
                    assertEquals(Format.pace(lap.avgSpeedMps, units), RunsFormat.pace(lap.avgSpeedMps, units))
                    lap.elevationGainM?.let { assertEquals(Format.elevation(it, units), RunsFormat.elevation(it, units)) }
                }
            }
        }
    }

    /** The numbers under the hero of the shared run page (iOS) are the ones this app's page formats. */
    private fun theFiguresMatch(detail: ActivityDetail, units: UnitSystem) {
        val a = detail.activity
        val metrics = detail.metrics?.let { RunPageMetrics(it.load, it.loadMethod.name) }
        val page = RunPage.build(RunPageRequest(a, metrics, zone = "UTC", imperial = units == UnitSystem.IMPERIAL), null, detail.streams)
        assertEquals(Format.distance(a.distanceM, units) to Format.distanceUnit(units), page.lead.value to page.lead.unit)
        val expected = listOfNotNull(
            RunFigureKind.TIME to Format.duration(a.movingTimeSec ?: a.durationSec),
            a.avgSpeedMps?.takeIf { a.sport.isRun }?.let { RunFigureKind.PACE to Format.paceWithUnit(it, units) },
            a.avgHr?.let { RunFigureKind.HEART_RATE to "${Format.number(it, 0)} bpm" },
            a.elevationGainM?.let { RunFigureKind.CLIMB to Format.elevation(it, units) },
            a.avgCadenceSpm?.let { RunFigureKind.CADENCE to "${Format.number(it, 0)} spm" },
            detail.metrics?.let { RunFigureKind.LOAD to Format.number(it.load, 0) }
        )
        assertEquals(expected, page.figures.map { it.kind to listOfNotNull(it.value, it.unit).joinToString(" ") })
    }

    @Test
    fun theRaceMedalsMatch() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val results = fx.holder.db.raceDao().allResults()
        assertTrue(results.isNotEmpty())
        // Flip the scorer on two runs, as a user's confirm and reject would.
        results.take(2).forEach { r ->
            val verdict = if (r.isRace) "rejected" else "confirmed"
            fx.holder.db.raceDao().upsertOverride(RaceOverrideEntity(r.activityId, verdict, "2026-11-01T00:00:00Z"))
        }
        val overrides = fx.holder.db.raceDao().allOverrides()
        val shared = RunsView.raceActivityIds(
            results.map { RaceFlag(it.activityId, it.isRace) },
            overrides.map { RaceVerdictRow(it.activityId, it.verdict) }
        )
        assertEquals(fx.races.observeRaceIds().first(), shared)
    }

    @Test
    fun formattingMatchesOnASweepOfValues() {
        val values = (0..4000).map { it * 7.5 } + listOf(1.005, 2.675, 10.005, 0.045, 9.995, -0.4, 1e-9)
        for (v in values) {
            for (units in UnitSystem.entries) {
                assertEquals(Format.distance(v, units), RunsFormat.distance(v, units))
                assertEquals(Format.elevation(v, units), RunsFormat.elevation(v, units))
                assertEquals(Format.pace(v / 100, units), RunsFormat.pace(v / 100, units))
                assertEquals(Format.paceFromSecPerKm(v, units), RunsFormat.paceFromSecPerKm(v, units))
            }
            assertEquals(Format.duration(v), RunsFormat.duration(v))
            assertEquals(Format.durationShort(v), RunsFormat.durationShort(v))
            for (d in 0..2) assertEquals(Format.number(v / 10, d), RunsFormat.number(v / 10, d))
            assertEquals(Format.percent(v / 1000), RunsFormat.percent(v / 1000))
        }
    }

    /** MAP-022: the iOS full-screen map's layers and the runs-list thumbnails are the ones this app draws. */
    @Test
    fun theRouteMapLayersAndThumbnailsMatch() {
        val stored = RouteMapTest.timedRoute(1L)
        for (units in UnitSystem.entries) {
            for (trim in Polyline.ROUTE_TRIM_OPTIONS.map { it.metres }) {
                for (vdot in listOf(null, 50.0)) {
                    val android = routeMapLayers(stored, trim, units, vdot)
                    val shared = RunsView.routeLayers(
                        stored.polyline,
                        stored.distanceM?.toList(),
                        stored.timeSec?.toList(),
                        trim,
                        units == UnitSystem.IMPERIAL,
                        vdot
                    )
                    assertEquals(android?.route, shared?.route)
                    assertEquals(android?.segments, shared?.segments)
                    assertEquals(android?.markers, shared?.markers)
                    assertEquals(android?.bands, shared?.bands)
                }
                val thumbnail = thumbnailRoute(stored.polyline, trim)?.let { Polyline.project(it, 48f, 48f, 6f) }
                assertEquals(thumbnail, RunsView.routeThumbnail(stored.polyline, trim, 48f, 48f, 6f))
            }
        }
        val layers = assertNotNull(routeMapLayers(stored, 0, UnitSystem.METRIC, 50.0))
        assertTrue(layers.segments.isNotEmpty() && layers.markers.isNotEmpty())
    }
}
