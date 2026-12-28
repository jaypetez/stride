import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The Fitness tab as the Progress hub (NAV-031): the iOS database path gives the tiles core:shared pins for the demo
/// season (metric-tiles-screen.json) and the Fitness cards fitness-screen.json pins, an empty database shows the
/// engine's empty reasons, the range switch and the related tiles drive the metric pages, and each of Android's
/// states.
@MainActor
@Suite("Progress model")
struct ProgressModelTests {
    let engine = StrideEngine.shared

    @Test("The synced demo season's hub is the one metric-tiles-screen.json pins: all 13 tiles, in hub order")
    func hubMatchesTheGolden() throws {
        let model = try FitnessFixture.syncedModel()
        #expect(model.phase == .ready)
        #expect(model.tiles.map(\.id) == MetricId.allCases)
        #expect(model.hub?.lines.map(\.id) == MetricId.allCases)
        let expected = try #require(try MetricTilesGolden.output("metricTiles") as? [String: Any])
        let tiles = try MetricTilesGolden.tree(model.tiles)
        let mismatches = SyncGolden.diff(expected["tiles"] ?? NSNull(), tiles)
        #expect(mismatches.isEmpty, "\(mismatches.prefix(20).joined(separator: "\n"))")
    }

    @Test("After a sync the hub reads each run's stored intensity split, not its streams (NAV-005)")
    func storedSplitsLoadNoStreams() throws {
        let season = try FitnessFixture.synced.get()
        let splits = try season.store.intensitySplits()
        #expect(!splits.isEmpty)
        let snapshot = try FitnessFixture.syncedSource().snapshot()
        #expect(snapshot.metrics.streamIds.isEmpty)
        #expect(snapshot.hub.tiles.first { $0.id == .intensity }?.value != nil)
    }

    @Test("The tiles under the hero sit in the four groups, in order, each with its words from the engine")
    func groupsAndWords() throws {
        let model = try FitnessFixture.syncedModel()
        #expect(model.groups.map(\.group) == [.formLoad, .body, .performance, .history])
        #expect(
            model.groups.map { $0.tiles.map(\.id) } == [
                [.loadRatio], [.restingHr, .hrv, .sleep],
                [.vdot, .racePrediction, .trainingPaces], [.weeklyVolume, .intensity, .streak],
            ])
        for tile in model.tiles {
            let text = model.formatter.tileText(tile)
            #expect(text.value != nil && text.status != nil && text.empty == nil, "\(tile.id)")
            #expect(text.spoken.hasPrefix("\(text.name), "), "\(tile.id): \(text.spoken)")
        }
        let form = model.formatter.tileText(try #require(model.tile(.form)))
        #expect(form.change?.shown == "↓ 1.9 since last week")
        #expect(form.spoken.hasSuffix("down 1.9 since last week"))
    }

    /// 4:52 to 4:50 per km is 7:49 to 7:46 per mile.
    @Test("A pace's change is between the two paces as they are shown, in miles too")
    func paceChange() throws {
        func shown(from: Double, to: Double, imperial: Bool) throws -> String {
            let json = #"{"days":28,"from":\#(from),"to":\#(to),"delta":-3,"direction":"down"}"#
            let change = try JSONDecoder().decode(MetricChange.self, from: Data(json.utf8))
            return try FitnessFixture.syncedModel(imperial: imperial).formatter.change(.trainingPaces, change).shown
        }
        #expect(try shown(from: 291.6, to: 289.5, imperial: false) == "↓ 0:02 since last month")
        #expect(try shown(from: 291.6, to: 289.5, imperial: true) == "↓ 0:03 since last month")
        #expect(try shown(from: 290.4, to: 289.6, imperial: false) == "No change since last month")
    }

    @Test("Values print with the engine's formatters and their units spoken in full")
    func valueText() throws {
        let model = try FitnessFixture.syncedModel()
        let formatter = model.formatter
        let restingHr = formatter.value(.restingHr, 47)
        #expect(restingHr == MetricValueText(text: "47", unit: "bpm", spoken: "47 beats per minute"))
        #expect(formatter.value(.racePrediction, 7_228).text == engine.duration(7_228))
        let pace = formatter.value(.trainingPaces, 309)
        #expect(pace.text == engine.pace(secPerKm: 309, units: .metric) && pace.unit == engine.paceUnit(.metric))
        #expect(formatter.value(.streak, 1).unit == "week" && formatter.value(.streak, 27).unit == "weeks")
        #expect(formatter.race == "Half marathon")
        #expect(ProgressText.name(.racePrediction, race: formatter.race) == "Half marathon estimate")

        let miles = try FitnessFixture.syncedModel(imperial: true).formatter
        let volume = miles.value(.weeklyVolume, 67.3)
        #expect(volume.unit == engine.distanceUnit(.imperial))
        #expect(volume.text == engine.distance(67_300, units: .imperial, decimals: 1))
    }

