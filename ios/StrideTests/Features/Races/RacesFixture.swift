import Foundation
import GRDB
import StrideEngine

@testable import Stride

/// Races & records' test data: the shared demo season on a pinned day in an in-memory store, with the derived rows
/// (best efforts and race results) written by the recompute pipeline, as the app's demo mode and a sync write them.
enum RacesFixture {
    static let now = "2026-12-10T12:00:00Z"
    static let locale = Locale(identifier: "en_GB")

    static var clock: StrideClock {
        StrideClock.pinned(at: ISO8601DateFormatter().date(from: now) ?? .distantPast, zone: .gmt)
    }

    /// The demo season, recomputed.
    static func store() throws -> StrideStore {
        let store = try RunsFixture.store()
        try recompute(store)
        return store
    }

    /// Runs the recompute pipeline over the store, as every sync does.
    static func recompute(_ store: StrideStore) throws {
        let suite = "RacesFixture-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        guard let defaults = UserDefaults(suiteName: suite) else { throw FixtureError.noDefaults }
        let preferences = SyncPreferences(defaults: defaults)
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
    }

    /// A context reading `store` with the given units.
    static func context(_ store: StrideStore?, units: Units = .metric) -> RacesContext {
        RacesContext(store: { store }, units: { units }, clock: clock, locale: locale)
    }

    enum FixtureError: Error {
        case noDefaults
    }
}
