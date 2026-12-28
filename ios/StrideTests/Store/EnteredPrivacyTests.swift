import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// What a runner enters about how they feel stays on the phone (IOS-113, ADR 0011): nothing that leaves the app says
/// it. Tired legs can make today's session easier (IOS-121), which the surfaces of today then show without the reason.
/// The export they make themselves is `ExportRowsTests`.
@Suite("Entered rows stay on the phone")
struct EnteredPrivacyTests {
    private static let run: Int64 = 100

    /// Everything that leaves the store today, as text: the coach's facts (what a request to Anthropic holds), the
    /// widget and Siri's answer, the morning report's notification, the calendar file and events, the watch's week.
    private static func outputs(_ holder: StoreHolder, preferences: SyncPreferences) async throws -> [String: String] {
        let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)
        let store = holder.current
        var context = PlanContext(store: { store }, clock: clock, units: { .metric })
        context.preferences = preferences
        let progress = FitnessSource(
            store: { store }, profile: { preferences.profile }, kept: { _ in KeptCheckIns(stored: nil) }, clock: clock)
        let coach = StoreCoachFactsSource(holder: holder, clock: clock, progress: progress)
        let today = TodayLoader(store: store, preferences: preferences, clock: clock)
        return [
            "coach, a run": try #require(try await coach.facts(for: .activity, activityId: run)).json,
            "coach, the trend": try #require(try await coach.facts(for: .trend, activityId: nil)).json,
            "coach, the plan": try #require(try await coach.facts(for: .plan, activityId: nil)).json,
            "coach, a metric": try #require(try await coach.facts(for: CoachMetric(id: .form))).json,
            "widget and Siri": try text(today.widget()),
            "notification": try text(today.morningReport()),
            "calendar file": try #require(try PlanExportLoader.file(context: context)).ics,
            "calendar events": String(describing: try PlanExportLoader.events(context: context)),
            "watch": try text(WatchWeekLoader.sessions(context: context)),
        ]
    }

    private static func text(_ value: some Encodable) throws -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return String(bytes: try encoder.encode(value), encoding: .utf8) ?? ""
    }

    @Test("Energy, soreness, stress, notes and a session that hurt are in nothing that leaves the app")
    func nothingLeaves() async throws {
        let directory = try TemporaryDirectory()
        defer { directory.remove() }
        let suite = "EnteredPrivacyTests-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let preferences = SyncPreferences(defaults: defaults)
        let holder = try StoreHolder(mode: .real, directory: directory.url)
        let store = holder.current
        let clock = StrideClock.pinned(at: PlanFixture.now, zone: .gmt)
        try DemoMode.load(into: store, today: PlanFixture.today, fallbackZone: .gmt)
        try store.write { db in
            try StoreSamples.activity.insert(db)
        }
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        var context = PlanFixture.context(store)
        context.preferences = preferences
        _ = try PlanLoader.create(PlanFixture.tenK, context: context)
        let before = try await Self.outputs(holder, preferences: preferences)

        try store.write { db in
            for sample in StoreSamples.entered {
                try sample.insert(db)
            }
        }
        // Today's own answers too: the day every surface is about.
        try store.saveSelfReport(
            SelfReportRecord(
                date: PlanFixture.today, energy: 1, soreness: 5, stress: 5, recordedAt: "2026-12-10T07:00:00Z"))
        var hurt = StoreSamples.strengthLog
        hurt.date = PlanFixture.today
        _ = try store.addStrengthLog(hurt)

        let after = try await Self.outputs(holder, preferences: preferences)
        #expect(before.values.allSatisfy { !$0.isEmpty })
        // These are about other days, or about the saved plan.
        for surface in ["coach, a run", "coach, the trend", "coach, a metric", "calendar file", "calendar events"] {
            #expect(after[surface] == before[surface], "\(surface)")
        }
        for (surface, said) in after {
            for word in ["energy", "sore", "stress", "tired", "readiness", "self", "hurt", "pain"] {
                let was = before[surface]?.localizedCaseInsensitiveContains(word) == true
                #expect(was || !said.localizedCaseInsensitiveContains(word), "\(word) in \(surface)")
            }
        }
    }

    @Test("A pain or illness answer has no table or column")
    func noTableForHealthAnswers() throws {
        let store = try StrideStore.inMemory()
        let names = try store.read { db in
            try LiveSchema.tableNames(db).flatMap { table in
                try [table] + db.columns(in: table).map { "\(table).\($0.name)" }
            }
        }
        #expect(names.count > 100)
        for word in ["pain", "illness", "sick", "symptom", "injur", "check_in", "checkin", "fever", "hold"] {
            #expect(!names.contains { $0.contains(word) }, "\(word)")
        }
    }

    @Test("The store, the export and the pages that ask how the runner feels write nothing to a log")
    func noLogging() throws {
        let ios = SyncGolden.url.deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("ios/Stride")
        let folder = ios.appendingPathComponent("Store")
        let files =
            try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)
            + FileManager.default.contentsOfDirectory(
                at: ios.appendingPathComponent("Features/Readiness"), includingPropertiesForKeys: nil
            ).filter { $0.pathExtension == "swift" }
            + [
                ios.appendingPathComponent("Features/You/YouData.swift"),
                ios.appendingPathComponent("Features/CheckIn/PlanModel+Pain.swift"),
            ]
        #expect(files.count > 5)
        for file in files {
            let source = try String(contentsOf: file, encoding: .utf8)
            for call in ["Logger", "print(", "NSLog", "os_log", "trace"] {
                #expect(!source.contains(call), "\(call) in \(file.lastPathComponent)")
            }
        }
    }
}