    @Test("An empty database, or none, shows every tile with the engine's empty reason")
    func emptyTiles() throws {
        let empty = ProgressModel(source: FitnessFixture.source(try StrideStore.inMemory(.real)))
        empty.loadNow()
        let none = ProgressModel(source: FitnessFixture.source(nil))
        none.loadNow()
        for model in [empty, none] {
            #expect(model.phase == .ready)
            #expect(model.tiles.map(\.id) == MetricId.allCases)
            for tile in model.tiles {
                let text = model.formatter.tileText(tile)
                #expect(tile.value == nil && tile.emptyReason != nil, "\(tile.id)")
                #expect(text.empty != nil && text.empty == engine.emptyText(of: tile), "\(tile.id)")
                #expect(text.value == nil && text.change == nil)
                #expect(text.spoken == "\(text.name), no data yet, \(text.empty ?? "")")
            }
            let page = try #require(model.page(.form))
            #expect(page.detail.series.allSatisfy { $0.value == nil } && page.page.explanation == nil)
            #expect(page.headline.empty != nil)
        }
    }

    @Test("A page opens on 3 months, keeps the range chosen for it, and leaves the other pages alone")
    func rangeSwitch() throws {
        let model = try FitnessFixture.syncedModel()
        let threeMonths = try #require(model.page(.hrv))
        #expect(threeMonths.range == .threeMonths && threeMonths.detail.range == .threeMonths)
        #expect(threeMonths.detail.series.count == 91)
        #expect(threeMonths.cards == nil, "HRV has no Fitness card")

        model.select(.fourWeeks, for: .hrv)
        let fourWeeks = try #require(model.page(.hrv))
        #expect(model.range(for: .hrv) == .fourWeeks)
        #expect(fourWeeks.detail.series.count == 28)
        #expect(fourWeeks.headline == threeMonths.headline, "the headline stays now")
        #expect(model.range(for: .form) == .threeMonths)

        // The cards of a page follow the range.
        #expect(try #require(model.page(.intensity)).cards?.range == "THREE_MONTHS")
        model.select(.fourWeeks, for: .intensity)
        #expect(try #require(model.page(.intensity)).cards?.range == "SIX_WEEKS")
        model.select(.all, for: .intensity)
        #expect(try #require(model.page(.intensity)).cards?.intensity != nil)

        // A reload keeps the chosen ranges.
        model.loadNow()
        #expect(model.page(.hrv)?.range == .fourWeeks)
    }

    @Test("A page's related tiles are the hub's tiles of the engine's related ids")
    func relatedNavigation() throws {
        let model = try FitnessFixture.syncedModel()
        let form = try #require(model.page(.form))
        #expect(form.related.map(\.id) == [.fitness, .fatigue, .loadRatio])
        #expect(form.related == form.detail.related.compactMap { model.tile($0) })
        #expect(form.detail.methodsAnchor == "load")
        // NAV-004: "How Stride works it out" is the engine's sentence, its constants filled in.
        #expect(form.page.method.contains("Above 5 you are fresh"))
        // Opening a related tile beside the hub selects it; its page has its own related tiles.
        model.selected = form.related[2].id
        let loadRatio = try #require(model.page(model.selected))
        #expect(loadRatio.detail.id == .loadRatio)
        #expect(loadRatio.detail.methodsAnchor == "caps")
        #expect(loadRatio.related.map(\.id) == [.fatigue, .fitness, .weeklyVolume])
        #expect(loadRatio.page.chart?.limits.map(\.key) == ["spike"])
        let hrv = try #require(model.page(.hrv))
        #expect(hrv.page.explanation?.contains("HRV 7-day mean") == true)
    }

