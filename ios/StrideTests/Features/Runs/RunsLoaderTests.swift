import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The Runs screens' data (IOS-042): the demo season read from the store, grouped and formatted by the engine,
/// with the same wording as Android's Runs screens.
@Suite("Runs loader")
struct RunsLoaderTests {
    private let engine = StrideEngine.shared

    @Test("The list holds every activity, newest month first and newest first within a month")
    func listGroupsTheSeasonByMonth() throws {
        let store = try RunsFixture.store()
        let model = try RunsLoader.list(context: RunsFixture.context(store))
        let activities = try store.read { db in
            try ActivityRecord.order(Column("start_epoch_sec").desc).fetchAll(db)
        }
        #expect(!model.months.isEmpty)
        #expect(model.months.flatMap(\.rows).map(\.id) == activities.map(\.id))
        #expect(model.months.map(\.id) == model.months.map(\.id).sorted(by: >))
        #expect(model.months.first?.id == "2026-12")
        #expect(model.months.first?.title == "December 2026")
    }

    @Test("A row shows the engine's distance, time and pace, and the load and medal once stored")
    func rowsCarryEngineText() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        let before = try #require(try row(run.id, in: store))
        #expect(!before.isRace)
        #expect(
            before.metrics == [
                engine.distanceWithUnit(run.distanceM, units: .metric),
                engine.duration(run.movingTimeSec ?? run.durationSec),
                engine.paceWithUnit(speedMps: run.avgSpeedMps, units: .metric),
            ])

        try RunsFixture.addDerivedRows(for: run.id, in: store)
        let after = try #require(try row(run.id, in: store))
        #expect(after.isRace)
        #expect(after.metrics.last == "Load 87")

        let imperial = try RunsLoader.list(context: RunsFixture.context(store, units: .imperial))
        let mile = try #require(imperial.months.flatMap(\.rows).first { $0.id == run.id })
        #expect(mile.metrics.first == engine.distanceWithUnit(run.distanceM, units: .imperial))
        #expect(mile.metrics.first?.hasSuffix(" mi") == true)
    }

    @Test("A ride shows no pace")
    func ridesHaveNoPace() throws {
        let store = try RunsFixture.store()
        let model = try RunsLoader.list(context: RunsFixture.context(store))
        let rides = try store.read { db in try ActivityRecord.filter(Column("sport") == "CYCLE").fetchAll(db) }
        for ride in rides {
            let row = try #require(model.months.flatMap(\.rows).first { $0.id == ride.id })
            #expect(row.metrics.count == 2)
        }
    }

    @Test("A run's day and time are in its own zone")
    func dayTimeUsesTheActivityZone() {
        let context = RunsFixture.context(nil)
        // 2026-11-30T23:30Z: a Monday in London, already Tuesday in Tokyo.
        #expect(RunsLoader.dayTime(1_796_081_400, zone: "Europe/London", context: context) == "Mon 30 Nov · 23:30")
        #expect(RunsLoader.dayTime(1_796_081_400, zone: "Asia/Tokyo", context: context) == "Tue 1 Dec · 08:30")
        #expect(RunsLoader.dayTime(1_796_081_400, zone: nil, context: context) == "Mon 30 Nov · 23:30")
    }

    @Test("The detail carries stats, route, charts, splits and the demo attribution")
    func detailOfADemoRun() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        let detail = try #require(try RunsLoader.detail(activityId: run.id, context: RunsFixture.context(store)))
        #expect(detail.name == run.name)
        #expect(detail.subtitle.hasSuffix(" · \(engine.sportLabel(run.sport))"))
        #expect(detail.tiles.map(\.label).prefix(3) == ["Distance", "Time", "Pace"])
        #expect(detail.tiles[0].value == engine.distance(run.distanceM, units: .metric))
        let route = try #require(detail.route)
        let distance = engine.distanceWithUnit(run.distanceM, units: .metric)
        #expect(
            route.summary
                == "Route map of this \(distance) run, with the start marked in green and the finish in amber")
        #expect(route.map.start != nil)
        let heartRate = try #require(detail.heartRate)
        #expect(heartRate.points.count <= 240)
        #expect(heartRate.summary.hasPrefix("Heart rate over time, from "))
        let pace = try #require(detail.pace)
        #expect(pace.subtitle == "km pace over time · faster is higher")
        #expect(detail.splits?.rows.first?.number == "1")
        #expect(detail.load == nil)
        #expect(detail.zones == nil)
        #expect(RunsText.attribution(source: detail.source) == "Synthetic demo data — not from Garmin")
        #expect(RunsText.attribution(source: "GARMIN") == "Data from Garmin Connect")
        #expect(RunsText.attribution(source: "FIT_IMPORT") == "Imported from a FIT file")
        #expect(RunsText.attribution(source: "APPLE_HEALTH") == "Read from Apple Health")
    }

    @Test("Stored metrics fill the load, zones and efficiency cards")
    func detailWithMetrics() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        try RunsFixture.addDerivedRows(for: run.id, in: store)
        let detail = try #require(try RunsLoader.detail(activityId: run.id, context: RunsFixture.context(store)))
        let load = try #require(detail.load)
        #expect(load.value == "87")
        #expect(load.method == "rTSS (pace)")
        #expect(load.intensity == "0.90")
        let zones = try #require(detail.zones)
        #expect(zones.rows.map(\.label) == ["Z1", "Z2", "Z3", "Z4", "Z5"])
        #expect(zones.rows[1].fraction == 1)
        #expect(zones.rows[1].valueText == "44% · 20m")
        #expect(zones.summary.hasPrefix("Time in heart-rate zones: zone 1 11%"))
        #expect(detail.efficiency.map(\.value) == ["1.42", "3.8 %"])
    }

    @Test("The privacy trim hides a route it leaves nothing of; a missing run is nil")
    func detailEdges() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        try store.write { db in
            // About 111 m long: the 200 m trim at each end leaves nothing to draw.
            let short = RouteRecord(
                activityId: run.id, polyline: "_riyH?gE?", pointCount: 2, timeSec: nil, distanceM: nil)
            try short.save(db)
        }
        let trimmed = try RunsLoader.detail(activityId: run.id, context: RunsFixture.context(store, trimMetres: 200))
        #expect(trimmed?.route == nil)
        let untrimmed = try RunsLoader.detail(activityId: run.id, context: RunsFixture.context(store))
        #expect(untrimmed?.route != nil)
        #expect(try RunsLoader.detail(activityId: -1, context: RunsFixture.context(store)) == nil)
        // A run without GPS (treadmill, indoor, manual) has no route: no card, so no empty map frame.
        try store.write { db in _ = try RouteRecord.deleteOne(db, key: run.id) }
        let indoor = try RunsLoader.detail(activityId: run.id, context: RunsFixture.context(store))
        #expect(indoor != nil)
        #expect(indoor?.route == nil)
        #expect(try RunsLoader.detail(activityId: run.id, context: RunsFixture.context(nil)) == nil)
        #expect(try RunsLoader.list(context: RunsFixture.context(nil)).months.isEmpty)
    }

    @Test("Demo mode stores the season's routes, the line only")
    func demoRoutesAreStored() throws {
        let store = try RunsFixture.store()
        let routes = try store.read { db in try RouteRecord.fetchAll(db) }
        #expect(!routes.isEmpty)
        for route in routes {
            #expect(route.pointCount == (try engine.decodeRoute(route.polyline)).count)
            #expect(route.timeSec == nil && route.distanceM == nil)
        }
    }

    @Test("Units read as metric unless set to imperial")
    func unitsSetting() throws {
        let defaults = try #require(UserDefaults(suiteName: "RunsLoaderTests.units"))
        defaults.removePersistentDomain(forName: "RunsLoaderTests.units")
        let setting = UnitsSetting(defaults: defaults)
        #expect(setting.units == .metric)
        setting.units = .imperial
        #expect(setting.units == .imperial)
        defaults.set("furlongs", forKey: UnitsSetting.storageKey)
        #expect(setting.units == .metric)
    }

    @Test("MapKit tiles never load in the test host or with -StrideNoMapTiles")
    func mapTilesAreOffInTests() {
        #expect(!RouteMapTiles.enabled)
        #expect(RouteMapTiles.allowed(arguments: [], isTestHost: false))
        #expect(!RouteMapTiles.allowed(arguments: [RouteMapTiles.disableArgument], isTestHost: false))
        #expect(!RouteMapTiles.allowed(arguments: [], isTestHost: true))
    }

    @Test("A routed run's row carries the engine's thumbnail; a run without GPS has none")
    func rowsCarryThumbnails() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        let thumbnail = try #require(try row(run.id, in: store)?.thumbnail)
        #expect(thumbnail.xs.count >= 2 && thumbnail.xs.count <= 64)
        #expect(thumbnail.xs.allSatisfy { (0...RunThumbnailBox.size).contains($0) })
        let routed = try store.read { db in Set(try RouteRecord.fetchAll(db).map(\.activityId)) }
        let rows = try RunsLoader.list(context: RunsFixture.context(store)).months.flatMap(\.rows)
        for listed in rows {
            #expect((listed.thumbnail != nil) == routed.contains(listed.id))
        }
    }

    @Test("The full-screen map's layers: the line only for the demo, markers once the route has timing")
    func detailCarriesMapLayers() throws {
        let store = try RunsFixture.store()
        let run = try RunsFixture.routedRun(in: store)
        let context = RunsFixture.context(store)
        let plain = try #require(try RunsLoader.detail(activityId: run.id, context: context)?.route)
        #expect(plain.layers.geometry == plain.map)
        #expect(plain.layers.markers.isEmpty && plain.layers.segments.isEmpty)
        try RunsFixture.addRouteTiming(for: run.id, in: store)
        let timed = try #require(try RunsLoader.detail(activityId: run.id, context: context)?.route)
        #expect(!timed.layers.markers.isEmpty)
        #expect(timed.layers.markers.first?.label == "1")
        // No saved plan, so no training pace: the line stays plain.
        #expect(timed.layers.segments.isEmpty)
        #expect(timed.units == .metric)
    }

    @Test("The full-screen map's wording")
    func fullMapText() {
        #expect(RunsText.fullMapSummary(markers: 0).hasSuffix("start and finish marked"))
        #expect(RunsText.fullMapSummary(markers: 1).hasSuffix("1 distance marker"))
        #expect(RunsText.fullMapSummary(markers: 7).hasSuffix("7 distance markers"))
        #expect(RunsText.markersKey(.imperial) == "Markers every mile")
        #expect(RunsText.legendSummary(["E", "T"]) == "Pace bands: E · Easy, T · Threshold")
        #expect(RouteBandColors.color("T") == ChartColors.routeBandT)
    }

    private func row(_ id: Int64, in store: StrideStore) throws -> RunRowModel? {
        try RunsLoader.list(context: RunsFixture.context(store)).months.flatMap(\.rows).first { $0.id == id }
    }
}
