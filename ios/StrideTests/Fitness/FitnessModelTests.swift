import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// The Fitness screen's model (IOS-044): the iOS database path gives the numbers core:shared pins for the demo
/// season (fitness-screen.json, the functions Android's InsightsRepository uses), and each of Android's states.
@MainActor
@Suite("Fitness model")
struct FitnessModelTests {
    @Test("The synced demo season shows the screens fitness-screen.json pins, in km and in miles")
    func matchesTheGolden() throws {
        let cases = try FitnessGolden.cases()
        #expect(cases.count == 2)
        for golden in cases {
            let input = try #require(golden["input"] as? [String: Any])
            let imperial = try #require(input["imperial"] as? Bool)
            let range = try #require(input["range"] as? String)
            let model = try FitnessFixture.syncedModel(imperial: imperial)
            model.select(range: range)
            #expect(model.phase == .ready)
            let screen = try #require(model.screen)
            let mismatches = SyncGolden.diff(golden["output"] ?? NSNull(), try FitnessGolden.tree(screen))
            #expect(mismatches.isEmpty, "\(golden["name"] ?? ""): \(mismatches.prefix(20).joined(separator: "\n"))")
        }
    }

    @Test("Every card is there for the demo season, and the range changes the PMC and ACWR windows")
    func cardsAndRanges() throws {
        let model = try FitnessFixture.syncedModel()
        let screen = try #require(model.screen)
        #expect(screen.range == "THREE_MONTHS")
        #expect(screen.pmc?.days == 91)
        #expect(screen.acwr != nil && screen.restingHr != nil && screen.intensity != nil)
        #expect(screen.calendar != nil && screen.zones != nil)
        #expect(!model.importingHistory)

        model.select(range: "ONE_YEAR")
        #expect(model.range == "ONE_YEAR")
        #expect(model.screen?.pmc?.points.count == model.screen?.pmc?.days)
        #expect(model.screen?.acwr?.days == model.screen?.pmc?.days)
    }

    @Test("load() reads the rows off the main thread")
    func loadsAsynchronously() async throws {
        let season = try FitnessFixture.synced.get()
        let model = FitnessModel(source: FitnessFixture.source(season.store, profile: season.profile))
        #expect(model.phase == .loading)
        await model.load()
        #expect(model.phase == .ready)
    }

    @Test("No database, or an empty one, is the empty state")
    func emptyStates() throws {
        let none = FitnessModel(source: FitnessFixture.source(nil))
        none.loadNow()
        #expect(none.phase == .empty)

        let empty = FitnessModel(source: FitnessFixture.source(try StrideStore.inMemory(.real)))
        empty.loadNow()
        #expect(empty.phase == .empty)
        #expect(empty.screen?.noPmc == true)
    }

    @Test("Runs without a daily series yet show \"calculating\"")
    func calculating() throws {
        let store = try StrideStore.inMemory(.demo)
        try DemoMode.load(into: store, today: FitnessFixture.today, fallbackZone: FitnessFixture.clock.zone)
        let model = FitnessModel(source: FitnessFixture.source(store))
        model.loadNow()
        #expect(model.phase == .calculating)
    }

    @Test("A read failure shows the error, and retry tries again")
    func failure() async {
        let model = FitnessModel(
            source: FitnessSource(
                store: { throw FixtureError(message: "disk on fire") }, profile: { RunnerProfile() },
                clock: FitnessFixture.clock))
        model.loadNow()
        #expect(model.phase == .failed)
        model.select(range: "SIX_WEEKS")
        #expect(model.screen == nil)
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
        let model = FitnessModel(source: FitnessFixture.source(store))
        model.loadNow()
        #expect(model.phase == .ready)
        #expect(model.importingHistory)
        #expect(model.screen?.acwr == nil, "no ACWR without a ratio")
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
        #expect(FitnessRangeChips.label("SIX_WEEKS") == "6 weeks")
        #expect(FitnessRangeChips.label("ONE_YEAR") == "1 year")
        #expect(FitnessRangeChips.label("OTHER") == "OTHER")
    }
}
