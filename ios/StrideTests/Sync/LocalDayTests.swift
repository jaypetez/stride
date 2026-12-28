import Foundation
import StrideEngine
import Testing

@testable import Stride

/// "Today" is the phone's own day (#1181): 22:00 in Los Angeles, when UTC is already on tomorrow, and 06:00 in
/// Auckland, when UTC is still on yesterday.
@Suite("The phone's own day")
struct LocalDayTests {
    struct Place: Sendable, CustomTestStringConvertible {
        let zone: String
        let epochSec: TimeInterval
        let iso: String
        var testDescription: String { zone }

        func clock() throws -> StrideClock {
            .pinned(at: Date(timeIntervalSince1970: epochSec), zone: try #require(TimeZone(identifier: zone)))
        }
    }

    static let places = [
        Place(zone: "America/Los_Angeles", epochSec: 1_796_968_800, iso: "2026-12-10T22:00:00-08:00"),
        Place(zone: "Pacific/Auckland", epochSec: 1_796_835_600, iso: "2026-12-10T06:00:00+13:00"),
    ]

    private static let today = "2026-12-10"

    /// The demo season with its plan, recomputed and matched on `clock`, before the run of today.
    private static func beforeTodaysRun(_ clock: StrideClock) throws -> TodayFixture.Synced {
        let suite = "LocalDayTests-\(UUID().uuidString)"
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        let store = try StrideStore.inMemory(.real)
        try DemoMode.load(into: store, today: today, fallbackZone: .gmt)
        try store.write { db in
            for run in try ActivityRecord.fetchAll(db) where run.localDate >= today {
                try run.delete(db)
            }
        }
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh()
        return TodayFixture.Synced(store: store, preferences: preferences, clock: clock, suite: suite)
    }

    @Test("The engine gets the local day; plain timestamps stay in UTC", arguments: places)
    func theInstantAsText(_ place: Place) throws {
        let clock = try place.clock()
        #expect(clock.today == Self.today)
        #expect(clock.nowLocalISO == place.iso)
        #expect(clock.nowISO.hasSuffix("Z"))
        #expect(!clock.nowISO.hasPrefix(Self.today))
    }

    @Test("Today's session is still to do, and yesterday's was missed", arguments: places)
    func matching(_ place: Place) throws {
        let fixture = try Self.beforeTodaysRun(try place.clock())
        defer { fixture.cleanUp() }
        let record = try #require(try fixture.store.savedPlan())
        let entries = try fixture.store.planProgress(planId: record.planId).entries
        let status = Dictionary(entries.map { ($0.sessionKey, $0.status) }, uniquingKeysWith: { first, _ in first })
        #expect(status["2026-12-10.0"]?.lowercased() != "missed")
        #expect(status["2026-12-09.0"]?.lowercased() == "missed")
    }

    @Test("The metrics pass dates what it finds on the local day", arguments: places)
    func metricsPass(_ place: Place) throws {
        let fixture = try Self.beforeTodaysRun(try place.clock())
        defer { fixture.cleanUp() }
        let races = try fixture.store.read { db in try RaceResultRecord.fetchAll(db) }
        #expect(!races.isEmpty)
        #expect(races.allSatisfy { $0.detectedAt == place.iso })
    }

    @Test("Today's plan is the one of the local day", arguments: places)
    func today(_ place: Place) throws {
        let fixture = try Self.beforeTodaysRun(try place.clock())
        defer { fixture.cleanUp() }
        let noon = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        let expected = try TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: noon).load()
        let report = try TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
            .load()
        #expect(expected.report.answer.session != nil)
        #expect(report.report.answer.session == expected.report.answer.session)
        #expect(report.report.answer.date == Self.today)
    }

    @Test("The adaptive plan rests today, not tomorrow, after a fever", arguments: places)
    func checkIn(_ place: Place) throws {
        let fixture = try Self.beforeTodaysRun(try place.clock())
        defer { fixture.cleanUp() }
        let result = try PlanAdaptLoader.checkIn(
            .systemic, store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
        #expect(result.today.isEmpty)
        #expect(result.changes.map(\.date).min() == Self.today)
    }

    @Test("A plan is made on the local day", arguments: places)
    func planCreation(_ place: Place) throws {
        let store = try PlanFixture.store()
        let context = PlanContext(store: { store }, clock: try place.clock(), units: { .metric })
        guard case .created = try PlanLoader.create(PlanFixture.tenK, context: context) else {
            Issue.record("the plan was not created")
            return
        }
        let json = Data(try #require(try store.savedPlan()).planJson.utf8)
        let plan = try #require(try JSONSerialization.jsonObject(with: json) as? [String: Any])
        #expect(plan["createdAt"] as? String == place.iso)
    }
}
