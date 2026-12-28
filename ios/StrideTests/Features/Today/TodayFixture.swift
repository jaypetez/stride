import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The Today tests' data: the demo season after a sync with sync-recompute.json's plan saved (as `SyncParityTests`
/// builds it), and the days of today-day.json for the states of the screen.
enum TodayFixture {
    private static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Today
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden/today-day.json")

    /// The day the made-up days of today-day.json are about.
    static let day = "2026-12-10"

    private static func goldenCase(_ name: String) throws -> [String: Any] {
        let root = try #require(
            try JSONSerialization.jsonObject(with: Data(contentsOf: goldenURL)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        return try #require(cases.first { $0["name"] as? String == name }, "no case \(name)")
    }

    /// Today as core:shared puts case `name` of today-day.json together, which Android's Today shows too; `change` edits
    /// it into a day the file does not have. `symptom` is the check-in the case has, for its card.
    static func page(
        _ name: String, symptom: CheckInSymptom? = nil, unreadable: Bool = false,
        change: (inout [String: Any]) throws -> Void = { _ in }
    ) throws -> TodayPage {
        let golden = try goldenCase(name)
        let output = try #require(golden["output"] as? [String: Any])
        var report = try #require(output["report"] as? [String: Any])
        try change(&report)
        let today = try #require((golden["input"] as? [String: Any])?["today"] as? String)
        let engine = StrideEngine.shared
        let kept = try unreadable ? "" : symptom.flatMap { try engine.checkInAnswered(nil, symptom: $0, today: today) }
        return TodayPage(
            report: try JSONDecoder().decode(DayReport.self, from: JSONSerialization.data(withJSONObject: report)),
            hold: engine.checkInState(kept, today: today))
    }

    /// Edits the object at `key`.
    static func edit(_ report: inout [String: Any], _ key: String, _ change: (inout [String: Any]) throws -> Void)
        throws
    {
        var value = try #require(report[key] as? [String: Any])
        try change(&value)
        report[key] = value
    }

    /// The session of today as something else: `kind` is the answer's, `values` go into its session.
    static func session(_ kind: String, _ values: [String: Any]) throws -> TodayPage {
        try page("a normal day") { report in
            try edit(&report, "answer") { answer in
                answer["kind"] = kind
                try edit(&answer, "session") { $0.merge(values) { $1 } }
            }
        }
    }

    /// The runner ran today, and the plan cannot tell whether that was its session.
    static func ranToday() throws -> TodayPage {
        try page("a normal day") { report in
            report["askIfDone"] = true
            try edit(&report, "beside") { $0["ranToday"] = true }
        }
    }

    /// The day of a saved plan that cannot be read.
    static func unreadablePlan() throws -> TodayPage {
        var page = try page("a plan state that cannot be read")
        page.planUnreadable = true
        return page
    }

    /// The database of a first start.
    static func firstStart() -> TodayPage {
        TodayLoader.empty(clock: .pinned(at: SyncHarnessClock.now, zone: .gmt))
    }

    /// A store filled as a sync leaves it, with the preferences and clock that filled it.
    struct Synced {
        let store: StrideStore
        let preferences: SyncPreferences
        let clock: StrideClock
        let suite: String

        func cleanUp() {
            UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite)
        }
    }

    /// The demo season recomputed and matched to the saved plan, at sync-recompute.json's instant.
    static func demoAfterSync() throws -> Synced {
        let input = try SyncGolden.input()
        let today = try #require(input["today"] as? String)
        let now = try #require(input["now"] as? String)
        let instant = try #require(ISO8601DateFormatter().date(from: now))
        let clock = StrideClock.pinned(at: instant, zone: .gmt)
        let suite = "TodayFixture-\(UUID().uuidString)"
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        let store = try StrideStore.inMemory(.real)
        try DemoMode.load(into: store, today: today, fallbackZone: clock.zone)
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh()
        return Synced(store: store, preferences: preferences, clock: clock, suite: suite)
    }

    /// Reads `fixture` with the check-ins of `checkIns`, `days` after the demo day.
    static func loader(_ fixture: Synced, _ checkIns: CheckInStore? = nil, days: Int = 0) -> TodayLoader {
        let clock = StrideClock.pinned(at: fixture.clock.now.addingTimeInterval(Double(days) * 86_400), zone: .gmt)
        return TodayLoader(store: fixture.store, preferences: fixture.preferences, clock: clock, checkIns: checkIns)
    }

    /// The demo plan's race day (2027-01-31).
    static let daysToRace = 52

    /// Takes today's run off its session, which then is still to do. The matcher gives the run to a day beside it.
    static func unlinkToday(_ fixture: Synced) throws {
        try unlink(fixture.clock.today, fixture)
    }

    /// Takes today's run off every session it could be, so it belongs to none.
    static func freeTodaysRun(_ fixture: Synced) throws {
        for days in -1...1 {
            let date = StrideClock.pinned(
                at: fixture.clock.now.addingTimeInterval(Double(days) * 86_400), zone: .gmt)
            try unlink(date.today, fixture)
        }
    }

    private static func unlink(_ date: String, _ fixture: Synced) throws {
        try PlanAdaptLoader.mark(
            "\(date).0", action: .unlink, store: fixture.store, preferences: fixture.preferences,
            clock: fixture.clock)
    }
}
