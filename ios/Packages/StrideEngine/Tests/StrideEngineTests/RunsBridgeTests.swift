import Foundation
import StrideEngine
import Testing

/// The Runs screens' engine calls through the facade (IOS-042): the same text as Android's `Format` (the values of
/// core:shared's `RunsViewTest`, which Android's `RunsParityTest` holds to the Android screens).
@Suite struct RunsBridgeTests {
    let engine = StrideEngine.shared

    @Test func formatsAsAndroidDoes() {
        #expect(engine.distance(10_234, units: .metric) == "10.23")
        #expect(engine.distance(10_234, units: .imperial) == "6.36")
        #expect(engine.distance(10_005, units: .metric) == "10.01")
        #expect(engine.distanceWithUnit(10_234, units: .metric) == "10.23 km")
        #expect(engine.distanceUnit(.imperial) == "mi")
        #expect(engine.pace(speedMps: 1000.0 / 300, units: .metric) == "5:00")
        #expect(engine.paceWithUnit(speedMps: 1000.0 / 300, units: .imperial) == "8:03 /mi")
        #expect(engine.pace(speedMps: nil, units: .metric) == "–")
        #expect(engine.pace(secPerKm: 270, units: .metric) == "4:30")
        #expect(engine.paceUnit(.metric) == "/km")
        #expect(engine.duration(3723) == "1:02:03")
        #expect(engine.duration(3252) == "54:12")
        #expect(engine.durationShort(3723) == "1h 2m")
        #expect(engine.elevation(123.4, units: .imperial) == "405 ft")
        #expect(engine.number(1.055, decimals: 2) == "1.06")
        #expect(engine.percent(0.4215) == "42%")
        #expect(engine.missingValue == "–")
    }

    @Test func readsSports() {
        #expect(engine.isRun(sport: "TRAIL_RUN"))
        #expect(!engine.isRun(sport: "CYCLE"))
        #expect(engine.sportLabel("CYCLE") == "Ride")
    }

    @Test func groupsByMonthInTheActivityZone() throws {
        let late: Int64 = 1_796_081_400  // 2026-11-30T23:30Z, already December in Tokyo
        let months = try engine.runMonths(
            [
                RunStart(id: 1, startEpochSec: late, timeZone: "UTC"),
                RunStart(id: 2, startEpochSec: late + 60, timeZone: "Asia/Tokyo"),
                RunStart(id: 3, startEpochSec: late - 3_456_000, timeZone: nil),
            ],
            fallbackZone: "UTC")
        #expect(months.map(\.key) == ["2026-12", "2026-11", "2026-10"])
        #expect(months.map(\.activityIds) == [[2], [1], [3]])
        #expect(months[0].year == 2026 && months[0].month == 12)
    }

    @Test func aRaceVerdictAlwaysWins() throws {
        let ids = try engine.raceActivityIds(
            results: [
                RaceFlag(activityId: 1, isRace: true), RaceFlag(activityId: 2, isRace: false),
                RaceFlag(activityId: 3, isRace: true),
            ],
            overrides: [
                RaceVerdict(activityId: 2, verdict: "confirmed"), RaceVerdict(activityId: 3, verdict: "rejected"),
            ])
        #expect(ids == [1, 2])
    }

