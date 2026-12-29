import Foundation
import GRDB
import StrideEngine
import Testing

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

    /// A context reading `store` with the given settings, on the pinned day; or on `plan`'s day with its profile and
    /// check-ins.
    static func context(
        _ store: StrideStore?, units: Units = .metric, trimMetres: Int = 0, plan: PlanContext? = nil
    ) -> RunsContext {
        let preferences =
            plan?.preferences ?? SyncPreferences(defaults: UserDefaults(suiteName: "RunsFixture") ?? .standard)
        return RunsContext(
            store: { store }, units: { units }, trimMetres: { trimMetres }, zone: zone, locale: locale,
            preferences: preferences, clock: plan?.clock ?? .pinned(at: PlanFixture.now, zone: zone),
            checkIns: plan?.checkIns ?? CheckInStore())
    }

    struct Planned {
        let store: StrideStore
        let plan: PlanContext
        /// A matched run with a route.
        let run: Int64
    }

    /// The season with a plan whose sessions a sync matched, every run's metrics worked out.
    static func planned(_ name: String) throws -> Planned {
        let (store, plan) = try PlanFixture.adaptStore("runs-page-\(name)")
        return try synced(store, plan)
    }

    /// The season with the plan of sync-recompute.json: some of its easy runs were longer than planned, which the page
    /// answers with advice for the next easy day (run-detail-screen.json).
    static func plannedLonger(_ name: String) throws -> Planned {
        let store = try PlanFixture.store()
        var context = PlanFixture.context(store)
        context.preferences = SyncPreferences(
            defaults: try #require(UserDefaults(suiteName: "runs-page-longer-\(name)")))
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        return try synced(store, context)
    }

    private static func synced(_ store: StrideStore, _ plan: PlanContext) throws -> Planned {
        try MetricsRecomputer(store: store, preferences: plan.preferences, clock: plan.clock)
            .recompute(changed: nil, from: nil)
        try PlanProgressRefresher(store: store, preferences: plan.preferences, clock: plan.clock).refresh()
        let saved = try store.savedPlan().map(\.planId) ?? ""
        let matched = try store.planProgress(planId: saved).entries.compactMap { $0.activityId.flatMap { Int64($0) } }
        let routed = try store.read { db in Set(try RouteRecord.fetchAll(db).map(\.activityId)) }
        guard let run = matched.first(where: { routed.contains($0) }) else { throw FixtureError.noRoutedRun }
        return Planned(store: store, plan: plan, run: run)
    }

    /// The newest outdoor run with streams and a route: the one the detail snapshots show. Or the longest.
    static func routedRun(in store: StrideStore, longest: Bool = false) throws -> ActivityRecord {
        try store.read { db in
            let routed = Set(try RouteRecord.fetchAll(db).map(\.activityId))
            let runs = try ActivityRecord.filter(Column("has_streams") == true)
                .order(Column(longest ? "distance_m" : "start_epoch_sec").desc)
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

    /// Gives `activityId`'s stored route a distance and time channel, as a FIT route has (the demo stores the line
    /// only): 100 m between fixes, 36 s each, 24 s through the middle third, so the full-screen map has markers and,
    /// with a VDOT, more than one pace band.
    static func addRouteTiming(for activityId: Int64, in store: StrideStore) throws {
        try store.write { db in
            guard var route = try RouteRecord.fetchOne(db, key: activityId) else { throw FixtureError.noRoutedRun }
            let count = route.pointCount
            var metres: [Double] = []
            var seconds: [Double] = []
            var elapsed = 0.0
            for index in 0..<count {
                metres.append(Double(index) * 100)
                seconds.append(elapsed)
                elapsed += (count / 3..<count * 2 / 3).contains(index) ? 24 : 36
            }
            route.distanceM = StreamCodec.encode(metres)
            route.timeSec = StreamCodec.encode(seconds)
            try route.update(db)
        }
    }

    enum FixtureError: Error {
        case noRoutedRun
    }
}
