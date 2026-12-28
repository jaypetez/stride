import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The same numbers as Android (IOS-120): the demo season in the iOS database after a sync, with sync-recompute.json's
/// plan saved, read by ``TodayLoader`` as the screen reads it, gives the answer of today-answer.json and the last run and
/// readings of today-screen.json, which Android's Today gives too, and the whole page of today-day.json.
@Suite("Today parity with Android")
struct TodayParityTests {
    private static let goldenURL = SyncGolden.url.deletingLastPathComponent().appending(component: "today-answer.json")

    @Test("The demo season gives Android's answer and week", arguments: [false, true])
    func demoSeason(imperial: Bool) throws {
        let root = try #require(
            try JSONSerialization.jsonObject(with: Data(contentsOf: Self.goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let golden = try #require(cases.first { $0["name"] as? String == "the demo season with its plan" })
        let output = try #require(golden["output"] as? [String: Any])
        var expected = try #require(output[imperial ? "imperial" : "metric"] as? [String: Any])
        let week = try #require(expected.removeValue(forKey: "week") as? [String: Any])

        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        var loader = TodayFixture.loader(fixture)
        loader.imperial = imperial
        let page = try loader.load()

        var answer = try Self.tree(page.report.answer)
        // The file leaves out what came after it.
        var session = try #require(answer["session"] as? [String: Any])
        session["raceAhead"] = nil
        answer["session"] = session
        #expect(SyncGolden.diff(expected, answer).isEmpty, "\(SyncGolden.diff(expected, answer).prefix(20))")

        var shown = try Self.tree(page.report.week)
        // Its days are written as lines there.
        shown["days"] = page.report.week.days.map {
            "\($0.date) \($0.mark.rawValue)\($0.isToday ? " today" : "")\($0.isHard ? " hard" : "")"
        }
        #expect(SyncGolden.diff(week, shown).isEmpty, "\(SyncGolden.diff(week, shown).prefix(20))")
    }

    /// Every part of the page from the rows iOS itself stored: readiness, the last run and the readings too.
    @Test("The demo season gives the engine's whole page", arguments: [false, true])
    func wholePage(imperial: Bool) throws {
        let units = imperial ? "imperial" : "metric"
        func golden(_ file: String) throws -> [String: Any] {
            let url = SyncGolden.url.deletingLastPathComponent().appending(component: file)
            return try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        }
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        var loader = TodayFixture.loader(fixture)
        loader.imperial = imperial
        let report = try Self.tree(try loader.load().report)

        let season = try #require(try golden("today-day.json")["season"] as? [String: Any])
        let expected = try #require(season[units] as? [String: Any])
        let differences = SyncGolden.diff(expected, report)
        #expect(differences.isEmpty, "\(differences.prefix(20))")

        // The last run and the readings are the ones Android's Today shows.
        let cases = try #require(try golden("today-screen.json")["cases"] as? [[String: Any]])
        let output = try #require(cases.first?["output"] as? [String: Any])
        let screen = try #require(output[units] as? [String: Any])
        let beside = try #require(report["beside"] as? [String: Any])
        for (android, ios) in [("lastRun", "lastRun"), ("wellness", "body")] {
            var shown = try #require(screen[android] as? [String: Any])
            // The package's name for the run's load.
            if let load = shown.removeValue(forKey: "load") { shown["runLoad"] = load }
            let differences = SyncGolden.diff(shown, try #require(beside[ios] as? [String: Any]))
            #expect(differences.isEmpty, "\(ios): \(differences.prefix(20))")
        }
    }

    @Test("An empty database is the first start: no plan, no run, no reading")
    func emptyDatabase() throws {
        let store = try StrideStore.inMemory(.real)
        let suite = "TodayParityTests-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        let page = try TodayLoader(store: store, preferences: preferences, clock: clock).load()
        #expect(page.report.beside.isEmpty)
        #expect(!page.report.beside.hasPlan)
        #expect(page.report.answer.kind == .none)
        #expect(page == TodayFixture.firstStart())
    }

    private static func tree(_ value: some Encodable) throws -> [String: Any] {
        try #require(try JSONSerialization.jsonObject(with: JSONEncoder().encode(value)) as? [String: Any])
    }
}