    @Test("load() reads the rows off the main thread")
    func loadsAsynchronously() async throws {
        let model = ProgressModel(source: try FitnessFixture.syncedSource())
        #expect(model.phase == .loading)
        await model.load()
        #expect(model.phase == .ready)
        #expect(model.tiles.count == MetricId.allCases.count)
    }

    @Test("Runs without a daily series yet show \"calculating\"")
    func calculating() throws {
        let store = try StrideStore.inMemory(.demo)
        try DemoMode.load(into: store, today: FitnessFixture.today, fallbackZone: FitnessFixture.clock.zone)
        let model = ProgressModel(source: FitnessFixture.source(store))
        model.loadNow()
        #expect(model.phase == .calculating)
    }

    @Test("A read failure shows the error, and retry tries again")
    func failure() async {
        let model = ProgressModel(
            source: FitnessSource(
                store: { throw FixtureError(message: "disk on fire") }, profile: { RunnerProfile() },
                checkIns: { _ in .nothing }, clock: FitnessFixture.clock))
        model.loadNow()
        #expect(model.phase == .failed)
        #expect(model.tiles.isEmpty && model.page(.form) == nil)
        await model.retry()
        #expect(model.phase == .failed)
    }

    @Test("A running history backfill shows the importing note")
    func importingHistory() throws {
        let store = try StrideStore.inMemory(.real)
        try store.write { db in
            try DailyLoadRecord(
                date: "2026-12-09", load: 40, ctl: 30, atl: 35, tsb: -2, acuteLoad: nil, chronicLoad: nil, acwr: nil
            ).save(db)
        }
        try store.saveSyncState(
            SyncStateRecord(
                id: StrideStore.syncStateId, backfillTargetDate: "2026-06-01", backfillCursorDate: "2026-11-01",
                backfillComplete: false, lastSuccessEpochSec: nil))
        let model = ProgressModel(source: FitnessFixture.source(store))
        model.loadNow()
        #expect(model.phase == .ready)
        #expect(model.importingHistory)
    }

    @Test("The synced demo season's Fitness cards are the ones fitness-screen.json pins, in km and in miles")
    func cardsMatchTheGolden() throws {
        let cases = try FitnessGolden.cases()
        #expect(cases.count == 2)
        for golden in cases {
            let input = try #require(golden["input"] as? [String: Any])
            let imperial = try #require(input["imperial"] as? Bool)
            let range = try #require(input["range"] as? String)
            let screen = try FitnessFixture.screen(imperial: imperial, range: range)
            let mismatches = SyncGolden.diff(golden["output"] ?? NSNull(), try FitnessGolden.tree(screen))
            #expect(mismatches.isEmpty, "\(golden["name"] ?? ""): \(mismatches.prefix(20).joined(separator: "\n"))")
        }
    }

    @Test("The tile grid has 2 columns below 600 pt, 3 up to 839, 4 from 840, and 1 at accessibility sizes")
    func columns() {
        #expect(ProgressTileGrid.columns(width: 390, oneColumn: false) == 2)
        #expect(ProgressTileGrid.columns(width: 599, oneColumn: false) == 2)
        #expect(ProgressTileGrid.columns(width: 600, oneColumn: false) == 3)
        #expect(ProgressTileGrid.columns(width: 839, oneColumn: false) == 3)
        #expect(ProgressTileGrid.columns(width: 840, oneColumn: false) == 4)
        #expect(ProgressTileGrid.columns(width: 1_200, oneColumn: true) == 1)
        #expect(ProgressID.tile(.loadRatio) == "progress.tile.loadRatio")
        #expect(ProgressID.range("form", .fourWeeks) == "metric.form.range.4w")
    }

    @Test("Dates are the reader's calendar text for the engine's keys")
    func dates() {
        #expect(FitnessDates.date("2026-12-10") != nil)
        #expect(FitnessDates.date("not a date") == nil)
        #expect(FitnessDates.shortDate("2026-12-10") != "2026-12-10")
        #expect(FitnessDates.shortDate("bogus") == "bogus")
        #expect(!FitnessDates.month("2026-07").isEmpty && FitnessDates.month("2026-07") != "2026-07")
        #expect(FitnessDates.month("bogus") == "bogus")
        #expect(!FitnessDates.weekday(row: 0).isEmpty)
        #expect(FitnessDates.weekday(row: 6).isEmpty)
    }
}
