import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Parity with Android (IOS-041): the demo season in the iOS database after a sync, with sync-recompute.json's plan
/// saved, read by ``TodayLoader`` exactly as the screen reads it, shows the text of today-screen.json, which Android's
/// Room path (core:data `TodayParityTest`) shows too.
@Suite("Today parity with Android")
struct TodayParityTests {
    @Test("The demo season shows what Android shows (today-screen.json)")
    func demoSeasonMatchesTheGolden() throws {
        let golden = try TodayFixture.goldenOutput()
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }

        let metric = try TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
            .load()
        let expectedMetric = try #require(golden["metric"])
        let metricMismatches = SyncGolden.diff(expectedMetric, TodayFixture.json(metric), "$.metric")
        #expect(metricMismatches.isEmpty, "\(metricMismatches.prefix(20).joined(separator: "\n"))")

        // Miles follow the runner's unit setting.
        var profile = fixture.preferences.profile
        profile.unitSystem = "IMPERIAL"
        fixture.preferences.profile = profile
        let imperial = try TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
            .load()
        let expectedImperial = try #require(golden["imperial"])
        let imperialMismatches = SyncGolden.diff(expectedImperial, TodayFixture.json(imperial), "$.imperial")
        #expect(imperialMismatches.isEmpty, "\(imperialMismatches.prefix(20).joined(separator: "\n"))")
    }

    @Test("An empty database is the empty state, with no plan")
    func emptyDatabase() throws {
        let store = try StrideStore.inMemory(.real)
        let suite = "TodayParityTests-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        let report = try TodayLoader(store: store, preferences: preferences, clock: clock).load()
        #expect(report.isEmpty)
        #expect(!report.hasPlan)
        #expect(report.plan == nil)
        #expect(report == (try TodayLoader.empty(clock: clock)))
    }
}
