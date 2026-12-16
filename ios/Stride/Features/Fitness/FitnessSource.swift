import Foundation
import GRDB
import StrideEngine

/// The rows Fitness reads (Android `MetricsDao.allDailyLoads`, `WellnessDao.restingHrBetween`, `RaceDao`, the saved
/// plan). Rows only: the engine turns them into the screen (ADR 0012).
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

    /// The scorer's race results and the user's verdicts (Android `RaceDao.allResults`, `allOverrides`): the VDOT
    /// card's races (IOS-045).
    func raceRows() throws -> (results: [StoredRaceResult], overrides: [RaceVerdict]) {
        try read { db in
            let results = try RaceResultRecord.fetchAll(db).map(StoredRaceResult.init)
            let overrides = try RaceOverrideRecord.fetchAll(db).map {
                RaceVerdict(activityId: $0.activityId, verdict: $0.verdict)
            }
            return (results, overrides)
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
        let races = try store.raceRows()
        // The saved plan's goal and checkpoints feed the VDOT card, as Android's InsightsRepository reads them; a plan
        // the engine cannot read only leaves the card without a goal.
        let plan = try store.savedPlan().flatMap { try? TrainingPlan(json: $0.planJson) }
        let session = try engine.fitnessSession(
            FitnessRequest(
                activities: try store.activitiesChronological().map(RecordedActivity.init), profile: profile,
                dailyLoads: try store.dailyLoadSeries(), wellness: try store.restingHrReadings(),
                today: clock.today, zone: clock.zone.identifier, raceResults: races.results,
                raceOverrides: races.overrides),
            plan: plan)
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