    @Test func chartsTheDemoStreams() throws {
        let season = try engine.demoSeason(today: "2026-11-01")
        let streams = try #require(season.activities.compactMap(\.streams).first)
        let charts = try #require(
            try engine.runCharts(timeSec: streams.timeSec, heartRate: streams.heartRate, speedMps: streams.speedMps))
        #expect(charts.timeSec.count <= 240)
        #expect(charts.paceSecPerKm?.count == charts.timeSec.count)
        #expect(charts.ticks.first?.index == 0)
        #expect(charts.ticks.last?.index == charts.timeSec.count - 1)
        let range = try #require(charts.heartRateRange)
        #expect(range.min <= range.max)
        #expect(try engine.runCharts(timeSec: [0], heartRate: nil, speedMps: nil) == nil)
    }

    @Test func barsTheStoredZoneSeconds() {
        let bars = engine.zoneBars(storedZoneSeconds: "60,180,60,0,0")
        #expect(bars.map(\.zone) == [1, 2, 3, 4, 5])
        #expect(bars.map(\.share) == [0.2, 0.6, 0.2, 0, 0])
        #expect(bars[1].fraction == 1)
        #expect(bars[1].seconds == 180)
        #expect(engine.zoneBars(storedZoneSeconds: nil).isEmpty)
    }

    @Test func drawsTheDemoRouteInItsBox() throws {
        let season = try engine.demoSeason(today: "2026-11-01")
        let line = try #require(season.activities.compactMap(\.route).first)
        let drawing = try #require(
            try engine.routeDrawing(polyline: line, trimMetres: 0, width: 300, height: 200, padding: 16))
        #expect(drawing.xs.count == drawing.ys.count)
        #expect(drawing.xs.allSatisfy { (0...300).contains($0) })
        #expect(drawing.ys.allSatisfy { (0...200).contains($0) })
        #expect(try engine.hasRouteDrawing(polyline: line, trimMetres: 1000))
        #expect(try engine.routeDrawing(polyline: nil, trimMetres: 0, width: 300, height: 200, padding: 16) == nil)
        #expect(try !engine.hasRouteDrawing(polyline: "", trimMetres: 0))
    }

    @Test func mapsTheTrimmedDemoRouteWithItsBounds() throws {
        let season = try engine.demoSeason(today: "2026-11-01")
        let line = try #require(season.activities.compactMap(\.route).first)
        let full = try #require(try engine.routeMap(polyline: line, trimMetres: 0))
        #expect(full.points == (try engine.decodeRoute(line)))
        #expect(full.start == full.points.first)
        #expect(full.points.allSatisfy { (full.south...full.north).contains($0.lat) })
        #expect(full.points.allSatisfy { (full.west...full.east).contains($0.lng) })
        let trimmed = try #require(try engine.routeMap(polyline: line, trimMetres: 500))
        #expect(trimmed.start != full.start)
        #expect(try engine.routeMap(polyline: nil, trimMetres: 0) == nil)
        #expect(try engine.routeMap(polyline: "", trimMetres: 0) == nil)
    }

    @Test func thumbnailsTheTrimmedDemoRoute() throws {
        let season = try engine.demoSeason(today: "2026-11-01")
        let line = try #require(season.activities.compactMap(\.route).first)
        let thumbnail = try #require(
            try engine.routeThumbnail(polyline: line, trimMetres: 0, width: 48, height: 48, padding: 6))
        #expect(thumbnail.xs.count >= 2 && thumbnail.xs.count <= 64)
        #expect(thumbnail.xs.allSatisfy { (0...48).contains($0) })
        #expect(try engine.routeThumbnail(polyline: nil, trimMetres: 0, width: 48, height: 48, padding: 6) == nil)
    }

    @Test func layersTheTimedRouteWithMarkersAndBands() throws {
        // The demo line with a channel every fix: 100 m apart, 36 s each, 24 s through the middle third.
        let season = try engine.demoSeason(today: "2026-11-01")
        let line = try #require(season.activities.compactMap(\.route).first)
        let points = try engine.decodeRoute(line)
        let metres = points.indices.map { Double($0) * 100 }
        var seconds: [Double] = [0]
        for index in 1..<points.count {
            let middle = (points.count / 3..<points.count * 2 / 3).contains(index)
            seconds.append(seconds[index - 1] + (middle ? 24 : 36))
        }
        let layers = try #require(
            try engine.routeLayers(
                polyline: line, distanceM: metres, timeSec: seconds, trimMetres: 0, units: .metric, vdot: 50))
        #expect(layers.geometry.points.count == points.count)
        #expect(layers.markers.first?.label == "1")
        #expect(layers.segments.count >= 2)
        #expect(Set(layers.segments.map(\.band)) == Set(layers.bands))
        let drawing = try engine.routeLayersDrawing(layers, width: 300, height: 400, padding: 16)
        #expect(drawing.segments.map(\.band) == layers.segments.map(\.band))
        #expect(drawing.markers?.xs.count == layers.markers.count)
        #expect(drawing.line.xs.allSatisfy { (0...300).contains($0) })
        let untimed = try #require(
            try engine.routeLayers(
                polyline: line, distanceM: nil, timeSec: nil, trimMetres: 0, units: .metric, vdot: 50))
        #expect(untimed.markers.isEmpty && untimed.segments.isEmpty && untimed.bands.isEmpty)
        #expect(
            try engine.routeLayers(
                polyline: nil, distanceM: nil, timeSec: nil, trimMetres: 0, units: .metric, vdot: nil) == nil)
    }
}
