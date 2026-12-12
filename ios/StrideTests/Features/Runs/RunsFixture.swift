import Foundation
import GRDB
import StrideEngine

@testable import Stride

/// The Runs screens' test data: the shared demo season on a pinned day in an in-memory store, as the app's demo
/// mode fills it. The derived rows a recompute (IOS-032) would write for one run (its metrics and race verdict) are
/// added as stored values: the screens only read them.
enum RunsFixture {
    static let today = "2026-12-10"
    static let zone = TimeZone.gmt
    static let locale = Locale(identifier: "en_GB")

    /// The demo season in a fresh in-memory demo store.
    static func store() throws -> StrideStore {
        let store = try StrideStore.inMemory(.demo)
        try DemoMode.load(into: store, today: today, fallbackZone: zone)
        return store
    }

    /// A context reading `store` with the given settings.
    static func context(_ store: StrideStore?, units: Units = .metric, trimMetres: Int = 0) -> RunsContext {
        RunsContext(
            store: { store }, units: { units }, trimMetres: { trimMetres }, zone: zone, locale: locale)
    }

    /// The newest outdoor run with streams and a route: the one the detail snapshots show.
    static func routedRun(in store: StrideStore) throws -> ActivityRecord {
        try store.read { db in
            let routed = Set(try RouteRecord.fetchAll(db).map(\.activityId))
            let runs = try ActivityRecord.filter(Column("has_streams") == true)
                .order(Column("start_epoch_sec").desc)
                .fetchAll(db)
            guard let run = runs.first(where: { routed.contains($0.id) }) else {
                throw FixtureError.noRoutedRun
            }
            return run
        }
    }

    /// Stores metrics and a race verdict for `activityId`, as the recompute pipeline would.
    static func addDerivedRows(for activityId: Int64, in store: StrideStore) throws {
        try store.write { db in
            let metrics = ActivityMetricsRecord(
                activityId: activityId, load: 87.4, loadMethod: "rtss", ngpMps: 3.3, intensityFactor: 0.9,
                trimp: nil, hrZoneSeconds: "300,1200,900,240,60", efficiencyFactor: 1.42, decouplingPct: 3.8,
                vdot: 48.5, engineVersion: 1, anchorsHash: "fixture")
            try metrics.save(db)
            let race = RaceResultRecord(
                activityId: activityId, date: today, startDate: "\(today)T08:00:00Z", startEpochSec: 0,
                name: "Fixture race", sport: "RUN", distanceM: 10_000, movingTimeSec: 2_700, elapsedTimeSec: 2_710,
                vdot: 48.5, score: 0.9, isRace: true, reasons: "", detectedAt: "\(today)T09:00:00Z")
            try race.save(db)
        }
    }

    enum FixtureError: Error {
        case noRoutedRun
    }
}
