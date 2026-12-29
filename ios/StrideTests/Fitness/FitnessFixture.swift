import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The demo season in an in-memory database after a full sync recompute, as sync-recompute.json pins it (the
/// profile keeps the recalibrated anchors), with its saved half-marathon plan (the VDOT card's goal, IOS-045) and
/// the runs matched to it. Built once: the recompute reads every stream.
struct SyncedSeason: Sendable {
    let store: StrideStore
    let profile: RunnerProfile
}

/// A failure a test throws on purpose.
struct FixtureError: Error {
    let message: String
}

enum FitnessFixture {
    static let today = "2026-12-10"
    /// 2026-12-10T12:00:00Z, the goldens' instant.
    static let clock = StrideClock.pinned(at: Date(timeIntervalSince1970: 1_796_904_000), zone: .gmt)

    static let synced: Result<SyncedSeason, any Error> = Result { try makeSynced() }

    private static func makeSynced() throws -> SyncedSeason {
        let suite = "FitnessFixture-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        guard let defaults = UserDefaults(suiteName: suite) else { throw FixtureError(message: "no defaults suite") }
        let preferences = SyncPreferences(defaults: defaults)
        let store = try StrideStore.inMemory(.real)
        try DemoMode.load(into: store, today: today, fallbackZone: clock.zone)
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh()
        return SyncedSeason(store: store, profile: preferences.profile)
    }

    /// What is kept once the runner answered `symptom` on `day`; nothing for nil.
    static func kept(_ symptom: CheckInSymptom?, on day: String = today) throws -> KeptCheckIns {
        let nothing = KeptCheckIns(stored: nil)
        return try symptom.map {
            try StrideEngine.shared.illnessAnswered(nothing, symptom: $0, today: day, at: 0)
        } ?? nothing
    }

    /// A source over `store` with `profile` and the check-ins `kept` gives.
    static func source(
        _ store: StrideStore?, profile: RunnerProfile = RunnerProfile(),
        kept: @escaping @Sendable (StoreMode) -> KeptCheckIns = { _ in KeptCheckIns(stored: nil) },
        clock: StrideClock = FitnessFixture.clock
    ) -> FitnessSource {
        FitnessSource(store: { store }, profile: { profile }, kept: kept, clock: clock)
    }

    /// The Fitness tab's model over the synced season, loaded.
    @MainActor
    static func syncedModel(imperial: Bool = false, checkIn: CheckInSymptom? = nil) throws -> ProgressModel {
        let kept = try Self.kept(checkIn)
        let model = ProgressModel(source: try syncedSource(imperial: imperial, kept: { _ in kept }))
        model.loadNow()
        return model
    }

    /// The Fitness screen the metric pages take their cards from, for the synced season at `range` (the engine's
    /// default when nil).
    static func screen(imperial: Bool = false, range: String? = nil) throws -> FitnessScreenModel {
        let snapshot = try syncedSource(imperial: imperial).snapshot()
        return try snapshot.fitness.screen(range: range, imperial: imperial)
    }

    /// A source over the synced season, in km or in miles.
    static func syncedSource(
        imperial: Bool = false,
        kept: @escaping @Sendable (StoreMode) -> KeptCheckIns = { _ in KeptCheckIns(stored: nil) },
        clock: StrideClock = FitnessFixture.clock
    ) throws -> FitnessSource {
        let season = try synced.get()
        var profile = season.profile
        if imperial {
            profile.unitSystem = "IMPERIAL"
        }
        return source(season.store, profile: profile, kept: kept, clock: clock)
    }
}

/// contracts/science-golden/fitness-screen.json, written by core:shared.
enum FitnessGolden {
    static let url = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Fitness
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repo root
        .appendingPathComponent("contracts/science-golden/fitness-screen.json")

    static func cases() throws -> [[String: Any]] {
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        return try #require(root["cases"] as? [[String: Any]])
    }

    /// A screen as a JSON tree in the golden's shape.
    static func tree(_ screen: FitnessScreenModel) throws -> Any {
        try JSONSerialization.jsonObject(with: JSONEncoder().encode(screen))
    }
}

/// contracts/science-golden/metric-tiles-screen.json, written by core:shared: the hub and every metric page over 3
/// months for the synced demo season.
enum MetricTilesGolden {
    static let url = FitnessGolden.url.deletingLastPathComponent().appendingPathComponent("metric-tiles-screen.json")

    /// The output of the case calling `function` (`metricTiles` or `metricDetail`).
    static func output(_ function: String) throws -> Any {
        let root = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(root["cases"] as? [[String: Any]])
        let found = try #require(cases.first { $0["fn"] as? String == function })
        return try #require(found["output"])
    }

    /// An engine value as a JSON tree in the golden's shape.
    static func tree(_ value: some Encodable) throws -> Any {
        try JSONSerialization.jsonObject(with: JSONEncoder().encode(value))
    }
}
