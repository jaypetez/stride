import Foundation
import GRDB
import StrideEngine

/// The rows Fitness reads (Android `MetricsDao.allDailyLoads`, `WellnessDao.restingHrBetween`). Rows only: the
/// engine turns them into the screen (ADR 0012).
extension StrideStore {
    /// The stored daily series, oldest first.
    func dailyLoadSeries() throws -> [StoredDailyLoad] {
        try read { db in
            try DailyLoadRecord.order(Column("date")).fetchAll(db).map { row in
                StoredDailyLoad(
                    date: row.date, load: row.load, ctl: row.ctl, atl: row.atl, tsb: row.tsb, acwr: row.acwr)
            }
        }
    }

    /// Every stored day's resting HR, oldest first; the engine keeps the readiness window.
    func restingHrReadings() throws -> [RestingHrReading] {
        try read { db in
            try DailyWellnessRecord.order(Column("date")).fetchAll(db).map { row in
                RestingHrReading(date: row.date, restingHr: row.restingHr)
            }
        }
    }
}

/// What one load of the Fitness screen read: the engine's session over the rows, whether the Garmin history
/// backfill is still running, and the runner's units.
struct FitnessSnapshot: Sendable {
    let session: FitnessSession
    let importingHistory: Bool
    let imperial: Bool
}

/// Where Fitness gets its rows: the app's database (``AppServices/holder``), or a test's store.
struct FitnessSource: Sendable {
    /// The open store, or nil when there is none (the screen is then empty).
    let store: @Sendable () throws -> StrideStore?
    /// The runner's profile: its overrides feed the zones.
    let profile: @Sendable () -> RunnerProfile
    let clock: StrideClock
    var engine: StrideEngine = .shared

    /// The app's one database (``AppServices/holder``), the runner's profile and the launch's clock.
    static var live: FitnessSource {
        FitnessSource(
            store: { AppServices.holder?.current }, profile: { SyncPreferences().profile }, clock: AppServices.clock)
    }

    /// Reads the rows and builds the engine's session. Blocking: call it off the main thread.
    func snapshot() throws -> FitnessSnapshot? {
        guard let store = try store() else { return nil }
        let profile = profile()
        let session = try engine.fitnessSession(
            FitnessRequest(
                activities: try store.activitiesChronological().map(RecordedActivity.init), profile: profile,
                dailyLoads: try store.dailyLoadSeries(), wellness: try store.restingHrReadings(),
                today: clock.today, zone: clock.zone.identifier))
        // One run's streams at a time, as the recompute reads them.
        for activityId in session.zoneRunIds {
            if let streams = try store.streams(of: activityId) {
                session.addStreams(streams)
            }
        }
        let importing = try store.syncState().map { !$0.backfillComplete } ?? false
        return FitnessSnapshot(
            session: session, importingHistory: importing, imperial: profile.unitSystem == "IMPERIAL")
    }
}
