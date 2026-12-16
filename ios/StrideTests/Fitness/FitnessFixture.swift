import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The demo season in an in-memory database after a full sync recompute, as sync-recompute.json pins it (the
/// profile keeps the recalibrated anchors), with its saved half-marathon plan (the VDOT card's goal, IOS-045). Built
/// once: the recompute reads every stream.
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
        return SyncedSeason(store: store, profile: preferences.profile)
    }

    /// A source over `store` with `profile`.
    static func source(_ store: StrideStore?, profile: RunnerProfile = RunnerProfile()) -> FitnessSource {
        FitnessSource(store: { store }, profile: { profile }, clock: clock)
    }

    /// A model over the synced season, loaded.
    @MainActor
    static func syncedModel(imperial: Bool = false) throws -> FitnessModel {
        let season = try synced.get()
        var profile = season.profile
        if imperial {
            profile.unitSystem = "IMPERIAL"
        }
        let model = FitnessModel(source: source(season.store, profile: profile))
        model.loadNow()
        return model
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
